package com.example.usb

import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import com.example.adb.AdbDisconnectedException
import com.example.adb.AdbHeader
import com.example.adb.AdbIoException
import com.example.adb.AdbMessage
import com.example.adb.AdbProtocol
import com.example.adb.AdbReadTimeoutException
import com.example.adb.AdbTransport
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Real Android USB Host bulk-transfer transport for ADB packets.
 *
 * Uses a buffered IN read window sized as a multiple of [UsbAdbDevice.endpointIn.maxPacketSize]
 * to prevent USB Host `EOVERFLOW` errors while returning immediately on short packets (e.g., 24-byte
 * ADB headers) and skipping zero-length packets (ZLPs).
 */
class UsbAdbTransport private constructor(
    private val usbManager: UsbManager,
    private val target: UsbAdbDevice,
    private val connection: UsbDeviceConnection,
) : AdbTransport {

    private val closed = AtomicBoolean(false)
    private val writeLock = Any()
    private val readLock = Any()

    // Buffer sized to 16 KB (aligned to 64/512/1024-byte USB maxPacketSize)
    private val bulkReadSize = maxOf(16 * 1024, target.endpointIn.maxPacketSize)
    private val readBuffer = ByteArray(bulkReadSize)
    private var readOffset = 0
    private var readLimit = 0

    override val description: String = "${target.displayName} [${target.vidPid}] ${target.endpointSummary}"

    override fun writeMessage(message: AdbMessage, timeoutMs: Int) {
        synchronized(writeLock) {
            ensureOpen()
            val headerBytes = message.toHeader().toByteArray()
            writeBulkFully(headerBytes, 0, headerBytes.size, timeoutMs)

            if (message.payload.isNotEmpty()) {
                var offset = 0
                val payload = message.payload
                while (offset < payload.size) {
                    val chunk = minOf(AdbProtocol.SAFE_USB_WRITE_CHUNK, payload.size - offset)
                    writeBulkFully(payload, offset, chunk, timeoutMs)
                    offset += chunk
                }
            }
        }
    }

    override fun readMessage(timeoutMs: Int, validateChecksum: Boolean): AdbMessage {
        synchronized(readLock) {
            ensureOpen()
            val headerBytes = readExactBytes(AdbProtocol.HEADER_LENGTH, timeoutMs)
            val header = AdbHeader.parse(headerBytes)

            if (!header.isValidMagic()) {
                throw AdbIoException(
                    "Invalid ADB header magic: cmd=0x${header.command.toUInt().toString(16)} " +
                        "magic=0x${header.magic.toUInt().toString(16)}",
                )
            }
            if (header.dataLength < 0 || header.dataLength > MAX_ACCEPTED_PAYLOAD) {
                throw AdbIoException("Invalid ADB payload length: ${header.dataLength}")
            }

            val payload = if (header.dataLength > 0) {
                readExactBytes(header.dataLength, maxOf(timeoutMs, 5_000))
            } else {
                ByteArray(0)
            }

            if (validateChecksum && header.dataLength > 0 && header.dataCheck != 0) {
                val actual = AdbProtocol.computeChecksum(payload)
                if (actual != header.dataCheck) {
                    throw AdbIoException(
                        "ADB payload checksum mismatch (expected=0x${header.dataCheck.toUInt().toString(16)}, " +
                            "actual=0x${actual.toUInt().toString(16)})",
                    )
                }
            }

            return AdbMessage(
                command = header.command,
                arg0 = header.arg0,
                arg1 = header.arg1,
                payload = payload,
            )
        }
    }

    private fun writeBulkFully(data: ByteArray, offset: Int, length: Int, timeoutMs: Int) {
        var written = 0
        while (written < length) {
            ensureOpen()
            val rc = connection.bulkTransfer(
                target.endpointOut,
                data,
                offset + written,
                length - written,
                timeoutMs,
            )
            if (rc < 0) {
                if (closed.get() || !isDeviceAttached()) {
                    throw AdbDisconnectedException("USB cable unplugged during write")
                }
                throw AdbIoException("USB bulk OUT transfer failed (rc=$rc)")
            }
            if (rc == 0) {
                throw AdbIoException("USB bulk OUT transfer wrote 0 bytes")
            }
            written += rc
        }
    }

    private fun readExactBytes(length: Int, timeoutMs: Int): ByteArray {
        val out = ByteArray(length)
        var filled = 0
        val deadline = System.currentTimeMillis() + timeoutMs

        while (filled < length) {
            if (readOffset < readLimit) {
                val available = readLimit - readOffset
                val toCopy = minOf(available, length - filled)
                System.arraycopy(readBuffer, readOffset, out, filled, toCopy)
                readOffset += toCopy
                filled += toCopy
                continue
            }

            ensureOpen()
            val remainingMs = (deadline - System.currentTimeMillis()).toInt()
            if (remainingMs <= 0) {
                if (!isDeviceAttached()) {
                    throw AdbDisconnectedException("USB cable unplugged")
                }
                throw AdbReadTimeoutException()
            }

            val callStart = System.currentTimeMillis()
            val rc = connection.bulkTransfer(
                target.endpointIn,
                readBuffer,
                readBuffer.size,
                remainingMs,
            )
            val elapsed = System.currentTimeMillis() - callStart

            when {
                rc > 0 -> {
                    readOffset = 0
                    readLimit = rc
                }
                rc == 0 -> {
                    // Zero-length packet (ZLP); ignore and continue reading until deadline
                    continue
                }
                else -> {
                    if (closed.get() || !isDeviceAttached()) {
                        throw AdbDisconnectedException("USB cable unplugged")
                    }
                    // On Android usbfs, both timeout and transient error return -1.
                    // If we waited near the requested timeout (or have no partial bytes yet), treat as timeout.
                    if (elapsed >= (remainingMs - 80).coerceAtLeast(100)) {
                        throw AdbReadTimeoutException()
                    }
                    if (filled == 0 && remainingMs <= 1_100) {
                        throw AdbReadTimeoutException()
                    }
                    throw AdbIoException("USB bulk IN transfer failed (rc=$rc after ${elapsed}ms)")
                }
            }
        }
        return out
    }

    private fun isDeviceAttached(): Boolean {
        return runCatching {
            usbManager.deviceList.containsKey(target.deviceName)
        }.getOrDefault(false)
    }

    private fun ensureOpen() {
        if (closed.get()) {
            throw AdbDisconnectedException("USB transport closed")
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            runCatching { connection.releaseInterface(target.adbInterface) }
            runCatching { connection.close() }
        }
    }

    companion object {
        private const val MAX_ACCEPTED_PAYLOAD = 4 * 1024 * 1024

        @Throws(IOException::class)
        fun open(usbManager: UsbManager, target: UsbAdbDevice): UsbAdbTransport {
            val conn = usbManager.openDevice(target.device)
                ?: throw AdbIoException(
                    "Unable to open USB device ${target.vidPid}. Ensure USB permission is granted.",
                )

            val claimed = conn.claimInterface(target.adbInterface, true)
            if (!claimed) {
                conn.close()
                throw AdbIoException(
                    "Unable to claim ADB USB interface #${target.adbInterface.id}. Another app may hold it.",
                )
            }
            return UsbAdbTransport(usbManager, target, conn)
        }
    }
}
