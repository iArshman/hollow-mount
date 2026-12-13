package com.hollow.mount

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hollow.mount.isolation.feature.apps.AppsScreen
import com.hollow.mount.isolation.feature.files.FilesScreen
import com.hollow.mount.isolation.feature.onboarding.OnboardingScreen
import com.hollow.mount.isolation.feature.settings.SettingsScreen
import com.hollow.mount.isolation.feature.settings.SettingsViewModel
import com.hollow.mount.isolation.feature.terminal.MountTerminalScreen
import com.hollow.mount.isolation.feature.vault.VaultScreen
import com.hollow.mount.isolation.ui.components.HollowDynamicEmblem
import com.hollow.mount.isolation.ui.navigation.Motion
import com.hollow.mount.isolation.ui.viewmodel.AppViewModelProvider
import com.hollow.mount.ui.m3e.LocalBottomDockClearance
import com.hollow.mount.ui.m3e.M3EButton
import com.hollow.mount.ui.m3e.M3EFloatingExpandableNavBar
import com.hollow.mount.ui.m3e.M3EFloatingNavItem
import com.hollow.mount.ui.m3e.M3ETonalIconButton
import com.hollow.mount.ui.m3e.rememberReducedMotionEnabled
import com.hollow.mount.ui.theme.IsoVaultTheme
import com.hollow.mount.ui.theme.JakartaFontFamily

enum class NavDestination(val label: String) {
    APPS("Home"),
    FILES("Files"),
    VAULT("Safe"),
    SETTINGS("Settings"),
    MOUNTS("Mount Terminal")
}

class MainActivity : ComponentActivity() {
    companion object {
        @Volatile
        private var xposedSelfHookVerified: Boolean = false

        @androidx.annotation.Keep
        @JvmStatic
        fun markLsposedModuleActiveFromHook() {
            xposedSelfHookVerified = true
        }

        @androidx.annotation.Keep
        @JvmStatic
        fun isLsposedModuleActiveReal(): Boolean {
            return xposedSelfHookVerified
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val viewModel: SettingsViewModel = viewModel(factory = AppViewModelProvider.Factory)
            val settings by viewModel.settings.collectAsState()
            IsoVaultTheme(
                darkTheme = settings.darkTheme,
                darkSurface = settings.darkThemeSurface,
                dynamicColor = settings.dynamicColor
            ) {
                MainAppContainer(viewModel = viewModel)
            }
        }
    }
}

