package com.hollow.mount

import android.app.Application
import com.hollow.mount.isolation.data.IsoVaultDatabase
import com.hollow.mount.isolation.data.repository.IsolationConfigRepository
import com.hollow.mount.isolation.data.repository.SettingsRepository
import com.hollow.mount.isolation.data.repository.VaultRepository
import com.hollow.mount.isolation.model.IsolationRuleManager
import com.hollow.mount.isolation.pkg.AppPackageRepository
import com.hollow.mount.isolation.util.runHollowCatching
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File

class IsoVaultApp : Application() {

    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val database by lazy { IsoVaultDatabase.getDatabase(this) }
    val packageRepository by lazy { AppPackageRepository(this) }

    // Repository layer (DI container singletons)
    val settingsRepository by lazy {
        SettingsRepository(this, applicationScope)
    }
    val vaultRepository by lazy {
        VaultRepository(this, database.isolationDao())
    }
    val configRepository by lazy {
        IsolationConfigRepository(
            context = this,
            dao = database.isolationDao(),
            pkgRepo = packageRepository,
            appScope = applicationScope
        )
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        IsolationRuleManager.getActiveBaseFolderName(this)
        com.hollow.mount.isolation.mount.EncryptedVaultManager.initFlagsFromSettings(this)
        com.hollow.mount.isolation.mount.PersistentRootShell.warmUpAsync()

        // Re-publish every stored rule so hooked apps see the current state after a reboot or update.
        applicationScope.launch { republishRules() }
    }

    private suspend fun republishRules() {
        runHollowCatching("IsoVaultApp") {
            val isolatedPkgs = mutableSetOf<String>()
            for (cfg in configRepository.configs.first()) {
                val whitelist = cfg.whitelistedFolders.split(',').map { it.trim() }.filter { it.isNotBlank() }.toSet()
                if (cfg.isIsolated) {
                    isolatedPkgs.add(cfg.packageName)
                    IsolationRuleManager.updateRule(
                        packageName = cfg.packageName,
                        mode = cfg.isolationMode,
                        blockRootPollution = cfg.blockRootPollution,
                        whitelistedFolders = whitelist,
                        triggerMount = false
                    )
                } else {
                    IsolationRuleManager.disableRule(
                        packageName = cfg.packageName,
                        mode = cfg.isolationMode,
                        blockRootPollution = cfg.blockRootPollution,
                        whitelistedFolders = whitelist
                    )
                }
            }
            val encState = com.hollow.mount.isolation.mount.EncryptedVaultManager.refreshState(this)
            if (!encState.isEnabledInSettings || encState.isMounted) {
                com.hollow.mount.isolation.mount.RootStorageShield.syncAndMountAsync(isolatedPkgs)
                com.hollow.mount.isolation.mount.PortalFolderManager.syncWithCurrentStateBlocking(this)
            } else {
                com.hollow.mount.isolation.mount.PortalFolderManager.refreshStatusBlocking(this)
            }
        }
    }

    companion object {
        lateinit var instance: IsoVaultApp
            private set

        fun instanceOrNull(): IsoVaultApp? = if (::instance.isInitialized) instance else null
    }
}
