package com.hollow.mount.isolation.feature.settings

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
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hollow.mount.isolation.model.AppSettings
import com.hollow.mount.isolation.model.EncryptedVaultUnlockMode
import com.hollow.mount.isolation.mount.EncryptedVaultManager
import com.hollow.mount.isolation.mount.EncryptedVaultState
import com.hollow.mount.ui.m3e.M3EButton
import com.hollow.mount.ui.m3e.M3EGroupPosition
import com.hollow.mount.ui.m3e.M3EGroupedCard
import com.hollow.mount.ui.m3e.M3ELoadingIndicator
import com.hollow.mount.ui.m3e.M3ESectionHeader
import com.hollow.mount.ui.m3e.M3ETonalIconButton
import com.hollow.mount.ui.theme.JakartaFontFamily
import java.util.Locale

private fun formatCompactBytes(bytes: Long): String {
    return when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        else -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    }
}

@Composable
fun EncryptedVaultManagementCards(
    settings: AppSettings,
    vaultState: EncryptedVaultState,
    viewModel: SettingsViewModel
) {
    val scheme = MaterialTheme.colorScheme
    var showCreateDialog by remember { mutableStateOf(false) }
    var showUnlockDialog by remember { mutableStateOf(false) }
    var showRotateDialog by remember { mutableStateOf(false) }
    var showDisableDialog by remember { mutableStateOf(false) }
    var showHowItWorks by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.refreshEncryptedVaultState()
    }

    // 1. Live Status & Primary Lock/Unlock Hero Card
    M3EGroupedCard(
        position = M3EGroupPosition.SINGLE,
        outerRadius = 24.dp,
        containerColor = scheme.surface,
        borderColor = when {
            vaultState.isMounted -> scheme.primary.copy(alpha = 0.55f)
            vaultState.isEnabledInSettings -> scheme.tertiary.copy(alpha = 0.55f)
            else -> scheme.outlineVariant.copy(alpha = 0.5f)
        },
        modifier = Modifier.testTag("card_encrypted_vault_status")
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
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
                                if (vaultState.isMounted) scheme.primaryContainer
                                else scheme.surfaceVariant
                            )
                    ) {
                        Icon(
                            imageVector = if (vaultState.isMounted) Icons.Default.Shield else Icons.Default.Lock,
                            contentDescription = "Drive encryption status",
                            tint = if (vaultState.isMounted) scheme.primary else scheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when {
                                !vaultState.hasValidVault -> "Drive Lock Off"
                                vaultState.isMounted -> "Drive Unlocked"
                                vaultState.isRecoveryAvailable -> "Encrypted Drive Found"
                                vaultState.requiresRebootPin -> "Restart Lock Active"
                                else -> "Drive Locked"
                            },
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.5.sp,
                            fontFamily = JakartaFontFamily,
                            color = scheme.onSurface
                        )
                        Text(
                            text = when {
                                !vaultState.hasValidVault -> "Private app files are not password-locked yet"
                                vaultState.isMounted -> "Your isolated apps and files are accessible"
                                vaultState.isRecoveryAvailable -> "Enter your password to restore your files"
                                vaultState.requiresRebootPin -> "Enter your password once after phone restart"
                                else -> "Locked safely — unreadable until unlocked"
                            },
                            fontSize = 13.sp,
                            fontFamily = JakartaFontFamily,
                            color = scheme.onSurfaceVariant
                        )
                    }
                }

                if (vaultState.isBusy) {
                    M3ELoadingIndicator(
                        size = 34.dp,
                        contained = true
                    )
                }
            }

            if (vaultState.hasValidVault) {
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    MetricPill(
                        label = "Protection",
                        value = "AES-256",
                        modifier = Modifier.weight(1f)
                    )
                    MetricPill(
                        label = if (vaultState.isMounted) "Used Space" else "Locked Size",
                        value = if (vaultState.isMounted) {
                            "${formatCompactBytes(vaultState.vaultFilesUsedBytes)} / ${vaultState.logicalCeilingGb} GB"
                        } else {
                            "${formatCompactBytes(vaultState.physicalUsedBytes)} / ${vaultState.logicalCeilingGb} GB"
                        },
                        modifier = Modifier.weight(1.4f)
                    )
                }
            }

            if (vaultState.lastError != null) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = vaultState.lastError,
                    fontSize = 11.5.sp,
                    color = scheme.error,
                    fontFamily = JakartaFontFamily
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            when {
                !vaultState.hasValidVault -> {
                    M3EButton(
                        onClick = { showCreateDialog = true },
                        enabled = !vaultState.isBusy,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("btn_enable_dmcrypt_vault")
                    ) {
                        Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Turn On Drive Encryption",
                            fontFamily = JakartaFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp
                        )
                    }
                }

                vaultState.isMounted -> {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        M3EButton(
                            onClick = { viewModel.lockEncryptedContainer(requirePinNextUnlock = false) },
                            enabled = !vaultState.isBusy,
                            containerColor = scheme.errorContainer,
                            contentColor = scheme.onErrorContainer,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("btn_lock_vault_now")
                        ) {
                            Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Lock", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        }
                        M3EButton(
                            onClick = { viewModel.lockEncryptedContainer(requirePinNextUnlock = true) },
                            enabled = !vaultState.isBusy,
                            containerColor = scheme.surfaceContainerHigh,
                            contentColor = scheme.onSurface,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("btn_lock_vault_require_pin")
                        ) {
                            Text("Lock + Ask PIN", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        }
                    }
                }

                else -> {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        M3EButton(
                            onClick = {
                                if (vaultState.requiresRebootPin || vaultState.isRecoveryAvailable ||
                                    vaultState.unlockMode == EncryptedVaultUnlockMode.MANUAL_PIN_SESSION
                                ) {
                                    showUnlockDialog = true
                                } else {
                                    viewModel.unlockEncryptedContainerQuick(onNeedsPassphrase = { showUnlockDialog = true })
                                }
                            },
                            enabled = !vaultState.isBusy,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("btn_unlock_vault_now")
                        ) {
                            Icon(Icons.Default.Shield, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (vaultState.isRecoveryAvailable) "Restore Drive"
                                else if (vaultState.requiresRebootPin) "Unlock with PIN"
                                else "Unlock Drive",
                                fontFamily = JakartaFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp
                            )
                        }
                        M3ETonalIconButton(
                            onClick = { if (!vaultState.isBusy) viewModel.refreshEncryptedVaultState() },
                            icon = Icons.Default.Refresh,
                            contentDescription = "Refresh status",
                            size = 48.dp,
                            iconSize = 18.dp
                        )
                    }
                }
            }
        }
    }

    Spacer(modifier = Modifier.height(12.dp))

    // 2. Unlock Mode Selector
    M3EGroupedCard(
        position = M3EGroupPosition.SINGLE,
        outerRadius = 24.dp,
        containerColor = scheme.surface
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            M3ESectionHeader(title = "How It Unlocks")
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Your password is always required once after restarting your phone.",
                fontSize = 12.5.sp,
                color = scheme.onSurfaceVariant,
                fontFamily = JakartaFontFamily,
                modifier = Modifier.padding(top = 2.dp, bottom = 10.dp)
            )

            EncryptedVaultUnlockMode.entries.forEachIndexed { idx, mode ->
                val selected = settings.encryptedContainerUnlockMode == mode
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 56.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            if (selected) scheme.primary.copy(alpha = 0.14f)
                            else scheme.surfaceVariant.copy(alpha = 0.3f)
                        )
                        .semantics {
                            this.role = Role.RadioButton
                            this.selected = selected
                        }
                        .clickable { viewModel.setEncryptedContainerUnlockMode(mode) }
                        .padding(horizontal = 10.dp, vertical = 10.dp)
                        .testTag("radio_unlock_mode_${mode.name.lowercase()}")
                ) {
                    RadioButton(
                        selected = selected,
                        onClick = null
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = mode.title,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.5.sp,
                            fontFamily = JakartaFontFamily,
                            color = scheme.onSurface
                        )
                        Text(
                            text = mode.subtitle,
                            fontSize = 12.5.sp,
                            fontFamily = JakartaFontFamily,
                            color = if (selected) scheme.onSurface.copy(alpha = 0.85f) else scheme.onSurfaceVariant
                        )
                    }
                }
                if (idx == 0) Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }

    Spacer(modifier = Modifier.height(12.dp))

    // 3. Collapsible Plain-English Overview Card
    M3EGroupedCard(
        position = M3EGroupPosition.SINGLE,
        outerRadius = 24.dp,
        containerColor = scheme.surface
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { showHowItWorks = !showHowItWorks }
                    .defaultMinSize(minHeight = 48.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "How Drive Encryption Works",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurface,
                        fontFamily = JakartaFontFamily
                    )
                    Text(
                        text = if (showHowItWorks) "Tap to hide details" else "Tap to read what gets protected",
                        fontSize = 12.5.sp,
                        color = scheme.onSurfaceVariant,
                        fontFamily = JakartaFontFamily
                    )
                }
                Icon(
                    imageVector = if (showHowItWorks) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = if (showHowItWorks) "Collapse" else "Expand",
                    tint = scheme.onSurfaceVariant
                )
            }

            AnimatedVisibility(visible = showHowItWorks) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 10.dp)
                ) {
                    SecurityBullet("All isolated app files and your Shared Phone Folder live inside one encrypted drive (up to 32 GB).")
                    SecurityBullet("When locked, files are completely unreadable and automatically seal on phone restarts.")
                    SecurityBullet("Keep your recovery password safe — you can restore your drive even after reinstalling the app.")
                }
            }
        }
    }

    if (vaultState.hasValidVault) {
        Spacer(modifier = Modifier.height(12.dp))
        M3EGroupedCard(
            position = M3EGroupPosition.SINGLE,
            outerRadius = 24.dp,
            containerColor = scheme.surface
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                M3ESectionHeader(title = "Manage Drive")
                Spacer(modifier = Modifier.height(12.dp))
                M3EButton(
                    onClick = { showRotateDialog = true },
                    enabled = !vaultState.isBusy,
                    containerColor = scheme.surfaceContainerHigh,
                    contentColor = scheme.onSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("btn_change_recovery_passphrase")
                ) {
                    Text("Change Drive Password", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                }
                Spacer(modifier = Modifier.height(8.dp))
                M3EButton(
                    onClick = { showDisableDialog = true },
                    enabled = !vaultState.isBusy,
                    containerColor = scheme.errorContainer,
                    contentColor = scheme.onErrorContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("btn_disable_encrypted_container")
                ) {
                    Text("Turn Off & Move Files Back", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                }
            }
        }
    }

    // ---- Dialogs ----

    if (showCreateDialog) {
        var pass by remember { mutableStateOf("") }
        var confirm by remember { mutableStateOf("") }
        var showPass by remember { mutableStateOf(false) }
        var migrateExisting by remember { mutableStateOf(true) }
        var localError by remember { mutableStateOf<String?>(null) }

        val submitCreate: () -> Unit = {
            when {
                pass.length < 4 -> localError = "Must be at least 4 characters."
                pass != confirm -> localError = "Passwords do not match."
                else -> {
                    showCreateDialog = false
                    viewModel.createEncryptedContainer(
                        passphrase = pass,
                        sizeGb = EncryptedVaultManager.DEFAULT_SIZE_GB,
                        migrateExisting = migrateExisting
                    )
                }
            }
        }

        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = scheme.surfaceContainerHigh,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Storage, contentDescription = null, tint = scheme.primary)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Turn On Drive Encryption", fontWeight = FontWeight.Bold, fontSize = 17.sp, fontFamily = JakartaFontFamily)
                }
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = "Choose a password (4+ characters). Keep it safe — you will need it after phone restarts or if you reinstall the app.",
                        fontSize = 12.5.sp,
                        fontFamily = JakartaFontFamily,
                        color = scheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = pass,
                        onValueChange = { pass = it; localError = null },
                        label = { Text("Password (4+ chars)", fontFamily = JakartaFontFamily) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Next
                        ),
                        visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPass = !showPass }) {
                                Icon(
                                    imageVector = if (showPass) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showPass) "Hide password" else "Show password"
                                )
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("input_create_vault_passphrase")
                    )
                    OutlinedTextField(
                        value = confirm,
                        onValueChange = { confirm = it; localError = null },
                        label = { Text("Confirm Password", fontFamily = JakartaFontFamily) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(onDone = { submitCreate() }),
                        visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("input_create_vault_confirm")
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .toggleable(
                                value = migrateExisting,
                                role = Role.Switch,
                                onValueChange = { migrateExisting = it }
                            )
                            .defaultMinSize(minHeight = 48.dp)
                            .padding(vertical = 4.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Move existing files in", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, fontFamily = JakartaFontFamily)
                            Text("Move your current private files into the locked drive", fontSize = 11.5.sp, color = scheme.onSurfaceVariant, fontFamily = JakartaFontFamily)
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Switch(checked = migrateExisting, onCheckedChange = null)
                    }
                    if (localError != null) {
                        Text(localError!!, fontSize = 12.sp, color = scheme.error, fontFamily = JakartaFontFamily)
                    }
                }
            },
            confirmButton = {
                M3EButton(
                    onClick = submitCreate,
                    modifier = Modifier.testTag("btn_confirm_create_vault")
                ) {
                    Text("Enable Lock", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showCreateDialog = false },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Text("Cancel", fontFamily = JakartaFontFamily)
                }
            }
        )
    }

    if (showUnlockDialog) {
        VaultPassphraseUnlockDialog(
            title = if (vaultState.isRecoveryAvailable) "Restore Encrypted Drive" else "Unlock Private Drive",
            subtitle = if (vaultState.isRecoveryAvailable) {
                "An encrypted drive was found on your phone. Enter its password to restore your files."
            } else if (vaultState.requiresRebootPin) {
                "Phone restarted — enter your Drive password to unlock."
            } else {
                "Enter your Drive password to unlock your private files."
            },
            onDismiss = { showUnlockDialog = false },
            onSubmit = { pass ->
                showUnlockDialog = false
                viewModel.unlockEncryptedContainerWithPassphrase(pass)
            }
        )
    }

    if (showRotateDialog) {
        var currentPass by remember { mutableStateOf("") }
        var newPass by remember { mutableStateOf("") }
        var showRotatePass by remember { mutableStateOf(false) }
        var err by remember { mutableStateOf<String?>(null) }

        val submitRotate: () -> Unit = {
            if (newPass.length < 4) {
                err = "New password must be at least 4 characters."
            } else {
                showRotateDialog = false
                viewModel.changeEncryptedContainerPassphrase(currentPass, newPass)
            }
        }

        AlertDialog(
            onDismissRequest = { showRotateDialog = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = scheme.surfaceContainerHigh,
            title = { Text("Change Drive Password", fontWeight = FontWeight.Bold, fontSize = 17.sp, fontFamily = JakartaFontFamily) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Updates your unlock password right away without touching your files.",
                        fontSize = 12.5.sp,
                        color = scheme.onSurfaceVariant,
                        fontFamily = JakartaFontFamily
                    )
                    OutlinedTextField(
                        value = currentPass,
                        onValueChange = { currentPass = it; err = null },
                        label = { Text("Current Password", fontFamily = JakartaFontFamily) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Next
                        ),
                        visualTransformation = if (showRotatePass) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showRotatePass = !showRotatePass }) {
                                Icon(
                                    imageVector = if (showRotatePass) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showRotatePass) "Hide password" else "Show password"
                                )
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = newPass,
                        onValueChange = { newPass = it; err = null },
                        label = { Text("New Password (4+ chars)", fontFamily = JakartaFontFamily) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(onDone = { submitRotate() }),
                        visualTransformation = if (showRotatePass) VisualTransformation.None else PasswordVisualTransformation(),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (err != null) Text(err!!, fontSize = 12.sp, color = scheme.error, fontFamily = JakartaFontFamily)
                }
            },
            confirmButton = {
                M3EButton(onClick = submitRotate) {
                    Text("Update", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showRotateDialog = false },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Text("Cancel", fontFamily = JakartaFontFamily)
                }
            }
        )
    }

    if (showDisableDialog) {
        var pass by remember { mutableStateOf("") }
        var showDisablePass by remember { mutableStateOf(false) }

        val submitDisable: () -> Unit = {
            showDisableDialog = false
            viewModel.disableEncryptedContainer(pass)
        }

        AlertDialog(
            onDismissRequest = { showDisableDialog = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = scheme.surfaceContainerHigh,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = scheme.error)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Turn Off Encryption?", fontWeight = FontWeight.Bold, fontSize = 17.sp, fontFamily = JakartaFontFamily)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Your files will be moved back to normal private storage and the encrypted drive will be removed. Enter your password to confirm.",
                        fontSize = 12.5.sp,
                        color = scheme.onSurfaceVariant,
                        fontFamily = JakartaFontFamily
                    )
                    OutlinedTextField(
                        value = pass,
                        onValueChange = { pass = it },
                        label = { Text("Drive Password", fontFamily = JakartaFontFamily) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(onDone = { submitDisable() }),
                        visualTransformation = if (showDisablePass) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showDisablePass = !showDisablePass }) {
                                Icon(
                                    imageVector = if (showDisablePass) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showDisablePass) "Hide password" else "Show password"
                                )
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                M3EButton(
                    onClick = submitDisable,
                    containerColor = scheme.error,
                    contentColor = scheme.onError
                ) {
                    Text("Turn Off & Extract", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showDisableDialog = false },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Text("Cancel", fontFamily = JakartaFontFamily)
                }
            }
        )
    }
}

