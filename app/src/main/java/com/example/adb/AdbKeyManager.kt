package com.example.adb

import java.io.File
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec

/**
 * Generates, persists, and uses a 2048-bit RSA keypair formatted for Android's `adbd`.
 *
 * Implements:
 * - AOSP `libcrypto_utils/android_pubkey.cpp` 524-byte little-endian `RSAPublicKey` binary layout
 * - Base64 public key line (`<base64> droidbridge@android\0`)
 * - Raw SHA-1 DigestInfo PKCS#1 v1.5 signing for ADB `AUTH_SIGNATURE` packets
 */
class AdbKeyManager(
    private val keyDir: File,
    private val keyLabel: String = DEFAULT_KEY_LABEL,
) {
    private var cachedKeyPair: KeyPair? = null

    @Synchronized
    fun getOrCreateKeyPair(): KeyPair {
        cachedKeyPair?.let { return it }

        val privFile = File(keyDir, PRIVATE_KEY_FILE)
        val pubFile = File(keyDir, PUBLIC_KEY_FILE)

        if (privFile.exists() && pubFile.exists()) {
            val loaded = runCatching { loadKeyPair(privFile, pubFile) }.getOrNull()
            if (loaded != null) {
                cachedKeyPair = loaded
                return loaded
            }
        }

        val generated = generateKeyPair()
        saveKeyPair(generated, privFile, pubFile)
        cachedKeyPair = generated
        return generated
    }

    /**
     * Signs a 20-byte ADB AUTH_TOKEN using RSASSA-PKCS1-v1_5 with SHA-1 DigestInfo.
     *
     * `adbd` calls `RSA_verify(NID_sha1, token, 20, sig, sig_len, key)` treating the 20-byte token
     * directly as the SHA-1 digest (without hashing it again).
     */
    fun signToken(token: ByteArray): ByteArray {
        val keyPair = getOrCreateKeyPair()
        val privateKey = keyPair.private as RSAPrivateKey
        return signTokenWithPrivateKey(token, privateKey)
    }

    /**
     * Returns the null-terminated UTF-8 payload for ADB `AUTH(AUTH_RSAPUBLICKEY)`.
     */
    fun getAndroidPublicKeyPayload(): ByteArray {
        val pub = getOrCreateKeyPair().public as RSAPublicKey
        val formatted = formatAndroidPublicKey(pub, keyLabel)
        return "$formatted\u0000".toByteArray(Charsets.UTF_8)
    }

    /**
     * Returns a short human-readable MD5/SHA-256 fingerprint matching Android's USB debugging prompt.
     * Android's "Allow USB debugging?" dialog displays the MD5 fingerprint of the Base64 public key bytes.
     */
    fun getMd5Fingerprint(): String {
        val pub = getOrCreateKeyPair().public as RSAPublicKey
        val rawStruct = encodeAndroidRsaPublicKeyStruct(pub)
        val digest = MessageDigest.getInstance("MD5").digest(rawStruct)
        return digest.joinToString(":") { byte ->
            (byte.toInt() and 0xFF).toString(16).uppercase().padStart(2, '0')
        }
    }

    fun hasPersistedKey(): Boolean {
        return File(keyDir, PRIVATE_KEY_FILE).exists() && File(keyDir, PUBLIC_KEY_FILE).exists()
    }

    private fun generateKeyPair(): KeyPair {
        val generator = KeyPairGenerator.getInstance("RSA")
        generator.initialize(KEY_SIZE_BITS)
        return generator.generateKeyPair()
    }

    private fun saveKeyPair(keyPair: KeyPair, privFile: File, pubFile: File) {
        if (!keyDir.exists()) {
            keyDir.mkdirs()
        }
        privFile.writeBytes(keyPair.private.encoded)
        pubFile.writeBytes(keyPair.public.encoded)
        privFile.setReadable(false, false)
        privFile.setReadable(true, true)
    }

    private fun loadKeyPair(privFile: File, pubFile: File): KeyPair {
        val kf = KeyFactory.getInstance("RSA")
        val privateKey = kf.generatePrivate(PKCS8EncodedKeySpec(privFile.readBytes()))
        val publicKey = kf.generatePublic(X509EncodedKeySpec(pubFile.readBytes()))
        return KeyPair(publicKey, privateKey)
    }

    companion object {
        const val KEY_SIZE_BITS = 2048
        const val MODULUS_BYTES = KEY_SIZE_BITS / 8 // 256
        const val MODULUS_WORDS = MODULUS_BYTES / 4 // 64
        const val ANDROID_PUBKEY_STRUCT_SIZE = 4 + 4 + MODULUS_BYTES + MODULUS_BYTES + 4 // 524
        const val DEFAULT_KEY_LABEL = "droidbridge@android"

        private const val PRIVATE_KEY_FILE = "adbkey.pkcs8"
        private const val PUBLIC_KEY_FILE = "adbkey.x509"

        /**
         * ASN.1 DER prefix for SHA-1 DigestInfo (PKCS#1 v1.5):
         * SEQUENCE { SEQUENCE { OID 1.3.14.3.2.26 (sha1), NULL }, OCTET STRING (20 bytes) }
         */
        internal val SHA1_DIGEST_INFO_PREFIX = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e,
            0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14,
        )

        fun signTokenWithPrivateKey(token: ByteArray, privateKey: RSAPrivateKey): ByteArray {
            val digestInfo = ByteArray(SHA1_DIGEST_INFO_PREFIX.size + token.size)
            System.arraycopy(SHA1_DIGEST_INFO_PREFIX, 0, digestInfo, 0, SHA1_DIGEST_INFO_PREFIX.size)
            System.arraycopy(token, 0, digestInfo, SHA1_DIGEST_INFO_PREFIX.size, token.size)

            val signer = Signature.getInstance("NONEwithRSA")
            signer.initSign(privateKey)
            signer.update(digestInfo)
            return signer.sign()
        }

        /**
         * Encodes an [RSAPublicKey] into Android's exact 524-byte `RSAPublicKey` struct:
         * - uint32_t modulus_size_words (64)
         * - uint32_t n0inv (-1 / N[0] mod 2^32)
         * - uint8_t  modulus[256] (little-endian)
         * - uint8_t  rr[256] ((2^2048)^2 mod N, little-endian)
         * - uint32_t exponent (typically 65537)
         */
        fun encodeAndroidRsaPublicKeyStruct(publicKey: RSAPublicKey): ByteArray {
            val modulus = publicKey.modulus
            require(modulus.bitLength() <= KEY_SIZE_BITS) {
                "Unsupported RSA key size: ${modulus.bitLength()} bits (expected 2048)"
            }

            val r32 = BigInteger.ONE.shiftLeft(32)
            val r = BigInteger.ONE.shiftLeft(KEY_SIZE_BITS)
            val rr = r.multiply(r).mod(modulus)

            // n0inv = -N^(-1) mod 2^32
            val n0 = modulus.mod(r32)
            val n0Inv = r32.subtract(n0.modInverse(r32)).mod(r32)

            val buffer = ByteBuffer.allocate(ANDROID_PUBKEY_STRUCT_SIZE)
                .order(ByteOrder.LITTLE_ENDIAN)

            buffer.putInt(MODULUS_WORDS)
            buffer.putInt(n0Inv.toInt())

            putBigIntLittleEndianWords(buffer, modulus, MODULUS_WORDS)
            putBigIntLittleEndianWords(buffer, rr, MODULUS_WORDS)

            buffer.putInt(publicKey.publicExponent.toInt())
            return buffer.array()
        }

        fun formatAndroidPublicKey(
            publicKey: RSAPublicKey,
            label: String = DEFAULT_KEY_LABEL,
        ): String {
            val structBytes = encodeAndroidRsaPublicKeyStruct(publicKey)
            val base64 = encodeBase64(structBytes)
            return "$base64 $label"
        }

        private fun putBigIntLittleEndianWords(
            buffer: ByteBuffer,
            value: BigInteger,
            wordCount: Int,
        ) {
            val mask32 = BigInteger.valueOf(0xFFFFFFFFL)
            var current = value
            for (i in 0 until wordCount) {
                val word = current.and(mask32).toInt()
                buffer.putInt(word)
                current = current.shiftRight(32)
            }
        }

        /**
         * Pure-Kotlin RFC 4648 Base64 encoder (no line wraps) so key formatting works identically
         * on Android API 24+ and JVM unit tests.
         */
        internal fun encodeBase64(input: ByteArray): String {
            val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
            val out = StringBuilder(((input.size + 2) / 3) * 4)
            var i = 0
            while (i < input.size) {
                val b0 = input[i].toInt() and 0xFF
                val hasB1 = i + 1 < input.size
                val hasB2 = i + 2 < input.size
                val b1 = if (hasB1) input[i + 1].toInt() and 0xFF else 0
                val b2 = if (hasB2) input[i + 2].toInt() and 0xFF else 0

                val triple = (b0 shl 16) or (b1 shl 8) or b2
                out.append(alphabet[(triple ushr 18) and 0x3F])
                out.append(alphabet[(triple ushr 12) and 0x3F])
                out.append(if (hasB1) alphabet[(triple ushr 6) and 0x3F] else '=')
                out.append(if (hasB2) alphabet[triple and 0x3F] else '=')
                i += 3
            }
            return out.toString()
        }
    }
}
