package com.hollow.mount.isolation.feature.vault

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import com.hollow.mount.ui.m3e.M3EButton
import com.hollow.mount.ui.m3e.M3EConnectedButtonGroup
import com.hollow.mount.ui.m3e.M3EExtendedFab
import com.hollow.mount.ui.m3e.M3EGroupPosition
import com.hollow.mount.ui.m3e.M3EGroupedCard
import com.hollow.mount.ui.m3e.M3ETonalIconButton
import com.hollow.mount.ui.m3e.m3eGroupPosition
import com.hollow.mount.ui.theme.JakartaFontFamily

@Composable
fun VaultScreen(
    viewModel: VaultViewModel = viewModel(factory = AppViewModelProvider.Factory),
    onBack: (() -> Unit)? = null
) {
    val scheme = MaterialTheme.colorScheme
    val vaultFiles by viewModel.vaultFiles.collectAsState()
    val totalBytes by viewModel.totalEncryptedBytes.collectAsState()
    val previewItem by viewModel.previewDecryptedText.collectAsState()
    val previewBitmap by viewModel.previewDecryptedBitmap.collectAsState()
    val operationProgress by viewModel.operationProgress.collectAsState()

    var selectedTypeFilter by remember { mutableStateOf("ALL") }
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

    val filteredFiles = vaultFiles.filter { item ->
        when (selectedTypeFilter) {
            "IMAGES" -> item.mimeType.startsWith("image/") ||
                item.relativePath.substringAfterLast('.', "").lowercase() in setOf("png", "jpg", "jpeg", "webp")
            "TEXT" -> item.mimeType.startsWith("text/") ||
                item.relativePath.substringAfterLast('.', "").lowercase() in setOf("txt", "md", "json", "log", "csv")
            else -> true
        }
    }

    val isUnlocked by viewModel.isUnlocked.collectAsState()
    val isPinSetup by viewModel.isPinSetup.collectAsState()
    var enteredPin by remember { mutableStateOf("") }
    var pinError by remember { mutableStateOf<String?>(null) }
    var confirmPin by remember { mutableStateOf("") }
    var isConfirmingPinStep by remember { mutableStateOf(false) }
    var showPinText by remember { mutableStateOf(false) }

    BackHandler(enabled = onBack != null) {
        onBack?.invoke()
    }

    if (!isUnlocked) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Card(
                colors = CardDefaults.cardColors(containerColor = scheme.surface),
                shape = RoundedCornerShape(28.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp)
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
                            "This PIN derives your AES-256 encryption key. Even if the app is reinstalled or data is cleared, your PIN recovers all your files."
                        } else {
                            "Enter your PIN to derive your key and access your private files."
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
                        visualTransformation = if (showPinText) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPinText = !showPinText }) {
                                Icon(
                                    imageVector = Icons.Default.Visibility,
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
                            fontSize = 12.sp,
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
                                containerColor = scheme.surfaceContainerHigh,
                                contentColor = scheme.onSurface,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Back", fontFamily = JakartaFontFamily, fontWeight = FontWeight.Medium)
                            }
                        }

                        M3EButton(
                            onClick = {
                                if (!isPinSetup) {
                                    if (!isConfirmingPinStep) {
                                        if (enteredPin.length < 4) {
                                            pinError = "PIN must be at least 4 digits."
                                            return@M3EButton
                                        }
                                        isConfirmingPinStep = true
                                    } else {
                                        if (confirmPin != enteredPin) {
                                            pinError = "PINs do not match. Try again."
                                            isConfirmingPinStep = false
                                            confirmPin = ""
                                            return@M3EButton
                                        }
                                        viewModel.setupNewPin(enteredPin)
                                    }
                                } else {
                                    val success = viewModel.unlockWithPin(enteredPin)
                                    if (!success) {
                                        val cooldown = viewModel.remainingCooldownSeconds()
                                        pinError = if (cooldown > 0L) {
                                            "Too many failed attempts. Wait ${cooldown}s before retrying."
                                        } else {
                                            "Incorrect PIN. Encryption key could not be derived."
                                        }
                                    }
                                }
                            },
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
        modifier = Modifier
            .fillMaxSize()
            .testTag("vault_screen")
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
        ) {
            VercelScreenTopBar(
                title = "Safe Folder",
                subtitle = "${vaultFiles.size} locked items • ${formatBytes(totalBytes)}",
                onBack = onBack
            )
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp)
            ) {

            // Real-time streaming encryption/decryption progress bar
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
                                text = "Processing AES-256 stream...",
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

            // Material 3 Expressive Connected Filter Group
            M3EConnectedButtonGroup(
                items = listOf(
                    "ALL" to "All (${vaultFiles.size})",
                    "IMAGES" to "Photos",
                    "TEXT" to "Notes & Docs"
                ),
                selected = selectedTypeFilter,
                onSelect = { selectedTypeFilter = it }
            )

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
                            text = "Safe Folder is empty",
                            color = scheme.onSurface,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = JakartaFontFamily
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Keep private photos, documents, and notes locked away from other apps.",
                            color = scheme.onSurfaceVariant,
                            fontSize = 14.sp,
                            fontFamily = JakartaFontFamily
                        )
                    }
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    contentPadding = PaddingValues(bottom = 152.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    itemsIndexed(filteredFiles, key = { _, item -> item.id }) { index, fileItem ->
                        VaultFileCard(
                            fileItem = fileItem,
                            position = m3eGroupPosition(index, filteredFiles.size),
                            onPreview = { viewModel.decryptAndPreviewFile(fileItem) },
                            onDecryptToWorkspace = { viewModel.decryptVaultFileToWorkspace(fileItem) },
                            onExport = {
                                exportTarget = fileItem
                                exportLauncher.launch(fileItem.relativePath.substringAfterLast('/'))
                            },
                            onDelete = { viewModel.deleteVaultFile(fileItem) },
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
                .padding(end = 16.dp, bottom = 88.dp)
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
            containerColor = scheme.surface,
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
                        .height(320.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(scheme.surfaceContainerLow)
                ) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = title,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.clearPreview() }) {
                    Text("Close", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                }
            }
        )
    }
}

