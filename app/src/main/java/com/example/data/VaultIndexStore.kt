package com.example.data

import android.content.Context
import com.example.crypto.VaultCryptoEngine
import com.example.model.VaultFileType
import com.example.model.VaultItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Persists the entire SkyVault file & folder directory (real filenames, folders, smart categories,
 * favourites, Trash state, duplicate SHA-256 hashes, and exact cloud provider mapping) as a
 * single zero-knowledge AES-256-GCM encrypted blob (`index_v2.enc`).
 *
 * Neither local disk inspection nor cloud storage providers (Oracle, Backblaze, Cloudflare)
 * can read file names, folder names, extensions, or structure without the user's DEK.
 */
class VaultIndexStore(context: Context) {

    private val metaDir = File(context.applicationContext.filesDir, META_DIR).apply { mkdirs() }
    private val indexFile = File(metaDir, INDEX_FILE_NAME)

    suspend fun loadLocalIndex(dek: ByteArray): Result<List<VaultItem>> = withContext(Dispatchers.IO) {
        runCatching {
            if (!indexFile.exists() || indexFile.length() == 0L) {
                return@runCatching emptyList()
            }
            val encrypted = FileInputStream(indexFile).use { it.readBytes() }
            decryptIndexBlob(dek, encrypted)
        }
    }

    suspend fun saveLocalIndex(dek: ByteArray, items: List<VaultItem>): Result<ByteArray> = withContext(Dispatchers.IO) {
        runCatching {
            metaDir.mkdirs()
            val encrypted = encryptIndexBlob(dek, items)
            val tmp = File(metaDir, "$INDEX_FILE_NAME.tmp")
            FileOutputStream(tmp).use { out ->
                out.write(encrypted)
                out.flush()
            }
            if (indexFile.exists()) indexFile.delete()
            if (!tmp.renameTo(indexFile)) {
                tmp.copyTo(indexFile, overwrite = true)
                tmp.delete()
            }
            encrypted
        }
    }

    fun hasLocalIndex(): Boolean = indexFile.exists() && indexFile.length() > 0L

    fun clearLocalIndex() {
        if (indexFile.exists()) runCatching { indexFile.delete() }
    }

