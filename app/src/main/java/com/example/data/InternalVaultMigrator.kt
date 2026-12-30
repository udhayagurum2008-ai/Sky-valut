package com.example.data

import android.content.Context
import android.webkit.MimeTypeMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

data class InternalVaultFile(
    val file: File,
    val relativePath: String,
    val sizeBytes: Long
)

data class MigrationProgress(
    val isRunning: Boolean = false,
    val totalFiles: Int = 0,
    val completedFiles: Int = 0,
    val currentFileName: String = "",
    val currentFileProgress: Float = 0f,
    val succeededCount: Int = 0,
    val failedCount: Int = 0,
    val freedBytes: Long = 0L,
    val lastSummary: String? = null
)

/**
 * Detects legacy user files saved inside SkyVault's private internal app storage (context.filesDir)
 * and migrates them to Backblaze B2.
 *
 * STRICT SAFETY RULE:
 * - Only scans inside context.filesDir.
 * - Confirms every upload via B2 HEAD (HTTP 200 + exact Content-Length) BEFORE deleting the local copy.
 * - Enforces a canonical path containment check ensuring deletion is ONLY EVER permitted inside
 *   context.filesDir. Never touches Gallery, DCIM, Downloads, or external storage.
 */
class InternalVaultMigrator(context: Context) {

    private val appContext = context.applicationContext

    suspend fun scanInternalVaultFiles(): List<InternalVaultFile> = withContext(Dispatchers.IO) {
        val root = runCatching { appContext.filesDir.canonicalFile }.getOrNull() ?: return@withContext emptyList()
        if (!root.exists() || !root.isDirectory) return@withContext emptyList()

        val rootPrefix = root.path.trimEnd(File.separatorChar) + File.separatorChar
        val found = mutableListOf<InternalVaultFile>()

        root.walkTopDown()
            .onEnter { dir ->
                if (dir == root) return@onEnter true
                !isSystemDirectoryName(dir.name)
            }
            .filter { file ->
                file.isFile && !isSystemFileName(file.name)
            }
            .forEach { file ->
                val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return@forEach
                if (canonical.path.startsWith(rootPrefix)) {
                    val rel = canonical.path.removePrefix(rootPrefix).replace(File.separatorChar, '/')
                    found.add(
                        InternalVaultFile(
                            file = canonical,
                            relativePath = rel,
                            sizeBytes = canonical.length()
                        )
                    )
                }
            }

        found.sortedBy { it.relativePath.lowercase(Locale.US) }
    }

    /**
     * Migrates all detected internal SkyVault files to Backblaze B2, verifying each via HEAD
     * (HTTP 200 + exact Content-Length) before safely deleting the internal copy.
     */
    suspend fun migrateAllToCloud(
        credentials: B2Credentials,
        s3Client: DirectB2S3Client,
        onProgress: (MigrationProgress) -> Unit
    ): MigrationProgress = withContext(Dispatchers.IO) {
        val files = scanInternalVaultFiles()
        if (files.isEmpty()) {
            val emptySummary = MigrationProgress(
                isRunning = false,
                lastSummary = "No local SkyVault files found to move."
            )
            onProgress(emptySummary)
            return@withContext emptySummary
        }

        var succeeded = 0
        var failed = 0
        var freedBytes = 0L
        val errors = mutableListOf<String>()

        files.forEachIndexed { index, entry ->
            currentCoroutineContext().ensureActive()
            onProgress(
                MigrationProgress(
                    isRunning = true,
                    totalFiles = files.size,
                    completedFiles = index,
                    currentFileName = entry.file.name,
                    currentFileProgress = 0f,
                    succeededCount = succeeded,
                    failedCount = failed,
                    freedBytes = freedBytes
                )
            )

            try {
                // Keep clean relative path inside the bucket
                val targetKey = entry.relativePath
                    .removePrefix("vault/")
                    .removePrefix("skyvault/")
                    .trimStart('/')
                    .ifBlank { entry.file.name }
                val mimeType = inferMimeType(entry.file.name)

                // Upload + mandatory HEAD verification (HTTP 200 + exact Content-Length)
                s3Client.uploadFileDirect(
                    credentials = credentials,
                    sourceFile = entry.file,
                    objectKey = targetKey,
                    mimeType = mimeType,
                    onProgress = { tick ->
                        val frac = if (tick.totalBytes > 0L) {
                            (tick.uploadedBytes.toFloat() / tick.totalBytes.toFloat()).coerceIn(0f, 1f)
                        } else 1f
                        onProgress(
                            MigrationProgress(
                                isRunning = true,
                                totalFiles = files.size,
                                completedFiles = index,
                                currentFileName = entry.file.name,
                                currentFileProgress = frac,
                                succeededCount = succeeded,
                                failedCount = failed,
                                freedBytes = freedBytes
                            )
                        )
                    }
                )

                // ONLY after B2 HEAD confirms HTTP 200 + exact size, delete the private internal copy
                val deleted = safeDeleteInternalVaultFile(entry.file)
                if (!deleted) {
                    throw SecurityException("Refused or failed to delete internal copy for ${entry.file.name}")
                }
                succeeded++
                freedBytes += entry.sizeBytes
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed++
                errors.add("${entry.file.name}: ${e.message ?: "Upload failed"}")
            }
        }

        // Prune empty private subdirectories left inside filesDir (strictly canonical-checked)
        pruneEmptyInternalDirs()

        val summaryText = buildString {
            append("Moved $succeeded of ${files.size} file(s) to Backblaze B2")
            if (failed > 0) {
                append(" ($failed kept locally due to error)")
            }
        }
        val finalState = MigrationProgress(
            isRunning = false,
            totalFiles = files.size,
            completedFiles = files.size,
            currentFileName = "",
            currentFileProgress = 1f,
            succeededCount = succeeded,
            failedCount = failed,
            freedBytes = freedBytes,
            lastSummary = summaryText
        )
        onProgress(finalState)
        finalState
    }

