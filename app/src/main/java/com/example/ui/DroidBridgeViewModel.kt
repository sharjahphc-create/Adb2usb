package com.example.ui

import android.app.Application
import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.adb.AdbClient
import com.example.adb.AdbDisconnectedException
import com.example.adb.AdbKeyManager
import com.example.adb.AdbLogLevel
import com.example.adb.AdbLogger
import com.example.adb.AdbUnauthorizedException
import com.example.usb.ApkDocumentHelper
import com.example.usb.UsbAdbDevice
import com.example.usb.UsbAdbScanner
import com.example.usb.UsbAdbTransport
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DroidBridgeViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext: Context = application.applicationContext
    private val usbManager: UsbManager =
        appContext.getSystemService(Context.USB_SERVICE) as UsbManager
    private val scanner = UsbAdbScanner(appContext, usbManager)
    private val keyManager = AdbKeyManager(File(appContext.filesDir, "adb_keys"))

    private val logIdCounter = AtomicLong(1L)
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    private val _uiState = MutableStateFlow(DroidBridgeUiState())
    val uiState: StateFlow<DroidBridgeUiState> = _uiState.asStateFlow()

    @Volatile
    private var activeClient: AdbClient? = null

    @Volatile
    private var activeUsbDevice: UsbAdbDevice? = null

    private var connectJob: Job? = null
    private var installJob: Job? = null

    private val adbLogger = AdbLogger { level, tag, message ->
        appendLog(level, tag, message)
    }

    init {
        initializeKeyAndScan()
    }

    private fun initializeKeyAndScan() {
        viewModelScope.launch {
            val existed = withContext(Dispatchers.IO) { keyManager.hasPersistedKey() }
            val fingerprint = withContext(Dispatchers.IO) {
                keyManager.getOrCreateKeyPair()
                keyManager.getMd5Fingerprint()
            }
            _uiState.update { it.copy(rsaKeyFingerprint = fingerprint) }
            appendLog(
                AdbLogLevel.INFO,
                TAG_KEY,
                if (existed) {
                    "Loaded persisted 2048-bit RSA key (MD5 $fingerprint)"
                } else {
                    "Generated & saved new 2048-bit RSA key (MD5 $fingerprint)"
                },
            )
            scanUsbDevices(autoConnectIfPermitted = true)
        }
    }

    fun scanUsbDevices(autoConnectIfPermitted: Boolean = false) {
        val currentConn = _uiState.value.connectionState
        if (currentConn is ConnectionUiState.Connected) {
            // Verify our active device is still physically on the USB bus
            val stillAttached = runCatching {
                usbManager.deviceList.containsKey(currentConn.usbDevice.deviceName)
            }.getOrDefault(false)
            if (stillAttached) {
                appendLog(AdbLogLevel.INFO, TAG_USB, "ADB session still active on ${currentConn.usbDevice.vidPid}")
                return
            } else {
                handleUsbDetached(currentConn.usbDevice.deviceName)
                return
            }
        }

        val scan = scanner.scan()
        if (!scan.usbHostSupported) {
            appendLog(AdbLogLevel.WARN, TAG_USB, "Device does not report FEATURE_USB_HOST")
            _uiState.update { it.copy(connectionState = ConnectionUiState.UsbHostUnsupported) }
            return
        }

        val adbDevice = scan.adbDevices.firstOrNull()
        if (adbDevice == null) {
            if (scan.nonAdbDeviceCount > 0) {
                appendLog(
                    AdbLogLevel.WARN,
                    TAG_USB,
                    "Found ${scan.nonAdbDeviceCount} USB device(s) but none expose ADB (0xFF/0x42/0x01): ${scan.nonAdbDeviceSummaries.joinToString()}",
                )
            } else {
                appendLog(AdbLogLevel.INFO, TAG_USB, "USB bus scan complete: no OTG devices attached")
            }
            _uiState.update {
                it.copy(
                    connectionState = ConnectionUiState.NoDevice(
                        nonAdbDeviceCount = scan.nonAdbDeviceCount,
                        nonAdbSummaries = scan.nonAdbDeviceSummaries,
                    ),
                )
            }
            return
        }

        appendLog(
            AdbLogLevel.INFO,
            TAG_USB,
            "Found ADB device ${adbDevice.displayName} [${adbDevice.vidPid}] ${adbDevice.endpointSummary}",
        )

        if (scanner.hasPermission(adbDevice.device)) {
            _uiState.update { it.copy(connectionState = ConnectionUiState.ReadyToConnect(adbDevice)) }
            if (autoConnectIfPermitted) {
                connectToDevice(adbDevice)
            }
        } else {
            appendLog(AdbLogLevel.INFO, TAG_USB, "USB Host permission not yet granted for ${adbDevice.vidPid}")
            _uiState.update { it.copy(connectionState = ConnectionUiState.PermissionRequired(adbDevice)) }
        }
    }

    fun onUsbDeviceAttached(device: UsbDevice?) {
        if (device == null) {
            scanUsbDevices(autoConnectIfPermitted = true)
            return
        }
        appendLog(
            AdbLogLevel.INFO,
            TAG_USB,
            "USB_DEVICE_ATTACHED: ${device.deviceName} (0x${device.vendorId.toString(16)}:0x${device.productId.toString(16)})",
        )
        val adbDevice = scanner.findAdbDevice(device)
        if (adbDevice == null) {
            appendLog(
                AdbLogLevel.WARN,
                TAG_USB,
                "Attached device has no ADB interface (0xFF/0x42/0x01); check USB Debugging on Phone B",
            )
            scanUsbDevices(autoConnectIfPermitted = false)
            return
        }
        if (scanner.hasPermission(adbDevice.device)) {
            connectToDevice(adbDevice)
        } else {
            _uiState.update { it.copy(connectionState = ConnectionUiState.PermissionRequired(adbDevice)) }
            requestUsbPermission(adbDevice)
        }
    }

    fun onUsbPermissionResult(device: UsbDevice?, granted: Boolean) {
        appendLog(
            if (granted) AdbLogLevel.INFO else AdbLogLevel.WARN,
            TAG_USB,
            "USB permission ${if (granted) "GRANTED" else "DENIED"} for ${device?.deviceName ?: "unknown device"}",
        )
        val adbDevice = device?.let { scanner.findAdbDevice(it) }
            ?: scanner.scan().adbDevices.firstOrNull()

        if (adbDevice == null) {
            scanUsbDevices(autoConnectIfPermitted = false)
            return
        }

        if (granted) {
            connectToDevice(adbDevice)
        } else {
            _uiState.update { it.copy(connectionState = ConnectionUiState.PermissionRequired(adbDevice)) }
        }
    }

    fun onUsbDeviceDetached(device: UsbDevice?) {
        handleUsbDetached(device?.deviceName)
    }

    private fun handleUsbDetached(detachedDeviceName: String?) {
        val currentActive = activeUsbDevice
        val wasTrackingThis = currentActive == null ||
            detachedDeviceName == null ||
            currentActive.deviceName == detachedDeviceName

        appendLog(
            AdbLogLevel.WARN,
            TAG_USB,
            "USB_DEVICE_DETACHED: ${detachedDeviceName ?: "active device"}",
        )

        if (!wasTrackingThis) return

        val wasInstalling = _uiState.value.installState is InstallUiState.InProgress
        val lastLabel = currentActive?.displayName
            ?: (_uiState.value.connectionState as? ConnectionUiState.Connected)?.session?.banner?.displayTitle

        teardownActiveSession()

        _uiState.update { state ->
            state.copy(
                connectionState = ConnectionUiState.Unplugged(
                    lastDeviceLabel = lastLabel,
                    duringTransfer = wasInstalling,
                ),
                installState = if (wasInstalling) {
                    InstallUiState.Failed("USB cable unplugged during APK transfer.")
                } else {
                    state.installState
                },
            )
        }
    }

    fun requestUsbPermission(adbDevice: UsbAdbDevice) {
        appendLog(AdbLogLevel.INFO, TAG_USB, "Requesting Android USB permission for ${adbDevice.vidPid}")
        scanner.requestPermission(adbDevice.device)
    }

    fun connectToDevice(adbDevice: UsbAdbDevice) {
        if (!scanner.hasPermission(adbDevice.device)) {
            _uiState.update { it.copy(connectionState = ConnectionUiState.PermissionRequired(adbDevice)) }
            requestUsbPermission(adbDevice)
            return
        }

        teardownActiveSession()
        activeUsbDevice = adbDevice
        _uiState.update {
            it.copy(
                connectionState = ConnectionUiState.Connecting(adbDevice),
                installState = if (it.installState is InstallUiState.InProgress) {
                    InstallUiState.Idle
                } else {
                    it.installState
                },
            )
        }

        connectJob = viewModelScope.launch {
            try {
                val client = withContext(Dispatchers.IO) {
                    appendLog(
                        AdbLogLevel.INFO,
                        TAG_USB,
                        "Opening USB connection & claiming ADB interface #${adbDevice.adbInterface.id}",
                    )
                    val transport = UsbAdbTransport.open(usbManager, adbDevice)
                    AdbClient(transport, keyManager, adbLogger)
                }
                activeClient = client

                val session = withContext(Dispatchers.IO) {
                    client.connect(
                        authWaitTimeoutMs = 60_000L,
                        onAwaitingAuthorization = {
                            _uiState.update {
                                it.copy(
                                    connectionState = ConnectionUiState.Unauthorized(
                                        usbDevice = adbDevice,
                                        awaitingApproval = true,
                                        detailMessage = "Sent host RSA public key. Tap Allow on Phone B.",
                                    ),
                                )
                            }
                        },
                    )
                }

                _uiState.update {
                    it.copy(
                        connectionState = ConnectionUiState.Connected(
                            usbDevice = adbDevice,
                            session = session,
                        ),
                    )
                }
            } catch (_: CancellationException) {
                appendLog(AdbLogLevel.INFO, TAG_ADB, "Connection attempt cancelled")
            } catch (e: AdbUnauthorizedException) {
                teardownActiveSession()
                _uiState.update {
                    it.copy(
                        connectionState = ConnectionUiState.Unauthorized(
                            usbDevice = adbDevice,
                            awaitingApproval = false,
                            detailMessage = e.message ?: "Phone B is unauthorized.",
                        ),
                    )
                }
            } catch (e: AdbDisconnectedException) {
                appendLog(AdbLogLevel.WARN, TAG_USB, e.message ?: "USB disconnected during handshake")
                teardownActiveSession()
                _uiState.update {
                    it.copy(
                        connectionState = ConnectionUiState.Unplugged(
                            lastDeviceLabel = adbDevice.displayName,
                            duringTransfer = false,
                        ),
                    )
                }
            } catch (e: Exception) {
                appendLog(AdbLogLevel.ERROR, TAG_ADB, "Handshake failed: ${e.message}")
                teardownActiveSession()
                _uiState.update {
                    it.copy(
                        connectionState = ConnectionUiState.Error(
                            usbDevice = adbDevice,
                            message = e.message ?: "ADB connection error",
                        ),
                    )
                }
            }
        }
    }

    fun cancelConnection() {
        val dev = activeUsbDevice
        teardownActiveSession()
        if (dev != null && scanner.hasPermission(dev.device)) {
            _uiState.update { it.copy(connectionState = ConnectionUiState.ReadyToConnect(dev)) }
        } else {
            scanUsbDevices(autoConnectIfPermitted = false)
        }
    }

    fun disconnect() {
        appendLog(AdbLogLevel.INFO, TAG_ADB, "Disconnecting ADB session")
        val dev = activeUsbDevice
        teardownActiveSession()
        if (dev != null && runCatching { usbManager.deviceList.containsKey(dev.deviceName) }.getOrDefault(false)) {
            _uiState.update {
                it.copy(
                    connectionState = ConnectionUiState.ReadyToConnect(dev),
                    installState = InstallUiState.Idle,
                )
            }
        } else {
            scanUsbDevices(autoConnectIfPermitted = false)
        }
    }

    fun onApkPicked(uri: Uri?) {
        if (uri == null) return
        viewModelScope.launch {
            try {
                val apk = withContext(Dispatchers.IO) {
                    ApkDocumentHelper.inspect(appContext.contentResolver, uri)
                }
                appendLog(
                    AdbLogLevel.INFO,
                    TAG_APK,
                    "Selected ${apk.displayName} (${ApkDocumentHelper.formatBytes(apk.sizeBytes)}, ${apk.sizeBytes} bytes)",
                )
                _uiState.update {
                    it.copy(
                        selectedApk = apk,
                        apkSelectionError = null,
                        installState = InstallUiState.Idle,
                    )
                }
            } catch (e: Exception) {
                val msg = e.message ?: "Unable to read selected file"
                appendLog(AdbLogLevel.ERROR, TAG_APK, msg)
                _uiState.update { it.copy(apkSelectionError = msg) }
            }
        }
    }

    fun startApkInstall() {
        val client = activeClient
        val apk = _uiState.value.selectedApk
        val connState = _uiState.value.connectionState

        if (client == null || connState !is ConnectionUiState.Connected) {
            appendLog(AdbLogLevel.WARN, TAG_APK, "Cannot install: Phone B is not connected")
            return
        }
        if (apk == null) {
            appendLog(AdbLogLevel.WARN, TAG_APK, "Cannot install: no APK selected")
            return
        }
        if (installJob?.isActive == true) return

        installJob = viewModelScope.launch {
            try {
                val outcome = withContext(Dispatchers.IO) {
                    ApkDocumentHelper.openInputStream(appContext.contentResolver, apk.uri).use { stream ->
                        client.installApk(
                            apkInputStream = stream,
                            apkSize = apk.sizeBytes,
                            onProgress = { progress ->
                                _uiState.update { it.copy(installState = InstallUiState.InProgress(progress)) }
                            },
                        )
                    }
                }
                _uiState.update { it.copy(installState = InstallUiState.Finished(outcome)) }
            } catch (_: CancellationException) {
                appendLog(AdbLogLevel.WARN, TAG_APK, "APK install cancelled by user")
                _uiState.update { it.copy(installState = InstallUiState.Failed("Installation cancelled.")) }
            } catch (e: AdbDisconnectedException) {
                appendLog(AdbLogLevel.ERROR, TAG_USB, e.message ?: "USB disconnected during install")
                val label = connState.session.banner.displayTitle
                teardownActiveSession()
                _uiState.update {
                    it.copy(
                        connectionState = ConnectionUiState.Unplugged(
                            lastDeviceLabel = label,
                            duringTransfer = true,
                        ),
                        installState = InstallUiState.Failed("USB cable unplugged during APK transfer."),
                    )
                }
            } catch (e: Exception) {
                val msg = e.message ?: "Unknown installation error"
                appendLog(AdbLogLevel.ERROR, TAG_APK, "Install error: $msg")
                _uiState.update { it.copy(installState = InstallUiState.Failed(msg)) }
            }
        }
    }

    fun cancelApkInstall() {
        installJob?.cancel()
        installJob = null
    }

    fun clearLogs() {
        _uiState.update { it.copy(logs = emptyList()) }
    }

    fun formatLogsForClipboard(): String {
        return _uiState.value.logs.joinToString("\n") { entry ->
            "${entry.timestamp} [${entry.level.name}/${entry.tag}] ${entry.message}"
        }
    }

    private fun appendLog(level: AdbLogLevel, tag: String, message: String) {
        val entry = DebugLogEntry(
            id = logIdCounter.getAndIncrement(),
            timestamp = synchronized(timeFormat) { timeFormat.format(Date()) },
            level = level,
            tag = tag,
            message = message,
        )
        _uiState.update { state ->
            val updated = (state.logs + entry).takeLast(MAX_LOG_ENTRIES)
            state.copy(logs = updated)
        }
    }

    private fun teardownActiveSession() {
        installJob?.cancel()
        installJob = null
        connectJob?.cancel()
        connectJob = null
        val client = activeClient
        activeClient = null
        activeUsbDevice = null
        if (client != null) {
            runCatching { client.close() }
        }
    }

    override fun onCleared() {
        super.onCleared()
        teardownActiveSession()
    }

    companion object {
        private const val MAX_LOG_ENTRIES = 300
        private const val TAG_KEY = "KEY"
        private const val TAG_USB = "USB"
        private const val TAG_ADB = "ADB"
        private const val TAG_APK = "APK"
    }
}