@Composable
fun VaultFileCard(
    fileItem: VaultFileItem,
    position: M3EGroupPosition = M3EGroupPosition.SINGLE,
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
        isImage -> Icons.Default.Image
        isText -> Icons.Default.Description
        else -> Icons.Default.Folder
    }

    val fileName = fileItem.relativePath.substringAfterLast('/')

    M3EGroupedCard(
        position = position,
        onClick = onPreview,
        containerColor = scheme.surface,
        modifier = modifier.testTag("vault_item_${fileItem.id}")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(scheme.primaryContainer)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = scheme.onPrimaryContainer,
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

            IconButton(
                onClick = onPreview,
                modifier = Modifier.testTag("btn_preview_${fileItem.id}")
            ) {
                Icon(
                    imageVector = Icons.Default.Visibility,
                    contentDescription = "View",
                    tint = scheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }

            Box {
                IconButton(onClick = { showMenu = true }) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "More options",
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

@Composable
fun CreateEncryptedNoteDialog(
    onDismiss: () -> Unit,
    onCreate: (fileName: String, content: String) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var fileName by remember { mutableStateOf("Private_Note.txt") }
    var content by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = scheme.surface,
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
                    onValueChange = { fileName = it },
                    label = { Text("Title", fontFamily = JakartaFontFamily) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_vault_filename")
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text("Note", fontFamily = JakartaFontFamily) },
                    placeholder = { Text("Write something private...") },
                    minLines = 4,
                    maxLines = 7,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_vault_content")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (fileName.isNotBlank() && content.isNotBlank()) {
                        onCreate(fileName.trim(), content)
                    }
                },
                shape = RoundedCornerShape(50),
                modifier = Modifier.testTag("btn_confirm_encrypt")
            ) {
                Text("Save to Safe Folder", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = scheme.onSurfaceVariant, fontFamily = JakartaFontFamily)
            }
        }
    )
}
