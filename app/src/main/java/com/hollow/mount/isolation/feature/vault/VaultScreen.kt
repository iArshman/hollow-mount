package com.hollow.mount.isolation.feature.vault

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.foundation.lazy.itemsIndexed
import com.hollow.mount.isolation.data.entity.VaultFileItem
import com.hollow.mount.isolation.ui.components.DecryptedPreviewDialog
import com.hollow.mount.isolation.ui.components.VercelScreenTopBar
import com.hollow.mount.isolation.ui.viewmodel.AppViewModelProvider
import com.hollow.mount.isolation.util.formatBytes
import com.hollow.mount.ui.m3e.LocalBottomDockClearance
import com.hollow.mount.ui.m3e.M3EButton
import com.hollow.mount.ui.m3e.M3EConnectedButtonGroup
import com.hollow.mount.ui.m3e.M3EExtendedFab
import com.hollow.mount.ui.m3e.M3EGroupPosition
import com.hollow.mount.ui.m3e.M3EGroupedCard
import com.hollow.mount.ui.m3e.M3ESearchBar
import com.hollow.mount.ui.m3e.M3ETonalIconButton
import com.hollow.mount.ui.m3e.m3eGroupPosition
import com.hollow.mount.ui.theme.JakartaFontFamily

private enum class VaultSortOrder(val label: String) {
    NEWEST("Newest first"),
    NAME_ASC("Name (A–Z)"),
    SIZE_DESC("Largest first")
}

