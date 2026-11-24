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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hollow.mount.isolation.model.AppSettings
import com.hollow.mount.isolation.model.EncryptedVaultUnlockMode
import com.hollow.mount.isolation.mount.EncryptedVaultManager
import com.hollow.mount.isolation.mount.EncryptedVaultState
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

    LaunchedEffect(Unit) {
        viewModel.refreshEncryptedVaultState()
    }

    // 1. Live Status & Primary Lock/Unlock Hero Card
    Card(
        colors = CardDefaults.cardColors(containerColor = scheme.surface),
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(
            width = 1.dp,
            color = when {
                vaultState.isMounted -> scheme.primary.copy(alpha = 0.55f)
                vaultState.isEnabledInSettings -> scheme.tertiary.copy(alpha = 0.55f)
                else -> scheme.outlineVariant
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("card_encrypted_vault_status")
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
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
                            contentDescription = "Encrypted container status",
                            tint = if (vaultState.isMounted) scheme.primary else scheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when {
                                !vaultState.hasValidVault -> "Encryption Not Enabled"
                                vaultState.isMounted -> "Vault Unlocked (dm-crypt)"
                                vaultState.isRecoveryAvailable -> "Encrypted Vault Detected"
                                vaultState.requiresRebootPin -> "Reboot Lock Active"
                                else -> "Vault Locked (Zero Plaintext)"
                            },
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            fontFamily = JakartaFontFamily,
                            color = scheme.onSurface
                        )
                        Text(
                            text = vaultState.lastStatus,
                            fontSize = 11.sp,
                            fontFamily = JakartaFontFamily,
                            color = scheme.onSurfaceVariant
                        )
                    }
                }

                if (vaultState.isBusy) {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(22.dp)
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
                        label = "Cipher",
                        value = "AES-256-XTS",
                        modifier = Modifier.weight(1f)
                    )
                    MetricPill(
                        label = if (vaultState.isMounted) "Vault Data (Image)" else "Container Image",
                        value = if (vaultState.isMounted) {
                            "${formatCompactBytes(vaultState.vaultFilesUsedBytes)} (${formatCompactBytes(vaultState.physicalUsedBytes)})"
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
                    fontSize = 11.sp,
                    color = scheme.error,
                    fontFamily = JakartaFontFamily
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            when {
                !vaultState.hasValidVault -> {
                    Button(
                        onClick = { showCreateDialog = true },
                        enabled = !vaultState.isBusy,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("btn_enable_dmcrypt_vault")
                    ) {
                        Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Enable 32 GB Encrypted Hollow Mount",
                            fontFamily = JakartaFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp
                        )
                    }
                }

                vaultState.isMounted -> {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Button(
                            onClick = { viewModel.lockEncryptedContainer(requirePinNextUnlock = false) },
                            enabled = !vaultState.isBusy,
                            shape = RoundedCornerShape(50),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = scheme.errorContainer,
                                contentColor = scheme.onErrorContainer
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("btn_lock_vault_now")
                        ) {
                            Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Lock Now", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = { viewModel.lockEncryptedContainer(requirePinNextUnlock = true) },
                            enabled = !vaultState.isBusy,
                            shape = RoundedCornerShape(50),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("btn_lock_vault_require_pin")
                        ) {
                            Text("Lock + PIN", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                        }
                    }
                }

                else -> {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Button(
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
                            shape = RoundedCornerShape(50),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("btn_unlock_vault_now")
                        ) {
                            Icon(Icons.Default.Shield, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (vaultState.isRecoveryAvailable) "Recover with Passphrase"
                                else if (vaultState.requiresRebootPin) "Unlock (PIN Required)"
                                else "Unlock Vault",
                                fontFamily = JakartaFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp
                            )
                        }
                        OutlinedButton(
                            onClick = { viewModel.refreshEncryptedVaultState() },
                            enabled = !vaultState.isBusy,
                            shape = RoundedCornerShape(50),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = "Refresh status", modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
    }

    Spacer(modifier = Modifier.height(12.dp))

    // 2. Unlock Mode Selector (Mode C: Auto-Unlock on App Open vs Manual / PIN Session)
    Card(
        colors = CardDefaults.cardColors(containerColor = scheme.surface),
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, scheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "Unlock Policy",
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                fontFamily = JakartaFontFamily,
                color = scheme.onSurface
            )
            Text(
                text = "Reboot lock is always enforced: after any device reboot, PIN / manual unlock is required once.",
                fontSize = 11.sp,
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
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            if (selected) scheme.primary.copy(alpha = 0.14f)
                            else scheme.surfaceVariant.copy(alpha = 0.3f)
                        )
                        .clickable { viewModel.setEncryptedContainerUnlockMode(mode) }
                        .padding(horizontal = 10.dp, vertical = 10.dp)
                        .testTag("radio_unlock_mode_${mode.name.lowercase()}")
                ) {
                    RadioButton(
                        selected = selected,
                        onClick = { viewModel.setEncryptedContainerUnlockMode(mode) }
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = mode.title,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            fontFamily = JakartaFontFamily,
                            color = scheme.onSurface
                        )
                        Text(
                            text = mode.subtitle,
                            fontSize = 11.sp,
                            fontFamily = JakartaFontFamily,
                            color = if (selected) scheme.onSurface.copy(alpha = 0.82f) else scheme.onSurfaceVariant
                        )
                    }
                }
                if (idx == 0) Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }

    Spacer(modifier = Modifier.height(12.dp))

    // 3. Architecture & Recovery Guarantees Card
    Card(
        colors = CardDefaults.cardColors(containerColor = scheme.surface),
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, scheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Text(
                text = "Security Guarantees",
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                fontFamily = JakartaFontFamily,
                color = scheme.onSurface
            )
            SecurityBullet("Whole /data/local/${settings.customDriveName} (Hollow Drive + Separate Drives) lives inside a single 32 GB sparse AES-256-XTS kernel dm-crypt image.")
            SecurityBullet("Zero plaintext ever touches flash — no file shred or delete-rewrite required; locking wipes the key from kernel RAM and seals the mountpoint (chmod 0000).")
            SecurityBullet("Auto-locks automatically when all isolated apps are disabled, and always locks across reboots or crashes.")
            SecurityBullet("Portable recovery header (/data/local/.hollow_vault.hdr) survives app uninstall or ROM flash — enter your Recovery Passphrase anytime to restore.")
        }
    }

    if (vaultState.hasValidVault) {
        Spacer(modifier = Modifier.height(12.dp))
        Card(
            colors = CardDefaults.cardColors(containerColor = scheme.surface),
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.dp, scheme.outlineVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "Container Maintenance",
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    fontFamily = JakartaFontFamily,
                    color = scheme.onSurface
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = { showRotateDialog = true },
                    enabled = !vaultState.isBusy,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("btn_change_recovery_passphrase")
                ) {
                    Text("Change Recovery Passphrase", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { showDisableDialog = true },
                    enabled = !vaultState.isBusy,
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = scheme.error),
                    border = BorderStroke(1.dp, scheme.error.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("btn_disable_encrypted_container")
                ) {
                    Text("Disable & Extract to Plain Storage", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                }
            }
        }
    }

    // ---- Dialogs ----

    if (showCreateDialog) {
        var pass by remember { mutableStateOf("") }
        var confirm by remember { mutableStateOf("") }
        var migrateExisting by remember { mutableStateOf(true) }
        var localError by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = scheme.surface,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Storage, contentDescription = null, tint = scheme.primary)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Create 32 GB Encrypted Vault", fontWeight = FontWeight.Bold, fontSize = 17.sp, fontFamily = JakartaFontFamily)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Set a Recovery PIN / Passphrase. Keep it safe — if you ever uninstall Hollow Mount or flash a ROM, this passphrase is the ONLY way to recover your encrypted files.",
                        fontSize = 12.sp,
                        fontFamily = JakartaFontFamily,
                        color = scheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = pass,
                        onValueChange = { pass = it; localError = null },
                        label = { Text("Recovery PIN / Passphrase (4+ chars)", fontFamily = JakartaFontFamily) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("input_create_vault_passphrase")
                    )
                    OutlinedTextField(
                        value = confirm,
                        onValueChange = { confirm = it; localError = null },
                        label = { Text("Confirm Passphrase", fontFamily = JakartaFontFamily) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("input_create_vault_confirm")
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Migrate existing files", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, fontFamily = JakartaFontFamily)
                            Text("Copy current Hollow Mount files inside & wipe plain copies", fontSize = 11.sp, color = scheme.onSurfaceVariant, fontFamily = JakartaFontFamily)
                        }
                        Switch(checked = migrateExisting, onCheckedChange = { migrateExisting = it })
                    }
                    if (localError != null) {
                        Text(localError!!, fontSize = 11.sp, color = scheme.error, fontFamily = JakartaFontFamily)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        when {
                            pass.length < 4 -> localError = "Must be at least 4 characters."
                            pass != confirm -> localError = "Passphrases do not match."
                            else -> {
                                showCreateDialog = false
                                viewModel.createEncryptedContainer(
                                    passphrase = pass,
                                    sizeGb = EncryptedVaultManager.DEFAULT_SIZE_GB,
                                    migrateExisting = migrateExisting
                                )
                            }
                        }
                    },
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.testTag("btn_confirm_create_vault")
                ) {
                    Text("Create & Encrypt", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) {
                    Text("Cancel", fontFamily = JakartaFontFamily)
                }
            }
        )
    }

    if (showUnlockDialog) {
        VaultPassphraseUnlockDialog(
            title = if (vaultState.isRecoveryAvailable) "Recover Encrypted Vault" else "Unlock Encrypted Vault",
            subtitle = if (vaultState.isRecoveryAvailable) {
                "Existing encrypted Hollow Mount container detected at /data/local/.hollow_vault.img. Enter your Recovery Passphrase to restore all files."
            } else if (vaultState.requiresRebootPin) {
                "Device rebooted — enter your Recovery PIN / Passphrase to unlock the kernel AES-256-XTS container."
            } else {
                "Enter your Recovery PIN / Passphrase to mount the encrypted container."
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
        var err by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { showRotateDialog = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = scheme.surface,
            title = { Text("Change Recovery Passphrase", fontWeight = FontWeight.Bold, fontSize = 17.sp, fontFamily = JakartaFontFamily) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Re-wraps the 512-bit container key instantly without re-encrypting your files.",
                        fontSize = 12.sp,
                        color = scheme.onSurfaceVariant,
                        fontFamily = JakartaFontFamily
                    )
                    OutlinedTextField(
                        value = currentPass,
                        onValueChange = { currentPass = it; err = null },
                        label = { Text("Current Passphrase", fontFamily = JakartaFontFamily) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = newPass,
                        onValueChange = { newPass = it; err = null },
                        label = { Text("New Passphrase (4+ chars)", fontFamily = JakartaFontFamily) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (err != null) Text(err!!, fontSize = 11.sp, color = scheme.error, fontFamily = JakartaFontFamily)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (newPass.length < 4) {
                            err = "New passphrase must be at least 4 characters."
                        } else {
                            showRotateDialog = false
                            viewModel.changeEncryptedContainerPassphrase(currentPass, newPass)
                        }
                    },
                    shape = RoundedCornerShape(50)
                ) {
                    Text("Update", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showRotateDialog = false }) {
                    Text("Cancel", fontFamily = JakartaFontFamily)
                }
            }
        )
    }

    if (showDisableDialog) {
        var pass by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showDisableDialog = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = scheme.surface,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = scheme.error)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Disable Encrypted Vault?", fontWeight = FontWeight.Bold, fontSize = 17.sp, fontFamily = JakartaFontFamily)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "All files will be extracted back to standard /data/local/${settings.customDriveName} and the encrypted container image will be deleted. Enter your Recovery Passphrase to confirm.",
                        fontSize = 12.sp,
                        color = scheme.onSurfaceVariant,
                        fontFamily = JakartaFontFamily
                    )
                    OutlinedTextField(
                        value = pass,
                        onValueChange = { pass = it },
                        label = { Text("Recovery Passphrase", fontFamily = JakartaFontFamily) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDisableDialog = false
                        viewModel.disableEncryptedContainer(pass)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = scheme.error, contentColor = scheme.onError),
                    shape = RoundedCornerShape(50)
                ) {
                    Text("Extract & Disable", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDisableDialog = false }) {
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
    var localError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = scheme.surface,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Lock, contentDescription = null, tint = scheme.primary)
                Spacer(modifier = Modifier.width(8.dp))
                Text(title, fontWeight = FontWeight.Bold, fontSize = 17.sp, fontFamily = JakartaFontFamily)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(subtitle, fontSize = 12.sp, color = scheme.onSurfaceVariant, fontFamily = JakartaFontFamily)
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it; localError = null },
                    label = { Text("Recovery PIN / Passphrase", fontFamily = JakartaFontFamily) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_unlock_vault_passphrase")
                )
                if (localError != null) {
                    Text(localError!!, fontSize = 11.sp, color = scheme.error, fontFamily = JakartaFontFamily)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (passphrase.isEmpty()) {
                        localError = "Enter your Recovery PIN / Passphrase."
                    } else {
                        onSubmit(passphrase)
                    }
                },
                shape = RoundedCornerShape(50),
                modifier = Modifier.testTag("btn_submit_vault_passphrase")
            ) {
                Text("Unlock", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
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
        Text(label, fontSize = 10.sp, color = scheme.onSurfaceVariant, fontFamily = JakartaFontFamily)
        Text(value, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = scheme.onSurface, fontFamily = JakartaFontFamily)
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
                .padding(top = 2.dp)
                .size(14.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = text,
            fontSize = 11.5.sp,
            color = scheme.onSurfaceVariant,
            fontFamily = JakartaFontFamily
        )
    }
}
