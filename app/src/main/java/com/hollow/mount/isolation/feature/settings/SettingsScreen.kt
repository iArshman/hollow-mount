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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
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
import com.hollow.mount.isolation.ui.components.VercelScreenTopBar
import com.hollow.mount.isolation.ui.navigation.Motion
import com.hollow.mount.isolation.ui.viewmodel.AppViewModelProvider
import com.hollow.mount.isolation.util.AppUpdater
import com.hollow.mount.isolation.util.UpdateCheckResult
import com.hollow.mount.ui.m3e.LocalBottomDockClearance
import com.hollow.mount.ui.m3e.M3EButton
import com.hollow.mount.ui.m3e.M3EGroupPosition
import com.hollow.mount.ui.m3e.M3EGroupedCard
import com.hollow.mount.ui.m3e.M3ESectionHeader
import com.hollow.mount.ui.m3e.rememberReducedMotionEnabled
import com.hollow.mount.ui.theme.JakartaFontFamily

private enum class SettingsSection(
    val title: String,
    val subtitle: String,
    val icon: ImageVector
) {
    ENCRYPTED_VAULT(
        title = "Drive Encryption",
        subtitle = "Lock your private drive with a password",
        icon = Icons.Default.Lock
    ),
    PORTAL_FOLDER(
        title = "Shared Phone Folder",
        subtitle = "Share one folder with normal phone apps",
        icon = Icons.Default.Folder
    ),
    APPEARANCE(
        title = "Appearance & Folder",
        subtitle = "Theme, colors & private folder name",
        icon = Icons.Default.Palette
    )
}

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel = viewModel(factory = AppViewModelProvider.Factory),
    initialSection: String? = null,
    onBack: (() -> Unit)? = null,
    onOpenDiagnostics: () -> Unit = {},
    onOpenSetup: () -> Unit = {}
) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val reducedMotion = rememberReducedMotionEnabled()
    val dockClearance = LocalBottomDockClearance.current
    val isLsposedActive by viewModel.isLsposedActive.collectAsState()
    val hookStatus by viewModel.hookStatus.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val rootStatus by viewModel.rootStatus.collectAsState()
    val encryptedVaultState by viewModel.encryptedVaultState.collectAsState()
    val portalStatus by viewModel.portalStatus.collectAsState()

    var activeSubSection by remember(initialSection) {
        mutableStateOf(
            when (initialSection) {
                "ENCRYPTED_VAULT" -> SettingsSection.ENCRYPTED_VAULT
                "PORTAL_FOLDER" -> SettingsSection.PORTAL_FOLDER
                "APPEARANCE" -> SettingsSection.APPEARANCE
                else -> null
            }
        )
    }
    var showPinDialog by remember { mutableStateOf(false) }
    var appLockPinInput by remember { mutableStateOf("") }
    var encryptionPinInput by remember { mutableStateOf("") }
    var isAppLockConfigured by remember {
        mutableStateOf(com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.isAppLockConfigured(context))
    }
    var isEncryptionPinConfigured by remember {
        mutableStateOf(com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.isPinConfigured(context))
    }
    var confirmRemoveAppLock by remember { mutableStateOf(false) }
    var confirmResetEncryptionPin by remember { mutableStateOf(false) }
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
            Motion.sharedAxisEnter(forward, reducedMotion) togetherWith
                Motion.sharedAxisExit(forward, reducedMotion)
        },
        label = "settings_sub_transition"
    ) { currentSub ->
    if (currentSub != null) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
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
                    .widthIn(max = 720.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(top = 12.dp, bottom = dockClearance + 24.dp)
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

                    SettingsSection.PORTAL_FOLDER -> {
                        item {
                            PortalFolderManagementCards(
                                settings = settings,
                                portalStatus = portalStatus,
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
                                    M3ESectionHeader(title = "Theme")
                                    Spacer(modifier = Modifier.height(8.dp))
                                    ToggleRow(
                                        title = "Dark mode",
                                        description = "Use dark colors across the app",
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
                                                    borderColor = if (selected) scheme.primary else scheme.outlineVariant.copy(alpha = 0.35f),
                                                    onClick = { viewModel.setDarkThemeSurface(preset) },
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .defaultMinSize(minHeight = 56.dp)
                                                        .semantics {
                                                            this.role = Role.RadioButton
                                                            this.selected = selected
                                                        }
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
                                        title = "Wallpaper colors",
                                        description = "Match theme colors to your wallpaper",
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
                                        text = "Private Folder Name",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.5.sp,
                                        fontFamily = JakartaFontFamily,
                                        color = scheme.onSurface
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = "Hidden at /data/local/${settings.customDriveName} and kept safe if you uninstall.",
                                        fontSize = 12.5.sp,
                                        color = scheme.onSurfaceVariant,
                                        fontFamily = JakartaFontFamily
                                    )
                                    val submitFolderName: () -> Unit = {
                                        val trimmed = folderNameInput.trim()
                                        if (trimmed.isEmpty() || trimmed == "." || trimmed == ".." ||
                                            '/' in trimmed || '\\' in trimmed || '\u0000' in trimmed
                                        ) {
                                            folderNameError = "Use a single folder name without slashes or dots."
                                        } else {
                                            folderNameError = null
                                            viewModel.renameHollowMountFolder(trimmed)
                                        }
                                    }
                                    OutlinedTextField(
                                        value = folderNameInput,
                                        onValueChange = {
                                            folderNameInput = it
                                            folderNameError = null
                                        },
                                        label = { Text("Folder name (e.g. .HollowMount)", fontFamily = JakartaFontFamily) },
                                        singleLine = true,
                                        isError = folderNameError != null,
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                        keyboardActions = KeyboardActions(onDone = { submitFolderName() }),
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
                                            onClick = submitFolderName,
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
                }
            }
        }
    } else {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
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
                    .widthIn(max = 720.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                contentPadding = PaddingValues(top = 8.dp, bottom = dockClearance + 24.dp)
            ) {
                // Group 1: Privacy & Lock
                item {
                    val encBadge = when {
                        encryptedVaultState.isMounted -> "Unlocked • Private drive active"
                        encryptedVaultState.isRecoveryAvailable -> "Encrypted drive found • Tap to unlock"
                        encryptedVaultState.requiresRebootPin -> "Locked • Enter password after restart"
                        encryptedVaultState.isEnabledInSettings -> "Locked • Files hidden safely"
                        else -> "Off • Lock your private drive"
                    }
                    SettingsCardItem(
                        icon = Icons.Default.Storage,
                        title = "Drive Encryption",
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
                    val portalBadge = when {
                        portalStatus.isMounted -> "Active • ${portalStatus.phoneVisiblePath}"
                        portalStatus.vaultLocked -> "Locked • Unlock drive to open"
                        portalStatus.enabled -> "Paused • Tap to reconnect"
                        else -> "Off • Share one folder with phone"
                    }
                    SettingsCardItem(
                        icon = Icons.Default.Folder,
                        title = "Shared Phone Folder",
                        subtitle = portalBadge,
                        position = M3EGroupPosition.MIDDLE,
                        onClick = { activeSubSection = SettingsSection.PORTAL_FOLDER },
                        testTag = "settings_card_portal_folder",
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
                        title = "PIN & App Lock",
                        subtitle = "App Lock: $appLockLabel • Safe Folder: $encPinLabel",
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
                        title = "Hide App Icon",
                        subtitle = "Hide from your phone's app drawer",
                        position = M3EGroupPosition.BOTTOM,
                        onClick = { viewModel.setHideAppFromLauncher(!settings.hideAppFromLauncher) },
                        testTag = "settings_card_hide_app",
                        trailingContent = {
                            Switch(
                                checked = settings.hideAppFromLauncher,
                                onCheckedChange = null
                            )
                        }
                    )
                }

                // Group 2: Appearance
                item {
                    Spacer(modifier = Modifier.height(14.dp))
                }

                item {
                    val themeMode = when {
                        !settings.darkTheme -> if (settings.dynamicColor) "Light • Dynamic" else "Light"
                        settings.dynamicColor -> "${settings.darkThemeSurface.title} • Dynamic"
                        else -> settings.darkThemeSurface.title
                    }
                    SettingsCardItem(
                        icon = Icons.Default.Palette,
                        title = "Appearance & Folder",
                        subtitle = "$themeMode • ${settings.customDriveName}",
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

                // Group 3: Updates, Guide, Logger & About
                item {
                    Spacer(modifier = Modifier.height(14.dp))
                }

                item {
                    val availableUpdate by AppUpdater.availableUpdate.collectAsState()
                    SettingsCardItem(
                        icon = Icons.Default.Refresh,
                        title = "Check Updates",
                        subtitle = if (availableUpdate != null) {
                            "Update available: v${availableUpdate!!.latestVersion}"
                        } else {
                            "Check for a newer version"
                        },
                        position = M3EGroupPosition.TOP,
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
                        icon = Icons.Default.HelpOutline,
                        title = "Guide",
                        subtitle = if (isLsposedActive) "Setup steps & status • Active" else "How to set up & check status",
                        position = M3EGroupPosition.MIDDLE,
                        onClick = onOpenSetup,
                        testTag = "btn_open_setup_guide",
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
                        icon = Icons.Default.Terminal,
                        title = "Logger",
                        subtitle = "Activity logs & active mounts",
                        position = M3EGroupPosition.MIDDLE,
                        onClick = onOpenDiagnostics,
                        testTag = "nav_mounts",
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
                        icon = Icons.Default.Info,
                        title = "About",
                        subtitle = "Version ${BuildConfig.VERSION_NAME} • App info",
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

        val saveAppLockPin: () -> Unit = {
            if (appLockPinInput.length < com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.MIN_PIN_LENGTH) {
                pinDialogError = "App Lock PIN / Password must be at least 4 characters."
            } else {
                com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.setAppLockPin(context, appLockPinInput)
                isAppLockConfigured = true
                appLockPinInput = ""
                pinDialogError = null
                viewModel.postStatusMessage("App Lock PIN saved")
            }
        }
        val saveEncryptionPin: () -> Unit = {
            if (encryptionPinInput.length < com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.MIN_PIN_LENGTH) {
                pinDialogError = "Encryption PIN / Password must be at least 4 characters."
            } else {
                com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.setPin(context, encryptionPinInput)
                isEncryptionPinConfigured = true
                encryptionPinInput = ""
                pinDialogError = null
                viewModel.postStatusMessage("Safe Folder Encryption PIN saved")
            }
        }

        AlertDialog(
            onDismissRequest = {
                showPinDialog = false
                appLockPinInput = ""
                encryptionPinInput = ""
                pinDialogError = null
            },
            shape = RoundedCornerShape(24.dp),
            containerColor = scheme.surfaceContainerHigh,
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
                    Text("PIN & App Lock", fontWeight = FontWeight.Bold, fontSize = 18.sp, fontFamily = JakartaFontFamily)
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
                    Text(
                        text = "App Lock",
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = scheme.onSurface,
                        fontFamily = JakartaFontFamily
                    )
                    Text(
                        text = "Ask for a PIN whenever you open Hollow Mount.",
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
                        label = { Text("New PIN or password (4+ chars)", fontFamily = JakartaFontFamily) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(onDone = { saveAppLockPin() }),
                        visualTransformation = if (showAppLockText) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showAppLockText = !showAppLockText }) {
                                Icon(
                                    imageVector = if (showAppLockText) Icons.Default.VisibilityOff else Icons.Default.Visibility,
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
                            M3EButton(
                                onClick = { confirmRemoveAppLock = true },
                                containerColor = scheme.errorContainer,
                                contentColor = scheme.onErrorContainer,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Remove", fontSize = 12.5.sp, fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        M3EButton(
                            onClick = saveAppLockPin,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier.weight(1f).testTag("btn_save_app_lock_pin")
                        ) {
                            Text("Save", fontSize = 12.5.sp, fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.5f), modifier = Modifier.padding(vertical = 4.dp))

                    Text(
                        text = "Safe Folder PIN",
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = scheme.onSurface,
                        fontFamily = JakartaFontFamily
                    )
                    Text(
                        text = "Protects files stored inside the Safe tab.",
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
                        label = { Text("New PIN or password (4+ chars)", fontFamily = JakartaFontFamily) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(onDone = { saveEncryptionPin() }),
                        visualTransformation = if (showEncPinText) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showEncPinText = !showEncPinText }) {
                                Icon(
                                    imageVector = if (showEncPinText) Icons.Default.VisibilityOff else Icons.Default.Visibility,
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
                            M3EButton(
                                onClick = { confirmResetEncryptionPin = true },
                                containerColor = scheme.errorContainer,
                                contentColor = scheme.onErrorContainer,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Reset", fontSize = 12.5.sp, fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        M3EButton(
                            onClick = saveEncryptionPin,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier.weight(1f).testTag("btn_save_pin")
                        ) {
                            Text("Save", fontSize = 12.5.sp, fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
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
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Text("Done", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                }
            }
        )
    }

    if (confirmRemoveAppLock) {
        AlertDialog(
            onDismissRequest = { confirmRemoveAppLock = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = scheme.surfaceContainerHigh,
            title = {
                Text("Remove App Lock?", fontWeight = FontWeight.Bold, fontSize = 18.sp, fontFamily = JakartaFontFamily)
            },
            text = {
                Text(
                    "Anyone with access to your phone will be able to open Hollow Mount without a PIN.",
                    fontSize = 13.5.sp,
                    color = scheme.onSurfaceVariant,
                    fontFamily = JakartaFontFamily
                )
            },
            dismissButton = {
                TextButton(
                    onClick = { confirmRemoveAppLock = false },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Text("Keep Lock", fontFamily = JakartaFontFamily)
                }
            },
            confirmButton = {
                M3EButton(
                    onClick = {
                        com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.clearAppLockPin(context)
                        isAppLockConfigured = false
                        appLockPinInput = ""
                        confirmRemoveAppLock = false
                        viewModel.postStatusMessage("App Lock PIN removed")
                    },
                    containerColor = scheme.error,
                    contentColor = scheme.onError
                ) {
                    Text("Remove Lock", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                }
            }
        )
    }

    if (confirmResetEncryptionPin) {
        AlertDialog(
            onDismissRequest = { confirmResetEncryptionPin = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = scheme.surfaceContainerHigh,
            title = {
                Text("Reset Safe Folder Key?", fontWeight = FontWeight.Bold, fontSize = 18.sp, fontFamily = JakartaFontFamily)
            },
            text = {
                Text(
                    "Resetting clears the active Safe Folder encryption key reference. Set a new Encryption PIN before decrypting or adding files.",
                    fontSize = 13.5.sp,
                    color = scheme.onSurfaceVariant,
                    fontFamily = JakartaFontFamily
                )
            },
            dismissButton = {
                TextButton(
                    onClick = { confirmResetEncryptionPin = false },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Text("Cancel", fontFamily = JakartaFontFamily)
                }
            },
            confirmButton = {
                M3EButton(
                    onClick = {
                        com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.clearPin(context)
                        isEncryptionPinConfigured = false
                        encryptionPinInput = ""
                        confirmResetEncryptionPin = false
                        viewModel.postStatusMessage("Encryption PIN reset")
                    },
                    containerColor = scheme.error,
                    contentColor = scheme.onError
                ) {
                    Text("Reset Key", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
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
            } catch (_: Throwable) {
                viewModel.postStatusMessage("Unable to open link — no browser installed.")
            }
        }

        AlertDialog(
            onDismissRequest = { showUpdateDialog = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = scheme.surfaceContainerHigh,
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
                                "Hollow Mount v${state.currentVersion}",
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
                                .heightIn(max = 260.dp)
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
                        TextButton(
                            onClick = { showUpdateDialog = false },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text("Later", fontFamily = JakartaFontFamily)
                        }
                    }
                    is UpdateCheckResult.Error -> {
                        TextButton(
                            onClick = { openUrl(state.releaseUrl) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text("Open Releases", fontFamily = JakartaFontFamily)
                        }
                    }
                    is UpdateCheckResult.UpToDate -> {
                        TextButton(
                            onClick = { openUrl(state.releaseUrl) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text("Releases", fontFamily = JakartaFontFamily)
                        }
                    }
                    is UpdateCheckResult.Checking -> {}
                }
            },
            confirmButton = {
                when (val state = updateState) {
                    is UpdateCheckResult.UpdateAvailable -> {
                        M3EButton(
                            onClick = {
                                openUrl(state.downloadUrl)
                                showUpdateDialog = false
                            },
                            modifier = Modifier.testTag("btn_download_update")
                        ) {
                            Text("Download APK", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    is UpdateCheckResult.Error -> {
                        M3EButton(
                            onClick = { retryKey++ },
                            modifier = Modifier.testTag("btn_retry_update")
                        ) {
                            Text("Retry", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    else -> {
                        M3EButton(onClick = { showUpdateDialog = false }) {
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
            containerColor = scheme.surfaceContainerHigh,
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
                    Text("About Hollow Mount", fontWeight = FontWeight.Bold, fontSize = 19.sp, fontFamily = JakartaFontFamily)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "Hollow Mount v${BuildConfig.VERSION_NAME}",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = scheme.onSurface,
                        fontFamily = JakartaFontFamily
                    )
                    Text(
                        "Private app storage and locked folders for Android.",
                        fontSize = 14.sp,
                        color = scheme.onSurfaceVariant,
                        fontFamily = JakartaFontFamily
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        "• Keep selected apps in their own private storage\n• Optional password-locked private drive\n• Locked Safe Folder for private photos and notes\n• Built-in file browser and viewer",
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        color = scheme.onSurfaceVariant,
                        fontFamily = JakartaFontFamily
                    )
                }
            },
            confirmButton = {
                M3EButton(onClick = { showAboutDialog = false }) {
                    Text("Close", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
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
            .clip(RoundedCornerShape(12.dp))
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onChange
            )
            .defaultMinSize(minHeight = 48.dp)
            .padding(vertical = 8.dp)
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
            onCheckedChange = null,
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
                .defaultMinSize(minHeight = 56.dp)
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

