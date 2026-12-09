package com.hollow.mount.isolation.feature.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hollow.mount.isolation.model.AppSettings
import com.hollow.mount.isolation.model.SettingsStore
import com.hollow.mount.isolation.mount.PortalFolderStatus
import com.hollow.mount.ui.m3e.M3EButton
import com.hollow.mount.ui.m3e.M3EGroupPosition
import com.hollow.mount.ui.m3e.M3EGroupedCard
import com.hollow.mount.ui.m3e.M3ELoadingIndicator
import com.hollow.mount.ui.m3e.M3ESectionHeader
import com.hollow.mount.ui.theme.JakartaFontFamily
import com.hollow.mount.ui.theme.JetBrainsMonoFontFamily

@Composable
fun PortalFolderManagementCards(
    settings: AppSettings,
    portalStatus: PortalFolderStatus,
    viewModel: SettingsViewModel
) {
    val scheme = MaterialTheme.colorScheme
    var showFolderExplorer by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.refreshPortalStatus()
    }

    // 1. Live Portal Status & Master Toggle Card
    M3EGroupedCard(
        position = M3EGroupPosition.SINGLE,
        outerRadius = 24.dp,
        containerColor = scheme.surface,
        borderColor = when {
            portalStatus.isMounted -> scheme.primary.copy(alpha = 0.55f)
            portalStatus.enabled -> scheme.tertiary.copy(alpha = 0.55f)
            else -> scheme.outlineVariant.copy(alpha = 0.5f)
        },
        modifier = Modifier.testTag("card_portal_folder_status")
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .toggleable(
                        value = portalStatus.enabled,
                        enabled = !portalStatus.isBusy,
                        role = Role.Switch,
                        onValueChange = { enabled ->
                            viewModel.setPortalFolderEnabled(
                                enabled = enabled,
                                customRelativePath = settings.portalFolderRelativePath,
                                hideFromGallery = settings.portalHideFromGallery
                            )
                        }
                    )
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("switch_portal_folder_enabled")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    portalStatus.isMounted -> scheme.primaryContainer
                                    portalStatus.vaultLocked -> scheme.tertiaryContainer
                                    else -> scheme.surfaceVariant
                                }
                            )
                    ) {
                        Icon(
                            imageVector = when {
                                portalStatus.vaultLocked -> Icons.Default.Lock
                                portalStatus.isMounted -> Icons.Default.Shield
                                else -> Icons.Default.Folder
                            },
                            contentDescription = null,
                            tint = when {
                                portalStatus.isMounted -> scheme.primary
                                portalStatus.vaultLocked -> scheme.tertiary
                                else -> scheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when {
                                !portalStatus.enabled -> "Shared Folder Off"
                                portalStatus.vaultLocked -> "Locked (Unlock Drive First)"
                                portalStatus.isMounted -> "Shared Folder Active"
                                else -> "Waiting to Reconnect"
                            },
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.5.sp,
                            fontFamily = JakartaFontFamily,
                            color = scheme.onSurface
                        )
                        Text(
                            text = when {
                                !portalStatus.enabled -> "Tap the switch to share one folder with your phone"
                                portalStatus.vaultLocked -> "Unlock your encrypted drive to access this folder"
                                portalStatus.isMounted -> "Visible to phone apps and file managers"
                                else -> "Tap Reconnect below to mount"
                            },
                            fontSize = 13.sp,
                            fontFamily = JakartaFontFamily,
                            color = scheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                if (portalStatus.isBusy) {
                    M3ELoadingIndicator(size = 34.dp, contained = true)
                } else {
                    Switch(
                        checked = portalStatus.enabled,
                        onCheckedChange = null
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "Share one folder in Phone Storage so normal apps can save files there—while the rest of your private drive stays hidden.",
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontFamily = JakartaFontFamily,
                color = scheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(12.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(scheme.surfaceContainerHigh)
                    .padding(12.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Phone Folder",
                        fontSize = 11.5.sp,
                        color = scheme.onSurfaceVariant,
                        fontFamily = JakartaFontFamily
                    )
                    Text(
                        text = portalStatus.phoneVisiblePath,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.primary,
                        fontFamily = JetBrainsMonoFontFamily
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = if (portalStatus.encryptedBacked) {
                            "Linked to your encrypted drive:"
                        } else {
                            "Linked to your private drive:"
                        },
                        fontSize = 11.5.sp,
                        color = scheme.onSurfaceVariant,
                        fontFamily = JakartaFontFamily
                    )
                    Text(
                        text = portalStatus.sourceDrivePath,
                        fontSize = 12.sp,
                        color = scheme.onSurface,
                        fontFamily = JetBrainsMonoFontFamily
                    )
                }
            }

            if (portalStatus.enabled && !portalStatus.vaultLocked) {
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    M3EButton(
                        onClick = {
                            viewModel.setPortalFolderEnabled(
                                enabled = true,
                                customRelativePath = settings.portalFolderRelativePath,
                                hideFromGallery = settings.portalHideFromGallery
                            )
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("btn_portal_remount")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (portalStatus.isMounted) "Reconnect" else "Connect Now",
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = JakartaFontFamily
                        )
                    }
                }
            }
        }
    }

    Spacer(modifier = Modifier.height(12.dp))

    // 2. Built-In Folder Explorer Picker & Gallery Privacy Controls
    M3EGroupedCard(
        position = M3EGroupPosition.SINGLE,
        outerRadius = 24.dp,
        containerColor = scheme.surface
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            M3ESectionHeader(title = "Folder Location")
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Pick or create a folder in Phone Storage to use as your shared folder.",
                fontSize = 12.5.sp,
                color = scheme.onSurfaceVariant,
                fontFamily = JakartaFontFamily
            )

            Spacer(modifier = Modifier.height(12.dp))

            // Interactive Selected Folder Tile -> Opens Built-in Folder Explorer (single primary affordance)
            Surface(
                color = scheme.surfaceContainerHigh,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.55f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .clickable { showFolderExplorer = true }
                    .defaultMinSize(minHeight = 62.dp)
                    .testTag("tile_portal_open_explorer")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(scheme.primaryContainer)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Folder,
                            contentDescription = null,
                            tint = scheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = settings.portalFolderRelativePath.substringAfterLast('/'),
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.5.sp,
                            fontFamily = JakartaFontFamily,
                            color = scheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "/storage/emulated/0/${settings.portalFolderRelativePath}",
                            fontSize = 11.5.sp,
                            fontFamily = JetBrainsMonoFontFamily,
                            color = scheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Change",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.primary,
                        fontFamily = JakartaFontFamily
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        imageVector = Icons.Default.ChevronRight,
                        contentDescription = "Open folder explorer",
                        tint = scheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            if (settings.portalFolderRelativePath != SettingsStore.DEFAULT_PORTAL_REL_PATH) {
                Spacer(modifier = Modifier.height(10.dp))
                M3EButton(
                    onClick = {
                        viewModel.updatePortalFolderPath(SettingsStore.DEFAULT_PORTAL_REL_PATH)
                    },
                    containerColor = scheme.surfaceContainerHigh,
                    contentColor = scheme.onSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("btn_portal_reset_default")
                ) {
                    Text(
                        text = "Reset to Default (${SettingsStore.DEFAULT_PORTAL_REL_PATH})",
                        fontSize = 13.sp,
                        fontFamily = JakartaFontFamily,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.45f))
            Spacer(modifier = Modifier.height(6.dp))

            ToggleRow(
                title = "Hide from Gallery",
                description = "Keep shared folder photos out of your phone's Gallery app.",
                checked = settings.portalHideFromGallery,
                enabled = true,
                onChange = { hide -> viewModel.setPortalHideFromGallery(hide) }
            )
        }
    }

    if (showFolderExplorer) {
        PortalFolderExplorerDialog(
            initialRelativePath = settings.portalFolderRelativePath,
            activePortalPath = settings.portalFolderRelativePath,
            onDismiss = { showFolderExplorer = false },
            onSelectFolder = { chosenRelativePath ->
                showFolderExplorer = false
                viewModel.updatePortalFolderPath(chosenRelativePath)
            }
        )
    }

    Spacer(modifier = Modifier.height(12.dp))

    // 3. Simple Connection Check Card
    M3EGroupedCard(
        position = M3EGroupPosition.SINGLE,
        outerRadius = 24.dp,
        containerColor = scheme.surface
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Test Connection",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.5.sp,
                        fontFamily = JakartaFontFamily,
                        color = scheme.onSurface
                    )
                    Text(
                        text = "Check if the shared folder is working properly.",
                        fontSize = 12.5.sp,
                        color = scheme.onSurfaceVariant,
                        fontFamily = JakartaFontFamily
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                M3EButton(
                    onClick = { viewModel.runPortalDiagnostic() },
                    containerColor = scheme.surfaceContainerHigh,
                    contentColor = scheme.onSurface,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    modifier = Modifier.testTag("btn_portal_test_probe")
                ) {
                    Text(
                        text = "Test",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = JakartaFontFamily
                    )
                }
            }

            portalStatus.lastDiagnostic?.let { diag ->
                Spacer(modifier = Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(scheme.surfaceContainerHigh)
                        .padding(10.dp)
                ) {
                    Text(
                        text = diag,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        fontFamily = JetBrainsMonoFontFamily,
                        color = scheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
