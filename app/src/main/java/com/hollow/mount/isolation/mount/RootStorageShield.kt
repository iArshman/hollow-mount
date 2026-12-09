package com.hollow.mount.isolation.mount

import com.hollow.mount.isolation.model.IsolationRuleManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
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
 *
 * Performance architecture:
 *  - Executes all root commands via [PersistentRootShell] (~5ms vs ~500-1500ms per `su` spawn).
 *  - Caches one-time base + per-package setup in [fullySetupPackages] so repeated app opens do zero
 *    redundant `appops`/`pm grant`/recursive `chown`/`chcon` work.
 *  - Splits heavy first-time initialization from lightweight incremental checks and scoped repairs.
 *  - Runs MediaProvider index cleanup once asynchronously on a separate background thread.
 */
object RootStorageShield {

    const val MASTER_VAULT_ROOT = "/data/local/.HollowMount"
    const val MASTER_HOLLOW_DRIVE = "$MASTER_VAULT_ROOT/Hollow_Drive"
    const val MASTER_DRIVES_BASE = "$MASTER_VAULT_ROOT/Drives"

    private const val LOWER_DATA_MEDIA_0 = "/data/media/0"

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "HollowMountSync").apply { isDaemon = true }
    }
    private val cleanupExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "HollowMediaPurge").apply { isDaemon = true }
    }

    private val mountedPackages = ConcurrentHashMap.newKeySet<String>()
    private val fullySetupPackages = ConcurrentHashMap.newKeySet<String>()
    private val appOpsGrantedPackages = ConcurrentHashMap.newKeySet<String>()
    private val baseInitialized = AtomicBoolean(false)
    private val mgrPermissionsGranted = AtomicBoolean(false)
    private val mediaPurgeScheduled = AtomicBoolean(false)

    @Volatile
    private var initializedVaultPath: String? = null

    private val _mountEpoch = MutableStateFlow(0L)
    val mountEpoch: StateFlow<Long> = _mountEpoch.asStateFlow()

    /**
     * Marks a package as needing fresh setup (called when an app is disabled or its rules reset).
     */
    fun invalidatePackage(pkg: String) {
        val cleanPkg = IsolationRuleManager.sanitizePackageName(pkg)
        fullySetupPackages.remove(cleanPkg)
        mountedPackages.remove(cleanPkg)
    }

    /**
     * Resets all cached setup state (e.g., after renaming the active vault root folder).
     */
    fun invalidateAll() {
        baseInitialized.set(false)
        initializedVaultPath = null
        fullySetupPackages.clear()
        mountedPackages.clear()
        mediaPurgeScheduled.set(false)
    }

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
     * Returns immediately (0ms, no root call) if the base vault and [pkg] are already fully set up.
     */
    fun ensurePackageMountedAsync(pkg: String) {
        if (EncryptedVaultManager.isEncryptedContainerLocked()) return
        val cleanPkg = IsolationRuleManager.sanitizePackageName(pkg)
        if (!IsolationRuleManager.isValidPackageName(cleanPkg)) return
        val activeVaultPath = "/data/local/${IsolationRuleManager.getActiveBaseFolderName()}"
        if (baseInitialized.get() &&
            initializedVaultPath == activeVaultPath &&
            fullySetupPackages.contains(cleanPkg)
        ) {
            return
        }
        executor.execute {
            try {
                syncAndMountBlocking(setOf(cleanPkg))
            } catch (_: Throwable) {
            }
        }
    }

    /**
     * Synchronously ensures Hollow Mount's vault permissions (and optional [pkg] drive)
     * are ready before reading/writing files. Uses a fast non-blocking cache check when
     * the vault and package are already initialized and accessible.
     */
    fun ensureMountedBlocking(pkg: String? = null): Boolean {
        if (EncryptedVaultManager.isEncryptedContainerLocked()) return false
        val cleanPkg = pkg?.let { IsolationRuleManager.sanitizePackageName(it) }
            ?.takeIf { IsolationRuleManager.isValidPackageName(it) }
        val activeVaultPath = "/data/local/${IsolationRuleManager.getActiveBaseFolderName()}"

        // Fast O(1) path: if already set up in this session and filesystem is writable, avoid root lock
        if (baseInitialized.get() &&
            initializedVaultPath == activeVaultPath &&
            (cleanPkg == null || fullySetupPackages.contains(cleanPkg))
        ) {
            val checkDir = if (cleanPkg != null) {
                File("$activeVaultPath/Drives/$cleanPkg")
            } else {
                File("$activeVaultPath/Hollow_Drive")
            }
            if (checkDir.exists() && checkDir.canWrite()) {
                return true
            }
        }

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
        val appCtx = com.hollow.mount.IsoVaultApp.instanceOrNull()
        if (appCtx != null) {
            PortalFolderManager.unmountPortalForVaultLockBlocking(appCtx)
        }
        val script = """
            OLD_VAULT=${shellQuote(oldPath)}
            NEW_VAULT=${shellQuote(newPath)}
            chmod 0711 /data /data/local 2>/dev/null || true
            if [ "${'$'}OLD_VAULT" != "${'$'}NEW_VAULT" ] && [ -d "${'$'}OLD_VAULT" ] && [ ! -e "${'$'}NEW_VAULT" ]; then
                mv "${'$'}OLD_VAULT" "${'$'}NEW_VAULT" 2>/dev/null || true
            fi
            mkdir -p "${'$'}NEW_VAULT/Hollow_Drive" "${'$'}NEW_VAULT/Hollow_Drive/Android/data" "${'$'}NEW_VAULT/Hollow_Drive/Android/media" "${'$'}NEW_VAULT/Hollow_Drive/DCIM/Camera" "${'$'}NEW_VAULT/Hollow_Drive/Pictures" "${'$'}NEW_VAULT/Hollow_Drive/Movies" "${'$'}NEW_VAULT/Hollow_Drive/Music" "${'$'}NEW_VAULT/Hollow_Drive/Download" "${'$'}NEW_VAULT/Hollow_Drive/Documents" "${'$'}NEW_VAULT/Hollow_Drive/Telegram" "${'$'}NEW_VAULT/Drives" 2>/dev/null || true
            touch "${'$'}NEW_VAULT/.nomedia" "${'$'}NEW_VAULT/Hollow_Drive/.nomedia" "${'$'}NEW_VAULT/Hollow_Drive/Android/data/.nomedia" 2>/dev/null || true
            chown -R 1023:1023 "${'$'}NEW_VAULT" 2>/dev/null || true
            chmod -R 2777 "${'$'}NEW_VAULT/Hollow_Drive" "${'$'}NEW_VAULT/Drives" 2>/dev/null || true
            chmod 0711 "${'$'}NEW_VAULT" 2>/dev/null || true
            chcon -R u:object_r:media_rw_data_file:s0 "${'$'}NEW_VAULT" 2>/dev/null || true
        """.trimIndent()
        return try {
            val ok = MountManager.runAsRoot(script, timeoutSeconds = 10L).exitCode == 0
            if (ok) {
                invalidateAll()
                baseInitialized.set(true)
                initializedVaultPath = newPath
                _mountEpoch.value = System.currentTimeMillis()
                if (appCtx != null) {
                    PortalFolderManager.syncWithCurrentStateAsync(appCtx)
                }
            }
            ok
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Scoped, fast root mkdir + SELinux MCS category reset for a specific directory inside
     * `/data/local/<vault>`. Touches ONLY [targetDir] and its parent chain up to the vault root
     * (never walks unrelated files in the vault).
     */
    fun ensureVaultDirWritableBlocking(targetDir: File): Boolean {
        if (EncryptedVaultManager.isEncryptedContainerLocked()) return false
        val absPath = targetDir.absolutePath
        if (!IsolationRuleManager.isVaultPath(absPath)) return false
        val folderName = IsolationRuleManager.getActiveBaseFolderName()
        val activeVaultPath = "/data/local/$folderName"
        val script = """
            VAULT=${shellQuote(activeVaultPath)}
            TARGET=${shellQuote(absPath)}
            chmod 0711 /data /data/local "${'$'}VAULT" 2>/dev/null || true
            mkdir -p "${'$'}TARGET" 2>/dev/null || true
            CUR="${'$'}TARGET"
            while [ "${'$'}CUR" != "${'$'}VAULT" ] && [ "${'$'}CUR" != "/" ] && [ "${'$'}CUR" != "." ]; do
                chown 1023:1023 "${'$'}CUR" 2>/dev/null || true
                chmod 2777 "${'$'}CUR" 2>/dev/null || true
                chcon u:object_r:media_rw_data_file:s0 "${'$'}CUR" 2>/dev/null || true
                CUR=${'$'}(dirname "${'$'}CUR")
            done
            chown -R 1023:1023 "${'$'}TARGET" 2>/dev/null || true
            chmod -R 2777 "${'$'}TARGET" 2>/dev/null || true
            chcon -R u:object_r:media_rw_data_file:s0 "${'$'}TARGET" 2>/dev/null || true
        """.trimIndent()
        return try {
            MountManager.runAsRoot(script, timeoutSeconds = 5L).exitCode == 0
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Fast root permission & SELinux context repair on `/data/local/<activeBaseFolderName>`
     * (or a scoped [targetPath] inside the vault when provided) so Hollow Mount's File Manager,
     * Gallery, and isolated apps can read/write immediately without scanning the whole vault.
     */
    fun repairVaultPermissionsBlocking(targetPath: File? = null): Boolean {
        if (EncryptedVaultManager.isEncryptedContainerLocked()) return false
        val folderName = IsolationRuleManager.getActiveBaseFolderName()
        val activeVaultPath = "/data/local/$folderName"

        if (targetPath != null && IsolationRuleManager.isVaultPath(targetPath.absolutePath)) {
            val absTarget = targetPath.absolutePath
            val script = """
                VAULT=${shellQuote(activeVaultPath)}
                TARGET=${shellQuote(absTarget)}
                chmod 0711 /data /data/local "${'$'}VAULT" 2>/dev/null || true
                CUR=${'$'}(dirname "${'$'}TARGET")
                while [ "${'$'}CUR" != "${'$'}VAULT" ] && [ "${'$'}CUR" != "/" ] && [ "${'$'}CUR" != "." ]; do
                    [ -e "${'$'}CUR" ] || break
                    chown 1023:1023 "${'$'}CUR" 2>/dev/null || true
                    chmod 2777 "${'$'}CUR" 2>/dev/null || true
                    chcon u:object_r:media_rw_data_file:s0 "${'$'}CUR" 2>/dev/null || true
                    CUR=${'$'}(dirname "${'$'}CUR")
                done
                if [ -d "${'$'}TARGET" ]; then
                    chown -R 1023:1023 "${'$'}TARGET" 2>/dev/null || true
                    find "${'$'}TARGET" -type d -exec chmod 2777 {} + 2>/dev/null || chmod -R 2777 "${'$'}TARGET" 2>/dev/null || true
                    find "${'$'}TARGET" -type f -exec chmod 0666 {} + 2>/dev/null || true
                    chcon -R u:object_r:media_rw_data_file:s0 "${'$'}TARGET" 2>/dev/null || true
                elif [ -e "${'$'}TARGET" ]; then
                    chown 1023:1023 "${'$'}TARGET" 2>/dev/null || true
                    chmod 0666 "${'$'}TARGET" 2>/dev/null || true
                    chcon u:object_r:media_rw_data_file:s0 "${'$'}TARGET" 2>/dev/null || true
                fi
            """.trimIndent()
            return try {
                MountManager.runAsRoot(script, timeoutSeconds = 5L).exitCode == 0
            } catch (_: Throwable) {
                false
            }
        }

        val mgrAppOps = if (!baseInitialized.get()) {
            """
            MGR_PKG='${IsolationRuleManager.MODULE_PKG}'
            appops set "${'$'}MGR_PKG" MANAGE_EXTERNAL_STORAGE allow 2>/dev/null || true
            appops set "${'$'}MGR_PKG" LEGACY_STORAGE allow 2>/dev/null || true
            """.trimIndent()
        } else {
            ""
        }
        val script = """
            VAULT=${shellQuote(activeVaultPath)}
            $mgrAppOps
            chmod 0711 /data /data/local 2>/dev/null || true
            mkdir -p "${'$'}VAULT/Hollow_Drive" "${'$'}VAULT/Hollow_Drive/Android/data" "${'$'}VAULT/Hollow_Drive/Android/media" "${'$'}VAULT/Hollow_Drive/DCIM/Camera" "${'$'}VAULT/Hollow_Drive/Pictures" "${'$'}VAULT/Hollow_Drive/Movies" "${'$'}VAULT/Hollow_Drive/Music" "${'$'}VAULT/Hollow_Drive/Download" "${'$'}VAULT/Hollow_Drive/Documents" "${'$'}VAULT/Hollow_Drive/Telegram" "${'$'}VAULT/Drives" 2>/dev/null || true
            touch "${'$'}VAULT/.nomedia" "${'$'}VAULT/Hollow_Drive/.nomedia" "${'$'}VAULT/Hollow_Drive/Android/data/.nomedia" 2>/dev/null || true
            chown -R 1023:1023 "${'$'}VAULT" 2>/dev/null || true
            chmod -R 2777 "${'$'}VAULT/Hollow_Drive" "${'$'}VAULT/Drives" 2>/dev/null || true
            chmod 0711 "${'$'}VAULT" 2>/dev/null || true
            chcon -R u:object_r:media_rw_data_file:s0 "${'$'}VAULT" 2>/dev/null || true
        """.trimIndent()
        return try {
            val ok = MountManager.runAsRoot(script, timeoutSeconds = 8L).exitCode == 0
            if (ok) {
                baseInitialized.set(true)
                initializedVaultPath = activeVaultPath
            }
            ok
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Ensures [file] inside the vault is readable by HollowMount (and returns true when readable).
     * Automatically repairs `0600`/`:cA,cB` permissions written directly by Root-Guarded apps.
     */
    fun ensureFileReadableBlocking(file: File): Boolean {
        if (file.exists() && file.canRead()) return true
        if (EncryptedVaultManager.isEncryptedContainerLocked()) return false
        if (!IsolationRuleManager.isVaultPath(file.absolutePath)) return file.canRead()
        repairVaultPermissionsBlocking(file)
        return file.exists() && file.canRead()
    }

    /**
     * Ensures `.nomedia` markers exist inside the vault root once on a separate background thread
     * after mount settles, without ever calling `content delete` (which physically unlinks files).
     */
    private fun scheduleMediaPurgeOnce() {
        if (!mediaPurgeScheduled.compareAndSet(false, true)) return
        cleanupExecutor.execute {
            try {
                Thread.sleep(2000L)
                val vaultPath = IsolationRuleManager.CANONICAL_BASE_PATH
                MountManager.runAsRoot(
                    "touch ${shellQuote("$vaultPath/.nomedia")} ${shellQuote("$vaultPath/Hollow_Drive/.nomedia")} 2>/dev/null || true",
                    timeoutSeconds = 6L
                )
            } catch (_: Throwable) {
            }
        }
    }

    private fun buildQuickVerifyScript(packages: Set<String>, vaultPath: String): String {
        val sb = StringBuilder()
        sb.appendLine("VAULT=${shellQuote(vaultPath)}")
        sb.appendLine("[ -d \"\$VAULT/Hollow_Drive\" ] || mkdir -p \"\$VAULT/Hollow_Drive\" \"\$VAULT/Drives\"")
        for (pkg in packages) {
            if (!IsolationRuleManager.isValidPackageName(pkg)) continue
            val qPkg = shellQuote(pkg)
            sb.appendLine("[ -d \"\$VAULT/Drives/\"$qPkg ] || mkdir -p \"\$VAULT/Drives/\"$qPkg")
        }
        return sb.toString().trimIndent()
    }

    @Synchronized
    internal fun syncAndMountBlocking(packages: Set<String>): Boolean {
        if (EncryptedVaultManager.isEncryptedContainerLocked()) return false
        val folderName = IsolationRuleManager.getActiveBaseFolderName()
        val activeVaultPath = "/data/local/$folderName"

        val validRequested = packages
            .filter { IsolationRuleManager.isValidPackageName(it) && it != IsolationRuleManager.MODULE_PKG }
            .toSet()

        val needBaseSetup = !baseInitialized.get() || initializedVaultPath != activeVaultPath
        val pendingPkgs = if (needBaseSetup) {
            LinkedHashSet<String>().apply {
                addAll(mountedPackages)
                addAll(validRequested)
                remove(IsolationRuleManager.MODULE_PKG)
            }
        } else {
            validRequested.filter { it !in fullySetupPackages }.toSet()
        }

        // LIGHT PATH: base and all requested packages are already set up
        if (!needBaseSetup && pendingPkgs.isEmpty()) {
            val hollowDrive = File("$activeVaultPath/Hollow_Drive")
            val allExistLocally = hollowDrive.exists() && hollowDrive.canWrite() &&
                validRequested.all { File("$activeVaultPath/Drives/$it").exists() }
            if (allExistLocally) {
                return true
            }
            val quickRes = MountManager.runAsRoot(
                buildQuickVerifyScript(validRequested, activeVaultPath),
                timeoutSeconds = 5L
            )
            return quickRes.exitCode == 0
        }

        val pkgLoopBuilder = StringBuilder()
        for (pkg in pendingPkgs) {
            if (!IsolationRuleManager.isValidPackageName(pkg)) continue
            val needAppOps = if (appOpsGrantedPackages.contains(pkg)) "0" else "1"
            pkgLoopBuilder.append("prepare_app_sandbox ")
                .append(shellQuote(pkg))
                .append(' ')
                .append(needAppOps)
                .append('\n')
        }

        val applyMgrAppOps = mgrPermissionsGranted.compareAndSet(false, true)
        val baseSetupBlock = if (needBaseSetup) {
            val mgrBlock = if (applyMgrAppOps) {
                """
                # 1. Grant Hollow Mount full storage access via appops once per session
                appops set "${'$'}MGR_PKG" MANAGE_EXTERNAL_STORAGE allow 2>/dev/null || true
                appops set "${'$'}MGR_PKG" LEGACY_STORAGE allow 2>/dev/null || true
                pm grant "${'$'}MGR_PKG" android.permission.READ_EXTERNAL_STORAGE 2>/dev/null || true
                pm grant "${'$'}MGR_PKG" android.permission.WRITE_EXTERNAL_STORAGE 2>/dev/null || true
                cmd package set-force-queryable "${'$'}MGR_PKG" true 2>/dev/null || true
                """.trimIndent()
            } else {
                ""
            }
            """
            $mgrBlock

            # 2. Ensure /data and /data/local have traverse-only (0711) permissions and pre-create shared standard folders
            VAULT_ALREADY_OWNED=0
            if [ -d "${'$'}VAULT/Hollow_Drive" ] && [ -d "${'$'}VAULT/Drives" ] && [ "${'$'}(stat -c '%u:%g' "${'$'}VAULT/Hollow_Drive" 2>/dev/null || echo '')" = "1023:1023" ]; then
                VAULT_ALREADY_OWNED=1
            fi
            chmod 0711 /data /data/local 2>/dev/null || true
            mkdir -p "${'$'}VAULT/Hollow_Drive" "${'$'}VAULT/Hollow_Drive/Android/data" "${'$'}VAULT/Hollow_Drive/Android/media" "${'$'}VAULT/Hollow_Drive/DCIM/Camera" "${'$'}VAULT/Hollow_Drive/Pictures" "${'$'}VAULT/Hollow_Drive/Movies" "${'$'}VAULT/Hollow_Drive/Music" "${'$'}VAULT/Hollow_Drive/Download" "${'$'}VAULT/Hollow_Drive/Documents" "${'$'}VAULT/Hollow_Drive/Telegram" "${'$'}VAULT/Drives" 2>/dev/null || true
            touch "${'$'}VAULT/.nomedia" "${'$'}VAULT/Hollow_Drive/.nomedia" "${'$'}VAULT/Hollow_Drive/Android/data/.nomedia" 2>/dev/null || true
            """.trimIndent()
        } else {
            "VAULT_ALREADY_OWNED=1"
        }

        val permissionsBlock = if (needBaseSetup) {
            """
            if [ "${'$'}VAULT_ALREADY_OWNED" = "1" ]; then
                # Fast O(1) top-level verification on unlock/re-attach (avoids walking gigabytes of user files)
                chown 1023:1023 "${'$'}VAULT" "${'$'}VAULT/Hollow_Drive" "${'$'}VAULT/Drives" "${'$'}VAULT/.nomedia" "${'$'}VAULT/Hollow_Drive/.nomedia" "${'$'}VAULT/Hollow_Drive/Android" "${'$'}VAULT/Hollow_Drive/Android/data" "${'$'}VAULT/Hollow_Drive/Android/media" "${'$'}VAULT/Hollow_Drive/Android/data/.nomedia" 2>/dev/null || true
                chmod 2777 "${'$'}VAULT/Hollow_Drive" "${'$'}VAULT/Drives" 2>/dev/null || true
                chmod 0711 "${'$'}VAULT" 2>/dev/null || true
                chcon u:object_r:media_rw_data_file:s0 "${'$'}VAULT" "${'$'}VAULT/Hollow_Drive" "${'$'}VAULT/Drives" "${'$'}VAULT/.nomedia" "${'$'}VAULT/Hollow_Drive/.nomedia" 2>/dev/null || true
            else
                # First-time vault directory initialization
                chown -R 1023:1023 "${'$'}VAULT" 2>/dev/null || true
                chmod -R 2777 "${'$'}VAULT/Hollow_Drive" "${'$'}VAULT/Drives" 2>/dev/null || true
                chmod 0711 "${'$'}VAULT" 2>/dev/null || true
                chcon -R u:object_r:media_rw_data_file:s0 "${'$'}VAULT" 2>/dev/null || true
            fi
            """.trimIndent()
        } else {
            // Incremental package setup: only touch newly added package directories (avoid full-vault recursive walk)
            val scopedFix = StringBuilder()
            for (pkg in pendingPkgs) {
                val qPkg = shellQuote(pkg)
                scopedFix.appendLine("if [ \"\$(stat -c '%u:%g' \"\$VAULT/Drives/\"$qPkg 2>/dev/null || echo '')\" != \"1023:1023\" ]; then")
                scopedFix.appendLine("    chown -R 1023:1023 \"\$VAULT/Drives/\"$qPkg \"\$VAULT/Hollow_Drive/Android/data/\"$qPkg \"\$VAULT/Hollow_Drive/Android/media/\"$qPkg 2>/dev/null || true")
                scopedFix.appendLine("    chmod -R 2777 \"\$VAULT/Drives/\"$qPkg \"\$VAULT/Hollow_Drive/Android/data/\"$qPkg \"\$VAULT/Hollow_Drive/Android/media/\"$qPkg 2>/dev/null || true")
                scopedFix.appendLine("    chcon -R u:object_r:media_rw_data_file:s0 \"\$VAULT/Drives/\"$qPkg \"\$VAULT/Hollow_Drive/Android/data/\"$qPkg \"\$VAULT/Hollow_Drive/Android/media/\"$qPkg 2>/dev/null || true")
                scopedFix.appendLine("fi")
            }
            scopedFix.toString().trimIndent()
        }

        val innerScript = """
            VAULT=${shellQuote(activeVaultPath)}
            LOWER='$LOWER_DATA_MEDIA_0'
            MGR_PKG='${IsolationRuleManager.MODULE_PKG}'

            $baseSetupBlock

            prepare_app_sandbox() {
                PKG="${'$'}1"
                DO_APPOPS="${'$'}2"
                PKG_DRIVE="${'$'}VAULT/Drives/${'$'}PKG"
                IS_NEW_PKG=1
                if [ -d "${'$'}PKG_DRIVE" ] && [ "${'$'}(stat -c '%u:%g' "${'$'}PKG_DRIVE" 2>/dev/null || echo '')" = "1023:1023" ]; then
                    IS_NEW_PKG=0
                fi
                if [ "${'$'}IS_NEW_PKG" = "1" ]; then
                    mkdir -p "${'$'}VAULT/Hollow_Drive/Android/data/${'$'}PKG/files" "${'$'}VAULT/Hollow_Drive/Android/data/${'$'}PKG/cache" "${'$'}VAULT/Hollow_Drive/Android/media/${'$'}PKG" "${'$'}PKG_DRIVE" "${'$'}PKG_DRIVE/Android/data/${'$'}PKG/files" "${'$'}PKG_DRIVE/Android/data/${'$'}PKG/cache" "${'$'}PKG_DRIVE/Android/media/${'$'}PKG" "${'$'}PKG_DRIVE/DCIM/Camera" "${'$'}PKG_DRIVE/Pictures" "${'$'}PKG_DRIVE/Movies" "${'$'}PKG_DRIVE/Music" "${'$'}PKG_DRIVE/Download" "${'$'}PKG_DRIVE/Documents" "${'$'}PKG_DRIVE/Telegram" 2>/dev/null || true
                    touch "${'$'}VAULT/Hollow_Drive/Android/data/.nomedia" "${'$'}PKG_DRIVE/.nomedia" "${'$'}PKG_DRIVE/Android/data/.nomedia" 2>/dev/null || true
                    chown -R 1023:1023 "${'$'}PKG_DRIVE" "${'$'}VAULT/Hollow_Drive/Android/data/${'$'}PKG" "${'$'}VAULT/Hollow_Drive/Android/media/${'$'}PKG" 2>/dev/null || true
                    chmod -R 2777 "${'$'}PKG_DRIVE" "${'$'}VAULT/Hollow_Drive/Android/data/${'$'}PKG" "${'$'}VAULT/Hollow_Drive/Android/media/${'$'}PKG" 2>/dev/null || true
                    chcon -R u:object_r:media_rw_data_file:s0 "${'$'}PKG_DRIVE" "${'$'}VAULT/Hollow_Drive/Android/data/${'$'}PKG" "${'$'}VAULT/Hollow_Drive/Android/media/${'$'}PKG" 2>/dev/null || true
                    if [ -d "${'$'}LOWER/Android/data/${'$'}PKG" ]; then
                        restorecon -R "${'$'}LOWER/Android/data/${'$'}PKG" 2>/dev/null || true
                    fi
                    if [ -d "/data/user/0/${'$'}PKG" ]; then
                        chmod -R go-w "/data/user/0/${'$'}PKG/files" "/data/user/0/${'$'}PKG/cache" "/data/user/0/${'$'}PKG/code_cache" 2>/dev/null || true
                    fi
                fi
                if [ "${'$'}DO_APPOPS" = "1" ]; then
                    appops set "${'$'}PKG" LEGACY_STORAGE allow 2>/dev/null || true
                    appops set "${'$'}PKG" MANAGE_EXTERNAL_STORAGE allow 2>/dev/null || true
                    pm grant "${'$'}PKG" android.permission.READ_EXTERNAL_STORAGE 2>/dev/null || true
                    pm grant "${'$'}PKG" android.permission.WRITE_EXTERNAL_STORAGE 2>/dev/null || true
                fi
            }

            $pkgLoopBuilder

            $permissionsBlock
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
            initializedVaultPath = activeVaultPath
            mountedPackages.addAll(pendingPkgs)
            fullySetupPackages.addAll(pendingPkgs)
            appOpsGrantedPackages.addAll(pendingPkgs)
            if (needBaseSetup) {
                IsolationRuleManager.clearInitializedCache()
                _mountEpoch.value = System.currentTimeMillis()
                scheduleMediaPurgeOnce()
            }
            return true
        }
        return false
    }
}
