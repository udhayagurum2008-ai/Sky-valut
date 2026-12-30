package com.example.crypto

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Arrays
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure-Kotlin Zero-Knowledge encryption engine for SkyVault (format v2: `SKV2`).
 *
 * Security guarantees:
 * - Every file, thumbnail, and metadata index is encrypted client-side with AES-256-GCM.
 * - Uses a 256-bit random Data Encryption Key (DEK) wrapped independently by:
 *   1) KEK derived from the user's Master Password via PBKDF2WithHmacSHA256 (210,000 iterations).
 *   2) KEK derived from a 24-character Base32 Recovery Key (210,000 iterations).
 * - Large files use chunked AEAD framing (4 MB default chunks) with unique per-chunk IVs
 *   (`randomNoncePrefix(8B) || chunkIndex(4B)`) and authenticated AAD binding magic, chunk index,
 *   final-chunk flag, and chunk size — preventing reordering, truncation, or cross-file splicing.
 * - Computes SHA-256 of plaintext during encryption strictly in memory for local duplicate detection.
 * - Zero external dependencies: testable directly on the JVM.
 */
object VaultCryptoEngine {

    const val FORMAT_VERSION: Byte = 0x02
    const val HEADER_SIZE_BYTES = 24
    const val DEFAULT_CHUNK_SIZE_BYTES = 4 * 1024 * 1024 // 4 MB streaming chunks
    const val KEY_LENGTH_BYTES = 32 // 256-bit AES
    const val SALT_LENGTH_BYTES = 32
    const val GCM_IV_LENGTH_BYTES = 12
    const val NONCE_PREFIX_LENGTH_BYTES = 8
    const val GCM_TAG_LENGTH_BITS = 128
    const val GCM_TAG_LENGTH_BYTES = 16
    const val CHUNK_FRAME_OVERHEAD_BYTES = 4 + GCM_TAG_LENGTH_BYTES // length prefix + GCM tag
    const val PBKDF2_ITERATIONS = 210_000
    const val MIN_PASSWORD_LENGTH = 8

    private val MAGIC = byteArrayOf('S'.code.toByte(), 'K'.code.toByte(), 'V'.code.toByte(), '2'.code.toByte())
    private val RECOVERY_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray() // No 0/O/1/I
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"

    private val secureRandom = SecureRandom()

    data class KeyBundle(
        val version: Int = 2,
        val iterations: Int = PBKDF2_ITERATIONS,
        val passwordSaltBase64: String,
        val wrappedDekByPasswordBase64: String,
        val recoverySaltBase64: String,
        val wrappedDekByRecoveryBase64: String,
        val keyFingerprint: String
    )

