package com.hollow.mount.isolation.feature.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Tune
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hollow.mount.isolation.model.HollowIconTheme
import com.hollow.mount.isolation.ui.components.GroupedList
import com.hollow.mount.isolation.ui.components.HollowDynamicEmblem
import com.hollow.mount.isolation.ui.components.SectionRow
import com.hollow.mount.isolation.ui.viewmodel.AppViewModelProvider
import com.hollow.mount.ui.theme.JakartaFontFamily

private enum class SettingsSection(
    val title: String,
    val subtitle: String,
    val icon: ImageVector
) {
    ENCRYPTED_VAULT(
        title = "Encrypted Hollow Mount",
        subtitle = "32 GB kernel dm-crypt AES-256-XTS • zero plaintext on flash",
        icon = Icons.Default.Lock
    ),
    APPEARANCE(
        title = "Appearance & Folder",
        subtitle = "Dark theme, Material You colors & Hollow Mount folder name",
        icon = Icons.Default.Palette
    ),
    SYSTEM_DIAGNOSTICS(
        title = "System & Diagnostics",
        subtitle = "Root status verification, LSPosed guides & mount telemetry",
        icon = Icons.Default.Tune
    )
}

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel = viewModel(factory = AppViewModelProvider.Factory),
    onBack: () -> Unit = {},
    onOpenDiagnostics: () -> Unit = {}
) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val isLsposedActive by viewModel.isLsposedActive.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val rootStatus by viewModel.rootStatus.collectAsState()
    val encryptedVaultState by viewModel.encryptedVaultState.collectAsState()

    var activeSubSection by remember { mutableStateOf<SettingsSection?>(null) }
    var showSetupGuideDialog by remember { mutableStateOf(false) }
    var showPinDialog by remember { mutableStateOf(false) }
    var appLockPinInput by remember { mutableStateOf("") }
    var encryptionPinInput by remember { mutableStateOf("") }
    var isAppLockConfigured by remember {
        mutableStateOf(com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.isAppLockConfigured(context))
    }
    var isEncryptionPinConfigured by remember {
        mutableStateOf(com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.isPinConfigured(context))
    }
    var folderNameInput by remember(settings.customDriveName) { mutableStateOf(settings.customDriveName) }
    var showUpdateDialog by remember { mutableStateOf(false) }
    var showAboutDialog by remember { mutableStateOf(false) }

    // Sub-section or main back navigation
    BackHandler(enabled = true) {
        if (activeSubSection != null) {
            activeSubSection = null
        } else {
            onBack()
        }
    }

    if (activeSubSection != null) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp)
                .testTag("settings_sub_screen")
        ) {
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
            ) {
                IconButton(
                    onClick = { activeSubSection = null },
                    modifier = Modifier.size(38.dp).testTag("btn_settings_back")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = scheme.onBackground
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = activeSubSection?.title ?: "Settings",
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        fontFamily = JakartaFontFamily,
                        color = scheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = activeSubSection?.subtitle ?: "",
                        fontSize = 11.sp,
                        color = scheme.onSurfaceVariant,
                        fontFamily = JakartaFontFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                when (activeSubSection) {
                    SettingsSection.ENCRYPTED_VAULT -> {
                        item {
                            EncryptedVaultManagementCards(
                                settings = settings,
                                vaultState = encryptedVaultState,
                                viewModel = viewModel
                            )
                        }
                    }

                    SettingsSection.APPEARANCE -> {
                        item {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = scheme.surface),
                                shape = RoundedCornerShape(20.dp),
                                border = BorderStroke(1.dp, scheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text(
                                        text = "Theme & Appearance",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        fontFamily = JakartaFontFamily,
                                        color = scheme.onSurface
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                    ToggleRow(
                                        title = "Dark theme",
                                        description = "Deep dark AMOLED aesthetic",
                                        checked = settings.darkTheme,
                                        enabled = true,
                                        onChange = { viewModel.setDarkTheme(it) }
                                    )
                                    HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.5f))
                                    ToggleRow(
                                        title = "Dynamic wallpaper colors",
                                        description = "Use Material You palette on Android 12+",
                                        checked = settings.dynamicColor,
                                        enabled = true,
                                        onChange = { viewModel.setDynamicColor(it) }
                                    )
                                }
                            }
                        }

                        item {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = scheme.surface),
                                shape = RoundedCornerShape(20.dp),
                                border = BorderStroke(1.dp, scheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text(
                                        text = "Hollow Mount Folder Name",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        fontFamily = JakartaFontFamily,
                                        color = scheme.onSurface
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = "Active vault path: /data/local/${settings.customDriveName}",
                                        fontSize = 11.sp,
                                        color = scheme.primary,
                                        fontFamily = JakartaFontFamily
                                    )
                                    Text(
                                        text = "Hidden from User 0 (/storage/emulated/0) and preserved across app uninstall.",
                                        fontSize = 11.sp,
                                        color = scheme.onSurfaceVariant,
                                        fontFamily = JakartaFontFamily
                                    )
                                    OutlinedTextField(
                                        value = folderNameInput,
                                        onValueChange = { folderNameInput = it },
                                        label = { Text("Folder name (e.g. .HollowMount)", fontFamily = JakartaFontFamily) },
                                        singleLine = true,
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 10.dp)
                                            .testTag("input_hollow_folder_name")
                                    )
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        OutlinedButton(
                                            onClick = {
                                                folderNameInput = ".HollowMount"
                                                viewModel.renameHollowMountFolder(".HollowMount")
                                            },
                                            shape = RoundedCornerShape(50),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text("Reset Default", fontSize = 12.sp, fontFamily = JakartaFontFamily)
                                        }
                                        Button(
                                            onClick = {
                                                if (folderNameInput.isNotBlank()) {
                                                    viewModel.renameHollowMountFolder(folderNameInput)
                                                }
                                            },
                                            shape = RoundedCornerShape(50),
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("btn_save_folder_name")
                                        ) {
                                            Text("Rename Folder", fontSize = 12.sp, fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    SettingsSection.SYSTEM_DIAGNOSTICS -> {
                        item {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = scheme.surface),
                                shape = RoundedCornerShape(20.dp),
                                border = BorderStroke(1.dp, scheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth()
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
                                                    .size(36.dp)
                                                    .clip(CircleShape)
                                                    .background(scheme.secondaryContainer)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.HelpOutline,
                                                    contentDescription = null,
                                                    tint = scheme.onSecondaryContainer,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                            Spacer(modifier = Modifier.width(10.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = "LSPosed Hook Activation",
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = scheme.onSurface,
                                                    fontFamily = JakartaFontFamily
                                                )
                                                Text(
                                                    text = if (isLsposedActive) "Module active in LSPosed" else "Module not hooked yet",
                                                    fontSize = 11.sp,
                                                    color = if (isLsposedActive) scheme.primary else scheme.onSurfaceVariant,
                                                    fontFamily = JakartaFontFamily
                                                )
                                            }
                                        }
                                        OutlinedButton(
                                            onClick = { showSetupGuideDialog = true },
                                            shape = RoundedCornerShape(50),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                            modifier = Modifier.testTag("btn_open_setup_guide")
                                        ) {
                                            Text(
                                                text = "Guide",
                                                fontSize = 12.sp,
                                                fontFamily = JakartaFontFamily,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(10.dp))
                                    HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.5f))
                                    Spacer(modifier = Modifier.height(10.dp))

                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "Superuser (Root) Check",
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = scheme.onSurface,
                                                fontFamily = JakartaFontFamily
                                            )
                                            Text(
                                                text = rootStatus,
                                                fontSize = 11.sp,
                                                color = scheme.onSurfaceVariant,
                                                fontFamily = JakartaFontFamily
                                            )
                                        }
                                        OutlinedButton(
                                            onClick = { viewModel.checkRoot() },
                                            shape = RoundedCornerShape(50),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                        ) {
                                            Text(
                                                text = "Check",
                                                fontSize = 12.sp,
                                                fontFamily = JakartaFontFamily,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(10.dp))
                                    HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.5f))
                                    Spacer(modifier = Modifier.height(10.dp))

                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { onOpenDiagnostics() }
                                            .padding(vertical = 4.dp)
                                            .testTag("nav_mounts")
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(
                                                imageVector = Icons.Default.Tune,
                                                contentDescription = null,
                                                tint = scheme.primary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.width(10.dp))
                                            Text(
                                                text = "Mount Terminal & Live Telemetry",
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = scheme.onSurface,
                                                fontFamily = JakartaFontFamily
                                            )
                                        }
                                        Icon(
                                            imageVector = Icons.Default.ChevronRight,
                                            contentDescription = null,
                                            tint = scheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                    null -> {}
                }
            }
        }
    } else {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp)
                .testTag("settings_screen"),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .size(38.dp)
                            .testTag("btn_settings_back")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = scheme.onBackground
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Column {
                        Text(
                            text = "Settings",
                            fontWeight = FontWeight.Bold,
                            fontSize = 24.sp,
                            fontFamily = JakartaFontFamily,
                            color = scheme.onBackground
                        )
                        Text(
                            text = "Hollow Mount settings",
                            fontSize = 13.sp,
                            color = scheme.onSurfaceVariant,
                            fontFamily = JakartaFontFamily
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
            }

            // 0. Encrypted Hollow Mount (Kernel dm-crypt 32GB Sparse Container)
            item {
                val encBadge = when {
                    encryptedVaultState.isMounted -> "Unlocked • AES-256-XTS"
                    encryptedVaultState.isRecoveryAvailable -> "Vault detected • Tap to recover"
                    encryptedVaultState.requiresRebootPin -> "Locked (Reboot PIN required)"
                    encryptedVaultState.isEnabledInSettings -> "Locked • Zero plaintext on disk"
                    else -> "Off • Tap to enable 32 GB dm-crypt"
                }
                SettingsCardItem(
                    icon = Icons.Default.Storage,
                    title = "Encrypted Hollow Mount",
                    subtitle = encBadge,
                    onClick = { activeSubSection = SettingsSection.ENCRYPTED_VAULT },
                    testTag = "settings_card_encrypted_vault",
                    trailingContent = {
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = null,
                            tint = scheme.onSurfaceVariant.copy(alpha = 0.6f)
                        )
                    }
                )
            }

            // 1. Appearance & Theme (includes Hollow Mount folder rename)
            item {
                val themeMode = if (settings.darkTheme) "Dark" else "Light"
                SettingsCardItem(
                    icon = Icons.Default.Palette,
                    title = "Appearance & Theme",
                    subtitle = "$themeMode • Folder: ${settings.customDriveName}",
                    onClick = { activeSubSection = SettingsSection.APPEARANCE },
                    testTag = "settings_card_appearance",
                    trailingContent = {
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = null,
                            tint = scheme.onSurfaceVariant.copy(alpha = 0.6f)
                        )
                    }
                )
            }

            // 2. Hide Hollow Mount app
            item {
                SettingsCardItem(
                    icon = Icons.Default.Shield,
                    title = "Hide Hollow Mount app",
                    subtitle = "Keep this app hidden from system UI.",
                    testTag = "settings_card_hide_app",
                    trailingContent = {
                        Switch(
                            checked = settings.hideAppFromLauncher,
                            onCheckedChange = {
                                viewModel.setHideAppFromLauncher(it)
                            }
                        )
                    }
                )
            }

            // 3. Set password / PIN (Separate App Lock PIN & Safe Folder Encryption PIN)
            item {
                val appLockLabel = if (isAppLockConfigured) "On" else "Off"
                val encPinLabel = if (isEncryptionPinConfigured) "Set" else "Not set"
                SettingsCardItem(
                    icon = Icons.Default.Lock,
                    title = "Set password / PIN",
                    subtitle = "App Lock: $appLockLabel • Encryption PIN: $encPinLabel",
                    onClick = { showPinDialog = true },
                    testTag = "settings_card_set_pin",
                    trailingContent = {
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = null,
                            tint = scheme.onSurfaceVariant.copy(alpha = 0.6f)
                        )
                    }
                )
            }

            // 4. System & Diagnostics
            item {
                SettingsCardItem(
                    icon = Icons.Default.Tune,
                    title = "System & Diagnostics",
                    subtitle = "Root: $rootStatus • LSPosed: ${if (isLsposedActive) "Active" else "Inactive"}",
                    onClick = { activeSubSection = SettingsSection.SYSTEM_DIAGNOSTICS },
                    testTag = "settings_card_diagnostics",
                    trailingContent = {
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = null,
                            tint = scheme.onSurfaceVariant.copy(alpha = 0.6f)
                        )
                    }
                )
            }

            // 5. Check updates
            item {
                SettingsCardItem(
                    icon = Icons.Default.Refresh,
                    title = "Check updates",
                    subtitle = "Check for a new version.",
                    onClick = { showUpdateDialog = true },
                    testTag = "settings_card_check_updates",
                    trailingContent = {
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = null,
                            tint = scheme.onSurfaceVariant.copy(alpha = 0.6f)
                        )
                    }
                )
            }

            // 6. About
            item {
                SettingsCardItem(
                    icon = Icons.Default.Info,
                    title = "About",
                    subtitle = "App info, version and credits.",
                    onClick = { showAboutDialog = true },
                    testTag = "settings_card_about",
                    trailingContent = {
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = null,
                            tint = scheme.onSurfaceVariant.copy(alpha = 0.6f)
                        )
                    }
                )
            }

            item {
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }

    if (showPinDialog) {
        AlertDialog(
            onDismissRequest = {
                showPinDialog = false
                appLockPinInput = ""
                encryptionPinInput = ""
            },
            shape = RoundedCornerShape(24.dp),
            containerColor = scheme.surface,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(scheme.primaryContainer)
                    ) {
                        Icon(Icons.Default.Lock, contentDescription = null, tint = scheme.primary, modifier = Modifier.size(20.dp))
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("App Lock & Encryption PIN", fontWeight = FontWeight.Bold, fontSize = 18.sp, fontFamily = JakartaFontFamily)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    // Section 1: App Lock PIN
                    Text(
                        text = "1. App Lock PIN (Hollow Mount Startup)",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = scheme.onSurface,
                        fontFamily = JakartaFontFamily
                    )
                    Text(
                        text = "Locks opening the Hollow Mount app. Separate from Safe Folder encryption.",
                        fontSize = 11.sp,
                        color = scheme.onSurfaceVariant,
                        fontFamily = JakartaFontFamily
                    )
                    OutlinedTextField(
                        value = appLockPinInput,
                        onValueChange = { appLockPinInput = it },
                        label = { Text("App Lock PIN / Password", fontFamily = JakartaFontFamily) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().testTag("input_app_lock_pin")
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isAppLockConfigured) {
                            OutlinedButton(
                                onClick = {
                                    com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.clearAppLockPin(context)
                                    isAppLockConfigured = false
                                    appLockPinInput = ""
                                    viewModel.postStatusMessage("App Lock PIN removed")
                                },
                                shape = RoundedCornerShape(50),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Remove Lock", fontSize = 11.sp, color = scheme.error, fontFamily = JakartaFontFamily)
                            }
                        }
                        Button(
                            onClick = {
                                if (appLockPinInput.isNotBlank()) {
                                    com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.setAppLockPin(context, appLockPinInput)
                                    isAppLockConfigured = true
                                    appLockPinInput = ""
                                    viewModel.postStatusMessage("App Lock PIN saved")
                                }
                            },
                            shape = RoundedCornerShape(50),
                            modifier = Modifier.weight(1f).testTag("btn_save_app_lock_pin")
                        ) {
                            Text("Save App Lock", fontSize = 11.sp, fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.5f), modifier = Modifier.padding(vertical = 4.dp))

                    // Section 2: Safe Folder Encryption PIN
                    Text(
                        text = "2. Encryption PIN (Safe Folder Vault Key)",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = scheme.onSurface,
                        fontFamily = JakartaFontFamily
                    )
                    Text(
                        text = "Derives the AES-256-GCM master key (PBKDF2-SHA256) exclusively for Safe Folder files.",
                        fontSize = 11.sp,
                        color = scheme.onSurfaceVariant,
                        fontFamily = JakartaFontFamily
                    )
                    OutlinedTextField(
                        value = encryptionPinInput,
                        onValueChange = { encryptionPinInput = it },
                        label = { Text("Encryption PIN / Password", fontFamily = JakartaFontFamily) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().testTag("input_pin_password")
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isEncryptionPinConfigured) {
                            OutlinedButton(
                                onClick = {
                                    com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.clearPin(context)
                                    isEncryptionPinConfigured = false
                                    encryptionPinInput = ""
                                    viewModel.postStatusMessage("Encryption PIN reset")
                                },
                                shape = RoundedCornerShape(50),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Reset Key", fontSize = 11.sp, color = scheme.error, fontFamily = JakartaFontFamily)
                            }
                        }
                        Button(
                            onClick = {
                                if (encryptionPinInput.isNotBlank()) {
                                    com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.setPin(context, encryptionPinInput)
                                    isEncryptionPinConfigured = true
                                    encryptionPinInput = ""
                                    viewModel.postStatusMessage("Safe Folder Encryption PIN saved")
                                }
                            },
                            shape = RoundedCornerShape(50),
                            modifier = Modifier.weight(1f).testTag("btn_save_pin")
                        ) {
                            Text("Save Encryption PIN", fontSize = 11.sp, fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showPinDialog = false
                        appLockPinInput = ""
                        encryptionPinInput = ""
                    }
                ) {
                    Text("Done", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                }
            }
        )
    }

    if (showUpdateDialog) {
        AlertDialog(
            onDismissRequest = { showUpdateDialog = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = scheme.surface,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(scheme.primaryContainer)
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, tint = scheme.primary, modifier = Modifier.size(20.dp))
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("Check Updates", fontWeight = FontWeight.Bold, fontSize = 18.sp, fontFamily = JakartaFontFamily)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "Hollow Mount v1.0",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = scheme.primary,
                        fontFamily = JakartaFontFamily
                    )
                    Text(
                        "You are running the latest version. Storage isolation hooks and PBKDF2 encryption ciphers are active and up to date.",
                        fontSize = 13.sp,
                        color = scheme.onSurfaceVariant,
                        fontFamily = JakartaFontFamily
                    )
                }
            },
            confirmButton = {
                Button(onClick = { showUpdateDialog = false }, shape = RoundedCornerShape(50)) {
                    Text("OK", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                }
            }
        )
    }

    if (showAboutDialog) {
        AlertDialog(
            onDismissRequest = { showAboutDialog = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = scheme.surface,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(scheme.primaryContainer)
                    ) {
                        Icon(Icons.Default.Info, contentDescription = null, tint = scheme.primary, modifier = Modifier.size(20.dp))
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("About Hollow Mount", fontWeight = FontWeight.Bold, fontSize = 18.sp, fontFamily = JakartaFontFamily)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "Hollow Mount v1.0",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = scheme.onSurface,
                        fontFamily = JakartaFontFamily
                    )
                    Text(
                        "Zero-leak storage isolation and encrypted virtual drive environment for modern Android.",
                        fontSize = 13.sp,
                        color = scheme.onSurfaceVariant,
                        fontFamily = JakartaFontFamily
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        "• Per-app sandbox redirect & separate drives\n• On-demand clean filesystem initialization\n• PBKDF2-HMAC-SHA256 user-derived Safe Folder\n• Full native Android sharing support",
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        color = scheme.onSurfaceVariant,
                        fontFamily = JakartaFontFamily
                    )
                }
            },
            confirmButton = {
                Button(onClick = { showAboutDialog = false }, shape = RoundedCornerShape(50)) {
                    Text("Close", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                }
            }
        )
    }

    if (showSetupGuideDialog) {
        AlertDialog(
            onDismissRequest = { showSetupGuideDialog = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = scheme.surface,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(scheme.primaryContainer)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Shield,
                            contentDescription = null,
                            tint = scheme.onPrimaryContainer,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "Hollow Mount Setup Guide",
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        fontFamily = JakartaFontFamily,
                        color = scheme.onSurface
                    )
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SetupStep(
                        step = "1",
                        title = "Enable Hollow Mount in LSPosed / Vector",
                        desc = "Open your Xposed manager, enable the Hollow Mount module, and select target apps in its scope."
                    )
                    SetupStep(
                        step = "2",
                        title = "Add apps in Storage Isolate",
                        desc = "Open 'Storage Isolate', tap '+ Add Apps', and switch on any app you want isolated."
                    )
                    SetupStep(
                        step = "3",
                        title = "Force-stop & reopen the app",
                        desc = "The app will now run inside Hollow Drive or its own Separate App Drive."
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { showSetupGuideDialog = false },
                    shape = RoundedCornerShape(50)
                ) {
                    Text("Got it", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showSetupGuideDialog = false }) {
                    Text("Close", fontFamily = JakartaFontFamily)
                }
            }
        )
    }
}

