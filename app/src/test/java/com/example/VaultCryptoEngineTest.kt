package com.example.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.GeneralSecurityException
import java.security.SecureRandom

class VaultCryptoEngineTest {

    @Test
    fun `password strength validation rejects weak passwords and accepts strong ones`() {
        assertNotNull(VaultCryptoEngine.validatePasswordStrength("short1!"))
        assertNotNull(VaultCryptoEngine.validatePasswordStrength("onlyletters"))
        assertNotNull(VaultCryptoEngine.validatePasswordStrength("11111111"))
        assertNull(VaultCryptoEngine.validatePasswordStrength("SkyVault#2026"))
    }

    @Test
    fun `setup unlock recovery and password rewrap round trip`() {
        val setup = VaultCryptoEngine.setupNewVault("VaultPass!2026", iterations = 2_000)
        assertTrue(setup.recoveryKeyFormatted.matches(Regex("^([A-Z2-9]{4}-){5}[A-Z2-9]{4}$")))

        val unlockedPw = VaultCryptoEngine.unlockWithPassword(setup.bundle, "VaultPass!2026")
        assertArrayEquals(setup.dek, unlockedPw)

        val unlockedRec = VaultCryptoEngine.unlockWithRecoveryKey(setup.bundle, setup.recoveryKeyFormatted.lowercase().replace("-", ""))
        assertArrayEquals(setup.dek, unlockedRec)

        // Wrong password must fail
        var failedWrongPw = false
        try {
            VaultCryptoEngine.unlockWithPassword(setup.bundle, "WrongPass!9999")
        } catch (_: GeneralSecurityException) {
            failedWrongPw = true
        }
        assertTrue("Expected wrong password to throw GeneralSecurityException", failedWrongPw)

        // Rewrap password without altering DEK
        val rewrapped = VaultCryptoEngine.rewrapWithNewPassword(setup.bundle, setup.dek, "NewVault@2027")
        val unlockedNew = VaultCryptoEngine.unlockWithPassword(rewrapped, "NewVault@2027")
        assertArrayEquals(setup.dek, unlockedNew)

        var oldRejected = false
        try {
            VaultCryptoEngine.unlockWithPassword(rewrapped, "VaultPass!2026")
        } catch (_: GeneralSecurityException) {
            oldRejected = true
        }
        assertTrue("Expected old password to be rejected after rewrap", oldRejected)

        // Recovery key still unlocks rewrapped bundle
        val stillRecovers = VaultCryptoEngine.unlockWithRecoveryKey(rewrapped, setup.recoveryKeyFormatted)
        assertArrayEquals(setup.dek, stillRecovers)
    }

    @Test
    fun `chunked SKV2 stream encrypts decrypts and matches deterministic size across boundaries`() {
        val dek = VaultCryptoEngine.generateRandomBytes(32)
        val chunkSize = 4096
        val random = SecureRandom()
        val sizes = listOf(0, 1, 17, chunkSize - 1, chunkSize, chunkSize + 1, chunkSize * 2, chunkSize * 3 + 517)

        for (size in sizes) {
            val plain = ByteArray(size).also { random.nextBytes(it) }
            val encOut = ByteArrayOutputStream()
            val meta = VaultCryptoEngine.encryptStream(dek, ByteArrayInputStream(plain), encOut, chunkSizeBytes = chunkSize)
            val cipherBytes = encOut.toByteArray()

            assertEquals(size.toLong(), meta.plaintextBytes)
            assertEquals(VaultCryptoEngine.expectedEncryptedSize(size.toLong(), chunkSize), cipherBytes.size.toLong())
            assertEquals(meta.encryptedBytes, cipherBytes.size.toLong())
            assertEquals(VaultCryptoEngine.sha256Hex(plain), meta.plaintextSha256Hex)

            val decOut = ByteArrayOutputStream()
            val written = VaultCryptoEngine.decryptStream(dek, ByteArrayInputStream(cipherBytes), decOut)
            assertEquals(size.toLong(), written)
            assertArrayEquals(plain, decOut.toByteArray())
        }
    }

