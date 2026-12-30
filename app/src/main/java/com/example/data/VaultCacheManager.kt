package com.example.data

import android.content.Context
import coil.Coil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Enforces a strict 200 MB LRU cap across all SkyVault local preview & media caches
 * (PDF/text preview cache, video/media buffer cache, and Coil image disk cache).
 * Only ever touches files strictly inside context.cacheDir.
 */
class VaultCacheManager(context: Context) {

    private val appContext = context.applicationContext
    private val previewCacheDir: File = File(appContext.cacheDir, "skyvault_previews").apply { mkdirs() }
    private val mediaCacheDir: File = File(appContext.cacheDir, "skyvault_media_cache").apply { mkdirs() }
    private val encStagingDir: File = File(appContext.cacheDir, "skyvault_enc_staging").apply { mkdirs() }
    private val sharedExportsDir: File = File(appContext.cacheDir, "shared_exports").apply { mkdirs() }
    private val coilCacheDir: File = File(appContext.cacheDir, "image_cache")

    fun previewFileFor(cacheKey: String, fileName: String): File {
        previewCacheDir.mkdirs()
        val ext = fileName.substringAfterLast('.', "").take(8).replace(Regex("[^a-zA-Z0-9]"), "")
        val safeId = cacheKey.replace(Regex("[^a-zA-Z0-9._-]"), "_").trimStart('.').take(80).ifBlank { "preview" }
        val target = File(previewCacheDir, if (ext.isNotEmpty()) "$safeId.$ext" else safeId)
        assertContained(previewCacheDir, target)
        if (target.exists()) {
            target.setLastModified(System.currentTimeMillis())
        }
        return target
    }

    fun mediaCacheDir(): File {
        mediaCacheDir.mkdirs()
        return mediaCacheDir
    }

    fun encStagingFile(name: String): File {
        encStagingDir.mkdirs()
        val safe = name.replace(Regex("[^a-zA-Z0-9._-]"), "_").trimStart('.').take(80).ifBlank { "stage.enc" }
        val target = File(encStagingDir, safe)
        assertContained(encStagingDir, target)
        return target
    }

    fun sharedExportFile(fileName: String): File {
        sharedExportsDir.mkdirs()
        val safe = fileName.replace(Regex("[\\\\/:*?\"<>|]"), "_").trimStart('.').take(120).ifBlank { "shared_file" }
        val target = File(sharedExportsDir, safe)
        assertContained(sharedExportsDir, target)
        return target
    }

    private fun assertContained(parentDir: File, target: File) {
        val canonicalParent = parentDir.canonicalFile
        val canonicalTarget = target.canonicalFile
        val prefix = canonicalParent.path.trimEnd(File.separatorChar) + File.separatorChar
        if (!canonicalTarget.path.startsWith(prefix)) {
            throw SecurityException("Blocked path outside cache directory")
        }
    }

    /**
     * Immediately purges all decrypted preview images, PDFs, media buffers, Coil memory/disk cache,
     * and temporary FileProvider share exports whenever the vault locks.
     */
    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    fun wipeDecryptedTempFilesSync() {
        runCatching {
            val loader = Coil.imageLoader(appContext)
            loader.memoryCache?.clear()
            loader.diskCache?.clear()
        }
        listOf(previewCacheDir, mediaCacheDir, sharedExportsDir, encStagingDir, coilCacheDir).forEach { dir ->
            if (dir.exists()) {
                dir.walkBottomUp().forEach { f ->
                    if (f != dir) safeDeleteInsideCacheDir(f)
                }
            }
        }
        previewCacheDir.mkdirs()
        mediaCacheDir.mkdirs()
        sharedExportsDir.mkdirs()
        encStagingDir.mkdirs()
    }

    fun touch(file: File) {
        if (file.exists()) {
            file.setLastModified(System.currentTimeMillis())
        }
    }

    /**
     * Evicts oldest-accessed cache files (LRU by lastModified) until total size across
     * preview, media, and image caches is strictly <= 200 MB.
     */
    suspend fun enforceLruCap(maxBytes: Long = MAX_CACHE_BYTES) = withContext(Dispatchers.IO) {
        val allFiles = collectManagedCacheFiles()
        var total = allFiles.sumOf { it.length() }
        if (total <= maxBytes) return@withContext

        // Oldest lastModified first (Least Recently Used)
        val sortedByLru = allFiles.sortedBy { it.lastModified() }
        for (file in sortedByLru) {
            if (total <= maxBytes) break
            val len = file.length()
            if (safeDeleteInsideCacheDir(file)) {
                total = (total - len).coerceAtLeast(0L)
            }
        }
    }

    suspend fun getTotalCacheBytes(): Long = withContext(Dispatchers.IO) {
        collectManagedCacheFiles().sumOf { it.length() }
    }

    /**
     * Clears all preview, media, staging, export, and Coil image caches and returns total bytes freed.
     */
    suspend fun clearAllCaches(): Long = withContext(Dispatchers.IO) {
        val before = collectManagedCacheFiles().sumOf { it.length() }
        wipeDecryptedTempFilesSync()
        before
    }

    private fun collectManagedCacheFiles(): List<File> {
        val roots = listOf(previewCacheDir, mediaCacheDir, encStagingDir, sharedExportsDir, coilCacheDir)
        val result = mutableListOf<File>()
        for (root in roots) {
            if (!root.exists()) continue
            root.walkTopDown()
                .filter { it.isFile }
                .forEach { result.add(it) }
        }
        return result
    }

    private fun safeDeleteInsideCacheDir(file: File): Boolean {
        val canonicalCacheRoot = runCatching { appContext.cacheDir.canonicalFile }.getOrNull() ?: return false
        val canonicalTarget = runCatching { file.canonicalFile }.getOrNull() ?: return false
        val rootPrefix = canonicalCacheRoot.path.trimEnd(File.separatorChar) + File.separatorChar
        if (!canonicalTarget.path.startsWith(rootPrefix)) {
            return false
        }
        return runCatching { canonicalTarget.delete() }.getOrDefault(false)
    }

    companion object {
        const val MAX_CACHE_BYTES: Long = 200L * 1024L * 1024L // Strict 200 MB LRU cap
    }
}
