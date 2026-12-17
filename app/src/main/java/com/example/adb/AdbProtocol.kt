package com.example.adb

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-Kotlin definitions for the Android Debug Bridge (ADB) wire protocol.
 *
 * Every ADB packet starts with a 24-byte little-endian header followed by [dataLength] payload bytes.
 */
object AdbProtocol {
    const val HEADER_LENGTH = 24

    // ADB commands (ASCII encoded in little-endian 32-bit integers)
    const val A_SYNC = 0x434e5953 // "SYNC"
    const val A_CNXN = 0x4e584e43 // "CNXN"
    const val A_OPEN = 0x4e45504f // "OPEN"
    const val A_OKAY = 0x59414b4f // "OKAY"
    const val A_CLSE = 0x45534c43 // "CLSE"
    const val A_WRTE = 0x45545257 // "WRTE"
    const val A_AUTH = 0x48545541 // "AUTH"
    const val A_STLS = 0x534c5453 // "STLS"

    // Protocol versions
    const val VERSION_1_0_0 = 0x01000000
    const val VERSION_SKIP_CHECKSUM = 0x01000001
    const val A_STLS_VERSION = 0x01000000

    // Maximum payload we advertise during CNXN
    const val MAX_DATA_ADVERTISED = 256 * 1024

    // Safe USB Host bulk transfer chunk cap for WRTE packets (fits single 16 KB usbfs transfer)
    const val SAFE_USB_WRITE_CHUNK = 16 * 1024

    // AUTH arg0 values
    const val AUTH_TOKEN = 1
    const val AUTH_SIGNATURE = 2
    const val AUTH_RSAPUBLICKEY = 3

    // Host identity banner sent in CNXN
    const val HOST_BANNER = "host::features=cmd,shell_v2\u0000"

    fun computeChecksum(payload: ByteArray): Int {
        var sum = 0
        for (b in payload) {
            sum += (b.toInt() and 0xFF)
        }
        return sum
    }

    fun computeMagic(command: Int): Int = command.inv()

    fun commandName(command: Int): String = when (command) {
        A_SYNC -> "SYNC"
        A_CNXN -> "CNXN"
        A_OPEN -> "OPEN"
        A_OKAY -> "OKAY"
        A_CLSE -> "CLSE"
        A_WRTE -> "WRTE"
        A_AUTH -> "AUTH"
        A_STLS -> "STLS"
        else -> "0x${command.toUInt().toString(16).padStart(8, '0')}"
    }
}

data class AdbHeader(
    val command: Int,
    val arg0: Int,
    val arg1: Int,
    val dataLength: Int,
    val dataCheck: Int,
    val magic: Int,
) {
    fun isValidMagic(): Boolean = magic == AdbProtocol.computeMagic(command)

    fun toByteArray(): ByteArray {
        return ByteBuffer.allocate(AdbProtocol.HEADER_LENGTH)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putInt(command)
            .putInt(arg0)
            .putInt(arg1)
            .putInt(dataLength)
            .putInt(dataCheck)
            .putInt(magic)
            .array()
    }

    companion object {
        fun parse(bytes: ByteArray): AdbHeader {
            require(bytes.size == AdbProtocol.HEADER_LENGTH) {
                "Expected ${AdbProtocol.HEADER_LENGTH}-byte ADB header, got ${bytes.size}"
            }
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            return AdbHeader(
                command = buf.int,
                arg0 = buf.int,
                arg1 = buf.int,
                dataLength = buf.int,
                dataCheck = buf.int,
                magic = buf.int,
            )
        }
    }
}

data class AdbMessage(
    val command: Int,
    val arg0: Int,
    val arg1: Int,
    val payload: ByteArray = ByteArray(0),
) {
    fun toHeader(): AdbHeader = AdbHeader(
        command = command,
        arg0 = arg0,
        arg1 = arg1,
        dataLength = payload.size,
        dataCheck = AdbProtocol.computeChecksum(payload),
        magic = AdbProtocol.computeMagic(command),
    )

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AdbMessage) return false
        return command == other.command &&
            arg0 == other.arg0 &&
            arg1 == other.arg1 &&
            payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = command
        result = 31 * result + arg0
        result = 31 * result + arg1
        result = 31 * result + payload.contentHashCode()
        return result
    }
}

/**
 * Parsed identity fields from the remote device's CNXN banner.
 * Example banner: "device::ro.product.name=panther;ro.product.model=Pixel 7;ro.product.device=panther;features=cmd,..."
 */
data class RemoteDeviceBanner(
    val raw: String,
    val state: String,
    val model: String?,
    val productName: String?,
    val deviceCode: String?,
    val features: List<String>,
) {
    val displayTitle: String
        get() = model?.takeIf { it.isNotBlank() }
            ?: productName?.takeIf { it.isNotBlank() }
            ?: deviceCode?.takeIf { it.isNotBlank() }
            ?: "Android Device"

    companion object {
        fun parse(payload: ByteArray): RemoteDeviceBanner {
            val raw = payload.decodeToString().trimEnd('\u0000', '\n', '\r')
            val state = raw.substringBefore(':', "device")
            val rest = raw.substringAfter("::", "")
            val props = mutableMapOf<String, String>()
            if (rest.isNotEmpty()) {
                rest.split(';').forEach { token ->
                    val idx = token.indexOf('=')
                    if (idx > 0) {
                        val key = token.substring(0, idx).trim()
                        val value = token.substring(idx + 1).trim()
                        props[key] = value
                    }
                }
            }
            val features = props["features"]
                ?.split(',')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                .orEmpty()

            return RemoteDeviceBanner(
                raw = raw,
                state = state,
                model = props["ro.product.model"],
                productName = props["ro.product.name"],
                deviceCode = props["ro.product.device"],
                features = features,
            )
        }
    }
}