    data class NewVaultSetup(
        val bundle: KeyBundle,
        val dek: ByteArray,
        val recoveryKeyFormatted: String
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is NewVaultSetup) return false
            return bundle == other.bundle && dek.contentEquals(other.dek) && recoveryKeyFormatted == other.recoveryKeyFormatted
        }

        override fun hashCode(): Int {
            var result = bundle.hashCode()
            result = 31 * result + dek.contentHashCode()
            result = 31 * result + recoveryKeyFormatted.hashCode()
            return result
        }
    }

    data class EncryptStreamResult(
        val plaintextBytes: Long,
        val encryptedBytes: Long,
        val plaintextSha256Hex: String,
        val chunkCount: Int
    )

    /**
     * Exact deterministic ciphertext length for a given plaintext size in SKV2 format.
     * Empty files still emit one authenticated final chunk so truncation is detectable.
     */
    fun expectedEncryptedSize(plainSizeBytes: Long, chunkSizeBytes: Int = DEFAULT_CHUNK_SIZE_BYTES): Long {
        require(plainSizeBytes >= 0L) { "Plaintext size cannot be negative" }
        require(chunkSizeBytes > 0) { "Chunk size must be positive" }
        val chunkCount = if (plainSizeBytes == 0L) {
            1L
        } else {
            (plainSizeBytes + chunkSizeBytes - 1L) / chunkSizeBytes
        }
        return HEADER_SIZE_BYTES.toLong() + (chunkCount * CHUNK_FRAME_OVERHEAD_BYTES.toLong()) + plainSizeBytes
    }

    fun generateRandomBytes(length: Int): ByteArray =
        ByteArray(length).also { secureRandom.nextBytes(it) }

    fun generateOpaqueObjectId(): String =
        bytesToHex(generateRandomBytes(16))

    fun generateRecoveryKey(): String {
        val raw = CharArray(24) {
            RECOVERY_ALPHABET[secureRandom.nextInt(RECOVERY_ALPHABET.size)]
        }
        return buildString(29) {
            raw.forEachIndexed { idx, c ->
                if (idx > 0 && idx % 4 == 0) append('-')
                append(c)
            }
        }
    }

    fun normalizeRecoveryKey(input: String): String =
        input.uppercase().filter { it in RECOVERY_ALPHABET }

    fun validatePasswordStrength(password: String): String? = when {
        password.length < MIN_PASSWORD_LENGTH ->
            "Master password must be at least $MIN_PASSWORD_LENGTH characters."
        password.none { it.isDigit() || !it.isLetterOrDigit() } ->
            "Add at least one number or symbol to make your vault password stronger."
        password.all { it == password[0] } ->
            "Master password cannot repeat a single character."
        else -> null
    }

    fun setupNewVault(
        masterPassword: String,
        iterations: Int = PBKDF2_ITERATIONS
    ): NewVaultSetup {
        val pwError = validatePasswordStrength(masterPassword)
        require(pwError == null) { pwError ?: "Invalid password" }

        val dek = generateRandomBytes(KEY_LENGTH_BYTES)
        val recoveryKey = generateRecoveryKey()
        val normalizedRecovery = normalizeRecoveryKey(recoveryKey)

        val pwSalt = generateRandomBytes(SALT_LENGTH_BYTES)
        val recSalt = generateRandomBytes(SALT_LENGTH_BYTES)

        val pwKek = deriveKey(masterPassword, pwSalt, iterations)
        val recKek = deriveKey(normalizedRecovery, recSalt, iterations)
        try {
            val wrappedPw = encryptBytes(pwKek, dek, "skyvault_dek_pw_v2".toByteArray(Charsets.UTF_8))
            val wrappedRec = encryptBytes(recKek, dek, "skyvault_dek_rec_v2".toByteArray(Charsets.UTF_8))
            val bundle = KeyBundle(
                version = 2,
                iterations = iterations,
                passwordSaltBase64 = base64Encode(pwSalt),
                wrappedDekByPasswordBase64 = base64Encode(wrappedPw),
                recoverySaltBase64 = base64Encode(recSalt),
                wrappedDekByRecoveryBase64 = base64Encode(wrappedRec),
                keyFingerprint = sha256Hex(dek).take(16)
            )
            return NewVaultSetup(bundle = bundle, dek = dek, recoveryKeyFormatted = recoveryKey)
        } finally {
            pwKek.fill(0)
            recKek.fill(0)
        }
    }

    /**
     * Unwraps the DEK using the user's Master Password. Throws [GeneralSecurityException]
     * if the password is wrong or the bundle was tampered with.
     */
    fun unlockWithPassword(bundle: KeyBundle, masterPassword: String): ByteArray {
        val salt = base64Decode(bundle.passwordSaltBase64)
        val wrapped = base64Decode(bundle.wrappedDekByPasswordBase64)
        val kek = deriveKey(masterPassword, salt, bundle.iterations)
        return try {
            val dek = decryptBytes(kek, wrapped, "skyvault_dek_pw_v2".toByteArray(Charsets.UTF_8))
            verifyFingerprint(bundle, dek)
            dek
        } finally {
            kek.fill(0)
        }
    }

    /**
     * Unwraps the DEK using the user's Recovery Key. Throws [GeneralSecurityException]
     * if the recovery key is wrong or tampered with.
     */
    fun unlockWithRecoveryKey(bundle: KeyBundle, recoveryKeyInput: String): ByteArray {
        val normalized = normalizeRecoveryKey(recoveryKeyInput)
        if (normalized.length < 20) {
            throw GeneralSecurityException("Recovery key is incomplete.")
        }
        val salt = base64Decode(bundle.recoverySaltBase64)
        val wrapped = base64Decode(bundle.wrappedDekByRecoveryBase64)
        val kek = deriveKey(normalized, salt, bundle.iterations)
        return try {
            val dek = decryptBytes(kek, wrapped, "skyvault_dek_rec_v2".toByteArray(Charsets.UTF_8))
            verifyFingerprint(bundle, dek)
            dek
        } finally {
            kek.fill(0)
        }
    }

    /**
     * Re-wraps an already-unlocked DEK under a new Master Password without re-encrypting vault files.
     */
    fun rewrapWithNewPassword(bundle: KeyBundle, dek: ByteArray, newPassword: String): KeyBundle {
        val pwError = validatePasswordStrength(newPassword)
        require(pwError == null) { pwError ?: "Invalid password" }
        verifyFingerprint(bundle, dek)

        val newSalt = generateRandomBytes(SALT_LENGTH_BYTES)
        val newKek = deriveKey(newPassword, newSalt, bundle.iterations)
        return try {
            val newWrapped = encryptBytes(newKek, dek, "skyvault_dek_pw_v2".toByteArray(Charsets.UTF_8))
            bundle.copy(
                passwordSaltBase64 = base64Encode(newSalt),
                wrappedDekByPasswordBase64 = base64Encode(newWrapped)
            )
        } finally {
            newKek.fill(0)
        }
    }

    /**
     * Encrypts a small byte array (thumbnail, JSON manifest, key envelope) returning `IV(12) || ciphertext+tag`.
     */
    fun encryptBytes(key: ByteArray, plaintext: ByteArray, aad: ByteArray = ByteArray(0)): ByteArray {
        require(key.size == KEY_LENGTH_BYTES) { "Expected 256-bit key" }
        val iv = generateRandomBytes(GCM_IV_LENGTH_BYTES)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
        if (aad.isNotEmpty()) cipher.updateAAD(aad)
        val cipherText = cipher.doFinal(plaintext)
        return ByteArray(iv.size + cipherText.size).apply {
            System.arraycopy(iv, 0, this, 0, iv.size)
            System.arraycopy(cipherText, 0, this, iv.size, cipherText.size)
        }
    }

    /**
     * Decrypts a small byte array produced by [encryptBytes].
     */
    fun decryptBytes(key: ByteArray, blob: ByteArray, aad: ByteArray = ByteArray(0)): ByteArray {
        require(key.size == KEY_LENGTH_BYTES) { "Expected 256-bit key" }
        if (blob.size < GCM_IV_LENGTH_BYTES + GCM_TAG_LENGTH_BYTES) {
            throw GeneralSecurityException("Encrypted payload is truncated or invalid.")
        }
        val iv = blob.copyOfRange(0, GCM_IV_LENGTH_BYTES)
        val cipherText = blob.copyOfRange(GCM_IV_LENGTH_BYTES, blob.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
        if (aad.isNotEmpty()) cipher.updateAAD(aad)
        return cipher.doFinal(cipherText)
    }

    /**
     * Encrypts an arbitrary-length input stream in bounded AEAD chunks (SKV2 format).
     * Never writes plaintext to disk and calculates plaintext SHA-256 on the fly.
     */
    fun encryptStream(
        dek: ByteArray,
        input: InputStream,
        output: OutputStream,
        chunkSizeBytes: Int = DEFAULT_CHUNK_SIZE_BYTES,
        onBytesRead: ((Long) -> Unit)? = null,
        checkCancelled: (() -> Unit)? = null
    ): EncryptStreamResult {
        require(dek.size == KEY_LENGTH_BYTES) { "Expected 256-bit DEK" }
        require(chunkSizeBytes in 1024..(16 * 1024 * 1024)) { "Chunk size out of safe bounds" }

        val noncePrefix = generateRandomBytes(NONCE_PREFIX_LENGTH_BYTES)
        val header = ByteBuffer.allocate(HEADER_SIZE_BYTES).apply {
            put(MAGIC)
            put(FORMAT_VERSION)
            put(0.toByte()) // reserved flags
            putInt(chunkSizeBytes)
            put(noncePrefix)
            put(ByteArray(6)) // reserved zero padding
        }.array()
        output.write(header)

        val secretKey = SecretKeySpec(dek, "AES")
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(chunkSizeBytes)
        val lookahead = ByteArray(1)
        val lenBuf = ByteArray(4)

        var totalPlain = 0L
        var totalEnc = header.size.toLong()
        var chunkIndex = 0

        try {
            checkCancelled?.invoke()
            // Read first lookahead byte to accurately mark the final chunk without extra buffering
            var pendingFirstByte = input.read(lookahead)
            if (pendingFirstByte == -1) {
                // 0-byte file: emit one empty authenticated final chunk
                val cipherChunk = encryptChunk(secretKey, noncePrefix, chunkIndex, chunkSizeBytes, isFinal = true, ByteArray(0), 0)
                ByteBuffer.wrap(lenBuf).putInt(cipherChunk.size)
                output.write(lenBuf)
                output.write(cipherChunk)
                totalEnc += 4L + cipherChunk.size.toLong()
                chunkIndex = 1
            } else {
                while (pendingFirstByte == 1) {
                    checkCancelled?.invoke()
                    buffer[0] = lookahead[0]
                    var filled = 1
                    while (filled < chunkSizeBytes) {
                        val n = input.read(buffer, filled, chunkSizeBytes - filled)
                        if (n == -1) break
                        filled += n
                    }

                    // Peek next byte to know whether this chunk is final
                    val nextPeek = if (filled == chunkSizeBytes) input.read(lookahead) else -1
                    val isFinal = (nextPeek == -1)

                    digest.update(buffer, 0, filled)
                    val cipherChunk = encryptChunk(secretKey, noncePrefix, chunkIndex, chunkSizeBytes, isFinal, buffer, filled)
                    ByteBuffer.wrap(lenBuf).putInt(cipherChunk.size)
                    output.write(lenBuf)
                    output.write(cipherChunk)

                    totalPlain += filled.toLong()
                    totalEnc += 4L + cipherChunk.size.toLong()
                    chunkIndex++
                    onBytesRead?.invoke(totalPlain)

                    pendingFirstByte = nextPeek
                }
            }

            output.flush()
            return EncryptStreamResult(
                plaintextBytes = totalPlain,
                encryptedBytes = totalEnc,
                plaintextSha256Hex = bytesToHex(digest.digest()),
                chunkCount = chunkIndex
            )
        } finally {
            Arrays.fill(buffer, 0.toByte())
            Arrays.fill(lookahead, 0.toByte())
        }
    }

    /**
     * Decrypts an SKV2 chunked stream produced by [encryptStream], verifying every chunk tag,
     * chunk order, and final-chunk marker. Throws [GeneralSecurityException] if tampered or truncated.
     */
    fun decryptStream(
        dek: ByteArray,
        input: InputStream,
        output: OutputStream,
        onBytesWritten: ((Long) -> Unit)? = null,
        checkCancelled: (() -> Unit)? = null
    ): Long {
        require(dek.size == KEY_LENGTH_BYTES) { "Expected 256-bit DEK" }

        val headerBytes = ByteArray(HEADER_SIZE_BYTES)
        readFully(input, headerBytes)
        val bb = ByteBuffer.wrap(headerBytes)

        val magic = ByteArray(4).also { bb.get(it) }
        if (!magic.contentEquals(MAGIC)) {
            throw GeneralSecurityException("Not a valid SkyVault SKV2 encrypted file.")
        }
        val version = bb.get()
        if (version != FORMAT_VERSION) {
            throw GeneralSecurityException("Unsupported SkyVault encryption version: $version")
        }
        bb.get() // flags
        val chunkSizeBytes = bb.int
        if (chunkSizeBytes !in 1024..(16 * 1024 * 1024)) {
            throw GeneralSecurityException("Invalid SKV2 chunk size header.")
        }
        val noncePrefix = ByteArray(NONCE_PREFIX_LENGTH_BYTES).also { bb.get(it) }

        val secretKey = SecretKeySpec(dek, "AES")
        val lenBuf = ByteArray(4)
        var chunkIndex = 0
        var totalPlain = 0L

        while (true) {
            checkCancelled?.invoke()
            val firstRead = input.read(lenBuf, 0, 1)
            if (firstRead == -1) {
                throw GeneralSecurityException("Encrypted file was truncated before final chunk.")
            }
            if (firstRead == 1) {
                readFullyOffset(input, lenBuf, 1, 3)
            }
            val frameLen = ByteBuffer.wrap(lenBuf).int
            if (frameLen < GCM_TAG_LENGTH_BYTES || frameLen > chunkSizeBytes + GCM_TAG_LENGTH_BYTES) {
                throw GeneralSecurityException("Corrupted encrypted chunk frame length.")
            }
            val frame = ByteArray(frameLen)
            readFully(input, frame)

            // Determine whether any more bytes remain after this chunk
            val peek = input.read()
            val isFinal = (peek == -1)

            val plainChunk = decryptChunk(secretKey, noncePrefix, chunkIndex, chunkSizeBytes, isFinal, frame)
            try {
                if (plainChunk.isNotEmpty()) {
                    output.write(plainChunk)
                    totalPlain += plainChunk.size.toLong()
                    onBytesWritten?.invoke(totalPlain)
                }
            } finally {
                Arrays.fill(plainChunk, 0.toByte())
            }
            chunkIndex++

            if (isFinal) {
                break
            } else {
                // Continue loop with peeked byte without recursion overhead
                return totalPlain + continueDecrypting(
                    secretKey = secretKey,
                    noncePrefix = noncePrefix,
                    chunkSizeBytes = chunkSizeBytes,
                    startIndex = chunkIndex,
                    firstByte = peek.toByte(),
                    input = input,
                    output = output,
                    initialTotalPlain = totalPlain,
                    onBytesWritten = onBytesWritten,
                    checkCancelled = checkCancelled
                )
            }
        }

        output.flush()
        return totalPlain
    }

    private fun continueDecrypting(
        secretKey: SecretKeySpec,
        noncePrefix: ByteArray,
        chunkSizeBytes: Int,
        startIndex: Int,
        firstByte: Byte,
        input: InputStream,
        output: OutputStream,
        initialTotalPlain: Long,
        onBytesWritten: ((Long) -> Unit)?,
        checkCancelled: (() -> Unit)?
    ): Long {
        val lenBuf = ByteArray(4)
        var chunkIndex = startIndex
        var carryByte: Int = firstByte.toInt() and 0xFF
        var addedPlain = 0L

        while (true) {
            checkCancelled?.invoke()
            lenBuf[0] = carryByte.toByte()
            readFullyOffset(input, lenBuf, 1, 3)
            val frameLen = ByteBuffer.wrap(lenBuf).int
            if (frameLen < GCM_TAG_LENGTH_BYTES || frameLen > chunkSizeBytes + GCM_TAG_LENGTH_BYTES) {
                throw GeneralSecurityException("Corrupted encrypted chunk frame length.")
            }
            val frame = ByteArray(frameLen)
            readFully(input, frame)

            val peek = input.read()
            val isFinal = (peek == -1)

            val plainChunk = decryptChunk(secretKey, noncePrefix, chunkIndex, chunkSizeBytes, isFinal, frame)
            try {
                if (plainChunk.isNotEmpty()) {
                    output.write(plainChunk)
                    addedPlain += plainChunk.size.toLong()
                    onBytesWritten?.invoke(initialTotalPlain + addedPlain)
                }
            } finally {
                Arrays.fill(plainChunk, 0.toByte())
            }
            chunkIndex++

            if (isFinal) break
            carryByte = peek
        }
        output.flush()
        return addedPlain
    }

    fun decryptStreamToBytes(dek: ByteArray, input: InputStream): ByteArray =
        ByteArrayOutputStream().use { out ->
            decryptStream(dek, input, out)
            out.toByteArray()
        }

    fun sha256Hex(bytes: ByteArray): String =
        bytesToHex(MessageDigest.getInstance("SHA-256").digest(bytes))

    fun zeroOut(bytes: ByteArray?) {
        if (bytes != null) Arrays.fill(bytes, 0.toByte())
    }

    private fun encryptChunk(
        secretKey: SecretKeySpec,
        noncePrefix: ByteArray,
        chunkIndex: Int,
        chunkSizeBytes: Int,
        isFinal: Boolean,
        plainBuf: ByteArray,
        plainLen: Int
    ): ByteArray {
        val iv = chunkIv(noncePrefix, chunkIndex)
        val aad = chunkAad(chunkIndex, chunkSizeBytes, isFinal)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
        cipher.updateAAD(aad)
        return cipher.doFinal(plainBuf, 0, plainLen)
    }

    private fun decryptChunk(
        secretKey: SecretKeySpec,
        noncePrefix: ByteArray,
        chunkIndex: Int,
        chunkSizeBytes: Int,
        isFinal: Boolean,
        cipherFrame: ByteArray
    ): ByteArray {
        val iv = chunkIv(noncePrefix, chunkIndex)
        val aad = chunkAad(chunkIndex, chunkSizeBytes, isFinal)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
        cipher.updateAAD(aad)
        return cipher.doFinal(cipherFrame)
    }

    private fun chunkIv(noncePrefix: ByteArray, chunkIndex: Int): ByteArray =
        ByteBuffer.allocate(GCM_IV_LENGTH_BYTES).apply {
            put(noncePrefix)
            putInt(chunkIndex)
        }.array()

    private fun chunkAad(chunkIndex: Int, chunkSizeBytes: Int, isFinal: Boolean): ByteArray =
        ByteBuffer.allocate(13).apply {
            put(MAGIC)
            putInt(chunkIndex)
            put(if (isFinal) 1.toByte() else 0.toByte())
            putInt(chunkSizeBytes)
        }.array()

    private fun deriveKey(secret: String, salt: ByteArray, iterations: Int): ByteArray {
        val chars = secret.toCharArray()
        val spec = PBEKeySpec(chars, salt, iterations, KEY_LENGTH_BYTES * 8)
        return try {
            SecretKeyFactory.getInstance(KDF_ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            Arrays.fill(chars, '\u0000')
        }
    }

    private fun verifyFingerprint(bundle: KeyBundle, dek: ByteArray) {
        val actual = sha256Hex(dek).take(16).lowercase().toByteArray(Charsets.UTF_8)
        val expected = bundle.keyFingerprint.lowercase().toByteArray(Charsets.UTF_8)
        if (!MessageDigest.isEqual(actual, expected)) {
            throw GeneralSecurityException("Vault key fingerprint mismatch.")
        }
    }

    private fun readFully(input: InputStream, target: ByteArray) {
        readFullyOffset(input, target, 0, target.size)
    }

    private fun readFullyOffset(input: InputStream, target: ByteArray, offset: Int, length: Int) {
        var readSoFar = 0
        while (readSoFar < length) {
            val n = input.read(target, offset + readSoFar, length - readSoFar)
            if (n == -1) throw EOFException("Unexpected end of encrypted stream")
            readSoFar += n
        }
    }

    private fun bytesToHex(bytes: ByteArray): String {
        val chars = CharArray(bytes.size * 2)
        val hex = "0123456789abcdef"
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            chars[i * 2] = hex[v ushr 4]
            chars[i * 2 + 1] = hex[v and 0x0F]
        }
        return String(chars)
    }

    /**
     * Pure-JVM Base64 encoder/decoder avoiding android.util.Base64 so unit tests run natively.
     */
    private fun base64Encode(bytes: ByteArray): String {
        val table = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        val sb = StringBuilder(((bytes.size + 2) / 3) * 4)
        var i = 0
        while (i < bytes.size) {
            val b0 = bytes[i++].toInt() and 0xFF
            val b1 = if (i < bytes.size) bytes[i++].toInt() and 0xFF else -1
            val b2 = if (i < bytes.size) bytes[i++].toInt() and 0xFF else -1
            sb.append(table[b0 ushr 2])
            if (b1 == -1) {
                sb.append(table[(b0 and 0x03) shl 4]).append("==")
            } else {
                sb.append(table[((b0 and 0x03) shl 4) or (b1 ushr 4)])
                if (b2 == -1) {
                    sb.append(table[(b1 and 0x0F) shl 2]).append('=')
                } else {
                    sb.append(table[((b1 and 0x0F) shl 2) or (b2 ushr 6)])
                    sb.append(table[b2 and 0x3F])
                }
            }
        }
        return sb.toString()
    }

    private fun base64Decode(input: String): ByteArray {
        val clean = input.trim().replace("\n", "").replace("\r", "")
        if (clean.isEmpty()) return ByteArray(0)
        fun idx(c: Char): Int = when (c) {
            in 'A'..'Z' -> c - 'A'
            in 'a'..'z' -> c - 'a' + 26
            in '0'..'9' -> c - '0' + 52
            '+' -> 62
            '/' -> 63
            '=' -> -1
            else -> throw IllegalArgumentException("Invalid Base64 character: $c")
        }
        val out = ByteArrayOutputStream(clean.length * 3 / 4)
        var i = 0
        while (i + 3 < clean.length) {
            val v0 = idx(clean[i++])
            val v1 = idx(clean[i++])
            val v2 = idx(clean[i++])
            val v3 = idx(clean[i++])
            if (v0 < 0 || v1 < 0) break
            out.write(((v0 shl 2) or (v1 ushr 4)) and 0xFF)
            if (v2 >= 0) {
                out.write((((v1 and 0x0F) shl 4) or (v2 ushr 2)) and 0xFF)
                if (v3 >= 0) {
                    out.write((((v2 and 0x03) shl 6) or v3) and 0xFF)
                }
            }
        }
        return out.toByteArray()
    }
}
