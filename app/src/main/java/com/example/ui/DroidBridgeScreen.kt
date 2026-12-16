package com.example.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.adb.AdbLogLevel
import com.example.ui.theme.DroidBridgeTheme
import com.example.usb.UsbAdbDevice
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DroidBridgeScreen(
    uiState: DroidBridgeUiState,
    onScanUsb: () -> Unit,
    onRequestPermission: (UsbAdbDevice) -> Unit,
    onConnect: (UsbAdbDevice) -> Unit,
    onCancelConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onPickApk: () -> Unit,
    onInstallApk: () -> Unit,
    onCancelInstall: () -> Unit,
    onClearLogs: () -> Unit,
    formatLogsForClipboard: () -> String,
    modifier: Modifier = Modifier,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var logExpanded by rememberSaveable { mutableStateOf(false) }

    val logCopiedMsg = stringResource(R.string.log_copied_toast)
    val resultCopiedMsg = stringResource(R.string.result_copied_toast)

    val copyLogsAction: () -> Unit = {
        val text = formatLogsForClipboard()
        if (text.isNotEmpty()) {
            clipboard.setText(AnnotatedString(text))
            scope.launch { snackbarHostState.showSnackbar(logCopiedMsg) }
        }
    }

    val copyResultAction: (String) -> Unit = { raw ->
        clipboard.setText(AnnotatedString(raw))
        scope.launch { snackbarHostState.showSnackbar(resultCopiedMsg) }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets.safeDrawing,
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineSmall,
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground,
                ),
                actions = {
                    IconButton(
                        onClick = onScanUsb,
                        modifier = Modifier.testTag("top_scan_usb_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = stringResource(R.string.cd_scan_usb),
                            modifier = Modifier.size(22.dp),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp),
        ) {
            val isWideLayout = maxWidth >= 840.dp

            if (isWideLayout) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        ConnectionPanel(
                            connectionState = uiState.connectionState,
                            rsaKeyFingerprint = uiState.rsaKeyFingerprint,
                            onRequestPermission = onRequestPermission,
                            onConnect = onConnect,
                            onCancelConnect = onCancelConnect,
                            onDisconnect = onDisconnect,
                            onScanUsb = onScanUsb,
                        )
                        ApkInstallerPanel(
                            isConnected = uiState.connectionState is ConnectionUiState.Connected,
                            selectedApk = uiState.selectedApk,
                            apkSelectionError = uiState.apkSelectionError,
                            installState = uiState.installState,
                            onPickApk = onPickApk,
                            onInstallApk = onInstallApk,
                            onCancelInstall = onCancelInstall,
                            onCopyResult = copyResultAction,
                        )
                    }

                    DebugLogPanel(
                        logs = uiState.logs,
                        isExpanded = true,
                        showExpandToggle = false,
                        onToggleExpand = {},
                        onCopyLogs = copyLogsAction,
                        onClearLogs = onClearLogs,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 600.dp)
                        .align(Alignment.TopCenter)
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    ConnectionPanel(
                        connectionState = uiState.connectionState,
                        rsaKeyFingerprint = uiState.rsaKeyFingerprint,
                        onRequestPermission = onRequestPermission,
                        onConnect = onConnect,
                        onCancelConnect = onCancelConnect,
                        onDisconnect = onDisconnect,
                        onScanUsb = onScanUsb,
                    )
                    ApkInstallerPanel(
                        isConnected = uiState.connectionState is ConnectionUiState.Connected,
                        selectedApk = uiState.selectedApk,
                        apkSelectionError = uiState.apkSelectionError,
                        installState = uiState.installState,
                        onPickApk = onPickApk,
                        onInstallApk = onInstallApk,
                        onCancelInstall = onCancelInstall,
                        onCopyResult = copyResultAction,
                    )
                    DebugLogPanel(
                        logs = uiState.logs,
                        isExpanded = logExpanded,
                        showExpandToggle = true,
                        onToggleExpand = { logExpanded = !logExpanded },
                        onCopyLogs = copyLogsAction,
                        onClearLogs = onClearLogs,
                        fixedHeight = if (logExpanded) 380.dp else 210.dp,
                    )
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun DroidBridgeScreenPreview() {
    DroidBridgeTheme {
        DroidBridgeScreen(
            uiState = DroidBridgeUiState(
                connectionState = ConnectionUiState.NoDevice(),
                rsaKeyFingerprint = "A4:19:C3:8B:4F:02:91:DD:6A:5E:11:70:33:BC:20:F8",
                logs = listOf(
                    DebugLogEntry(1, "12:00:01.102", AdbLogLevel.INFO, "KEY", "Loaded persisted 2048-bit RSA key"),
                    DebugLogEntry(2, "12:00:01.145", AdbLogLevel.INFO, "USB", "USB bus scan complete: no OTG devices attached"),
                ),
            ),
            onScanUsb = {},
            onRequestPermission = {},
            onConnect = {},
            onCancelConnect = {},
            onDisconnect = {},
            onPickApk = {},
            onInstallApk = {},
            onCancelInstall = {},
            onClearLogs = {},
            formatLogsForClipboard = { "" },
        )
    }
}
