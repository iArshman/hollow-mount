package com.hollow.mount.isolation.mount

import com.hollow.mount.isolation.model.IsolationRuleManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Root-assisted storage permission manager for Android 10–16.
 *
 * Ensures `/data/local/<activeBaseFolderName>` is:
 *  - Completely outside `/storage/emulated/0` (never displayed in User 0's shared storage).
 *  - Completely outside `/data/user/0/com.hollow.mount` (never deleted if Hollow Mount is uninstalled).
 *  - Configured with `0711` traversal on `/data/local`, `2777` mode, `media_rw` (`1023:1023`) ownership,
 *    and `u:object_r:media_rw_data_file:s0` SELinux context so both Hollow Mount and all hooked isolated
 *    apps read and write at native filesystem speed.
 */
object RootStorageShield {

    const val MASTER_VAULT_ROOT = "/data/local/.HollowMount"
    const val MASTER_HOLLOW_DRIVE = "$MASTER_VAULT_ROOT/Hollow_Drive"
    const val MASTER_DRIVES_BASE = "$MASTER_VAULT_ROOT/Drives"

    private const val LOWER_DATA_MEDIA_0 = "/data/media/0"

    private val executor = Executors.newSingleThreadExecutor()
    private val mountedPackages = ConcurrentHashMap.newKeySet<String>()
    private val lastMountMsByPkg = ConcurrentHashMap<String, Long>()
    private val baseInitialized = AtomicBoolean(false)

    private val _mountEpoch = MutableStateFlow(0L)
    val mountEpoch: StateFlow<Long> = _mountEpoch.asStateFlow()

    /**
     * Asynchronously initializes the active Hollow Mount vault folder and permissions for
     * Hollow Mount (`com.hollow.mount`) and all [isolatedPackages].
     */
    fun syncAndMountAsync(isolatedPackages: Collection<String>) {
        val snapshot = isolatedPackages
            .map { IsolationRuleManager.sanitizePackageName(it) }
            .filter { IsolationRuleManager.isValidPackageName(it) }
            .toSet()
        executor.execute {
            try {
                syncAndMountBlocking(snapshot)
            } catch (_: Throwable) {
            }
        }
    }

    /**
     * Asynchronously ensures a single package's drive directory and storage appops are ready.
     */
    fun ensurePackageMountedAsync(pkg: String) {
        val cleanPkg = IsolationRuleManager.sanitizePackageName(pkg)
        if (!IsolationRuleManager.isValidPackageName(cleanPkg)) return
        val now = System.currentTimeMillis()
        val prev = lastMountMsByPkg[cleanPkg] ?: 0L
        if (baseInitialized.get() && (now - prev) < 2500L) return
        lastMountMsByPkg[cleanPkg] = now
        executor.execute {
            try {
                syncAndMountBlocking(setOf(cleanPkg))
            } catch (_: Throwable) {
            }
        }
    }

    /**
     * Synchronously ensures Hollow Mount's vault permissions (and optional [pkg] drive)
     * are ready before `FileManagerViewModel` reads files on `Dispatchers.IO`.
     */
    fun ensureMountedBlocking(pkg: String? = null): Boolean {
        val cleanPkg = pkg?.let { IsolationRuleManager.sanitizePackageName(it) }
            ?.takeIf { IsolationRuleManager.isValidPackageName(it) }
        val targetSet = if (cleanPkg != null) setOf(cleanPkg) else emptySet()
        return try {
            syncAndMountBlocking(targetSet)
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Renames `/data/local/<oldName>` to `/data/local/<newName>` in-place when the user changes
     * the Hollow Mount folder name in Settings, and sets `2777` + `media_rw_data_file:s0`.
     */
    fun renameVaultFolderBlocking(oldName: String, newName: String): Boolean {
        val cleanOld = IsolationRuleManager.sanitizeFolderName(oldName)
        val cleanNew = IsolationRuleManager.sanitizeFolderName(newName)
        val oldPath = "/data/local/$cleanOld"
        val newPath = "/data/local/$cleanNew"
        val script = """
            OLD_VAULT=${shellQuote(oldPath)}
            NEW_VAULT=${shellQuote(newPath)}
            chmod 0711 /data /data/local 2>/dev/null || true
            if [ "${'$'}OLD_VAULT" != "${'$'}NEW_VAULT" ] && [ -d "${'$'}OLD_VAULT" ] && [ ! -e "${'$'}NEW_VAULT" ]; then
                mv "${'$'}OLD_VAULT" "${'$'}NEW_VAULT" 2>/dev/null || true
            fi
            mkdir -p "${'$'}NEW_VAULT/Hollow_Drive" "${'$'}NEW_VAULT/Hollow_Drive/Android/media" "${'$'}NEW_VAULT/Hollow_Drive/DCIM/Camera" "${'$'}NEW_VAULT/Hollow_Drive/Pictures" "${'$'}NEW_VAULT/Hollow_Drive/Movies" "${'$'}NEW_VAULT/Hollow_Drive/Music" "${'$'}NEW_VAULT/Hollow_Drive/Download" "${'$'}NEW_VAULT/Hollow_Drive/Documents" "${'$'}NEW_VAULT/Hollow_Drive/Telegram" "${'$'}NEW_VAULT/Drives" 2>/dev/null || true
            touch "${'$'}NEW_VAULT/.nomedia" "${'$'}NEW_VAULT/Hollow_Drive/.nomedia" 2>/dev/null || true
            chown -R 1023:1023 "${'$'}NEW_VAULT" 2>/dev/null || true
            chmod -R 2777 "${'$'}NEW_VAULT/Hollow_Drive" "${'$'}NEW_VAULT/Drives" 2>/dev/null || true
            chmod 0711 "${'$'}NEW_VAULT" 2>/dev/null || true
            chcon -R u:object_r:media_rw_data_file:s0 "${'$'}NEW_VAULT" 2>/dev/null || true
        """.trimIndent()
        return try {
            MountManager.runAsRoot(script, timeoutSeconds = 10L).exitCode == 0
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Fast root mkdir + SELinux MCS category reset for a specific directory inside `/data/local/<vault>`.
     * Used when a shared directory (e.g., `Hollow_Drive/Android/media`) was previously created by
     * another isolated app with a private SELinux MCS category (`:cXXX,cYYY`), blocking other apps.
     */
    fun ensureVaultDirWritableBlocking(targetDir: java.io.File): Boolean {
        val absPath = targetDir.absolutePath
        if (!IsolationRuleManager.isVaultPath(absPath)) return false
        val folderName = IsolationRuleManager.getActiveBaseFolderName()
        val activeVaultPath = "/data/local/$folderName"
        val script = """
            VAULT=${shellQuote(activeVaultPath)}
            TARGET=${shellQuote(absPath)}
            chmod 0711 /data /data/local 2>/dev/null || true
            mkdir -p "${'$'}TARGET" 2>/dev/null || true
            chown -R 1023:1023 "${'$'}VAULT" 2>/dev/null || true
            chmod -R 2777 "${'$'}VAULT/Hollow_Drive" "${'$'}VAULT/Drives" 2>/dev/null || true
            chmod 0711 "${'$'}VAULT" 2>/dev/null || true
            chcon -R u:object_r:media_rw_data_file:s0 "${'$'}VAULT" 2>/dev/null || true
        """.trimIndent()
        return try {
            MountManager.runAsRoot(script, timeoutSeconds = 5L).exitCode == 0
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Fast root permission & SELinux context repair on `/data/local/<activeBaseFolderName>`
     * so Hollow Mount's File Manager, Gallery, and isolated apps can read/write immediately.
     */
    fun repairVaultPermissionsBlocking(): Boolean {
        val folderName = IsolationRuleManager.getActiveBaseFolderName()
        val activeVaultPath = "/data/local/$folderName"
        val script = """
            VAULT=${shellQuote(activeVaultPath)}
            MGR_PKG='${IsolationRuleManager.MODULE_PKG}'
            appops set "${'$'}MGR_PKG" MANAGE_EXTERNAL_STORAGE allow 2>/dev/null || true
            appops set "${'$'}MGR_PKG" LEGACY_storage allow 2>/dev/null || true
            chmod 0711 /data /data/local 2>/dev/null || true
            mkdir -p "${'$'}VAULT/Hollow_Drive" "${'$'}VAULT/Hollow_Drive/Android/media" "${'$'}VAULT/Hollow_Drive/DCIM/Camera" "${'$'}VAULT/Hollow_Drive/Pictures" "${'$'}VAULT/Hollow_Drive/Movies" "${'$'}VAULT/Hollow_Drive/Music" "${'$'}VAULT/Hollow_Drive/Download" "${'$'}VAULT/Hollow_Drive/Documents" "${'$'}VAULT/Hollow_Drive/Telegram" "${'$'}VAULT/Drives" 2>/dev/null || true
            touch "${'$'}VAULT/.nomedia" "${'$'}VAULT/Hollow_Drive/.nomedia" 2>/dev/null || true
            chown -R 1023:1023 "${'$'}VAULT" 2>/dev/null || true
            chmod -R 2777 "${'$'}VAULT/Hollow_Drive" "${'$'}VAULT/Drives" 2>/dev/null || true
            chmod 0711 "${'$'}VAULT" 2>/dev/null || true
            chcon -R u:object_r:media_rw_data_file:s0 "${'$'}VAULT" 2>/dev/null || true
        """.trimIndent()
        return try {
            MountManager.runAsRoot(script, timeoutSeconds = 8L).exitCode == 0
        } catch (_: Throwable) {
            false
        }
    }

    @Synchronized
    internal fun syncAndMountBlocking(packages: Set<String>): Boolean {
        val allPkgs = LinkedHashSet<String>()
        allPkgs.addAll(mountedPackages)
        allPkgs.addAll(packages)
        allPkgs.remove(IsolationRuleManager.MODULE_PKG)

        val folderName = IsolationRuleManager.getActiveBaseFolderName()
        val activeVaultPath = "/data/local/$folderName"

        val pkgLoopBuilder = StringBuilder()
        for (pkg in allPkgs) {
            if (!IsolationRuleManager.isValidPackageName(pkg)) continue
            val qPkg = shellQuote(pkg)
            pkgLoopBuilder.append("prepare_app_sandbox $qPkg\n")
        }

        val innerScript = """
            VAULT=${shellQuote(activeVaultPath)}
            LOWER='$LOWER_DATA_MEDIA_0'
            MGR_PKG='${IsolationRuleManager.MODULE_PKG}'

            # 1. Grant Hollow Mount full storage access via appops so File Manager never fails
            appops set "${'$'}MGR_PKG" MANAGE_EXTERNAL_STORAGE allow 2>/dev/null || true
            appops set "${'$'}MGR_PKG" LEGACY_storage allow 2>/dev/null || true
            pm grant "${'$'}MGR_PKG" android.permission.READ_EXTERNAL_STORAGE 2>/dev/null || true
            pm grant "${'$'}MGR_PKG" android.permission.WRITE_EXTERNAL_STORAGE 2>/dev/null || true

            # 2. Ensure /data and /data/local have traverse-only (0711) permissions and pre-create shared standard folders
            chmod 0711 /data /data/local 2>/dev/null || true
            mkdir -p "${'$'}VAULT/Hollow_Drive" "${'$'}VAULT/Hollow_Drive/Android/media" "${'$'}VAULT/Hollow_Drive/DCIM/Camera" "${'$'}VAULT/Hollow_Drive/Pictures" "${'$'}VAULT/Hollow_Drive/Movies" "${'$'}VAULT/Hollow_Drive/Music" "${'$'}VAULT/Hollow_Drive/Download" "${'$'}VAULT/Hollow_Drive/Documents" "${'$'}VAULT/Hollow_Drive/Telegram" "${'$'}VAULT/Drives" 2>/dev/null || true
            touch "${'$'}VAULT/.nomedia" "${'$'}VAULT/Hollow_Drive/.nomedia" 2>/dev/null || true

            prepare_app_sandbox() {
                PKG="${'$'}1"
                mkdir -p "${'$'}VAULT/Hollow_Drive/Android/media/${'$'}PKG" "${'$'}VAULT/Drives/${'$'}PKG" "${'$'}VAULT/Drives/${'$'}PKG/Android/media/${'$'}PKG" "${'$'}VAULT/Drives/${'$'}PKG/DCIM/Camera" "${'$'}VAULT/Drives/${'$'}PKG/Pictures" "${'$'}VAULT/Drives/${'$'}PKG/Movies" "${'$'}VAULT/Drives/${'$'}PKG/Music" "${'$'}VAULT/Drives/${'$'}PKG/Download" "${'$'}VAULT/Drives/${'$'}PKG/Documents" "${'$'}VAULT/Drives/${'$'}PKG/Telegram" 2>/dev/null || true
                touch "${'$'}VAULT/Drives/${'$'}PKG/.nomedia" 2>/dev/null || true
                if [ -d "${'$'}LOWER/Android/data/${'$'}PKG" ]; then
                    restorecon -R "${'$'}LOWER/Android/data/${'$'}PKG" 2>/dev/null || true
                fi
                appops set "${'$'}PKG" LEGACY_storage allow 2>/dev/null || true
                appops set "${'$'}PKG" MANAGE_EXTERNAL_STORAGE allow 2>/dev/null || true
                pm grant "${'$'}PKG" android.permission.READ_EXTERNAL_STORAGE 2>/dev/null || true
                pm grant "${'$'}PKG" android.permission.WRITE_EXTERNAL_STORAGE 2>/dev/null || true
            }

            $pkgLoopBuilder

            # 3. Set media_rw ownership, 2777 on drives, 0711 traverse-only on outer vault container, and media_rw_data_file:s0 label
            chown -R 1023:1023 "${'$'}VAULT" 2>/dev/null || true
            chmod -R 2777 "${'$'}VAULT/Hollow_Drive" "${'$'}VAULT/Drives" 2>/dev/null || true
            chmod 0711 "${'$'}VAULT" 2>/dev/null || true
            chcon -R u:object_r:media_rw_data_file:s0 "${'$'}VAULT" 2>/dev/null || true

            # 4. Purge any leaked MediaProvider index rows in background so root setup never blocks on app_process boot
            (content delete --uri content://media/external/file --where "_data LIKE '/data/local/%' OR _data LIKE '%/.HollowMount/%'" >/dev/null 2>&1 &)
        """.trimIndent()

        val wrappedGlobalScript = """
            if command -v nsenter >/dev/null 2>&1; then
                nsenter -t 1 -m -- sh -c ${shellQuote(innerScript)}
            else
                sh -c ${shellQuote(innerScript)}
            fi
        """.trimIndent()

        val res = MountManager.runAsRoot(wrappedGlobalScript, timeoutSeconds = 20L)
        if (res.exitCode == 0) {
            baseInitialized.set(true)
            mountedPackages.addAll(allPkgs)
            val now = System.currentTimeMillis()
            for (p in allPkgs) {
                lastMountMsByPkg[p] = now
            }
            IsolationRuleManager.clearInitializedCache()
            _mountEpoch.value = now
            return true
        }
        return false
    }
}
