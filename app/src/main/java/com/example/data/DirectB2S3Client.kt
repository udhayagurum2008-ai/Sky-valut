package com.example.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import android.util.Xml
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

enum class B2ConnectionStatus {
    IDLE,
    TESTING,
    CONNECTED,
    INVALID_CREDENTIALS,
    BUCKET_NOT_FOUND,
    NETWORK_ERROR
}

data class B2ConnectionTestResult(
    val status: B2ConnectionStatus,
    val message: String,
    val httpCode: Int? = null
)

data class B2ObjectEntry(
    val key: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
    val eTag: String?
)

data class DirectUploadProgress(
    val uploadedBytes: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Long,
    val currentPart: Int,
    val totalParts: Int
)

data class DirectUploadResult(
    val objectKey: String,
    val thumbnailKey: String?,
    val verifiedSizeBytes: Long,
    val durationLabel: String?,
    val pageCount: Int?
)

data class PersistedMultipartState(
    val fingerprint: String,
    val uploadId: String,
    val objectKey: String,
    val totalBytes: Long,
    val partSizeBytes: Long,
    val completedParts: MutableMap<Int, String> // partNumber -> ETag
)

/**
 * Direct S3-compatible Backblaze B2 client using AWS SigV4.
 * - Streams directly from Android ContentResolver URIs or private Files to B2 (zero internal copy).
 * - Uses single-part PUT for <= 10 MB and resumable 10 MB S3 Multipart Upload for > 10 MB.
 * - Persists UploadId + completed part ETags so paused/interrupted uploads resume seamlessly.
 * - Runs mandatory post-upload HEAD verification checking HTTP 200 + exact Content-Length.
 * - Generates 6-hour (21,600s) presigned GET URLs for direct video/audio streaming & "Open with".
 * - Lists bucket objects directly via ListObjectsV2 with full continuation-token pagination.
 */
