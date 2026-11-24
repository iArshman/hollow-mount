package com.hollow.mount

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hollow.mount.isolation.feature.apps.AppsScreen
import com.hollow.mount.isolation.feature.files.FilesScreen
import com.hollow.mount.isolation.feature.settings.SettingsScreen
import com.hollow.mount.isolation.feature.settings.SettingsViewModel
import com.hollow.mount.isolation.feature.terminal.MountTerminalScreen
import com.hollow.mount.isolation.ui.components.HollowDynamicEmblem
import com.hollow.mount.isolation.ui.navigation.Motion
import com.hollow.mount.isolation.ui.viewmodel.AppViewModelProvider
import com.hollow.mount.ui.theme.IsoVaultTheme
import com.hollow.mount.ui.theme.JakartaFontFamily

enum class NavDestination(val label: String) {
    APPS("Storage Isolate"),
    FILES("File Manager"),
    SETTINGS("Settings"),
    MOUNTS("Mount Terminal")
}

class MainActivity : ComponentActivity() {
    companion object {
        @JvmStatic
        fun isLsposedModuleActiveReal(): Boolean {
            return false // Hooked by StorageIsolationHook on Companion and outer MainActivity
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
                dynamicColor = settings.dynamicColor
            ) {
                MainAppContainer(viewModel = viewModel)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainAppContainer(viewModel: SettingsViewModel = viewModel(factory = AppViewModelProvider.Factory)) {
    val scheme = MaterialTheme.colorScheme
    val context = androidx.compose.ui.platform.LocalContext.current
    var isUnlocked by remember {
        mutableStateOf(
            !com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.isAppLockConfigured(context) ||
                com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.isAppUnlocked()
        )
    }
    var unlockInput by remember { mutableStateOf("") }
    var unlockError by remember { mutableStateOf<String?>(null) }

    var currentScreen by remember { mutableStateOf(NavDestination.APPS) }
    val snackbarHostState = remember { SnackbarHostState() }
    val statusMessage by viewModel.statusMessage.collectAsState()
    val encryptedVaultState by viewModel.encryptedVaultState.collectAsState()
    var showVaultUnlockDialog by remember { mutableStateOf(false) }

    LaunchedEffect(statusMessage) {
        statusMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusMessage()
        }
    }

    if (!isUnlocked) {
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
                androidx.compose.material3.Card(
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
                    colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = scheme.surface),
                    border = androidx.compose.foundation.BorderStroke(1.dp, scheme.outlineVariant),
                    modifier = Modifier.fillMaxSize(fraction = 0.95f).padding(vertical = 80.dp)
                ) {
                    androidx.compose.foundation.layout.Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp)
                    ) {
                        HollowDynamicEmblem(
                            iconTheme = com.hollow.mount.isolation.model.HollowIconTheme.OBSIDIAN_MINIMAL,
                            size = 56.dp
                        )
                        androidx.compose.foundation.layout.Spacer(modifier = Modifier.padding(top = 16.dp))
                        Text(
                            text = "Hollow Mount Locked",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = JakartaFontFamily,
                            color = scheme.onSurface
                        )
                        Text(
                            text = "Enter your PIN or password to unlock",
                            fontSize = 13.sp,
                            fontFamily = JakartaFontFamily,
                            color = scheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp, bottom = 20.dp)
                        )
                        androidx.compose.material3.OutlinedTextField(
                            value = unlockInput,
                            onValueChange = {
                                unlockInput = it
                                unlockError = null
                            },
                            label = { Text("PIN / Password", fontFamily = JakartaFontFamily) },
                            singleLine = true,
                            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .padding(horizontal = 8.dp)
                                .testTag("input_app_unlock_pin")
                        )
                        if (unlockError != null) {
                            Text(
                                text = unlockError!!,
                                fontSize = 12.sp,
                                color = scheme.error,
                                fontFamily = JakartaFontFamily,
                                modifier = Modifier.padding(top = 8.dp)
                            )
                        }
                        androidx.compose.foundation.layout.Spacer(modifier = Modifier.padding(top = 16.dp))
                        androidx.compose.material3.Button(
                            onClick = {
                                if (com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.verifyAndUnlockApp(context, unlockInput)) {
                                    isUnlocked = true
                                    unlockInput = ""
                                    unlockError = null
                                } else {
                                    unlockError = "Incorrect App Lock PIN or password"
                                }
                            },
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(50),
                            modifier = Modifier.testTag("btn_app_unlock")
                        ) {
                            Text(
                                text = "Unlock Hollow Mount",
                                fontFamily = JakartaFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }
        return
    }

    BackHandler(enabled = currentScreen != NavDestination.APPS) {
        currentScreen = if (currentScreen == NavDestination.MOUNTS) {
            NavDestination.SETTINGS
        } else {
            NavDestination.APPS
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = scheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        HollowDynamicEmblem(
                            iconTheme = com.hollow.mount.isolation.model.HollowIconTheme.OBSIDIAN_MINIMAL,
                            size = 34.dp
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "Hollow Mount",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = JakartaFontFamily,
                            color = scheme.onBackground
                        )
                    }
                },
                actions = {
                    if (encryptedVaultState.isEnabledInSettings || encryptedVaultState.containerExistsOnDisk) {
                        val isMounted = encryptedVaultState.isMounted
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = if (isMounted) scheme.primaryContainer else scheme.errorContainer,
                            border = BorderStroke(
                                1.dp,
                                if (isMounted) scheme.primary.copy(alpha = 0.4f) else scheme.error.copy(alpha = 0.4f)
                            ),
                            modifier = Modifier
                                .padding(end = 4.dp)
                                .clickable {
                                    if (isMounted) {
                                        viewModel.lockEncryptedContainer(requirePinNextUnlock = false)
                                    } else {
                                        viewModel.unlockEncryptedContainerQuick(
                                            onNeedsPassphrase = { showVaultUnlockDialog = true }
                                        )
                                    }
                                }
                                .testTag("btn_top_vault_lock_toggle")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    imageVector = if (isMounted) Icons.Default.Shield else Icons.Default.Lock,
                                    contentDescription = if (isMounted) "Lock encrypted vault" else "Unlock encrypted vault",
                                    tint = if (isMounted) scheme.primary else scheme.onErrorContainer,
                                    modifier = Modifier.padding(end = 4.dp)
                                )
                                Text(
                                    text = if (isMounted) "Lock" else "Unlock",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = JakartaFontFamily,
                                    color = if (isMounted) scheme.onPrimaryContainer else scheme.onErrorContainer
                                )
                            }
                        }
                    }
                    IconButton(
                        onClick = {
                            currentScreen = if (currentScreen == NavDestination.SETTINGS) {
                                NavDestination.APPS
                            } else {
                                NavDestination.SETTINGS
                            }
                        },
                        modifier = Modifier.testTag("btn_top_settings")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = "Settings",
                            tint = if (currentScreen == NavDestination.SETTINGS) scheme.primary else scheme.onSurfaceVariant
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = scheme.background,
                    titleContentColor = scheme.onBackground
                )
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            AnimatedContent(
                targetState = currentScreen,
                transitionSpec = {
                    Motion.fadeThroughEnter().togetherWith(Motion.fadeThroughExit())
                },
                label = "nav_animated_content"
            ) { screen ->
                when (screen) {
                    NavDestination.APPS -> AppsScreen(
                        onBack = null,
                        onNavigateToFiles = { currentScreen = NavDestination.FILES }
                    )
                    NavDestination.FILES -> FilesScreen(
                        initialTab = 0,
                        onNavigateToApps = { currentScreen = NavDestination.APPS }
                    )
                    NavDestination.MOUNTS -> MountTerminalScreen(viewModel = viewModel)
                    NavDestination.SETTINGS -> SettingsScreen(
                        viewModel = viewModel,
                        onBack = { currentScreen = NavDestination.APPS },
                        onOpenDiagnostics = { currentScreen = NavDestination.MOUNTS }
                    )
                }
            }
        }
    }

    if (showVaultUnlockDialog) {
        com.hollow.mount.isolation.feature.settings.VaultPassphraseUnlockDialog(
            title = if (encryptedVaultState.isRecoveryAvailable) "Recover Encrypted Vault" else "Unlock Hollow Mount",
            subtitle = if (encryptedVaultState.requiresRebootPin) {
                "Reboot lock active — enter your Recovery PIN / Passphrase to unlock the kernel AES-256-XTS container."
            } else {
                "Enter your Recovery PIN / Passphrase to mount the encrypted container."
            },
            onDismiss = { showVaultUnlockDialog = false },
            onSubmit = { pass ->
                showVaultUnlockDialog = false
                viewModel.unlockEncryptedContainerWithPassphrase(pass)
            }
        )
    }
}
