package com.hollow.mount.isolation.data.repository

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.hollow.mount.MainActivity
import com.hollow.mount.isolation.model.AppSettings
import com.hollow.mount.isolation.model.HollowIconTheme
import com.hollow.mount.isolation.model.IsolationRuleManager
import com.hollow.mount.isolation.model.SettingsStore
import com.hollow.mount.isolation.mount.MountEntry
import com.hollow.mount.isolation.mount.MountManager
import com.hollow.mount.isolation.util.runHollowCatching
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

/**
 * Shared reactive repository for application settings, mount diagnostics, root status,
 * status messages, and terminal logs across ViewModels.
 */
class SettingsRepository(
    private val context: Context,
    private val appScope: CoroutineScope
) {
    private val settingsLock = Any()
    private val settingsWriteDispatcher = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "HollowSettingsWriter").apply { isDaemon = true }
    }.asCoroutineDispatcher()

    private val _settings = MutableStateFlow(SettingsStore.load(context))
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _terminalLogs = MutableStateFlow<List<String>>(emptyList())
    val terminalLogs: StateFlow<List<String>> = _terminalLogs.asStateFlow()

    private val _systemMounts = MutableStateFlow<List<MountEntry>>(emptyList())
    val systemMounts: StateFlow<List<MountEntry>> = _systemMounts.asStateFlow()

    private val _selinuxStatus = MutableStateFlow("Unknown")
    val selinuxStatus: StateFlow<String> = _selinuxStatus.asStateFlow()

    private val _hookStatus = MutableStateFlow(
        com.hollow.mount.isolation.hook.IsoVaultHookBridge.FrameworkStatus(
            isHookActive = false,
            isSharedPrefsHooked = false,
            isProviderAlive = false,
            hookVersion = com.hollow.mount.isolation.hook.IsoVaultHookBridge.HOOK_SPEC_VERSION,
            lastHeartbeatMs = 0L,
            summary = "Checking..."
        )
    )
    val hookStatus: StateFlow<com.hollow.mount.isolation.hook.IsoVaultHookBridge.FrameworkStatus> = _hookStatus.asStateFlow()

    private val _isLsposedActive = MutableStateFlow(
        com.hollow.mount.isolation.hook.IsoVaultHookBridge.isHookActive() ||
            MainActivity.isLsposedModuleActiveReal() ||
            IsolationRuleManager.isXSharedPrefsHooked(context) ||
            com.hollow.mount.isolation.provider.IsoVaultConfigProvider.hasRecentRemoteHookActivity()
    )
    val isLsposedActive: StateFlow<Boolean> = _isLsposedActive.asStateFlow()

    private val _rootStatus = MutableStateFlow("Not checked")
    val rootStatus: StateFlow<String> = _rootStatus.asStateFlow()

    init {
        val bufferedEngineLogs = MountManager.attachEngineLogListener { logLine ->
            appendTerminalLog(logLine)
        }
        if (bufferedEngineLogs.isNotEmpty()) {
            _terminalLogs.update { (bufferedEngineLogs + it).distinct().takeLast(150) }
        }
        IsolationRuleManager.getActiveBaseFolderName(context)
        ensureMainActivityEnabled()
        refreshDiagnostics()
    }

    private fun ensureMainActivityEnabled() {
        runHollowCatching("SettingsRepository") {
            val pm = context.packageManager
            val mainComp = ComponentName(context, "com.hollow.mount.MainActivity")
            if (pm.getComponentEnabledSetting(mainComp) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED) {
                pm.setComponentEnabledSetting(
                    mainComp,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP
                )
            }
        }
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    fun postStatusMessage(msg: String) {
        _statusMessage.value = msg
    }

    fun appendTerminalLog(log: String) {
        val stamp = android.text.format.DateFormat.format("HH:mm:ss", System.currentTimeMillis())
        _terminalLogs.update { (it + "[$stamp] $log").takeLast(150) }
    }

    fun clearTerminalLogs() {
        _terminalLogs.value = emptyList()
    }

    fun syncFromStore() {
        synchronized(settingsLock) {
            _settings.value = SettingsStore.load(context)
        }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings): AppSettings {
        val next = synchronized(settingsLock) {
            val currentOnDisk = SettingsStore.load(context)
            val mergedBase = _settings.value.copy(
                encryptedContainerEnabled = currentOnDisk.encryptedContainerEnabled,
                encryptedContainerSizeGb = currentOnDisk.encryptedContainerSizeGb,
                portalFolderEnabled = currentOnDisk.portalFolderEnabled,
                portalFolderRelativePath = currentOnDisk.portalFolderRelativePath,
                portalHideFromGallery = currentOnDisk.portalHideFromGallery
            )
            transform(mergedBase).also { _settings.value = it }
        }
        appScope.launch(settingsWriteDispatcher) {
            synchronized(settingsLock) {
                runHollowCatching("SettingsRepository") {
                    SettingsStore.save(context, _settings.value)
                }
            }
        }
        return next
    }

    fun setOnboardingCompleted(completed: Boolean) {
        synchronized(settingsLock) {
            val currentOnDisk = SettingsStore.load(context)
            val next = _settings.value.copy(
                encryptedContainerEnabled = currentOnDisk.encryptedContainerEnabled,
                encryptedContainerSizeGb = currentOnDisk.encryptedContainerSizeGb,
                portalFolderEnabled = currentOnDisk.portalFolderEnabled,
                portalFolderRelativePath = currentOnDisk.portalFolderRelativePath,
                portalHideFromGallery = currentOnDisk.portalHideFromGallery,
                onboardingCompleted = completed
            )
            _settings.value = next
            runHollowCatching("SettingsRepository") {
                SettingsStore.save(context, next)
            }
        }
    }

    fun setHideAppFromLauncher(hide: Boolean) {
        updateSettings { it.copy(hideAppFromLauncher = hide) }
        appScope.launch(Dispatchers.IO) {
            runHollowCatching("SettingsRepository") {
                val pm = context.packageManager
                val mainComp = ComponentName(context, "com.hollow.mount.MainActivity")
                val launcherAlias = ComponentName(context, "com.hollow.mount.MainActivityLauncherAlias")
                // Always keep MainActivity enabled so system/LSPosed can open it
                pm.setComponentEnabledSetting(
                    mainComp,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP
                )
                pm.setComponentEnabledSetting(
                    launcherAlias,
                    if (hide) PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                    else PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP
                )
            }
        }
    }

    suspend fun renameHollowMountFolder(newFolderName: String): String = withContext(Dispatchers.IO) {
        val cleanName = IsolationRuleManager.setCustomBaseFolderName(context, newFolderName)
        updateSettings { it.copy(customDriveName = cleanName) }
        com.hollow.mount.isolation.mount.RootStorageShield.ensureMountedBlocking(null)
        cleanName
    }

    fun refreshDiagnostics(includePortalStatus: Boolean = true) {
        appScope.launch(Dispatchers.IO) {
            runHollowCatching("SettingsRepository") {
                val status = com.hollow.mount.isolation.hook.IsoVaultHookBridge.checkStatus(context)
                _hookStatus.value = status
                _systemMounts.value = MountManager.readSystemMounts()
                _selinuxStatus.value = MountManager.getSelinuxStatus()
                _isLsposedActive.value = status.isHookActive
                if (includePortalStatus) {
                    com.hollow.mount.isolation.mount.PortalFolderManager.refreshStatusBlocking(context)
                }
            }
        }
    }

    suspend fun checkRoot(): Boolean = withContext(Dispatchers.IO) {
        _rootStatus.value = "Checking..."
        val dmBin = com.hollow.mount.isolation.mount.EncryptedVaultManager.resolveDmHelperPath(context)
        val diag = runHollowCatching("SettingsRepository") {
            MountManager.getDetailedRootDiagnostics(dmBin)
        }.getOrNull()
        val granted = diag?.isRootAvailable ?: false
        _rootStatus.value = if (granted) "Root UID 0 verified (${diag?.suVersion})" else "No root access"
        if (diag != null) {
            appendTerminalLog("Root Diagnostic:\n${diag.details}")
        }
        granted
    }

    fun applyLauncherIconTheme(@Suppress("UNUSED_PARAMETER") iconTheme: HollowIconTheme = _settings.value.hollowIconTheme) {
        ensureMainActivityEnabled()
    }
}
