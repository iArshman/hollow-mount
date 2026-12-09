package com.hollow.mount.isolation.feature.apps

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hollow.mount.isolation.data.entity.AppIsolationConfig
import com.hollow.mount.isolation.data.repository.IsolationConfigRepository
import com.hollow.mount.isolation.data.repository.SettingsRepository
import com.hollow.mount.isolation.data.repository.VaultRepository
import com.hollow.mount.isolation.feature.files.FileManagerViewModel
import com.hollow.mount.isolation.model.IsolationMode
import com.hollow.mount.isolation.mount.EncryptedVaultManager
import com.hollow.mount.isolation.mount.MountManager
import com.hollow.mount.isolation.pkg.InstalledAppInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class AppListFilter {
    ALL, ISOLATED_ONLY, USER_APPS, SYSTEM_APPS
}

class AppIsolationViewModel(
    private val app: Application,
    private val configRepository: IsolationConfigRepository,
    private val vaultRepository: VaultRepository,
    private val settingsRepository: SettingsRepository
) : ViewModel() {

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _filter = MutableStateFlow(AppListFilter.ISOLATED_ONLY)
    val filter: StateFlow<AppListFilter> = _filter.asStateFlow()

    private val _selectedAppForDetail = MutableStateFlow<InstalledAppInfo?>(null)
    val selectedAppForDetail: StateFlow<InstalledAppInfo?> = _selectedAppForDetail.asStateFlow()

    val configs: StateFlow<List<AppIsolationConfig>> = configRepository.configs

    val isolatedCount: StateFlow<Int> = configRepository.isolatedCount.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        0
    )

    val allInstalledApps: StateFlow<List<InstalledAppInfo>> = configRepository.allInstalledApps
    val isLoadingApps: StateFlow<Boolean> = configRepository.isLoadingApps

    val filteredApps: StateFlow<List<InstalledAppInfo>> = combine(
        allInstalledApps,
        _searchQuery,
        _filter
    ) { merged, query, filterMode ->
        merged.filter { info ->
            val matchesQuery = query.isBlank() ||
                info.appName.contains(query, ignoreCase = true) ||
                info.packageName.contains(query, ignoreCase = true)
            val matchesFilter = when (filterMode) {
                AppListFilter.ALL -> true
                AppListFilter.ISOLATED_ONLY -> info.isIsolated
                AppListFilter.USER_APPS -> !info.isSystemApp
                AppListFilter.SYSTEM_APPS -> info.isSystemApp
            }
            matchesQuery && matchesFilter
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setFilter(filterMode: AppListFilter) {
        _filter.value = filterMode
    }

    fun selectAppForDetail(appInfo: InstalledAppInfo?) {
        _selectedAppForDetail.value = appInfo
    }

    fun loadInstalledApps() {
        configRepository.loadInstalledApps()
    }

    fun toggleAppIsolation(appInfo: InstalledAppInfo, enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            val existing = configRepository.getConfigForPackage(appInfo.packageName)
            val newConfig = (existing ?: AppIsolationConfig(
                packageName = appInfo.packageName,
                appName = appInfo.appName,
                customMountPath = FileManagerViewModel.resolveSeparateAppDriveRoot(app, appInfo.packageName).absolutePath
            )).copy(
                isIsolated = enabled,
                lastAccessedTimestamp = System.currentTimeMillis()
            )
            configRepository.insertOrUpdateConfig(newConfig)
            configRepository.notifyConfigChanged()

            if (enabled) {
                if (newConfig.isolationMode == IsolationMode.SHARED_WORKSPACE) {
                    FileManagerViewModel.resolveHollowDriveRoot(app)
                } else {
                    FileManagerViewModel.resolveSeparateAppDriveRoot(app, appInfo.packageName)
                }
                configRepository.publishEnabledRule(newConfig)
                EncryptedVaultManager.onPackageEnabledAsync(app, appInfo.packageName)
                settingsRepository.postStatusMessage("Isolated ${appInfo.appName} (restarted to apply)")
            } else {
                configRepository.disableRule(newConfig)
                val remainingIsolated = configRepository.getAllConfigsSync()
                    .filter { it.isIsolated && it.packageName != appInfo.packageName }
                    .map { it.packageName }
                com.hollow.mount.isolation.mount.EncryptedVaultManager.onPackageDisabledAsync(
                    context = app,
                    disabledPkg = appInfo.packageName,
                    remainingIsolatedPackages = remainingIsolated
                )
                val lockSuffix = if (remainingIsolated.isEmpty() &&
                    com.hollow.mount.isolation.mount.EncryptedVaultManager.isEncryptedContainerEnabled()
                ) " • Encrypted vault auto-locked" else ""
                settingsRepository.postStatusMessage("Disabled isolation for ${appInfo.appName}$lockSuffix")
            }
            settingsRepository.refreshDiagnostics()
            refreshSelectedApp(appInfo.packageName)
        }
    }

    fun updateAppIsolationMode(packageName: String, mode: IsolationMode) {
        viewModelScope.launch(Dispatchers.IO) {
            val existing = configRepository.getConfigForPackage(packageName) ?: return@launch
            val drivePath = if (mode == IsolationMode.SHARED_WORKSPACE) {
                FileManagerViewModel.resolveHollowDriveRoot(app).absolutePath
            } else {
                FileManagerViewModel.resolveSeparateAppDriveRoot(app, packageName).absolutePath
            }
            val updated = existing.copy(
                isolationMode = mode,
                customMountPath = drivePath,
                lastAccessedTimestamp = System.currentTimeMillis()
            )
            configRepository.insertOrUpdateConfig(updated)
            configRepository.notifyConfigChanged()
            if (updated.isIsolated) {
                configRepository.publishEnabledRule(updated)
                EncryptedVaultManager.onPackageEnabledAsync(app, packageName)
            }
            settingsRepository.postStatusMessage("${existing.appName}: mode set to ${mode.title}")
            refreshSelectedApp(packageName)
        }
    }

    fun updateRootPollution(packageName: String, blockPollution: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            val existing = configRepository.getConfigForPackage(packageName) ?: return@launch
            val updated = existing.copy(
                blockRootPollution = blockPollution,
                lastAccessedTimestamp = System.currentTimeMillis()
            )
            configRepository.insertOrUpdateConfig(updated)
            configRepository.notifyConfigChanged()
            if (updated.isIsolated) {
                configRepository.publishEnabledRule(updated)
            }
            refreshSelectedApp(packageName)
        }
    }

    fun updateWhitelistedFolders(packageName: String, foldersCsv: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val existing = configRepository.getConfigForPackage(packageName) ?: return@launch
            val updated = existing.copy(
                whitelistedFolders = foldersCsv,
                lastAccessedTimestamp = System.currentTimeMillis()
            )
            configRepository.insertOrUpdateConfig(updated)
            configRepository.notifyConfigChanged()
            if (updated.isIsolated) {
                configRepository.publishEnabledRule(updated)
                EncryptedVaultManager.onPackageEnabledAsync(app, packageName)
            }
            settingsRepository.postStatusMessage("Updated folder rules for ${existing.appName}")
            refreshSelectedApp(packageName)
        }
    }

    fun attachVolume(packageName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            if (MountManager.isSealed(app, packageName)) {
                val unseal = MountManager.unsealVolume(app, packageName)
                settingsRepository.appendTerminalLog("${unseal.command} -> ${unseal.output}")
                if (!unseal.isSuccess) {
                    settingsRepository.postStatusMessage(unseal.output)
                    return@launch
                }
            }
            val res = MountManager.attachVolume(app, packageName)
            settingsRepository.appendTerminalLog("${res.command} -> ${res.output}")
            settingsRepository.postStatusMessage(res.output)
            settingsRepository.refreshDiagnostics()
            refreshSelectedApp(packageName)
        }
    }

    fun detachVolume(packageName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val res = MountManager.detachVolume(app, packageName)
            settingsRepository.appendTerminalLog("${res.command} -> ${res.output}")
            if (settingsRepository.settings.value.encryptVolumesAtRest) {
                val seal = MountManager.sealVolume(app, packageName)
                settingsRepository.appendTerminalLog("${seal.command} -> ${seal.output}")
                settingsRepository.postStatusMessage(seal.output)
            } else {
                settingsRepository.postStatusMessage(res.output)
            }
            settingsRepository.refreshDiagnostics()
            refreshSelectedApp(packageName)
        }
    }

    fun purgeVaultForPackage(packageName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val res = MountManager.purgeVolume(app, packageName)
            vaultRepository.deleteVaultFilesForPackage(packageName)
            settingsRepository.appendTerminalLog("${res.command} -> ${res.output}")
            settingsRepository.postStatusMessage(res.output)
        }
    }

    private fun refreshSelectedApp(packageName: String) {
        val current = _selectedAppForDetail.value ?: return
        if (current.packageName == packageName) {
            val updated = allInstalledApps.value.find { it.packageName == packageName }
            if (updated != null) {
                _selectedAppForDetail.value = updated
            }
        }
    }
}
