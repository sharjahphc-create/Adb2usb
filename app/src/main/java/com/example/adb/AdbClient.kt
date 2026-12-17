package com.example.adb

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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

data class SplitApkPart(
    val name: String,
    val sizeBytes: Long,
    val openStream: () -> InputStream,
)

class AdbUnauthorizedException(message: String) : AdbIoException(message)

/**
 * Pure-Kotlin ADB client supporting USB & TCP handshake (CNXN/AUTH), shell commands,
 * `tcpip:<port>` wireless switching, single-APK streaming (`exec:cmd package install -S <size>`),
 * and multi-APK / split-APK streaming (`install-create` / `install-write` / `install-commit`).
 */
class AdbClient(
    private val transport: AdbTransport,
    private val keyManager: AdbKeyManager,
    private val logger: AdbLogger,
) : Closeable {

    private val nextLocalId = AtomicInteger(1)
    private val sessionMutex = Mutex()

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
     */
    suspend fun connect(
        authWaitTimeoutMs: Long = 60_000L,
        onAwaitingAuthorization: () -> Unit = {},
    ): AdbSessionInfo = sessionMutex.withLock {
        val advertisedVersion = if (transport.supportsTlsUpgrade()) {
            AdbProtocol.VERSION_SKIP_CHECKSUM
        } else {
            AdbProtocol.VERSION_1_0_0
        }
        val cnxnPayload = AdbProtocol.HOST_BANNER.toByteArray(Charsets.UTF_8)
        val cnxnMsg = AdbMessage(
            command = AdbProtocol.A_CNXN,
            arg0 = advertisedVersion,
            arg1 = AdbProtocol.MAX_DATA_ADVERTISED,
            payload = cnxnPayload,
        )

        logger.log(
            AdbLogLevel.TX,
            TAG_ADB,
            "CNXN (${transport.description}) version=0x${advertisedVersion.toString(16)} maxdata=${AdbProtocol.MAX_DATA_ADVERTISED}",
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
                            "Phone B did not authorize debugging in time. Tap Allow on Phone B and retry.",
                        )
                    }
                    continue
                }
                if (now - handshakeStartMs >= initialTimeoutMs) {
                    throw AdbReadTimeoutException(
                        "No ADB response from Phone B. Make sure USB Debugging is enabled.",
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
                    return@withLock info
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
                        logger.log(
                            AdbLogLevel.WARN,
                            TAG_ADB,
                            "Phone B rejected authorization or re-challenged AUTH_TOKEN",
                        )
                        throw AdbUnauthorizedException(
                            "Debugging authorization was declined on Phone B.",
                        )
                    }
                }

                AdbProtocol.A_STLS -> {
                    if (!transport.supportsTlsUpgrade()) {
                        throw AdbIoException("Device requested STLS on a transport without TLS support")
                    }
                    logger.log(
                        AdbLogLevel.TX,
                        TAG_ADB,
                        "STLS version=0x${AdbProtocol.A_STLS_VERSION.toString(16)} -> upgrading to TLS 1.3",
                    )
                    transport.writeMessage(
                        AdbMessage(
                            command = AdbProtocol.A_STLS,
                            arg0 = AdbProtocol.A_STLS_VERSION,
                            arg1 = 0,
                        ),
                    )
                    val sslContext = AdbCertificateBuilder.createTls13SslContext(
                        keyManager.getOrCreateKeyPair(),
                        preferConscrypt = true,
                    )
                    transport.upgradeToTls(sslContext)
                    logger.log(
                        AdbLogLevel.INFO,
                        TAG_ADB,
                        "TLS 1.3 channel ready — awaiting encrypted CNXN from Phone B",
                    )
                }

                AdbProtocol.A_CLSE -> {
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
        @Suppress("UNREACHABLE_CODE")
        error("Unreachable")
    }

    /**
     * Runs a non-interactive ADB shell command (`shell:<command>`) and returns its verbatim output.
     */
    suspend fun executeShellCommand(
        command: String,
        timeoutMs: Long = 30_000L,
    ): String = sessionMutex.withLock {
        executeServiceLocked(
            service = "shell:$command",
            timeoutMs = timeoutMs,
            logTag = TAG_SHELL,
        )
    }

    /**
     * Instructs Phone B's `adbd` to restart in Wireless TCP/IP mode on [port] (`tcpip:<port>`).
     */
    suspend fun enableTcpIp(port: Int = 5555): String = sessionMutex.withLock {
        require(port in 1..65535) { "Invalid TCP port: $port" }
        executeServiceLocked(
            service = "tcpip:$port",
            timeoutMs = 10_000L,
            logTag = TAG_ADB,
        )
    }

    /**
     * Attempts to detect Phone B's current Wi-Fi IPv4 address via ADB shell.
     */
    suspend fun detectDeviceWifiIp(): String? {
        val output = runCatching {
            executeShellCommand("ip -f inet addr show wlan0; ip route")
        }.getOrNull() ?: return null
        return parseIpv4Address(output)
    }

    /**
     * Streams a single APK directly to Phone B via `exec:cmd package install -S <apkSize>`.
     */
    suspend fun installApk(
        apkInputStream: InputStream,
        apkSize: Long,
        onProgress: (InstallProgress) -> Unit,
    ): ApkInstallOutcome = sessionMutex.withLock {
        val session = sessionInfo
            ?: throw AdbIoException("Cannot install APK: ADB session is not connected")
        require(apkSize > 0L) { "APK size must be positive (got $apkSize)" }

        val startMs = System.currentTimeMillis()
        val output = streamIntoServiceLocked(
            service = "exec:cmd package install -S $apkSize",
            inputStream = apkInputStream,
            streamSize = apkSize,
            sessionMaxPayload = session.maxPayloadSize,
            baseBytesSent = 0L,
            overallTotalBytes = apkSize,
            startMs = startMs,
            verifyAfterStream = true,
            onProgress = onProgress,
        )

        val durationMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
        val trimmed = output.trim()
        val succeeded = isPackageSuccess(trimmed)

        logger.log(
            if (succeeded) AdbLogLevel.INFO else AdbLogLevel.ERROR,
            TAG_INSTALL,
            "Install finished in ${durationMs}ms: ${trimmed.ifEmpty { "(no output)" }}",
        )

        ApkInstallOutcome(
            succeeded = succeeded,
            rawOutput = trimmed.ifEmpty { "No output returned by cmd package install" },
            bytesTransferred = apkSize,
            durationMs = durationMs,
        )
    }

    /**
     * Installs an app composed of multiple split APKs (base.apk + config splits) using Android's
     * staged `cmd package install-create` / `install-write` / `install-commit` workflow.
     */
    suspend fun installSplitApks(
        parts: List<SplitApkPart>,
        onProgress: (InstallProgress) -> Unit,
    ): ApkInstallOutcome = sessionMutex.withLock {
        val session = sessionInfo
            ?: throw AdbIoException("Cannot install split APKs: ADB session is not connected")
        require(parts.isNotEmpty()) { "Split APK list cannot be empty" }

        val totalBytes = parts.sumOf { it.sizeBytes }
        require(totalBytes > 0L) { "Total APK size must be positive" }

        val startMs = System.currentTimeMillis()
        onProgress(
            InstallProgress(
                bytesSent = 0L,
                totalBytes = totalBytes,
                bytesPerSecond = 0L,
                phase = InstallPhase.OPENING_STREAM,
            ),
        )

        val createOutput = executeServiceLocked(
            service = "shell:cmd package install-create -S $totalBytes",
            timeoutMs = 15_000L,
            logTag = TAG_INSTALL,
        ).trim()

        val sessionId = SESSION_ID_REGEX.find(createOutput)?.groupValues?.get(1)
            ?: throw AdbIoException("Could not create install session: $createOutput")

        logger.log(TAG_INSTALL_INFO, TAG_INSTALL, "Created staged install session $sessionId for ${parts.size} APK parts")

        var cumulativeBytes = 0L
        try {
            for ((index, part) in parts.withIndex()) {
                val safeName = part.name.replace(Regex("[^A-Za-z0-9._-]"), "_")
                    .ifBlank { "split_$index.apk" }
                val writeOut = part.openStream().use { input ->
                    streamIntoServiceLocked(
                        service = "exec:cmd package install-write -S ${part.sizeBytes} $sessionId $safeName",
                        inputStream = input,
                        streamSize = part.sizeBytes,
                        sessionMaxPayload = session.maxPayloadSize,
                        baseBytesSent = cumulativeBytes,
                        overallTotalBytes = totalBytes,
                        startMs = startMs,
                        verifyAfterStream = false,
                        onProgress = onProgress,
                    )
                }.trim()

                if (!isPackageSuccess(writeOut) && writeOut.isNotEmpty()) {
                    throw AdbIoException("Failed writing $safeName: $writeOut")
                }
                cumulativeBytes += part.sizeBytes
            }

            onProgress(
                InstallProgress(
                    bytesSent = totalBytes,
                    totalBytes = totalBytes,
                    bytesPerSecond = 0L,
                    phase = InstallPhase.VERIFYING_ON_DEVICE,
                ),
            )

            val commitOutput = executeServiceLocked(
                service = "shell:cmd package install-commit $sessionId",
                timeoutMs = 120_000L,
                logTag = TAG_INSTALL,
            ).trim()

            val durationMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            val succeeded = isPackageSuccess(commitOutput)
            logger.log(
                if (succeeded) AdbLogLevel.INFO else AdbLogLevel.ERROR,
                TAG_INSTALL,
                "Split install finished in ${durationMs}ms: ${commitOutput.ifEmpty { "(no output)" }}",
            )

            ApkInstallOutcome(
                succeeded = succeeded,
                rawOutput = commitOutput.ifEmpty { "No output returned by install-commit" },
                bytesTransferred = totalBytes,
                durationMs = durationMs,
            )
        } catch (e: Exception) {
            runCatching {
                executeServiceLocked(
                    service = "shell:cmd package install-abandon $sessionId",
                    timeoutMs = 5_000L,
                    logTag = TAG_INSTALL,
                )
            }
            throw e
        }
    }

    private suspend fun executeServiceLocked(
        service: String,
        timeoutMs: Long,
        logTag: String,
    ): String {
        if (sessionInfo == null) {
            throw AdbIoException("ADB session is not connected")
        }
        val localId = nextLocalId.getAndIncrement()
        logger.log(AdbLogLevel.TX, logTag, "OPEN localId=$localId -> $service")
        transport.writeMessage(
            AdbMessage(
                command = AdbProtocol.A_OPEN,
                arg0 = localId,
                arg1 = 0,
                payload = "$service\u0000".toByteArray(Charsets.UTF_8),
            ),
        )

        val remoteId = awaitStreamOpen(localId)
        val outputBuffer = ByteArrayOutputStream()
        drainUntilClose(
            localId = localId,
            remoteId = remoteId,
            outputBuffer = outputBuffer,
            verifyTimeoutMs = timeoutMs,
            logChunks = false,
        )
        return outputBuffer.toByteArray().decodeToString()
    }

    private suspend fun streamIntoServiceLocked(
        service: String,
        inputStream: InputStream,
        streamSize: Long,
        sessionMaxPayload: Int,
        baseBytesSent: Long,
        overallTotalBytes: Long,
        startMs: Long,
        verifyAfterStream: Boolean,
        onProgress: (InstallProgress) -> Unit,
    ): String {
        val localId = nextLocalId.getAndIncrement()
        if (baseBytesSent == 0L) {
            onProgress(
                InstallProgress(
                    bytesSent = 0L,
                    totalBytes = overallTotalBytes,
                    bytesPerSecond = 0L,
                    phase = InstallPhase.OPENING_STREAM,
                ),
            )
        }

        logger.log(AdbLogLevel.TX, TAG_INSTALL, "OPEN localId=$localId -> $service")
        transport.writeMessage(
            AdbMessage(
                command = AdbProtocol.A_OPEN,
                arg0 = localId,
                arg1 = 0,
                payload = "$service\u0000".toByteArray(Charsets.UTF_8),
            ),
        )

        val outputBuffer = ByteArrayOutputStream()
        val remoteId = awaitStreamOpen(localId)
        logger.log(AdbLogLevel.INFO, TAG_INSTALL, "Stream opened (local=$localId, remote=$remoteId)")

        val chunkSize = minOf(sessionMaxPayload, AdbProtocol.SAFE_USB_WRITE_CHUNK)
            .coerceAtLeast(1024)
        val buffer = ByteArray(chunkSize)
        var sentInPart = 0L
        var streamClosedEarly = false
        var lastProgressReportMs = 0L

        while (sentInPart < streamSize && !streamClosedEarly) {
            currentCoroutineContext().ensureActive()

            val remaining = (streamSize - sentInPart).coerceAtMost(chunkSize.toLong()).toInt()
            val bytesRead = readUpTo(inputStream, buffer, remaining)
            if (bytesRead <= 0) {
                throw AdbIoException(
                    "APK stream ended early after $sentInPart of $streamSize bytes",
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
            sentInPart += bytesRead

            streamClosedEarly = awaitWriteAckOrClose(
                localId = localId,
                remoteId = remoteId,
                outputBuffer = outputBuffer,
            )

            val now = System.currentTimeMillis()
            val overallSent = baseBytesSent + sentInPart
            if (now - lastProgressReportMs >= 80L || sentInPart == streamSize) {
                val elapsedSec = ((now - startMs).coerceAtLeast(1L)) / 1000.0
                val bps = (overallSent / elapsedSec).toLong()
                onProgress(
                    InstallProgress(
                        bytesSent = overallSent,
                        totalBytes = overallTotalBytes,
                        bytesPerSecond = bps,
                        phase = InstallPhase.STREAMING_APK,
                    ),
                )
                lastProgressReportMs = now
            }
        }

        if (!streamClosedEarly) {
            if (verifyAfterStream) {
                logger.log(
                    AdbLogLevel.INFO,
                    TAG_INSTALL,
                    "Streamed $streamSize bytes; waiting for PackageManager verification on Phone B...",
                )
                onProgress(
                    InstallProgress(
                        bytesSent = baseBytesSent + sentInPart,
                        totalBytes = overallTotalBytes,
                        bytesPerSecond = 0L,
                        phase = InstallPhase.VERIFYING_ON_DEVICE,
                    ),
                )
            }
            drainUntilClose(
                localId = localId,
                remoteId = remoteId,
                outputBuffer = outputBuffer,
                verifyTimeoutMs = if (verifyAfterStream) 120_000L else 30_000L,
                logChunks = true,
            )
        }

        return outputBuffer.toByteArray().decodeToString()
    }

    private suspend fun awaitStreamOpen(localId: Int): Int {
        val deadline = System.currentTimeMillis() + 15_000L
        while (true) {
            currentCoroutineContext().ensureActive()
            val msg = try {
                transport.readMessage(timeoutMs = 1_000, validateChecksum = validateIncomingChecksum)
            } catch (_: AdbReadTimeoutException) {
                if (System.currentTimeMillis() >= deadline) {
                    throw AdbReadTimeoutException("Timed out waiting for Phone B to open ADB stream")
                }
                continue
            }

            when (msg.command) {
                AdbProtocol.A_OKAY -> {
                    if (msg.arg1 == localId) return msg.arg0
                }
                AdbProtocol.A_CLSE -> {
                    if (msg.arg1 == localId) {
                        throw AdbIoException("Phone B refused to open ADB service (CLSE)")
                    }
                }
                AdbProtocol.A_WRTE -> {
                    if (msg.arg1 == localId) {
                        transport.writeMessage(AdbMessage(AdbProtocol.A_OKAY, localId, msg.arg0))
                    }
                }
            }
        }
    }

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
                    throw AdbReadTimeoutException("Timed out waiting for Phone B OKAY during transfer")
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
        logChunks: Boolean,
    ) {
        val deadline = System.currentTimeMillis() + verifyTimeoutMs
        while (true) {
            currentCoroutineContext().ensureActive()
            val msg = try {
                transport.readMessage(timeoutMs = 1_000, validateChecksum = validateIncomingChecksum)
            } catch (_: AdbReadTimeoutException) {
                if (System.currentTimeMillis() >= deadline) {
                    throw AdbReadTimeoutException("Timed out waiting for command output from Phone B")
                }
                continue
            }

            if (msg.arg1 != localId) continue

            when (msg.command) {
                AdbProtocol.A_WRTE -> {
                    if (msg.payload.isNotEmpty()) {
                        outputBuffer.write(msg.payload)
                        if (logChunks) {
                            logger.log(
                                AdbLogLevel.RX,
                                TAG_INSTALL,
                                "Device output: ${msg.payload.decodeToString().trim()}",
                            )
                        }
                    }
                    transport.writeMessage(AdbMessage(AdbProtocol.A_OKAY, localId, msg.arg0))
                }
                AdbProtocol.A_CLSE -> {
                    transport.writeMessage(AdbMessage(AdbProtocol.A_CLSE, localId, remoteId))
                    return
                }
                AdbProtocol.A_OKAY -> Unit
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
        private const val TAG_SHELL = "SHELL"
        private val TAG_INSTALL_INFO = AdbLogLevel.INFO

        private val SESSION_ID_REGEX = Regex("""\[(\d+)]""")
        private val IPV4_INET_REGEX = Regex("""inet\s+(\d{1,3}(?:\.\d{1,3}){3})/""")
        private val IPV4_SRC_REGEX = Regex("""src\s+(\d{1,3}(?:\.\d{1,3}){3})""")

        internal fun isPackageSuccess(output: String): Boolean {
            return output.lineSequence().any { it.trim().startsWith("Success") }
        }

        internal fun parseIpv4Address(shellOutput: String): String? {
            val fromInet = IPV4_INET_REGEX.findAll(shellOutput)
                .map { it.groupValues[1] }
                .firstOrNull { !it.startsWith("127.") }
            if (fromInet != null) return fromInet

            return IPV4_SRC_REGEX.findAll(shellOutput)
                .map { it.groupValues[1] }
                .firstOrNull { !it.startsWith("127.") }
        }
    }
}
