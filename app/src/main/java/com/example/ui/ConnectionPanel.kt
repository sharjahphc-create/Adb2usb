package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.rounded.Cable
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Security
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalStatusColors
import com.example.usb.UsbAdbDevice

@Composable
fun ConnectionPanel(
    connectionState: ConnectionUiState,
    rsaKeyFingerprint: String,
    onRequestPermission: (UsbAdbDevice) -> Unit,
    onConnectUsb: (UsbAdbDevice) -> Unit,
    onReconnectWifi: (String) -> Unit,
    onCancelConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onScanUsb: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val statusColors = LocalStatusColors.current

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
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.section_connection),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                ConnectionStatusChip(connectionState = connectionState)
            }

            BridgeDiagramRow(connectionState = connectionState)

            // Telemetry strip for active USB or Wi-Fi endpoint
            val detectedUsb = connectionState.usbDeviceOrNull()
            val connectedState = connectionState as? ConnectionUiState.Connected
            if (detectedUsb != null || connectedState != null) {
                DeviceTelemetryStrip(
                    usbDevice = detectedUsb,
                    wifiEndpoint = connectedState?.wifiEndpoint,
                    connectedBannerModel = connectedState?.session?.banner?.displayTitle,
                    negotiatedMaxData = connectedState?.session?.maxPayloadSize,
                )
            }

            when (connectionState) {
                ConnectionUiState.UsbHostUnsupported -> {
                    StatusCallout(
                        icon = Icons.Rounded.ErrorOutline,
                        accentColor = statusColors.warning,
                        containerColor = statusColors.warningContainer,
                        title = stringResource(R.string.status_usb_unsupported),
                        body = stringResource(R.string.usb_host_unsupported_body),
                    )
                }

                is ConnectionUiState.NoDevice -> {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = stringResource(R.string.empty_usb_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.empty_usb_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (connectionState.nonAdbDeviceCount > 0) {
                            StatusCallout(
                                icon = Icons.Rounded.WarningAmber,
                                accentColor = statusColors.warning,
                                containerColor = statusColors.warningContainer,
                                title = stringResource(R.string.status_no_device),
                                body = stringResource(
                                    R.string.non_adb_device_hint,
                                    connectionState.nonAdbDeviceCount,
                                ),
                            )
                        }
                        OutlinedButton(
                            onClick = onScanUsb,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("scan_usb_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Usb,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(text = stringResource(R.string.action_scan_usb))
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.5.dp,
                        )
                        Text(
                            text = "${stringResource(R.string.status_connecting)} (${connectionState.label})…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(
                            onClick = onCancelConnect,
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("cancel_connect_button"),
                        ) {
                            Text(text = stringResource(R.string.action_cancel))
                        }
                    }
                }

                is ConnectionUiState.Unauthorized -> {
                    StatusCallout(
                        icon = Icons.Rounded.WarningAmber,
                        accentColor = statusColors.warning,
                        containerColor = statusColors.warningContainer,
                        title = if (connectionState.awaitingApproval) {
                            stringResource(R.string.unauthorized_waiting_title)
                        } else {
                            stringResource(R.string.unauthorized_declined_title)
                        },
                        body = if (connectionState.awaitingApproval) {
                            stringResource(R.string.unauthorized_waiting_body)
                        } else {
                            connectionState.detailMessage
                        },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (connectionState.awaitingApproval) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.5.dp,
                                color = statusColors.warning,
                            )
                            OutlinedButton(
                                onClick = onCancelConnect,
                                modifier = Modifier
                                    .weight(1f)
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
                }

                is ConnectionUiState.Connected -> {
                    OutlinedButton(
                        onClick = onDisconnect,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("disconnect_adb_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.LinkOff,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = stringResource(R.string.action_disconnect))
                    }
                }

                is ConnectionUiState.Unplugged -> {
                    StatusCallout(
                        icon = Icons.Rounded.LinkOff,
                        accentColor = statusColors.error,
                        containerColor = statusColors.errorContainer,
                        title = stringResource(R.string.unplugged_title),
                        body = buildString {
                            append(stringResource(R.string.unplugged_body))
                            if (!connectionState.lastDeviceLabel.isNullOrBlank()) {
                                append(" (${connectionState.lastDeviceLabel})")
                            }
                        },
                    )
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

                is ConnectionUiState.Error -> {
                    StatusCallout(
                        icon = Icons.Rounded.ErrorOutline,
                        accentColor = statusColors.error,
                        containerColor = statusColors.errorContainer,
                        title = stringResource(R.string.status_error),
                        body = connectionState.message,
                    )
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
                            .testTag("retry_connect_button"),
                    ) {
                        Text(text = stringResource(R.string.action_retry_connect))
                    }
                }
            }

            AnimatedVisibility(visible = rsaKeyFingerprint.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Key,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.label_rsa_fingerprint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = rsaKeyFingerprint,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = JetBrainsMonoFontFamily,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BridgeDiagramRow(connectionState: ConnectionUiState) {
    val statusColors = LocalStatusColors.current
    val isWireless = (connectionState as? ConnectionUiState.Connected)?.isWireless == true ||
        (connectionState as? ConnectionUiState.Connecting)?.wifiTarget != null ||
        (connectionState as? ConnectionUiState.Unauthorized)?.wifiTarget != null
    val isSelfDevice = (connectionState as? ConnectionUiState.Connected)?.isSelfDevice == true ||
        (connectionState as? ConnectionUiState.Connecting)?.isSelfDevice == true ||
        (connectionState as? ConnectionUiState.Unauthorized)?.isSelfDevice == true

    val targetLineColor = when (connectionState) {
        is ConnectionUiState.Connected -> statusColors.success
        is ConnectionUiState.Unauthorized -> statusColors.warning
        is ConnectionUiState.Unplugged, is ConnectionUiState.Error -> statusColors.error
        is ConnectionUiState.Connecting,
        is ConnectionUiState.ReadyToConnect,
        is ConnectionUiState.PermissionRequired,
        -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outlineVariant
    }
    val lineColor by animateColorAsState(
        targetValue = targetLineColor,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "bridge_link_color",
    )

    val targetDeviceLabel = when {
        isSelfDevice -> stringResource(R.string.label_this_phone)
        connectionState is ConnectionUiState.Connected -> connectionState.session.banner.displayTitle
        connectionState is ConnectionUiState.Unauthorized -> connectionState.label
        connectionState is ConnectionUiState.Connecting -> connectionState.label
        connectionState is ConnectionUiState.ReadyToConnect -> connectionState.usbDevice.displayName
        connectionState is ConnectionUiState.PermissionRequired -> connectionState.usbDevice.displayName
        else -> stringResource(R.string.label_phone_b)
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BridgeNode(
                title = stringResource(R.string.label_phone_a),
                subtitle = stringResource(R.string.label_host_role),
                iconTint = MaterialTheme.colorScheme.primary,
                contentDescription = stringResource(R.string.cd_phone_host),
                modifier = Modifier.weight(1f),
            )

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(horizontal = 8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .width(18.dp)
                            .height(2.dp)
                            .background(lineColor),
                    )
                    Icon(
                        imageVector = if (isWireless) Icons.Rounded.Wifi else Icons.Rounded.Usb,
                        contentDescription = stringResource(
                            if (isWireless) R.string.cd_wifi_link else R.string.cd_usb_link,
                        ),
                        tint = lineColor,
                        modifier = Modifier
                            .padding(horizontal = 4.dp)
                            .size(18.dp),
                    )
                    Box(
                        modifier = Modifier
                            .width(18.dp)
                            .height(2.dp)
                            .background(lineColor),
                    )
                }
                Text(
                    text = stringResource(
                        when {
                            isSelfDevice -> R.string.label_self_loopback
                            isWireless -> R.string.label_wifi_tcp
                            else -> R.string.label_otg_cable
                        },
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            BridgeNode(
                title = targetDeviceLabel,
                subtitle = stringResource(R.string.label_target_role),
                iconTint = if (connectionState is ConnectionUiState.Connected) {
                    statusColors.success
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                contentDescription = stringResource(R.string.cd_phone_target),
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun BridgeNode(
    title: String,
    subtitle: String,
    iconTint: Color,
    contentDescription: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.PhoneAndroid,
            contentDescription = contentDescription,
            tint = iconTint,
            modifier = Modifier.size(22.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun DeviceTelemetryStrip(
    usbDevice: UsbAdbDevice?,
    wifiEndpoint: String?,
    connectedBannerModel: String?,
    negotiatedMaxData: Int?,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (usbDevice != null) {
                Text(
                    text = "${usbDevice.vidPid}  •  ${usbDevice.endpointSummary}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = JetBrainsMonoFontFamily,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            } else if (wifiEndpoint != null) {
                Text(
                    text = "Wi-Fi TCP endpoint: $wifiEndpoint",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = JetBrainsMonoFontFamily,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            if (connectedBannerModel != null && negotiatedMaxData != null) {
                Text(
                    text = "ADB target: $connectedBannerModel  •  maxdata=$negotiatedMaxData B",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = JetBrainsMonoFontFamily,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun ConnectionStatusChip(
    connectionState: ConnectionUiState,
    modifier: Modifier = Modifier,
) {
    val statusColors = LocalStatusColors.current
    val (labelRes, dotColor, bgColor) = when (connectionState) {
        ConnectionUiState.UsbHostUnsupported -> Triple(
            R.string.status_usb_unsupported,
            statusColors.warning,
            statusColors.warningContainer,
        )
        is ConnectionUiState.NoDevice -> Triple(
            R.string.status_no_device,
            MaterialTheme.colorScheme.outline,
            MaterialTheme.colorScheme.surfaceContainer,
        )
        is ConnectionUiState.PermissionRequired -> Triple(
            R.string.status_permission_needed,
            statusColors.warning,
            statusColors.warningContainer,
        )
        is ConnectionUiState.ReadyToConnect -> Triple(
            R.string.status_ready_to_connect,
            MaterialTheme.colorScheme.primary,
            MaterialTheme.colorScheme.primaryContainer,
        )
        is ConnectionUiState.Connecting -> Triple(
            R.string.status_connecting,
            MaterialTheme.colorScheme.primary,
            MaterialTheme.colorScheme.primaryContainer,
        )
        is ConnectionUiState.Unauthorized -> Triple(
            R.string.status_unauthorized,
            statusColors.warning,
            statusColors.warningContainer,
        )
        is ConnectionUiState.Connected -> Triple(
            when {
                connectionState.isSelfDevice -> R.string.status_connected_self
                connectionState.isWireless -> R.string.status_connected_wifi
                else -> R.string.status_connected
            },
            statusColors.success,
            statusColors.successContainer,
        )
        is ConnectionUiState.Unplugged -> Triple(
            R.string.status_unplugged,
            statusColors.error,
            statusColors.errorContainer,
        )
        is ConnectionUiState.Error -> Triple(
            R.string.status_error,
            statusColors.error,
            statusColors.errorContainer,
        )
    }

    Surface(
        modifier = modifier.testTag("connection_status_badge"),
        shape = RoundedCornerShape(999.dp),
        color = bgColor,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (connectionState is ConnectionUiState.Connected) {
                Icon(
                    imageVector = if (connectionState.isWireless) Icons.Rounded.Wifi else Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = dotColor,
                    modifier = Modifier.size(14.dp),
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(dotColor),
                )
            }
            Text(
                text = stringResource(labelRes),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = dotColor,
            )
        }
    }
}

@Composable
private fun StatusCallout(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    accentColor: Color,
    containerColor: Color,
    title: String,
    body: String,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = containerColor,
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.35f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(20.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = accentColor,
                )
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

/**
 * Compact, borderless tonal USB OTG card shown inside the "Another Phone" Bridge mode.
 * Avoids repeating the hero status or RSA fingerprint already displayed in [BridgeHeroHeader].
 */
@Composable
fun UsbOtgPanel(
    connectionState: ConnectionUiState,
    onRequestPermission: (UsbAdbDevice) -> Unit,
    onConnectUsb: (UsbAdbDevice) -> Unit,
    onScanUsb: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val statusColors = LocalStatusColors.current

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Usb,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = stringResource(R.string.section_usb_otg),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
            }

            BridgeDiagramRow(connectionState = connectionState)

            when (connectionState) {
                is ConnectionUiState.NoDevice -> {
                    Text(
                        text = stringResource(R.string.empty_usb_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (connectionState.nonAdbDeviceCount > 0) {
                        StatusCallout(
                            icon = Icons.Rounded.WarningAmber,
                            accentColor = statusColors.warning,
                            containerColor = statusColors.warningContainer,
                            title = stringResource(R.string.status_no_device),
                            body = stringResource(
                                R.string.non_adb_device_hint,
                                connectionState.nonAdbDeviceCount,
                            ),
                        )
                    }
                    OutlinedButton(
                        onClick = onScanUsb,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("scan_usb_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Usb,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = stringResource(R.string.action_scan_usb))
                    }
                }

                is ConnectionUiState.PermissionRequired -> {
                    Button(
                        onClick = { onRequestPermission(connectionState.usbDevice) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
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
                            .height(48.dp),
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

                else -> {
                    OutlinedButton(
                        onClick = onScanUsb,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("scan_usb_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Usb,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = stringResource(R.string.action_scan_usb))
                    }
                }
            }
        }
    }
}

internal fun ConnectionUiState.usbDeviceOrNull(): UsbAdbDevice? = when (this) {
    is ConnectionUiState.PermissionRequired -> usbDevice
    is ConnectionUiState.ReadyToConnect -> usbDevice
    is ConnectionUiState.Connecting -> usbDevice
    is ConnectionUiState.Unauthorized -> usbDevice
    is ConnectionUiState.Connected -> usbDevice
    is ConnectionUiState.Error -> usbDevice
    else -> null
}
