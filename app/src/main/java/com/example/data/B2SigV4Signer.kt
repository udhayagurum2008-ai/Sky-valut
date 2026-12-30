package com.example.data

import okhttp3.Request
import okhttp3.RequestBody
import java.net.URI
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Pure Kotlin AWS Signature Version 4 (SigV4) signer for Backblaze B2 S3-compatible APIs.
 * Supports both Authorization-header signing (including UNSIGNED-PAYLOAD for zero-copy streaming)
 * and query-string presigned GET URLs (e.g., 6-hour streaming links for video players).
 */
object B2SigV4Signer {

    private val HEX_LOWER = charArrayOf('0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'a', 'b', 'c', 'd', 'e', 'f')
    private val HEX_UPPER = charArrayOf('0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'A', 'B', 'C', 'D', 'E', 'F')
    private const val SERVICE = "s3"
    private const val ALGORITHM = "AWS4-HMAC-SHA256"
    const val UNSIGNED_PAYLOAD = "UNSIGNED-PAYLOAD"
    const val EMPTY_PAYLOAD_HASH: String = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"

    /**
     * Builds and signs an OkHttp Request targeting path-style S3 URL:
     *   {endpoint}/{bucket}/{objectKey}?{queryParams}
     */
    fun buildSignedRequest(
        credentials: B2Credentials,
        method: String,
        objectKey: String? = null,
        queryParams: Map<String, String> = emptyMap(),
        extraHeaders: Map<String, String> = emptyMap(),
        body: RequestBody? = null,
        payloadHash: String = if (body == null) EMPTY_PAYLOAD_HASH else UNSIGNED_PAYLOAD
    ): Request {
        val endpointUri = URI(credentials.normalizedEndpoint)
        val hostHeader = buildHostHeader(endpointUri)
        val canonicalUri = buildCanonicalPath(credentials.normalizedBucket, objectKey)
        val canonicalQuery = buildCanonicalQuery(queryParams)

        val now = Date()
        val amzDate = amzDateFormat().format(now)
        val dateStamp = dateStampFormat().format(now)
        val region = credentials.region

        val headersToSign = sortedMapOf<String, String>(String.CASE_INSENSITIVE_ORDER).apply {
            put("host", hostHeader)
            put("x-amz-content-sha256", payloadHash)
            put("x-amz-date", amzDate)
            extraHeaders.forEach { (k, v) ->
                val lower = k.lowercase(Locale.US).trim()
                if (lower.isNotEmpty()) {
                    put(lower, v.trim())
                }
            }
        }

        val canonicalHeaders = StringBuilder()
        val signedHeadersList = mutableListOf<String>()
        headersToSign.forEach { (key, value) ->
            val lowerKey = key.lowercase(Locale.US)
            val normalizedVal = value.trim().replace(Regex("\\s+"), " ")
            canonicalHeaders.append(lowerKey).append(':').append(normalizedVal).append('\n')
            signedHeadersList.add(lowerKey)
        }
        val signedHeaders = signedHeadersList.joinToString(";")

        val canonicalRequest = buildString {
            append(method.uppercase(Locale.US)).append('\n')
            append(canonicalUri).append('\n')
            append(canonicalQuery).append('\n')
            append(canonicalHeaders).append('\n')
            append(signedHeaders).append('\n')
            append(payloadHash)
        }

        val credentialScope = "$dateStamp/$region/$SERVICE/aws4_request"
        val stringToSign = buildString {
            append(ALGORITHM).append('\n')
            append(amzDate).append('\n')
            append(credentialScope).append('\n')
            append(sha256Hex(canonicalRequest.toByteArray(Charsets.UTF_8)))
        }

        val signingKey = deriveSigningKey(credentials.normalizedAppKey, dateStamp, region, SERVICE)
        val signature = hmacSha256Hex(signingKey, stringToSign)
        val authorization = "$ALGORITHM Credential=${credentials.normalizedKeyId}/$credentialScope, SignedHeaders=$signedHeaders, Signature=$signature"

        val baseSchemeHost = buildBaseSchemeHost(endpointUri)
        val fullUrl = buildString {
            append(baseSchemeHost)
            append(canonicalUri)
            if (canonicalQuery.isNotEmpty()) {
                append('?').append(canonicalQuery)
            }
        }

        val requestBuilder = Request.Builder()
            .url(fullUrl)
            .method(method.uppercase(Locale.US), body)
            .header("Host", hostHeader)
            .header("x-amz-date", amzDate)
            .header("x-amz-content-sha256", payloadHash)
            .header("Authorization", authorization)

        extraHeaders.forEach { (k, v) ->
            if (!k.equals("Host", ignoreCase = true) &&
                !k.equals("x-amz-date", ignoreCase = true) &&
                !k.equals("x-amz-content-sha256", ignoreCase = true) &&
                !k.equals("Authorization", ignoreCase = true)
            ) {
                requestBuilder.header(k, v)
            }
        }

        return requestBuilder.build()
    }

    /**
     * Generates a SigV4 query-string presigned GET URL valid for [expiresSeconds]
     * (default 21,600 seconds = 6 hours) for direct streaming in SkyVault's player or VLC/"Open with".
     */
    fun presignGetUrl(
        credentials: B2Credentials,
        objectKey: String,
        expiresSeconds: Long = 21_600L,
        responseContentDisposition: String? = null,
        responseContentType: String? = null
    ): String {
        val clampedExpiry = expiresSeconds.coerceIn(60L, 604_800L)
        val endpointUri = URI(credentials.normalizedEndpoint)
        val hostHeader = buildHostHeader(endpointUri)
        val canonicalUri = buildCanonicalPath(credentials.normalizedBucket, objectKey)

        val now = Date()
        val amzDate = amzDateFormat().format(now)
        val dateStamp = dateStampFormat().format(now)
        val region = credentials.region
        val credentialScope = "$dateStamp/$region/$SERVICE/aws4_request"

        val queryParams = linkedMapOf(
            "X-Amz-Algorithm" to ALGORITHM,
            "X-Amz-Credential" to "${credentials.normalizedKeyId}/$credentialScope",
            "X-Amz-Date" to amzDate,
            "X-Amz-Expires" to clampedExpiry.toString(),
            "X-Amz-SignedHeaders" to "host"
        )
        if (!responseContentDisposition.isNullOrBlank()) {
            queryParams["response-content-disposition"] = responseContentDisposition
        }
        if (!responseContentType.isNullOrBlank()) {
            queryParams["response-content-type"] = responseContentType
        }

        val canonicalQuery = buildCanonicalQuery(queryParams)
        val canonicalHeaders = "host:$hostHeader\n"
        val canonicalRequest = buildString {
            append("GET\n")
            append(canonicalUri).append('\n')
            append(canonicalQuery).append('\n')
            append(canonicalHeaders).append('\n')
            append("host\n")
            append(UNSIGNED_PAYLOAD)
        }

        val stringToSign = buildString {
            append(ALGORITHM).append('\n')
            append(amzDate).append('\n')
            append(credentialScope).append('\n')
            append(sha256Hex(canonicalRequest.toByteArray(Charsets.UTF_8)))
        }

        val signingKey = deriveSigningKey(credentials.normalizedAppKey, dateStamp, region, SERVICE)
        val signature = hmacSha256Hex(signingKey, stringToSign)

        val baseSchemeHost = buildBaseSchemeHost(endpointUri)
        return "$baseSchemeHost$canonicalUri?$canonicalQuery&X-Amz-Signature=$signature"
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.toHex()
    }

    fun encodeObjectKeyPath(objectKey: String): String {
        val trimmed = objectKey.trimStart('/')
        if (trimmed.isEmpty()) return ""
        return trimmed.split('/').joinToString("/") { segment -> rfc3986Encode(segment) }
    }

    private fun buildCanonicalPath(bucketName: String, objectKey: String?): String {
        val encodedBucket = rfc3986Encode(bucketName)
        if (objectKey.isNullOrEmpty()) {
            return "/$encodedBucket"
        }
        return "/$encodedBucket/${encodeObjectKeyPath(objectKey)}"
    }

    private fun buildCanonicalQuery(params: Map<String, String>): String {
        if (params.isEmpty()) return ""
        return params.entries
            .map { (k, v) -> rfc3986Encode(k) to rfc3986Encode(v) }
            .sortedWith(compareBy<Pair<String, String>> { it.first }.thenBy { it.second })
            .joinToString("&") { (ek, ev) -> "$ek=$ev" }
    }

    private fun buildHostHeader(uri: URI): String {
        val host = uri.host.orEmpty().lowercase(Locale.US)
        val port = uri.port
        val isDefaultPort = port == -1 ||
            (uri.scheme.equals("https", ignoreCase = true) && port == 443) ||
            (uri.scheme.equals("http", ignoreCase = true) && port == 80)
        return if (isDefaultPort) host else "$host:$port"
    }

    private fun buildBaseSchemeHost(uri: URI): String {
        val scheme = uri.scheme?.lowercase(Locale.US) ?: "https"
        return "$scheme://${buildHostHeader(uri)}"
    }

    /**
     * Strict RFC 3986 URI percent-encoding required by AWS SigV4.
     * Unreserved characters: A-Z a-z 0-9 - _ . ~
     */
    fun rfc3986Encode(input: String): String {
        val bytes = input.toByteArray(Charsets.UTF_8)
        val out = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val code = b.toInt() and 0xFF
            val isUnreserved = (code in 'A'.code..'Z'.code) ||
                (code in 'a'.code..'z'.code) ||
                (code in '0'.code..'9'.code) ||
                code == '-'.code || code == '_'.code || code == '.'.code || code == '~'.code
            if (isUnreserved) {
                out.append(code.toChar())
            } else {
                out.append('%')
                out.append(HEX_UPPER[code ushr 4])
                out.append(HEX_UPPER[code and 0x0F])
            }
        }
        return out.toString()
    }

    private fun deriveSigningKey(secretKey: String, dateStamp: String, region: String, service: String): ByteArray {
        val kDate = hmacSha256("AWS4$secretKey".toByteArray(Charsets.UTF_8), dateStamp)
        val kRegion = hmacSha256(kDate, region)
        val kService = hmacSha256(kRegion, service)
        return hmacSha256(kService, "aws4_request")
    }

    private fun hmacSha256(key: ByteArray, data: String): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data.toByteArray(Charsets.UTF_8))
    }

    private fun hmacSha256Hex(key: ByteArray, data: String): String =
        hmacSha256(key, data).toHex()

    private fun ByteArray.toHex(): String {
        val sb = StringBuilder(size * 2)
        for (b in this) {
            val v = b.toInt() and 0xFF
            sb.append(HEX_LOWER[v ushr 4])
            sb.append(HEX_LOWER[v and 0x0F])
        }
        return sb.toString()
    }

    private fun amzDateFormat(): SimpleDateFormat =
        SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }

    private fun dateStampFormat(): SimpleDateFormat =
        SimpleDateFormat("yyyyMMdd", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
}