    /**
     * STRICT SAFETY RULE:
     * Canonical path containment check ensuring deletion is ONLY EVER permitted for files strictly
     * inside SkyVault's private internal directory (context.filesDir).
     * Never deletes, moves, or modifies files in Gallery, DCIM, Downloads, or external storage.
     */
    fun safeDeleteInternalVaultFile(target: File): Boolean {
        val canonicalVaultRoot = appContext.filesDir.canonicalFile
        val canonicalTarget = target.canonicalFile
        val vaultPrefix = canonicalVaultRoot.path.trimEnd(File.separatorChar) + File.separatorChar

        if (!canonicalTarget.path.startsWith(vaultPrefix)) {
            throw SecurityException(
                "Blocked deletion outside SkyVault internal storage: ${canonicalTarget.path}"
            )
        }
        if (canonicalTarget == canonicalVaultRoot) {
            throw SecurityException("Blocked deletion of root filesDir")
        }
        return canonicalTarget.delete()
    }

    private fun pruneEmptyInternalDirs() {
        val root = runCatching { appContext.filesDir.canonicalFile }.getOrNull() ?: return
        val prefix = root.path.trimEnd(File.separatorChar) + File.separatorChar
        root.walkBottomUp()
            .filter { it.isDirectory && it != root && !isSystemDirectoryName(it.name) }
            .forEach { dir ->
                val canonical = runCatching { dir.canonicalFile }.getOrNull() ?: return@forEach
                if (canonical.path.startsWith(prefix) && canonical.list().isNullOrEmpty()) {
                    runCatching { canonical.delete() }
                }
            }
    }

    private fun isSystemDirectoryName(name: String): Boolean {
        val lower = name.lowercase(Locale.US)
        return lower == LocalEncryptedVaultStore.DIR_NAME.lowercase(Locale.US) ||
            lower == VaultIndexStore.META_DIR.lowercase(Locale.US) ||
            lower == "datastore" ||
            lower == "profileinstalled" ||
            lower == "androidx.work.workdb" ||
            lower.startsWith("com.google.") ||
            lower.startsWith("firebase") ||
            lower.startsWith("firestore") ||
            lower.startsWith(".")
    }

    private fun isSystemFileName(name: String): Boolean {
        val lower = name.lowercase(Locale.US)
        return lower == "generatefid.lock" ||
            lower == "profileinstalled" ||
            lower.startsWith("persistedinstallation") ||
            lower.startsWith("frc_") ||
            lower.startsWith("com.google.") ||
            lower.startsWith("firebase") ||
            lower.endsWith(".lock") ||
            lower.endsWith(".lck") ||
            lower.startsWith(".")
    }

    private fun inferMimeType(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }
}