@Composable
fun MainAppContainer(viewModel: SettingsViewModel = viewModel(factory = AppViewModelProvider.Factory)) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val reducedMotion = rememberReducedMotionEnabled()

    var isUnlocked by remember {
        mutableStateOf(
            !com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.isAppLockConfigured(context) ||
                com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.isAppUnlocked()
        )
    }
    var unlockInput by remember { mutableStateOf("") }
    var unlockError by remember { mutableStateOf<String?>(null) }
    var showUnlockPin by remember { mutableStateOf(false) }
    var backgroundedAtMs by remember { mutableLongStateOf(0L) }
    var lastDiagRefreshMs by remember { mutableLongStateOf(0L) }
    val lifecycleOwner = LocalLifecycleOwner.current

    var currentScreen by remember { mutableStateOf(NavDestination.APPS) }
    var initialSettingsSection by remember { mutableStateOf<String?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    val settings by viewModel.settings.collectAsState()
    val isLsposedActive by viewModel.isLsposedActive.collectAsState()
    val rootStatus by viewModel.rootStatus.collectAsState()
    val statusMessage by viewModel.statusMessage.collectAsState()
    val encryptedVaultState by viewModel.encryptedVaultState.collectAsState()
    val portalStatus by viewModel.portalStatus.collectAsState()
    var showVaultUnlockDialog by remember { mutableStateOf(false) }
    var showSetupGuide by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    backgroundedAtMs = System.currentTimeMillis()
                }
                Lifecycle.Event.ON_START -> {
                    val now = System.currentTimeMillis()
                    val elapsed = if (backgroundedAtMs > 0L) now - backgroundedAtMs else 0L
                    val wasBackgrounded = backgroundedAtMs > 0L
                    backgroundedAtMs = 0L
                    if (elapsed > 30_000L &&
                        com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.isAppLockConfigured(context)
                    ) {
                        com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.lockApp()
                        isUnlocked = false
                    } else if (isUnlocked && wasBackgrounded && (now - lastDiagRefreshMs) > 1_500L) {
                        lastDiagRefreshMs = now
                        viewModel.refreshDiagnostics()
                        com.hollow.mount.isolation.mount.PortalFolderManager.syncWithCurrentStateAsync(context)
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(isUnlocked) {
        if (isUnlocked) {
            lastDiagRefreshMs = System.currentTimeMillis()
            viewModel.refreshDiagnostics()
            viewModel.checkRoot()
            com.hollow.mount.isolation.util.AppUpdater.checkInBackgroundAndNotify(context)
        }
    }

    LaunchedEffect(statusMessage) {
        statusMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusMessage()
        }
    }

    if (!isUnlocked) {
        val attemptUnlock = {
            if (com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.verifyAndUnlockApp(context, unlockInput)) {
                isUnlocked = true
                unlockInput = ""
                unlockError = null
            } else {
                val rem = com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider
                    .getRemainingCooldownSeconds(context, isAppLock = true)
                unlockError = if (rem > 0L) {
                    "Too many wrong attempts. Try again in ${rem}s."
                } else {
                    "Incorrect App Lock PIN or password"
                }
            }
        }

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = scheme.background
        ) { innerPadding ->
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(horizontal = 24.dp)
            ) {
                Card(
                    shape = RoundedCornerShape(28.dp),
                    colors = CardDefaults.cardColors(containerColor = scheme.surfaceContainer),
                    modifier = Modifier
                        .widthIn(max = 460.dp)
                        .fillMaxWidth()
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp)
                    ) {
                        HollowDynamicEmblem(
                            iconTheme = com.hollow.mount.isolation.model.HollowIconTheme.OBSIDIAN_MINIMAL,
                            size = 48.dp
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = "Hollow Mount Locked",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.3).sp,
                            fontFamily = JakartaFontFamily,
                            color = scheme.onSurface
                        )
                        Text(
                            text = "Enter your PIN or password to continue",
                            fontSize = 14.sp,
                            fontFamily = JakartaFontFamily,
                            color = scheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp, bottom = 18.dp)
                        )
                        OutlinedTextField(
                            value = unlockInput,
                            onValueChange = {
                                unlockInput = it
                                unlockError = null
                            },
                            label = { Text("PIN / Password", fontSize = 13.5.sp, fontFamily = JakartaFontFamily) },
                            singleLine = true,
                            isError = unlockError != null,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Password,
                                imeAction = ImeAction.Done
                            ),
                            keyboardActions = KeyboardActions(
                                onDone = { attemptUnlock() }
                            ),
                            visualTransformation = if (showUnlockPin) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(onClick = { showUnlockPin = !showUnlockPin }) {
                                    Icon(
                                        imageVector = if (showUnlockPin) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = if (showUnlockPin) "Hide PIN" else "Show PIN",
                                        tint = if (showUnlockPin) scheme.primary else scheme.onSurfaceVariant
                                    )
                                }
                            },
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("input_app_unlock_pin")
                        )
                        if (unlockError != null) {
                            Text(
                                text = unlockError!!,
                                fontSize = 13.sp,
                                color = scheme.error,
                                fontFamily = JakartaFontFamily,
                                modifier = Modifier.padding(top = 8.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(18.dp))
                        M3EButton(
                            onClick = attemptUnlock,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("btn_app_unlock")
                        ) {
                            Text(
                                text = "Unlock",
                                fontSize = 15.sp,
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

    if (!settings.onboardingCompleted) {
        OnboardingScreen(
            viewModel = viewModel,
            initialPage = 0,
            onContinue = { viewModel.setOnboardingCompleted(true) }
        )
        return
    }

    if (showSetupGuide) {
        OnboardingScreen(
            viewModel = viewModel,
            initialPage = 2,
            onDismiss = { showSetupGuide = false },
            onContinue = { showSetupGuide = false }
        )
        return
    }

    BackHandler(enabled = currentScreen != NavDestination.APPS) {
        currentScreen = if (currentScreen == NavDestination.MOUNTS) {
            NavDestination.SETTINGS
        } else {
            initialSettingsSection = null
            NavDestination.APPS
        }
    }

    val compactNavItems = remember {
        listOf(
            M3EFloatingNavItem(
                route = NavDestination.APPS,
                label = "Home",
                selectedIcon = Icons.Filled.Home,
                unselectedIcon = Icons.Outlined.Home,
                testTag = "nav_pill_home"
            ),
            M3EFloatingNavItem(
                route = NavDestination.FILES,
                label = "Files",
                selectedIcon = Icons.Filled.Folder,
                unselectedIcon = Icons.Filled.Folder,
                testTag = "nav_pill_files"
            ),
            M3EFloatingNavItem(
                route = NavDestination.SETTINGS,
                label = "Settings",
                selectedIcon = Icons.Filled.Settings,
                unselectedIcon = Icons.Outlined.Settings,
                testTag = "nav_pill_settings"
            )
        )
    }

    val railNavItems = remember {
        compactNavItems + M3EFloatingNavItem(
            route = NavDestination.VAULT,
            label = "Safe",
            selectedIcon = Icons.Filled.Lock,
            unselectedIcon = Icons.Filled.Lock,
            testTag = "nav_rail_vault"
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp
        val showBottomDock = !useRail &&
            currentScreen != NavDestination.MOUNTS &&
            currentScreen != NavDestination.VAULT

        CompositionLocalProvider(
            LocalBottomDockClearance provides if (showBottomDock) 88.dp else 20.dp
        ) {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                containerColor = scheme.background,
                contentWindowInsets = WindowInsets.navigationBars,
                snackbarHost = {
                    Box(
                        modifier = Modifier.padding(
                            bottom = if (showBottomDock) 82.dp else 12.dp
                        )
                    ) {
                        SnackbarHost(snackbarHostState)
                    }
                },
                topBar = {
                    if (currentScreen == NavDestination.APPS) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(scheme.background)
                                .statusBarsPadding()
                                .padding(horizontal = 16.dp, vertical = 10.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                HollowDynamicEmblem(
                                    iconTheme = com.hollow.mount.isolation.model.HollowIconTheme.OBSIDIAN_MINIMAL,
                                    size = 32.dp
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = "Hollow Mount",
                                    fontSize = 21.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = (-0.35).sp,
                                    fontFamily = JakartaFontFamily,
                                    color = scheme.onBackground
                                )
                            }
                            if (!useRail) {
                                M3ETonalIconButton(
                                    onClick = { currentScreen = NavDestination.VAULT },
                                    icon = Icons.Default.Lock,
                                    contentDescription = "Open Safe Folder",
                                    size = 42.dp,
                                    iconSize = 19.dp,
                                    modifier = Modifier.testTag("btn_top_safe_folder")
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(scheme.background)
                        .padding(innerPadding)
                ) {
                    if (useRail && currentScreen != NavDestination.MOUNTS) {
                        NavigationRail(
                            containerColor = scheme.surfaceContainerLow,
                            contentColor = scheme.onSurface,
                            modifier = Modifier
                                .fillMaxHeight()
                                .statusBarsPadding()
                        ) {
                            Spacer(modifier = Modifier.height(12.dp))
                            railNavItems.forEach { item ->
                                val selected = currentScreen == item.route
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = {
                                        if (item.route != NavDestination.SETTINGS) {
                                            initialSettingsSection = null
                                        }
                                        currentScreen = item.route
                                    },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                            contentDescription = null
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = item.label,
                                            fontSize = 12.sp,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            fontFamily = JakartaFontFamily
                                        )
                                    },
                                    modifier = if (item.testTag != null) Modifier.testTag(item.testTag) else Modifier
                                )
                            }
                        }
                        VerticalDivider(
                            thickness = 0.75.dp,
                            color = scheme.outlineVariant.copy(alpha = 0.45f)
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    ) {
                        AnimatedContent(
                            targetState = currentScreen,
                            transitionSpec = {
                                val forward = targetState.ordinal >= initialState.ordinal
                                Motion.sharedAxisEnter(forward, reducedMotion)
                                    .togetherWith(Motion.sharedAxisExit(forward, reducedMotion))
                            },
                            label = "nav_animated_content"
                        ) { screen ->
                            when (screen) {
                                NavDestination.APPS -> AppsScreen(
                                    vaultState = encryptedVaultState,
                                    portalStatus = portalStatus,
                                    isLsposedActive = isLsposedActive,
                                    rootStatus = rootStatus,
                                    onLockVault = {
                                        viewModel.lockEncryptedContainer(requirePinNextUnlock = false)
                                    },
                                    onUnlockVaultQuick = {
                                        viewModel.unlockEncryptedContainerQuick(
                                            onNeedsPassphrase = { showVaultUnlockDialog = true }
                                        )
                                    },
                                    onConfigureEncryptedVault = {
                                        initialSettingsSection = "ENCRYPTED_VAULT"
                                        currentScreen = NavDestination.SETTINGS
                                    },
                                    onConfigurePortal = {
                                        initialSettingsSection = "PORTAL_FOLDER"
                                        currentScreen = NavDestination.SETTINGS
                                    },
                                    onTogglePortal = { enabled ->
                                        viewModel.setPortalFolderEnabled(enabled)
                                    },
                                    onOpenSetup = {
                                        showSetupGuide = true
                                    },
                                    onBack = null,
                                    onNavigateToFiles = { currentScreen = NavDestination.FILES }
                                )
                                NavDestination.FILES -> FilesScreen(
                                    initialTab = 0,
                                    onNavigateToApps = null
                                )
                                NavDestination.VAULT -> VaultScreen(
                                    onBack = if (useRail) null else { -> currentScreen = NavDestination.APPS }
                                )
                                NavDestination.MOUNTS -> MountTerminalScreen(
                                    viewModel = viewModel,
                                    onBack = { currentScreen = NavDestination.SETTINGS }
                                )
                                NavDestination.SETTINGS -> SettingsScreen(
                                    viewModel = viewModel,
                                    initialSection = initialSettingsSection,
                                    onBack = null,
                                    onOpenDiagnostics = { currentScreen = NavDestination.MOUNTS },
                                    onOpenSetup = { showSetupGuide = true }
                                )
                            }
                        }

                        if (showBottomDock) {
                            M3EFloatingExpandableNavBar(
                                items = compactNavItems,
                                selectedRoute = currentScreen,
                                onSelect = { dest ->
                                    if (dest != NavDestination.SETTINGS) {
                                        initialSettingsSection = null
                                    }
                                    currentScreen = dest
                                },
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(bottom = 12.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showVaultUnlockDialog) {
        com.hollow.mount.isolation.feature.settings.VaultPassphraseUnlockDialog(
            title = if (encryptedVaultState.isRecoveryAvailable) "Restore Encrypted Drive" else "Unlock Private Drive",
            subtitle = if (encryptedVaultState.requiresRebootPin) {
                "Phone restarted — enter your Drive password to unlock."
            } else {
                "Enter your Drive password to unlock your private files."
            },
            onDismiss = { showVaultUnlockDialog = false },
            onSubmit = { pass ->
                showVaultUnlockDialog = false
                viewModel.unlockEncryptedContainerWithPassphrase(pass)
            }
        )
    }
}
