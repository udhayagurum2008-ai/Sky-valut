package com.example.data

import java.net.URI
import java.util.Locale

/**
 * Supported zero-knowledge storage providers inside SkyVault's multi-cloud free pool.
 *
 * Safe caps leave headroom below each provider's free-tier limit so users are not
 * unexpectedly billed or suspended (Oracle Cloud deletes objects over 20 GB post-trial).
 */
enum class CloudProvider(
    val displayName: String,
    val shortName: String,
    val freeLimitBytes: Long,
    val safeCapBytes: Long,
    val defaultRegion: String,
    val endpointHint: String,
    val signupNote: String
) {
    LOCAL_VAULT(
        displayName = "On-Device Encrypted Vault",
        shortName = "On-Device",
        freeLimitBytes = 0L,
        safeCapBytes = 0L,
        defaultRegion = "local",
        endpointHint = "",
        signupNote = "Encrypted locally with AES-256-GCM inside SkyVault's private storage."
    ),
    ORACLE_OCI(
        displayName = "Oracle Cloud Object Storage",
        shortName = "Oracle",
        freeLimitBytes = 20_000_000_000L, // 20 GB Always Free
        safeCapBytes = 19_000_000_000L,   // 19.0 GB safe cap
        defaultRegion = "ap-mumbai-1",
        endpointHint = "https://<namespace>.compat.objectstorage.ap-mumbai-1.oraclecloud.com",
        signupNote = "20 GB Always Free (50k req/mo). Requires card check at sign-up; keep active so idle ≥30d accounts aren't reclaimed."
    ),
    BACKBLAZE_B2(
        displayName = "Backblaze B2",
        shortName = "Backblaze B2",
        freeLimitBytes = 10_000_000_000L, // 10 GB Free
        safeCapBytes = 9_500_000_000L,    // 9.5 GB safe cap
        defaultRegion = "us-west-004",
        endpointHint = "https://s3.us-west-004.backblazeb2.com",
        signupNote = "10 GB free, free API calls, free egress up to 3× stored data. Use a non-master bucket-scoped Read/Write App Key."
    ),
    CLOUDFLARE_R2(
        displayName = "Cloudflare R2",
        shortName = "Cloudflare R2",
        freeLimitBytes = 10_000_000_000L, // 10 GB-mo Free
        safeCapBytes = 9_500_000_000L,    // 9.5 GB safe cap
        defaultRegion = "auto",
        endpointHint = "https://<account-id>.r2.cloudflarestorage.com",
        signupNote = "10 GB/mo free, zero egress fees, 1M Class A & 10M Class B free ops."
    );

    val isRemoteCloud: Boolean get() = this != LOCAL_VAULT

    companion object {
        val remoteProviders: List<CloudProvider> = listOf(ORACLE_OCI, BACKBLAZE_B2, CLOUDFLARE_R2)
        const val TOTAL_SAFE_FREE_POOL_BYTES: Long = 38_000_000_000L // 19 + 9.5 + 9.5 GB
        const val TOTAL_NOMINAL_FREE_POOL_BYTES: Long = 40_000_000_000L // 20 + 10 + 10 GB

        fun fromStorageKey(name: String?): CloudProvider =
            entries.firstOrNull { it.name == name } ?: LOCAL_VAULT
    }
}

/**
 * Provider-agnostic S3-compatible account credentials.
 * Converts seamlessly to [B2Credentials] so our existing SigV4 signer & OkHttp client
 * work identically across Backblaze B2, Cloudflare R2, and Oracle Cloud Object Storage.
 */