@Composable
fun VaultPassphraseUnlockDialog(
    title: String,
    subtitle: String,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var passphrase by remember { mutableStateOf("") }
    var showPassphrase by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }

    val submitUnlock: () -> Unit = {
        if (passphrase.isEmpty()) {
            localError = "Enter your Drive password."
        } else {
            onSubmit(passphrase)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = scheme.surfaceContainerHigh,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Lock, contentDescription = null, tint = scheme.primary)
                Spacer(modifier = Modifier.width(8.dp))
                Text(title, fontWeight = FontWeight.Bold, fontSize = 17.sp, fontFamily = JakartaFontFamily)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(subtitle, fontSize = 12.5.sp, color = scheme.onSurfaceVariant, fontFamily = JakartaFontFamily)
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it; localError = null },
                    label = { Text("Drive Password", fontFamily = JakartaFontFamily) },
                    singleLine = true,
                    isError = localError != null,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(onDone = { submitUnlock() }),
                    visualTransformation = if (showPassphrase) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPassphrase = !showPassphrase }) {
                            Icon(
                                imageVector = if (showPassphrase) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (showPassphrase) "Hide password" else "Show password"
                            )
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_unlock_vault_passphrase")
                )
                if (localError != null) {
                    Text(localError!!, fontSize = 12.sp, color = scheme.error, fontFamily = JakartaFontFamily)
                }
            }
        },
        confirmButton = {
            M3EButton(
                onClick = submitUnlock,
                modifier = Modifier.testTag("btn_submit_vault_passphrase")
            ) {
                Text("Unlock", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            ) {
                Text("Cancel", fontFamily = JakartaFontFamily)
            }
        }
    )
}

@Composable
private fun MetricPill(label: String, value: String, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(scheme.surfaceVariant.copy(alpha = 0.55f))
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Text(label, fontSize = 11.5.sp, color = scheme.onSurfaceVariant, fontFamily = JakartaFontFamily)
        Text(value, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = scheme.onSurface, fontFamily = JakartaFontFamily)
    }
}

@Composable
private fun SecurityBullet(text: String) {
    val scheme = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.Top) {
        Icon(
            imageVector = Icons.Default.Check,
            contentDescription = null,
            tint = scheme.primary,
            modifier = Modifier
                .padding(top = 3.dp)
                .size(15.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = text,
            fontSize = 13.sp,
            color = scheme.onSurfaceVariant,
            fontFamily = JakartaFontFamily
        )
    }
}