class DirectB2S3Client(
    context: Context,
    private val cacheManager: VaultCacheManager
) {
    private val appContext = context.applicationContext
    private val resumePrefs = appContext.getSharedPreferences(RESUME_PREFS_NAME, Context.MODE_PRIVATE)

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(180, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    /**
     * Tests connectivity & credentials by sending SigV4-signed HEAD and ListObjectsV2 (max-keys=1).
     */
    suspend fun testConnection(credentials: B2Credentials): B2ConnectionTestResult = withContext(Dispatchers.IO) {
        val validationError = credentials.validate()
        if (validationError != null) {
            return@withContext B2ConnectionTestResult(B2ConnectionStatus.NETWORK_ERROR, validationError)
        }

        try {
            val headReq = B2SigV4Signer.buildSignedRequest(
                credentials = credentials,
                method = "HEAD",
                objectKey = null
            )
            client.newCall(headReq).execute().use { headResp ->
                when (headResp.code) {
                    200 -> {
                        // Also verify ListObjectsV2 permission (list-type=2&max-keys=1)
                        val listReq = B2SigV4Signer.buildSignedRequest(
                            credentials = credentials,
                            method = "GET",
                            objectKey = null,
                            queryParams = mapOf("list-type" to "2", "max-keys" to "1")
                        )
                        client.newCall(listReq).execute().use { listResp ->
                            when (listResp.code) {
                                200 -> B2ConnectionTestResult(
                                    status = B2ConnectionStatus.CONNECTED,
                                    message = "Connected to bucket \"${credentials.normalizedBucket}\" (${credentials.region})",
                                    httpCode = 200
                                )
                                401, 403 -> B2ConnectionTestResult(
                                    status = B2ConnectionStatus.INVALID_CREDENTIALS,
                                    message = "Invalid credentials or missing ListBucket permissions (HTTP ${listResp.code}).",
                                    httpCode = listResp.code
                                )
                                404 -> B2ConnectionTestResult(
                                    status = B2ConnectionStatus.BUCKET_NOT_FOUND,
                                    message = "Bucket \"${credentials.normalizedBucket}\" was not found at this endpoint.",
                                    httpCode = 404
                                )
                                else -> B2ConnectionTestResult(
                                    status = B2ConnectionStatus.NETWORK_ERROR,
                                    message = "Unexpected response from endpoint (HTTP ${listResp.code}).",
                                    httpCode = listResp.code
                                )
                            }
                        }
                    }
                    401, 403 -> B2ConnectionTestResult(
                        status = B2ConnectionStatus.INVALID_CREDENTIALS,
                        message = "Invalid Key ID, Application Key, or bucket permissions (HTTP ${headResp.code}).",
                        httpCode = headResp.code
                    )
                    404 -> B2ConnectionTestResult(
                        status = B2ConnectionStatus.BUCKET_NOT_FOUND,
                        message = "Bucket \"${credentials.normalizedBucket}\" not found (HTTP 404).",
                        httpCode = 404
                    )
                    else -> B2ConnectionTestResult(
                        status = B2ConnectionStatus.NETWORK_ERROR,
                        message = "Endpoint returned HTTP ${headResp.code}. Verify S3 Endpoint URL and region.",
                        httpCode = headResp.code
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: UnknownHostException) {
            B2ConnectionTestResult(
                status = B2ConnectionStatus.NETWORK_ERROR,
                message = "Network/endpoint error: Unable to resolve host. Check your S3 Endpoint URL and internet connection."
            )
        } catch (e: SSLException) {
            B2ConnectionTestResult(
                status = B2ConnectionStatus.NETWORK_ERROR,
                message = "Network/SSL error: Secure connection failed (${e.localizedMessage ?: "TLS handshake error"})."
            )
        } catch (e: SocketTimeoutException) {
            B2ConnectionTestResult(
                status = B2ConnectionStatus.NETWORK_ERROR,
                message = "Network timeout reaching endpoint. Please check your connection and try again."
            )
        } catch (e: IOException) {
            B2ConnectionTestResult(
                status = B2ConnectionStatus.NETWORK_ERROR,
                message = "Network/endpoint error: ${e.localizedMessage ?: "Connection failed"}."
            )
        } catch (e: Exception) {
            B2ConnectionTestResult(
                status = B2ConnectionStatus.NETWORK_ERROR,
                message = "Error testing connection: ${e.localizedMessage ?: "Unexpected error"}."
            )
        }
    }

    /**
     * Lists every object currently in the Backblaze B2 bucket using ListObjectsV2 with full
     * continuation-token pagination so SkyVault always reflects what is actually in B2.
     */
    suspend fun listAllObjects(
        credentials: B2Credentials,
        prefix: String? = null
    ): Result<List<B2ObjectEntry>> = withContext(Dispatchers.IO) {
        runCatching {
            val allEntries = mutableListOf<B2ObjectEntry>()
            var continuationToken: String? = null
            var pageGuard = 0

            while (pageGuard < 200) {
                currentCoroutineContext().ensureActive()
                pageGuard++

                val query = linkedMapOf(
                    "list-type" to "2",
                    "max-keys" to "1000"
                )
                if (!prefix.isNullOrEmpty()) {
                    query["prefix"] = prefix
                }
                if (!continuationToken.isNullOrEmpty()) {
                    query["continuation-token"] = continuationToken
                }

                val req = B2SigV4Signer.buildSignedRequest(
                    credentials = credentials,
                    method = "GET",
                    objectKey = null,
                    queryParams = query
                )
                client.newCall(req).execute().use { resp ->
                    val xmlBody = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        throw IOException("B2 ListObjectsV2 failed (HTTP ${resp.code}): ${extractS3ErrorMessage(xmlBody)}")
                    }
                    val page = parseListObjectsV2Xml(xmlBody)
                    allEntries.addAll(page.entries)
                    if (!page.isTruncated || page.nextContinuationToken.isNullOrBlank()) {
                        return@runCatching allEntries
                    }
                    continuationToken = page.nextContinuationToken
                }
            }
            allEntries
        }
    }

    /**
     * Streams a user-picked ContentResolver URI directly to Backblaze B2 without copying it
     * into app internal storage. Supports 10 MB resumable multipart uploads and mandatory
     * post-upload HEAD verification (HTTP 200 + exact Content-Length).
     */
    suspend fun uploadUriDirect(
        credentials: B2Credentials,
        uri: Uri,
        objectKey: String,
        mimeType: String,
        declaredSizeBytes: Long,
        onProgress: (DirectUploadProgress) -> Unit
    ): DirectUploadResult = withContext(Dispatchers.IO) {
        val exactSize = resolveExactUriSize(uri, declaredSizeBytes)
        if (exactSize < 0L) {
            throw IOException("Unable to determine exact file size for upload verification.")
        }

        val fingerprint = sha256Short("uri|${credentials.normalizedEndpoint}|${credentials.normalizedBucket}|$uri|$objectKey|$exactSize")
        val mediaMeta = extractUriMetadataSafe(uri, mimeType)

        if (exactSize <= MULTIPART_THRESHOLD_BYTES) {
            uploadSinglePart(
                credentials = credentials,
                objectKey = objectKey,
                mimeType = mimeType,
                exactSize = exactSize,
                payloadHash = B2SigV4Signer.UNSIGNED_PAYLOAD,
                openStream = {
                    appContext.contentResolver.openInputStream(uri)
                        ?: throw IOException("Unable to open selected file stream.")
                },
                onProgress = onProgress
            )
        } else {
            uploadMultipartResumable(
                credentials = credentials,
                fingerprint = fingerprint,
                objectKey = objectKey,
                mimeType = mimeType,
                exactSize = exactSize,
                openStreamAtOffset = { offset -> openUriStreamAtOffset(uri, offset) },
                onProgress = onProgress
            )
        }

        // Optional lightweight thumbnail uploaded to .skyvault_thumbs/; zero temp files left behind
        val thumbKey = if (mimeType.startsWith("image/") || mimeType.startsWith("video/")) {
            runCatching { uploadLightweightThumbnailFromUri(credentials, uri, mimeType, objectKey) }.getOrNull()
        } else null

        // MANDATORY POST-UPLOAD HEAD VERIFICATION (HTTP 200 + exact Content-Length)
        verifyObjectHead(credentials, objectKey, exactSize)

        DirectUploadResult(
            objectKey = objectKey,
            thumbnailKey = thumbKey,
            verifiedSizeBytes = exactSize,
            durationLabel = mediaMeta.durationLabel,
            pageCount = mediaMeta.pageCount
        )
    }

    /**
     * Streams a private local File (e.g., during "Move to cloud" migration) directly to Backblaze B2,
     * with resumable 10 MB multipart support and mandatory HEAD HTTP 200 + exact Content-Length check.
     */
    suspend fun uploadFileDirect(
        credentials: B2Credentials,
        sourceFile: File,
        objectKey: String,
        mimeType: String,
        onProgress: (DirectUploadProgress) -> Unit
    ): DirectUploadResult = withContext(Dispatchers.IO) {
        if (!sourceFile.exists() || !sourceFile.isFile) {
            throw IOException("Source file does not exist: ${sourceFile.name}")
        }
        val exactSize = sourceFile.length()
        val fingerprint = sha256Short("file|${credentials.normalizedEndpoint}|${credentials.normalizedBucket}|${sourceFile.canonicalPath}|$objectKey|$exactSize|${sourceFile.lastModified()}")

        if (exactSize <= MULTIPART_THRESHOLD_BYTES) {
            val exactHash = computeFileSha256Hex(sourceFile)
            uploadSinglePart(
                credentials = credentials,
                objectKey = objectKey,
                mimeType = mimeType,
                exactSize = exactSize,
                payloadHash = exactHash,
                openStream = { FileInputStream(sourceFile) },
                onProgress = onProgress
            )
        } else {
            uploadMultipartResumable(
                credentials = credentials,
                fingerprint = fingerprint,
                objectKey = objectKey,
                mimeType = mimeType,
                exactSize = exactSize,
                openStreamAtOffset = { offset ->
                    FileInputStream(sourceFile).apply {
                        if (offset > 0L) channel.position(offset)
                    }
                },
                onProgress = onProgress
            )
        }

        // MANDATORY POST-UPLOAD HEAD VERIFICATION (HTTP 200 + exact Content-Length)
        verifyObjectHead(credentials, objectKey, exactSize)

        DirectUploadResult(
            objectKey = objectKey,
            thumbnailKey = null,
            verifiedSizeBytes = exactSize,
            durationLabel = null,
            pageCount = null
        )
    }

    /**
     * Verifies via AWS SigV4 HEAD request that the uploaded object exists (HTTP 200)
     * and its remote Content-Length equals [expectedSizeBytes].
     */
    suspend fun verifyObjectHead(
        credentials: B2Credentials,
        objectKey: String,
        expectedSizeBytes: Long
    ) = withContext(Dispatchers.IO) {
        val headReq = B2SigV4Signer.buildSignedRequest(
            credentials = credentials,
            method = "HEAD",
            objectKey = objectKey
        )
        client.newCall(headReq).execute().use { resp ->
            if (resp.code != 200) {
                throw IOException("B2 verification failed: HEAD returned HTTP ${resp.code} for \"$objectKey\".")
            }
            val remoteLength = resp.header("Content-Length")?.toLongOrNull()
                ?: throw IOException("B2 verification failed: missing Content-Length header on HEAD response.")
            if (remoteLength != expectedSizeBytes) {
                throw IOException(
                    "B2 size verification mismatch for \"$objectKey\": expected $expectedSizeBytes bytes, B2 has $remoteLength bytes."
                )
            }
        }
    }

    /**
     * Generates a 6-hour (21,600s) presigned GET URL for direct streaming in VideoView/MediaPlayer
     * and external players via "Open with" (e.g., VLC).
     */
    fun presignGetUrl(
        credentials: B2Credentials,
        objectKey: String,
        expiresSeconds: Long = DEFAULT_STREAM_EXPIRY_SECONDS,
        asAttachment: Boolean = false,
        fileName: String? = null,
        mimeType: String? = null
    ): String {
        val disposition = if (asAttachment && !fileName.isNullOrBlank()) {
            val safeName = fileName.replace("\"", "_")
            "attachment; filename=\"$safeName\""
        } else null
        return B2SigV4Signer.presignGetUrl(
            credentials = credentials,
            objectKey = objectKey,
            expiresSeconds = expiresSeconds,
            responseContentDisposition = disposition,
            responseContentType = mimeType?.takeIf { it.isNotBlank() }
        )
    }

    /**
     * Creates a zero-byte S3 folder placeholder object (key ending with '/').
     */
    suspend fun createFolderMarker(credentials: B2Credentials, folderKey: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cleanKey = folderKey.trim('/').let { if (it.isEmpty()) return@runCatching else "$it/" }
                val emptyBody = ByteArray(0).toRequestBody("application/x-directory".toMediaTypeOrNull())
                val req = B2SigV4Signer.buildSignedRequest(
                    credentials = credentials,
                    method = "PUT",
                    objectKey = cleanKey,
                    extraHeaders = mapOf("Content-Type" to "application/x-directory"),
                    body = emptyBody,
                    payloadHash = B2SigV4Signer.EMPTY_PAYLOAD_HASH
                )
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IOException("Failed to create B2 folder (HTTP ${resp.code}): ${extractS3ErrorMessage(resp.body?.string().orEmpty())}")
                    }
                }
            }
        }

    /**
     * Renames or moves an object in B2 via server-side CopyObject, verifies HEAD on the new key,
     * and deletes the old key only after confirmation.
     */
    suspend fun copyAndDeleteObject(
        credentials: B2Credentials,
        sourceKey: String,
        destKey: String,
        expectedSizeBytes: Long? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (sourceKey == destKey) return@runCatching
            val copySource = "/${B2SigV4Signer.rfc3986Encode(credentials.normalizedBucket)}/${B2SigV4Signer.encodeObjectKeyPath(sourceKey)}"
            val emptyBody = ByteArray(0).toRequestBody(null)
            val copyReq = B2SigV4Signer.buildSignedRequest(
                credentials = credentials,
                method = "PUT",
                objectKey = destKey,
                extraHeaders = mapOf("x-amz-copy-source" to copySource),
                body = emptyBody,
                payloadHash = B2SigV4Signer.EMPTY_PAYLOAD_HASH
            )
            client.newCall(copyReq).execute().use { resp ->
                val bodyText = resp.body?.string().orEmpty()
                if (!resp.isSuccessful || bodyText.contains("<Error>")) {
                    throw IOException("B2 copy failed (HTTP ${resp.code}): ${extractS3ErrorMessage(bodyText)}")
                }
            }
            if (expectedSizeBytes != null && expectedSizeBytes >= 0L) {
                verifyObjectHead(credentials, destKey, expectedSizeBytes)
            }
            deleteObjectAllVersions(credentials, sourceKey).getOrThrow()
        }
    }

    /**
     * Permanently deletes an object (and ALL versions on versioned providers like Backblaze B2).
     * Skips ListObjectVersions on Cloudflare R2 where versioning is unimplemented.
     */
    suspend fun deleteObjectAllVersions(credentials: B2Credentials, objectKey: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val isR2 = credentials.normalizedEndpoint.contains(".r2.cloudflarestorage.com", ignoreCase = true)
                val versions = if (isR2) emptyList() else listVersionsForExactKey(credentials, objectKey)
                if (versions.isEmpty()) {
                    val delReq = B2SigV4Signer.buildSignedRequest(
                        credentials = credentials,
                        method = "DELETE",
                        objectKey = objectKey
                    )
                    client.newCall(delReq).execute().use { resp ->
                        if (!resp.isSuccessful && resp.code != 404) {
                            throw IOException("Cloud delete failed (HTTP ${resp.code})")
                        }
                    }
                    return@runCatching
                }

                // Batch delete versions (up to 1000 per request)
                versions.chunked(500).forEach { batch ->
                    val xml = buildDeleteObjectsXml(batch)
                    val xmlBytes = xml.toByteArray(Charsets.UTF_8)
                    val md5Base64 = android.util.Base64.encodeToString(
                        MessageDigest.getInstance("MD5").digest(xmlBytes),
                        android.util.Base64.NO_WRAP
                    )
                    val req = B2SigV4Signer.buildSignedRequest(
                        credentials = credentials,
                        method = "POST",
                        objectKey = null,
                        queryParams = mapOf("delete" to ""),
                        extraHeaders = mapOf(
                            "Content-Type" to "application/xml",
                            "Content-MD5" to md5Base64
                        ),
                        body = xmlBytes.toRequestBody("application/xml".toMediaTypeOrNull()),
                        payloadHash = B2SigV4Signer.sha256Hex(xmlBytes)
                    )
                    client.newCall(req).execute().use { resp ->
                        val body = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful || body.contains("<Error>")) {
                            throw IOException("Cloud batch version delete failed (HTTP ${resp.code}): ${extractS3ErrorMessage(body)}")
                        }
                    }
                }
            }
        }

    /**
     * Downloads a B2 object into the unified 200 MB LRU preview cache (for PDF/text rendering).
     */
    suspend fun downloadToPreviewCache(
        credentials: B2Credentials,
        objectKey: String,
        cacheId: String,
        fileName: String
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val target = cacheManager.previewFileFor(cacheId, fileName)
            if (target.exists() && target.length() > 0L) {
                cacheManager.touch(target)
                return@runCatching target
            }

            val tmp = File(target.parentFile, "${target.name}.tmp_${System.nanoTime()}")
            try {
                val signedUrl = presignGetUrl(credentials, objectKey)
                val req = okhttp3.Request.Builder().url(signedUrl).get().build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IOException("Failed to fetch preview from B2 (HTTP ${resp.code})")
                    }
                    val stream = resp.body?.byteStream() ?: throw IOException("Empty B2 preview response")
                    FileOutputStream(tmp).use { out ->
                        stream.copyTo(out, bufferSize = 64 * 1024)
                    }
                }
                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
                cacheManager.touch(target)
                cacheManager.enforceLruCap()
                target
            } finally {
                if (tmp.exists()) {
                    runCatching { tmp.delete() }
                }
            }
        }
    }

    /**
     * Streams a B2 object directly to Android's public Downloads/SkyVault folder using MediaStore.
     */
    suspend fun downloadToDevice(
        credentials: B2Credentials,
        objectKey: String,
        fileName: String,
        mimeType: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val signedUrl = presignGetUrl(
                credentials = credentials,
                objectKey = objectKey,
                asAttachment = true,
                fileName = fileName,
                mimeType = mimeType
            )
            val req = okhttp3.Request.Builder().url(signedUrl).get().build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("B2 download failed (HTTP ${resp.code})")
                }
                val bodyStream = resp.body?.byteStream() ?: throw IOException("Empty B2 download stream")
                val cleanName = fileName.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "skyvault_download" }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, cleanName)
                        put(MediaStore.Downloads.MIME_TYPE, mimeType.ifBlank { "application/octet-stream" })
                        put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/SkyVault")
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                    val resolver = appContext.contentResolver
                    val outUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: throw IOException("Unable to create download entry in MediaStore")
                    try {
                        resolver.openOutputStream(outUri)?.use { out ->
                            bodyStream.copyTo(out, bufferSize = 64 * 1024)
                        } ?: throw IOException("Unable to open MediaStore output stream")
                        values.clear()
                        values.put(MediaStore.Downloads.IS_PENDING, 0)
                        resolver.update(outUri, values, null, null)
                    } catch (e: Exception) {
                        resolver.delete(outUri, null, null)
                        throw e
                    }
                    cleanName
                } else {
                    @Suppress("DEPRECATION")
                    val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "SkyVault")
                    dir.mkdirs()
                    val dest = File(dir, cleanName)
                    FileOutputStream(dest).use { out -> bodyStream.copyTo(out, bufferSize = 64 * 1024) }
                    cleanName
                }
            }
        }
    }

    /**
     * Uploads an already-encrypted small byte blob (e.g., encrypted thumbnail or encrypted index manifest)
     * using opaque `application/octet-stream` content type.
     */
    suspend fun putRawBytes(
        credentials: B2Credentials,
        objectKey: String,
        bytes: ByteArray,
        contentType: String = "application/octet-stream"
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val req = B2SigV4Signer.buildSignedRequest(
                credentials = credentials,
                method = "PUT",
                objectKey = objectKey,
                extraHeaders = mapOf("Content-Type" to contentType),
                body = bytes.toRequestBody(contentType.toMediaTypeOrNull()),
                payloadHash = B2SigV4Signer.sha256Hex(bytes)
            )
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val err = resp.body?.string().orEmpty()
                    throw IOException("Cloud upload failed (HTTP ${resp.code}): ${extractS3ErrorMessage(err)}")
                }
            }
        }
    }

    /**
     * Downloads raw bytes for an encrypted object. Returns `null` if the object returns HTTP 404.
     */
    suspend fun getRawBytes(
        credentials: B2Credentials,
        objectKey: String
    ): Result<ByteArray?> = withContext(Dispatchers.IO) {
        runCatching {
            val req = B2SigV4Signer.buildSignedRequest(
                credentials = credentials,
                method = "GET",
                objectKey = objectKey
            )
            client.newCall(req).execute().use { resp ->
                if (resp.code == 404) return@runCatching null
                if (!resp.isSuccessful) {
                    val err = resp.body?.string().orEmpty()
                    throw IOException("Cloud download failed (HTTP ${resp.code}): ${extractS3ErrorMessage(err)}")
                }
                resp.body?.bytes() ?: ByteArray(0)
            }
        }
    }

    /**
     * Streams an encrypted `.enc` object directly to a private staging file (never exposing plaintext or URLs).
     */
    suspend fun downloadRawToFile(
        credentials: B2Credentials,
        objectKey: String,
        destFile: File
    ): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val req = B2SigV4Signer.buildSignedRequest(
                credentials = credentials,
                method = "GET",
                objectKey = objectKey
            )
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val err = resp.body?.string().orEmpty()
                    throw IOException("Encrypted download failed (HTTP ${resp.code}): ${extractS3ErrorMessage(err)}")
                }
                val stream = resp.body?.byteStream() ?: throw IOException("Empty cloud response stream")
                destFile.parentFile?.mkdirs()
                val tmp = File(destFile.parentFile, "${destFile.name}.tmp_${System.nanoTime()}")
                try {
                    val written = FileOutputStream(tmp).use { out ->
                        val count = stream.copyTo(out, bufferSize = 64 * 1024)
                        out.flush()
                        count
                    }
                    if (!tmp.renameTo(destFile)) {
                        tmp.copyTo(destFile, overwrite = true)
                        tmp.delete()
                    }
                    written
                } finally {
                    if (tmp.exists()) runCatching { tmp.delete() }
                }
            }
        }
    }

    fun generateThumbnailBytesFromUri(uri: Uri, mimeType: String): ByteArray? = runCatching {
        when {
            mimeType.startsWith("image/") -> decodeScaledImageJpeg(uri)
            mimeType.startsWith("video/") -> decodeVideoFrameJpeg(uri)
            else -> null
        }
    }.getOrNull()

    fun extractDurationLabelFromUri(uri: Uri, mimeType: String): String? =
        extractUriMetadataSafe(uri, mimeType).durationLabel

    fun resolveExactUriSizePublic(uri: Uri, fallbackSize: Long): Long =
        resolveExactUriSize(uri, fallbackSize)

    /**
     * Aborts an in-progress persisted multipart upload if the user cancels the transfer.
     */
    suspend fun abortResumableUpload(credentials: B2Credentials, uriOrPathKey: String, objectKey: String, totalBytes: Long) =
        withContext(Dispatchers.IO) {
            val fingerprint = sha256Short("uri|${credentials.normalizedEndpoint}|${credentials.normalizedBucket}|$uriOrPathKey|$objectKey|$totalBytes")
            val state = loadResumeState(fingerprint) ?: return@withContext
            runCatching {
                val abortReq = B2SigV4Signer.buildSignedRequest(
                    credentials = credentials,
                    method = "DELETE",
                    objectKey = state.objectKey,
                    queryParams = mapOf("uploadId" to state.uploadId)
                )
                client.newCall(abortReq).execute().close()
            }
            clearResumeState(fingerprint)
        }

    // --- Single-Part & Resumable Multipart Internals ---

    private suspend fun uploadSinglePart(
        credentials: B2Credentials,
        objectKey: String,
        mimeType: String,
        exactSize: Long,
        payloadHash: String = B2SigV4Signer.UNSIGNED_PAYLOAD,
        openStream: () -> InputStream,
        onProgress: (DirectUploadProgress) -> Unit
    ) {
        val startedAt = System.currentTimeMillis()
        val streamingBody = StreamingSliceRequestBody(
            contentType = mimeType,
            sliceLength = exactSize,
            openStream = openStream,
            onBytesWritten = { sent ->
                val elapsedMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
                val speed = (sent * 1000L) / elapsedMs
                onProgress(
                    DirectUploadProgress(
                        uploadedBytes = sent.coerceAtMost(exactSize),
                        totalBytes = exactSize,
                        speedBytesPerSec = speed,
                        currentPart = 1,
                        totalParts = 1
                    )
                )
            }
        )

        val req = B2SigV4Signer.buildSignedRequest(
            credentials = credentials,
            method = "PUT",
            objectKey = objectKey,
            extraHeaders = mapOf("Content-Type" to mimeType.ifBlank { "application/octet-stream" }),
            body = streamingBody,
            payloadHash = payloadHash
        )

        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                val errBody = resp.body?.string().orEmpty()
                throw IOException("Cloud upload failed (HTTP ${resp.code}): ${extractS3ErrorMessage(errBody)}")
            }
        }
    }

    private fun computeFileSha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private suspend fun uploadMultipartResumable(
        credentials: B2Credentials,
        fingerprint: String,
        objectKey: String,
        mimeType: String,
        exactSize: Long,
        openStreamAtOffset: (Long) -> InputStream,
        onProgress: (DirectUploadProgress) -> Unit
    ) {
        val partSize = MULTIPART_PART_SIZE_BYTES
        val totalParts = ((exactSize + partSize - 1L) / partSize).toInt().coerceAtLeast(1)

        var state = loadResumeState(fingerprint)?.takeIf {
            it.objectKey == objectKey && it.totalBytes == exactSize && it.partSizeBytes == partSize
        }

        if (state == null) {
            val uploadId = initiateMultipartUpload(credentials, objectKey, mimeType)
            state = PersistedMultipartState(
                fingerprint = fingerprint,
                uploadId = uploadId,
                objectKey = objectKey,
                totalBytes = exactSize,
                partSizeBytes = partSize,
                completedParts = linkedMapOf()
            )
            saveResumeState(state)
        }

        val sessionStartMs = System.currentTimeMillis()
        var alreadyUploadedBytes = state.completedParts.keys.sumOf { partNum ->
            val offset = (partNum - 1L) * partSize
            minOf(partSize, exactSize - offset).coerceAtLeast(0L)
        }
        var bytesUploadedThisRun = 0L

        for (partNumber in 1..totalParts) {
            currentCoroutineContext().ensureActive()
            if (state.completedParts.containsKey(partNumber)) {
                onProgress(
                    DirectUploadProgress(
                        uploadedBytes = alreadyUploadedBytes.coerceAtMost(exactSize),
                        totalBytes = exactSize,
                        speedBytesPerSec = 0L,
                        currentPart = partNumber,
                        totalParts = totalParts
                    )
                )
                continue
            }

            val offset = (partNumber - 1L) * partSize
            val length = minOf(partSize, exactSize - offset)

            val partBody = StreamingSliceRequestBody(
                contentType = "application/octet-stream",
                sliceLength = length,
                openStream = { openStreamAtOffset(offset) },
                onBytesWritten = { sentInPart ->
                    val currentTotal = (alreadyUploadedBytes + sentInPart).coerceAtMost(exactSize)
                    val elapsedMs = (System.currentTimeMillis() - sessionStartMs).coerceAtLeast(1L)
                    val speed = ((bytesUploadedThisRun + sentInPart) * 1000L) / elapsedMs
                    onProgress(
                        DirectUploadProgress(
                            uploadedBytes = currentTotal,
                            totalBytes = exactSize,
                            speedBytesPerSec = speed,
                            currentPart = partNumber,
                            totalParts = totalParts
                        )
                    )
                }
            )

            val partReq = B2SigV4Signer.buildSignedRequest(
                credentials = credentials,
                method = "PUT",
                objectKey = objectKey,
                queryParams = mapOf(
                    "partNumber" to partNumber.toString(),
                    "uploadId" to state.uploadId
                ),
                body = partBody,
                payloadHash = B2SigV4Signer.UNSIGNED_PAYLOAD
            )

            val eTag = client.newCall(partReq).execute().use { resp ->
                if (resp.code == 404) {
                    // UploadId expired or aborted remotely; clear persisted resume state so next retry starts fresh
                    clearResumeState(fingerprint)
                    throw IOException("Multipart upload session expired (HTTP 404). Tap retry to restart.")
                }
                if (!resp.isSuccessful) {
                    val errText = resp.body?.string().orEmpty()
                    throw IOException("Part $partNumber/$totalParts failed (HTTP ${resp.code}): ${extractS3ErrorMessage(errText)}")
                }
                resp.header("ETag")?.trim()
                    ?: throw IOException("Missing ETag header from B2 for part $partNumber")
            }

            state.completedParts[partNumber] = eTag
            saveResumeState(state)
            alreadyUploadedBytes += length
            bytesUploadedThisRun += length
        }

        // CompleteMultipartUpload
        val completeXml = buildString {
            append("<CompleteMultipartUpload>")
            state.completedParts.entries.sortedBy { it.key }.forEach { (partNum, tag) ->
                val cleanTag = tag.trim('"')
                append("<Part><PartNumber>").append(partNum).append("</PartNumber>")
                append("<ETag>\"").append(escapeXml(cleanTag)).append("\"</ETag></Part>")
            }
            append("</CompleteMultipartUpload>")
        }
        val completeBytes = completeXml.toByteArray(Charsets.UTF_8)
        val completeReq = B2SigV4Signer.buildSignedRequest(
            credentials = credentials,
            method = "POST",
            objectKey = objectKey,
            queryParams = mapOf("uploadId" to state.uploadId),
            extraHeaders = mapOf("Content-Type" to "application/xml"),
            body = completeBytes.toRequestBody("application/xml".toMediaTypeOrNull()),
            payloadHash = B2SigV4Signer.sha256Hex(completeBytes)
        )
        client.newCall(completeReq).execute().use { resp ->
            val respBody = resp.body?.string().orEmpty()
            if (!resp.isSuccessful || respBody.contains("<Error>")) {
                throw IOException("CompleteMultipartUpload failed (HTTP ${resp.code}): ${extractS3ErrorMessage(respBody)}")
            }
        }
        clearResumeState(fingerprint)
    }

    private fun initiateMultipartUpload(
        credentials: B2Credentials,
        objectKey: String,
        mimeType: String
    ): String {
        val emptyBody = ByteArray(0).toRequestBody(null)
        val req = B2SigV4Signer.buildSignedRequest(
            credentials = credentials,
            method = "POST",
            objectKey = objectKey,
            queryParams = mapOf("uploads" to ""),
            extraHeaders = mapOf("Content-Type" to mimeType.ifBlank { "application/octet-stream" }),
            body = emptyBody,
            payloadHash = B2SigV4Signer.EMPTY_PAYLOAD_HASH
        )
        client.newCall(req).execute().use { resp ->
            val xml = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("InitiateMultipartUpload failed (HTTP ${resp.code}): ${extractS3ErrorMessage(xml)}")
            }
            return parseXmlTag(xml, "UploadId")
                ?: throw IOException("InitiateMultipartUpload response missing UploadId")
        }
    }

    /**
     * Generates a lightweight JPEG thumbnail in memory (or deletes any temporary file in finally)
     * and uploads it to .skyvault_thumbs/<safeKey>.jpg for Data Saver grids.
     */
    private fun uploadLightweightThumbnailFromUri(
        credentials: B2Credentials,
        uri: Uri,
        mimeType: String,
        objectKey: String
    ): String? {
        var tempFile: File? = null
        try {
            val jpegBytes: ByteArray? = when {
                mimeType.startsWith("image/") -> decodeScaledImageJpeg(uri)
                mimeType.startsWith("video/") -> decodeVideoFrameJpeg(uri)
                else -> null
            }
            if (jpegBytes == null || jpegBytes.isEmpty()) return null

            val thumbKey = thumbnailKeyFor(objectKey)
            val req = B2SigV4Signer.buildSignedRequest(
                credentials = credentials,
                method = "PUT",
                objectKey = thumbKey,
                extraHeaders = mapOf("Content-Type" to "image/jpeg"),
                body = jpegBytes.toRequestBody("image/jpeg".toMediaTypeOrNull()),
                payloadHash = B2SigV4Signer.sha256Hex(jpegBytes)
            )
            client.newCall(req).execute().use { resp ->
                return if (resp.isSuccessful) thumbKey else null
            }
        } catch (e: Exception) {
            Log.d(TAG, "Skipping optional thumbnail for $objectKey: ${e.message}")
            return null
        } finally {
            // Guarantee no temporary files ever remain after upload
            tempFile?.let { f ->
                if (f.exists()) runCatching { f.delete() }
            }
        }
    }

    private fun decodeScaledImageJpeg(uri: Uri): ByteArray? {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        appContext.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, boundsOpts)
        }
        val maxDim = maxOf(boundsOpts.outWidth, boundsOpts.outHeight)
        if (maxDim <= 0) return null
        var sample = 1
        while (maxDim / sample > 480) sample *= 2
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = appContext.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: return null
        return try {
            ByteArrayOutputStream().use { baos ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 76, baos)
                baos.toByteArray()
            }
        } finally {
            bmp.recycle()
        }
    }

    private fun decodeVideoFrameJpeg(uri: Uri): ByteArray? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(appContext, uri)
            val frame = retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: return null
            try {
                val scaled = scaleDownBitmap(frame, 480)
                try {
                    ByteArrayOutputStream().use { baos ->
                        scaled.compress(Bitmap.CompressFormat.JPEG, 76, baos)
                        baos.toByteArray()
                    }
                } finally {
                    if (scaled !== frame) scaled.recycle()
                }
            } finally {
                frame.recycle()
            }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun scaleDownBitmap(bitmap: Bitmap, maxDim: Int): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= maxDim && h <= maxDim) return bitmap
        val ratio = maxDim.toFloat() / maxOf(w, h).toFloat()
        return Bitmap.createScaledBitmap(bitmap, (w * ratio).toInt().coerceAtLeast(1), (h * ratio).toInt().coerceAtLeast(1), true)
    }

    private data class UriMediaMeta(val durationLabel: String? = null, val pageCount: Int? = null)

    private fun extractUriMetadataSafe(uri: Uri, mimeType: String): UriMediaMeta {
        if (mimeType.startsWith("video/") || mimeType.startsWith("audio/")) {
            val retriever = MediaMetadataRetriever()
            return try {
                retriever.setDataSource(appContext, uri)
                val durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                val label = durMs?.takeIf { it > 0L }?.let { ms ->
                    val totalSec = ms / 1000L
                    val mins = totalSec / 60L
                    val secs = totalSec % 60L
                    String.format(Locale.US, "%d:%02d", mins, secs)
                }
                UriMediaMeta(durationLabel = label)
            } catch (_: Exception) {
                UriMediaMeta()
            } finally {
                runCatching { retriever.release() }
            }
        }
        return UriMediaMeta()
    }

    private fun resolveExactUriSize(uri: Uri, fallbackSize: Long): Long {
        // 1. Try ParcelFileDescriptor.statSize (most accurate for exact bytes)
        runCatching {
            appContext.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                if (pfd.statSize >= 0L) return pfd.statSize
            }
        }
        // 2. Try OpenableColumns.SIZE
        runCatching {
            appContext.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (idx >= 0 && !c.isNull(idx)) {
                        val s = c.getLong(idx)
                        if (s >= 0L) return s
                    }
                }
            }
        }
        // 3. Stream-count exact bytes without writing anything to disk
        runCatching {
            appContext.contentResolver.openInputStream(uri)?.use { stream ->
                val buf = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = stream.read(buf)
                    if (n <= 0) break
                    total += n
                }
                return total
            }
        }
        return fallbackSize
    }

    private fun openUriStreamAtOffset(uri: Uri, offset: Long): InputStream {
        val stream = appContext.contentResolver.openInputStream(uri)
            ?: throw IOException("Unable to reopen selected file URI for upload part.")
        if (offset <= 0L) return stream
        if (stream is FileInputStream) {
            runCatching {
                stream.channel.position(offset)
                return stream
            }
        }
        // Fallback exact skip for non-FileInputStream providers
        var remaining = offset
        val skipBuf = ByteArray(32 * 1024)
        while (remaining > 0L) {
            val skipped = stream.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                val read = stream.read(skipBuf, 0, minOf(skipBuf.size.toLong(), remaining).toInt())
                if (read <= 0) {
                    stream.close()
                    throw IOException("Unexpected EOF while seeking URI stream to offset $offset")
                }
                remaining -= read
            }
        }
        return stream
    }

    // --- Version Listing & XML Parsing ---

    private data class VersionRef(val key: String, val versionId: String)

    private fun listVersionsForExactKey(credentials: B2Credentials, objectKey: String): List<VersionRef> {
        val versions = mutableListOf<VersionRef>()
        var keyMarker: String? = null
        var versionIdMarker: String? = null
        var pageGuard = 0

        while (pageGuard < 200) {
            pageGuard++
            val query = linkedMapOf(
                "versions" to "",
                "prefix" to objectKey
            )
            if (!keyMarker.isNullOrEmpty()) query["key-marker"] = keyMarker
            if (!versionIdMarker.isNullOrEmpty()) query["version-id-marker"] = versionIdMarker

            val req = B2SigV4Signer.buildSignedRequest(
                credentials = credentials,
                method = "GET",
                objectKey = null,
                queryParams = query
            )
            client.newCall(req).execute().use { resp ->
                if (resp.code in listOf(400, 401, 403, 404, 501)) return emptyList()
                if (!resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    throw IOException("Cloud ListObjectVersions failed (HTTP ${resp.code}): ${extractS3ErrorMessage(body)}")
                }
                val xml = resp.body?.string().orEmpty()
                val parser = Xml.newPullParser()
                parser.setInput(xml.reader())
                var inVersionOrMarker = false
                var currentTag: String? = null
                var curKey: String? = null
                var curVersionId: String? = null
                var isTruncated = false
                var nextKeyMarker: String? = null
                var nextVersionIdMarker: String? = null

                var event = parser.eventType
                while (event != XmlPullParser.END_DOCUMENT) {
                    when (event) {
                        XmlPullParser.START_TAG -> {
                            val name = parser.name
                            if (name == "Version" || name == "DeleteMarker") {
                                inVersionOrMarker = true
                                curKey = null
                                curVersionId = null
                            } else {
                                currentTag = name
                            }
                        }
                        XmlPullParser.TEXT -> {
                            val text = parser.text ?: ""
                            if (inVersionOrMarker) {
                                when (currentTag) {
                                    "Key" -> curKey = (curKey ?: "") + text
                                    "VersionId" -> curVersionId = (curVersionId ?: "") + text
                                }
                            } else {
                                when (currentTag) {
                                    "IsTruncated" -> if (text.equals("true", ignoreCase = true)) isTruncated = true
                                    "NextKeyMarker" -> nextKeyMarker = (nextKeyMarker ?: "") + text
                                    "NextVersionIdMarker" -> nextVersionIdMarker = (nextVersionIdMarker ?: "") + text
                                }
                            }
                        }
                        XmlPullParser.END_TAG -> {
                            val name = parser.name
                            if (name == "Version" || name == "DeleteMarker") {
                                if (curKey == objectKey && !curVersionId.isNullOrBlank()) {
                                    versions.add(VersionRef(curKey, curVersionId))
                                }
                                inVersionOrMarker = false
                            }
                            currentTag = null
                        }
                    }
                    event = parser.next()
                }
                if (!isTruncated || nextKeyMarker.isNullOrBlank()) {
                    return versions
                }
                keyMarker = nextKeyMarker
                versionIdMarker = nextVersionIdMarker
            }
        }
        return versions
    }

    private fun buildDeleteObjectsXml(items: List<VersionRef>): String = buildString {
        append("<Delete><Quiet>true</Quiet>")
        items.forEach { ref ->
            append("<Object><Key>").append(escapeXml(ref.key)).append("</Key>")
            if (ref.versionId.isNotBlank() && ref.versionId != "null") {
                append("<VersionId>").append(escapeXml(ref.versionId)).append("</VersionId>")
            }
            append("</Object>")
        }
        append("</Delete>")
    }

    private data class ListV2Page(
        val entries: List<B2ObjectEntry>,
        val isTruncated: Boolean,
        val nextContinuationToken: String?
    )

    private fun parseListObjectsV2Xml(xml: String): ListV2Page {
        val entries = mutableListOf<B2ObjectEntry>()
        var isTruncated = false
        var nextToken: String? = null

        val parser = Xml.newPullParser()
        parser.setInput(xml.reader())

        var inContents = false
        var currentTag: String? = null
        var key: String? = null
        var sizeStr: String? = null
        var lastModifiedStr: String? = null
        var eTag: String? = null

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    val name = parser.name
                    if (name == "Contents") {
                        inContents = true
                        key = null
                        sizeStr = null
                        lastModifiedStr = null
                        eTag = null
                    } else {
                        currentTag = name
                    }
                }
                XmlPullParser.TEXT -> {
                    val text = parser.text ?: ""
                    if (inContents) {
                        when (currentTag) {
                            "Key" -> key = (key ?: "") + text
                            "Size" -> sizeStr = (sizeStr ?: "") + text
                            "LastModified" -> lastModifiedStr = (lastModifiedStr ?: "") + text
                            "ETag" -> eTag = (eTag ?: "") + text
                        }
                    } else {
                        when (currentTag) {
                            "IsTruncated" -> if (text.equals("true", ignoreCase = true)) isTruncated = true
                            "NextContinuationToken" -> nextToken = (nextToken ?: "") + text
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name == "Contents" && inContents) {
                        val finalKey = key
                        if (!finalKey.isNullOrEmpty()) {
                            entries.add(
                                B2ObjectEntry(
                                    key = finalKey,
                                    sizeBytes = sizeStr?.trim()?.toLongOrNull() ?: 0L,
                                    lastModifiedMs = parseIso8601Date(lastModifiedStr?.trim()),
                                    eTag = eTag?.trim()?.trim('"')
                                )
                            )
                        }
                        inContents = false
                    }
                    currentTag = null
                }
            }
            event = parser.next()
        }

        return ListV2Page(entries = entries, isTruncated = isTruncated, nextContinuationToken = nextToken)
    }

    private fun parseIso8601Date(value: String?): Long {
        if (value.isNullOrBlank()) return System.currentTimeMillis()
        val formats = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'"
        )
        for (pattern in formats) {
            runCatching {
                val sdf = SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                return sdf.parse(value)?.time ?: System.currentTimeMillis()
            }
        }
        return System.currentTimeMillis()
    }

    private fun parseXmlTag(xml: String, tagName: String): String? {
        val regex = Regex("<$tagName>([^<]+)</$tagName>")
        return regex.find(xml)?.groupValues?.getOrNull(1)?.trim()
    }

    private fun extractS3ErrorMessage(xml: String): String {
        val code = parseXmlTag(xml, "Code")
        val msg = parseXmlTag(xml, "Message")
        return when {
            code != null && msg != null -> "$code: $msg"
            msg != null -> msg
            code != null -> code
            else -> xml.take(160).ifBlank { "Unknown S3 error" }
        }
    }

    private fun escapeXml(input: String): String =
        input
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")

    // --- Persisted Multipart Resume State ---

    private fun loadResumeState(fingerprint: String): PersistedMultipartState? {
        val raw = resumePrefs.getString(fingerprint, null) ?: return null
        return runCatching {
            val json = JSONObject(raw)
            val partsArr = json.optJSONArray("parts") ?: JSONArray()
            val map = linkedMapOf<Int, String>()
            for (i in 0 until partsArr.length()) {
                val obj = partsArr.getJSONObject(i)
                map[obj.getInt("n")] = obj.getString("etag")
            }
            PersistedMultipartState(
                fingerprint = fingerprint,
                uploadId = json.getString("uploadId"),
                objectKey = json.getString("objectKey"),
                totalBytes = json.getLong("totalBytes"),
                partSizeBytes = json.getLong("partSizeBytes"),
                completedParts = map
            )
        }.getOrNull()
    }

    private fun saveResumeState(state: PersistedMultipartState) {
        val partsArr = JSONArray()
        state.completedParts.forEach { (num, etag) ->
            partsArr.put(JSONObject().put("n", num).put("etag", etag))
        }
        val json = JSONObject()
            .put("uploadId", state.uploadId)
            .put("objectKey", state.objectKey)
            .put("totalBytes", state.totalBytes)
            .put("partSizeBytes", state.partSizeBytes)
            .put("parts", partsArr)
        resumePrefs.edit().putString(state.fingerprint, json.toString()).apply()
    }

    private fun clearResumeState(fingerprint: String) {
        resumePrefs.edit().remove(fingerprint).apply()
    }

    private fun sha256Short(input: String): String =
        B2SigV4Signer.sha256Hex(input.toByteArray(Charsets.UTF_8)).take(32)

    /**
     * Zero-copy OkHttp RequestBody that streams an exact byte slice straight from an InputStream
     * without allocating a multi-megabyte byte array or writing to internal storage.
     */
    private class StreamingSliceRequestBody(
        private val contentType: String,
        private val sliceLength: Long,
        private val openStream: () -> InputStream,
        private val onBytesWritten: (Long) -> Unit
    ) : RequestBody() {
        override fun contentType() = (contentType.ifBlank { "application/octet-stream" }).toMediaTypeOrNull()

        override fun contentLength(): Long = sliceLength

        override fun writeTo(sink: BufferedSink) {
            val buffer = ByteArray(64 * 1024)
            var remaining = sliceLength
            var sent = 0L
            var lastEmitMs = 0L

            openStream().use { input ->
                while (remaining > 0L) {
                    val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                    val read = input.read(buffer, 0, toRead)
                    if (read <= 0) {
                        throw IOException("Unexpected end of stream after $sent of $sliceLength bytes")
                    }
                    sink.write(buffer, 0, read)
                    remaining -= read
                    sent += read

                    val now = System.currentTimeMillis()
                    if (now - lastEmitMs >= 120L || remaining == 0L) {
                        lastEmitMs = now
                        onBytesWritten(sent)
                    }
                }
            }
        }
    }

    companion object {
        private const val TAG = "DirectB2S3Client"
        private const val RESUME_PREFS_NAME = "skyvault_b2_multipart_resume"
        const val MULTIPART_PART_SIZE_BYTES: Long = 10L * 1024L * 1024L // 10 MB parts
        const val MULTIPART_THRESHOLD_BYTES: Long = 10L * 1024L * 1024L // Single-part <= 10 MB
        const val DEFAULT_STREAM_EXPIRY_SECONDS: Long = 21_600L // 6 hours
        const val THUMBNAIL_PREFIX = ".skyvault_thumbs/"

        fun thumbnailKeyFor(objectKey: String): String {
            val safe = B2SigV4Signer.sha256Hex(objectKey.toByteArray(Charsets.UTF_8)).take(32)
            return "$THUMBNAIL_PREFIX$safe.jpg"
        }
    }
}
