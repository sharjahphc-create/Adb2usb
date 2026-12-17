package com.example.adb

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SSLSocket
import org.conscrypt.Conscrypt

data class AdbPairingResult(
    val host: String,
    val pairingPort: Int,
    val peerGuid: String,
)

/**
 * Pure-Kotlin client for Android 11+ Wireless Debugging Pairing (`_adb-tls-pairing._tcp.`).
 *
 * Implements the exact AOSP `adb/pairing_connection` + `adb/pairing_auth` protocol:
 * 1. TLS 1.3 handshake via Conscrypt using our persisted RSA self-signed X.509 certificate
 * 2. RFC 5705/8446 `SSL_export_keying_material` with label `"adb-label\0"` (64 bytes)
 * 3. BoringSSL-compatible SPAKE2 over Ed25519 with secret `password || exportedKeyingMaterial`
 * 4. HKDF-SHA256 deriving 16-byte AES-128-GCM key (`info = "adb pairing_auth aes-128-gcm key"`)
 * 5. Encrypted 8192-byte `PeerInfo` exchange sending our Android ADB RSA public key
 */
class AdbWirelessPairingClient(
    private val keyManager: AdbKeyManager,
    private val logger: AdbLogger,
) {
    @Throws(IOException::class)
    fun pair(
        host: String,
        pairingPort: Int,
        pairingCode: String,
        timeoutMs: Int = 15_000,
    ): AdbPairingResult {
        val trimmedHost = host.trim()
        val trimmedCode = pairingCode.trim()
        require(trimmedHost.isNotEmpty()) { "Pairing host IP is empty" }
        require(pairingPort in 1..65535) { "Invalid pairing port: $pairingPort" }
        require(trimmedCode.isNotEmpty()) { "Pairing code cannot be empty" }

        val keyPair = keyManager.getOrCreateKeyPair()
        val sslContext = AdbCertificateBuilder.createTls13SslContext(keyPair, preferConscrypt = true)

        logger.log(AdbLogLevel.INFO, TAG_PAIR, "Connecting TLS 1.3 pairing socket to $trimmedHost:$pairingPort…")
        val rawSocket = Socket()
        rawSocket.tcpNoDelay = true
        rawSocket.connect(InetSocketAddress(trimmedHost, pairingPort), timeoutMs)
        rawSocket.soTimeout = timeoutMs

        val sslSocket = (sslContext.socketFactory.createSocket(rawSocket, trimmedHost, pairingPort, true) as SSLSocket)
            .apply {
                useClientMode = true
                enabledProtocols = arrayOf("TLSv1.3")
                soTimeout = timeoutMs
            }

        sslSocket.use { socket ->
            socket.startHandshake()
            logger.log(AdbLogLevel.INFO, TAG_PAIR, "TLS 1.3 handshake complete (${socket.session.cipherSuite})")

            val exportedKey = Conscrypt.exportKeyingMaterial(
                socket,
                EXPORTED_KEY_LABEL,
                null,
                EXPORTED_KEY_SIZE,
            ) ?: throw AdbIoException("Failed to export TLS 1.3 keying material for ADB pairing")

            val input = DataInputStream(socket.inputStream)
            val output = DataOutputStream(socket.outputStream)

            // Build SPAKE2 secret = password || exportedKeyingMaterial
            val passwordBytes = trimmedCode.toByteArray(Charsets.UTF_8)
            val secret = ByteArray(passwordBytes.size + exportedKey.size)
            System.arraycopy(passwordBytes, 0, secret, 0, passwordBytes.size)
            System.arraycopy(exportedKey, 0, secret, passwordBytes.size, exportedKey.size)

            val spake2 = Spake2Ed25519(
                role = Spake2Ed25519.Role.ALICE,
                myName = CLIENT_NAME,
                theirName = SERVER_NAME,
            )
            val ourSpakeMsg = spake2.generateMessage(secret)

            logger.log(AdbLogLevel.TX, TAG_PAIR, "SPAKE2_MSG (${ourSpakeMsg.size} B)")
            writePairingPacket(output, PACKET_TYPE_SPAKE2_MSG, ourSpakeMsg)

            val serverSpake = readPairingPacket(input, PACKET_TYPE_SPAKE2_MSG)
            logger.log(AdbLogLevel.RX, TAG_PAIR, "SPAKE2_MSG (${serverSpake.size} B)")

            val spakeKey = spake2.processMessage(serverSpake)
            val aesKey = deriveAes128GcmKey(spakeKey)

            // Build 8192-byte PeerInfo carrying our Android-formatted RSA public key
            val ourPeerInfo = buildRsaPubKeyPeerInfo(keyManager.getAndroidPublicKeyPayload())
            val encryptedPeerInfo = encryptAesGcm(aesKey, sequence = 0L, plaintext = ourPeerInfo)

            logger.log(AdbLogLevel.TX, TAG_PAIR, "PEER_INFO encrypted (${encryptedPeerInfo.size} B)")
            writePairingPacket(output, PACKET_TYPE_PEER_INFO, encryptedPeerInfo)

            val serverEncryptedPeerInfo = readPairingPacket(input, PACKET_TYPE_PEER_INFO)
            logger.log(AdbLogLevel.RX, TAG_PAIR, "PEER_INFO encrypted (${serverEncryptedPeerInfo.size} B)")

            val serverPeerInfo = try {
                decryptAesGcm(aesKey, sequence = 0L, ciphertext = serverEncryptedPeerInfo)
            } catch (e: Exception) {
                throw AdbIoException(
                    "Pairing authentication failed — verify the QR code or 6-digit pairing code and retry.",
                    e,
                )
            }

            val peerGuid = parsePeerInfoData(serverPeerInfo)
            logger.log(AdbLogLevel.INFO, TAG_PAIR, "Wireless ADB pairing succeeded (peer=$peerGuid)")

            return AdbPairingResult(
                host = trimmedHost,
                pairingPort = pairingPort,
                peerGuid = peerGuid,
            )
        }
    }

    private fun writePairingPacket(out: DataOutputStream, type: Byte, payload: ByteArray) {
        out.writeByte(PROTOCOL_VERSION.toInt())
        out.writeByte(type.toInt())
        out.writeInt(payload.size) // Big-endian uint32 per PairingPacketHeader
        out.write(payload)
        out.flush()
    }

    private fun readPairingPacket(input: DataInputStream, expectedType: Byte): ByteArray {
        val version = input.readByte()
        val type = input.readByte()
        val payloadLen = input.readInt()
        if (version != PROTOCOL_VERSION) {
            throw AdbIoException("Unsupported ADB pairing protocol version: $version")
        }
        if (type != expectedType) {
            throw AdbIoException("Unexpected ADB pairing packet type: $type (expected $expectedType)")
        }
        if (payloadLen <= 0 || payloadLen > MAX_PAIRING_PAYLOAD) {
            throw AdbIoException("Invalid ADB pairing payload size: $payloadLen")
        }
        val payload = ByteArray(payloadLen)
        input.readFully(payload)
        return payload
    }

    companion object {
        private const val TAG_PAIR = "PAIR"

        // AOSP passes sizeof("adb-label") = 10 (including trailing NUL byte) to SSL_export_keying_material
        private const val EXPORTED_KEY_LABEL = "adb-label\u0000"
        private const val EXPORTED_KEY_SIZE = 64

        private val CLIENT_NAME = "adb pairing client".toByteArray(Charsets.UTF_8)
        private val SERVER_NAME = "adb pairing server".toByteArray(Charsets.UTF_8)
        private val HKDF_INFO = "adb pairing_auth aes-128-gcm key".toByteArray(Charsets.UTF_8)

        private const val PROTOCOL_VERSION: Byte = 1
        private const val PACKET_TYPE_SPAKE2_MSG: Byte = 0
        private const val PACKET_TYPE_PEER_INFO: Byte = 1

        private const val PEER_INFO_SIZE = 8192
        private const val PEER_TYPE_ADB_RSA_PUB_KEY: Byte = 0
        private const val MAX_PAIRING_PAYLOAD = 16 * 1024

        internal fun deriveAes128GcmKey(ikm: ByteArray): ByteArray {
            // HKDF-Extract (SHA-256) with empty salt (32 zero bytes per RFC 5869)
            val prk = hmacSha256(ByteArray(32), ikm)
            // HKDF-Expand for 16 bytes (1 block: info || 0x01)
            val expandInput = ByteArray(HKDF_INFO.size + 1)
            System.arraycopy(HKDF_INFO, 0, expandInput, 0, HKDF_INFO.size)
            expandInput[HKDF_INFO.size] = 0x01
            return hmacSha256(prk, expandInput).copyOf(16)
        }

        internal fun buildRsaPubKeyPeerInfo(adbPubKeyPayload: ByteArray): ByteArray {
            val out = ByteArray(PEER_INFO_SIZE)
            out[0] = PEER_TYPE_ADB_RSA_PUB_KEY
            val copyLen = minOf(adbPubKeyPayload.size, PEER_INFO_SIZE - 1)
            System.arraycopy(adbPubKeyPayload, 0, out, 1, copyLen)
            return out
        }

        internal fun parsePeerInfoData(peerInfo: ByteArray): String {
            if (peerInfo.size <= 1) return ""
            var end = 1
            while (end < peerInfo.size && peerInfo[end] != 0.toByte()) {
                end++
            }
            return peerInfo.copyOfRange(1, end).decodeToString()
        }

        internal fun encryptAesGcm(key: ByteArray, sequence: Long, plaintext: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.ENCRYPT_MODE,
                SecretKeySpec(key, "AES"),
                GCMParameterSpec(128, buildNonce(sequence)),
            )
            return cipher.doFinal(plaintext)
        }

        internal fun decryptAesGcm(key: ByteArray, sequence: Long, ciphertext: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(key, "AES"),
                GCMParameterSpec(128, buildNonce(sequence)),
            )
            return cipher.doFinal(ciphertext)
        }

        private fun buildNonce(sequence: Long): ByteArray {
            // 12-byte nonce: uint64 little-endian sequence followed by 4 zero bytes (AOSP aes_128_gcm.cpp)
            return ByteBuffer.allocate(12)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putLong(sequence)
                .putInt(0)
                .array()
        }

        private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(key, "HmacSHA256"))
            return mac.doFinal(data)
        }
    }
}