    companion object {
        const val META_DIR = "skyvault_encrypted_meta_v2"
        const val INDEX_FILE_NAME = "index_v2.enc"
        const val CLOUD_INDEX_OBJECT_KEY = "vault/v2/index.enc"
        private val INDEX_AAD = "skyvault_index_manifest_v2".toByteArray(Charsets.UTF_8)

        fun encryptIndexBlob(dek: ByteArray, items: List<VaultItem>): ByteArray {
            val arr = JSONArray()
            items.forEach { item ->
                arr.put(
                    JSONObject().apply {
                        put("id", item.id)
                        put("name", item.name)
                        put("type", item.type.name)
                        if (item.parentFolderId != null) put("parentFolderId", item.parentFolderId)
                        put("sizeBytes", item.sizeBytes)
                        put("encryptedSizeBytes", item.encryptedSizeBytes)
                        put("mimeType", item.mimeType)
                        put("modifiedEpochMs", item.modifiedEpochMs)
                        put("isFavourite", item.isFavourite)
                        put("isTrashed", item.isTrashed)
                        put("trashedAtMs", item.trashedAtMs ?: 0L)
                        if (item.durationLabel != null) put("durationLabel", item.durationLabel)
                        if (item.pageCount != null) put("pageCount", item.pageCount)
                        put("b2VersionsCount", item.b2VersionsCount)
                        if (item.b2ObjectKey != null) put("b2ObjectKey", item.b2ObjectKey)
                        if (item.b2ThumbnailKey != null) put("b2ThumbnailKey", item.b2ThumbnailKey)
                        put("cloudProvider", item.cloudProvider.name)
                        if (item.smartCategory != null) put("smartCategory", item.smartCategory)
                        if (item.contentSha256 != null) put("contentSha256", item.contentSha256)
                        put("isEncrypted", item.isZeroKnowledgeEncrypted)
                    }
                )
            }
            val payload = JSONObject().apply {
                put("schema", 2)
                put("updatedAtMs", System.currentTimeMillis())
                put("items", arr)
            }.toString().toByteArray(Charsets.UTF_8)
            return VaultCryptoEngine.encryptBytes(dek, payload, INDEX_AAD)
        }

        fun decryptIndexBlob(dek: ByteArray, encrypted: ByteArray): List<VaultItem> {
            val plain = VaultCryptoEngine.decryptBytes(dek, encrypted, INDEX_AAD)
            val root = JSONObject(String(plain, Charsets.UTF_8))
            val arr = root.optJSONArray("items") ?: JSONArray()
            val out = ArrayList<VaultItem>(arr.length())
            val nowMs = System.currentTimeMillis()

            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val type = VaultFileType.entries.firstOrNull { it.name == obj.optString("type") }
                    ?: VaultFileType.DOCUMENT
                val isTrashed = obj.optBoolean("isTrashed", false)
                val trashedAtMs = obj.optLong("trashedAtMs", 0L).takeIf { it > 0L }
                val daysLeft = if (isTrashed && trashedAtMs != null) {
                    val elapsed = (nowMs - trashedAtMs).coerceAtLeast(0L)
                    val rem = (30L * 86_400_000L - elapsed).coerceAtLeast(0L)
                    kotlin.math.ceil(rem.toDouble() / 86_400_000.0).toInt().coerceIn(0, 30)
                } else 30
                val modMs = obj.optLong("modifiedEpochMs", nowMs)

                out.add(
                    VaultItem(
                        id = obj.getString("id"),
                        name = obj.optString("name", "Encrypted File"),
                        type = type,
                        parentFolderId = obj.optString("parentFolderId", "").takeIf { it.isNotBlank() },
                        sizeBytes = obj.optLong("sizeBytes", 0L),
                        encryptedSizeBytes = obj.optLong("encryptedSizeBytes", obj.optLong("sizeBytes", 0L)),
                        mimeType = obj.optString("mimeType", "application/octet-stream"),
                        modifiedLabel = if (isTrashed) "In Trash • ${daysLeft}d left" else formatRelDate(modMs),
                        modifiedEpochMs = modMs,
                        isFavourite = obj.optBoolean("isFavourite", false),
                        isTrashed = isTrashed,
                        trashedDaysLeft = daysLeft,
                        trashedAtMs = trashedAtMs,
                        durationLabel = obj.optString("durationLabel", "").takeIf { it.isNotBlank() },
                        pageCount = if (obj.has("pageCount")) obj.optInt("pageCount").takeIf { it > 0 } else null,
                        b2VersionsCount = obj.optInt("b2VersionsCount", 1).coerceAtLeast(1),
                        b2ObjectKey = obj.optString("b2ObjectKey", "").takeIf { it.isNotBlank() },
                        b2ThumbnailKey = obj.optString("b2ThumbnailKey", "").takeIf { it.isNotBlank() },
                        cloudProvider = CloudProvider.fromStorageKey(obj.optString("cloudProvider")),
                        smartCategory = obj.optString("smartCategory", "").takeIf { it.isNotBlank() },
                        contentSha256 = obj.optString("contentSha256", "").takeIf { it.isNotBlank() },
                        isZeroKnowledgeEncrypted = obj.optBoolean("isEncrypted", true)
                    )
                )
            }
            return out
        }

        private fun formatRelDate(epochMs: Long): String {
            val diff = (System.currentTimeMillis() - epochMs).coerceAtLeast(0L)
            return when {
                diff < 60_000L -> "Just now"
                diff < 3_600_000L -> "${(diff / 60_000L).coerceAtLeast(1)} mins ago"
                diff < 86_400_000L -> "${(diff / 3_600_000L).coerceAtLeast(1)} hrs ago"
                else -> java.text.SimpleDateFormat("MMM d, yyyy", java.util.Locale.US).format(java.util.Date(epochMs))
            }
        }
    }
}
