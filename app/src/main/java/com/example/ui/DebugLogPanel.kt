package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.adb.AdbLogLevel
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalStatusColors

@Composable
fun DebugLogPanel(
    logs: List<DebugLogEntry>,
    isExpanded: Boolean,
    showExpandToggle: Boolean,
    onToggleExpand: () -> Unit,
    onCopyLogs: () -> Unit,
    onClearLogs: () -> Unit,
    modifier: Modifier = Modifier,
    fixedHeight: Dp? = null,
) {
    val statusColors = LocalStatusColors.current
    val listState = rememberLazyListState()

    LaunchedEffect(logs.size) {
        if (logs.isNotEmpty()) {
            listState.animateScrollToItem(logs.lastIndex)
        }
    }

    val panelModifier = if (fixedHeight != null) {
        modifier
            .fillMaxWidth()
            .height(fixedHeight)
    } else {
        modifier.fillMaxWidth()
    }

    Surface(
        modifier = panelModifier.testTag("debug_log_panel"),
        shape = RoundedCornerShape(16.dp),
        color = statusColors.consoleBackground,
        border = BorderStroke(1.dp, statusColors.consoleBorder),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Terminal Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(statusColors.consoleHeader)
                    .padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Terminal,
                    contentDescription = null,
                    tint = statusColors.consoleTx,
                    modifier = Modifier.size(18.dp),
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.section_debug_log),
                        style = MaterialTheme.typography.titleSmall,
                        color = statusColors.consoleText,
                    )
                    Text(
                        text = stringResource(R.string.log_entries_count, logs.size),
                        style = MaterialTheme.typography.labelSmall,
                        color = statusColors.consoleTimestamp,
                    )
                }

                IconButton(
                    onClick = onCopyLogs,
                    enabled = logs.isNotEmpty(),
                    modifier = Modifier.testTag("copy_log_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = stringResource(R.string.cd_copy_log),
                        tint = if (logs.isNotEmpty()) statusColors.consoleText else statusColors.consoleTimestamp,
                        modifier = Modifier.size(18.dp),
                    )
                }

                IconButton(
                    onClick = onClearLogs,
                    enabled = logs.isNotEmpty(),
                    modifier = Modifier.testTag("clear_log_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = stringResource(R.string.cd_clear_log),
                        tint = if (logs.isNotEmpty()) statusColors.consoleText else statusColors.consoleTimestamp,
                        modifier = Modifier.size(18.dp),
                    )
                }

                if (showExpandToggle) {
                    IconButton(
                        onClick = onToggleExpand,
                        modifier = Modifier.testTag("toggle_log_expand_button"),
                    ) {
                        Icon(
                            imageVector = if (isExpanded) {
                                Icons.Rounded.ExpandMore
                            } else {
                                Icons.Rounded.ExpandLess
                            },
                            contentDescription = stringResource(R.string.cd_toggle_log_expand),
                            tint = statusColors.consoleText,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }

            HorizontalDivider(color = statusColors.consoleBorder)

            if (logs.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        text = stringResource(R.string.log_empty_message),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = JetBrainsMonoFontFamily,
                        color = statusColors.consoleTimestamp,
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(logs, key = { it.id }) { entry ->
                        val levelColor = when (entry.level) {
                            AdbLogLevel.TX -> statusColors.consoleTx
                            AdbLogLevel.RX -> statusColors.consoleRx
                            AdbLogLevel.WARN -> statusColors.consoleWarn
                            AdbLogLevel.ERROR -> statusColors.consoleError
                            AdbLogLevel.INFO -> statusColors.consoleInfo
                        }

                        Text(
                            text = buildAnnotatedString {
                                withStyle(SpanStyle(color = statusColors.consoleTimestamp)) {
                                    append(entry.timestamp)
                                    append(' ')
                                }
                                withStyle(
                                    SpanStyle(
                                        color = levelColor,
                                        fontWeight = FontWeight.SemiBold,
                                    ),
                                ) {
                                    append('[')
                                    append(entry.level.name)
                                    append('/')
                                    append(entry.tag)
                                    append("] ")
                                }
                                withStyle(SpanStyle(color = statusColors.consoleText)) {
                                    append(entry.message)
                                }
                            },
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                        )
                    }
                }
            }
        }
    }
}
