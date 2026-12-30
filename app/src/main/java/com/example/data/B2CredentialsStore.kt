package com.example.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import org.json.JSONObject
import java.net.URI
import java.security.KeyStore
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class B2Credentials(
    val keyId: String,
    val appKey: String,
    val bucketName: String,
    val endpointUrl: String,
    val regionOverride: String = ""
) {
    val normalizedEndpoint: String
        get() = endpointUrl.trim().trimEnd('/')

    val normalizedBucket: String
        get() = bucketName.trim()

    val normalizedKeyId: String
        get() = keyId.trim()

    val normalizedAppKey: String
        get() = appKey.trim()

    val isComplete: Boolean
        get() = normalizedKeyId.isNotEmpty() &&
            normalizedAppKey.isNotEmpty() &&
            normalizedBucket.isNotEmpty() &&
            normalizedEndpoint.isNotEmpty()

    /**
     * Resolves the S3 signing region from explicit override or standard endpoint host formats
     * (Backblaze B2, Cloudflare R2 'auto', Oracle Cloud OCI, and generic S3).
     */
    val region: String
        get() {
            val explicit = regionOverride.trim().lowercase(Locale.US)
            if (explicit.isNotEmpty()) return explicit
            val host = runCatching { URI(normalizedEndpoint).host.orEmpty().lowercase(Locale.US) }
                .getOrDefault("")
            Regex("""^s3\.([a-z0-9-]+)\.backblazeb2\.com$""")
                .find(host)?.groupValues?.getOrNull(1)?.let { return it }
            if (host.endsWith(".r2.cloudflarestorage.com")) return "auto"
            Regex("""\.compat\.objectstorage\.([a-z0-9-]+)\.(?:oraclecloud\.com|(?:ds\.)?oci\.customer-oci\.com)$""")
                .find(host)?.groupValues?.getOrNull(1)?.let { return it }
            Regex("""^s3[.-]([a-z0-9-]+)\.""")
                .find(host)?.groupValues?.getOrNull(1)?.let { return it }
            return "us-west-004"
        }

    fun validate(): String? {
        if (normalizedKeyId.isEmpty()) return "Key ID is required."
        if (normalizedAppKey.isEmpty()) return "Application Key / Secret Key is required."
        if (normalizedBucket.isEmpty()) return "Bucket name is required."
        if (!normalizedBucket.matches(Regex("^[a-zA-Z0-9._-]{3,63}$"))) {
            return "Bucket name must be 3–63 letters, digits, dots, underscores, or hyphens."
        }
        if (normalizedEndpoint.isEmpty()) return "S3 Endpoint URL is required."
        val parsed = runCatching { URI(normalizedEndpoint) }.getOrNull()
            ?: return "S3 Endpoint URL is not a valid URL."
        val scheme = parsed.scheme?.lowercase(Locale.US)
        if (scheme != "https") {
            return "S3 Endpoint URL must use https:// (unencrypted http:// is blocked)."
        }
        if (parsed.host.isNullOrBlank()) {
            return "S3 Endpoint URL is missing a hostname."
        }
        return null
    }
}

/**
 * Encrypts Backblaze B2 S3 credentials on-device using a hardware-backed Android Keystore
 * AES-256-GCM secret key before persisting to private SharedPreferences.
 * Credentials are never hardcoded, logged, or backed up to cloud backup.
 */
class B2CredentialsStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): B2Credentials? {
        val blob = prefs.getString(KEY_ENCRYPTED_PAYLOAD, null) ?: return null
        return runCatching {
            val parts = blob.split(":")
            if (parts.size != 2) return null
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val cipherText = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
            val plainJson = String(cipher.doFinal(cipherText), Charsets.UTF_8)
            val json = JSONObject(plainJson)
            B2Credentials(
                keyId = json.optString("keyId", ""),
                appKey = json.optString("appKey", ""),
                bucketName = json.optString("bucketName", ""),
                endpointUrl = json.optString("endpointUrl", "")
            ).takeIf { it.isComplete }
        }.onFailure { err ->
            Log.w(TAG, "Unable to decrypt stored B2 credentials (key rotated or corrupted)", err)
        }.getOrNull()
    }

    fun save(credentials: B2Credentials): Result<Unit> {
        val validationError = credentials.validate()
        if (validationError != null) {
            return Result.failure(IllegalArgumentException(validationError))
        }
        return runCatching {
            val payload = JSONObject().apply {
                put("keyId", credentials.normalizedKeyId)
                put("appKey", credentials.normalizedAppKey)
                put("bucketName", credentials.normalizedBucket)
                put("endpointUrl", credentials.normalizedEndpoint)
            }.toString()

            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
            val iv = cipher.iv
            val encrypted = cipher.doFinal(payload.toByteArray(Charsets.UTF_8))
            val encoded = "${Base64.encodeToString(iv, Base64.NO_WRAP)}:${Base64.encodeToString(encrypted, Base64.NO_WRAP)}"
            prefs.edit().putString(KEY_ENCRYPTED_PAYLOAD, encoded).apply()
        }
    }

    fun clear() {
        prefs.edit().remove(KEY_ENCRYPTED_PAYLOAD).apply()
    }

    fun isConfigured(): Boolean = load() != null

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    companion object {
        private const val TAG = "B2CredentialsStore"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "skyvault_b2_aes256_gcm_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_LENGTH_BITS = 128
        const val PREFS_NAME = "skyvault_b2_secure_creds"
        private const val KEY_ENCRYPTED_PAYLOAD = "encrypted_b2_creds_v1"
    }
}
