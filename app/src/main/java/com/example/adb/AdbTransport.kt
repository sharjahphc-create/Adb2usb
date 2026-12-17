package com.example.adb

import java.io.Closeable
import java.io.IOException

/**
 * Abstract transport carrying raw ADB messages (24-byte header + payload).
 * Implemented by [com.example.usb.UsbAdbTransport] for real USB OTG bulk transfers
 * and by in-memory pipes for JVM protocol verification tests.
 */
interface AdbTransport : Closeable {
    val description: String

    @Throws(IOException::class)
    fun writeMessage(message: AdbMessage, timeoutMs: Int = DEFAULT_IO_TIMEOUT_MS)

    /**
     * Reads one complete ADB message, validating header magic and (when required) checksum.
     * Throws [AdbReadTimeoutException] when no packet arrives before [timeoutMs] so callers
     * can check coroutine cancellation or authorization deadlines cleanly.
     */
    @Throws(IOException::class)
    fun readMessage(
        timeoutMs: Int = DEFAULT_IO_TIMEOUT_MS,
        validateChecksum: Boolean = true,
    ): AdbMessage

    fun supportsTlsUpgrade(): Boolean = false

    @Throws(IOException::class)
    fun upgradeToTls(sslContext: javax.net.ssl.SSLContext) {
        throw UnsupportedOperationException("TLS upgrade not supported by this transport")
    }

    companion object {
        const val DEFAULT_IO_TIMEOUT_MS = 5_000
    }
}

open class AdbIoException(message: String, cause: Throwable? = null) : IOException(message, cause)

class AdbReadTimeoutException(message: String = "Timed out waiting for ADB packet") :
    AdbIoException(message)

class AdbDisconnectedException(message: String = "USB connection lost") :
    AdbIoException(message)
