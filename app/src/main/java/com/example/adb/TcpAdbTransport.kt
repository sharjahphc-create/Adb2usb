package com.example.adb

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure-Kotlin TCP/IP transport for Wireless ADB (`adb tcpip 5555` or Android Wireless Debugging).
 * Uses the exact same [AdbMessage] framing and RSA authentication as [com.example.usb.UsbAdbTransport].
 */
class TcpAdbTransport private constructor(
    private val host: String,
    private val port: Int,
    private val socket: Socket,
) : AdbTransport {

    private val closed = AtomicBoolean(false)
    private val writeLock = Any()
    private val readLock = Any()
    private val input = BufferedInputStream(socket.getInputStream(), 32 * 1024)
    private val output = BufferedOutputStream(socket.getOutputStream(), 32 * 1024)

    override val description: String = "TCP $host:$port"

    override fun writeMessage(message: AdbMessage, timeoutMs: Int) {
        synchronized(writeLock) {
            ensureOpen()
            try {
                val headerBytes = message.toHeader().toByteArray()
                output.write(headerBytes)
                if (message.payload.isNotEmpty()) {
                    output.write(message.payload)
                }
                output.flush()
            } catch (e: IOException) {
                if (closed.get()) throw AdbDisconnectedException("Wi-Fi ADB connection closed")
                throw AdbDisconnectedException("Wi-Fi ADB write failed: ${e.message}")
            }
        }
    }

    override fun readMessage(timeoutMs: Int, validateChecksum: Boolean): AdbMessage {
        synchronized(readLock) {
            ensureOpen()
            socket.soTimeout = timeoutMs.coerceAtLeast(250)
            val headerBytes = readExactBytes(AdbProtocol.HEADER_LENGTH)
            val header = AdbHeader.parse(headerBytes)

            if (!header.isValidMagic()) {
                throw AdbIoException(
                    "Invalid ADB header magic over TCP: cmd=0x${header.command.toUInt().toString(16)}",
                )
            }
            if (header.dataLength < 0 || header.dataLength > MAX_ACCEPTED_PAYLOAD) {
                throw AdbIoException("Invalid ADB payload length over TCP: ${header.dataLength}")
            }

            val payload = if (header.dataLength > 0) {
                socket.soTimeout = maxOf(timeoutMs, 5_000)
                readExactBytes(header.dataLength)
            } else {
                ByteArray(0)
            }

            if (validateChecksum && header.dataLength > 0 && header.dataCheck != 0) {
                val actual = AdbProtocol.computeChecksum(payload)
                if (actual != header.dataCheck) {
                    throw AdbIoException("ADB TCP payload checksum mismatch")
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

    private fun readExactBytes(length: Int): ByteArray {
        val buffer = ByteArray(length)
        var filled = 0
        while (filled < length) {
            val n = try {
                input.read(buffer, filled, length - filled)
            } catch (_: SocketTimeoutException) {
                if (filled == 0) {
                    throw AdbReadTimeoutException("Timed out waiting for Wi-Fi ADB packet")
                }
                throw AdbReadTimeoutException("Timed out mid-packet over Wi-Fi ADB")
            } catch (e: IOException) {
                if (closed.get()) throw AdbDisconnectedException("Wi-Fi ADB connection closed")
                throw AdbDisconnectedException("Wi-Fi ADB connection lost: ${e.message}")
            }
            if (n < 0) {
                throw AdbDisconnectedException("Phone B closed Wi-Fi ADB connection")
            }
            filled += n
        }
        return buffer
    }

    private fun ensureOpen() {
        if (closed.get() || socket.isClosed) {
            throw AdbDisconnectedException("Wi-Fi ADB connection closed")
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            runCatching { socket.close() }
        }
    }

    companion object {
        private const val MAX_ACCEPTED_PAYLOAD = 4 * 1024 * 1024

        @Throws(IOException::class)
        fun connect(host: String, port: Int, connectTimeoutMs: Int = 5_000): TcpAdbTransport {
            val trimmedHost = host.trim()
            require(trimmedHost.isNotEmpty()) { "Host IP address cannot be empty" }
            require(port in 1..65535) { "Port must be between 1 and 65535" }

            val socket = Socket()
            try {
                socket.tcpNoDelay = true
                socket.connect(InetSocketAddress(trimmedHost, port), connectTimeoutMs)
                return TcpAdbTransport(trimmedHost, port, socket)
            } catch (e: EOFException) {
                runCatching { socket.close() }
                throw AdbIoException("Connection closed by $trimmedHost:$port", e)
            } catch (e: IOException) {
                runCatching { socket.close() }
                throw AdbIoException(
                    "Could not connect to $trimmedHost:$port (${e.message ?: "network error"})",
                    e,
                )
            }
        }
    }
}
