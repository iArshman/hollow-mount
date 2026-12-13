package com.hollow.mount.isolation.feature.apps

import android.graphics.drawable.BitmapDrawable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ripple
import java.io.File
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hollow.mount.isolation.model.IsolationMode
import com.hollow.mount.isolation.pkg.InstalledAppInfo
import com.hollow.mount.isolation.ui.components.ModeBadge
import com.hollow.mount.isolation.ui.components.StatusBadge
import com.hollow.mount.isolation.ui.components.rememberAppIconBitmap
import com.hollow.mount.isolation.ui.viewmodel.AppViewModelProvider
import com.hollow.mount.ui.m3e.LocalBottomDockClearance
import com.hollow.mount.ui.m3e.M3EButton
import com.hollow.mount.ui.m3e.M3EConnectedButtonGroup
import com.hollow.mount.ui.m3e.M3EGroupPosition
import com.hollow.mount.ui.m3e.M3EGroupedCard
import com.hollow.mount.ui.m3e.M3ELoadingIndicator
import com.hollow.mount.ui.m3e.M3EMotion
import com.hollow.mount.ui.m3e.M3ESearchBar
import com.hollow.mount.ui.m3e.M3ESectionHeader
import com.hollow.mount.ui.m3e.M3ESkeletonList
import com.hollow.mount.ui.m3e.M3ETonalIconButton
import com.hollow.mount.ui.m3e.m3eGroupPosition
import com.hollow.mount.ui.m3e.rememberReducedMotionEnabled
import com.hollow.mount.ui.theme.JakartaFontFamily
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private enum class HomeAppsSort(val label: String) {
    NAME_ASC("Name (A–Z)"),
    ISOLATION_MODE("Isolation Mode")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppsScreen(
    viewModel: AppIsolationViewModel = viewModel(factory = AppViewModelProvider.Factory),
    vaultState: com.hollow.mount.isolation.mount.EncryptedVaultState? = null,
    portalStatus: com.hollow.mount.isolation.mount.PortalFolderStatus? = null,
    isLsposedActive: Boolean = false,
    rootStatus: String = "Not checked",
    onLockVault: (() -> Unit)? = null,
    onUnlockVaultQuick: (() -> Unit)? = null,
    onConfigureEncryptedVault: (() -> Unit)? = null,
    onConfigurePortal: (() -> Unit)? = null,
    onTogglePortal: ((Boolean) -> Unit)? = null,
    onOpenSetup: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    onNavigateToFiles: (() -> Unit)? = null
) {
    val scheme = MaterialTheme.colorScheme
    val dockClearance = LocalBottomDockClearance.current
    val filteredApps by viewModel.filteredApps.collectAsState()
    val allInstalledApps by viewModel.allInstalledApps.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()
    val activeFilter by viewModel.filter.collectAsState()
    val selectedApp by viewModel.selectedAppForDetail.collectAsState()
    val configs by viewModel.configs.collectAsState()
    val isLoadingApps by viewModel.isLoadingApps.collectAsState()

    var homeSort by remember { mutableStateOf(HomeAppsSort.NAME_ASC) }
    var showSortMenu by remember { mutableStateOf(false) }

    val isSelectAppsMode = activeFilter != AppListFilter.ISOLATED_ONLY

    val displayedApps = remember(filteredApps, homeSort, isSelectAppsMode) {
        if (isSelectAppsMode || homeSort == HomeAppsSort.NAME_ASC) {
            filteredApps
        } else {
            filteredApps.sortedWith(
                compareBy<InstalledAppInfo> { it.isolationMode.ordinal }
                    .thenBy { it.appName.lowercase() }
            )
        }
    }

    BackHandler(enabled = selectedApp != null || isSelectAppsMode || onBack != null) {
        when {
            selectedApp != null -> viewModel.selectAppForDetail(null)
            isSelectAppsMode -> {
                viewModel.setFilter(AppListFilter.ISOLATED_ONLY)
                viewModel.setSearchQuery("")
            }
            onBack != null -> onBack()
        }
    }

    LaunchedEffect(Unit) {
        viewModel.setFilter(AppListFilter.ISOLATED_ONLY)
    }

    val detailSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val protectedAppsCount = remember(allInstalledApps, configs) {
        if (allInstalledApps.isEmpty() && configs.isNotEmpty()) {
            configs.count { it.isIsolated }
        } else {
            allInstalledApps.count { it.isIsolated }
        }
    }

    Box(
        contentAlignment = Alignment.TopCenter,
        modifier = Modifier
            .fillMaxSize()
            .testTag("apps_screen")
    ) {
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(2.dp),
            contentPadding = PaddingValues(top = 6.dp, bottom = dockClearance + 28.dp),
            modifier = Modifier
                .widthIn(max = 840.dp)
                .fillMaxSize()
                .padding(horizontal = 16.dp)
        ) {
            item(key = "header_top_card") {
                if (!isSelectAppsMode) {
                    DashboardDriveLockStorageCard(
                        vaultState = vaultState,
                        portalActive = portalStatus?.isMounted == true,
                        isLsposedActive = isLsposedActive,
                        rootStatus = rootStatus,
                        protectedAppsCount = protectedAppsCount,
                        onLockVault = onLockVault,
                        onUnlockVaultQuick = onUnlockVaultQuick,
                        onConfigureEncryptedVault = onConfigureEncryptedVault,
                        onOpenSetup = onOpenSetup,
                        onOpenFiles = onNavigateToFiles
                    )

                    if (portalStatus != null && (onConfigurePortal != null || onTogglePortal != null)) {
                        Spacer(modifier = Modifier.height(10.dp))
                        PortalFolderDashboardCard(
                            portalStatus = portalStatus,
                            onConfigure = onConfigurePortal ?: {},
                            onToggle = onTogglePortal
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    M3ESectionHeader(
                        title = "Isolated Apps",
                        countBadge = if (isLoadingApps && protectedAppsCount == 0) null else "$protectedAppsCount",
                        trailing = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (protectedAppsCount > 1) {
                                    Box {
                                        M3ETonalIconButton(
                                            onClick = { showSortMenu = true },
                                            icon = Icons.Default.Sort,
                                            contentDescription = "Sort isolated apps (${homeSort.label})",
                                            size = 48.dp,
                                            iconSize = 19.dp,
                                            modifier = Modifier.testTag("btn_home_sort_apps")
                                        )
                                        DropdownMenu(
                                            expanded = showSortMenu,
                                            onDismissRequest = { showSortMenu = false }
                                        ) {
                                            HomeAppsSort.entries.forEach { option ->
                                                DropdownMenuItem(
                                                    text = {
                                                        Text(
                                                            text = option.label,
                                                            fontWeight = if (homeSort == option) FontWeight.Bold else FontWeight.Normal,
                                                            color = if (homeSort == option) scheme.primary else scheme.onSurface,
                                                            fontFamily = JakartaFontFamily
                                                        )
                                                    },
                                                    onClick = {
                                                        homeSort = option
                                                        showSortMenu = false
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                                M3EButton(
                                    onClick = { viewModel.setFilter(AppListFilter.USER_APPS) },
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 7.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("btn_add_apps_search_row")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Add,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = "Add App",
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        fontFamily = JakartaFontFamily
                                    )
                                }
                            }
                        }
                    )

                    if (protectedAppsCount > 0 || searchQuery.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        M3ESearchBar(
                            value = searchQuery,
                            onValueChange = { viewModel.setSearchQuery(it) },
                            placeholder = "Filter isolated apps...",
                            imeAction = ImeAction.Search,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("home_isolated_search_input")
                        )
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            M3ETonalIconButton(
                                onClick = {
                                    viewModel.setFilter(AppListFilter.ISOLATED_ONLY)
                                    viewModel.setSearchQuery("")
                                },
                                icon = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back",
                                size = 48.dp,
                                iconSize = 19.dp
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Select Apps",
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = (-0.25).sp,
                                    fontFamily = JakartaFontFamily,
                                    color = scheme.onBackground
                                )
                                Text(
                                    text = "Toggle apps to isolate into Hollow Drive",
                                    fontSize = 13.sp,
                                    color = scheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    fontFamily = JakartaFontFamily
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        M3EButton(
                            onClick = {
                                viewModel.setFilter(AppListFilter.ISOLATED_ONLY)
                                viewModel.setSearchQuery("")
                            },
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 7.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("btn_done_isolate_select")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = "Done",
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = JakartaFontFamily
                            )
                        }
                    }
                }
            }

            if (isSelectAppsMode) {
                item(key = "header_search_and_filter") {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Spacer(modifier = Modifier.height(12.dp))

                        M3ESearchBar(
                            value = searchQuery,
                            onValueChange = { viewModel.setSearchQuery(it) },
                            placeholder = "Search installed apps...",
                            imeAction = ImeAction.Search,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("apps_search_input")
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        M3EConnectedButtonGroup(
                            items = listOf(
                                AppListFilter.USER_APPS to "Apps",
                                AppListFilter.SYSTEM_APPS to "System",
                                AppListFilter.ALL to "All"
                            ),
                            selected = activeFilter,
                            onSelect = { viewModel.setFilter(it) }
                        )

                        Spacer(modifier = Modifier.height(10.dp))
                    }
                }
            } else {
                item(key = "header_dashboard_gap") {
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }

            if (isLoadingApps && displayedApps.isEmpty()) {
                item(key = "state_loading") {
                    M3ESkeletonList(
                        count = 5,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
            } else if (displayedApps.isEmpty()) {
                item(key = "state_empty") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 56.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(horizontal = 32.dp)
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(60.dp)
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(scheme.primaryContainer)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Shield,
                                    contentDescription = null,
                                    tint = scheme.onPrimaryContainer,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = when {
                                    searchQuery.isNotBlank() -> "No matching apps"
                                    activeFilter == AppListFilter.ISOLATED_ONLY -> "No isolated apps yet"
                                    else -> "No apps found"
                                },
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = JakartaFontFamily,
                                color = scheme.onSurface
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = if (searchQuery.isNotBlank()) {
                                    "Try a different name or clear the filter."
                                } else {
                                    "Add apps to redirect their storage and gallery access into Hollow Drive."
                                },
                                fontSize = 14.sp,
                                color = scheme.onSurfaceVariant,
                                fontFamily = JakartaFontFamily
                            )
                            if (!isSelectAppsMode && searchQuery.isBlank()) {
                                Spacer(modifier = Modifier.height(16.dp))
                                M3EButton(
                                    onClick = { viewModel.setFilter(AppListFilter.USER_APPS) },
                                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                                    modifier = Modifier.testTag("btn_add_apps_empty")
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(17.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Add Apps",
                                        fontSize = 14.sp,
                                        fontFamily = JakartaFontFamily,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                itemsIndexed(
                    items = displayedApps,
                    key = { _, app -> app.packageName }
                ) { index, appInfo ->
                    AppItemCard(
                        appInfo = appInfo,
                        position = m3eGroupPosition(index, displayedApps.size),
                        onToggleIsolation = { enable -> viewModel.toggleAppIsolation(appInfo, enable) },
                        onClick = { viewModel.selectAppForDetail(appInfo) },
                        modifier = Modifier.animateItem()
                    )
                }
            }
        }
    }

    selectedApp?.let { appInfo ->
        val cfg = configs.find { it.packageName == appInfo.packageName }

        ModalBottomSheet(
            onDismissRequest = { viewModel.selectAppForDetail(null) },
            sheetState = detailSheetState,
            containerColor = scheme.surfaceContainer,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        ) {
            AppIsolationDetailContent(
                appInfo = appInfo,
                whitelistedFolders = cfg?.whitelistedFolders ?: "",
                onUpdateMode = { mode -> viewModel.updateAppIsolationMode(appInfo.packageName, mode) },
                onUpdateWhitelist = { whitelist -> viewModel.updateWhitelistedFolders(appInfo.packageName, whitelist) }
            )
        }
    }
}

@Composable
private fun DashboardDriveLockStorageCard(
    vaultState: com.hollow.mount.isolation.mount.EncryptedVaultState?,
    portalActive: Boolean,
    isLsposedActive: Boolean,
    rootStatus: String,
    protectedAppsCount: Int,
    onLockVault: (() -> Unit)?,
    onUnlockVaultQuick: (() -> Unit)?,
    onConfigureEncryptedVault: (() -> Unit)?,
    onOpenSetup: (() -> Unit)?,
    onOpenFiles: (() -> Unit)?
) {
    val scheme = MaterialTheme.colorScheme
    val hasVault = vaultState?.hasValidVault == true
    val isMounted = vaultState?.isMounted == true
    val isBusy = vaultState?.isBusy == true
    val isLocked = hasVault && !isMounted
    val hasRoot = remember(rootStatus) {
        val s = rootStatus.lowercase()
        s.contains("uid 0") || s.contains("uid=0") || s.contains("verified")
    }
    val isCheckingRoot = rootStatus.equals("Checking...", ignoreCase = true) || rootStatus.equals("Not checked", ignoreCase = true)
    val isEnvironmentReady = hasRoot && (isLsposedActive || portalActive)

    val mountEpoch by com.hollow.mount.isolation.mount.RootStorageShield.mountEpoch.collectAsState()

    // Live storage calculation for Hollow_Drive / dm-crypt container
    val driveUsedBytes by produceState(
        initialValue = if (hasVault) {
            if (isMounted) vaultState?.vaultFilesUsedBytes ?: 0L else vaultState?.physicalUsedBytes ?: 0L
        } else 0L,
        vaultState,
        hasVault,
        isMounted,
        mountEpoch,
        rootStatus
    ) {
        value = if (hasVault) {
            if (isMounted) vaultState?.vaultFilesUsedBytes ?: 0L else vaultState?.physicalUsedBytes ?: 0L
        } else {
            withContext(Dispatchers.IO) {
                try {
                    val baseDir = File(com.hollow.mount.isolation.model.IsolationRuleManager.CANONICAL_BASE_PATH)
                    if (baseDir.exists()) {
                        baseDir.walkTopDown().maxDepth(6).filter { it.isFile }.sumOf { it.length() }
                    } else 0L
                } catch (_: Throwable) {
                    0L
                }
            }
        }
    }

    val usedFormatted = remember(driveUsedBytes) {
        com.hollow.mount.isolation.util.formatBytes(driveUsedBytes)
    }
    val ceilingGb = vaultState?.logicalCeilingGb ?: 32
    val storageRatio = remember(driveUsedBytes, ceilingGb, hasVault) {
        if (hasVault && ceilingGb > 0) {
            (driveUsedBytes.toFloat() / (ceilingGb.toFloat() * 1024f * 1024f * 1024f)).coerceIn(0f, 1f)
        } else {
            0f
        }
    }

    val statusTitle = when {
        hasVault && isLocked -> "Drive Locked"
        hasVault && isMounted -> "Drive Unlocked"
        isEnvironmentReady -> "Private Drive"
        isCheckingRoot -> "Checking System"
        hasRoot -> "Ready"
        else -> "Setup Needed"
    }

    val engineStatusText = when {
        isEnvironmentReady -> "Active"
        isCheckingRoot -> "Checking"
        hasRoot -> "Root Ready"
        else -> "Inactive"
    }

    val engineContextNote = when {
        hasVault && isLocked -> "Locked"
        hasVault && isMounted -> "Encrypted"
        isEnvironmentReady && !isLsposedActive && portalActive -> "Shared Folder"
        isEnvironmentReady -> "Working"
        hasRoot -> "Turn on Shared Folder"
        !isCheckingRoot -> "Setup needed"
        else -> null
    }

    val storageLabel = when {
        !isEnvironmentReady && !isCheckingRoot && !hasVault -> when {
            !hasRoot -> "Root access needed"
            else -> "Turn on Shared Folder below"
        }
        hasVault && isMounted -> "$usedFormatted / $ceilingGb GB"
        hasVault && isLocked -> "$usedFormatted locked"
        isEnvironmentReady && !isLsposedActive && portalActive -> "$usedFormatted used • Shared Folder"
        isEnvironmentReady -> "$usedFormatted used"
        else -> "Checking root & storage…"
    }

    val isEngineAlert = !hasRoot && !isCheckingRoot
    val isAlertState = isLocked || (!hasVault && isEngineAlert)

    val leftBg by animateColorAsState(
        targetValue = when {
            isLocked -> scheme.errorContainer
            !hasVault && !isEnvironmentReady -> scheme.surfaceContainerHigh
            else -> scheme.primaryContainer
        },
        animationSpec = M3EMotion.fastEffects(),
        label = "drive_card_left_bg"
    )
    val leftFg by animateColorAsState(
        targetValue = when {
            isLocked -> scheme.onErrorContainer
            !hasVault && !isEnvironmentReady -> scheme.onSurface
            else -> scheme.onPrimaryContainer
        },
        animationSpec = M3EMotion.fastEffects(),
        label = "drive_card_left_fg"
    )
    val badgeBg by animateColorAsState(
        targetValue = when {
            isLocked -> scheme.error
            !hasVault && !isEnvironmentReady -> scheme.errorContainer
            else -> scheme.primary
        },
        animationSpec = M3EMotion.fastEffects(),
        label = "drive_card_badge_bg"
    )
    val badgeFg by animateColorAsState(
        targetValue = when {
            isLocked -> scheme.onError
            !hasVault && !isEnvironmentReady -> scheme.onErrorContainer
            else -> scheme.onPrimary
        },
        animationSpec = M3EMotion.fastEffects(),
        label = "drive_card_badge_fg"
    )

    val leftShape = if (hasVault) {
        RoundedCornerShape(
            topStart = 26.dp,
            bottomStart = 26.dp,
            topEnd = 10.dp,
            bottomEnd = 10.dp
        )
    } else {
        RoundedCornerShape(26.dp)
    }

    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .testTag("card_dashboard_drive_lock_storage")
    ) {
        // Expressive Status & Wavy Storage Panel
        Surface(
            color = leftBg,
            contentColor = leftFg,
            shape = leftShape,
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(leftShape)
                .clickable {
                    if (isEngineAlert) {
                        onOpenSetup?.invoke()
                    } else {
                        onConfigureEncryptedVault?.invoke()
                    }
                }
        ) {
            Column(
                verticalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                // Header Row: Scalloped Cookie Badge + Drive Title + Live Active/Working Pill
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    M3EScallopedCookieBadge(
                        containerColor = badgeBg,
                        size = 40.dp
                    ) {
                        if (hasVault) {
                            M3EPadlockIcon(
                                locked = isLocked,
                                tint = badgeFg,
                                size = 19.dp
                            )
                        } else {
                            Icon(
                                imageVector = if (isEnvironmentReady) Icons.Default.Folder else Icons.Default.Shield,
                                contentDescription = null,
                                tint = badgeFg,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(11.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = statusTitle,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.3).sp,
                            color = leftFg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontFamily = JakartaFontFamily
                        )

                        Spacer(modifier = Modifier.height(3.dp))

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Surface(
                                color = if (isEngineAlert) {
                                    scheme.errorContainer
                                } else {
                                    scheme.surfaceContainerLowest.copy(alpha = 0.50f)
                                },
                                shape = CircleShape,
                                modifier = Modifier.testTag("badge_drive_engine_status")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(
                                                when {
                                                    isEngineAlert -> scheme.error
                                                    isEnvironmentReady -> scheme.primary
                                                    else -> scheme.outline
                                                }
                                            )
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = engineStatusText,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isEngineAlert) scheme.onErrorContainer else leftFg,
                                        maxLines = 1,
                                        fontFamily = JakartaFontFamily
                                    )
                                }
                            }

                            if (engineContextNote != null) {
                                Text(
                                    text = engineContextNote,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isEngineAlert && !hasVault) {
                                        scheme.onSurfaceVariant
                                    } else {
                                        leftFg.copy(alpha = 0.82f)
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    fontFamily = JakartaFontFamily
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Storage / Environment Metric Row (unobstructed full width)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = storageLabel,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (!hasVault && !isEnvironmentReady) scheme.onSurfaceVariant else leftFg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontFamily = JakartaFontFamily,
                        modifier = Modifier.weight(1f)
                    )

                    Spacer(modifier = Modifier.width(8.dp))

                    if (isEngineAlert) {
                        Text(
                            text = "Setup →",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (hasVault) leftFg.copy(alpha = 0.9f) else scheme.primary,
                            fontFamily = JakartaFontFamily
                        )
                    } else if (hasVault) {
                        Text(
                            text = "Vault →",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = leftFg.copy(alpha = 0.85f),
                            fontFamily = JakartaFontFamily
                        )
                    } else if (isEnvironmentReady) {
                        if (onOpenFiles != null) {
                            Surface(
                                color = scheme.surfaceContainerLowest.copy(alpha = 0.55f),
                                shape = CircleShape,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { onOpenFiles.invoke() }
                                    .defaultMinSize(minHeight = 32.dp)
                                    .testTag("btn_open_hollow_drive")
                            ) {
                                Text(
                                    text = "Browse Drive →",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = leftFg,
                                    fontFamily = JakartaFontFamily,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        } else {
                            Text(
                                text = "Encrypt →",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = leftFg.copy(alpha = 0.85f),
                                fontFamily = JakartaFontFamily
                            )
                        }
                    }
                }

                if (hasVault) {
                    Spacer(modifier = Modifier.height(8.dp))
                    // Real encrypted container storage ratio track (hidden when not encrypted — no fake 0.18f bar)
                    M3EWavyStorageTrack(
                        progress = storageRatio,
                        activeColor = if (isAlertState) scheme.error else badgeBg,
                        trackColor = leftFg.copy(alpha = 0.22f),
                        animateWave = isBusy || isCheckingRoot,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(12.dp)
                    )
                } else if (isBusy || isCheckingRoot) {
                    Spacer(modifier = Modifier.height(8.dp))
                    M3EWavyStorageTrack(
                        progress = 0f,
                        activeColor = badgeBg,
                        trackColor = leftFg.copy(alpha = 0.22f),
                        animateWave = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(12.dp)
                    )
                }
            }
        }

        // Right Expressive Split Action Panel (ONLY shown when Encrypted Hollow Mount is enabled!)
        if (hasVault) {
            val rightBg by animateColorAsState(
                targetValue = scheme.primary,
                animationSpec = M3EMotion.fastEffects(),
                label = "drive_card_right_bg"
            )
            val rightFg by animateColorAsState(
                targetValue = scheme.onPrimary,
                animationSpec = M3EMotion.fastEffects(),
                label = "drive_card_right_fg"
            )
            val rightInteraction = remember { MutableInteractionSource() }
            val rightPressed by rightInteraction.collectIsPressedAsState()
            val rightScale by animateFloatAsState(
                targetValue = if (rightPressed && !isBusy) 0.96f else 1f,
                animationSpec = M3EMotion.spatialFloatFast,
                label = "drive_right_scale"
            )
            val rightInnerCorner by animateDpAsState(
                targetValue = if (rightPressed && !isBusy) 16.dp else 10.dp,
                animationSpec = M3EMotion.spatialDpFast,
                label = "drive_right_corner"
            )
            val rightShape = RoundedCornerShape(
                topStart = rightInnerCorner,
                bottomStart = rightInnerCorner,
                topEnd = 26.dp,
                bottomEnd = 26.dp
            )

            Surface(
                color = rightBg,
                contentColor = rightFg,
                shape = rightShape,
                modifier = Modifier
                    .width(92.dp)
                    .fillMaxHeight()
                    .graphicsLayer {
                        scaleX = rightScale
                        scaleY = rightScale
                    }
                    .clip(rightShape)
                    .clickable(
                        enabled = !isBusy,
                        interactionSource = rightInteraction,
                        indication = ripple(color = rightFg),
                        onClick = {
                            if (isMounted) onLockVault?.invoke() else onUnlockVaultQuick?.invoke()
                        }
                    )
                    .testTag("btn_dashboard_drive_lock_toggle")
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 10.dp, vertical = 12.dp)
                ) {
                    if (isBusy) {
                        M3ELoadingIndicator(
                            size = 22.dp,
                            contained = false,
                            color = rightFg
                        )
                    } else {
                        M3EPadlockIcon(
                            locked = !isLocked,
                            tint = rightFg,
                            size = 24.dp
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = if (isLocked) "Unlock" else "Lock",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = rightFg,
                        maxLines = 1,
                        fontFamily = JakartaFontFamily
                    )
                }
            }
        }
    }
}

@Composable
private fun PortalFolderDashboardCard(
    portalStatus: com.hollow.mount.isolation.mount.PortalFolderStatus,
    onConfigure: () -> Unit,
    onToggle: ((Boolean) -> Unit)?
) {
    val scheme = MaterialTheme.colorScheme
    val containerColor = when {
        portalStatus.isMounted -> scheme.secondaryContainer.copy(alpha = 0.65f)
        portalStatus.vaultLocked -> scheme.tertiaryContainer.copy(alpha = 0.6f)
        else -> scheme.surfaceContainerHigh
    }
    val contentColor = when {
        portalStatus.isMounted -> scheme.onSecondaryContainer
        portalStatus.vaultLocked -> scheme.onTertiaryContainer
        else -> scheme.onSurface
    }

    M3EGroupedCard(
        position = M3EGroupPosition.SINGLE,
        outerRadius = 22.dp,
        containerColor = containerColor,
        onClick = onConfigure,
        modifier = Modifier.testTag("card_home_portal_folder")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(
                            if (portalStatus.isMounted) scheme.primary else scheme.surfaceContainerHighest
                        )
                ) {
                    Icon(
                        imageVector = when {
                            portalStatus.vaultLocked -> Icons.Default.Lock
                            portalStatus.isMounted -> Icons.Default.Shield
                            else -> Icons.Default.Folder
                        },
                        contentDescription = "Storage Portal Folder",
                        tint = if (portalStatus.isMounted) scheme.onPrimary else scheme.primary,
                        modifier = Modifier.size(19.dp)
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when {
                            portalStatus.isMounted -> "Shared Folder Active"
                            portalStatus.vaultLocked -> "Shared Folder Locked"
                            portalStatus.enabled -> "Shared Folder Paused"
                            else -> "Shared Phone Folder"
                        },
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = contentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontFamily = JakartaFontFamily
                    )
                    Text(
                        text = when {
                            portalStatus.isMounted -> "${portalStatus.phoneVisiblePath} → Private Drive"
                            portalStatus.vaultLocked -> "Unlock Drive to open ${portalStatus.phoneVisiblePath}"
                            portalStatus.enabled -> "Tap to reconnect ${portalStatus.phoneVisiblePath}"
                            else -> "Access one private folder from Phone Storage"
                        },
                        fontSize = 12.sp,
                        color = contentColor.copy(alpha = 0.8f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontFamily = JakartaFontFamily
                    )
                }
            }

            if (onToggle != null) {
                Spacer(modifier = Modifier.width(10.dp))
                if (portalStatus.isBusy) {
                    M3ELoadingIndicator(size = 28.dp, contained = true)
                } else {
                    Switch(
                        checked = portalStatus.enabled,
                        onCheckedChange = onToggle,
                        modifier = Modifier.testTag("switch_home_portal_folder")
                    )
                }
            }
        }
    }
}

/**
 * Material 3 Expressive 10-lobe scalloped "Cookie" shape badge.
 */
@Composable
private fun M3EScallopedCookieBadge(
    containerColor: Color,
    size: Dp,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.size(size)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = this.size.width / 2f
            val cy = this.size.height / 2f
            val baseR = minOf(cx, cy) * 0.92f
            val amp = minOf(cx, cy) * 0.08f
            val lobes = 10
            val steps = 140
            val path = Path()
            for (i in 0..steps) {
                val theta = (2.0 * PI * i) / steps
                val r = baseR + amp * cos(lobes * theta).toFloat()
                val x = cx + r * cos(theta).toFloat()
                val y = cy + r * sin(theta).toFloat()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            drawPath(path = path, color = containerColor)
        }
        content()
    }
}

/**
 * Clean rounded-stroke padlock icon (locked or unlocked) matching M3 Expressive aesthetics.
 */
@Composable
private fun M3EPadlockIcon(
    locked: Boolean,
    tint: Color,
    size: Dp,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val strokePx = w * 0.095f
        val stroke = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)

        // Padlock body (rounded rectangle in lower 54%)
        val bodyLeft = w * 0.19f
        val bodyTop = h * 0.44f
        val bodyW = w * 0.62f
        val bodyH = h * 0.44f
        drawRoundRect(
            color = tint,
            topLeft = Offset(bodyLeft, bodyTop),
            size = Size(bodyW, bodyH),
            cornerRadius = CornerRadius(w * 0.13f, w * 0.13f),
            style = stroke
        )

        // Shackle arch
        val shackleLeft = w * 0.32f
        val shackleRight = w * 0.68f
        val shackleTop = h * 0.14f
        val shackleArcBottom = h * 0.34f
        val shacklePath = Path().apply {
            moveTo(shackleLeft, bodyTop)
            lineTo(shackleLeft, shackleTop + (shackleRight - shackleLeft) / 2f)
            arcTo(
                rect = androidx.compose.ui.geometry.Rect(
                    left = shackleLeft,
                    top = shackleTop,
                    right = shackleRight,
                    bottom = shackleTop + (shackleRight - shackleLeft)
                ),
                startAngleDegrees = 180f,
                sweepAngleDegrees = if (locked) 180f else 135f,
                forceMoveTo = false
            )
            if (locked) {
                lineTo(shackleRight, bodyTop)
            }
        }
        drawPath(path = shacklePath, color = tint, style = stroke)

        // Subtle inner keyhole dot on locked padlock
        if (!locked) {
            drawLine(
                color = tint,
                start = Offset(w * 0.50f, h * 0.61f),
                end = Offset(w * 0.50f, h * 0.71f),
                strokeWidth = strokePx * 0.9f,
                cap = StrokeCap.Round
            )
        }
    }
}

/**
 * Material 3 Expressive wavy progress / status track with subtle end-cap markers.
 */
@Composable
private fun M3EWavyStorageTrack(
    progress: Float,
    activeColor: Color,
    trackColor: Color,
    animateWave: Boolean,
    modifier: Modifier = Modifier
) {
    val reducedMotion = rememberReducedMotionEnabled()
    val phase = if (animateWave && !reducedMotion) {
        val infiniteTransition = rememberInfiniteTransition(label = "m3e_wave_phase")
        val animated by infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1100, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "m3e_wave_shift"
        )
        animated
    } else {
        0f
    }

    Canvas(modifier = modifier) {
        val w = this.size.width
        val h = this.size.height
        val cy = h / 2f
        val pad = 4.dp.toPx()
        val usableW = (w - pad * 2f).coerceAtLeast(1f)
        val amp = (h * 0.30f).coerceAtMost(4.5.dp.toPx())
        val waveLength = 24.dp.toPx()
        val strokePx = 3.2.dp.toPx()
        val steps = 120

        val bgPath = Path()
        for (i in 0..steps) {
            val frac = i.toFloat() / steps
            val x = pad + usableW * frac
            val angle = (usableW * frac / waveLength) * (2.0 * PI).toFloat() + phase
            val y = cy - amp * sin(angle)
            if (i == 0) bgPath.moveTo(x, y) else bgPath.lineTo(x, y)
        }
        drawPath(
            path = bgPath,
            color = trackColor,
            style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        val clampedProgress = progress.coerceIn(0f, 1f)
        if (clampedProgress > 0.01f) {
            val activeEndX = pad + usableW * clampedProgress
            val activePath = Path()
            val activeSteps = (steps * clampedProgress).toInt().coerceAtLeast(2)
            for (i in 0..activeSteps) {
                val frac = (i.toFloat() / activeSteps) * clampedProgress
                val x = (pad + usableW * frac).coerceAtMost(activeEndX)
                val angle = (usableW * frac / waveLength) * (2.0 * PI).toFloat() + phase
                val y = cy - amp * sin(angle)
                if (i == 0) activePath.moveTo(x, y) else activePath.lineTo(x, y)
            }
            drawPath(
                path = activePath,
                color = activeColor,
                style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }

        // Crisp M3E end-cap markers
        val dotRadius = 2.4.dp.toPx()
        val startY = cy - amp * sin(phase)
        val endAngle = (usableW / waveLength) * (2.0 * PI).toFloat() + phase
        val endY = cy - amp * sin(endAngle)
        drawCircle(color = activeColor, radius = dotRadius, center = Offset(pad, startY))
        drawCircle(color = activeColor, radius = dotRadius, center = Offset(pad + usableW, endY))
    }
}

@Composable
fun AppItemCard(
    appInfo: InstalledAppInfo,
    position: M3EGroupPosition = M3EGroupPosition.SINGLE,
    onToggleIsolation: (Boolean) -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    M3EGroupedCard(
        position = position,
        onClick = onClick,
        containerColor = if (appInfo.isIsolated) scheme.surfaceContainerHigh else scheme.surface,
        modifier = modifier.testTag("app_item_${appInfo.packageName.replace('.', '_')}")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            val iconBitmap = rememberAppIconBitmap(
                packageName = appInfo.packageName,
                drawable = appInfo.icon,
                sizePx = 144
            )
            if (iconBitmap != null) {
                Image(
                    bitmap = iconBitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    filterQuality = FilterQuality.High,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                )
            } else {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(scheme.surfaceContainerHighest)
                ) {
                    Text(
                        text = appInfo.appName.take(1).uppercase(),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = JakartaFontFamily,
                        color = scheme.onSurface
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = appInfo.appName,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.5.sp,
                    letterSpacing = (-0.1).sp,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontFamily = JakartaFontFamily
                )

                Spacer(modifier = Modifier.height(3.dp))

                if (appInfo.isIsolated) {
                    ModeBadge(mode = appInfo.isolationMode)
                } else {
                    Text(
                        text = "Not isolated • Tap to configure",
                        fontSize = 12.5.sp,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontFamily = JakartaFontFamily
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Switch(
                checked = appInfo.isIsolated,
                onCheckedChange = { onToggleIsolation(it) },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = scheme.onPrimary,
                    checkedTrackColor = scheme.primary
                ),
                modifier = Modifier.testTag("switch_isolate_${appInfo.packageName.replace('.', '_')}")
            )
        }
    }
}

@Composable
fun AppIsolationDetailContent(
    appInfo: InstalledAppInfo,
    whitelistedFolders: String,
    onUpdateMode: (IsolationMode) -> Unit,
    onUpdateWhitelist: (String) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var showFolderBrowserDialog by remember { mutableStateOf(false) }
    val selectedFolders = remember(whitelistedFolders) {
        whitelistedFolders
            .split(',')
            .map { it.trim().trim('/') }
            .filter { it.isNotBlank() }
            .toSet()
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 8.dp)
            .padding(bottom = 28.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = appInfo.appName,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = JakartaFontFamily,
                    color = scheme.onSurface
                )
                Text(
                    text = appInfo.packageName,
                    fontSize = 13.sp,
                    color = scheme.onSurfaceVariant,
                    fontFamily = JakartaFontFamily
                )
            }
            StatusBadge(
                text = if (appInfo.isIsolated) "Protected" else "Off",
                color = if (appInfo.isIsolated) scheme.primary else scheme.onSurfaceVariant
            )
        }

        Spacer(modifier = Modifier.height(14.dp))
        HorizontalDivider(color = scheme.outlineVariant)
        Spacer(modifier = Modifier.height(14.dp))

        Text(
            text = "How should Hollow protect this app?",
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = JakartaFontFamily,
            color = scheme.onSurface
        )

        Spacer(modifier = Modifier.height(8.dp))

        IsolationMode.values().forEach { mode ->
            val isSelected = appInfo.isolationMode == mode
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = if (isSelected) scheme.primaryContainer.copy(alpha = 0.4f) else scheme.surfaceContainerLow
                ),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(
                    1.dp,
                    if (isSelected) scheme.primary else scheme.outlineVariant
                ),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .semantics {
                        this.role = Role.RadioButton
                        this.selected = isSelected
                    }
                    .clickable { onUpdateMode(mode) }
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 56.dp)
                        .padding(12.dp)
                ) {
                    RadioButton(
                        selected = isSelected,
                        onClick = null
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = mode.title,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp,
                            color = scheme.onSurface,
                            fontFamily = JakartaFontFamily
                        )
                        Text(
                            text = mode.description,
                            fontSize = 13.sp,
                            color = scheme.onSurfaceVariant,
                            fontFamily = JakartaFontFamily
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))
        HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.6f))
        Spacer(modifier = Modifier.height(14.dp))

        // Clickable Allowed Shared Folders Card (Opens Folder Browser & Toggle Sheet)
        Card(
            colors = CardDefaults.cardColors(containerColor = scheme.surfaceContainerLow),
            shape = RoundedCornerShape(16.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clickable { showFolderBrowserDialog = true }
                .testTag("card_allowed_shared_folders")
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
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
                            tint = scheme.onPrimaryContainer,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Allowed shared folders",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp,
                            color = scheme.onSurface,
                            fontFamily = JakartaFontFamily
                        )
                        Text(
                            text = if (selectedFolders.isEmpty()) {
                                "Tap to browse phone folders and toggle access on/off"
                            } else {
                                "${selectedFolders.size} enabled: ${selectedFolders.joinToString(", ")}"
                            },
                            fontSize = 13.sp,
                            color = if (selectedFolders.isEmpty()) scheme.onSurfaceVariant else scheme.primary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            fontFamily = JakartaFontFamily
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = "Browse folders",
                    tint = scheme.onSurfaceVariant
                )
            }
        }
    }

    if (showFolderBrowserDialog) {
        SharedFoldersBrowserDialog(
            appName = appInfo.appName,
            selectedFolders = selectedFolders,
            onToggleFolder = { folderRelPath, enabled ->
                val updated = selectedFolders.toMutableSet()
                val clean = folderRelPath.trim().trim('/')
                if (enabled) {
                    updated.add(clean)
                } else {
                    updated.remove(clean)
                }
                onUpdateWhitelist(updated.joinToString(", "))
            },
            onDismiss = { showFolderBrowserDialog = false }
        )
    }
}

