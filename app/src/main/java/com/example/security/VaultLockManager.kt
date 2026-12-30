package com.example.security

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import com.example.crypto.VaultCryptoEngine
import org.json.JSONObject
import java.security.KeyStore
import java.util.Arrays
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class AutoLockTimeout(val label: String, val timeoutMs: Long) {
    INSTANT("Immediately", 0L),
    ONE_MIN("After 1 minute", 60_000L),
    FIVE_MIN("After 5 minutes", 300_000L),
    NEVER("Only on restart", Long.MAX_VALUE)
}

/**
 * Pure-logic escalating brute-force lockout calculator (monotonic time, immune to clock changes).
 */
object LockoutPolicy {
    fun cooldownDurationMs(failedAttempts: Int): Long = when {
        failedAttempts < 5 -> 0L
        failedAttempts < 8 -> 30_000L
        failedAttempts < 10 -> 120_000L
        else -> 300_000L
    }

    fun remainingSeconds(lockoutUntilElapsedMs: Long, nowElapsedMs: Long): Long {
        val rem = lockoutUntilElapsedMs - nowElapsedMs
        return if (rem <= 0L) 0L else (rem + 999L) / 1000L
    }
}

/**
 * Manages the Zero-Knowledge Vault key bundle, in-memory DEK lifecycle, brute-force lockout,
 * optional hardware-backed Biometric Unlock, auto-lock timing, screenshot protection (`FLAG_SECURE`),
 * and smart auto-organize preference.
 *
 * Strictly zero plaintext DEK or Master Password is ever persisted to disk or logs.
 */
