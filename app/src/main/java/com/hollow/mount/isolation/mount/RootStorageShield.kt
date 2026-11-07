package com.hollow.mount.isolation.mount

import com.hollow.mount.isolation.model.IsolationRuleManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Root-backed storage shield for Android 11–16 (Option 1).
 *
 * 1. Physical files live in `/data/media/.hollow_mount` (`Hollow_Drive`, `Drives/<pkg>`,
 *    `EncryptedDrives/<pkg>`), which is outside `/data/media/0` (`/storage/emulated/0`) so
 *    Google Files, ZArchiver, Solid Explorer, and all `MANAGE_EXTERNAL_STORAGE` apps cannot
 *    see or access it even with "Show hidden files" enabled.
 * 2. Bind-mounts `/data/media/.hollow_mount` into Hollow Mount's own private
 *    `/storage/emulated/0/Android/data/com.hollow.mount/files/.HollowMount` and into each
 *    enabled app's private `/storage/emulated/0/Android/data/<pkg>/files/.HollowMount` directory.
 *    On Android 11–16, the OS blocks all third-party apps from reading another app's
 *    `Android/data/<pkg>` folder, while `<pkg>` itself and Hollow Mount access the mounted
 *    drives at 100% native filesystem speed.
 */
object RootStorageShield {

