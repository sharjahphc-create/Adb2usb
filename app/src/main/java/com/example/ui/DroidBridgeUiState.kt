package com.example.ui

import com.example.adb.AdbLogLevel
import com.example.adb.AdbSessionInfo
import com.example.adb.ApkInstallOutcome
import com.example.adb.InstallProgress
import com.example.usb.SelectedApkFile
import com.example.usb.UsbAdbDevice

sealed interface ConnectionUiState {
    data object UsbHostUnsupported : ConnectionUiState

    data class NoDevice(
        val nonAdbDeviceCount: Int = 0,
        val nonAdbSummaries: List<String> = emptyList(),
    ) : ConnectionUiState

    data class PermissionRequired(
        val usbDevice: UsbAdbDevice,
    ) : ConnectionUiState

    data class ReadyToConnect(
        val usbDevice: UsbAdbDevice,
    ) : ConnectionUiState

    data class Connecting(
        val usbDevice: UsbAdbDevice,
    ) : ConnectionUiState

    data class Unauthorized(
        val usbDevice: UsbAdbDevice,
        val awaitingApproval: Boolean,
        val detailMessage: String,
    ) : ConnectionUiState

    data class Connected(
        val usbDevice: UsbAdbDevice,
        val session: AdbSessionInfo,
    ) : ConnectionUiState

    data class Unplugged(
        val lastDeviceLabel: String?,
        val duringTransfer: Boolean,
    ) : ConnectionUiState

    data class Error(
        val usbDevice: UsbAdbDevice?,
        val message: String,
    ) : ConnectionUiState
}

sealed interface InstallUiState {
    data object Idle : InstallUiState

    data class InProgress(
        val progress: InstallProgress,
    ) : InstallUiState

    data class Finished(
        val outcome: ApkInstallOutcome,
    ) : InstallUiState

    data class Failed(
        val message: String,
    ) : InstallUiState
}

data class DebugLogEntry(
    val id: Long,
    val timestamp: String,
    val level: AdbLogLevel,
    val tag: String,
    val message: String,
)

data class DroidBridgeUiState(
    val connectionState: ConnectionUiState = ConnectionUiState.NoDevice(),
    val rsaKeyFingerprint: String = "",
    val selectedApk: SelectedApkFile? = null,
    val apkSelectionError: String? = null,
    val installState: InstallUiState = InstallUiState.Idle,
    val logs: List<DebugLogEntry> = emptyList(),
)
