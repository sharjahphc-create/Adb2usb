package com.example.adb

import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class AdbWirelessPairingTest {

    @Test
    fun qrParserHandlesAndroidWirelessDebuggingAndDirectHostFormats() {
        val standard = AdbQrParser.parse("WIFI:T:ADB;S:studio-abc123;P:987654;;")
        assertEquals(
            ParsedAdbQr.PairingQr(serviceName = "studio-abc123", password = "987654"),
            standard,
        )

        val escaped = AdbQrParser.parse("""WIFI:T:ADB;S:adb-service\;1;P:p\:ss\\word;;""")
        assertEquals(
            ParsedAdbQr.PairingQr(serviceName = "adb-service;1", password = """p:ss\word"""),
            escaped,
        )

        val directTcp = AdbQrParser.parse("192.168.1.42:5555")
        assertEquals(
            ParsedAdbQr.DirectTcpQr(host = "192.168.1.42", port = 5555),
            directTcp,
        )

        assertNull(AdbQrParser.parse(""))
        assertNull(AdbQrParser.parse("WIFI:T:WPA;S:MyHomeWiFi;P:secret123;;"))
        assertNull(AdbQrParser.parse("https://example.com"))
        assertNull(AdbQrParser.parse("192.168.1.42:99999"))
    }

    @Test
    fun selfSignedX509CertificateVerifiesAndBuildsTls13Context() {
        val generator = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
        val keyPair = generator.generateKeyPair()

        val cert = AdbCertificateBuilder.buildSelfSignedCertificate(keyPair, commonName = "DroidBridgeTest")
        cert.verify(keyPair.public)
        assertEquals(3, cert.version)
        assertTrue(cert.subjectX500Principal.name.contains("CN=DroidBridgeTest"))
        assertEquals(cert.issuerX500Principal, cert.subjectX500Principal)

        val sslContext = AdbCertificateBuilder.createTls13SslContext(
            keyPair = keyPair,
            certificate = cert,
            preferConscrypt = false,
        )
        assertNotNull(sslContext.socketFactory)
    }

    @Test
    fun spake2Ed25519GeneratorPointsAndKeyAgreementMatchBetweenAliceAndBob() {
        // Verify M and N decompress cleanly and re-encode to exact RFC 9382 / BoringSSL vectors
        assertArrayEquals(
            Spake2Ed25519.hexToBytes(Spake2Ed25519.HEX_M),
            Spake2Ed25519.POINT_M.toBytes(),
        )
        assertArrayEquals(
            Spake2Ed25519.hexToBytes(Spake2Ed25519.HEX_N),
            Spake2Ed25519.POINT_N.toBytes(),
        )

        val clientName = "adb pairing client".toByteArray(Charsets.UTF_8)
        val serverName = "adb pairing server".toByteArray(Charsets.UTF_8)
        val sharedSecret = "482910-tls-exported-keying-material".toByteArray(Charsets.UTF_8)

        val alice = Spake2Ed25519(
            role = Spake2Ed25519.Role.ALICE,
            myName = clientName,
            theirName = serverName,
            random = SecureRandom(),
        )
        val bob = Spake2Ed25519(
            role = Spake2Ed25519.Role.BOB,
            myName = serverName,
            theirName = clientName,
            random = SecureRandom(),
        )

        val msgAlice = alice.generateMessage(sharedSecret)
        val msgBob = bob.generateMessage(sharedSecret)
        assertEquals(32, msgAlice.size)
        assertEquals(32, msgBob.size)

        val keyAlice = alice.processMessage(msgBob)
        val keyBob = bob.processMessage(msgAlice)
        assertEquals(64, keyAlice.size)
        assertArrayEquals(keyAlice, keyBob)

        // Verify mismatched passwords derive completely different keys
        val wrongBob = Spake2Ed25519(
            role = Spake2Ed25519.Role.BOB,
            myName = serverName,
            theirName = clientName,
            random = SecureRandom(),
        )
        val msgWrongBob = wrongBob.generateMessage("000000-wrong-secret".toByteArray(Charsets.UTF_8))
        val aliceAgain = Spake2Ed25519(
            role = Spake2Ed25519.Role.ALICE,
            myName = clientName,
            theirName = serverName,
            random = SecureRandom(),
        )
        val msgAliceAgain = aliceAgain.generateMessage(sharedSecret)
        val keyAliceAgain = aliceAgain.processMessage(msgWrongBob)
        val keyWrongBob = wrongBob.processMessage(msgAliceAgain)
        assertFalse(keyAliceAgain.contentEquals(keyWrongBob))
    }

    @Test
    fun pairingHkdfAndPeerInfoAes128GcmRoundTripAndRejectTampering() {
        val ikm = ByteArray(64) { (it * 7 + 3).toByte() }
        val aesKey = AdbWirelessPairingClient.deriveAes128GcmKey(ikm)
        assertEquals(16, aesKey.size)

        val pubKeyPayload = "AAAA-demo-key droidbridge@android\u0000".toByteArray(Charsets.UTF_8)
        val peerInfo = AdbWirelessPairingClient.buildRsaPubKeyPeerInfo(pubKeyPayload)
        assertEquals(8192, peerInfo.size)
        assertEquals(0.toByte(), peerInfo[0])
        assertEquals("AAAA-demo-key droidbridge@android", AdbWirelessPairingClient.parsePeerInfoData(peerInfo))

        val ciphertext = AdbWirelessPairingClient.encryptAesGcm(aesKey, sequence = 0L, plaintext = peerInfo)
        assertEquals(8192 + 16, ciphertext.size)

        val decrypted = AdbWirelessPairingClient.decryptAesGcm(aesKey, sequence = 0L, ciphertext = ciphertext)
        assertArrayEquals(peerInfo, decrypted)

        // Tampering with ciphertext must fail GCM authentication tag verification
        val tampered = ciphertext.copyOf()
        tampered[42] = (tampered[42].toInt() xor 0xFF).toByte()
        try {
            AdbWirelessPairingClient.decryptAesGcm(aesKey, sequence = 0L, ciphertext = tampered)
            fail("Expected AES-GCM decryption failure on tampered ciphertext")
        } catch (_: Exception) {
            // Expected AEADBadTagException
        }
    }

    @Test
    fun adbClientUpgradesToTlsOnStlsHandshake() = runTest {
        val tempDir = createTempDirectory("adb_stls_test").toFile()
        try {
            val keyManager = AdbKeyManager(tempDir)
            val transport = MockTlsCapableTransport()
            val client = AdbClient(transport, keyManager) { _, _, _ -> }

            // Device responds with STLS, then after upgrade sends encrypted CNXN
            transport.enqueueIncoming(
                AdbMessage(
                    command = AdbProtocol.A_STLS,
                    arg0 = AdbProtocol.A_STLS_VERSION,
                    arg1 = 0,
                ),
            )
            transport.onTlsUpgraded = {
                transport.enqueueIncoming(
                    AdbMessage(
                        command = AdbProtocol.A_CNXN,
                        arg0 = AdbProtocol.VERSION_SKIP_CHECKSUM,
                        arg1 = 1048576,
                        payload = "device::ro.product.model=Pixel 9 Pro;features=cmd\u0000"
                            .toByteArray(Charsets.UTF_8),
                    ),
                )
            }

            val session = client.connect()

            assertTrue(transport.tlsUpgraded)
            assertEquals("Pixel 9 Pro", session.banner.displayTitle)
            assertEquals(AdbProtocol.A_CNXN, transport.sentMessages[0].command)
            assertEquals(AdbProtocol.VERSION_SKIP_CHECKSUM, transport.sentMessages[0].arg0)
            assertEquals(AdbProtocol.A_STLS, transport.sentMessages[1].command)
            assertEquals(AdbProtocol.A_STLS_VERSION, transport.sentMessages[1].arg0)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun localHostIpDetectionIdentifiesSelfDevice() {
        val localSet = setOf("127.0.0.1", "192.168.1.25")
        assertTrue(com.example.usb.LocalNetworkHelper.isLocalHostIp("127.0.0.1", localSet))
        assertTrue(com.example.usb.LocalNetworkHelper.isLocalHostIp("localhost", localSet))
        assertTrue(com.example.usb.LocalNetworkHelper.isLocalHostIp("192.168.1.25", localSet))
        assertFalse(com.example.usb.LocalNetworkHelper.isLocalHostIp("192.168.1.99", localSet))
    }

    private class MockTlsCapableTransport : AdbTransport {
        override val description: String = "MockTlsTransport"
        val sentMessages = mutableListOf<AdbMessage>()
        private val incoming = LinkedBlockingQueue<AdbMessage>()
        var tlsUpgraded: Boolean = false
        var onTlsUpgraded: (() -> Unit)? = null

        fun enqueueIncoming(msg: AdbMessage) {
            incoming.put(msg)
        }

        override fun supportsTlsUpgrade(): Boolean = true

        override fun upgradeToTls(sslContext: SSLContext) {
            assertNotNull(sslContext)
            tlsUpgraded = true
            onTlsUpgraded?.invoke()
        }

        override fun writeMessage(message: AdbMessage, timeoutMs: Int) {
            sentMessages.add(message)
        }

        override fun readMessage(timeoutMs: Int, validateChecksum: Boolean): AdbMessage {
            return incoming.poll(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
                ?: throw AdbReadTimeoutException()
        }

        override fun close() = Unit
    }
}