class VaultLockManager(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Volatile
    private var unlockedDek: ByteArray? = null

    @Volatile
    private var backgroundedAtElapsedMs: Long = 0L

    fun isVaultConfigured(): Boolean = loadKeyBundle() != null

    fun isUnlocked(): Boolean = unlockedDek != null

    fun getUnlockedDekCopy(): ByteArray? = unlockedDek?.copyOf()

    fun keyFingerprint(): String? = loadKeyBundle()?.keyFingerprint

    fun isFlagSecureEnabled(): Boolean = prefs.getBoolean(KEY_FLAG_SECURE, true)

    fun setFlagSecureEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_FLAG_SECURE, enabled).apply()
    }

    fun isAutoOrganizeEnabled(): Boolean = prefs.getBoolean(KEY_AUTO_ORGANIZE, true)

    fun setAutoOrganizeEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_ORGANIZE, enabled).apply()
    }

    fun isBiometricEnabled(): Boolean =
        prefs.getBoolean(KEY_BIOMETRIC_ENABLED, false) && prefs.contains(KEY_BIOMETRIC_DEK_BLOB)

    fun getAutoLockTimeout(): AutoLockTimeout {
        val raw = prefs.getString(KEY_AUTO_LOCK_TIMEOUT, AutoLockTimeout.INSTANT.name)
        return AutoLockTimeout.entries.firstOrNull { it.name == raw } ?: AutoLockTimeout.INSTANT
    }

    fun setAutoLockTimeout(timeout: AutoLockTimeout) {
        prefs.edit().putString(KEY_AUTO_LOCK_TIMEOUT, timeout.name).apply()
    }

    fun getFailedAttempts(): Int = prefs.getInt(KEY_FAILED_ATTEMPTS, 0)

    fun getRemainingLockoutSeconds(): Long {
        val until = prefs.getLong(KEY_LOCKOUT_UNTIL_ELAPSED, 0L)
        val now = SystemClock.elapsedRealtime()
        // Handle device reboot resetting elapsedRealtime below persisted timestamp
        if (until > now + MAX_LOCKOUT_MS + 60_000L) {
            prefs.edit().putLong(KEY_LOCKOUT_UNTIL_ELAPSED, 0L).apply()
            return 0L
        }
        return LockoutPolicy.remainingSeconds(until, now)
    }

    fun recordAppBackgrounded() {
        backgroundedAtElapsedMs = SystemClock.elapsedRealtime()
    }

    fun shouldLockOnResume(): Boolean {
        if (!isUnlocked()) return isVaultConfigured()
        val timeout = getAutoLockTimeout()
        if (timeout == AutoLockTimeout.NEVER) return false
        if (backgroundedAtElapsedMs <= 0L) return false
        val elapsed = (SystemClock.elapsedRealtime() - backgroundedAtElapsedMs).coerceAtLeast(0L)
        return elapsed >= timeout.timeoutMs
    }

    fun clearBackgroundTimestamp() {
        backgroundedAtElapsedMs = 0L
    }

    fun setupVault(masterPassword: String): Result<String> = runCatching {
        val setup = VaultCryptoEngine.setupNewVault(masterPassword)
        saveKeyBundle(setup.bundle)
        setUnlockedDek(setup.dek)
        resetLockout()
        setup.recoveryKeyFormatted
    }

    fun unlockWithPassword(masterPassword: String): Result<Unit> = runCatching {
        val remSec = getRemainingLockoutSeconds()
        if (remSec > 0L) {
            throw IllegalStateException("Too many wrong attempts. Try again in ${remSec}s.")
        }
        val bundle = loadKeyBundle()
            ?: throw IllegalStateException("Vault has not been initialized yet.")
        try {
            val dek = VaultCryptoEngine.unlockWithPassword(bundle, masterPassword)
            setUnlockedDek(dek)
            resetLockout()
        } catch (e: Exception) {
            registerFailedAttempt()
            throw IllegalArgumentException("Incorrect Master Password.")
        }
    }

    fun unlockWithRecoveryKey(recoveryKey: String): Result<Unit> = runCatching {
        val remSec = getRemainingLockoutSeconds()
        if (remSec > 0L) {
            throw IllegalStateException("Too many wrong attempts. Try again in ${remSec}s.")
        }
        val bundle = loadKeyBundle()
            ?: throw IllegalStateException("Vault has not been initialized yet.")
        try {
            val dek = VaultCryptoEngine.unlockWithRecoveryKey(bundle, recoveryKey)
            setUnlockedDek(dek)
            resetLockout()
        } catch (e: Exception) {
            registerFailedAttempt()
            throw IllegalArgumentException("Invalid Recovery Key. Check all 24 characters and try again.")
        }
    }

    fun changeMasterPassword(currentPassword: String, newPassword: String): Result<Unit> = runCatching {
        val remSec = getRemainingLockoutSeconds()
        if (remSec > 0L) {
            throw IllegalStateException("Too many wrong attempts. Try again in ${remSec}s.")
        }
        val bundle = loadKeyBundle()
            ?: throw IllegalStateException("Vault has not been initialized yet.")
        val dek = try {
            VaultCryptoEngine.unlockWithPassword(bundle, currentPassword)
        } catch (_: Exception) {
            registerFailedAttempt()
            throw IllegalArgumentException("Current Master Password is incorrect.")
        }
        try {
            val updated = VaultCryptoEngine.rewrapWithNewPassword(bundle, dek, newPassword)
            saveKeyBundle(updated)
            setUnlockedDek(dek.copyOf())
            resetLockout()
        } finally {
            VaultCryptoEngine.zeroOut(dek)
        }
    }

    fun resetPasswordWithRecoveryKey(recoveryKey: String, newPassword: String): Result<Unit> = runCatching {
        val remSec = getRemainingLockoutSeconds()
        if (remSec > 0L) {
            throw IllegalStateException("Too many wrong attempts. Try again in ${remSec}s.")
        }
        val bundle = loadKeyBundle()
            ?: throw IllegalStateException("Vault has not been initialized yet.")
        val dek = try {
            VaultCryptoEngine.unlockWithRecoveryKey(bundle, recoveryKey)
        } catch (_: Exception) {
            registerFailedAttempt()
            throw IllegalArgumentException("Invalid Recovery Key. Check all 24 characters and try again.")
        }
        try {
            val updated = VaultCryptoEngine.rewrapWithNewPassword(bundle, dek, newPassword)
            saveKeyBundle(updated)
            setUnlockedDek(dek.copyOf())
            resetLockout()
        } finally {
            VaultCryptoEngine.zeroOut(dek)
        }
    }

    /**
     * Zeroes the in-memory DEK immediately so decrypted data can never be accessed while locked.
     */
    fun lock() {
        synchronized(this) {
            unlockedDek?.let { Arrays.fill(it, 0.toByte()) }
            unlockedDek = null
        }
    }

    /**
     * Prepares a hardware-backed Cipher for BiometricPrompt CryptoObject authentication when
     * enabling or unlocking via Fingerprint/Face.
     */
    fun createBiometricEncryptCipher(): Result<Cipher> = runCatching {
        val key = getOrCreateBiometricKey(recreateIfInvalid = true)
        Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.ENCRYPT_MODE, key)
        }
    }

    fun createBiometricDecryptCipher(): Result<Cipher> = runCatching {
        val blob = prefs.getString(KEY_BIOMETRIC_DEK_BLOB, null)
            ?: throw IllegalStateException("Biometric unlock is not enabled.")
        val parts = blob.split(":")
        if (parts.size != 2) throw IllegalStateException("Biometric key blob is invalid.")
        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
        val key = getOrCreateBiometricKey(recreateIfInvalid = false)
        Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
        }
    }

    fun persistBiometricWrappedDek(authenticatedCipher: Cipher): Result<Unit> = runCatching {
        val dek = unlockedDek ?: throw IllegalStateException("Unlock your vault before enabling biometrics.")
        val encrypted = authenticatedCipher.doFinal(dek)
        val iv = authenticatedCipher.iv
        val encoded = "${Base64.encodeToString(iv, Base64.NO_WRAP)}:${Base64.encodeToString(encrypted, Base64.NO_WRAP)}"
        val committed = prefs.edit()
            .putString(KEY_BIOMETRIC_DEK_BLOB, encoded)
            .putBoolean(KEY_BIOMETRIC_ENABLED, true)
            .commit()
        if (!committed) throw IllegalStateException("Unable to persist biometric wrapper.")
    }

    fun unlockWithAuthenticatedBiometricCipher(authenticatedCipher: Cipher): Result<Unit> = runCatching {
        val blob = prefs.getString(KEY_BIOMETRIC_DEK_BLOB, null)
            ?: throw IllegalStateException("Biometric unlock is not enabled.")
        val parts = blob.split(":")
        if (parts.size != 2) throw IllegalStateException("Biometric data corrupted.")
        val cipherBytes = Base64.decode(parts[1], Base64.NO_WRAP)
        val dek = authenticatedCipher.doFinal(cipherBytes)
        var handedOff = false
        try {
            val bundle = loadKeyBundle() ?: throw IllegalStateException("Vault bundle missing.")
            val fp = VaultCryptoEngine.sha256Hex(dek).take(16)
            if (!fp.equals(bundle.keyFingerprint, ignoreCase = true)) {
                disableBiometricUnlock()
                throw SecurityException("Biometric key mismatch. Use Master Password.")
            }
            setUnlockedDek(dek)
            handedOff = true
            resetLockout()
        } finally {
            if (!handedOff) VaultCryptoEngine.zeroOut(dek)
        }
    }

    fun disableBiometricUnlock() {
        prefs.edit()
            .remove(KEY_BIOMETRIC_DEK_BLOB)
            .putBoolean(KEY_BIOMETRIC_ENABLED, false)
            .commit()
        runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (ks.containsAlias(BIOMETRIC_KEY_ALIAS)) ks.deleteEntry(BIOMETRIC_KEY_ALIAS)
        }
    }

    private fun getOrCreateBiometricKey(recreateIfInvalid: Boolean): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(BIOMETRIC_KEY_ALIAS, null) as? SecretKey
        if (existing != null) {
            if (!recreateIfInvalid) return existing
            // Ensure key is still usable when re-enabling
            try {
                Cipher.getInstance(TRANSFORMATION).init(Cipher.ENCRYPT_MODE, existing)
                return existing
            } catch (_: KeyPermanentlyInvalidatedException) {
                ks.deleteEntry(BIOMETRIC_KEY_ALIAS)
            }
        }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val builder = KeyGenParameterSpec.Builder(
            BIOMETRIC_KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        }
        gen.init(builder.build())
        return gen.generateKey()
    }

    private fun setUnlockedDek(newDek: ByteArray) {
        synchronized(this) {
            unlockedDek?.let { Arrays.fill(it, 0.toByte()) }
            unlockedDek = newDek
            backgroundedAtElapsedMs = 0L
        }
    }

    private fun registerFailedAttempt() {
        synchronized(this) {
            val fails = prefs.getInt(KEY_FAILED_ATTEMPTS, 0) + 1
            val cooldown = LockoutPolicy.cooldownDurationMs(fails)
            val editor = prefs.edit().putInt(KEY_FAILED_ATTEMPTS, fails)
            if (cooldown > 0L) {
                editor.putLong(KEY_LOCKOUT_UNTIL_ELAPSED, SystemClock.elapsedRealtime() + cooldown)
            }
            editor.commit()
        }
    }

    private fun resetLockout() {
        synchronized(this) {
            prefs.edit()
                .putInt(KEY_FAILED_ATTEMPTS, 0)
                .putLong(KEY_LOCKOUT_UNTIL_ELAPSED, 0L)
                .commit()
        }
    }

    private fun saveKeyBundle(bundle: VaultCryptoEngine.KeyBundle) {
        val json = JSONObject().apply {
            put("version", bundle.version)
            put("iterations", bundle.iterations)
            put("passwordSaltBase64", bundle.passwordSaltBase64)
            put("wrappedDekByPasswordBase64", bundle.wrappedDekByPasswordBase64)
            put("recoverySaltBase64", bundle.recoverySaltBase64)
            put("wrappedDekByRecoveryBase64", bundle.wrappedDekByRecoveryBase64)
            put("keyFingerprint", bundle.keyFingerprint)
        }
        val ok = prefs.edit().putString(KEY_BUNDLE_JSON, json.toString()).commit()
        if (!ok) throw IllegalStateException("Failed to persist vault key bundle.")
    }

    private fun loadKeyBundle(): VaultCryptoEngine.KeyBundle? {
        val raw = prefs.getString(KEY_BUNDLE_JSON, null) ?: return null
        return runCatching {
            val j = JSONObject(raw)
            VaultCryptoEngine.KeyBundle(
                version = j.optInt("version", 2),
                iterations = j.optInt("iterations", VaultCryptoEngine.PBKDF2_ITERATIONS),
                passwordSaltBase64 = j.getString("passwordSaltBase64"),
                wrappedDekByPasswordBase64 = j.getString("wrappedDekByPasswordBase64"),
                recoverySaltBase64 = j.getString("recoverySaltBase64"),
                wrappedDekByRecoveryBase64 = j.getString("wrappedDekByRecoveryBase64"),
                keyFingerprint = j.getString("keyFingerprint")
            )
        }.onFailure { err ->
            Log.w(TAG, "Failed to parse vault key bundle", err)
        }.getOrNull()
    }

    companion object {
        private const val TAG = "VaultLockManager"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val BIOMETRIC_KEY_ALIAS = "skyvault_biometric_dek_wrap_v2"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_LENGTH_BITS = 128
        private const val MAX_LOCKOUT_MS = 300_000L
        const val PREFS_NAME = "skyvault_security_v2"
        private const val KEY_BUNDLE_JSON = "key_bundle_v2"
        private const val KEY_BIOMETRIC_DEK_BLOB = "biometric_dek_blob_v2"
        private const val KEY_BIOMETRIC_ENABLED = "biometric_enabled_v2"
        private const val KEY_FLAG_SECURE = "flag_secure_v2"
        private const val KEY_AUTO_ORGANIZE = "auto_organize_v2"
        private const val KEY_AUTO_LOCK_TIMEOUT = "auto_lock_timeout_v2"
        private const val KEY_FAILED_ATTEMPTS = "failed_attempts_v2"
        private const val KEY_LOCKOUT_UNTIL_ELAPSED = "lockout_until_elapsed_v2"
    }
}
