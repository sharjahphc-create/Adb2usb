package com.example.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.example.R
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalStatusColors

/**
 * Full-screen Shizuku-style interactive Pairing & Setup guide for connecting DroidBridge
 * to "This Phone" over Android 11+ Wireless Debugging with zero technical guesswork.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelfPairingGuideDialog(
    connectionState: ConnectionUiState,
    selfPairing: SelfPairingUiState,
    actions: SelfPairingActions,
    onOpenAppsTab: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val statusColors = LocalStatusColors.current
    val isConnectedToSelf = connectionState is ConnectionUiState.Connected && connectionState.isSelfDevice
    val isBusy = selfPairing.isPairing || connectionState is ConnectionUiState.Connecting

    var hasNotifPermission by remember {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
            } else {
                true
            },
        )
    }
    var showBrandTips by rememberSaveable { mutableStateOf(false) }
    var showFaq by rememberSaveable { mutableStateOf(false) }
    var showSplitScreenInput by rememberSaveable { mutableStateOf(false) }

    val notifLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasNotifPermission = granted
        actions.onStartListeningOnly()
    }

    // Automatically start searching for the local pairing service the moment this screen opens
    LaunchedEffect(Unit) {
        if (!isConnectedToSelf) {
            actions.onStartListeningOnly()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .testTag("self_pair_guide_screen"),
            contentWindowInsets = WindowInsets.safeDrawing,
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = stringResource(R.string.self_pair_guide_title),
                            style = MaterialTheme.typography.titleLarge,
                        )
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.testTag("close_self_pair_guide_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = stringResource(R.string.action_cancel),
                            )
                        }
                    },
                    actions = {
                        if (!isConnectedToSelf) {
                            IconButton(
                                onClick = actions.onStartListeningOnly,
                                modifier = Modifier.testTag("restart_self_pair_search_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = stringResource(R.string.action_restart_search),
                                )
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                    ),
                )
            },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 640.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    // 1. Live Shizuku-style Status Banner
                    LivePairingStatusCard(
                        isConnectedToSelf = isConnectedToSelf,
                        hasNotifPermission = hasNotifPermission,
                        selfPairing = selfPairing,
                        onRequestNotifPermission = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        },
                        onOpenAppsTab = {
                            onDismiss()
                            onOpenAppsTab()
                        },
                    )

                    if (!selfPairing.statusMessage.isNullOrBlank() && !isConnectedToSelf) {
                        Text(
                            text = selfPairing.statusMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (selfPairing.isError) statusColors.error else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }

                    // 2. Step 1: Developer Options (Auto-checked!)
                    ShizukuStepCard(
                        stepNumber = 1,
                        title = stringResource(R.string.self_pair_s1_title),
                        body = stringResource(
                            if (selfPairing.isDeveloperOptionsEnabled) {
                                R.string.self_pair_s1_done
                            } else {
                                R.string.self_pair_s1_body
                            },
                        ),
                        isCompleted = selfPairing.isDeveloperOptionsEnabled,
                    ) {
                        if (!selfPairing.isDeveloperOptionsEnabled) {
                            OutlinedButton(
                                onClick = actions.onOpenAboutPhone,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("guide_open_about_phone_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(stringResource(R.string.action_open_about_phone))
                            }
                            TextButton(
                                onClick = { showBrandTips = !showBrandTips },
                                modifier = Modifier.height(48.dp),
                            ) {
                                Text(stringResource(R.string.self_pair_faq_title))
                                Spacer(modifier = Modifier.width(4.dp))
                                Icon(
                                    imageVector = if (showBrandTips) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            AnimatedVisibility(visible = showBrandTips) {
                                Text(
                                    text = stringResource(R.string.self_pair_s1_brand_tips),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    // 3. Step 2: Turn on Wireless Debugging (Direct Developer Options button)
                    ShizukuStepCard(
                        stepNumber = 2,
                        title = stringResource(R.string.self_pair_s2_title),
                        body = stringResource(R.string.self_pair_s2_body),
                        isCompleted = selfPairing.detectedLocalConnectService != null ||
                            selfPairing.detectedLocalPairingService != null ||
                            isConnectedToSelf,
                    ) {
                        Button(
                            onClick = {
                                if (!hasNotifPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                                actions.onStartListeningAndOpenSettings()
                            },
                            enabled = !isBusy,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("guide_open_dev_options_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.action_open_dev_options))
                        }
                    }

                    // 4. Step 3: Enter 6-digit code in notification + Visual Notification Preview
                    ShizukuStepCard(
                        stepNumber = 3,
                        title = stringResource(R.string.self_pair_s3_title),
                        body = stringResource(R.string.self_pair_s3_body),
                        isCompleted = isConnectedToSelf,
                    ) {
                        Text(
                            text = stringResource(R.string.self_pair_notif_preview_label),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        // Visual mockup of the Android notification reply bar
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.NotificationsActive,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.app_name),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                Text(
                                    text = stringResource(
                                        R.string.notif_self_pair_found_title,
                                        selfPairing.detectedLocalPairingService?.port ?: 37891,
                                    ),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = stringResource(R.string.notif_self_pair_found_body),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            text = "123456",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontFamily = JetBrainsMonoFontFamily,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.Send,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }
                        }

                        // Split-screen manual fallback right inside Step 3
                        TextButton(
                            onClick = { showSplitScreenInput = !showSplitScreenInput },
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("guide_toggle_split_screen_button"),
                        ) {
                            Text(stringResource(R.string.self_pair_split_screen_toggle))
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(
                                imageVector = if (showSplitScreenInput) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        }

                        AnimatedVisibility(visible = showSplitScreenInput) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OutlinedTextField(
                                    value = selfPairing.manualPort,
                                    onValueChange = actions.onPortChange,
                                    label = { Text(stringResource(R.string.label_pairing_port)) },
                                    singleLine = true,
                                    enabled = !isBusy,
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Number,
                                        imeAction = ImeAction.Next,
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("guide_self_pair_port_input"),
                                )
                                OutlinedTextField(
                                    value = selfPairing.manualCode,
                                    onValueChange = actions.onCodeChange,
                                    label = { Text(stringResource(R.string.label_pairing_code)) },
                                    singleLine = true,
                                    enabled = !isBusy,
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Number,
                                        imeAction = ImeAction.Done,
                                    ),
                                    keyboardActions = KeyboardActions(onDone = { actions.onSubmitManualSelfPair() }),
                                    modifier = Modifier
                                        .weight(1.1f)
                                        .testTag("guide_self_pair_code_input"),
                                )
                                Button(
                                    onClick = actions.onSubmitManualSelfPair,
                                    enabled = !isBusy &&
                                        selfPairing.manualPort.isNotBlank() &&
                                        selfPairing.manualCode.isNotBlank(),
                                    modifier = Modifier
                                        .height(52.dp)
                                        .testTag("guide_self_pair_submit_button"),
                                ) {
                                    Text(stringResource(R.string.action_submit_pair))
                                }
                            }
                        }
                    }

                    // 5. Step 4: What to do after pairing
                    ShizukuStepCard(
                        stepNumber = 4,
                        title = stringResource(R.string.self_pair_s4_title),
                        body = stringResource(R.string.self_pair_s4_body),
                        isCompleted = isConnectedToSelf,
                    )

                    // 6. Troubleshooting / OEM FAQ Card
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLowest,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            TextButton(
                                onClick = { showFaq = !showFaq },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.HelpOutline,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = stringResource(R.string.self_pair_faq_title),
                                    modifier = Modifier.weight(1f),
                                )
                                Icon(
                                    imageVector = if (showFaq) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            AnimatedVisibility(visible = showFaq) {
                                Column(
                                    modifier = Modifier.padding(bottom = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                    Text(
                                        text = stringResource(R.string.self_pair_faq_body),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }
    }
}

@Composable
private fun LivePairingStatusCard(
    isConnectedToSelf: Boolean,
    hasNotifPermission: Boolean,
    selfPairing: SelfPairingUiState,
    onRequestNotifPermission: () -> Unit,
    onOpenAppsTab: () -> Unit,
) {
    val statusColors = LocalStatusColors.current
    val detectedPair = selfPairing.detectedLocalPairingService

    when {
        isConnectedToSelf -> {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = statusColors.successContainer,
                border = BorderStroke(1.dp, statusColors.success.copy(alpha = 0.45f)),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = statusColors.success,
                            modifier = Modifier.size(24.dp),
                        )
                        Text(
                            text = stringResource(R.string.self_pair_status_connected_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = statusColors.success,
                        )
                    }
                    Text(
                        text = stringResource(R.string.self_pair_status_connected_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Button(
                        onClick = onOpenAppsTab,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("guide_go_to_apps_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Smartphone,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.action_open_apps_cleaner))
                    }
                }
            }
        }

        !hasNotifPermission -> {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = statusColors.warningContainer,
                border = BorderStroke(1.dp, statusColors.warning.copy(alpha = 0.45f)),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.NotificationsOff,
                            contentDescription = null,
                            tint = statusColors.warning,
                            modifier = Modifier.size(22.dp),
                        )
                        Text(
                            text = stringResource(R.string.self_pair_status_need_notif_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = statusColors.warning,
                        )
                    }
                    Text(
                        text = stringResource(R.string.self_pair_status_need_notif_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Button(
                        onClick = onRequestNotifPermission,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("guide_allow_notifications_button"),
                    ) {
                        Text(stringResource(R.string.action_allow_notifications))
                    }
                }
            }
        }

        selfPairing.isPairing -> {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.5.dp,
                    )
                    Text(
                        text = stringResource(R.string.self_pair_status_pairing_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }

        detectedPair != null -> {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = statusColors.successContainer,
                border = BorderStroke(1.dp, statusColors.success.copy(alpha = 0.45f)),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.NotificationsActive,
                            contentDescription = null,
                            tint = statusColors.success,
                            modifier = Modifier.size(22.dp),
                        )
                        Text(
                            text = stringResource(R.string.self_pair_status_found_title, detectedPair.port),
                            style = MaterialTheme.typography.titleMedium,
                            color = statusColors.success,
                        )
                    }
                    Text(
                        text = stringResource(R.string.self_pair_status_found_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }

        else -> {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(20.dp),
                        strokeWidth = 2.5.dp,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = stringResource(R.string.self_pair_status_searching_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.self_pair_status_searching_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ShizukuStepCard(
    stepNumber: Int,
    title: String,
    body: String,
    isCompleted: Boolean,
    content: @Composable () -> Unit = {},
) {
    val statusColors = LocalStatusColors.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(
            width = 1.dp,
            color = if (isCompleted) {
                statusColors.success.copy(alpha = 0.4f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            },
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (isCompleted) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = statusColors.success,
                        modifier = Modifier.size(26.dp),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stepNumber.toString(),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.self_pair_step_label, stepNumber),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isCompleted) statusColors.success else MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }

            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            content()
        }
    }
}
