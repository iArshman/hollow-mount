package com.hollow.mount.isolation.feature.settings

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hollow.mount.IsoVaultApp
import com.hollow.mount.isolation.data.repository.IsolationConfigRepository
import com.hollow.mount.isolation.data.repository.SettingsRepository
import com.hollow.mount.isolation.model.AppSettings
import com.hollow.mount.isolation.model.EncryptedVaultUnlockMode
import com.hollow.mount.isolation.model.HollowIconTheme
import com.hollow.mount.isolation.mount.EncryptedVaultManager
import com.hollow.mount.isolation.mount.EncryptedVaultState
import com.hollow.mount.isolation.mount.MountEntry
import com.hollow.mount.isolation.mount.MountManager
import com.hollow.mount.isolation.mount.PortalFolderManager
import com.hollow.mount.isolation.mount.PortalFolderStatus
import com.hollow.mount.isolation.pkg.InstalledAppInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class SettingsViewModel(
    private val app: Application,
    private val settingsRepository: SettingsRepository,
    private val configRepository: IsolationConfigRepository
) : ViewModel() {

    val settings: StateFlow<AppSettings> = settingsRepository.settings
    val isLsposedActive: StateFlow<Boolean> = settingsRepository.isLsposedActive
    val hookStatus: StateFlow<com.hollow.mount.isolation.hook.IsoVaultHookBridge.FrameworkStatus> = settingsRepository.hookStatus
    val rootStatus: StateFlow<String> = settingsRepository.rootStatus
    val terminalLogs: StateFlow<List<String>> = settingsRepository.terminalLogs
    val systemMounts: StateFlow<List<MountEntry>> = settingsRepository.systemMounts
    val selinuxStatus: StateFlow<String> = settingsRepository.selinuxStatus
    val statusMessage: StateFlow<String?> = settingsRepository.statusMessage
    val allInstalledApps: StateFlow<List<InstalledAppInfo>> = configRepository.allInstalledApps
    val encryptedVaultState: StateFlow<EncryptedVaultState> = EncryptedVaultManager.state
    val portalStatus: StateFlow<PortalFolderStatus> = PortalFolderManager.status

    init {
        refreshEncryptedVaultState()
        refreshPortalStatus()
    }

    fun clearStatusMessage() {
        settingsRepository.clearStatusMessage()
    }

    fun postStatusMessage(message: String) {
        settingsRepository.postStatusMessage(message)
    }

    fun setDarkTheme(dark: Boolean) {
        settingsRepository.updateSettings { it.copy(darkTheme = dark) }
    }

    fun setDarkThemeSurface(surface: com.hollow.mount.isolation.model.DarkThemeSurface) {
        settingsRepository.updateSettings { it.copy(darkThemeSurface = surface) }
    }

    fun setDynamicColor(dynamic: Boolean) {
        settingsRepository.updateSettings { it.copy(dynamicColor = dynamic) }
    }

    fun setOnboardingCompleted(completed: Boolean) {
        settingsRepository.setOnboardingCompleted(completed)
    }

    fun setRootVolumesEnabled(enabled: Boolean) {
        settingsRepository.updateSettings { it.copy(rootVolumesEnabled = enabled) }
        if (enabled) checkRoot()
    }

    fun setEncryptVolumesAtRest(enabled: Boolean) {
        settingsRepository.updateSettings { it.copy(encryptVolumesAtRest = enabled) }
    }

    fun setCustomDriveName(name: String) {
        renameHollowMountFolder(name)
    }

    fun renameHollowMountFolder(newName: String) {
        viewModelScope.launch {
            if (EncryptedVaultManager.isEncryptedContainerEnabled()) {
                settingsRepository.postStatusMessage("Lock or disable Encrypted Hollow Mount before renaming the mount folder.")
                return@launch
            }
            val trimmed = newName.trim()
            if (trimmed.isEmpty() || trimmed == "." || trimmed == ".." ||
                '/' in trimmed || '\\' in trimmed || '\u0000' in trimmed
            ) {
                settingsRepository.postStatusMessage("Invalid folder name: avoid blanks, slashes, '.' or '..'")
                return@launch
            }
            val applied = settingsRepository.renameHollowMountFolder(trimmed)
            settingsRepository.postStatusMessage("Hollow Mount folder renamed to /data/local/$applied")
        }
    }

    fun setHideAppFromLauncher(hide: Boolean) {
        settingsRepository.setHideAppFromLauncher(hide)
        settingsRepository.postStatusMessage(
            if (hide) "Hollow Mount hidden from launcher" else "Hollow Mount visible in launcher"
        )
    }

    fun setHollowIconTheme(theme: HollowIconTheme) {
        viewModelScope.launch(Dispatchers.IO) {
            settingsRepository.updateSettings { it.copy(hollowIconTheme = theme) }
            settingsRepository.applyLauncherIconTheme(theme)
        }
    }

    fun checkRoot() {
        viewModelScope.launch {
            settingsRepository.checkRoot()
        }
    }

    fun refreshDiagnostics(includePortalStatus: Boolean = true) {
        settingsRepository.refreshDiagnostics(includePortalStatus = includePortalStatus)
    }

    fun runRootCheck() {
        checkRoot()
    }

    fun clearTerminalLogs() {
        settingsRepository.clearTerminalLogs()
    }

    // ---- Encrypted Hollow Mount (Kernel dm-crypt 32GB Sparse Container) --------------------

    fun refreshEncryptedVaultState() {
        viewModelScope.launch(Dispatchers.IO) {
            EncryptedVaultManager.refreshState(app)
        }
    }

    fun setEncryptedContainerUnlockMode(mode: EncryptedVaultUnlockMode) {
        settingsRepository.updateSettings { it.copy(encryptedContainerUnlockMode = mode) }
        viewModelScope.launch(Dispatchers.IO) {
            EncryptedVaultManager.refreshState(app)
        }
        settingsRepository.postStatusMessage("Unlock mode: ${mode.title}")
    }

    private val vaultScope
        get() = (app as? IsoVaultApp)?.applicationScope ?: viewModelScope

    fun createEncryptedContainer(
        passphrase: String,
        sizeGb: Int = EncryptedVaultManager.DEFAULT_SIZE_GB,
        migrateExisting: Boolean = true,
        onComplete: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        vaultScope.launch(Dispatchers.IO) {
            val isolatedPkgs = configRepository.configs.value.filter { it.isIsolated }.map { it.packageName }
            val res = EncryptedVaultManager.createAndEnableVaultBlocking(
                context = app,
                passphrase = passphrase,
                sizeGb = sizeGb,
                migrateExisting = migrateExisting,
                isolatedPackages = isolatedPkgs
            )
            settingsRepository.syncFromStore()
            settingsRepository.postStatusMessage(res.message)
            settingsRepository.appendTerminalLog("[dm-crypt] ${res.message}")
            settingsRepository.refreshDiagnostics()
            onComplete(res.success, res.message)
        }
    }

    fun unlockEncryptedContainerWithPassphrase(
        passphrase: String,
        onComplete: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        vaultScope.launch(Dispatchers.IO) {
            val isolatedPkgs = configRepository.configs.value.filter { it.isIsolated }.map { it.packageName }
            val res = EncryptedVaultManager.unlockWithPassphraseBlocking(
                context = app,
                passphrase = passphrase,
                isolatedPackages = isolatedPkgs
            )
            settingsRepository.syncFromStore()
            settingsRepository.postStatusMessage(res.message)
            settingsRepository.appendTerminalLog("[dm-crypt] ${res.message}")
            settingsRepository.refreshDiagnostics(includePortalStatus = false)
            onComplete(res.success, res.message)
        }
    }

    fun unlockEncryptedContainerQuick(
        onNeedsPassphrase: () -> Unit = {}
    ) {
        vaultScope.launch(Dispatchers.IO) {
            val currentState = EncryptedVaultManager.state.value
            val bootId = EncryptedVaultManager.readCurrentBootId()
            val bootAuthed = com.hollow.mount.isolation.crypto.EncryptedVaultHeader.isBootSessionAuthenticated(app, bootId)
            val hasSlot = com.hollow.mount.isolation.crypto.EncryptedVaultHeader.hasKeystoreSlot(app)
            if (!bootAuthed || !hasSlot || currentState.unlockMode == EncryptedVaultUnlockMode.MANUAL_PIN_SESSION) {
                onNeedsPassphrase()
                return@launch
            }
            val isolatedPkgs = configRepository.configs.value.filter { it.isIsolated }.map { it.packageName }
            val res = EncryptedVaultManager.unlockWithKeystoreBlocking(
                context = app,
                isolatedPackages = isolatedPkgs,
                fromAppAutoUnlock = false
            )
            if (!res.success) {
                onNeedsPassphrase()
            } else {
                settingsRepository.syncFromStore()
                settingsRepository.postStatusMessage(res.message)
                settingsRepository.refreshDiagnostics(includePortalStatus = false)
            }
        }
    }

    fun lockEncryptedContainer(requirePinNextUnlock: Boolean = false) {
        vaultScope.launch(Dispatchers.IO) {
            val isolatedPkgs = configRepository.configs.value.filter { it.isIsolated }.map { it.packageName }
            val res = EncryptedVaultManager.lockVaultBlocking(
                context = app,
                isolatedPackages = isolatedPkgs,
                requirePinNextUnlock = requirePinNextUnlock
            )
            settingsRepository.syncFromStore()
            settingsRepository.postStatusMessage(res.message)
            settingsRepository.appendTerminalLog("[dm-crypt] ${res.message}")
            settingsRepository.refreshDiagnostics()
        }
    }

    fun changeEncryptedContainerPassphrase(
        currentPassphrase: String,
        newPassphrase: String,
        onComplete: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        vaultScope.launch(Dispatchers.IO) {
            val res = EncryptedVaultManager.changeRecoveryPassphraseBlocking(
                context = app,
                currentPassphrase = currentPassphrase,
                newPassphrase = newPassphrase
            )
            settingsRepository.postStatusMessage(res.message)
            onComplete(res.success, res.message)
        }
    }

    fun disableEncryptedContainer(
        passphrase: String,
        onComplete: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        vaultScope.launch(Dispatchers.IO) {
            val isolatedPkgs = configRepository.configs.value.filter { it.isIsolated }.map { it.packageName }
            val res = EncryptedVaultManager.disableAndExtractVaultBlocking(
                context = app,
                passphrase = passphrase,
                isolatedPackages = isolatedPkgs
            )
            settingsRepository.syncFromStore()
            settingsRepository.postStatusMessage(res.message)
            settingsRepository.appendTerminalLog("[dm-crypt] ${res.message}")
            settingsRepository.refreshDiagnostics()
            onComplete(res.success, res.message)
        }
    }

    // ---- Phone Storage Portal Folder (FUSE <-> Hollow_Drive Bind Mount) --------------------

    fun refreshPortalStatus() {
        viewModelScope.launch(Dispatchers.IO) {
            PortalFolderManager.refreshStatusBlocking(app)
        }
    }

    fun setPortalFolderEnabled(
        enabled: Boolean,
        customRelativePath: String? = null,
        hideFromGallery: Boolean? = null
    ) {
        vaultScope.launch(Dispatchers.IO) {
            val res = if (enabled) {
                PortalFolderManager.enableAndMountBlocking(app, customRelativePath, hideFromGallery)
            } else {
                PortalFolderManager.disableAndUnmountBlocking(app)
            }
            settingsRepository.syncFromStore()
            settingsRepository.postStatusMessage(res.message)
            settingsRepository.appendTerminalLog("[portal] ${res.message}")
            settingsRepository.refreshDiagnostics()
        }
    }

    fun updatePortalFolderPath(relativePath: String) {
        vaultScope.launch(Dispatchers.IO) {
            val current = settings.value
            val clean = com.hollow.mount.isolation.model.SettingsStore.sanitizePortalRelativePath(relativePath)
            if (current.portalFolderEnabled) {
                val res = PortalFolderManager.enableAndMountBlocking(app, clean, current.portalHideFromGallery)
                settingsRepository.syncFromStore()
                settingsRepository.postStatusMessage(res.message)
                settingsRepository.appendTerminalLog("[portal] ${res.message}")
            } else {
                val updated = com.hollow.mount.isolation.model.SettingsStore.load(app)
                    .copy(portalFolderRelativePath = clean)
                com.hollow.mount.isolation.model.SettingsStore.save(app, updated)
                settingsRepository.syncFromStore()
                PortalFolderManager.refreshStatusBlocking(app)
                settingsRepository.postStatusMessage("Portal path set to /storage/emulated/0/$clean")
            }
        }
    }

    fun setPortalHideFromGallery(hide: Boolean) {
        vaultScope.launch(Dispatchers.IO) {
            val current = com.hollow.mount.isolation.model.SettingsStore.load(app)
            val updated = current.copy(portalHideFromGallery = hide)
            com.hollow.mount.isolation.model.SettingsStore.save(app, updated)
            settingsRepository.syncFromStore()
            if (updated.portalFolderEnabled) {
                val res = PortalFolderManager.enableAndMountBlocking(app, updated.portalFolderRelativePath, hide)
                settingsRepository.postStatusMessage(res.message)
                settingsRepository.appendTerminalLog("[portal] ${res.message}")
            } else {
                PortalFolderManager.refreshStatusBlocking(app)
                settingsRepository.postStatusMessage(
                    if (hide) "Portal will hide media from system Gallery (.nomedia)"
                    else "Portal media will be visible in system Gallery & Camera Roll"
                )
            }
        }
    }

    fun runPortalDiagnostic() {
        vaultScope.launch(Dispatchers.IO) {
            val res = PortalFolderManager.diagnosePortalBlocking(app)
            settingsRepository.appendTerminalLog(res.message)
            settingsRepository.postStatusMessage(
                if (res.success) "Portal write-through verified" else "Portal diagnostic found an issue"
            )
        }
    }
}
