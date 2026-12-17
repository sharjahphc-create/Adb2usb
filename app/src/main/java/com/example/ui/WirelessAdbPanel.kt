package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Password
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalStatusColors
import com.example.usb.DiscoveredWirelessService

@Composable
fun WirelessAdbPanel(
    connectionState: ConnectionUiState,
    wirelessState: WirelessAdbUiState,
    onIpChange: (String) -> Unit,
    onPortChange: (String) -> Unit,
    onPairingIpChange: (String) -> Unit,
    onPairingPortChange: (String) -> Unit,
    onPairingCodeChange: (String) -> Unit,
    onOpenQrScanner: () -> Unit,
    onSubmitManualPairing: () -> Unit,
    onSwitchUsbToWifi: () -> Unit,
    onConnectWifi: () -> Unit,
    onConnectDiscovered: (DiscoveredWirelessService) -> Unit,
    onRefreshDiscovery: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val statusColors = LocalStatusColors.current
    val isUsbConnected = connectionState is ConnectionUiState.Connected && !connectionState.isWireless
    val isWifiConnected = connectionState is ConnectionUiState.Connected && connectionState.isWireless
    val isBusy = wirelessState.isEnablingTcpIp ||
        wirelessState.isPairing ||
        connectionState is ConnectionUiState.Connecting

    var showPairingCodeForm by rememberSaveable { mutableStateOf(false) }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Wifi,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.section_wireless_adb),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = onRefreshDiscovery,
                    modifier = Modifier.testTag("refresh_mdns_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.cd_refresh_list),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            Text(
                text = stringResource(
                    if (isUsbConnected) R.string.wireless_usb_ready_body else R.string.wireless_manual_body,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // Primary Android 11+ QR & Pairing Code actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = onOpenQrScanner,
                    enabled = !isBusy,
                    modifier = Modifier
                        .weight(1.2f)
                        .height(48.dp)
                        .testTag("scan_qr_button"),
                ) {
                    if (wirelessState.isPairing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.QrCodeScanner,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.action_scan_qr_pair),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                OutlinedButton(
                    onClick = { showPairingCodeForm = !showPairingCodeForm },
                    enabled = !isBusy,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("toggle_pair_code_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Password,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.action_pair_with_code),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Expandable 6-digit Pairing Code form for Android 11+
            AnimatedVisibility(visible = showPairingCodeForm) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = wirelessState.pairingHostIp,
                                onValueChange = onPairingIpChange,
                                label = { Text(stringResource(R.string.label_wifi_ip)) },
                                placeholder = { Text(stringResource(R.string.placeholder_wifi_ip)) },
                                singleLine = true,
                                enabled = !isBusy,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Uri,
                                    imeAction = ImeAction.Next,
                                ),
                                modifier = Modifier
                                    .weight(1.6f)
                                    .testTag("pair_ip_input"),
                            )
                            OutlinedTextField(
                                value = wirelessState.pairingPort,
                                onValueChange = onPairingPortChange,
                                label = { Text(stringResource(R.string.label_pairing_port)) },
                                singleLine = true,
                                enabled = !isBusy,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Number,
                                    imeAction = ImeAction.Next,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("pair_port_input"),
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = wirelessState.pairingCode,
                                onValueChange = onPairingCodeChange,
                                label = { Text(stringResource(R.string.label_pairing_code)) },
                                singleLine = true,
                                enabled = !isBusy,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Number,
                                    imeAction = ImeAction.Done,
                                ),
                                keyboardActions = KeyboardActions(onDone = { onSubmitManualPairing() }),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("pair_code_input"),
                            )
                            Button(
                                onClick = onSubmitManualPairing,
                                enabled = !isBusy &&
                                    wirelessState.pairingHostIp.isNotBlank() &&
                                    wirelessState.pairingPort.isNotBlank() &&
                                    wirelessState.pairingCode.isNotBlank(),
                                modifier = Modifier
                                    .height(52.dp)
                                    .testTag("submit_pair_code_button"),
                            ) {
                                Text(stringResource(R.string.action_submit_pair))
                            }
                        }
                    }
                }
            }

            // One-tap USB -> TCP/IP switch when connected over USB
            if (isUsbConnected) {
                OutlinedButton(
                    onClick = onSwitchUsbToWifi,
                    enabled = !isBusy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("switch_to_wifi_adb_button"),
                ) {
                    if (wirelessState.isEnablingTcpIp) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.WifiTethering,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(text = stringResource(R.string.action_switch_to_wifi))
                }
            }

            // Auto-discovered Android 11+ Wireless Debugging devices via mDNS
            if (wirelessState.discoveredDevices.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.label_discovered_wireless),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    wirelessState.discoveredDevices.forEach { svc ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = svc.endpoint,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = svc.serviceName,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                OutlinedButton(
                                    onClick = { onConnectDiscovered(svc) },
                                    enabled = !isBusy,
                                    modifier = Modifier.height(48.dp),
                                ) {
                                    Text(stringResource(R.string.action_connect_discovered))
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Direct IP:Port Wi-Fi Connect (works for both Android 11+ STLS and legacy tcpip:5555)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top,
            ) {
                OutlinedTextField(
                    value = wirelessState.hostIp,
                    onValueChange = onIpChange,
                    label = { Text(stringResource(R.string.label_wifi_ip)) },
                    placeholder = { Text(stringResource(R.string.placeholder_wifi_ip)) },
                    singleLine = true,
                    enabled = !isBusy,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier
                        .weight(1.8f)
                        .testTag("wifi_ip_input"),
                )

                OutlinedTextField(
                    value = wirelessState.port,
                    onValueChange = onPortChange,
                    label = { Text(stringResource(R.string.label_wifi_port)) },
                    singleLine = true,
                    enabled = !isBusy,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { onConnectWifi() }),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("wifi_port_input"),
                )
            }

            OutlinedButton(
                onClick = onConnectWifi,
                enabled = !isBusy && wirelessState.hostIp.isNotBlank() && !isWifiConnected,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("connect_wifi_adb_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Wifi,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(text = stringResource(R.string.action_connect_wifi))
            }

            if (!wirelessState.statusHint.isNullOrBlank()) {
                Text(
                    text = wirelessState.statusHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (wirelessState.isErrorHint) {
                        statusColors.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                )
            }
        }
    }
}
