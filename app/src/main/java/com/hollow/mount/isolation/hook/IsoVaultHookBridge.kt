package com.hollow.mount.isolation.hook

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.annotation.Keep
import com.hollow.mount.MainActivity
import com.hollow.mount.isolation.model.IsolationRuleManager
import com.hollow.mount.isolation.provider.IsoVaultConfigProvider

/**
 * High-reliability active heartbeat and status bridge between the HollowMount manager app
 * and the LSPosed / Vector Xposed framework module.
 */
@Keep
object IsoVaultHookBridge {

    private const val TAG = "IsoVaultHookBridge"
    const val HOOK_SPEC_VERSION = 3

    // Mutable @Volatile fields prevent R8 / ART JIT from constant-folding return values in release APKs.
    @Volatile
    private var hookLoadedFlag: Boolean = false

    @Volatile
    private var loadedHookVersion: Int = 0

    @Volatile
    private var lastLoadedTimestampMs: Long = 0L

    /**
     * Called directly by StorageIsolationHook during handleLoadPackage(com.hollow.mount).
     * Even if ART inlines or optimizes method hooks, mutating these @Volatile fields guarantees
     * real runtime detection in minified release APKs.
     */
    @Keep
    @JvmStatic
    fun onXposedModuleLoaded(version: Int, timestampMs: Long) {
        hookLoadedFlag = true
        loadedHookVersion = version
        lastLoadedTimestampMs = timestampMs
    }

    /**
     * Internal test helper to reset in-memory hook state between unit tests.
     */
    internal fun resetHookStateForTests() {
        hookLoadedFlag = false
        loadedHookVersion = 0
        lastLoadedTimestampMs = 0L
    }

    /**
     * Hooked at runtime by StorageIsolationHook in app process AND backed by [hookLoadedFlag].
     * Returns true ONLY when the LSPosed module has actually executed inside HollowMount.
     */
    @Keep
    @JvmStatic
    fun isHookActive(): Boolean {
        return hookLoadedFlag
    }

    /**
     * Hooked at runtime by StorageIsolationHook to return the active module spec version.
     */
    @Keep
    @JvmStatic
    fun getHookVersion(): Int {
        return loadedHookVersion
    }

    /**
     * Hooked at runtime by StorageIsolationHook to return heartbeat millisecond timestamp.
     */
    @Keep
    @JvmStatic
    fun getHeartbeatTimestamp(): Long {
        return lastLoadedTimestampMs
    }

    data class FrameworkStatus(
        val isHookActive: Boolean,
        val isSharedPrefsHooked: Boolean,
        val isProviderAlive: Boolean,
        val isRemoteHookObserved: Boolean = false,
        val hookVersion: Int,
        val lastHeartbeatMs: Long,
        val summary: String
    )

    /**
     * Multi-layered REAL diagnostic check (never fakes active status):
     * 1. Direct in-process Xposed execution ([isHookActive] / [MainActivity.isLsposedModuleActiveReal]).
     * 2. Verified LSPosed `xposedsharedprefs` redirection ([IsolationRuleManager.isXSharedPrefsHooked]).
     * 3. Live remote IPC calls observed from hooked target apps via [IsoVaultConfigProvider].
     * 4. Local ContentProvider IPC heartbeat check (diagnostic only; NEVER marks LSPosed as active).
     */
    fun checkStatus(context: Context): FrameworkStatus {
        val inProcessHookActive = isHookActive() || MainActivity.isLsposedModuleActiveReal()
        val prefsHooked = IsolationRuleManager.isXSharedPrefsHooked(context)
        val remoteHookObserved = IsoVaultConfigProvider.hasRecentRemoteHookActivity()
        var providerAlive = false
        var providerVersion = 0

        try {
            val providerUri = Uri.parse("content://${IsolationRuleManager.MODULE_PKG}.provider")
            val bundle = context.contentResolver.call(
                providerUri,
                "heartbeat",
                null,
                Bundle()
            )
            if (bundle != null && bundle.getBoolean("alive", false)) {
                providerAlive = true
                providerVersion = bundle.getInt("version", 0)
            }
        } catch (e: Exception) {
            Log.d(TAG, "ContentProvider heartbeat check: ${e.message}")
        }

        val effectiveActive = inProcessHookActive || prefsHooked || remoteHookObserved
        val activeVersion = when {
            inProcessHookActive -> getHookVersion().takeIf { it > 0 } ?: HOOK_SPEC_VERSION
            effectiveActive -> providerVersion.takeIf { it > 0 } ?: HOOK_SPEC_VERSION
            else -> 0
        }
        val heartbeat = when {
            inProcessHookActive -> getHeartbeatTimestamp().takeIf { it > 0L } ?: System.currentTimeMillis()
            remoteHookObserved -> IsoVaultConfigProvider.lastRemoteHookCallMs
            else -> 0L
        }

        val summary = when {
            inProcessHookActive && prefsHooked -> "Active (LSPosed hooks & XSharedPrefs verified)"
            inProcessHookActive -> "Active (LSPosed in-process hook verified)"
            prefsHooked && remoteHookObserved -> "Active (XSharedPrefs & isolated app hook verified)"
            prefsHooked -> "Active (LSPosed XSharedPrefs bridge verified)"
            remoteHookObserved -> "Active (Isolated app hook IPC verified)"
            providerAlive -> "Inactive (Enable HollowMount in LSPosed & reopen)"
            else -> "Inactive (Module not loaded in LSPosed)"
        }

        return FrameworkStatus(
            isHookActive = effectiveActive,
            isSharedPrefsHooked = prefsHooked,
            isProviderAlive = providerAlive,
            isRemoteHookObserved = remoteHookObserved,
            hookVersion = activeVersion,
            lastHeartbeatMs = heartbeat,
            summary = summary
        )
    }
}