private val STANDARD_SHARED_ROOT_FOLDERS = listOf(
    "Download",
    "DCIM",
    "Pictures",
    "Movies",
    "Music",
    "Documents",
    "Recordings",
    "Podcasts",
    "Audiobooks",
    "Notifications",
    "Ringtones",
    "Alarms"
)

private val STANDARD_SUBFOLDERS_BY_PARENT = mapOf(
    "DCIM" to listOf("Camera", "Screenshots"),
    "Pictures" to listOf("Screenshots", "WhatsApp", "Telegram", "Snapchat"),
    "Movies" to listOf("WhatsApp", "Telegram"),
    "Music" to listOf("WhatsApp Audio")
)

private fun listPhoneFoldersAtRelativePath(relPath: String): List<String> {
    val cleanRel = relPath.trim().trim('/')
    val baseDir = if (cleanRel.isEmpty()) {
        File("/storage/emulated/0")
    } else {
        File("/storage/emulated/0", cleanRel)
    }

    val folderNames = linkedSetOf<String>()
    if (cleanRel.isEmpty()) {
        folderNames.addAll(STANDARD_SHARED_ROOT_FOLDERS)
    } else {
        STANDARD_SUBFOLDERS_BY_PARENT[cleanRel]?.let { folderNames.addAll(it) }
    }

    try {
        baseDir.listFiles()?.forEach { child ->
            if (child.isDirectory &&
                !child.name.startsWith(".") &&
                !child.name.equals("Android", ignoreCase = true)
            ) {
                folderNames.add(child.name)
            }
        }
    } catch (_: Throwable) {
    }

    return folderNames.sortedWith(String.CASE_INSENSITIVE_ORDER)
}