    @Test
    fun `tampered or truncated ciphertext is rejected`() {
        val dek = VaultCryptoEngine.generateRandomBytes(32)
        val plain = "Top secret passport document contents!".toByteArray(Charsets.UTF_8)
        val encOut = ByteArrayOutputStream()
        VaultCryptoEngine.encryptStream(dek, ByteArrayInputStream(plain), encOut, chunkSizeBytes = 1024)
        val cipher = encOut.toByteArray()

        // Flip a byte inside ciphertext
        val tampered = cipher.copyOf()
        tampered[tampered.lastIndex - 3] = (tampered[tampered.lastIndex - 3].toInt() xor 0xFF).toByte()
        var tamperedFailed = false
        try {
            VaultCryptoEngine.decryptStream(dek, ByteArrayInputStream(tampered), ByteArrayOutputStream())
        } catch (_: GeneralSecurityException) {
            tamperedFailed = true
        }
        assertTrue("Expected tampered ciphertext to fail GCM verification", tamperedFailed)

        // Truncate ciphertext
        val truncated = cipher.copyOfRange(0, cipher.size - 10)
        var truncatedFailed = false
        try {
            VaultCryptoEngine.decryptStream(dek, ByteArrayInputStream(truncated), ByteArrayOutputStream())
        } catch (_: Exception) {
            truncatedFailed = true
        }
        assertTrue("Expected truncated ciphertext to fail decryption", truncatedFailed)

        // Wrong DEK must fail
        val wrongDek = VaultCryptoEngine.generateRandomBytes(32)
        var wrongKeyFailed = false
        try {
            VaultCryptoEngine.decryptStream(wrongDek, ByteArrayInputStream(cipher), ByteArrayOutputStream())
        } catch (_: GeneralSecurityException) {
            wrongKeyFailed = true
        }
        assertTrue("Expected wrong DEK to fail decryption", wrongKeyFailed)
    }

    @Test
    fun `encryptStream and decryptStream respect checkCancelled immediately`() {
        val dek = VaultCryptoEngine.generateRandomBytes(32)
        val plain = ByteArray(16 * 1024) { it.toByte() }
        var encCalls = 0
        var encCancelled = false
        try {
            VaultCryptoEngine.encryptStream(
                dek = dek,
                input = ByteArrayInputStream(plain),
                output = ByteArrayOutputStream(),
                chunkSizeBytes = 2048,
                checkCancelled = {
                    encCalls++
                    if (encCalls >= 2) throw InterruptedException("Cancelled")
                }
            )
        } catch (_: InterruptedException) {
            encCancelled = true
        }
        assertTrue("Expected encryptStream to abort via checkCancelled", encCancelled)

        val encOut = ByteArrayOutputStream()
        VaultCryptoEngine.encryptStream(dek, ByteArrayInputStream(plain), encOut, chunkSizeBytes = 2048)
        var decCalls = 0
        var decCancelled = false
        try {
            VaultCryptoEngine.decryptStream(
                dek = dek,
                input = ByteArrayInputStream(encOut.toByteArray()),
                output = ByteArrayOutputStream(),
                checkCancelled = {
                    decCalls++
                    if (decCalls >= 2) throw InterruptedException("Cancelled")
                }
            )
        } catch (_: InterruptedException) {
            decCancelled = true
        }
        assertTrue("Expected decryptStream to abort via checkCancelled", decCancelled)
    }

    @Test
    fun `tampered key fingerprint and incomplete recovery key are rejected`() {
        val setup = VaultCryptoEngine.setupNewVault("VaultPass!2026", iterations = 2_000)
        val badBundle = setup.bundle.copy(keyFingerprint = "0000000000000000")
        var fpFailed = false
        try {
            VaultCryptoEngine.unlockWithPassword(badBundle, "VaultPass!2026")
        } catch (_: GeneralSecurityException) {
            fpFailed = true
        }
        assertTrue("Expected mismatched key fingerprint to fail", fpFailed)

        var shortRecFailed = false
        try {
            VaultCryptoEngine.unlockWithRecoveryKey(setup.bundle, "ABCD-EFGH")
        } catch (_: GeneralSecurityException) {
            shortRecFailed = true
        }
        assertTrue("Expected short recovery key to be rejected", shortRecFailed)
    }
}
