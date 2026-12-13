package com.example.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.BuildConfig
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.max

data class ServerAccessStatus(
    val allowed: Boolean,
    val usedBytes: Long,
    val limitBytes: Long,
    val message: String? = null
)

data class MultipartUploadSession(
    val fileId: String,
    val objectKey: String,
    val uploadId: String,
    val partSizeBytes: Long,
    val totalParts: Int,
    val thumbnailKey: String? = null,
    val thumbnailPutUrl: String? = null,
    val completedParts: MutableMap<Int, String> = mutableMapOf()
)

data class B2UploadResult(
    val fileId: String,
    val objectKey: String,
    val thumbnailKey: String?,
    val totalBytes: Long,
    val durationLabel: String? = null,
    val pageCount: Int? = null
)

data class UploadProgressTick(
    val uploadedBytes: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Long,
    val currentPart: Int,
    val totalParts: Int
)

data class SignedPreviewUrl(
    val url: String,
    val fileName: String,
    val mimeType: String,
    val expiresAtMs: Long
)

data class LocalMediaMetadata(
    val durationLabel: String? = null,
    val pageCount: Int? = null
)

class B2TransferRepository(
    private val appContext: Context
) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(90, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val prefs = appContext.getSharedPreferences("skyvault_b2_config", Context.MODE_PRIVATE)
    private val signedUrlCache = ConcurrentHashMap<String, SignedPreviewUrl>()

    fun getServerBaseUrl(): String {
        val saved = prefs.getString(KEY_SERVER_URL, null)?.trim().orEmpty()
        val configured = if (saved.isNotBlank()) saved else BuildConfig.SKYVAULT_API_URL.trim()
        return configured.trimEnd('/')
    }

    fun setServerBaseUrl(url: String) {
        val clean = url.trim().trimEnd('/')
        prefs.edit().putString(KEY_SERVER_URL, clean).apply()
        signedUrlCache.clear()
    }

    fun isServerConfigured(): Boolean {
        val url = getServerBaseUrl()
        return url.startsWith("https://") || url.startsWith("http://10.0.2.2") || url.startsWith("http://localhost")
    }

    private suspend fun getBearerToken(): String {
        val user = Firebase.auth.currentUser
            ?: throw IllegalStateException("Please sign in with Google first.")
        return user.getIdToken(false).await().token
            ?: throw IllegalStateException("Unable to acquire Firebase ID token.")
    }

    /**
     * Extracts real duration (video/audio) or PDF page count from a local Android Uri before upload.
     */
    suspend fun extractLocalMetadata(uri: Uri, mimeType: String, fileName: String): LocalMediaMetadata =
        withContext(Dispatchers.IO) {
            when {
                mimeType.startsWith("video/") || mimeType.startsWith("audio/") -> {
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(appContext, uri)
                        val durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                            ?.toLongOrNull()
                        val label = durMs?.takeIf { it > 0L }?.let { formatDurationMs(it) }
                        LocalMediaMetadata(durationLabel = label)
                    } catch (_: Exception) {
                        LocalMediaMetadata()
                    } finally {
                        runCatching { retriever.release() }
                    }
                }
                mimeType == "application/pdf" || fileName.endsWith(".pdf", ignoreCase = true) -> {
                    try {
                        appContext.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                            PdfRenderer(pfd).use { renderer ->
                                LocalMediaMetadata(pageCount = renderer.pageCount.coerceAtLeast(1))
                            }
                        } ?: LocalMediaMetadata()
                    } catch (_: Exception) {
                        LocalMediaMetadata()
                    }
                }
                else -> LocalMediaMetadata()
            }
        }

    /**
     * Generates a lightweight JPEG thumbnail (max 480px) to save mobile data during browsing.
     */
    private fun generateThumbnailBytes(uri: Uri, mimeType: String): ByteArray? {
        return try {
            val bitmap: Bitmap? = when {
                mimeType.startsWith("image/") -> {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    appContext.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, bounds)
                    }
                    val maxDim = max(bounds.outWidth, bounds.outHeight)
                    if (maxDim <= 0) return null
                    var sample = 1
                    while (maxDim / (sample * 2) >= THUMBNAIL_MAX_PX) {
                        sample *= 2
                    }
                    val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                    appContext.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, decodeOpts)
                    }
                }
                mimeType.startsWith("video/") -> {
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(appContext, uri)
                        retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                            ?: retriever.frameAtTime
                    } finally {
                        runCatching { retriever.release() }
                    }
                }
                else -> null
            }

            if (bitmap == null) return null
            val scale = (THUMBNAIL_MAX_PX.toFloat() / max(bitmap.width, bitmap.height).toFloat()).coerceAtMost(1f)
            val scaled = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    bitmap,
                    (bitmap.width * scale).toInt().coerceAtLeast(1),
                    (bitmap.height * scale).toInt().coerceAtLeast(1),
                    true
                ).also { if (it !== bitmap) bitmap.recycle() }
            } else {
                bitmap
            }
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 76, out)
            scaled.recycle()
            out.toByteArray()
        } catch (_: Exception) {
            null
        }
    }

    private fun uploadThumbnailBytes(putUrl: String, jpegBytes: ByteArray): Boolean {
        return runCatching {
            val req = Request.Builder()
                .url(putUrl)
                .put(jpegBytes.toRequestBody("image/jpeg".toMediaTypeOrNull()))
                .build()
            httpClient.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    /**
     * Calls GET /api/auth/verify to enforce ALLOWED_EMAILS & fetch authoritative quota from server.
     */
    suspend fun verifyServerAccess(): Result<ServerAccessStatus> = withContext(Dispatchers.IO) {
        val baseUrl = getServerBaseUrl()
        if (!isServerConfigured()) {
            return@withContext Result.success(
                ServerAccessStatus(
                    allowed = true,
                    usedBytes = 0L,
                    limitBytes = 1_000_000_000_000L,
                    message = "B2 signing server URL not configured yet (Firestore metadata sync is active)"
                )
            )
        }
        try {
            val token = getBearerToken()
            val req = Request.Builder()
                .url("$baseUrl/api/auth/verify")
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val bodyStr = resp.body?.string().orEmpty()
                val json = runCatching { JSONObject(bodyStr) }.getOrNull()
                if (resp.code == 403) {
                    return@withContext Result.success(
                        ServerAccessStatus(
                            allowed = false,
                            usedBytes = 0L,
                            limitBytes = 1_000_000_000_000L,
                            message = json?.optString("error") ?: "Your email is not on ALLOWED_EMAILS."
                        )
                    )
                }
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IOException(json?.optString("error") ?: "Server error (${resp.code})"))
                }
                Result.success(
                    ServerAccessStatus(
                        allowed = json?.optBoolean("allowed", true) ?: true,
                        usedBytes = json?.optLong("usedBytes", 0L) ?: 0L,
                        limitBytes = json?.optLong("limitBytes", 1_000_000_000_000L) ?: 1_000_000_000_000L
                    )
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Uploads a local Android ContentResolver Uri directly to Backblaze B2 via short-lived presigned URLs.
     * Automatically uses single-part PUT for files <= 16 MB and resumable multipart uploads for larger files,
     * plus uploads a lightweight data-saving thumbnail for photos and videos.
     */
    suspend fun uploadUriToB2(
        uri: Uri,
        fileName: String,
        mimeType: String,
        totalBytes: Long,
        existingSession: MultipartUploadSession?,
        onSessionCreated: (MultipartUploadSession) -> Unit,
        onProgress: (UploadProgressTick) -> Unit
    ): B2UploadResult = withContext(Dispatchers.IO) {
        val baseUrl = getServerBaseUrl()
        check(isServerConfigured()) {
            "Configure your SkyVault B2 Signing Server URL in Settings to upload binary files directly to Backblaze B2."
        }
        val token = getBearerToken()
        val metadata = extractLocalMetadata(uri, mimeType, fileName)
        val wantsThumb = mimeType.startsWith("image/") || mimeType.startsWith("video/")
        val thumbBytes = if (wantsThumb) generateThumbnailBytes(uri, mimeType) else null

        if (totalBytes <= MAX_SINGLE_PART_BYTES && existingSession == null) {
            val presignBody = JSONObject().apply {
                put("fileName", fileName)
                put("mimeType", mimeType)
                put("sizeBytes", totalBytes)
                put("includeThumbnail", thumbBytes != null)
            }
            val presignJson = postAuthorizedJson("$baseUrl/api/uploads/presign", token, presignBody)
            val fileId = presignJson.getString("fileId")
            val objectKey = presignJson.getString("objectKey")
            val putUrl = presignJson.getString("putUrl")
            val signedThumbKey = presignJson.optString("thumbnailKey").takeIf { it.isNotBlank() && it != "null" }
            val signedThumbPut = presignJson.optString("thumbnailPutUrl").takeIf { it.isNotBlank() && it != "null" }

            val startNs = System.nanoTime()
            val body = CountingUriRequestBody(
                context = appContext,
                uri = uri,
                contentType = mimeType,
                contentLength = totalBytes,
                onBytesWritten = { written ->
                    val elapsedSec = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(0.1)
                    onProgress(
                        UploadProgressTick(
                            uploadedBytes = written,
                            totalBytes = totalBytes,
                            speedBytesPerSec = (written / elapsedSec).toLong(),
                            currentPart = 1,
                            totalParts = 1
                        )
                    )
                }
            )
            val putReq = Request.Builder().url(putUrl).put(body).build()
            httpClient.newCall(putReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("B2 upload failed (HTTP ${resp.code})")
                }
            }

            val uploadedThumbKey = if (thumbBytes != null && signedThumbKey != null && signedThumbPut != null) {
                if (uploadThumbnailBytes(signedThumbPut, thumbBytes)) signedThumbKey else null
            } else null

            B2UploadResult(
                fileId = fileId,
                objectKey = objectKey,
                thumbnailKey = uploadedThumbKey,
                totalBytes = totalBytes,
                durationLabel = metadata.durationLabel,
                pageCount = metadata.pageCount
            )
        } else {
            val session = existingSession ?: run {
                val initBody = JSONObject().apply {
                    put("fileName", fileName)
                    put("mimeType", mimeType)
                    put("sizeBytes", totalBytes)
                    put("includeThumbnail", thumbBytes != null)
                }
                val initJson = postAuthorizedJson("$baseUrl/api/uploads/multipart/init", token, initBody)
                MultipartUploadSession(
                    fileId = initJson.getString("fileId"),
                    objectKey = initJson.getString("objectKey"),
                    uploadId = initJson.getString("uploadId"),
                    partSizeBytes = initJson.getLong("partSizeBytes"),
                    totalParts = initJson.getInt("totalParts"),
                    thumbnailKey = initJson.optString("thumbnailKey").takeIf { it.isNotBlank() && it != "null" },
                    thumbnailPutUrl = initJson.optString("thumbnailPutUrl").takeIf { it.isNotBlank() && it != "null" }
                ).also(onSessionCreated)
            }

            val partSize = session.partSizeBytes.toInt()
            var baseUploaded = session.completedParts.keys.sumOf { pNum ->
                val start = (pNum - 1L) * session.partSizeBytes
                (totalBytes - start).coerceAtMost(session.partSizeBytes).coerceAtLeast(0L)
            }

            val input = appContext.contentResolver.openInputStream(uri)
                ?: throw IOException("Unable to read selected file from device")

            input.use { stream ->
                val buffer = ByteArray(partSize)
                for (partNum in 1..session.totalParts) {
                    if (!isActive) throw CancellationException("Upload paused")

                    val expectedChunkLen = (totalBytes - (partNum - 1L) * session.partSizeBytes)
                        .coerceAtMost(session.partSizeBytes)
                        .toInt()
                        .coerceAtLeast(0)

                    var readTotal = 0
                    while (readTotal < expectedChunkLen) {
                        val n = stream.read(buffer, readTotal, expectedChunkLen - readTotal)
                        if (n <= 0) break
                        readTotal += n
                    }
                    if (readTotal <= 0) break

                    if (session.completedParts.containsKey(partNum)) {
                        continue
                    }

                    val partUrlBody = JSONObject().apply {
                        put("objectKey", session.objectKey)
                        put("uploadId", session.uploadId)
                        put("partNumber", partNum)
                    }
                    val partUrlJson = postAuthorizedJson("$baseUrl/api/uploads/multipart/part-url", token, partUrlBody)
                    val partUrl = partUrlJson.getString("partUrl")

                    val chunkStartNs = System.nanoTime()
                    val chunkBytes = buffer.copyOf(readTotal)
                    val chunkBody = CountingByteArrayRequestBody(
                        bytes = chunkBytes,
                        contentType = "application/octet-stream",
                        onBytesWritten = { chunkWritten ->
                            val elapsed = ((System.nanoTime() - chunkStartNs) / 1_000_000_000.0).coerceAtLeast(0.08)
                            onProgress(
                                UploadProgressTick(
                                    uploadedBytes = (baseUploaded + chunkWritten).coerceAtMost(totalBytes),
                                    totalBytes = totalBytes,
                                    speedBytesPerSec = (chunkWritten / elapsed).toLong(),
                                    currentPart = partNum,
                                    totalParts = session.totalParts
                                )
                            )
                        }
                    )

                    val partReq = Request.Builder().url(partUrl).put(chunkBody).build()
                    httpClient.newCall(partReq).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            throw IOException("B2 multipart part $partNum failed (HTTP ${resp.code})")
                        }
                        val eTag = resp.header("ETag") ?: throw IOException("Missing ETag from B2 part $partNum")
                        session.completedParts[partNum] = eTag
                    }
                    baseUploaded = (baseUploaded + readTotal).coerceAtMost(totalBytes)
                }
            }

            val partsArray = JSONArray()
            session.completedParts.entries.sortedBy { it.key }.forEach { (num, tag) ->
                partsArray.put(JSONObject().apply {
                    put("partNumber", num)
                    put("eTag", tag)
                })
            }
            val completeBody = JSONObject().apply {
                put("objectKey", session.objectKey)
                put("uploadId", session.uploadId)
                put("parts", partsArray)
            }
            postAuthorizedJson("$baseUrl/api/uploads/multipart/complete", token, completeBody)

            val uploadedThumbKey = if (thumbBytes != null && session.thumbnailKey != null && session.thumbnailPutUrl != null) {
                if (uploadThumbnailBytes(session.thumbnailPutUrl, thumbBytes)) session.thumbnailKey else null
            } else null

            B2UploadResult(
                fileId = session.fileId,
                objectKey = session.objectKey,
                thumbnailKey = uploadedThumbKey,
                totalBytes = totalBytes,
                durationLabel = metadata.durationLabel,
                pageCount = metadata.pageCount
            )
        }
    }

    suspend fun abortMultipart(session: MultipartUploadSession) = withContext(Dispatchers.IO) {
        if (!isServerConfigured()) return@withContext
        runCatching {
            val token = getBearerToken()
            val body = JSONObject().apply {
                put("objectKey", session.objectKey)
                put("uploadId", session.uploadId)
            }
            postAuthorizedJson("${getServerBaseUrl()}/api/uploads/multipart/abort", token, body)
        }
    }

    /**
     * Fetches short-lived signed thumbnail URLs in a single batched server call, using an in-memory TTL cache.
     */
    suspend fun fetchBatchThumbnailUrls(fileIds: List<String>): Map<String, String> = withContext(Dispatchers.IO) {
        if (!isServerConfigured() || fileIds.isEmpty()) return@withContext emptyMap()
        val now = System.currentTimeMillis()
        val result = mutableMapOf<String, String>()
        val missing = mutableListOf<String>()

        fileIds.distinct().take(50).forEach { id ->
            val cached = signedUrlCache["thumb:$id"]
            if (cached != null && cached.expiresAtMs > now + 20_000L) {
                result[id] = cached.url
            } else {
                missing.add(id)
            }
        }

        if (missing.isEmpty()) return@withContext result

        try {
            val token = getBearerToken()
            val body = JSONObject().apply {
                put("fileIds", JSONArray(missing))
            }
            val resp = postAuthorizedJson("${getServerBaseUrl()}/api/files/batch-thumbnails", token, body)
            val urlsObj = resp.optJSONObject("urls") ?: return@withContext result
            val ttlMs = resp.optLong("expiresInSeconds", 300L) * 1000L
            val expiry = now + (ttlMs - 30_000L).coerceAtLeast(30_000L)

            val keys = urlsObj.keys()
            while (keys.hasNext()) {
                val id = keys.next()
                val signed = urlsObj.optString(id)
                if (signed.isNotBlank()) {
                    signedUrlCache["thumb:$id"] = SignedPreviewUrl(
                        url = signed,
                        fileName = id,
                        mimeType = "image/jpeg",
                        expiresAtMs = expiry
                    )
                    result[id] = signed
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Non-fatal: thumbnails fall back to crisp file-type icons
        }
        result
    }

    /**
     * Fetches a cached short-lived inline B2 signed URL for streaming images, video, audio, or PDFs.
     */
    suspend fun getSignedPreviewUrl(
        fileId: String,
        thumbnail: Boolean = false
    ): Result<SignedPreviewUrl> = withContext(Dispatchers.IO) {
        if (!isServerConfigured()) {
            return@withContext Result.failure(
                IllegalStateException("B2 Signing Server URL is not configured yet.")
            )
        }
        val cacheKey = if (thumbnail) "thumb:$fileId" else "full:$fileId"
        val now = System.currentTimeMillis()
        signedUrlCache[cacheKey]?.let { cached ->
            if (cached.expiresAtMs > now + 20_000L) {
                return@withContext Result.success(cached)
            }
        }

        try {
            val token = getBearerToken()
            val body = JSONObject().apply {
                put("fileId", fileId)
                put("asAttachment", false)
                put("thumbnail", thumbnail)
            }
            val resp = postAuthorizedJson("${getServerBaseUrl()}/api/files/download-url", token, body)
            val url = resp.getString("url")
            val ttlMs = resp.optLong("expiresInSeconds", 300L) * 1000L
            val entry = SignedPreviewUrl(
                url = url,
                fileName = resp.optString("fileName", "file"),
                mimeType = resp.optString("mimeType", "application/octet-stream"),
                expiresAtMs = now + (ttlMs - 30_000L).coerceAtLeast(30_000L)
            )
            signedUrlCache[cacheKey] = entry
            Result.success(entry)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Downloads a PDF or text document via signed B2 URL into private app cache for native rendering.
     */
    suspend fun downloadPreviewToCache(fileId: String, fileName: String): Result<File> =
        withContext(Dispatchers.IO) {
            val safeId = fileId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
            val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
                .replace(Regex("[^a-z0-9]"), "")
                .take(8)
                .ifBlank { "bin" }
            val cacheDir = File(appContext.cacheDir, "skyvault_previews").apply { mkdirs() }
            val cachedFile = File(cacheDir, "$safeId.$ext")
            if (cachedFile.exists() && cachedFile.length() > 0L) {
                return@withContext Result.success(cachedFile)
            }

            val signedRes = getSignedPreviewUrl(fileId = fileId, thumbnail = false)
            val signed = signedRes.getOrElse { return@withContext Result.failure(it) }

            try {
                val req = Request.Builder().url(signed.url).get().build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        return@withContext Result.failure(IOException("Preview fetch failed (HTTP ${resp.code})"))
                    }
                    val length = resp.body?.contentLength() ?: -1L
                    if (length > MAX_INLINE_CACHE_BYTES) {
                        return@withContext Result.failure(IOException("File is larger than 40 MB; download to view."))
                    }
                    val input = resp.body?.byteStream()
                        ?: return@withContext Result.failure(IOException("Empty preview response"))
                    val tmpFile = File(cacheDir, "$safeId.$ext.tmp")
                    FileOutputStream(tmpFile).use { out ->
                        val buf = ByteArray(32 * 1024)
                        var copied = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n == -1) break
                            copied += n
                            if (copied > MAX_INLINE_CACHE_BYTES) {
                                tmpFile.delete()
                                return@withContext Result.failure(IOException("File exceeds 40 MB inline preview limit."))
                            }
                            out.write(buf, 0, n)
                        }
                    }
                    tmpFile.renameTo(cachedFile)
                }
                Result.success(cachedFile)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    /**
     * Fetches a short-lived B2 presigned GET URL and downloads directly into the device Downloads/SkyVault folder.
     */
    suspend fun downloadFileToDevice(
        fileId: String,
        fallbackName: String,
        mimeType: String
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!isServerConfigured()) {
            return@withContext Result.failure(
                IllegalStateException("Set your B2 Signing Server URL in Settings to download binary files from Backblaze B2.")
            )
        }
        try {
            val token = getBearerToken()
            val body = JSONObject().apply {
                put("fileId", fileId)
                put("asAttachment", true)
            }
            val signed = postAuthorizedJson("${getServerBaseUrl()}/api/files/download-url", token, body)
            val downloadUrl = signed.getString("url")
            val resolvedName = signed.optString("fileName", fallbackName).ifBlank { fallbackName }
            val resolvedMime = signed.optString("mimeType", mimeType).ifBlank { "application/octet-stream" }

            val getReq = Request.Builder().url(downloadUrl).get().build()
            httpClient.newCall(getReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IOException("B2 download failed (HTTP ${resp.code})"))
                }
                val stream = resp.body?.byteStream()
                    ?: return@withContext Result.failure(IOException("Empty response body from B2"))

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, resolvedName)
                        put(MediaStore.Downloads.MIME_TYPE, resolvedMime)
                        put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/SkyVault")
                    }
                    val targetUri = appContext.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: return@withContext Result.failure(IOException("Unable to create file in Downloads"))
                    appContext.contentResolver.openOutputStream(targetUri)?.use { out ->
                        stream.copyTo(out)
                    }
                } else {
                    val dir = File(appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "SkyVault")
                    if (!dir.exists()) dir.mkdirs()
                    val outFile = File(dir, resolvedName)
                    FileOutputStream(outFile).use { out -> stream.copyTo(out) }
                }
            }
            Result.success(resolvedName)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Permanently purges every historical version of the given B2 object keys.
     */
    suspend fun permanentDeleteFromB2(objectKeys: List<String>): Result<Int> = withContext(Dispatchers.IO) {
        if (!isServerConfigured() || objectKeys.isEmpty()) return@withContext Result.success(0)
        try {
            val token = getBearerToken()
            var totalDeleted = 0
            // Server accepts up to 50 keys per request; chunk automatically for large folder purges
            objectKeys.distinct().chunked(50).forEach { chunk ->
                val body = JSONObject().apply {
                    put("objectKeys", JSONArray(chunk))
                }
                val resp = postAuthorizedJson("${getServerBaseUrl()}/api/files/permanent-delete", token, body)
                totalDeleted += resp.optInt("deletedVersions", 0)
            }
            Result.success(totalDeleted)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Registers a share token on the companion server so public /s/:token links can resolve safely.
     */
    suspend fun registerShareToken(
        fileId: String,
        token: String,
        previousToken: String? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (!isServerConfigured()) return@withContext Result.success(Unit)
        try {
            val idToken = getBearerToken()
            val body = JSONObject().apply {
                put("fileId", fileId)
                put("token", token)
                if (!previousToken.isNullOrBlank()) put("previousToken", previousToken)
            }
            postAuthorizedJson("${getServerBaseUrl()}/api/shares/register", idToken, body)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Removes a revoked share token from the server-side shareLinks index.
     */
    suspend fun revokeShareToken(token: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (!isServerConfigured() || token.isBlank()) return@withContext Result.success(Unit)
        try {
            val idToken = getBearerToken()
            val body = JSONObject().apply { put("token", token) }
            postAuthorizedJson("${getServerBaseUrl()}/api/shares/revoke", idToken, body)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Triggers server-side 30-day expired Trash purge (deletes all B2 versions + Firestore docs).
     */
    suspend fun purgeExpiredTrash(): Result<Int> = withContext(Dispatchers.IO) {
        if (!isServerConfigured()) return@withContext Result.success(0)
        try {
            val idToken = getBearerToken()
            val resp = postAuthorizedJson("${getServerBaseUrl()}/api/trash/purge-expired", idToken, JSONObject())
            Result.success(resp.optInt("purgedFiles", 0))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun postAuthorizedJson(url: String, token: String, payload: JSONObject): JSONObject {
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            val json = runCatching { JSONObject(raw) }.getOrNull()
            if (!resp.isSuccessful) {
                throw IOException(json?.optString("error") ?: "Signing server error (HTTP ${resp.code})")
            }
            return json ?: JSONObject()
        }
    }

    private fun formatDurationMs(ms: Long): String {
        val totalSecs = (ms / 1000L).coerceAtLeast(1L)
        val hours = totalSecs / 3600L
        val mins = (totalSecs % 3600L) / 60L
        val secs = totalSecs % 60L
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, mins, secs)
        } else {
            String.format(Locale.US, "%02d:%02d", mins, secs)
        }
    }

    companion object {
        private const val KEY_SERVER_URL = "b2_signing_server_url"
        private const val THUMBNAIL_MAX_PX = 480
        private const val MAX_INLINE_CACHE_BYTES = 40L * 1024L * 1024L
        const val MAX_SINGLE_PART_BYTES = 16L * 1024L * 1024L
    }
}

private class CountingUriRequestBody(
    private val context: Context,
    private val uri: Uri,
    private val contentType: String,
    private val contentLength: Long,
    private val onBytesWritten: (Long) -> Unit
) : RequestBody() {
    override fun contentType() = contentType.toMediaTypeOrNull()
    override fun contentLength() = contentLength

    override fun writeTo(sink: BufferedSink) {
        val stream = context.contentResolver.openInputStream(uri)
            ?: throw IOException("Cannot open file stream for upload")
        stream.use { input ->
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            var lastEmit = 0L
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                sink.write(buffer, 0, read)
                total += read
                val now = System.currentTimeMillis()
                if (now - lastEmit >= 160L || total == contentLength) {
                    lastEmit = now
                    onBytesWritten(total)
                }
            }
        }
    }
}

private class CountingByteArrayRequestBody(
    private val bytes: ByteArray,
    private val contentType: String,
    private val onBytesWritten: (Long) -> Unit
) : RequestBody() {
    override fun contentType() = contentType.toMediaTypeOrNull()
    override fun contentLength() = bytes.size.toLong()

    override fun writeTo(sink: BufferedSink) {
        val step = 64 * 1024
        var offset = 0
        var lastEmit = 0L
        while (offset < bytes.size) {
            val len = minOf(step, bytes.size - offset)
            sink.write(bytes, offset, len)
            offset += len
            val now = System.currentTimeMillis()
            if (now - lastEmit >= 160L || offset == bytes.size) {
                lastEmit = now
                onBytesWritten(offset.toLong())
            }
        }
    }
}