data class CloudAccountConfig(
    val provider: CloudProvider,
    val keyId: String,
    val secretKey: String,
    val bucketName: String,
    val endpointUrl: String,
    val regionOverride: String = "",
    val safeCapBytes: Long = provider.safeCapBytes,
    val enabled: Boolean = true
) {
    val normalizedEndpoint: String get() = endpointUrl.trim().trimEnd('/')
    val normalizedBucket: String get() = bucketName.trim()
    val normalizedKeyId: String get() = keyId.trim()
    val normalizedSecretKey: String get() = secretKey.trim()

    val isComplete: Boolean
        get() = provider.isRemoteCloud &&
            normalizedKeyId.isNotEmpty() &&
            normalizedSecretKey.isNotEmpty() &&
            normalizedBucket.isNotEmpty() &&
            normalizedEndpoint.isNotEmpty()

    val resolvedRegion: String
        get() {
            val explicit = regionOverride.trim().lowercase(Locale.US)
            if (explicit.isNotEmpty()) return explicit
            val host = runCatching { URI(normalizedEndpoint).host.orEmpty().lowercase(Locale.US) }.getOrDefault("")
            return inferRegionFromHost(provider, host)
        }

    fun toB2Credentials(): B2Credentials = B2Credentials(
        keyId = normalizedKeyId,
        appKey = normalizedSecretKey,
        bucketName = normalizedBucket,
        endpointUrl = normalizedEndpoint,
        regionOverride = resolvedRegion
    )

    fun validate(): String? {
        if (!provider.isRemoteCloud) return "Select a remote cloud storage provider."
        if (normalizedKeyId.isEmpty()) return "Access Key / Key ID is required."
        if (normalizedSecretKey.isEmpty()) return "Secret Key / Application Key is required."
        if (normalizedBucket.isEmpty()) return "Bucket name is required."
        if (!normalizedBucket.matches(Regex("^[a-zA-Z0-9._-]{3,63}$"))) {
            return "Bucket name must be 3–63 letters, digits, dots, underscores, or hyphens."
        }
        if (normalizedEndpoint.isEmpty()) return "S3 Endpoint URL is required."
        val parsed = runCatching { URI(normalizedEndpoint) }.getOrNull()
            ?: return "S3 Endpoint URL is invalid."
        if (!parsed.scheme.equals("https", ignoreCase = true)) {
            return "HTTPS is strictly required for S3 endpoints (plain HTTP is blocked)."
        }
        if (parsed.host.isNullOrBlank()) {
            return "S3 Endpoint URL is missing a hostname."
        }
        if (safeCapBytes <= 0L) {
            return "Safe storage cap must be greater than zero."
        }
        return null
    }

    companion object {
        fun inferRegionFromHost(provider: CloudProvider, host: String): String {
            // Backblaze B2: s3.us-west-004.backblazeb2.com
            Regex("""^s3\.([a-z0-9-]+)\.backblazeb2\.com$""").find(host)?.groupValues?.getOrNull(1)?.let { return it }
            // Cloudflare R2: <accountid>.r2.cloudflarestorage.com (including jurisdiction subdomains)
            if (host.endsWith(".r2.cloudflarestorage.com")) return "auto"
            // Oracle OCI (both traditional oraclecloud.com and new oci.customer-oci.com dedicated endpoints)
            Regex("""\.compat\.objectstorage\.([a-z0-9-]+)\.(?:oraclecloud\.com|(?:ds\.)?oci\.customer-oci\.com)$""")
                .find(host)?.groupValues?.getOrNull(1)?.let { return it }
            // Generic AWS / S3-compatible
            Regex("""^s3[.-]([a-z0-9-]+)\.""").find(host)?.groupValues?.getOrNull(1)?.let { return it }
            return provider.defaultRegion
        }
    }
}

data class ProviderPoolStatus(
    val provider: CloudProvider,
    val isConfigured: Boolean,
    val isEnabled: Boolean,
    val bucketName: String,
    val usedBytes: Long,
    val safeCapBytes: Long,
    val freeLimitBytes: Long,
    val fileCount: Int,
    val lastTestStatus: B2ConnectionStatus = B2ConnectionStatus.IDLE,
    val lastTestMessage: String? = null
) {
    val remainingSafeBytes: Long get() = (safeCapBytes - usedBytes).coerceAtLeast(0L)
    val usedFraction: Float
        get() = if (safeCapBytes <= 0L) 0f else (usedBytes.toDouble() / safeCapBytes.toDouble()).toFloat().coerceIn(0f, 1f)
}

/**
 * Routes new encrypted uploads automatically to the configured remote provider
 * with the most safe free headroom remaining — ensuring users stay safely inside
 * Oracle (19 GB cap), Backblaze B2 (9.5 GB cap), and Cloudflare R2 (9.5 GB cap) = 38 GB free pool.
 */
object MultiCloudRouter {

    fun selectUploadProvider(
        accounts: Map<CloudProvider, CloudAccountConfig>,
        usedBytesByProvider: Map<CloudProvider, Long>,
        requiredEncryptedBytes: Long
    ): CloudAccountConfig? {
        val candidates = accounts.values.filter { cfg ->
            cfg.provider.isRemoteCloud &&
                cfg.enabled &&
                cfg.isComplete &&
                cfg.validate() == null
        }
        if (candidates.isEmpty()) return null

        return candidates
            .map { cfg ->
                val used = usedBytesByProvider[cfg.provider] ?: 0L
                val remaining = cfg.safeCapBytes - used
                cfg to remaining
            }
            .filter { (_, remaining) -> remaining >= requiredEncryptedBytes }
            .maxByOrNull { (_, remaining) -> remaining }
            ?.first
    }

    fun selectPrimaryIndexProvider(
        accounts: Map<CloudProvider, CloudAccountConfig>
    ): CloudAccountConfig? {
        val priority = listOf(CloudProvider.CLOUDFLARE_R2, CloudProvider.BACKBLAZE_B2, CloudProvider.ORACLE_OCI)
        return priority.firstNotNullOfOrNull { p ->
            accounts[p]?.takeIf { it.enabled && it.isComplete && it.validate() == null }
        }
    }

    fun totalSafePoolBytes(accounts: Map<CloudProvider, CloudAccountConfig>): Long {
        val configured = accounts.values.filter { it.provider.isRemoteCloud && it.enabled && it.isComplete }
        return if (configured.isEmpty()) {
            CloudProvider.TOTAL_SAFE_FREE_POOL_BYTES
        } else {
            configured.sumOf { it.safeCapBytes }
        }
    }
}
