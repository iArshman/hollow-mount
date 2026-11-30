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
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.material.icons.filled.Visibility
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hollow.mount.BuildConfig
import com.hollow.mount.isolation.model.DarkThemeSurface
import com.hollow.mount.isolation.model.HollowIconTheme
import com.hollow.mount.isolation.ui.components.GroupedList
import com.hollow.mount.isolation.ui.components.HollowDynamicEmblem
import com.hollow.mount.isolation.ui.components.SectionRow
import com.hollow.mount.isolation.ui.components.VercelScreenTopBar
import com.hollow.mount.isolation.ui.navigation.Motion
import com.hollow.mount.isolation.ui.viewmodel.AppViewModelProvider
import com.hollow.mount.isolation.util.AppUpdater
import com.hollow.mount.isolation.util.UpdateCheckResult
import com.hollow.mount.ui.m3e.M3EButton
import com.hollow.mount.ui.m3e.M3EGroupPosition
import com.hollow.mount.ui.m3e.M3EGroupedCard
import com.hollow.mount.ui.m3e.M3ESectionHeader
import com.hollow.mount.ui.theme.JakartaFontFamily

private enum class SettingsSection(
    val title: String,
    val subtitle: String,
    val icon: ImageVector
) {
    ENCRYPTED_VAULT(
        title = "Encrypted HollowMount",
        subtitle = "32 GB kernel dm-crypt AES-256-XTS • zero plaintext on flash",
        icon = Icons.Default.Lock
    ),
    APPEARANCE(
        title = "Appearance & Folder",
        subtitle = "Dark theme, Material You colors & HollowMount folder name",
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
    initialSection: String? = null,
    onBack: (() -> Unit)? = null,
    onOpenDiagnostics: () -> Unit = {}
) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val isLsposedActive by viewModel.isLsposedActive.collectAsState()
    val hookStatus by viewModel.hookStatus.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val rootStatus by viewModel.rootStatus.collectAsState()
    val encryptedVaultState by viewModel.encryptedVaultState.collectAsState()

    var activeSubSection by remember(initialSection) {
        mutableStateOf(
            when (initialSection) {
                "ENCRYPTED_VAULT" -> SettingsSection.ENCRYPTED_VAULT
                "APPEARANCE" -> SettingsSection.APPEARANCE
                "SYSTEM_DIAGNOSTICS" -> SettingsSection.SYSTEM_DIAGNOSTICS
                else -> null
            }
        )
    }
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
    var folderNameError by remember { mutableStateOf<String?>(null) }
    var showUpdateDialog by remember { mutableStateOf(false) }
    var showAboutDialog by remember { mutableStateOf(false) }

    // Sub-section or main back navigation
    BackHandler(enabled = activeSubSection != null || onBack != null) {
        if (activeSubSection != null) {
            activeSubSection = null
        } else {
            onBack?.invoke()
        }
    }

    AnimatedContent(
        targetState = activeSubSection,
        transitionSpec = {
            val forward = targetState != null
            Motion.sharedAxisEnter(forward) togetherWith Motion.sharedAxisExit(forward)
        },
        label = "settings_sub_transition"
    ) { currentSub ->
    if (currentSub != null) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .testTag("settings_sub_screen")
        ) {
            VercelScreenTopBar(
                title = currentSub.title,
                subtitle = currentSub.subtitle,
                onBack = { activeSubSection = null },
                backTestTag = "btn_settings_back"
            )

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(top = 12.dp, bottom = 124.dp)
            ) {
                when (currentSub) {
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
                            M3EGroupedCard(
                                position = M3EGroupPosition.SINGLE,
                                outerRadius = 24.dp,
                                containerColor = scheme.surface
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    M3ESectionHeader(title = "Theme & Surface")
                                    Spacer(modifier = Modifier.height(8.dp))
                                    ToggleRow(
                                        title = "Dark theme",
                                        description = "Enable dark surface interface",
                                        checked = settings.darkTheme,
                                        enabled = true,
                                        onChange = { viewModel.setDarkTheme(it) }
                                    )

                                    if (settings.darkTheme) {
                                        Spacer(modifier = Modifier.height(10.dp))
                                        Text(
                                            text = "Dark background style",
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = scheme.onSurface,
                                            fontFamily = JakartaFontFamily
                                        )
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            DarkThemeSurface.entries.forEach { preset ->
                                                val selected = settings.darkThemeSurface == preset
                                                val swatchBg = if (preset == DarkThemeSurface.AMOLED) {
                                                    androidx.compose.ui.graphics.Color(0xFF000000)
                                                } else {
                                                    androidx.compose.ui.graphics.Color(0xFF1F1F1F)
                                                }
                                                val swatchCard = if (preset == DarkThemeSurface.AMOLED) {
                                                    androidx.compose.ui.graphics.Color(0xFF141416)
                                                } else {
                                                    androidx.compose.ui.graphics.Color(0xFF2B2B2E)
                                                }
                                                M3EGroupedCard(
                                                    position = M3EGroupPosition.SINGLE,
                                                    outerRadius = 18.dp,
                                                    containerColor = if (selected) scheme.primaryContainer.copy(alpha = 0.45f) else scheme.surfaceContainerHigh,
                                                    borderColor = if (selected) scheme.primary else null,
                                                    onClick = { viewModel.setDarkThemeSurface(preset) },
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .testTag("btn_dark_surface_${preset.name.lowercase()}")
                                                ) {
                                                    Column(
                                                        modifier = Modifier.padding(12.dp),
                                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        Row(
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                        ) {
                                                            Box(
                                                                modifier = Modifier
                                                                    .size(20.dp)
                                                                    .clip(CircleShape)
                                                                    .background(swatchBg)
                                                                    .padding(3.dp)
                                                            ) {
                                                                Box(
                                                                    modifier = Modifier
                                                                        .fillMaxSize()
                                                                        .clip(CircleShape)
                                                                        .background(swatchCard)
                                                                )
                                                            }
                                                            Text(
                                                                text = preset.title,
                                                                fontSize = 14.sp,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = scheme.onSurface,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis,
                                                                fontFamily = JakartaFontFamily
                                                            )
                                                        }
                                                        Text(
                                                            text = if (preset == DarkThemeSurface.AMOLED) {
                                                                "Pure #000000 OLED"
                                                            } else {
                                                                "Standard #1F1F1F"
                                                            },
                                                            fontSize = 12.sp,
                                                            color = scheme.onSurfaceVariant,
                                                            maxLines = 1,
                                                            fontFamily = JakartaFontFamily
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                        Spacer(modifier = Modifier.height(12.dp))
                                    }

                                    HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.45f))
                                    Spacer(modifier = Modifier.height(4.dp))
                                    ToggleRow(
                                        title = "Dynamic wallpaper colors",
                                        description = "Material You palette (works with Standard Dark & AMOLED)",
                                        checked = settings.dynamicColor,
                                        enabled = true,
                                        onChange = { viewModel.setDynamicColor(it) }
                                    )
                                }
                            }
                        }

                        item {
                            M3EGroupedCard(
                                position = M3EGroupPosition.SINGLE,
                                outerRadius = 24.dp,
                                containerColor = scheme.surface
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text(
                                        text = "HollowMount Folder Name",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.5.sp,
                                        fontFamily = JakartaFontFamily,
                                        color = scheme.onSurface
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = "Active vault path: /data/local/${settings.customDriveName}",
                                        fontSize = 12.5.sp,
                                        color = scheme.primary,
                                        fontFamily = JakartaFontFamily
                                    )
                                    Text(
                                        text = "Hidden from User 0 (/storage/emulated/0) and preserved across app uninstall.",
                                        fontSize = 12.5.sp,
                                        color = scheme.onSurfaceVariant,
                                        fontFamily = JakartaFontFamily
                                    )
                                    OutlinedTextField(
                                        value = folderNameInput,
                                        onValueChange = {
                                            folderNameInput = it
                                            folderNameError = null
                                        },
                                        label = { Text("Folder name (e.g. .HollowMount)", fontFamily = JakartaFontFamily) },
                                        singleLine = true,
                                        isError = folderNameError != null,
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 10.dp)
                                            .testTag("input_hollow_folder_name")
                                    )
                                    folderNameError?.let { err ->
                                        Text(
                                            text = err,
                                            fontSize = 12.sp,
                                            color = scheme.error,
                                            fontFamily = JakartaFontFamily,
                                            modifier = Modifier.padding(top = 4.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        M3EButton(
                                            onClick = {
                                                folderNameInput = ".HollowMount"
                                                folderNameError = null
                                                viewModel.renameHollowMountFolder(".HollowMount")
                                            },
                                            containerColor = scheme.surfaceContainerHigh,
                                            contentColor = scheme.onSurface,
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text("Reset Default", fontSize = 13.5.sp, fontFamily = JakartaFontFamily, fontWeight = FontWeight.Medium)
                                        }
                                        M3EButton(
                                            onClick = {
                                                val trimmed = folderNameInput.trim()
                                                if (trimmed.isEmpty() || trimmed == "." || trimmed == ".." ||
                                                    '/' in trimmed || '\\' in trimmed || '\u0000' in trimmed
                                                ) {
                                                    folderNameError = "Use a single folder name without slashes or dots."
                                                } else {
                                                    folderNameError = null
                                                    viewModel.renameHollowMountFolder(trimmed)
                                                }
                                            },
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("btn_save_folder_name")
                                        ) {
                                            Text("Rename Folder", fontSize = 13.5.sp, fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    SettingsSection.SYSTEM_DIAGNOSTICS -> {
                        item {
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
                                                    fontSize = 15.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = scheme.onSurface,
                                                    fontFamily = JakartaFontFamily
                                                )
                                                Text(
                                                    text = hookStatus.summary,
                                                    fontSize = 12.5.sp,
                                                    color = if (isLsposedActive) scheme.primary else scheme.onSurfaceVariant,
                                                    fontFamily = JakartaFontFamily
                                                )
                                            }
                                        }
                                        OutlinedButton(
                                            onClick = { viewModel.setOnboardingCompleted(false) },
                                            shape = RoundedCornerShape(50),
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                            modifier = Modifier.testTag("btn_open_setup_guide")
                                        ) {
                                            Text(
                                                text = "Setup",
                                                fontSize = 13.5.sp,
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
                                                fontSize = 15.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = scheme.onSurface,
                                                fontFamily = JakartaFontFamily
                                            )
                                            Text(
                                                text = rootStatus,
                                                fontSize = 12.5.sp,
                                                color = scheme.onSurfaceVariant,
                                                fontFamily = JakartaFontFamily
                                            )
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                viewModel.refreshDiagnostics()
                                                viewModel.checkRoot()
                                            },
                                            shape = RoundedCornerShape(50),
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                                        ) {
                                            Text(
                                                text = "Check",
                                                fontSize = 13.5.sp,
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
                                                modifier = Modifier.size(19.dp)
                                            )
                                            Spacer(modifier = Modifier.width(10.dp))
                                            Text(
                                                text = "Mount Terminal & Live Telemetry",
                                                fontSize = 15.sp,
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
                }
            }
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .testTag("settings_screen")
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(scheme.background)
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Text(
                    text = "Settings",
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.35).sp,
                    color = scheme.onBackground,
                    fontFamily = JakartaFontFamily
                )
            }

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                contentPadding = PaddingValues(top = 8.dp, bottom = 124.dp)
            ) {
                // Group 1: Vault & Security Cards (without group title)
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
                        title = "Encrypted HollowMount",
                        subtitle = encBadge,
                        position = M3EGroupPosition.TOP,
                        onClick = { activeSubSection = SettingsSection.ENCRYPTED_VAULT },
                        testTag = "settings_card_encrypted_vault",
                        trailingContent = {
                            Icon(
                                imageVector = Icons.Default.ChevronRight,
                                contentDescription = null,
                                tint = scheme.onSurfaceVariant.copy(alpha = 0.65f),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    )
                }

                item {
                    val appLockLabel = if (isAppLockConfigured) "On" else "Off"
                    val encPinLabel = if (isEncryptionPinConfigured) "Set" else "Not set"
                    SettingsCardItem(
                        icon = Icons.Default.Lock,
                        title = "Set password / PIN",
                        subtitle = "App Lock: $appLockLabel • Encryption PIN: $encPinLabel",
                        position = M3EGroupPosition.MIDDLE,
                        onClick = { showPinDialog = true },
                        testTag = "settings_card_set_pin",
                        trailingContent = {
                            Icon(
                                imageVector = Icons.Default.ChevronRight,
                                contentDescription = null,
                                tint = scheme.onSurfaceVariant.copy(alpha = 0.65f),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    )
                }

                item {
                    SettingsCardItem(
                        icon = Icons.Default.Shield,
                        title = "Hide HollowMount app",
                        subtitle = "Keep this app hidden from system launcher.",
                        position = M3EGroupPosition.BOTTOM,
                        testTag = "settings_card_hide_app",
                        trailingContent = {
                            Switch(
                                checked = settings.hideAppFromLauncher,
                                onCheckedChange = { viewModel.setHideAppFromLauncher(it) }
                            )
                        }
                    )
                }

                // Group 2: Appearance Card (without group title)
                item {
                    Spacer(modifier = Modifier.height(14.dp))
                }

                item {
                    val themeMode = when {
                        !settings.darkTheme -> if (settings.dynamicColor) "Light (Dynamic)" else "Light"
                        settings.dynamicColor -> "${settings.darkThemeSurface.title} • Dynamic"
                        else -> settings.darkThemeSurface.title
                    }
                    SettingsCardItem(
                        icon = Icons.Default.Palette,
                        title = "Appearance & Theme",
                        subtitle = "$themeMode • Folder: ${settings.customDriveName}",
                        position = M3EGroupPosition.SINGLE,
                        onClick = { activeSubSection = SettingsSection.APPEARANCE },
                        testTag = "settings_card_appearance",
                        trailingContent = {
                            Icon(
                                imageVector = Icons.Default.ChevronRight,
                                contentDescription = null,
                                tint = scheme.onSurfaceVariant.copy(alpha = 0.65f),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    )
                }

                // Group 3: System & Info Cards (without group title)
                item {
                    Spacer(modifier = Modifier.height(14.dp))
                }

                item {
                    SettingsCardItem(
                        icon = Icons.Default.Tune,
                        title = "System & Diagnostics",
                        subtitle = "Root: $rootStatus • LSPosed: ${if (isLsposedActive) "Active" else "Inactive"}",
                        position = M3EGroupPosition.TOP,
                        onClick = { activeSubSection = SettingsSection.SYSTEM_DIAGNOSTICS },
                        testTag = "settings_card_diagnostics",
                        trailingContent = {
                            Icon(
                                imageVector = Icons.Default.ChevronRight,
                                contentDescription = null,
                                tint = scheme.onSurfaceVariant.copy(alpha = 0.65f),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    )
                }

                item {
                    val availableUpdate by AppUpdater.availableUpdate.collectAsState()
                    SettingsCardItem(
                        icon = Icons.Default.Refresh,
                        title = "Check updates",
                        subtitle = if (availableUpdate != null) {
                            "Update available: v${availableUpdate!!.latestVersion}"
                        } else {
                            "Check for a new version."
                        },
                        position = M3EGroupPosition.MIDDLE,
                        onClick = { showUpdateDialog = true },
                        testTag = "settings_card_check_updates",
                        trailingContent = {
                            Icon(
                                imageVector = Icons.Default.ChevronRight,
                                contentDescription = null,
                                tint = if (availableUpdate != null) scheme.primary else scheme.onSurfaceVariant.copy(alpha = 0.65f),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    )
                }

                item {
                    SettingsCardItem(
                        icon = Icons.Default.Info,
                        title = "About",
                        subtitle = "App info, version and credits.",
                        position = M3EGroupPosition.BOTTOM,
                        onClick = { showAboutDialog = true },
                        testTag = "settings_card_about",
                        trailingContent = {
                            Icon(
                                imageVector = Icons.Default.ChevronRight,
                                contentDescription = null,
                                tint = scheme.onSurfaceVariant.copy(alpha = 0.65f),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    )
                }

                item {
                    Spacer(modifier = Modifier.height(12.dp))
                }
            }
        }
    }
    }

    if (showPinDialog) {
        var pinDialogError by remember { mutableStateOf<String?>(null) }
        var showAppLockText by remember { mutableStateOf(false) }
        var showEncPinText by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = {
                showPinDialog = false
                appLockPinInput = ""
                encryptionPinInput = ""
                pinDialogError = null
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
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.verticalScroll(rememberScrollState())
                ) {
                    if (pinDialogError != null) {
                        Text(
                            text = pinDialogError!!,
                            fontSize = 12.5.sp,
                            color = scheme.error,
                            fontFamily = JakartaFontFamily
                        )
                    }
                    // Section 1: App Lock PIN
                    Text(
                        text = "1. App Lock PIN (HollowMount Startup)",
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = scheme.onSurface,
                        fontFamily = JakartaFontFamily
                    )
                    Text(
                        text = "Locks opening the HollowMount app. Minimum 4 characters.",
                        fontSize = 12.5.sp,
                        color = scheme.onSurfaceVariant,
                        fontFamily = JakartaFontFamily
                    )
                    OutlinedTextField(
                        value = appLockPinInput,
                        onValueChange = {
                            appLockPinInput = it
                            pinDialogError = null
                        },
                        label = { Text("App Lock PIN / Password", fontFamily = JakartaFontFamily) },
                        singleLine = true,
                        visualTransformation = if (showAppLockText) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showAppLockText = !showAppLockText }) {
                                Icon(
                                    imageVector = Icons.Default.Visibility,
                                    contentDescription = if (showAppLockText) "Hide App Lock PIN" else "Show App Lock PIN",
                                    tint = if (showAppLockText) scheme.primary else scheme.onSurfaceVariant
                                )
                            }
                        },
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
                                    pinDialogError = null
                                    viewModel.postStatusMessage("App Lock PIN removed")
                                },
                                shape = RoundedCornerShape(50),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Remove Lock", fontSize = 12.5.sp, color = scheme.error, fontFamily = JakartaFontFamily)
                            }
                        }
                        Button(
                            onClick = {
                                if (appLockPinInput.length < com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.MIN_PIN_LENGTH) {
                                    pinDialogError = "App Lock PIN / Password must be at least 4 characters."
                                } else {
                                    com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.setAppLockPin(context, appLockPinInput)
                                    isAppLockConfigured = true
                                    appLockPinInput = ""
                                    pinDialogError = null
                                    viewModel.postStatusMessage("App Lock PIN saved")
                                }
                            },
                            shape = RoundedCornerShape(50),
                            modifier = Modifier.weight(1f).testTag("btn_save_app_lock_pin")
                        ) {
                            Text("Save App Lock", fontSize = 12.5.sp, fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.5f), modifier = Modifier.padding(vertical = 4.dp))

                    // Section 2: Safe Folder Encryption PIN
                    Text(
                        text = "2. Encryption PIN (Safe Folder Vault Key)",
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = scheme.onSurface,
                        fontFamily = JakartaFontFamily
                    )
                    Text(
                        text = "Derives the AES-256-GCM master key (PBKDF2-SHA256) exclusively for Safe Folder files. Minimum 4 characters.",
                        fontSize = 12.5.sp,
                        color = scheme.onSurfaceVariant,
                        fontFamily = JakartaFontFamily
                    )
                    OutlinedTextField(
                        value = encryptionPinInput,
                        onValueChange = {
                            encryptionPinInput = it
                            pinDialogError = null
                        },
                        label = { Text("Encryption PIN / Password", fontFamily = JakartaFontFamily) },
                        singleLine = true,
                        visualTransformation = if (showEncPinText) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showEncPinText = !showEncPinText }) {
                                Icon(
                                    imageVector = Icons.Default.Visibility,
                                    contentDescription = if (showEncPinText) "Hide Encryption PIN" else "Show Encryption PIN",
                                    tint = if (showEncPinText) scheme.primary else scheme.onSurfaceVariant
                                )
                            }
                        },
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
                                    pinDialogError = null
                                    viewModel.postStatusMessage("Encryption PIN reset")
                                },
                                shape = RoundedCornerShape(50),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Reset Key", fontSize = 12.5.sp, color = scheme.error, fontFamily = JakartaFontFamily)
                            }
                        }
                        Button(
                            onClick = {
                                if (encryptionPinInput.length < com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.MIN_PIN_LENGTH) {
                                    pinDialogError = "Encryption PIN / Password must be at least 4 characters."
                                } else {
                                    com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.setPin(context, encryptionPinInput)
                                    isEncryptionPinConfigured = true
                                    encryptionPinInput = ""
                                    pinDialogError = null
                                    viewModel.postStatusMessage("Safe Folder Encryption PIN saved")
                                }
                            },
                            shape = RoundedCornerShape(50),
                            modifier = Modifier.weight(1f).testTag("btn_save_pin")
                        ) {
                            Text("Save Encryption PIN", fontSize = 12.5.sp, fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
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
                        pinDialogError = null
                    }
                ) {
                    Text("Done", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                }
            }
        )
    }

    if (showUpdateDialog) {
        var updateState by remember { mutableStateOf<UpdateCheckResult>(UpdateCheckResult.Checking) }
        var retryKey by remember { mutableIntStateOf(0) }

        LaunchedEffect(retryKey) {
            updateState = UpdateCheckResult.Checking
            updateState = AppUpdater.checkLatestRelease()
        }

        val openUrl: (String) -> Unit = { url ->
            try {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Throwable) {}
        }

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
                when (val state = updateState) {
                    is UpdateCheckResult.Checking -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            modifier = Modifier.padding(vertical = 8.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
                            Column {
                                Text(
                                    "Checking GitHub releases…",
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = scheme.onSurface,
                                    fontFamily = JakartaFontFamily
                                )
                                Text(
                                    "Installed: v${BuildConfig.VERSION_NAME}",
                                    fontSize = 12.5.sp,
                                    color = scheme.onSurfaceVariant,
                                    fontFamily = JakartaFontFamily
                                )
                            }
                        }
                    }

                    is UpdateCheckResult.UpToDate -> {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                "HollowMount v${state.currentVersion}",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = scheme.primary,
                                fontFamily = JakartaFontFamily
                            )
                            Text(
                                "You are running the latest version.",
                                fontSize = 14.sp,
                                color = scheme.onSurfaceVariant,
                                fontFamily = JakartaFontFamily
                            )
                        }
                    }

                    is UpdateCheckResult.UpdateAvailable -> {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .height(220.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            Text(
                                "New Version Available: v${state.latestVersion}",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = scheme.primary,
                                fontFamily = JakartaFontFamily
                            )
                            Text(
                                buildString {
                                    append("Installed: v${state.currentVersion}")
                                    if (state.apkSizeBytes > 0L) {
                                        append(" • APK: ${android.text.format.Formatter.formatShortFileSize(context, state.apkSizeBytes)}")
                                    }
                                },
                                fontSize = 12.5.sp,
                                color = scheme.onSurfaceVariant,
                                fontFamily = JakartaFontFamily
                            )
                            if (state.changelog.isNotBlank()) {
                                HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.4f))
                                Text(
                                    state.changelog.take(1200),
                                    fontSize = 13.sp,
                                    color = scheme.onSurface,
                                    fontFamily = JakartaFontFamily
                                )
                            }
                        }
                    }

                    is UpdateCheckResult.Error -> {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                "Installed: v${BuildConfig.VERSION_NAME}",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = scheme.onSurface,
                                fontFamily = JakartaFontFamily
                            )
                            Text(
                                state.message,
                                fontSize = 13.5.sp,
                                color = scheme.onSurfaceVariant,
                                fontFamily = JakartaFontFamily
                            )
                        }
                    }
                }
            },
            dismissButton = {
                when (val state = updateState) {
                    is UpdateCheckResult.UpdateAvailable -> {
                        TextButton(onClick = { showUpdateDialog = false }) {
                            Text("Later", fontFamily = JakartaFontFamily)
                        }
                    }
                    is UpdateCheckResult.Error -> {
                        TextButton(onClick = { openUrl(state.releaseUrl) }) {
                            Text("Open Releases", fontFamily = JakartaFontFamily)
                        }
                    }
                    is UpdateCheckResult.UpToDate -> {
                        TextButton(onClick = { openUrl(state.releaseUrl) }) {
                            Text("Releases", fontFamily = JakartaFontFamily)
                        }
                    }
                    is UpdateCheckResult.Checking -> {}
                }
            },
            confirmButton = {
                when (val state = updateState) {
                    is UpdateCheckResult.UpdateAvailable -> {
                        Button(
                            onClick = {
                                openUrl(state.downloadUrl)
                                showUpdateDialog = false
                            },
                            shape = RoundedCornerShape(50),
                            modifier = Modifier.testTag("btn_download_update")
                        ) {
                            Text("Download APK", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    is UpdateCheckResult.Error -> {
                        Button(
                            onClick = { retryKey++ },
                            shape = RoundedCornerShape(50),
                            modifier = Modifier.testTag("btn_retry_update")
                        ) {
                            Text("Retry", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    else -> {
                        Button(onClick = { showUpdateDialog = false }, shape = RoundedCornerShape(50)) {
                            Text("OK", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                        }
                    }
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
                    Text("About HollowMount", fontWeight = FontWeight.Bold, fontSize = 19.sp, fontFamily = JakartaFontFamily)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "HollowMount v${BuildConfig.VERSION_NAME}",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = scheme.onSurface,
                        fontFamily = JakartaFontFamily
                    )
                    Text(
                        "Zero-leak storage isolation and encrypted virtual drive environment for modern Android.",
                        fontSize = 14.sp,
                        color = scheme.onSurfaceVariant,
                        fontFamily = JakartaFontFamily
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        "• Per-app sandbox redirect & separate drives\n• On-demand clean filesystem initialization\n• PBKDF2-HMAC-SHA256 user-derived Safe Folder\n• Full native Android sharing support",
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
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
                        text = "HollowMount Setup Guide",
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
                        title = "Enable HollowMount in LSPosed / Vector",
                        desc = "Open your Xposed manager, enable the HollowMount module, and select target apps in its scope."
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
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (enabled) scheme.onSurface else scheme.onSurfaceVariant,
                fontFamily = JakartaFontFamily
            )
            Text(
                text = description,
                fontSize = 13.sp,
                color = scheme.onSurfaceVariant,
                maxLines = 2,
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
                fontSize = 14.5.sp,
                color = scheme.onSurface,
                fontFamily = JakartaFontFamily
            )
            Text(
                text = desc,
                fontSize = 13.sp,
                color = scheme.onSurfaceVariant,
                lineHeight = 18.sp,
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
    position: M3EGroupPosition = M3EGroupPosition.SINGLE,
    onClick: (() -> Unit)? = null,
    testTag: String = "",
    trailingContent: @Composable (() -> Unit)? = null
) {
    val scheme = MaterialTheme.colorScheme
    M3EGroupedCard(
        position = position,
        onClick = onClick,
        containerColor = scheme.surface,
        modifier = Modifier.testTag(testTag)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 13.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(14.dp))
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
                    text = title,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.15).sp,
                    fontFamily = JakartaFontFamily,
                    color = scheme.onSurface
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    fontSize = 13.sp,
                    fontFamily = JakartaFontFamily,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (trailingContent != null) {
                Spacer(modifier = Modifier.width(8.dp))
                trailingContent()
            }
        }
    }
}