    const val MASTER_VAULT_ROOT = "/data/media/.hollow_mount"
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
     * Asynchronously initializes `/data/media/.hollow_mount` and bind-mounts the master vault
     * into Hollow Mount (`com.hollow.mount`) and all [isolatedPackages].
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
     * Asynchronously ensures a single package's private `Android/data/<pkg>/files/.HollowMount`
     * mount points are attached to `/data/media/.hollow_mount` (including inside any newly
     * spawned PID of [pkg]).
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
     * Synchronously ensures Hollow Mount's own vault mount (and optional [pkg] drive mount)
     * is attached before `FileManagerViewModel` reads files on `Dispatchers.IO`.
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
     * Fast root permission & SELinux context repair on `/data/media/.hollow_mount` so Hollow Mount's
     * File Manager and Gallery can read any newly created subfolder or file immediately.
     */
    fun repairVaultPermissionsBlocking(): Boolean {
        val script = """
            MASTER='$MASTER_VAULT_ROOT'
            if [ -d "${'$'}MASTER" ]; then
                chown -R 1023:1078 "${'$'}MASTER" 2>/dev/null || chown -R 1023:1023 "${'$'}MASTER" 2>/dev/null || true
                chmod -R 2777 "${'$'}MASTER" 2>/dev/null || true
                chcon -R u:object_r:media_rw_data_file:s0 "${'$'}MASTER" 2>/dev/null || true
            fi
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

        val pkgLoopBuilder = StringBuilder()
        for (pkg in allPkgs) {
            if (!IsolationRuleManager.isValidPackageName(pkg)) continue
            val qPkg = shellQuote(pkg)
            pkgLoopBuilder.append("mount_app_sandbox $qPkg\n")
        }

        val innerScript = """
            MASTER='$MASTER_VAULT_ROOT'
            LOWER='$LOWER_DATA_MEDIA_0'
            MGR_PKG='${IsolationRuleManager.MODULE_PKG}'

            mkdir -p "${'$'}MASTER/Hollow_Drive" "${'$'}MASTER/Drives"

            ensure_app_android_data_dir() {
                PKG_NAME="${'$'}1"
                APP_DATA_DIR="${'$'}LOWER/Android/data/${'$'}PKG_NAME"
                APP_FILES_DIR="${'$'}APP_DATA_DIR/files"
                APP_HM_DIR="${'$'}APP_FILES_DIR/.HollowMount"
                mkdir -p "${'$'}APP_HM_DIR" 2>/dev/null || true
                APP_UID=${'$'}(stat -c '%u' "/data/user/0/${'$'}PKG_NAME" 2>/dev/null || stat -c '%u' "/data/data/${'$'}PKG_NAME" 2>/dev/null || echo "")
                if [ -n "${'$'}APP_UID" ]; then
                    chown "${'$'}APP_UID:1078" "${'$'}APP_DATA_DIR" "${'$'}APP_FILES_DIR" 2>/dev/null || chown "${'$'}APP_UID:1023" "${'$'}APP_DATA_DIR" "${'$'}APP_FILES_DIR" 2>/dev/null || true
                    chmod 2770 "${'$'}APP_DATA_DIR" 2>/dev/null || true
                    chmod 2777 "${'$'}APP_FILES_DIR" "${'$'}APP_HM_DIR" 2>/dev/null || true
                fi
                chcon -R u:object_r:media_rw_data_file:s0 "${'$'}APP_DATA_DIR" 2>/dev/null || true
            }

            bind_dir() {
                SRC="${'$'}1"
                DST="${'$'}2"
                mkdir -p "${'$'}SRC" "${'$'}DST" 2>/dev/null || true
                if ! grep -Fq " ${'$'}DST " /proc/mounts 2>/dev/null; then
                    cp -rn "${'$'}DST/." "${'$'}SRC/" 2>/dev/null || true
                    mount --bind "${'$'}SRC" "${'$'}DST" 2>/dev/null || true
                fi
            }

            bind_all_trees() {
                SRC="${'$'}1"
                REL_ANDROID_DATA="${'$'}2"
                bind_dir "${'$'}SRC" "${'$'}LOWER/${'$'}REL_ANDROID_DATA"
                for TREE in "/mnt/pass_through/0/emulated/0" "/mnt/runtime/write/emulated/0" "/mnt/runtime/read/emulated/0" "/mnt/runtime/default/emulated/0" "/storage/emulated/0"; do
                    if [ -d "${'$'}TREE/Android/data" ]; then
                        mkdir -p "${'$'}TREE/${'$'}REL_ANDROID_DATA" 2>/dev/null || true
                        if ! grep -Fq " ${'$'}TREE/${'$'}REL_ANDROID_DATA " /proc/mounts 2>/dev/null; then
                            mount --bind "${'$'}SRC" "${'$'}TREE/${'$'}REL_ANDROID_DATA" 2>/dev/null || true
                        fi
                    fi
                done
            }

            # 1. Bind-mount the master vault into Hollow Mount's own private Android/data directory
            ensure_app_android_data_dir "${'$'}MGR_PKG"
            MGR_REL="Android/data/${'$'}MGR_PKG/files/.HollowMount"
            bind_all_trees "${'$'}MASTER/Hollow_Drive" "${'$'}MGR_REL/Hollow_Drive"
            bind_all_trees "${'$'}MASTER/Drives" "${'$'}MGR_REL/Drives"

            for PID in ${'$'}(pidof "${'$'}MGR_PKG" 2>/dev/null); do
                if command -v nsenter >/dev/null 2>&1; then
                    nsenter -t "${'$'}PID" -m -- sh -c "
                        mkdir -p '/storage/emulated/0/${'$'}MGR_REL/Hollow_Drive' '/storage/emulated/0/${'$'}MGR_REL/Drives' 2>/dev/null || true
                        grep -Fq ' /storage/emulated/0/${'$'}MGR_REL/Hollow_Drive ' /proc/mounts || mount --bind '${'$'}MASTER/Hollow_Drive' '/storage/emulated/0/${'$'}MGR_REL/Hollow_Drive' 2>/dev/null || true
                        grep -Fq ' /storage/emulated/0/${'$'}MGR_REL/Drives ' /proc/mounts || mount --bind '${'$'}MASTER/Drives' '/storage/emulated/0/${'$'}MGR_REL/Drives' 2>/dev/null || true
                    " 2>/dev/null || true
                fi
            done

            mount_app_sandbox() {
                PKG="${'$'}1"
                ensure_app_android_data_dir "${'$'}PKG"
                APP_REL="Android/data/${'$'}PKG/files/.HollowMount"
                mkdir -p "${'$'}MASTER/Drives/${'$'}PKG"
                bind_all_trees "${'$'}MASTER/Hollow_Drive" "${'$'}APP_REL/Hollow_Drive"
                bind_all_trees "${'$'}MASTER/Drives/${'$'}PKG" "${'$'}APP_REL/Separate_Drive"

                for PID in ${'$'}(pidof "${'$'}PKG" 2>/dev/null); do
                    if command -v nsenter >/dev/null 2>&1; then
                        nsenter -t "${'$'}PID" -m -- sh -c "
                            mkdir -p '/storage/emulated/0/${'$'}APP_REL/Hollow_Drive' '/storage/emulated/0/${'$'}APP_REL/Separate_Drive' 2>/dev/null || true
                            if ! grep -Fq ' /storage/emulated/0/${'$'}APP_REL/Hollow_Drive ' /proc/mounts; then
                                cp -rn '/storage/emulated/0/${'$'}APP_REL/Hollow_Drive/.' '${'$'}MASTER/Hollow_Drive/' 2>/dev/null || true
                                mount --bind '${'$'}MASTER/Hollow_Drive' '/storage/emulated/0/${'$'}APP_REL/Hollow_Drive' 2>/dev/null || true
                            fi
                            if ! grep -Fq ' /storage/emulated/0/${'$'}APP_REL/Separate_Drive ' /proc/mounts; then
                                cp -rn '/storage/emulated/0/${'$'}APP_REL/Separate_Drive/.' '${'$'}MASTER/Drives/${'$'}PKG/' 2>/dev/null || true
                                mount --bind '${'$'}MASTER/Drives/${'$'}PKG' '/storage/emulated/0/${'$'}APP_REL/Separate_Drive' 2>/dev/null || true
                            fi
                        " 2>/dev/null || true
                    fi
                done
            }

            $pkgLoopBuilder

            # 2. Ensure ownership (media_rw:ext_data_rw = 1023:1078), world-shared permissions inside the vault, and SELinux label
            chown -R 1023:1078 "${'$'}MASTER" 2>/dev/null || chown -R 1023:1023 "${'$'}MASTER" 2>/dev/null || true
            chmod -R 2777 "${'$'}MASTER" 2>/dev/null || true
            chcon -R u:object_r:media_rw_data_file:s0 "${'$'}MASTER" 2>/dev/null || true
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
