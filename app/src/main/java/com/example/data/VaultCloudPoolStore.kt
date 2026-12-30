package com.example.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts all connected multi-cloud storage credentials (Oracle OCI, Backblaze B2, Cloudflare R2)
 * on-device inside Android Keystore (AES-256-GCM). Automatically migrates any legacy single-bucket
 * Backblaze B2 entry from [B2CredentialsStore] without losing user configuration.
 */
class VaultCloudPoolStore(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val legacyB2Store = B2CredentialsStore(appContext)

    fun loadAll(): Map<CloudProvider, CloudAccountConfig> {
        val blob = prefs.getString(KEY_POOL_PAYLOAD, null)
        val loaded = if (blob != null) {
            runCatching {
                val parts = blob.split(":")
                if (parts.size != 2) return@runCatching emptyMap<CloudProvider, CloudAccountConfig>()
                val iv = Base64.decode(parts[0], Base64.NO_WRAP)
                val cipherText = Base64.decode(parts[1], Base64.NO_WRAP)
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
                val json = JSONArray(String(cipher.doFinal(cipherText), Charsets.UTF_8))
                val result = linkedMapOf<CloudProvider, CloudAccountConfig>()
                for (i in 0 until json.length()) {
                    val obj = json.getJSONObject(i)
                    val provider = CloudProvider.fromStorageKey(obj.optString("provider"))
                    if (!provider.isRemoteCloud) continue
                    val cfg = CloudAccountConfig(
                        provider = provider,
                        keyId = obj.optString("keyId", ""),
                        secretKey = obj.optString("secretKey", ""),
                        bucketName = obj.optString("bucketName", ""),
                        endpointUrl = obj.optString("endpointUrl", ""),
                        regionOverride = obj.optString("regionOverride", ""),
                        safeCapBytes = obj.optLong("safeCapBytes", provider.safeCapBytes).coerceAtLeast(100_000_000L),
                        enabled = obj.optBoolean("enabled", true)
                    )
                    if (cfg.isComplete) {
                        result[provider] = cfg
                    }
                }
                result
            }.onFailure { err ->
                Log.w(TAG, "Unable to decrypt stored multi-cloud pool credentials", err)
            }.getOrDefault(emptyMap())
        } else {
            emptyMap()
        }

        if (loaded.isNotEmpty()) return loaded

        // Seamless one-time migration from legacy single-B2 store
        val legacy = legacyB2Store.load() ?: return emptyMap()
        val migrated = CloudAccountConfig(
            provider = CloudProvider.BACKBLAZE_B2,
            keyId = legacy.normalizedKeyId,
            secretKey = legacy.normalizedAppKey,
            bucketName = legacy.normalizedBucket,
            endpointUrl = legacy.normalizedEndpoint,
            regionOverride = legacy.regionOverride,
            safeCapBytes = CloudProvider.BACKBLAZE_B2.safeCapBytes,
            enabled = true
        )
        val map = mapOf(CloudProvider.BACKBLAZE_B2 to migrated)
        persist(map)
        return map
    }

    fun saveAccount(config: CloudAccountConfig): Result<Map<CloudProvider, CloudAccountConfig>> {
        val validationError = config.validate()
        if (validationError != null) {
            return Result.failure(IllegalArgumentException(validationError))
        }
        return runCatching {
            val next = loadAll().toMutableMap()
            next[config.provider] = config
            persist(next).getOrThrow()
            next.toMap()
        }
    }

    fun removeAccount(provider: CloudProvider): Result<Map<CloudProvider, CloudAccountConfig>> =
        runCatching {
            val next = loadAll().toMutableMap()
            next.remove(provider)
            if (provider == CloudProvider.BACKBLAZE_B2) {
                legacyB2Store.clear()
            }
            persist(next).getOrThrow()
            next.toMap()
        }

    fun setProviderEnabled(provider: CloudProvider, enabled: Boolean): Result<Map<CloudProvider, CloudAccountConfig>> =
        runCatching {
            val next = loadAll().toMutableMap()
            val existing = next[provider] ?: return@runCatching next.toMap()
            next[provider] = existing.copy(enabled = enabled)
            persist(next).getOrThrow()
            next.toMap()
        }

    fun clearAll() {
        prefs.edit().remove(KEY_POOL_PAYLOAD).apply()
        legacyB2Store.clear()
    }

    private fun persist(accounts: Map<CloudProvider, CloudAccountConfig>): Result<Unit> = runCatching {
        val array = JSONArray()
        accounts.values.forEach { cfg ->
            if (!cfg.provider.isRemoteCloud || !cfg.isComplete) return@forEach
            array.put(
                JSONObject().apply {
                    put("provider", cfg.provider.name)
                    put("keyId", cfg.normalizedKeyId)
                    put("secretKey", cfg.normalizedSecretKey)
                    put("bucketName", cfg.normalizedBucket)
                    put("endpointUrl", cfg.normalizedEndpoint)
                    put("regionOverride", cfg.regionOverride)
                    put("safeCapBytes", cfg.safeCapBytes)
                    put("enabled", cfg.enabled)
                }
            )
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(array.toString().toByteArray(Charsets.UTF_8))
        val encoded = "${Base64.encodeToString(iv, Base64.NO_WRAP)}:${Base64.encodeToString(encrypted, Base64.NO_WRAP)}"
        val committed = prefs.edit().putString(KEY_POOL_PAYLOAD, encoded).commit()
        if (!committed) throw IllegalStateException("Failed to save encrypted cloud credentials.")
    }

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
        private const val TAG = "VaultCloudPoolStore"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "skyvault_pool_aes256_gcm_v2"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_LENGTH_BITS = 128
        const val PREFS_NAME = "skyvault_cloud_pool_v2"
        private const val KEY_POOL_PAYLOAD = "encrypted_pool_v2"
    }
}
