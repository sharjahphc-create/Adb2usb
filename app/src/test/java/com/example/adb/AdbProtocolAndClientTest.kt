package com.example.adb

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class AdbProtocolAndClientTest {

    @Test
    fun headerSerializationAndChecksumMatchAdbSpec() {
        val payload = "host::features=cmd\u0000".toByteArray(Charsets.UTF_8)
        val msg = AdbMessage(
            command = AdbProtocol.A_CNXN,
            arg0 = AdbProtocol.VERSION_1_0_0,
            arg1 = 262144,
            payload = payload,
        )
        val header = msg.toHeader()
        val raw = header.toByteArray()

        assertEquals(24, raw.size)
        assertEquals('C'.code.toByte(), raw[0])
        assertEquals('N'.code.toByte(), raw[1])
        assertEquals('X'.code.toByte(), raw[2])
        assertEquals('N'.code.toByte(), raw[3])

        val parsed = AdbHeader.parse(raw)
        assertEquals(header, parsed)
        assertTrue(parsed.isValidMagic())
        assertEquals(payload.size, parsed.dataLength)
        assertEquals(AdbProtocol.computeChecksum(payload), parsed.dataCheck)
    }

    @Test
    fun androidRsaPublicKeyFormatAndTokenSigningAreCryptographicallyValid() {
        val tempDir = createTempDirectory("adbkey_test").toFile()
        try {
            val manager1 = AdbKeyManager(tempDir)
            val pair1 = manager1.getOrCreateKeyPair()
            val pubKey = pair1.public as RSAPublicKey

            val manager2 = AdbKeyManager(tempDir)
            val pair2 = manager2.getOrCreateKeyPair()
            assertArrayEquals(pair1.public.encoded, pair2.public.encoded)
            assertArrayEquals(pair1.private.encoded, pair2.private.encoded)

            val struct = AdbKeyManager.encodeAndroidRsaPublicKeyStruct(pubKey)
            assertEquals(524, struct.size)

            val buf = ByteBuffer.wrap(struct).order(ByteOrder.LITTLE_ENDIAN)
            val modulusWords = buf.int
            val n0Inv = buf.int.toLong() and 0xFFFFFFFFL
            val modulusLe = ByteArray(256).also { buf.get(it) }
            val rrLe = ByteArray(256).also { buf.get(it) }
            val exponent = buf.int

            assertEquals(64, modulusWords)
            assertEquals(pubKey.publicExponent.toInt(), exponent)

            val decodedModulus = BigInteger(1, modulusLe.reversedArray())
            val decodedRr = BigInteger(1, rrLe.reversedArray())
            assertEquals(pubKey.modulus, decodedModulus)

            val expectedRr = BigInteger.ONE.shiftLeft(2048).pow(2).mod(pubKey.modulus)
            assertEquals(expectedRr, decodedRr)

            val r32 = BigInteger.ONE.shiftLeft(32)
            val n0 = pubKey.modulus.mod(r32)
            val product = n0.multiply(BigInteger.valueOf(n0Inv)).mod(r32)
            assertEquals(r32.subtract(BigInteger.ONE), product)

            val payloadBytes = manager1.getAndroidPublicKeyPayload()
            assertEquals(0.toByte(), payloadBytes.last())
            val payloadStr = payloadBytes.dropLast(1).toByteArray().decodeToString()
            assertTrue(payloadStr.endsWith(" droidbridge@android"))

            val token = ByteArray(20) { (it + 1).toByte() }
            val sig = manager1.signToken(token)
            assertEquals(256, sig.size)

            val verifier = Signature.getInstance("NONEwithRSA")
            verifier.initVerify(pubKey)
            verifier.update(AdbKeyManager.SHA1_DIGEST_INFO_PREFIX + token)
            assertTrue(verifier.verify(sig))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun adbHandshakeAuthenticatesWithPublicKeyFallbackAndStreamsApkInstall() = runTest {
        val tempDir = createTempDirectory("adbclient_test").toFile()
        try {
            val keyManager = AdbKeyManager(tempDir)
            val transport = InMemoryAdbPipeTransport()
            val client = AdbClient(transport, keyManager) { _, _, _ -> }

            transport.enqueueIncoming(AdbMessage(AdbProtocol.A_AUTH, AdbProtocol.AUTH_TOKEN, 0, ByteArray(20) { 0x11 }))
            transport.enqueueIncoming(AdbMessage(AdbProtocol.A_AUTH, AdbProtocol.AUTH_TOKEN, 0, ByteArray(20) { 0x22 }))
            transport.enqueueIncoming(
                AdbMessage(
                    command = AdbProtocol.A_CNXN,
                    arg0 = AdbProtocol.VERSION_SKIP_CHECKSUM,
                    arg1 = 1048576,
                    payload = "device::ro.product.model=Pixel 8;ro.product.device=shiba;features=cmd\u0000"
                        .toByteArray(Charsets.UTF_8),
                ),
            )

            var sawAwaitingAuth = false
            val session = client.connect(onAwaitingAuthorization = { sawAwaitingAuth = true })

            assertTrue(sawAwaitingAuth)
            assertEquals("Pixel 8", session.banner.displayTitle)
            assertEquals(AdbProtocol.A_CNXN, transport.sentMessages[0].command)
            assertEquals(AdbProtocol.A_AUTH, transport.sentMessages[1].command)
            assertEquals(AdbProtocol.AUTH_SIGNATURE, transport.sentMessages[1].arg0)
            assertEquals(AdbProtocol.A_AUTH, transport.sentMessages[2].command)
            assertEquals(AdbProtocol.AUTH_RSAPUBLICKEY, transport.sentMessages[2].arg0)

            val fakeApkBytes = ByteArray(40_000) { (it * 31 and 0xFF).toByte() }
            val receivedApk = ByteArrayOutputStream()
            val remoteStreamId = 77

            transport.onOutgoing = { msg ->
                when (msg.command) {
                    AdbProtocol.A_OPEN -> {
                        val dest = msg.payload.decodeToString().trimEnd('\u0000')
                        assertEquals("exec:cmd package install -S 40000", dest)
                        transport.enqueueIncoming(AdbMessage(AdbProtocol.A_OKAY, remoteStreamId, msg.arg0))
                    }
                    AdbProtocol.A_WRTE -> {
                        receivedApk.write(msg.payload)
                        transport.enqueueIncoming(AdbMessage(AdbProtocol.A_OKAY, remoteStreamId, msg.arg0))
                        if (receivedApk.size() == fakeApkBytes.size) {
                            transport.enqueueIncoming(
                                AdbMessage(AdbProtocol.A_WRTE, remoteStreamId, msg.arg0, "Success\n".toByteArray()),
                            )
                            transport.enqueueIncoming(AdbMessage(AdbProtocol.A_CLSE, remoteStreamId, msg.arg0))
                        }
                    }
                }
            }

            val progressEvents = mutableListOf<InstallProgress>()
            val outcome = client.installApk(
                apkInputStream = ByteArrayInputStream(fakeApkBytes),
                apkSize = fakeApkBytes.size.toLong(),
                onProgress = { progressEvents.add(it) },
            )

            assertTrue(outcome.succeeded)
            assertEquals("Success", outcome.rawOutput)
            assertEquals(40_000L, outcome.bytesTransferred)
            assertArrayEquals(fakeApkBytes, receivedApk.toByteArray())
            assertTrue(progressEvents.any { it.phase == InstallPhase.STREAMING_APK })
            assertTrue(progressEvents.any { it.phase == InstallPhase.VERIFYING_ON_DEVICE })
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun shellTcpIpSplitInstallAndPackageManagerWorkEndToEnd() = runTest {
        val tempDir = createTempDirectory("adb_features_test").toFile()
        try {
            val keyManager = AdbKeyManager(tempDir)
            val transport = InMemoryAdbPipeTransport()
            val client = AdbClient(transport, keyManager) { _, _, _ -> }

            transport.enqueueIncoming(
                AdbMessage(
                    AdbProtocol.A_CNXN,
                    AdbProtocol.VERSION_SKIP_CHECKSUM,
                    262144,
                    "device::ro.product.model=Pixel 9\u0000".toByteArray(),
                ),
            )
            client.connect()

            // Verify shell + RemotePackageManager + tcpip + split install
            val writtenSplits = mutableMapOf<String, ByteArrayOutputStream>()
            var activeSplitName: String? = null
            var activeExpectedBytes = 0
            var nextRemoteId = 100

            transport.onOutgoing = { msg ->
                when (msg.command) {
                    AdbProtocol.A_OPEN -> {
                        val rid = nextRemoteId++
                        val service = msg.payload.decodeToString().trimEnd('\u0000')
                        transport.enqueueIncoming(AdbMessage(AdbProtocol.A_OKAY, rid, msg.arg0))
                        when {
                            service == "shell:pm list packages -3 -f" -> {
                                val out = "package:/data/app/base.apk=com.example.demo\npackage:/data/app/two.apk=org.sample.app\n"
                                transport.enqueueIncoming(AdbMessage(AdbProtocol.A_WRTE, rid, msg.arg0, out.toByteArray()))
                                transport.enqueueIncoming(AdbMessage(AdbProtocol.A_CLSE, rid, msg.arg0))
                            }
                            service == "tcpip:5555" -> {
                                val out = "restarting in TCP mode port: 5555\n"
                                transport.enqueueIncoming(AdbMessage(AdbProtocol.A_WRTE, rid, msg.arg0, out.toByteArray()))
                                transport.enqueueIncoming(AdbMessage(AdbProtocol.A_CLSE, rid, msg.arg0))
                            }
                            service.startsWith("shell:cmd package install-create -S ") -> {
                                val out = "Success: created install session [987654]\n"
                                transport.enqueueIncoming(AdbMessage(AdbProtocol.A_WRTE, rid, msg.arg0, out.toByteArray()))
                                transport.enqueueIncoming(AdbMessage(AdbProtocol.A_CLSE, rid, msg.arg0))
                            }
                            service.startsWith("exec:cmd package install-write -S ") -> {
                                val parts = service.split(' ')
                                activeExpectedBytes = parts[4].toInt()
                                val splitName = parts[6]
                                activeSplitName = splitName
                                writtenSplits[splitName] = ByteArrayOutputStream()
                            }
                            service == "shell:cmd package install-commit 987654" -> {
                                transport.enqueueIncoming(AdbMessage(AdbProtocol.A_WRTE, rid, msg.arg0, "Success\n".toByteArray()))
                                transport.enqueueIncoming(AdbMessage(AdbProtocol.A_CLSE, rid, msg.arg0))
                            }
                        }
                    }
                    AdbProtocol.A_WRTE -> {
                        val name = activeSplitName!!
                        val buf = writtenSplits[name]!!
                        buf.write(msg.payload)
                        transport.enqueueIncoming(AdbMessage(AdbProtocol.A_OKAY, msg.arg1, msg.arg0))
                        if (buf.size() >= activeExpectedBytes) {
                            transport.enqueueIncoming(
                                AdbMessage(AdbProtocol.A_WRTE, msg.arg1, msg.arg0, "Success: streamed $activeExpectedBytes bytes\n".toByteArray()),
                            )
                            transport.enqueueIncoming(AdbMessage(AdbProtocol.A_CLSE, msg.arg1, msg.arg0))
                        }
                    }
                }
            }

            // 1. Remote package listing
            val packages = RemotePackageManager.listPackages(client, RemotePackageFilter.USER_APPS)
            assertEquals(2, packages.size)
            assertEquals("com.example.demo", packages[0].packageName)
            assertEquals("org.sample.app", packages[1].packageName)

            // 2. TCP/IP wireless switch
            val tcpOut = client.enableTcpIp(5555).trim()
            assertEquals("restarting in TCP mode port: 5555", tcpOut)

            // 3. Split-APK staged installation
            val baseBytes = ByteArray(2048) { 0x1A }
            val splitBytes = ByteArray(1024) { 0x2B }
            val splitOutcome = client.installSplitApks(
                parts = listOf(
                    SplitApkPart("base.apk", baseBytes.size.toLong()) { ByteArrayInputStream(baseBytes) },
                    SplitApkPart("split_arm64.apk", splitBytes.size.toLong()) { ByteArrayInputStream(splitBytes) },
                ),
                onProgress = {},
            )
            assertTrue(splitOutcome.succeeded)
            assertEquals("Success", splitOutcome.rawOutput)
            assertArrayEquals(baseBytes, writtenSplits["base.apk"]?.toByteArray())
            assertArrayEquals(splitBytes, writtenSplits["split_arm64.apk"]?.toByteArray())

            // 4. Wi-Fi IP parser
            val sampleIpOut = """
                22: wlan0: <BROADCAST,MULTICAST,UP,LOWER_UP>
                    inet 192.168.43.108/24 brd 192.168.43.255 scope global wlan0
            """.trimIndent()
            assertEquals("192.168.43.108", AdbClient.parseIpv4Address(sampleIpOut))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun installPropagatesExactPackageManagerFailure() = runTest {
        val tempDir = createTempDirectory("adbclient_fail_test").toFile()
        try {
            val keyManager = AdbKeyManager(tempDir)
            val transport = InMemoryAdbPipeTransport()
            val client = AdbClient(transport, keyManager) { _, _, _ -> }

            transport.enqueueIncoming(
                AdbMessage(
                    AdbProtocol.A_CNXN,
                    AdbProtocol.VERSION_1_0_0,
                    65536,
                    "device::ro.product.model=TestPhone\u0000".toByteArray(),
                ),
            )
            client.connect()

            val apkBytes = ByteArray(1024) { 0x5A }
            val failureText = "Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE: Signatures do not match]"
            transport.onOutgoing = { msg ->
                when (msg.command) {
                    AdbProtocol.A_OPEN -> {
                        transport.enqueueIncoming(AdbMessage(AdbProtocol.A_OKAY, 9, msg.arg0))
                    }
                    AdbProtocol.A_WRTE -> {
                        transport.enqueueIncoming(AdbMessage(AdbProtocol.A_OKAY, 9, msg.arg0))
                        transport.enqueueIncoming(
                            AdbMessage(AdbProtocol.A_WRTE, 9, msg.arg0, failureText.toByteArray()),
                        )
                        transport.enqueueIncoming(AdbMessage(AdbProtocol.A_CLSE, 9, msg.arg0))
                    }
                }
            }

            val outcome = client.installApk(
                apkInputStream = ByteArrayInputStream(apkBytes),
                apkSize = apkBytes.size.toLong(),
                onProgress = {},
            )

            assertFalse(outcome.succeeded)
            assertEquals(failureText, outcome.rawOutput)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun unauthorizedChallengeThrowsAdbUnauthorizedException() = runTest {
        val tempDir = createTempDirectory("adbclient_unauth_test").toFile()
        try {
            val keyManager = AdbKeyManager(tempDir)
            val transport = InMemoryAdbPipeTransport()
            val client = AdbClient(transport, keyManager) { _, _, _ -> }

            transport.enqueueIncoming(AdbMessage(AdbProtocol.A_AUTH, AdbProtocol.AUTH_TOKEN, 0, ByteArray(20)))
            transport.enqueueIncoming(AdbMessage(AdbProtocol.A_AUTH, AdbProtocol.AUTH_TOKEN, 0, ByteArray(20)))
            transport.enqueueIncoming(AdbMessage(AdbProtocol.A_AUTH, AdbProtocol.AUTH_TOKEN, 0, ByteArray(20)))

            try {
                client.connect()
                fail("Expected AdbUnauthorizedException")
            } catch (_: AdbUnauthorizedException) {
                // Expected
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private class InMemoryAdbPipeTransport : AdbTransport {
        override val description: String = "InMemoryPipe"
        val sentMessages = mutableListOf<AdbMessage>()
        private val incoming = LinkedBlockingQueue<AdbMessage>()
        var onOutgoing: ((AdbMessage) -> Unit)? = null

        fun enqueueIncoming(msg: AdbMessage) {
            incoming.put(msg)
        }

        override fun writeMessage(message: AdbMessage, timeoutMs: Int) {
            val header = AdbHeader.parse(message.toHeader().toByteArray())
            assertTrue(header.isValidMagic())
            sentMessages.add(message)
            onOutgoing?.invoke(message)
        }

        override fun readMessage(timeoutMs: Int, validateChecksum: Boolean): AdbMessage {
            return incoming.poll(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
                ?: throw AdbReadTimeoutException()
        }

        override fun close() = Unit
    }
}