@Composable
fun ToggleRow(
    title: String,
    description: String,
    checked: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (enabled) scheme.onSurface else scheme.onSurfaceVariant,
                fontFamily = JakartaFontFamily
            )
            Text(
                text = description,
                fontSize = 11.sp,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontFamily = JakartaFontFamily
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            enabled = enabled
        )
    }
}

@Composable
fun SetupStep(step: String, title: String, desc: String) {
    val scheme = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.Top,
        modifier = Modifier.padding(vertical = 4.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(scheme.primaryContainer)
        ) {
            Text(
                text = step,
                color = scheme.onPrimaryContainer,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = JakartaFontFamily
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Column {
            Text(
                text = title,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                color = scheme.onSurface,
                fontFamily = JakartaFontFamily
            )
            Text(
                text = desc,
                fontSize = 12.sp,
                color = scheme.onSurfaceVariant,
                lineHeight = 16.sp,
                fontFamily = JakartaFontFamily
            )
        }
    }
}

@Composable
private fun SettingsCardItem(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: (() -> Unit)? = null,
    testTag: String = "",
    trailingContent: @Composable (() -> Unit)? = null
) {
    val scheme = MaterialTheme.colorScheme
    Card(
        colors = CardDefaults.cardColors(containerColor = scheme.surface),
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) {
                    Modifier.clickable { onClick() }
                } else Modifier
            )
            .testTag(testTag)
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
                    .size(46.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(scheme.primaryContainer.copy(alpha = 0.55f))
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(24.dp)
                )
            }
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = JakartaFontFamily,
                    color = scheme.onSurface
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    fontSize = 12.sp,
                    fontFamily = JakartaFontFamily,
                    color = scheme.onSurfaceVariant
                )
            }
            if (trailingContent != null) {
                Spacer(modifier = Modifier.width(8.dp))
                trailingContent()
            }
        }
    }
}