@Composable
fun VaultScreen(
    viewModel: VaultViewModel = viewModel(factory = AppViewModelProvider.Factory),
    onBack: (() -> Unit)? = null
) {
    val scheme = MaterialTheme.colorScheme
    val dockClearance = LocalBottomDockClearance.current
    val vaultFiles by viewModel.vaultFiles.collectAsState()
    val totalBytes by viewModel.totalEncryptedBytes.collectAsState()
    val previewItem by viewModel.previewDecryptedText.collectAsState()
    val previewBitmap by viewModel.previewDecryptedBitmap.collectAsState()
    val operationProgress by viewModel.operationProgress.collectAsState()

    var selectedTypeFilter by remember { mutableStateOf("ALL") }
    var searchQuery by remember { mutableStateOf("") }
    var sortOrder by remember { mutableStateOf(VaultSortOrder.NEWEST) }
    var showSortMenu by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var pendingDeleteItems by remember { mutableStateOf<List<VaultFileItem>?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var exportTarget by remember { mutableStateOf<VaultFileItem?>(null) }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importFile(uri)
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val item = exportTarget
        if (uri != null && item != null) viewModel.exportFile(item, uri)
        exportTarget = null
    }

    val filteredFiles = remember(vaultFiles, selectedTypeFilter, searchQuery, sortOrder) {
        val typed = vaultFiles.filter { item ->
            val matchesType = when (selectedTypeFilter) {
                "IMAGES" -> item.mimeType.startsWith("image/") ||
                    item.relativePath.substringAfterLast('.', "").lowercase() in setOf("png", "jpg", "jpeg", "webp")
                "TEXT" -> item.mimeType.startsWith("text/") ||
                    item.relativePath.substringAfterLast('.', "").lowercase() in setOf("txt", "md", "json", "log", "csv")
                else -> true
            }
            val matchesQuery = searchQuery.isBlank() ||
                item.relativePath.substringAfterLast('/').contains(searchQuery.trim(), ignoreCase = true)
            matchesType && matchesQuery
        }
        when (sortOrder) {
            VaultSortOrder.NEWEST -> typed.sortedByDescending { it.lastModified }
            VaultSortOrder.NAME_ASC -> typed.sortedBy { it.relativePath.substringAfterLast('/').lowercase() }
            VaultSortOrder.SIZE_DESC -> typed.sortedByDescending { it.originalSizeBytes }
        }
    }

    val isUnlocked by viewModel.isUnlocked.collectAsState()
    val isPinSetup by viewModel.isPinSetup.collectAsState()
    var enteredPin by remember { mutableStateOf("") }
    var pinError by remember { mutableStateOf<String?>(null) }
    var confirmPin by remember { mutableStateOf("") }
    var isConfirmingPinStep by remember { mutableStateOf(false) }
    var showPinText by remember { mutableStateOf(false) }

    BackHandler(enabled = selectedIds.isNotEmpty() || onBack != null) {
        if (selectedIds.isNotEmpty()) {
            selectedIds = emptySet()
        } else {
            onBack?.invoke()
        }
    }

    if (!isUnlocked) {
        val submitPinAction: () -> Unit = {
            if (!isPinSetup) {
                if (!isConfirmingPinStep) {
                    if (enteredPin.length < 4) {
                        pinError = "PIN must be at least 4 characters."
                    } else {
                        isConfirmingPinStep = true
                    }
                } else {
                    if (confirmPin != enteredPin) {
                        pinError = "PINs do not match. Try again."
                        isConfirmingPinStep = false
                        confirmPin = ""
                    } else {
                        viewModel.setupNewPin(enteredPin)
                    }
                }
            } else {
                val success = viewModel.unlockWithPin(enteredPin)
                if (!success) {
                    val cooldown = viewModel.remainingCooldownSeconds()
                    pinError = if (cooldown > 0L) {
                        "Too many failed attempts. Wait ${cooldown}s before retrying."
                    } else {
                        "Incorrect PIN. Please try again."
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Card(
                colors = CardDefaults.cardColors(containerColor = scheme.surfaceContainerHigh),
                shape = RoundedCornerShape(28.dp),
                modifier = Modifier
                    .widthIn(max = 460.dp)
                    .fillMaxWidth()
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(24.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(scheme.primaryContainer)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = null,
                            tint = scheme.onPrimaryContainer,
                            modifier = Modifier.size(28.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Text(
                        text = if (!isPinSetup) {
                            if (!isConfirmingPinStep) "Set Safe Folder PIN" else "Confirm Your PIN"
                        } else {
                            "Safe Folder is Locked"
                        },
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = JakartaFontFamily,
                        color = scheme.onSurface
                    )

                    Spacer(modifier = Modifier.height(6.dp))

                    Text(
                        text = if (!isPinSetup) {
                            "Choose a PIN to lock your Safe Folder. You'll need this same PIN to unlock your files anytime."
                        } else {
                            "Enter your PIN to open Safe Folder."
                        },
                        fontSize = 13.5.sp,
                        color = scheme.onSurfaceVariant,
                        fontFamily = JakartaFontFamily,
                        lineHeight = 19.sp
                    )

                    Spacer(modifier = Modifier.height(20.dp))

                    OutlinedTextField(
                        value = if (!isPinSetup && isConfirmingPinStep) confirmPin else enteredPin,
                        onValueChange = { input ->
                            val sanitized = input.take(64)
                            pinError = null
                            if (!isPinSetup && isConfirmingPinStep) {
                                confirmPin = sanitized
                            } else {
                                enteredPin = sanitized
                            }
                        },
                        label = {
                            Text(
                                if (!isPinSetup && isConfirmingPinStep) "Confirm PIN / Password" else "Enter PIN / Password (4+ chars)",
                                fontFamily = JakartaFontFamily
                            )
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(onDone = { submitPinAction() }),
                        visualTransformation = if (showPinText) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPinText = !showPinText }) {
                                Icon(
                                    imageVector = if (showPinText) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showPinText) "Hide PIN" else "Show PIN",
                                    tint = if (showPinText) scheme.primary else scheme.onSurfaceVariant
                                )
                            }
                        },
                        isError = pinError != null,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    )

                    pinError?.let { err ->
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = err,
                            color = scheme.error,
                            fontSize = 12.5.sp,
                            fontFamily = JakartaFontFamily
                        )
                    }

                    Spacer(modifier = Modifier.height(20.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (onBack != null) {
                            M3EButton(
                                onClick = onBack,
                                containerColor = scheme.surface,
                                contentColor = scheme.onSurface,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Back", fontFamily = JakartaFontFamily, fontWeight = FontWeight.Medium)
                            }
                        }

                        M3EButton(
                            onClick = submitPinAction,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = if (!isPinSetup && !isConfirmingPinStep) "Next" else "Unlock",
                                fontFamily = JakartaFontFamily,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
        return
    }

    Box(
        contentAlignment = Alignment.TopCenter,
        modifier = Modifier
            .fillMaxSize()
            .testTag("vault_screen")
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxSize()
        ) {
            VercelScreenTopBar(
                title = "Safe Folder",
                subtitle = "${vaultFiles.size} locked items • ${formatBytes(totalBytes)}",
                onBack = onBack,
                actions = {
                    M3ETonalIconButton(
                        onClick = {
                            selectedIds = emptySet()
                            viewModel.lockVault()
                        },
                        icon = Icons.Default.Lock,
                        contentDescription = "Lock Safe Folder now",
                        size = 48.dp,
                        iconSize = 20.dp,
                        modifier = Modifier.testTag("btn_lock_safe_folder")
                    )
                }
            )
            Column(
                modifier = Modifier
                    .widthIn(max = 840.dp)
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = 16.dp)
            ) {
                operationProgress?.let { prog ->
                    Spacer(modifier = Modifier.height(6.dp))
                    Card(
                        colors = CardDefaults.cardColors(containerColor = scheme.secondaryContainer),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Securing file...",
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = scheme.onSecondaryContainer
                                )
                                Text(
                                    text = "${(prog * 100).toInt()}%",
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = scheme.primary
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            if (prog > 0f) {
                                LinearProgressIndicator(
                                    progress = { prog },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(4.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                )
                            } else {
                                LinearProgressIndicator(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(4.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                }

                Spacer(modifier = Modifier.height(6.dp))

                M3EConnectedButtonGroup(
                    items = listOf(
                        "ALL" to "All (${vaultFiles.size})",
                        "IMAGES" to "Photos",
                        "TEXT" to "Notes & Docs"
                    ),
                    selected = selectedTypeFilter,
                    onSelect = {
                        selectedTypeFilter = it
                        selectedIds = emptySet()
                    }
                )

                if (vaultFiles.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        M3ESearchBar(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = "Search Safe Folder...",
                            imeAction = ImeAction.Search,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("input_vault_search")
                        )
                        Box {
                            M3ETonalIconButton(
                                onClick = { showSortMenu = true },
                                icon = Icons.Default.Sort,
                                contentDescription = "Sort Safe Folder (${sortOrder.label})",
                                size = 48.dp,
                                iconSize = 20.dp,
                                modifier = Modifier.testTag("btn_vault_sort")
                            )
                            DropdownMenu(
                                expanded = showSortMenu,
                                onDismissRequest = { showSortMenu = false }
                            ) {
                                VaultSortOrder.entries.forEach { option ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = option.label,
                                                fontWeight = if (sortOrder == option) FontWeight.Bold else FontWeight.Normal,
                                                color = if (sortOrder == option) scheme.primary else scheme.onSurface,
                                                fontFamily = JakartaFontFamily
                                            )
                                        },
                                        onClick = {
                                            sortOrder = option
                                            showSortMenu = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                if (selectedIds.isNotEmpty()) {
                    val selectedItems = filteredFiles.filter { it.id in selectedIds }
                    Spacer(modifier = Modifier.height(8.dp))
                    Surface(
                        color = scheme.secondaryContainer,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { selectedIds = emptySet() },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = "Clear selection", tint = scheme.onSecondaryContainer)
                                }
                                Text(
                                    text = "${selectedItems.size} selected",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = scheme.onSecondaryContainer,
                                    fontFamily = JakartaFontFamily
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(
                                    onClick = {
                                        viewModel.decryptVaultFilesToWorkspace(selectedItems)
                                        selectedIds = emptySet()
                                    },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                ) {
                                    Text("Decrypt", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                                }
                                TextButton(
                                    onClick = { pendingDeleteItems = selectedItems },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                ) {
                                    Text("Delete", color = scheme.error, fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                if (filteredFiles.isEmpty()) {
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
                                    .size(64.dp)
                                    .clip(CircleShape)
                                    .background(scheme.surfaceContainerLow)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = null,
                                    tint = scheme.primary,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = if (searchQuery.isNotBlank()) "No matching locked items" else "Safe Folder is empty",
                                color = scheme.onSurface,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = JakartaFontFamily
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = if (searchQuery.isNotBlank()) {
                                    "Try clearing your search or switching file filters."
                                } else {
                                    "Keep private photos, documents, and notes locked away from other apps. Long-press any item to select multiple."
                                },
                                color = scheme.onSurfaceVariant,
                                fontSize = 14.sp,
                                fontFamily = JakartaFontFamily
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        contentPadding = PaddingValues(bottom = dockClearance + 76.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        itemsIndexed(filteredFiles, key = { _, item -> item.id }) { index, fileItem ->
                            val isSelected = fileItem.id in selectedIds
                            VaultFileCard(
                                fileItem = fileItem,
                                isSelected = isSelected,
                                selectionActive = selectedIds.isNotEmpty(),
                                position = m3eGroupPosition(index, filteredFiles.size),
                                onClick = {
                                    if (selectedIds.isNotEmpty()) {
                                        selectedIds = if (isSelected) selectedIds - fileItem.id else selectedIds + fileItem.id
                                    } else {
                                        viewModel.decryptAndPreviewFile(fileItem)
                                    }
                                },
                                onLongClick = {
                                    selectedIds = if (isSelected) selectedIds - fileItem.id else selectedIds + fileItem.id
                                },
                                onPreview = { viewModel.decryptAndPreviewFile(fileItem) },
                                onDecryptToWorkspace = { viewModel.decryptVaultFileToWorkspace(fileItem) },
                                onExport = {
                                    exportTarget = fileItem
                                    exportLauncher.launch(fileItem.relativePath.substringAfterLast('/'))
                                },
                                onDelete = { pendingDeleteItems = listOf(fileItem) },
                                modifier = Modifier.animateItem()
                            )
                        }
                    }
                }
            }
        }

        // Material 3 Expressive Floating Action Buttons
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = dockClearance + 12.dp)
        ) {
            M3ETonalIconButton(
                onClick = { showCreateDialog = true },
                icon = Icons.Default.NoteAdd,
                contentDescription = "New Note",
                size = 52.dp,
                iconSize = 22.dp,
                containerColor = scheme.secondaryContainer,
                contentColor = scheme.onSecondaryContainer,
                modifier = Modifier.testTag("fab_add_vault_file")
            )

            M3EExtendedFab(
                text = "Add File",
                icon = Icons.Default.Add,
                onClick = { importLauncher.launch(arrayOf("*/*")) },
                containerColor = scheme.primary,
                contentColor = scheme.onPrimary,
                modifier = Modifier.testTag("fab_import_vault_file")
            )
        }
    }

    pendingDeleteItems?.let { itemsToDelete ->
        val label = if (itemsToDelete.size == 1) {
            "\"${itemsToDelete.first().relativePath.substringAfterLast('/')}\""
        } else {
            "${itemsToDelete.size} selected items"
        }
        AlertDialog(
            onDismissRequest = { pendingDeleteItems = null },
            shape = RoundedCornerShape(24.dp),
            containerColor = scheme.surfaceContainerHigh,
            title = {
                Text("Delete Permanently?", fontWeight = FontWeight.Bold, fontSize = 18.sp, fontFamily = JakartaFontFamily)
            },
            text = {
                Text(
                    "Permanently delete $label? This cannot be undone.",
                    fontSize = 13.5.sp,
                    color = scheme.onSurfaceVariant,
                    fontFamily = JakartaFontFamily
                )
            },
            dismissButton = {
                TextButton(
                    onClick = { pendingDeleteItems = null },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Text("Cancel", fontFamily = JakartaFontFamily)
                }
            },
            confirmButton = {
                M3EButton(
                    onClick = {
                        viewModel.deleteVaultFiles(itemsToDelete)
                        selectedIds = selectedIds - itemsToDelete.map { it.id }.toSet()
                        pendingDeleteItems = null
                    },
                    containerColor = scheme.error,
                    contentColor = scheme.onError,
                    modifier = Modifier.testTag("btn_confirm_vault_delete")
                ) {
                    Text("Delete Forever", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                }
            }
        )
    }

    if (showCreateDialog) {
        CreateEncryptedNoteDialog(
            onDismiss = { showCreateDialog = false },
            onCreate = { fileName, content ->
                viewModel.addNote(fileName, content)
                showCreateDialog = false
            }
        )
    }

    previewItem?.let { (title, content) ->
        DecryptedPreviewDialog(
            title = title,
            content = content,
            onDismiss = { viewModel.clearPreview() }
        )
    }

    previewBitmap?.let { (title, bmp) ->
        AlertDialog(
            onDismissRequest = { viewModel.clearPreview() },
            shape = RoundedCornerShape(24.dp),
            containerColor = scheme.surfaceContainerHigh,
            title = {
                Text(
                    text = title.substringAfterLast('/'),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = JakartaFontFamily
                )
            },
            text = {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(scheme.surfaceContainerLow)
                ) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = title,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                M3EButton(onClick = { viewModel.clearPreview() }) {
                    Text("Close", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VaultFileCard(
    fileItem: VaultFileItem,
    isSelected: Boolean = false,
    selectionActive: Boolean = false,
    position: M3EGroupPosition = M3EGroupPosition.SINGLE,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    onPreview: () -> Unit,
    onDecryptToWorkspace: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    var showMenu by remember { mutableStateOf(false) }
    val ext = fileItem.relativePath.substringAfterLast('.', "").lowercase()
    val isImage = fileItem.mimeType.startsWith("image/") || ext in setOf("png", "jpg", "jpeg", "webp")
    val isText = fileItem.mimeType.startsWith("text/") || ext in setOf("txt", "md", "json", "log", "csv")

    val icon = when {
        isSelected -> Icons.Default.CheckCircle
        isImage -> Icons.Default.Image
        isText -> Icons.Default.Description
        else -> Icons.Default.Folder
    }

    val fileName = fileItem.relativePath.substringAfterLast('/')

    M3EGroupedCard(
        position = position,
        containerColor = if (isSelected) scheme.primaryContainer.copy(alpha = 0.45f) else scheme.surface,
        borderColor = if (isSelected) scheme.primary else null,
        modifier = modifier
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .testTag("vault_item_${fileItem.id}")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .defaultMinSize(minHeight = 64.dp)
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(if (isSelected) scheme.primary else scheme.primaryContainer)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (isSelected) scheme.onPrimary else scheme.onPrimaryContainer,
                    modifier = Modifier.size(20.dp)
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = fileName,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.5.sp,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontFamily = JakartaFontFamily
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${formatBytes(fileItem.originalSizeBytes)} • Locked",
                    fontSize = 13.sp,
                    color = scheme.onSurfaceVariant,
                    fontFamily = JakartaFontFamily
                )
            }

            if (!selectionActive) {
                IconButton(
                    onClick = onPreview,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("btn_preview_${fileItem.id}")
                ) {
                    Icon(
                        imageVector = Icons.Default.Visibility,
                        contentDescription = "View $fileName",
                        tint = scheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Box {
                    IconButton(
                        onClick = { showMenu = true },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "More options for $fileName",
                            tint = scheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = showMenu,
                        onDismissRequest = { showMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("View", fontFamily = JakartaFontFamily) },
                            leadingIcon = { Icon(Icons.Default.Visibility, contentDescription = null) },
                            onClick = {
                                showMenu = false
                                onPreview()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Move out of Safe Folder", fontFamily = JakartaFontFamily) },
                            leadingIcon = { Icon(Icons.Default.LockOpen, contentDescription = null) },
                            onClick = {
                                showMenu = false
                                onDecryptToWorkspace()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Save to phone", fontFamily = JakartaFontFamily) },
                            leadingIcon = { Icon(Icons.Default.Download, contentDescription = null) },
                            onClick = {
                                showMenu = false
                                onExport()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Delete", color = scheme.error, fontFamily = JakartaFontFamily) },
                            leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = scheme.error) },
                            onClick = {
                                showMenu = false
                                onDelete()
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun CreateEncryptedNoteDialog(
    onDismiss: () -> Unit,
    onCreate: (fileName: String, content: String) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var fileName by remember { mutableStateOf("Private_Note.txt") }
    var content by remember { mutableStateOf("") }
    var validationError by remember { mutableStateOf<String?>(null) }

    val submitNote: () -> Unit = {
        val cleanName = fileName.trim()
        when {
            cleanName.isEmpty() || '/' in cleanName || '\\' in cleanName -> {
                validationError = "Enter a valid file name without slashes."
            }
            content.isBlank() -> {
                validationError = "Write a note before saving."
            }
            else -> onCreate(cleanName, content)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = scheme.surfaceContainerHigh,
        title = {
            Text(
                text = "New Safe Folder Note",
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
                fontFamily = JakartaFontFamily,
                color = scheme.onSurface
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = fileName,
                    onValueChange = { fileName = it; validationError = null },
                    label = { Text("Title", fontFamily = JakartaFontFamily) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_vault_filename")
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it; validationError = null },
                    label = { Text("Note", fontFamily = JakartaFontFamily) },
                    placeholder = { Text("Write something private...") },
                    minLines = 4,
                    maxLines = 7,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submitNote() }),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_vault_content")
                )
                validationError?.let { err ->
                    Spacer(modifier = Modifier.height(6.dp))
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
            M3EButton(
                onClick = submitNote,
                modifier = Modifier.testTag("btn_confirm_encrypt")
            ) {
                Text("Save to Safe Folder", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            ) {
                Text("Cancel", color = scheme.onSurfaceVariant, fontFamily = JakartaFontFamily)
            }
        }
    )
}
