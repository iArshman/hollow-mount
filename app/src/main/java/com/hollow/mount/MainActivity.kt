package com.hollow.mount

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
    APPS("Dashboard"),
    FILES("Files"),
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
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = scheme.surface),
                    border = BorderStroke(1.dp, scheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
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
                            size = 44.dp
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = "Hollow Mount Locked",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = (-0.25).sp,
                            fontFamily = JakartaFontFamily,
                            color = scheme.onSurface
                        )
                        Text(
                            text = "Enter your PIN or password to continue",
                            fontSize = 12.sp,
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
                            label = { Text("PIN / Password", fontSize = 12.sp, fontFamily = JakartaFontFamily) },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("input_app_unlock_pin")
                        )
                        if (unlockError != null) {
                            Text(
                                text = unlockError!!,
                                fontSize = 11.5.sp,
                                color = scheme.error,
                                fontFamily = JakartaFontFamily,
                                modifier = Modifier.padding(top = 8.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(
                            onClick = {
                                if (com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.verifyAndUnlockApp(context, unlockInput)) {
                                    isUnlocked = true
                                    unlockInput = ""
                                    unlockError = null
                                } else {
                                    unlockError = "Incorrect App Lock PIN or password"
                                }
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp)
                                .testTag("btn_app_unlock")
                        ) {
                            Text(
                                text = "Unlock",
                                fontSize = 13.sp,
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
        contentWindowInsets = WindowInsets.navigationBars,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            // Dedicated single header ONLY on Dashboard; Files, Settings & Mount Terminal render their own headers
            if (currentScreen == NavDestination.APPS) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(scheme.background)
                        .statusBarsPadding()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .padding(horizontal = 16.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            HollowDynamicEmblem(
                                iconTheme = com.hollow.mount.isolation.model.HollowIconTheme.OBSIDIAN_MINIMAL,
                                size = 26.dp
                            )
                            Spacer(modifier = Modifier.width(9.dp))
                            Text(
                                text = "Hollow Mount",
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = (-0.3).sp,
                                fontFamily = JakartaFontFamily,
                                color = scheme.onBackground
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (encryptedVaultState.hasValidVault) {
                                val isMounted = encryptedVaultState.isMounted
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (isMounted) scheme.primaryContainer else scheme.errorContainer,
                                    border = BorderStroke(
                                        1.dp,
                                        if (isMounted) scheme.outlineVariant else scheme.error.copy(alpha = 0.45f)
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
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (isMounted) Icons.Default.Shield else Icons.Default.Lock,
                                            contentDescription = if (isMounted) "Lock encrypted vault" else "Unlock encrypted vault",
                                            tint = if (isMounted) scheme.onPrimaryContainer else scheme.onErrorContainer,
                                            modifier = Modifier.size(13.dp)
                                        )
                                        Spacer(modifier = Modifier.width(5.dp))
                                        Text(
                                            text = if (isMounted) "Lock" else "Unlock",
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            fontFamily = JakartaFontFamily,
                                            color = if (isMounted) scheme.onPrimaryContainer else scheme.onErrorContainer
                                        )
                                    }
                                }
                            }
                            IconButton(
                                onClick = { currentScreen = NavDestination.SETTINGS },
                                modifier = Modifier
                                    .size(38.dp)
                                    .testTag("btn_top_settings")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Settings,
                                    contentDescription = "Settings",
                                    tint = scheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = scheme.outlineVariant.copy(alpha = 0.7f)
                    )
                }
            }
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
                    NavDestination.MOUNTS -> MountTerminalScreen(
                        viewModel = viewModel,
                        onBack = { currentScreen = NavDestination.SETTINGS }
                    )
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