@Composable
private fun SharedFoldersBrowserDialog(
    appName: String,
    selectedFolders: Set<String>,
    onToggleFolder: (String, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var currentRelPath by remember { mutableStateOf("") }
    val foldersInCurrentDir by produceState<List<String>>(initialValue = emptyList(), currentRelPath) {
        value = withContext(Dispatchers.IO) {
            listPhoneFoldersAtRelativePath(currentRelPath)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = scheme.surfaceContainerHigh,
        title = {
            Column {
                Text(
                    text = "Allowed Shared Folders",
                    fontWeight = FontWeight.Bold,
                    fontSize = 19.sp,
                    fontFamily = JakartaFontFamily,
                    color = scheme.onSurface
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Toggle ON any phone folder you want $appName to access directly.",
                    fontSize = 13.sp,
                    color = scheme.onSurfaceVariant,
                    fontFamily = JakartaFontFamily
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(scheme.surfaceContainerLow)
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    if (currentRelPath.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                val lastSlash = currentRelPath.lastIndexOf('/')
                                currentRelPath = if (lastSlash >= 0) {
                                    currentRelPath.substring(0, lastSlash)
                                } else {
                                    ""
                                }
                            },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Up folder",
                                tint = scheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                    } else {
                        Icon(
                            imageVector = Icons.Default.Folder,
                            contentDescription = null,
                            tint = scheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }

                    Text(
                        text = if (currentRelPath.isEmpty()) {
                            "Phone Storage (/storage/emulated/0)"
                        } else {
                            "Phone Storage / ${currentRelPath.replace("/", " / ")}"
                        },
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontFamily = JakartaFontFamily
                    )
                }

                if (selectedFolders.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(selectedFolders.toList(), key = { it }) { enabledRel ->
                            FilterChip(
                                selected = true,
                                onClick = { onToggleFolder(enabledRel, false) },
                                label = {
                                    Text(
                                        text = enabledRel,
                                        fontSize = 12.5.sp,
                                        fontFamily = JakartaFontFamily
                                    )
                                },
                                trailingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Disable $enabledRel",
                                        modifier = Modifier.size(14.dp)
                                    )
                                },
                                shape = RoundedCornerShape(50)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                if (foldersInCurrentDir.isEmpty()) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        Text(
                            text = "No subfolders in this folder",
                            fontSize = 13.sp,
                            color = scheme.onSurfaceVariant,
                            fontFamily = JakartaFontFamily
                        )
                    }
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        items(foldersInCurrentDir, key = { it }) { folderName ->
                            val folderRel = if (currentRelPath.isEmpty()) {
                                folderName
                            } else {
                                "$currentRelPath/$folderName"
                            }
                            val isEnabled = selectedFolders.any { it.equals(folderRel, ignoreCase = true) }

                            Card(
                                colors = CardDefaults.cardColors(
                                    containerColor = if (isEnabled) {
                                        scheme.primaryContainer.copy(alpha = 0.35f)
                                    } else {
                                        scheme.surfaceContainerLow
                                    }
                                ),
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(
                                    1.dp,
                                    if (isEnabled) scheme.primary.copy(alpha = 0.5f) else scheme.outlineVariant
                                ),
                                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 56.dp)
                                        .padding(horizontal = 12.dp, vertical = 8.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable { currentRelPath = folderRel }
                                            .defaultMinSize(minHeight = 48.dp)
                                            .padding(vertical = 4.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Folder,
                                            contentDescription = null,
                                            tint = if (isEnabled) scheme.primary else scheme.onSurfaceVariant,
                                            modifier = Modifier.size(22.dp)
                                        )
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = folderName,
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 15.sp,
                                                color = scheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                fontFamily = JakartaFontFamily
                                            )
                                            Text(
                                                text = if (isEnabled) "Allowed • Tap to open" else "Tap to open subfolders",
                                                fontSize = 12.sp,
                                                color = if (isEnabled) scheme.primary else scheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                fontFamily = JakartaFontFamily
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.width(8.dp))

                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .toggleable(
                                                value = isEnabled,
                                                role = Role.Switch,
                                                onValueChange = { checked -> onToggleFolder(folderRel, checked) }
                                            )
                                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    ) {
                                        Switch(
                                            checked = isEnabled,
                                            onCheckedChange = null
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            M3EButton(onClick = onDismiss) {
                Text("Done", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
            }
        }
    )
}
