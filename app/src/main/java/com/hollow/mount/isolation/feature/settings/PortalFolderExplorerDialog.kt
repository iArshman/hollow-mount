package com.hollow.mount.isolation.feature.settings

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.Gravity
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.hollow.mount.isolation.model.SettingsStore
import com.hollow.mount.isolation.mount.PortalExplorerFolder
import com.hollow.mount.isolation.mount.PortalFolderManager
import com.hollow.mount.isolation.ui.components.VercelSearchBar
import com.hollow.mount.ui.m3e.M3EButton
import com.hollow.mount.ui.m3e.M3EGroupedCard
import com.hollow.mount.ui.m3e.M3ESkeletonList
import com.hollow.mount.ui.m3e.M3ETonalIconButton
import com.hollow.mount.ui.m3e.m3eGroupPosition
import com.hollow.mount.ui.theme.JakartaFontFamily
import com.hollow.mount.ui.theme.JetBrainsMonoFontFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Full-screen Material 3 Expressive Phone Storage Explorer for choosing or creating
 * a Storage Portal folder inside `/storage/emulated/0`.
 *
 * Replaces manual path typing with visual browsing, breadcrumbs, search, quick-jump chips,
 * 1-tap folder selection, and in-place folder creation.
 */
@Composable
fun PortalFolderExplorerDialog(
    initialRelativePath: String,
    activePortalPath: String,
    onDismiss: () -> Unit,
    onSelectFolder: (String) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()

    // Start at the parent directory of the current portal path so the user immediately sees
    // the active Portal folder in context (or root if top-level like "Hollow_Portal").
    val startParent = remember(initialRelativePath) {
        val clean = PortalFolderManager.normalizeBrowseParentPath(initialRelativePath)
        val slash = clean.lastIndexOf('/')
        if (slash > 0) clean.substring(0, slash) else ""
    }

    var currentRel by remember { mutableStateOf(startParent) }
    var searchQuery by remember { mutableStateOf("") }
    var folders by remember { mutableStateOf<List<PortalExplorerFolder>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var refreshNonce by remember { mutableIntStateOf(0) }
    var statusNotice by remember { mutableStateOf<String?>(null) }

    var showCreateDialog by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var createError by remember { mutableStateOf<String?>(null) }
    var isCreating by remember { mutableStateOf(false) }

    LaunchedEffect(currentRel, refreshNonce, activePortalPath) {
        isLoading = true
        folders = withContext(Dispatchers.IO) {
            PortalFolderManager.listPhoneStorageFoldersBlocking(
                relativeParent = currentRel,
                activePortalRel = activePortalPath
            )
        }
        isLoading = false
    }

    val filteredFolders = remember(folders, searchQuery) {
        if (searchQuery.isBlank()) folders
        else folders.filter { it.name.contains(searchQuery.trim(), ignoreCase = true) }
    }

    val breadcrumbs = remember(currentRel) {
        val list = mutableListOf("" to "Phone Storage")
        if (currentRel.isNotEmpty()) {
            var acc = ""
            for (seg in currentRel.split('/').filter { it.isNotBlank() }) {
                acc = if (acc.isEmpty()) seg else "$acc/$seg"
                list.add(acc to seg)
            }
        }
        list
    }

    fun navigateUpOrDismiss() {
        if (currentRel.isEmpty()) {
            onDismiss()
        } else {
            val slash = currentRel.lastIndexOf('/')
            currentRel = if (slash > 0) currentRel.substring(0, slash) else ""
            searchQuery = ""
        }
    }

    // Capture real Activity-level system bar insets BEFORE entering Dialog { ... },
    // because Compose Dialog windows on Android 14-16 (targetSdk 36) can misreport
    // navigationBars insets as 0.dp when decorFitsSystemWindows = false.
    val activitySystemBars = WindowInsets.systemBars.asPaddingValues()
    val activityStatusTop = activitySystemBars.calculateTopPadding()
    val activityNavBottom = activitySystemBars.calculateBottomPadding()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        val dialogView = LocalView.current
        SideEffect {
            (dialogView.parent as? DialogWindowProvider)?.window?.let { dialogWindow ->
                dialogWindow.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                dialogWindow.setLayout(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT
                )
                dialogWindow.setGravity(Gravity.FILL)
                dialogWindow.setDimAmount(0f)
                dialogWindow.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    dialogWindow.attributes = dialogWindow.attributes.apply {
                        layoutInDisplayCutoutMode =
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    }
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    dialogWindow.attributes = dialogWindow.attributes.apply {
                        layoutInDisplayCutoutMode =
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                }
                WindowCompat.setDecorFitsSystemWindows(dialogWindow, false)
            }
        }

        val dialogSystemBars = WindowInsets.systemBars.asPaddingValues()
        val safeTopPadding = maxOf(dialogSystemBars.calculateTopPadding(), activityStatusTop)
        val safeBottomPadding = maxOf(dialogSystemBars.calculateBottomPadding(), activityNavBottom, 24.dp) + 16.dp

        BackHandler {
            navigateUpOrDismiss()
        }

        Surface(
            color = scheme.background,
            modifier = Modifier
                .fillMaxSize()
                .testTag("portal_folder_explorer_dialog")
        ) {
            Box(
                contentAlignment = Alignment.TopCenter,
                modifier = Modifier.fillMaxSize()
            ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 840.dp)
                    .padding(top = safeTopPadding)
            ) {
                // 1. Top App Bar
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    M3ETonalIconButton(
                        icon = if (currentRel.isEmpty()) Icons.Default.Close else Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = if (currentRel.isEmpty()) "Close folder explorer" else "Go up one folder",
                        onClick = { navigateUpOrDismiss() },
                        modifier = Modifier.testTag("btn_portal_explorer_back")
                    )

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Choose Portal Folder",
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                            fontFamily = JakartaFontFamily,
                            color = scheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (currentRel.isEmpty()) "/storage/emulated/0" else "/storage/emulated/0/$currentRel",
                            fontSize = 11.5.sp,
                            fontFamily = JetBrainsMonoFontFamily,
                            color = scheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    M3ETonalIconButton(
                        icon = Icons.Default.CreateNewFolder,
                        contentDescription = "Create new folder",
                        containerColor = scheme.primaryContainer,
                        contentColor = scheme.onPrimaryContainer,
                        onClick = {
                            newFolderName = ""
                            createError = null
                            showCreateDialog = true
                        },
                        modifier = Modifier.testTag("btn_portal_explorer_new_folder_top")
                    )

                    M3ETonalIconButton(
                        icon = Icons.Default.Refresh,
                        contentDescription = "Refresh folders",
                        onClick = { refreshNonce++ },
                        modifier = Modifier.testTag("btn_portal_explorer_refresh")
                    )
                }

                // 2. Interactive Breadcrumb Bar
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    itemsIndexed(breadcrumbs) { idx, (relPath, label) ->
                        val isLast = idx == breadcrumbs.lastIndex
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                color = if (isLast) scheme.primaryContainer else scheme.surfaceContainerHigh,
                                shape = RoundedCornerShape(50),
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .clip(RoundedCornerShape(50))
                                    .clickable {
                                        currentRel = relPath
                                        searchQuery = ""
                                    }
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    if (idx == 0) {
                                        Icon(
                                            imageVector = Icons.Default.PhoneAndroid,
                                            contentDescription = null,
                                            tint = if (isLast) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(modifier = Modifier.width(5.dp))
                                    }
                                    Text(
                                        text = label,
                                        fontSize = 12.5.sp,
                                        fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Medium,
                                        fontFamily = JakartaFontFamily,
                                        color = if (isLast) scheme.onPrimaryContainer else scheme.onSurfaceVariant
                                    )
                                }
                            }
                            if (!isLast) {
                                Icon(
                                    imageVector = Icons.Default.ChevronRight,
                                    contentDescription = null,
                                    tint = scheme.onSurfaceVariant.copy(alpha = 0.6f),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // 3. Search Bar
                Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                    VercelSearchBar(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = "Filter folders here..."
                    )
                }

                // 4. Quick-Jump Presets at root
                AnimatedVisibility(visible = currentRel.isEmpty() && searchQuery.isBlank()) {
                    val quickDirs = remember(folders) {
                        val existingNames = folders.map { it.name }.toSet()
                        val defaults = listOf(SettingsStore.DEFAULT_PORTAL_REL_PATH, "Download", "Documents", "Pictures")
                        defaults.filter { it == SettingsStore.DEFAULT_PORTAL_REL_PATH || it in existingNames }
                    }
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(quickDirs, key = { it }) { quickName ->
                            val isActive = quickName.equals(activePortalPath, ignoreCase = true)
                            Surface(
                                color = if (isActive) scheme.secondaryContainer else scheme.surfaceContainerLow,
                                border = BorderStroke(
                                    width = 1.dp,
                                    color = if (isActive) scheme.primary.copy(alpha = 0.45f) else scheme.outlineVariant.copy(alpha = 0.45f)
                                ),
                                shape = RoundedCornerShape(50),
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .clip(RoundedCornerShape(50))
                                    .clickable {
                                        if (quickName == SettingsStore.DEFAULT_PORTAL_REL_PATH &&
                                            folders.none { it.name.equals(quickName, ignoreCase = true) }
                                        ) {
                                            scope.launch {
                                                val created = withContext(Dispatchers.IO) {
                                                    PortalFolderManager.createPhoneStorageFolderBlocking("", quickName)
                                                }
                                                if (created.success) {
                                                    currentRel = created.message
                                                    refreshNonce++
                                                } else {
                                                    statusNotice = created.message
                                                }
                                            }
                                        } else {
                                            currentRel = quickName
                                        }
                                    }
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isActive) Icons.Default.Shield else Icons.Default.Folder,
                                        contentDescription = null,
                                        tint = if (isActive) scheme.primary else scheme.onSurfaceVariant,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = quickName,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        fontFamily = JakartaFontFamily,
                                        color = scheme.onSurface
                                    )
                                }
                            }
                        }
                    }
                }

                statusNotice?.let { notice ->
                    Surface(
                        color = scheme.secondaryContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = notice,
                                fontSize = 12.5.sp,
                                fontFamily = JakartaFontFamily,
                                color = scheme.onSecondaryContainer,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = { statusNotice = null },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            ) {
                                Text("OK", fontFamily = JakartaFontFamily, fontSize = 12.5.sp)
                            }
                        }
                    }
                }

                // 5. Folder List Area
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    when {
                        isLoading -> {
                            M3ESkeletonList(
                                count = 6,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                            )
                        }

                        filteredFolders.isEmpty() -> {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 28.dp)
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(64.dp)
                                        .clip(CircleShape)
                                        .background(scheme.surfaceContainerHigh)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Folder,
                                        contentDescription = null,
                                        tint = scheme.primary,
                                        modifier = Modifier.size(30.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.height(14.dp))
                                Text(
                                    text = if (searchQuery.isNotBlank()) {
                                        "No matching folders"
                                    } else if (currentRel.isEmpty()) {
                                        "No folders found yet"
                                    } else {
                                        "No subfolders inside '${currentRel.substringAfterLast('/')}'"
                                    },
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp,
                                    fontFamily = JakartaFontFamily,
                                    color = scheme.onSurface
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = if (currentRel.isEmpty()) {
                                        "Tap New Folder to create a dedicated Storage Portal folder in Phone Storage."
                                    } else {
                                        "Tap \"Use This Folder\" below to set this location as your Storage Portal, or create a subfolder inside it."
                                    },
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp,
                                    fontFamily = JakartaFontFamily,
                                    color = scheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.height(16.dp))
                                M3EButton(
                                    onClick = {
                                        newFolderName = ""
                                        createError = null
                                        showCreateDialog = true
                                    },
                                    containerColor = scheme.primaryContainer,
                                    contentColor = scheme.onPrimaryContainer
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.CreateNewFolder,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Create New Folder",
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.5.sp,
                                        fontFamily = JakartaFontFamily
                                    )
                                }
                            }
                        }

                        else -> {
                            LazyColumn(
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                                modifier = Modifier.fillMaxSize()
                            ) {
                                itemsIndexed(
                                    items = filteredFolders,
                                    key = { _, item -> item.relativePath }
                                ) { index, folder ->
                                    PortalExplorerFolderRow(
                                        folder = folder,
                                        position = m3eGroupPosition(index, filteredFolders.size),
                                        onOpenFolder = {
                                            currentRel = folder.relativePath
                                            searchQuery = ""
                                        },
                                        onSelectDirect = {
                                            onSelectFolder(folder.relativePath)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                // 6. Pinned Bottom Action Bar (Edge-to-Edge Safe for Gesture & 3-Button Navbars)
                Surface(
                    color = scheme.surfaceContainerLow,
                    tonalElevation = 4.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                start = 16.dp,
                                end = 16.dp,
                                top = 12.dp,
                                bottom = safeBottomPadding
                            )
                    ) {
                        HorizontalDivider(
                            color = scheme.outlineVariant.copy(alpha = 0.35f),
                            modifier = Modifier.padding(bottom = 10.dp)
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (currentRel.isEmpty()) "Select or create a folder" else "Selected destination",
                                    fontSize = 11.5.sp,
                                    color = scheme.onSurfaceVariant,
                                    fontFamily = JakartaFontFamily
                                )
                                Text(
                                    text = if (currentRel.isEmpty()) {
                                        "Tap a folder to open, tap Set to pick, or create a new one"
                                    } else {
                                        "/storage/emulated/0/$currentRel"
                                    },
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = if (currentRel.isEmpty()) JakartaFontFamily else JetBrainsMonoFontFamily,
                                    color = if (currentRel.isEmpty()) scheme.onSurfaceVariant else scheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        if (currentRel.isEmpty()) {
                            M3EButton(
                                onClick = {
                                    newFolderName = ""
                                    createError = null
                                    showCreateDialog = true
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("btn_portal_explorer_new_folder_bottom")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CreateNewFolder,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Create New Folder",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = JakartaFontFamily
                                )
                            }
                        } else {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                M3EButton(
                                    onClick = {
                                        newFolderName = ""
                                        createError = null
                                        showCreateDialog = true
                                    },
                                    containerColor = scheme.surfaceContainerHighest,
                                    contentColor = scheme.onSurface,
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("btn_portal_explorer_new_folder_bottom")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.CreateNewFolder,
                                        contentDescription = null,
                                        modifier = Modifier.size(17.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "New Folder",
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        fontFamily = JakartaFontFamily
                                    )
                                }

                                M3EButton(
                                    onClick = {
                                        onSelectFolder(currentRel)
                                    },
                                    modifier = Modifier
                                        .weight(1.25f)
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("btn_portal_explorer_use_this")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(17.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Use This Folder",
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        fontFamily = JakartaFontFamily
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

    // In-place Create New Folder Dialog
    if (showCreateDialog) {
        val previewPath = remember(currentRel, newFolderName) {
            val trimmed = newFolderName.trim()
            val base = if (currentRel.isEmpty()) "/storage/emulated/0" else "/storage/emulated/0/$currentRel"
            if (trimmed.isEmpty()) "$base/..." else "$base/$trimmed"
        }

        val submitCreateAndSet: () -> Unit = {
            val err = PortalFolderManager.validateNewFolderName(currentRel, newFolderName)
            if (err != null) {
                createError = err
            } else {
                isCreating = true
                scope.launch {
                    val res = withContext(Dispatchers.IO) {
                        PortalFolderManager.createPhoneStorageFolderBlocking(currentRel, newFolderName)
                    }
                    isCreating = false
                    if (res.success) {
                        showCreateDialog = false
                        onSelectFolder(res.message)
                    } else {
                        createError = res.message
                    }
                }
            }
        }

        AlertDialog(
            onDismissRequest = { if (!isCreating) showCreateDialog = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = scheme.surfaceContainerHigh,
            icon = {
                Icon(
                    imageVector = Icons.Default.CreateNewFolder,
                    contentDescription = null,
                    tint = scheme.primary
                )
            },
            title = {
                Text(
                    text = "Create Portal Folder",
                    fontWeight = FontWeight.Bold,
                    fontFamily = JakartaFontFamily
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Create a new folder inside Phone Storage. You can either open it or set it directly as your Storage Portal.",
                        fontSize = 13.sp,
                        fontFamily = JakartaFontFamily,
                        color = scheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = newFolderName,
                        onValueChange = {
                            newFolderName = it
                            createError = null
                        },
                        label = { Text("Folder name", fontFamily = JakartaFontFamily) },
                        placeholder = { Text("e.g. Hollow_Portal", fontFamily = JakartaFontFamily) },
                        singleLine = true,
                        isError = createError != null,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { if (!isCreating) submitCreateAndSet() }),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("input_portal_create_folder_name")
                    )
                    Text(
                        text = previewPath,
                        fontSize = 11.5.sp,
                        fontFamily = JetBrainsMonoFontFamily,
                        color = scheme.primary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    createError?.let { err ->
                        Text(
                            text = err,
                            fontSize = 12.sp,
                            color = scheme.error,
                            fontFamily = JakartaFontFamily
                        )
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(
                        enabled = !isCreating,
                        onClick = {
                            val err = PortalFolderManager.validateNewFolderName(currentRel, newFolderName)
                            if (err != null) {
                                createError = err
                                return@TextButton
                            }
                            isCreating = true
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    PortalFolderManager.createPhoneStorageFolderBlocking(currentRel, newFolderName)
                                }
                                isCreating = false
                                if (res.success) {
                                    showCreateDialog = false
                                    currentRel = res.message
                                    refreshNonce++
                                } else {
                                    createError = res.message
                                }
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("btn_portal_create_and_open")
                    ) {
                        Text("Create & Open", fontFamily = JakartaFontFamily, fontWeight = FontWeight.Medium)
                    }

                    M3EButton(
                        enabled = !isCreating,
                        onClick = submitCreateAndSet,
                        modifier = Modifier.testTag("btn_portal_create_and_set")
                    ) {
                        Text("Create & Set", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                    }
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isCreating,
                    onClick = { showCreateDialog = false },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Text("Cancel", fontFamily = JakartaFontFamily)
                }
            }
        )
    }
}

@Composable
private fun PortalExplorerFolderRow(
    folder: PortalExplorerFolder,
    position: com.hollow.mount.ui.m3e.M3EGroupPosition,
    onOpenFolder: () -> Unit,
    onSelectDirect: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    M3EGroupedCard(
        position = position,
        onClick = onOpenFolder,
        containerColor = if (folder.isCurrentPortal) {
            scheme.primaryContainer.copy(alpha = 0.28f)
        } else {
            scheme.surface
        },
        borderColor = if (folder.isCurrentPortal) {
            scheme.primary.copy(alpha = 0.45f)
        } else {
            scheme.outlineVariant.copy(alpha = 0.25f)
        },
        modifier = Modifier.testTag("portal_explorer_folder_${folder.name}")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 62.dp)
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(
                        if (folder.isCurrentPortal) scheme.primaryContainer else scheme.surfaceContainerHigh
                    )
            ) {
                Icon(
                    imageVector = if (folder.isCurrentPortal) Icons.Default.Shield else Icons.Default.Folder,
                    contentDescription = folder.name,
                    tint = if (folder.isCurrentPortal) scheme.primary else scheme.onSurfaceVariant,
                    modifier = Modifier.size(21.dp)
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = folder.name,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    fontFamily = JakartaFontFamily,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = when {
                        folder.isCurrentPortal -> "Current Storage Portal • Tap to browse"
                        folder.totalItemCount > 0 -> {
                            val itemLabel = if (folder.totalItemCount == 1) "1 item" else "${folder.totalItemCount} items"
                            if (folder.childFolderCount > 0) {
                                val subLabel = if (folder.childFolderCount == 1) "1 folder" else "${folder.childFolderCount} folders"
                                "$itemLabel ($subLabel) • Tap to open"
                            } else {
                                "$itemLabel • Tap to open"
                            }
                        }
                        folder.totalItemCount == 0 -> "Empty folder • Tap to open"
                        folder.childFolderCount > 0 -> {
                            val label = if (folder.childFolderCount == 1) "1 subfolder" else "${folder.childFolderCount} subfolders"
                            "$label • Tap to open"
                        }
                        else -> "Tap to open"
                    },
                    fontSize = 12.sp,
                    fontFamily = JakartaFontFamily,
                    color = if (folder.isCurrentPortal) scheme.primary else scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            // 1-tap Set pill button (48dp min accessible touch target)
            Surface(
                color = if (folder.isCurrentPortal) scheme.primary else scheme.secondaryContainer,
                shape = RoundedCornerShape(50),
                modifier = Modifier
                    .defaultMinSize(minWidth = 56.dp, minHeight = 48.dp)
                    .clip(RoundedCornerShape(50))
                    .clickable(onClick = onSelectDirect)
                    .testTag("btn_portal_explorer_select_${folder.name}")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    if (folder.isCurrentPortal) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = "Selected Portal folder",
                            tint = scheme.onPrimary,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                    }
                    Text(
                        text = if (folder.isCurrentPortal) "Active" else "Set",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = JakartaFontFamily,
                        color = if (folder.isCurrentPortal) scheme.onPrimary else scheme.onSecondaryContainer
                    )
                }
            }
        }
    }
}
