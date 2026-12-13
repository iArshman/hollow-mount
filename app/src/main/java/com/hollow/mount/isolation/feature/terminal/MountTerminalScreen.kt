package com.hollow.mount.isolation.feature.terminal

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hollow.mount.isolation.feature.settings.SettingsViewModel
import com.hollow.mount.isolation.ui.components.ProSegmentedTabRow
import com.hollow.mount.isolation.ui.components.StatusBadge
import com.hollow.mount.isolation.ui.viewmodel.AppViewModelProvider
import com.hollow.mount.ui.m3e.M3EButton
import com.hollow.mount.ui.m3e.M3EGroupedCard
import com.hollow.mount.ui.m3e.M3ETonalIconButton
import com.hollow.mount.ui.m3e.M3ETopAppBar
import com.hollow.mount.ui.m3e.m3eGroupPosition
import com.hollow.mount.ui.theme.JakartaFontFamily
import com.hollow.mount.ui.theme.JetBrainsMonoFontFamily

private enum class TerminalLogFilter(val label: String) {
    ALL("All"),
    ERRORS("Errors"),
    MOUNTS("Storage"),
    VAULT("Drive Lock")
}

@Composable
fun MountTerminalScreen(
    viewModel: SettingsViewModel = viewModel(factory = AppViewModelProvider.Factory),
    onBack: () -> Unit = {}
) {
    val scheme = MaterialTheme.colorScheme
    val terminalLogs by viewModel.terminalLogs.collectAsState()
    val systemMounts by viewModel.systemMounts.collectAsState()
    val isLsposedActive by viewModel.isLsposedActive.collectAsState()

    var activeTab by remember { mutableIntStateOf(0) }
    var logFilter by remember { mutableStateOf(TerminalLogFilter.ALL) }
    val clipboard = LocalClipboardManager.current
    val listState = rememberLazyListState()

    val filteredLogs = remember(terminalLogs, logFilter) {
        when (logFilter) {
            TerminalLogFilter.ALL -> terminalLogs
            TerminalLogFilter.ERRORS -> terminalLogs.filter {
                it.contains("BLOCKED", ignoreCase = true) ||
                    it.contains("Error", ignoreCase = true) ||
                    it.contains("fail", ignoreCase = true) ||
                    it.contains("denied", ignoreCase = true)
            }
            TerminalLogFilter.MOUNTS -> terminalLogs.filter {
                it.contains("mount", ignoreCase = true) ||
                    it.contains("portal", ignoreCase = true) ||
                    it.contains("Root", ignoreCase = true) ||
                    it.contains("Engine=", ignoreCase = true)
            }
            TerminalLogFilter.VAULT -> terminalLogs.filter {
                it.contains("dm-crypt", ignoreCase = true) ||
                    it.contains("vault", ignoreCase = true) ||
                    it.contains("seal", ignoreCase = true) ||
                    it.contains("Engine=", ignoreCase = true)
            }
        }
    }

    LaunchedEffect(Unit) {
        viewModel.refreshDiagnostics()
    }

    LaunchedEffect(filteredLogs.size) {
        if (filteredLogs.isNotEmpty()) {
            listState.animateScrollToItem(filteredLogs.lastIndex)
        }
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .testTag("mount_terminal_screen")
    ) {
        M3ETopAppBar(
            title = "Logger",
            subtitle = "Activity logs & active mounts",
            onBack = onBack,
            actions = {
                StatusBadge(
                    text = if (isLsposedActive) "Active" else "Inactive",
                    color = if (isLsposedActive) scheme.primary else scheme.tertiary
                )
            }
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .widthIn(max = 840.dp)
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        ) {
            Spacer(modifier = Modifier.height(6.dp))

            ProSegmentedTabRow(
                options = listOf(
                    "Logs" to Icons.Default.Terminal,
                    "Mounts (${systemMounts.size})" to Icons.Default.Storage
                ),
                selectedIndex = activeTab,
                onSelect = { activeTab = it }
            )

            Spacer(modifier = Modifier.height(10.dp))

            when (activeTab) {
                0 -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                    ) {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            items(TerminalLogFilter.entries) { filter ->
                                val isSelected = logFilter == filter
                                Surface(
                                    color = if (isSelected) scheme.primary else scheme.surfaceContainerHigh,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .semantics {
                                            selected = isSelected
                                            role = Role.Tab
                                        }
                                        .clickable { logFilter = filter }
                                ) {
                                    Text(
                                        text = filter.label,
                                        fontSize = 12.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isSelected) scheme.onPrimary else scheme.onSurfaceVariant,
                                        fontFamily = JakartaFontFamily,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                    )
                                }
                            }
                        }
                        if (terminalLogs.isNotEmpty()) {
                            M3ETonalIconButton(
                                onClick = {
                                    viewModel.clearTerminalLogs()
                                    viewModel.postStatusMessage("Terminal log cleared")
                                },
                                icon = Icons.Default.Delete,
                                contentDescription = "Clear logs",
                                size = 36.dp,
                                iconSize = 17.dp,
                                containerColor = scheme.surfaceContainerHigh,
                                contentColor = scheme.error,
                                modifier = Modifier.testTag("btn_clear_terminal_logs")
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(scheme.surface)
                            .border(1.dp, scheme.outlineVariant.copy(alpha = 0.7f), RoundedCornerShape(20.dp))
                            .padding(14.dp)
                    ) {
                        if (filteredLogs.isEmpty()) {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text(
                                    text = if (terminalLogs.isEmpty()) "No activity logged yet." else "No matching logs in ${logFilter.label}.",
                                    fontSize = 13.sp,
                                    color = scheme.onSurfaceVariant,
                                    fontFamily = JakartaFontFamily
                                )
                            }
                        } else {
                            LazyColumn(state = listState) {
                                items(filteredLogs) { log ->
                                    val isError = log.contains("BLOCKED", ignoreCase = true) ||
                                        log.contains("Error", ignoreCase = true) ||
                                        log.contains("fail", ignoreCase = true)
                                    Text(
                                        text = log,
                                        color = if (isError) scheme.error else scheme.onSurface,
                                        fontSize = 12.5.sp,
                                        lineHeight = 18.sp,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        modifier = Modifier.padding(vertical = 3.dp)
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        M3EButton(
                            onClick = { viewModel.runRootCheck() },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("btn_exec_mount")
                        ) {
                            Icon(imageVector = Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Check Root", fontSize = 14.sp, fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                        }

                        OutlinedButton(
                            onClick = {
                                val text = filteredLogs.joinToString("\n")
                                clipboard.setText(AnnotatedString(text))
                                viewModel.postStatusMessage("Copied ${filteredLogs.size} log line(s)")
                            },
                            enabled = filteredLogs.isNotEmpty(),
                            shape = RoundedCornerShape(50),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                            border = BorderStroke(1.dp, scheme.outlineVariant),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(imageVector = Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Copy Log", fontSize = 14.sp, fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                1 -> {
                    if (systemMounts.isEmpty()) {
                        Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Text(
                                text = "No active storage mounts.",
                                fontSize = 13.sp,
                                color = scheme.onSurfaceVariant,
                                fontFamily = JakartaFontFamily
                            )
                        }
                    } else {
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            contentPadding = PaddingValues(bottom = 20.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            itemsIndexed(systemMounts) { idx, entry ->
                                M3EGroupedCard(
                                    position = m3eGroupPosition(idx, systemMounts.size),
                                    containerColor = scheme.surface
                                ) {
                                    Column(modifier = Modifier.padding(14.dp)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                text = entry.mountPoint,
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 13.5.sp,
                                                color = scheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                fontFamily = JetBrainsMonoFontFamily,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            StatusBadge(text = entry.fsType, color = scheme.primary)
                                        }
                                        Spacer(modifier = Modifier.height(3.dp))
                                        Text(
                                            text = entry.device,
                                            fontSize = 12.sp,
                                            color = scheme.onSurfaceVariant,
                                            fontFamily = JetBrainsMonoFontFamily
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
