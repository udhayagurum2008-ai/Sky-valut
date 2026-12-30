package com.example.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Private on-device zero-knowledge ciphertext store (`filesDir/encrypted_vault/`).
 * Stores ONLY encrypted `SKV2` `.enc` blobs and encrypted `.th.enc` thumbnails.
 * Zero plaintext files are ever written here. Canonical path checks strictly block
 * touching anything outside `filesDir/encrypted_vault/`.
 */
class LocalEncryptedVaultStore(context: Context) {

    private val appContext = context.applicationContext
    private val rootDir: File = File(appContext.filesDir, DIR_NAME).apply { mkdirs() }

    fun encryptedFileFor(opaqueObjectKey: String): File {
        rootDir.mkdirs()
        val safeName = opaqueObjectKey.substringAfterLast('/')
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .trimStart('.')
            .take(120)
            .ifBlank { "blob.enc" }
        val target = File(rootDir, safeName)
        assertContained(target)
        return target
    }

    suspend fun saveEncryptedBytes(opaqueKey: String, bytes: ByteArray): File = withContext(Dispatchers.IO) {
        val target = encryptedFileFor(opaqueKey)
        val tmp = File(rootDir, "${target.name}.tmp")
        assertContained(tmp)
        try {
            FileOutputStream(tmp).use { out ->
                out.write(bytes)
                out.flush()
                runCatching { out.fd.sync() }
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        } finally {
            if (tmp.exists()) runCatching { tmp.delete() }
        }
        target
    }

    suspend fun importEncryptedFile(opaqueKey: String, sourceFile: File): File = withContext(Dispatchers.IO) {
        val target = encryptedFileFor(opaqueKey)
        val tmp = File(rootDir, "${target.name}.tmp")
        assertContained(tmp)
        try {
            sourceFile.copyTo(tmp, overwrite = true)
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        } finally {
            if (tmp.exists()) runCatching { tmp.delete() }
        }
        target
    }

    suspend fun readEncryptedBytes(opaqueKey: String): ByteArray? = withContext(Dispatchers.IO) {
        val target = encryptedFileFor(opaqueKey)
        if (!target.exists() || !target.isFile) return@withContext null
        FileInputStream(target).use { it.readBytes() }
    }

    suspend fun deleteEncryptedObject(opaqueKey: String): Boolean = withContext(Dispatchers.IO) {
        val target = encryptedFileFor(opaqueKey)
        if (!target.exists()) return@withContext true
        assertContained(target)
        target.delete()
    }

    suspend fun exists(opaqueKey: String): Boolean = withContext(Dispatchers.IO) {
        val target = encryptedFileFor(opaqueKey)
        target.exists() && target.isFile
    }

    suspend fun totalEncryptedBytes(): Long = withContext(Dispatchers.IO) {
        if (!rootDir.exists()) return@withContext 0L
        rootDir.listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") }?.sumOf { it.length() } ?: 0L
    }

    private fun assertContained(file: File) {
        val canonicalRoot = rootDir.canonicalFile
        val canonicalTarget = file.canonicalFile
        val prefix = canonicalRoot.path.trimEnd(File.separatorChar) + File.separatorChar
        if (!canonicalTarget.path.startsWith(prefix)) {
            throw SecurityException("Blocked access outside encrypted vault directory")
        }
    }

    companion object {
        const val DIR_NAME = "skyvault_encrypted_blobs_v2"
    }
}
