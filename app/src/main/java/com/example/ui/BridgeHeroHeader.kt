package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Cable
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalStatusColors
import com.example.usb.UsbAdbDevice

/**
 * Borderless tonal hero banner at the top of the Bridge tab.
 * Uses Material 3 surface color hierarchy (instead of heavy borders) to communicate
 * live connection state at a glance, while tucking technical RSA/USB telemetry into
 * an expandable row so everyday users stay focused.
 */
@Composable
fun BridgeHeroHeader(
    connectionState: ConnectionUiState,
    rsaKeyFingerprint: String,
    onRequestPermission: (UsbAdbDevice) -> Unit,
    onConnectUsb: (UsbAdbDevice) -> Unit,
    onReconnectWifi: (String) -> Unit,
    onCancelConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onScanUsb: () -> Unit,
    onOpenAppsTab: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val statusColors = LocalStatusColors.current
    var showDetails by rememberSaveable { mutableStateOf(false) }

    val targetContainer = when (connectionState) {
        is ConnectionUiState.Connected -> statusColors.successContainer
        is ConnectionUiState.Connecting,
        is ConnectionUiState.ReadyToConnect,
        is ConnectionUiState.PermissionRequired,
        -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
        is ConnectionUiState.Unauthorized,
        ConnectionUiState.UsbHostUnsupported,
        -> statusColors.warningContainer
        is ConnectionUiState.Error,
        is ConnectionUiState.Unplugged,
        -> statusColors.errorContainer
        is ConnectionUiState.NoDevice -> MaterialTheme.colorScheme.surfaceContainerLow
    }

    val targetAccent = when (connectionState) {
        is ConnectionUiState.Connected -> statusColors.success
        is ConnectionUiState.Connecting,
        is ConnectionUiState.ReadyToConnect,
        is ConnectionUiState.PermissionRequired,
        -> MaterialTheme.colorScheme.primary
        is ConnectionUiState.Unauthorized,
        ConnectionUiState.UsbHostUnsupported,
        -> statusColors.warning
        is ConnectionUiState.Error,
        is ConnectionUiState.Unplugged,
        -> statusColors.error
        is ConnectionUiState.NoDevice -> MaterialTheme.colorScheme.primary
    }

    val containerColor by animateColorAsState(
        targetValue = targetContainer,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "hero_container_color",
    )
    val accentColor by animateColorAsState(
        targetValue = targetAccent,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "hero_accent_color",
    )

    val heroIcon = when (connectionState) {
        is ConnectionUiState.Connected -> when {
            connectionState.isSelfDevice -> Icons.Rounded.CheckCircle
            connectionState.isWireless -> Icons.Rounded.Wifi
            else -> Icons.Rounded.CheckCircle
        }
        is ConnectionUiState.ReadyToConnect,
        is ConnectionUiState.PermissionRequired,
        -> Icons.Rounded.Usb
        is ConnectionUiState.Unauthorized,
        ConnectionUiState.UsbHostUnsupported,
        -> Icons.Rounded.WarningAmber
        is ConnectionUiState.Error -> Icons.Rounded.ErrorOutline
        is ConnectionUiState.Unplugged -> Icons.Rounded.LinkOff
        is ConnectionUiState.Connecting -> Icons.Rounded.PhoneAndroid
        is ConnectionUiState.NoDevice -> Icons.Rounded.Smartphone
    }

    val headline = when (connectionState) {
        is ConnectionUiState.Connected -> if (connectionState.isSelfDevice) {
            stringResource(R.string.bridge_hero_connected_self_title)
        } else {
            stringResource(
                R.string.bridge_hero_connected_other_title,
                connectionState.session.banner.displayTitle,
            )
        }
        is ConnectionUiState.Connecting -> stringResource(
            R.string.bridge_hero_connecting_title,
            connectionState.label,
        )
        is ConnectionUiState.PermissionRequired,
        is ConnectionUiState.ReadyToConnect,
        -> stringResource(R.string.bridge_hero_usb_attached_title)
        is ConnectionUiState.Unauthorized -> if (connectionState.awaitingApproval) {
            stringResource(R.string.unauthorized_waiting_title)
        } else {
            stringResource(R.string.unauthorized_declined_title)
        }
        ConnectionUiState.UsbHostUnsupported -> stringResource(R.string.status_usb_unsupported)
        is ConnectionUiState.Unplugged -> stringResource(R.string.unplugged_title)
        is ConnectionUiState.Error -> stringResource(R.string.status_error)
        is ConnectionUiState.NoDevice -> stringResource(R.string.bridge_hero_ready_title)
    }

    val subtitle = when (connectionState) {
        is ConnectionUiState.Connected -> {
            val endpoint = connectionState.wifiEndpoint
            if (connectionState.isSelfDevice) {
                stringResource(R.string.self_pair_connected_banner)
            } else if (!endpoint.isNullOrBlank()) {
                endpoint
            } else {
                connectionState.usbDevice?.displayName
                    ?: stringResource(R.string.status_connected)
            }
        }
        is ConnectionUiState.Connecting -> stringResource(R.string.status_connecting)
        is ConnectionUiState.PermissionRequired -> connectionState.usbDevice.displayName
        is ConnectionUiState.ReadyToConnect -> connectionState.usbDevice.displayName
        is ConnectionUiState.Unauthorized -> if (connectionState.awaitingApproval) {
            stringResource(R.string.unauthorized_waiting_body)
        } else {
            connectionState.detailMessage
        }
        ConnectionUiState.UsbHostUnsupported -> stringResource(R.string.usb_host_unsupported_body)
        is ConnectionUiState.Unplugged -> buildString {
            append(stringResource(R.string.unplugged_body))
            if (!connectionState.lastDeviceLabel.isNullOrBlank()) {
                append(" (${connectionState.lastDeviceLabel})")
            }
        }
        is ConnectionUiState.Error -> connectionState.message
        is ConnectionUiState.NoDevice -> stringResource(R.string.bridge_hero_ready_subtitle)
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("bridge_hero_header"),
        shape = RoundedCornerShape(20.dp),
        color = containerColor,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(accentColor.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (connectionState is ConnectionUiState.Connecting ||
                        (connectionState is ConnectionUiState.Unauthorized && connectionState.awaitingApproval)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.5.dp,
                            color = accentColor,
                        )
                    } else {
                        Icon(
                            imageVector = heroIcon,
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = headline,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // Contextual primary action inside the hero
            when (connectionState) {
                is ConnectionUiState.Connected -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = onOpenAppsTab,
                            modifier = Modifier
                                .weight(1.2f)
                                .height(48.dp)
                                .testTag("hero_open_apps_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Apps,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.tab_apps),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        OutlinedButton(
                            onClick = onDisconnect,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("disconnect_adb_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.LinkOff,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.action_disconnect),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                is ConnectionUiState.PermissionRequired -> {
                    Button(
                        onClick = { onRequestPermission(connectionState.usbDevice) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("request_usb_permission_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Security,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = stringResource(R.string.action_request_permission))
                    }
                }

                is ConnectionUiState.ReadyToConnect -> {
                    Button(
                        onClick = { onConnectUsb(connectionState.usbDevice) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("connect_adb_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Cable,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = stringResource(R.string.action_connect_adb))
                    }
                }

                is ConnectionUiState.Connecting -> {
                    OutlinedButton(
                        onClick = onCancelConnect,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("cancel_connect_button"),
                    ) {
                        Text(text = stringResource(R.string.action_cancel))
                    }
                }

                is ConnectionUiState.Unauthorized -> {
                    if (connectionState.awaitingApproval) {
                        OutlinedButton(
                            onClick = onCancelConnect,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("cancel_auth_button"),
                        ) {
                            Text(text = stringResource(R.string.action_cancel))
                        }
                    } else {
                        Button(
                            onClick = {
                                when {
                                    connectionState.usbDevice != null ->
                                        onConnectUsb(connectionState.usbDevice)
                                    connectionState.wifiTarget != null ->
                                        onReconnectWifi(connectionState.wifiTarget)
                                    else -> onScanUsb()
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("retry_auth_button"),
                        ) {
                            Text(text = stringResource(R.string.action_retry_auth))
                        }
                    }
                }

                is ConnectionUiState.Error -> {
                    Button(
                        onClick = {
                            when {
                                connectionState.usbDevice != null -> onConnectUsb(connectionState.usbDevice)
                                connectionState.wifiTarget != null -> onReconnectWifi(connectionState.wifiTarget)
                                else -> onScanUsb()
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("retry_after_error_button"),
                    ) {
                        Text(text = stringResource(R.string.action_retry_connect))
                    }
                }

                is ConnectionUiState.Unplugged -> {
                    OutlinedButton(
                        onClick = onScanUsb,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("rescan_after_unplug_button"),
                    ) {
                        Text(text = stringResource(R.string.action_scan_usb))
                    }
                }

                is ConnectionUiState.NoDevice,
                ConnectionUiState.UsbHostUnsupported,
                -> Unit
            }

            // Collapsible technical details (RSA fingerprint + USB/Wi-Fi telemetry)
            val detectedUsb = connectionState.usbDeviceOrNull()
            val connectedState = connectionState as? ConnectionUiState.Connected
            if (rsaKeyFingerprint.isNotEmpty() || detectedUsb != null || connectedState != null) {
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { showDetails = !showDetails }
                        .padding(vertical = 8.dp)
                        .testTag("toggle_hero_technical_details"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Key,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.bridge_hero_details_toggle),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = if (showDetails) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }

                AnimatedVisibility(visible = showDetails) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (detectedUsb != null || connectedState != null) {
                            DeviceTelemetryStrip(
                                usbDevice = detectedUsb,
                                wifiEndpoint = connectedState?.wifiEndpoint,
                                connectedBannerModel = connectedState?.session?.banner?.displayTitle,
                                negotiatedMaxData = connectedState?.session?.maxPayloadSize,
                            )
                        }
                        if (rsaKeyFingerprint.isNotEmpty()) {
                            DetailLine(
                                label = stringResource(R.string.label_rsa_fingerprint),
                                value = rsaKeyFingerprint,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailLine(
    label: String,
    value: String,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = JetBrainsMonoFontFamily,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
