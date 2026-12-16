package com.example.adb

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

enum class AdbLogLevel { INFO, TX, RX, WARN, ERROR }

fun interface AdbLogger {
    fun log(level: AdbLogLevel, tag: String, message: String)
}

data class AdbSessionInfo(
    val protocolVersion: Int,
    val maxPayloadSize: Int,
    val banner: RemoteDeviceBanner,
)

data class InstallProgress(
    val bytesSent: Long,
    val totalBytes: Long,
    val bytesPerSecond: Long,
    val phase: InstallPhase,
)

enum class InstallPhase {
    OPENING_STREAM,
    STREAMING_APK,
    VERIFYING_ON_DEVICE,
}

data class ApkInstallOutcome(
    val succeeded: Boolean,
    val rawOutput: String,
    val bytesTransferred: Long,
    val durationMs: Long,
)

class AdbUnauthorizedException(message: String) : AdbIoException(message)

/**
 * Pure-Kotlin ADB client supporting USB handshake (CNXN/AUTH) and streaming APK installation
 * via `exec:cmd package install -S <size>`.
 */
class AdbClient(
    private val transport: AdbTransport,
    private val keyManager: AdbKeyManager,
    private val logger: AdbLogger,
) : Closeable {

    private val nextLocalId = AtomicInteger(1)

    @Volatile
    var sessionInfo: AdbSessionInfo? = null
        private set

    private val validateIncomingChecksum: Boolean
        get() {
            val ver = sessionInfo?.protocolVersion ?: AdbProtocol.VERSION_1_0_0
            return ver < AdbProtocol.VERSION_SKIP_CHECKSUM
        }

    /**
     * Executes the ADB CNXN + AUTH handshake.
     *
     * Calls [onAwaitingAuthorization] as soon as our RSA public key is sent to Phone B and we are
     * waiting for the user to tap "Allow" on Phone B's USB debugging prompt.
     */
    suspend fun connect(
        authWaitTimeoutMs: Long = 60_000L,
        onAwaitingAuthorization: () -> Unit = {},
    ): AdbSessionInfo {
        val cnxnPayload = AdbProtocol.HOST_BANNER.toByteArray(Charsets.UTF_8)
        val cnxnMsg = AdbMessage(
            command = AdbProtocol.A_CNXN,
            arg0 = AdbProtocol.VERSION_1_0_0,
            arg1 = AdbProtocol.MAX_DATA_ADVERTISED,
            payload = cnxnPayload,
        )

        logger.log(
            AdbLogLevel.TX,
            TAG_ADB,
            "CNXN version=0x${AdbProtocol.VERSION_1_0_0.toString(16)} maxdata=${AdbProtocol.MAX_DATA_ADVERTISED}",
        )
        transport.writeMessage(cnxnMsg)

        var sentSignature = false
        var sentPublicKey = false
        var authDeadlineMs = 0L
        val handshakeStartMs = System.currentTimeMillis()
        val initialTimeoutMs = 10_000L

        while (true) {
            currentCoroutineContext().ensureActive()

            val msg = try {
                // During CNXN/AUTH, modern adbd may already send 0x01000001 packets with checksum=0.
                transport.readMessage(timeoutMs = 1_000, validateChecksum = false)
            } catch (_: AdbReadTimeoutException) {
                val now = System.currentTimeMillis()
                if (sentPublicKey) {
                    if (now >= authDeadlineMs) {
                        logger.log(
                            AdbLogLevel.WARN,
                            TAG_ADB,
                            "Authorization timed out — Phone B did not approve USB debugging",
                        )
                        throw AdbUnauthorizedException(
                            "Phone B did not authorize USB debugging in time. Tap Allow on Phone B and retry.",
                        )
                    }
                    continue
                }
                if (now - handshakeStartMs >= initialTimeoutMs) {
                    throw AdbReadTimeoutException(
                        "No ADB response from Phone B. Make sure USB Debugging is enabled and cable supports data.",
                    )
                }
                continue
            }

            logger.log(
                AdbLogLevel.RX,
                TAG_ADB,
                "${AdbProtocol.commandName(msg.command)} arg0=0x${msg.arg0.toUInt().toString(16)} arg1=0x${msg.arg1.toUInt().toString(16)} len=${msg.payload.size}",
            )

            when (msg.command) {
                AdbProtocol.A_CNXN -> {
                    val remoteVersion = msg.arg0
                    val remoteMaxData = msg.arg1.coerceAtLeast(4096)
                    val banner = RemoteDeviceBanner.parse(msg.payload)
                    val info = AdbSessionInfo(
                        protocolVersion = remoteVersion,
                        maxPayloadSize = minOf(remoteMaxData, AdbProtocol.MAX_DATA_ADVERTISED),
                        banner = banner,
                    )
                    sessionInfo = info
                    logger.log(
                        AdbLogLevel.INFO,
                        TAG_ADB,
                        "Connected to ${banner.displayTitle} (proto=0x${remoteVersion.toString(16)}, maxdata=${info.maxPayloadSize})",
                    )
                    return info
                }

                AdbProtocol.A_AUTH -> {
                    if (msg.arg0 != AdbProtocol.AUTH_TOKEN) {
                        logger.log(
                            AdbLogLevel.WARN,
                            TAG_ADB,
                            "Ignoring unexpected AUTH subtype ${msg.arg0}",
                        )
                        continue
                    }
                    if (!sentSignature) {
                        val signature = keyManager.signToken(msg.payload)
                        logger.log(
                            AdbLogLevel.TX,
                            TAG_ADB,
                            "AUTH SIGNATURE (${signature.size} B) for ${msg.payload.size}-byte token",
                        )
                        transport.writeMessage(
                            AdbMessage(
                                command = AdbProtocol.A_AUTH,
                                arg0 = AdbProtocol.AUTH_SIGNATURE,
                                arg1 = 0,
                                payload = signature,
                            ),
                        )
                        sentSignature = true
                    } else if (!sentPublicKey) {
                        val pubKeyPayload = keyManager.getAndroidPublicKeyPayload()
                        logger.log(
                            AdbLogLevel.TX,
                            TAG_ADB,
                            "AUTH RSAPUBLICKEY (${pubKeyPayload.size} B) — waiting for approval on Phone B",
                        )
                        transport.writeMessage(
                            AdbMessage(
                                command = AdbProtocol.A_AUTH,
                                arg0 = AdbProtocol.AUTH_RSAPUBLICKEY,
                                arg1 = 0,
                                payload = pubKeyPayload,
                            ),
                        )
                        sentPublicKey = true
                        authDeadlineMs = System.currentTimeMillis() + authWaitTimeoutMs
                        onAwaitingAuthorization()
                    } else {
                        // Phone B rejected or resent a token after public key (e.g., user tapped Cancel)
                        logger.log(
                            AdbLogLevel.WARN,
                            TAG_ADB,
                            "Phone B rejected authorization or re-challenged AUTH_TOKEN",
                        )
                        throw AdbUnauthorizedException(
                            "USB debugging authorization was declined on Phone B.",
                        )
                    }
                }

                AdbProtocol.A_CLSE -> {
                    // Ignore stale CLSE from a previously interrupted session before CNXN completes
                    logger.log(AdbLogLevel.INFO, TAG_ADB, "Ignoring stale CLSE during handshake")
                }

                else -> {
                    logger.log(
                        AdbLogLevel.WARN,
                        TAG_ADB,
                        "Ignoring unexpected ${AdbProtocol.commandName(msg.command)} during handshake",
                    )
                }
            }
        }
    }

    /**
     * Streams an APK directly to Phone B via `exec:cmd package install -S <apkSize>` and returns
     * the exact verbatim output from Android's package manager.
     */
    suspend fun installApk(
        apkInputStream: InputStream,
        apkSize: Long,
        onProgress: (InstallProgress) -> Unit,
    ): ApkInstallOutcome {
        val session = sessionInfo
            ?: throw AdbIoException("Cannot install APK: ADB session is not connected")
        require(apkSize > 0L) { "APK size must be positive (got $apkSize)" }

        val startMs = System.currentTimeMillis()
        val localId = nextLocalId.getAndIncrement()
        val service = "exec:cmd package install -S $apkSize"
        val openPayload = "$service\u0000".toByteArray(Charsets.UTF_8)

        onProgress(
            InstallProgress(
                bytesSent = 0L,
                totalBytes = apkSize,
                bytesPerSecond = 0L,
                phase = InstallPhase.OPENING_STREAM,
            ),
        )
        logger.log(AdbLogLevel.TX, TAG_INSTALL, "OPEN localId=$localId -> $service")
        transport.writeMessage(
            AdbMessage(
                command = AdbProtocol.A_OPEN,
                arg0 = localId,
                arg1 = 0,
                payload = openPayload,
            ),
        )

        val outputBuffer = ByteArrayOutputStream()
        val remoteId = awaitStreamOpen(localId)
        logger.log(AdbLogLevel.INFO, TAG_INSTALL, "Stream opened (local=$localId, remote=$remoteId)")

        val chunkSize = minOf(session.maxPayloadSize, AdbProtocol.SAFE_USB_WRITE_CHUNK)
            .coerceAtLeast(1024)
        val buffer = ByteArray(chunkSize)
        var totalSent = 0L
        var streamClosedEarly = false
        var lastProgressReportMs = 0L

        while (totalSent < apkSize && !streamClosedEarly) {
            currentCoroutineContext().ensureActive()

            val remaining = (apkSize - totalSent).coerceAtMost(chunkSize.toLong()).toInt()
            val bytesRead = readUpTo(apkInputStream, buffer, remaining)
            if (bytesRead <= 0) {
                throw AdbIoException(
                    "APK stream ended early after $totalSent of $apkSize bytes",
                )
            }

            val chunk = if (bytesRead == buffer.size) buffer.copyOf() else buffer.copyOf(bytesRead)
            transport.writeMessage(
                AdbMessage(
                    command = AdbProtocol.A_WRTE,
                    arg0 = localId,
                    arg1 = remoteId,
                    payload = chunk,
                ),
            )
            totalSent += bytesRead

            // Wait for OKAY before sending next WRTE chunk (ADB flow control)
            streamClosedEarly = awaitWriteAckOrClose(
                localId = localId,
                remoteId = remoteId,
                outputBuffer = outputBuffer,
            )

            val now = System.currentTimeMillis()
            if (now - lastProgressReportMs >= 80L || totalSent == apkSize) {
                val elapsedSec = ((now - startMs).coerceAtLeast(1L)) / 1000.0
                val bps = (totalSent / elapsedSec).toLong()
                onProgress(
                    InstallProgress(
                        bytesSent = totalSent,
                        totalBytes = apkSize,
                        bytesPerSecond = bps,
                        phase = InstallPhase.STREAMING_APK,
                    ),
                )
                lastProgressReportMs = now
            }
        }

        if (!streamClosedEarly) {
            logger.log(
                AdbLogLevel.INFO,
                TAG_INSTALL,
                "Streamed $totalSent bytes; waiting for PackageManager verification on Phone B...",
            )
            onProgress(
                InstallProgress(
                    bytesSent = totalSent,
                    totalBytes = apkSize,
                    bytesPerSecond = 0L,
                    phase = InstallPhase.VERIFYING_ON_DEVICE,
                ),
            )
            drainUntilClose(
                localId = localId,
                remoteId = remoteId,
                outputBuffer = outputBuffer,
                verifyTimeoutMs = 120_000L,
            )
        }

        val durationMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
        val rawOutput = outputBuffer.toByteArray().decodeToString().trim()
        val succeeded = rawOutput.lineSequence().any { it.trim() == "Success" } ||
            rawOutput.startsWith("Success")

        logger.log(
            if (succeeded) AdbLogLevel.INFO else AdbLogLevel.ERROR,
            TAG_INSTALL,
            "Install finished in ${durationMs}ms: ${rawOutput.ifEmpty { "(no output)" }}",
        )

        return ApkInstallOutcome(
            succeeded = succeeded,
            rawOutput = rawOutput.ifEmpty { "No output returned by cmd package install" },
            bytesTransferred = totalSent,
            durationMs = durationMs,
        )
    }

    private suspend fun awaitStreamOpen(localId: Int): Int {
        val deadline = System.currentTimeMillis() + 15_000L
        while (true) {
            currentCoroutineContext().ensureActive()
            val msg = try {
                transport.readMessage(timeoutMs = 1_000, validateChecksum = validateIncomingChecksum)
            } catch (_: AdbReadTimeoutException) {
                if (System.currentTimeMillis() >= deadline) {
                    throw AdbReadTimeoutException("Timed out waiting for Phone B to open install stream")
                }
                continue
            }

            when (msg.command) {
                AdbProtocol.A_OKAY -> {
                    if (msg.arg1 == localId) {
                        return msg.arg0
                    }
                }
                AdbProtocol.A_CLSE -> {
                    if (msg.arg1 == localId) {
                        throw AdbIoException("Phone B refused to open install service (CLSE)")
                    }
                }
                AdbProtocol.A_WRTE -> {
                    // Acknowledge unexpected WRTE on another stream if any
                    if (msg.arg1 == localId) {
                        transport.writeMessage(AdbMessage(AdbProtocol.A_OKAY, localId, msg.arg0))
                    }
                }
            }
        }
    }

    /**
     * Waits for OKAY for our WRTE packet, while also draining any device WRTE output and handling CLSE.
     * Returns `true` if the device closed the stream early.
     */
    private suspend fun awaitWriteAckOrClose(
        localId: Int,
        remoteId: Int,
        outputBuffer: ByteArrayOutputStream,
    ): Boolean {
        val deadline = System.currentTimeMillis() + 30_000L
        while (true) {
            currentCoroutineContext().ensureActive()
            val msg = try {
                transport.readMessage(timeoutMs = 1_000, validateChecksum = validateIncomingChecksum)
            } catch (_: AdbReadTimeoutException) {
                if (System.currentTimeMillis() >= deadline) {
                    throw AdbReadTimeoutException("Timed out waiting for Phone B OKAY during APK transfer")
                }
                continue
            }

            if (msg.arg1 != localId) continue

            when (msg.command) {
                AdbProtocol.A_OKAY -> {
                    if (msg.arg0 == remoteId) return false
                }
                AdbProtocol.A_WRTE -> {
                    if (msg.payload.isNotEmpty()) {
                        outputBuffer.write(msg.payload)
                        logger.log(
                            AdbLogLevel.RX,
                            TAG_INSTALL,
                            "Device output: ${msg.payload.decodeToString().trim()}",
                        )
                    }
                    transport.writeMessage(AdbMessage(AdbProtocol.A_OKAY, localId, msg.arg0))
                }
                AdbProtocol.A_CLSE -> {
                    logger.log(AdbLogLevel.RX, TAG_INSTALL, "CLSE received during streaming")
                    transport.writeMessage(AdbMessage(AdbProtocol.A_CLSE, localId, msg.arg0))
                    return true
                }
            }
        }
    }

    private suspend fun drainUntilClose(
        localId: Int,
        remoteId: Int,
        outputBuffer: ByteArrayOutputStream,
        verifyTimeoutMs: Long,
    ) {
        val deadline = System.currentTimeMillis() + verifyTimeoutMs
        while (true) {
            currentCoroutineContext().ensureActive()
            val msg = try {
                transport.readMessage(timeoutMs = 1_000, validateChecksum = validateIncomingChecksum)
            } catch (_: AdbReadTimeoutException) {
                if (System.currentTimeMillis() >= deadline) {
                    throw AdbReadTimeoutException("Timed out waiting for install result from Phone B")
                }
                continue
            }

            if (msg.arg1 != localId) continue

            when (msg.command) {
                AdbProtocol.A_WRTE -> {
                    if (msg.payload.isNotEmpty()) {
                        outputBuffer.write(msg.payload)
                        logger.log(
                            AdbLogLevel.RX,
                            TAG_INSTALL,
                            "Device output: ${msg.payload.decodeToString().trim()}",
                        )
                    }
                    transport.writeMessage(AdbMessage(AdbProtocol.A_OKAY, localId, msg.arg0))
                }
                AdbProtocol.A_CLSE -> {
                    logger.log(AdbLogLevel.RX, TAG_INSTALL, "CLSE received — install stream closed")
                    transport.writeMessage(AdbMessage(AdbProtocol.A_CLSE, localId, remoteId))
                    return
                }
                AdbProtocol.A_OKAY -> {
                    // Late OKAY; ignore and continue waiting for output + CLSE
                }
            }
        }
    }

    private fun readUpTo(stream: InputStream, dest: ByteArray, maxBytes: Int): Int {
        var total = 0
        while (total < maxBytes) {
            val n = stream.read(dest, total, maxBytes - total)
            if (n < 0) break
            total += n
        }
        return total
    }

    override fun close() {
        sessionInfo = null
        transport.close()
    }

    companion object {
        private const val TAG_ADB = "ADB"
        private const val TAG_INSTALL = "INSTALL"
    }
}
