package com.example.ui

import android.net.Uri
import com.example.adb.AdbLogLevel
import com.example.adb.AdbSessionInfo
import com.example.adb.ApkInstallOutcome
import com.example.adb.InstallProgress
import com.example.adb.RemotePackageActionResult
import com.example.adb.RemotePackageEntry
import com.example.adb.RemotePackageFilter
import com.example.usb.LocalInstalledApp
import com.example.usb.UsbAdbDevice
import java.io.File

enum class DroidBridgeTab {
    BRIDGE,
    SIDELOAD,
    APPS,
    SHELL,
}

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
        val label: String,
        val usbDevice: UsbAdbDevice? = null,
        val wifiTarget: String? = null,
    ) : ConnectionUiState

    data class Unauthorized(
        val label: String,
        val usbDevice: UsbAdbDevice? = null,
        val wifiTarget: String? = null,
        val awaitingApproval: Boolean,
        val detailMessage: String,
    ) : ConnectionUiState

    data class Connected(
        val session: AdbSessionInfo,
        val usbDevice: UsbAdbDevice? = null,
        val wifiEndpoint: String? = null,
    ) : ConnectionUiState {
        val isWireless: Boolean get() = wifiEndpoint != null
    }

    data class Unplugged(
        val lastDeviceLabel: String?,
        val duringTransfer: Boolean,
    ) : ConnectionUiState

    data class Error(
        val usbDevice: UsbAdbDevice? = null,
        val wifiTarget: String? = null,
        val message: String,
    ) : ConnectionUiState
}

data class WirelessAdbUiState(
    val hostIp: String = "",
    val port: String = "5555",
    val isEnablingTcpIp: Boolean = false,
    val statusHint: String? = null,
    val isErrorHint: Boolean = false,
)

sealed interface SideloadSource {
    data class DocumentUri(val uri: Uri) : SideloadSource
    data class LocalApkFiles(val files: List<File>) : SideloadSource
}

sealed interface QueueItemStatus {
    data object Pending : QueueItemStatus
    data class Installing(val progress: InstallProgress) : QueueItemStatus
    data class Succeeded(val outcome: ApkInstallOutcome) : QueueItemStatus
    data class Failed(val rawOutput: String, val durationMs: Long = 0L) : QueueItemStatus
}

data class SideloadQueueItem(
    val id: Long,
    val displayName: String,
    val subtitle: String,
    val sizeBytes: Long,
    val splitCount: Int,
    val source: SideloadSource,
    val status: QueueItemStatus = QueueItemStatus.Pending,
)

data class LocalAppsUiState(
    val apps: List<LocalInstalledApp> = emptyList(),
    val isLoading: Boolean = false,
    val showSystemApps: Boolean = false,
    val searchQuery: String = "",
)

data class RemoteAppsUiState(
    val packages: List<RemotePackageEntry> = emptyList(),
    val filter: RemotePackageFilter = RemotePackageFilter.USER_APPS,
    val searchQuery: String = "",
    val isLoading: Boolean = false,
    val busyPackage: String? = null,
    val errorMessage: String? = null,
    val lastActionResult: RemotePackageActionResult? = null,
)

data class ShellEntry(
    val id: Long,
    val timestamp: String,
    val command: String,
    val output: String,
    val isError: Boolean = false,
)

data class ShellUiState(
    val entries: List<ShellEntry> = emptyList(),
    val commandInput: String = "",
    val isRunning: Boolean = false,
)

data class DebugLogEntry(
    val id: Long,
    val timestamp: String,
    val level: AdbLogLevel,
    val tag: String,
    val message: String,
)

data class DroidBridgeUiState(
    val activeTab: DroidBridgeTab = DroidBridgeTab.BRIDGE,
    val connectionState: ConnectionUiState = ConnectionUiState.NoDevice(),
    val rsaKeyFingerprint: String = "",
    val wirelessState: WirelessAdbUiState = WirelessAdbUiState(),
    val sideloadQueue: List<SideloadQueueItem> = emptyList(),
    val isBatchInstalling: Boolean = false,
    val apkSelectionError: String? = null,
    val localApps: LocalAppsUiState = LocalAppsUiState(),
    val remoteApps: RemoteAppsUiState = RemoteAppsUiState(),
    val shell: ShellUiState = ShellUiState(),
    val logs: List<DebugLogEntry> = emptyList(),
)
