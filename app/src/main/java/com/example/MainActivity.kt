package com.example

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.DroidBridgeScreen
import com.example.ui.DroidBridgeViewModel
import com.example.ui.theme.DroidBridgeTheme
import com.example.usb.UsbAdbScanner

class MainActivity : ComponentActivity() {

    private val viewModel: DroidBridgeViewModel by viewModels()

    private val openApkLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        viewModel.onApkPicked(uri)
    }

    private val usbPermissionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != UsbAdbScanner.ACTION_USB_PERMISSION) return
            val device = IntentCompat.getParcelableExtra(
                intent,
                UsbManager.EXTRA_DEVICE,
                UsbDevice::class.java,
            )
            val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
            viewModel.onUsbPermissionResult(device, granted)
        }
    }

    private val usbSystemReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val device = IntentCompat.getParcelableExtra(
                intent,
                UsbManager.EXTRA_DEVICE,
                UsbDevice::class.java,
            )
            when (intent.action) {
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> viewModel.onUsbDeviceAttached(device)
                UsbManager.ACTION_USB_DEVICE_DETACHED -> viewModel.onUsbDeviceDetached(device)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        registerUsbReceivers()
        handleUsbIntent(intent)

        setContent {
            DroidBridgeTheme {
                val uiState by viewModel.uiState.collectAsStateWithLifecycle()
                DroidBridgeScreen(
                    uiState = uiState,
                    onScanUsb = { viewModel.scanUsbDevices(autoConnectIfPermitted = true) },
                    onRequestPermission = { viewModel.requestUsbPermission(it) },
                    onConnect = { viewModel.connectToDevice(it) },
                    onCancelConnect = { viewModel.cancelConnection() },
                    onDisconnect = { viewModel.disconnect() },
                    onPickApk = {
                        openApkLauncher.launch(
                            arrayOf(
                                "application/vnd.android.package-archive",
                                "application/octet-stream",
                                "*/*",
                            ),
                        )
                    },
                    onInstallApk = { viewModel.startApkInstall() },
                    onCancelInstall = { viewModel.cancelApkInstall() },
                    onClearLogs = { viewModel.clearLogs() },
                    formatLogsForClipboard = { viewModel.formatLogsForClipboard() },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleUsbIntent(intent)
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(usbPermissionReceiver) }
        runCatching { unregisterReceiver(usbSystemReceiver) }
        super.onDestroy()
    }

    private fun registerUsbReceivers() {
        ContextCompat.registerReceiver(
            this,
            usbPermissionReceiver,
            IntentFilter(UsbAdbScanner.ACTION_USB_PERMISSION),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        val systemFilter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        ContextCompat.registerReceiver(
            this,
            usbSystemReceiver,
            systemFilter,
            ContextCompat.RECEIVER_EXPORTED,
        )
    }

    private fun handleUsbIntent(intent: Intent?) {
        if (intent?.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            val device = IntentCompat.getParcelableExtra(
                intent,
                UsbManager.EXTRA_DEVICE,
                UsbDevice::class.java,
            )
            viewModel.onUsbDeviceAttached(device)
        }
    }
}
