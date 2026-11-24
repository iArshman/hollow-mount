package com.hollow.mount.isolation.feature.apps

import android.graphics.drawable.BitmapDrawable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import java.io.File
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hollow.mount.isolation.model.IsolationMode
import com.hollow.mount.isolation.pkg.InstalledAppInfo
import com.hollow.mount.isolation.ui.components.ModeBadge
import com.hollow.mount.isolation.ui.components.StatusBadge
import com.hollow.mount.isolation.ui.viewmodel.AppViewModelProvider
import com.hollow.mount.ui.m3e.M3EButton
import com.hollow.mount.ui.m3e.M3EConnectedButtonGroup
import com.hollow.mount.ui.m3e.M3EGroupPosition
import com.hollow.mount.ui.m3e.M3EGroupedCard
import com.hollow.mount.ui.m3e.M3ELoadingIndicator
import com.hollow.mount.ui.m3e.M3ESearchBar
import com.hollow.mount.ui.m3e.M3ESectionHeader
import com.hollow.mount.ui.m3e.M3ETonalIconButton
import com.hollow.mount.ui.m3e.m3eGroupPosition
import com.hollow.mount.ui.theme.JakartaFontFamily
import com.hollow.mount.ui.theme.JetBrainsMonoFontFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppsScreen(
    viewModel: AppIsolationViewModel = viewModel(factory = AppViewModelProvider.Factory),
    onBack: (() -> Unit)? = null,
    onNavigateToFiles: (() -> Unit)? = null
) {
    val scheme = MaterialTheme.colorScheme
    val filteredApps by viewModel.filteredApps.collectAsState()
    val allInstalledApps by viewModel.allInstalledApps.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()
    val activeFilter by viewModel.filter.collectAsState()
    val selectedApp by viewModel.selectedAppForDetail.collectAsState()
    val configs by viewModel.configs.collectAsState()
    val isLoadingApps by viewModel.isLoadingApps.collectAsState()

    val isSelectAppsMode = activeFilter != AppListFilter.ISOLATED_ONLY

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

    // Default to Storage Isolate (ISOLATED_ONLY) whenever opening this screen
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
        modifier = Modifier
            .fillMaxSize()
            .testTag("apps_screen")
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp)
        ) {
            Spacer(modifier = Modifier.height(6.dp))

            // 1. Material 3 Expressive Hero Files & Vault Card OR Select Apps Header
            if (!isSelectAppsMode) {
                M3EGroupedCard(
                    position = M3EGroupPosition.SINGLE,
                    onClick = { onNavigateToFiles?.invoke() },
                    containerColor = scheme.primaryContainer,
                    outerRadius = 24.dp,
                    modifier = Modifier.testTag("btn_files_header")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(scheme.primary)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Folder,
                                contentDescription = null,
                                tint = scheme.onPrimary,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Files & Vault",
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = (-0.25).sp,
                                color = scheme.onPrimaryContainer,
                                fontFamily = JakartaFontFamily
                            )
                            Text(
                                text = "Hollow Drive • Browse, import & export",
                                fontSize = 13.sp,
                                color = scheme.onPrimaryContainer.copy(alpha = 0.78f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontFamily = JakartaFontFamily
                            )
                        }
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(scheme.onPrimaryContainer.copy(alpha = 0.12f))
                        ) {
                            Icon(
                                imageVector = Icons.Default.ChevronRight,
                                contentDescription = "Open Files",
                                tint = scheme.onPrimaryContainer,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                // Expressive Section Row: Isolated Apps + Morphing Pill Add Button
                M3ESectionHeader(
                    title = "Isolated Apps",
                    countBadge = if (isLoadingApps && protectedAppsCount == 0) null else "$protectedAppsCount",
                    trailing = {
                        M3EButton(
                            onClick = { viewModel.setFilter(AppListFilter.USER_APPS) },
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 7.dp),
                            modifier = Modifier
                                .height(38.dp)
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
                )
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
                            size = 40.dp,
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
                            .height(38.dp)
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

            Spacer(modifier = Modifier.height(12.dp))

            // 2. Material 3 Expressive Full-Pill Search Bar
            M3ESearchBar(
                value = searchQuery,
                onValueChange = { viewModel.setSearchQuery(it) },
                placeholder = if (isSelectAppsMode) "Search installed apps..." else "Filter isolated apps...",
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("apps_search_input")
            )

            Spacer(modifier = Modifier.height(10.dp))

            // 3. Material 3 Expressive Connected Button Group
            M3EConnectedButtonGroup(
                items = listOf(
                    AppListFilter.ISOLATED_ONLY to "Isolated",
                    AppListFilter.USER_APPS to "Apps",
                    AppListFilter.SYSTEM_APPS to "System",
                    AppListFilter.ALL to "All"
                ),
                selected = activeFilter,
                onSelect = { viewModel.setFilter(it) }
            )

            Spacer(modifier = Modifier.height(12.dp))

            if (isLoadingApps && filteredApps.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        M3ELoadingIndicator(size = 52.dp)
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = "Loading apps...",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = scheme.onSurfaceVariant,
                            fontFamily = JakartaFontFamily
                        )
                    }
                }
            } else if (filteredApps.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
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
                            text = if (activeFilter == AppListFilter.ISOLATED_ONLY) {
                                "No isolated apps yet"
                            } else {
                                "No matching apps"
                            },
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = JakartaFontFamily,
                            color = scheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Add apps to redirect their storage and gallery access into Hollow Drive.",
                            fontSize = 14.sp,
                            color = scheme.onSurfaceVariant,
                            fontFamily = JakartaFontFamily
                        )
                        if (!isSelectAppsMode) {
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
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    itemsIndexed(
                        items = filteredApps,
                        key = { _, app -> app.packageName }
                    ) { index, appInfo ->
                        AppItemCard(
                            appInfo = appInfo,
                            position = m3eGroupPosition(index, filteredApps.size),
                            onToggleIsolation = { enable -> viewModel.toggleAppIsolation(appInfo, enable) },
                            onClick = { viewModel.selectAppForDetail(appInfo) },
                            modifier = Modifier.animateItem()
                        )
                    }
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
            val drawable = appInfo.icon
            if (drawable is BitmapDrawable) {
                Image(
                    bitmap = drawable.bitmap.asImageBitmap(),
                    contentDescription = appInfo.appName,
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(11.dp))
                )
            } else {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(scheme.surfaceContainerHigh)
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
                    .clickable { onUpdateMode(mode) }
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(12.dp)
                ) {
                    RadioButton(
                        selected = isSelected,
                        onClick = { onUpdateMode(mode) }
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

        Spacer(modifier = Modifier.height(12.dp))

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
    val foldersInCurrentDir = remember(currentRelPath) {
        listPhoneFoldersAtRelativePath(currentRelPath)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = scheme.surface,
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
                    .height(400.dp)
            ) {
                // Breadcrumb / Back Navigation Bar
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
                            modifier = Modifier.size(28.dp)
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
                                        .padding(horizontal = 12.dp, vertical = 8.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .weight(1f)
                                            .clickable { currentRelPath = folderRel }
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
                                                text = if (isEnabled) "Allowed • Tap name to open subfolders" else "Tap name to open subfolders",
                                                fontSize = 12.sp,
                                                color = if (isEnabled) scheme.primary else scheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                fontFamily = JakartaFontFamily
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.width(8.dp))

                                    Switch(
                                        checked = isEnabled,
                                        onCheckedChange = { checked ->
                                            onToggleFolder(folderRel, checked)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                shape = RoundedCornerShape(50)
            ) {
                Text("Done", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
            }
        }
    )
}
