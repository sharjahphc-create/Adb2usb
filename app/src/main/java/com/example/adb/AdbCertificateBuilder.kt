package com.example.adb

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Provider
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import org.conscrypt.Conscrypt

/**
 * Generates a valid DER-encoded self-signed X.509 v3 certificate from our persisted RSA 2048
 * [KeyPair] in pure Kotlin (no BouncyCastle needed) and constructs a Conscrypt TLS 1.3
 * [SSLContext] for Android 11+ Wireless Debugging pairing & STLS connections.
 */
object AdbCertificateBuilder {

    private val conscryptProvider: Provider? by lazy {
        runCatching { Conscrypt.newProvider() }.getOrNull()
    }

    fun buildSelfSignedCertificate(
        keyPair: KeyPair,
        commonName: String = "DroidBridge",
    ): X509Certificate {
        val serialDigest = MessageDigest.getInstance("SHA-256").digest(keyPair.public.encoded)
        val serial = BigInteger(1, serialDigest.copyOf(16)).max(BigInteger.ONE)

        val sigAlgId = derSequence(
            derOid(intArrayOf(1, 2, 840, 113549, 1, 1, 11)), // sha256WithRSAEncryption
            derNull(),
        )

        val dnName = derSequence(
            derSet(
                derSequence(
                    derOid(intArrayOf(2, 5, 4, 3)), // commonName (CN)
                    derUtf8String(commonName),
                ),
            ),
        )

        val validity = derSequence(
            derUtcTime("200101000000Z"),
            derUtcTime("491231235959Z"),
        )

        val versionField = derExplicitTag(0, derInteger(BigInteger.valueOf(2))) // X.509 v3 = 2

        val tbsCertificate = derSequence(
            versionField,
            derInteger(serial),
            sigAlgId,
            dnName, // issuer
            validity,
            dnName, // subject
            keyPair.public.encoded, // SubjectPublicKeyInfo (already DER-encoded)
        )

        val signer = Signature.getInstance("SHA256withRSA")
        signer.initSign(keyPair.private)
        signer.update(tbsCertificate)
        val signatureBytes = signer.sign()

        val certDer = derSequence(
            tbsCertificate,
            sigAlgId,
            derBitString(signatureBytes),
        )

        val factory = CertificateFactory.getInstance("X.509")
        return factory.generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate
    }

    fun createTls13SslContext(
        keyPair: KeyPair,
        certificate: X509Certificate = buildSelfSignedCertificate(keyPair),
        preferConscrypt: Boolean = true,
    ): SSLContext {
        val keyStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setKeyEntry("adb", keyPair.private, charArrayOf(), arrayOf(certificate))
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(keyStore, charArrayOf())
        }

        // Android adbd uses an ephemeral self-signed certificate; peer trust is authenticated by
        // SPAKE2 during pairing and by the paired host key during STLS.
        val trustAll = arrayOf<javax.net.ssl.TrustManager>(
            object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            },
        )

        val provider = if (preferConscrypt) conscryptProvider else null
        val sslContext = if (provider != null) {
            SSLContext.getInstance("TLSv1.3", provider)
        } else {
            runCatching { SSLContext.getInstance("TLSv1.3") }
                .getOrElse { SSLContext.getInstance("TLS") }
        }
        sslContext.init(kmf.keyManagers, trustAll, SecureRandom())
        return sslContext
    }

    // region Minimal ASN.1 DER encoders

    private fun derTlv(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(content.size + 6)
        out.write(tag)
        writeDerLength(out, content.size)
        out.write(content)
        return out.toByteArray()
    }

    private fun writeDerLength(out: ByteArrayOutputStream, length: Int) {
        if (length < 0x80) {
            out.write(length)
        } else {
            val bytes = mutableListOf<Int>()
            var rem = length
            while (rem > 0) {
                bytes.add(rem and 0xFF)
                rem = rem ushr 8
            }
            out.write(0x80 or bytes.size)
            for (i in bytes.lastIndex downTo 0) {
                out.write(bytes[i])
            }
        }
    }

    private fun derSequence(vararg items: ByteArray): ByteArray {
        val body = ByteArrayOutputStream()
        for (item in items) body.write(item)
        return derTlv(0x30, body.toByteArray())
    }

    private fun derSet(vararg items: ByteArray): ByteArray {
        val body = ByteArrayOutputStream()
        for (item in items) body.write(item)
        return derTlv(0x31, body.toByteArray())
    }

    private fun derExplicitTag(tagNumber: Int, inner: ByteArray): ByteArray {
        return derTlv(0xA0 or tagNumber, inner)
    }

    private fun derInteger(value: BigInteger): ByteArray {
        return derTlv(0x02, value.toByteArray())
    }

    private fun derBitString(bytes: ByteArray): ByteArray {
        val prefixed = ByteArray(bytes.size + 1)
        prefixed[0] = 0 // 0 unused bits
        System.arraycopy(bytes, 0, prefixed, 1, bytes.size)
        return derTlv(0x03, prefixed)
    }

    private fun derNull(): ByteArray = byteArrayOf(0x05, 0x00)

    private fun derUtf8String(text: String): ByteArray {
        return derTlv(0x0C, text.toByteArray(Charsets.UTF_8))
    }

    private fun derUtcTime(utc: String): ByteArray {
        return derTlv(0x17, utc.toByteArray(Charsets.US_ASCII))
    }

    private fun derOid(arcs: IntArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(arcs[0] * 40 + arcs[1])
        for (i in 2 until arcs.size) {
            var v = arcs[i]
            val chunks = mutableListOf<Int>()
            chunks.add(v and 0x7F)
            v = v ushr 7
            while (v > 0) {
                chunks.add((v and 0x7F) or 0x80)
                v = v ushr 7
            }
            for (j in chunks.lastIndex downTo 0) {
                out.write(chunks[j])
            }
        }
        return derTlv(0x06, out.toByteArray())
    }

    // endregion
}
