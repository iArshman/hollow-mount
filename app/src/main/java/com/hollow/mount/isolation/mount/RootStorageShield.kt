package com.hollow.mount.isolation.mount

import com.hollow.mount.isolation.model.IsolationRuleManager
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
 *    `Android/data/<pkg>` folder, while `<pkg>` itself accesses its own `Android/data/<pkg>`
 *    at 100% native filesystem speed with zero lag.
 * 3. Maintains an unmounted zero-extra-space hardlink mirror (`/data/media/.hollow_mount/.vault_safe`)
 *    so that even if Hollow Mount or an isolated app is uninstalled and `installd` cleans up
 *    `Android/data/<pkg>`, the underlying file inodes (`st_nlink >= 1`) are never deleted.
 */
object RootStorageShield {

    const val MASTER_VAULT_ROOT = "/data/media/.hollow_mount"
    const val MASTER_HOLLOW_DRIVE = "$MASTER_VAULT_ROOT/Hollow_Drive"
    const val MASTER_DRIVES_BASE = "$MASTER_VAULT_ROOT/Drives"
    const val MASTER_ENCRYPTED_BASE = "$MASTER_VAULT_ROOT/EncryptedDrives"
    const val MASTER_SAFE_MIRROR = "$MASTER_VAULT_ROOT/.vault_safe"

    private const val LOWER_DATA_MEDIA_0 = "/data/media/0"
    private const val LEGACY_PUBLIC_DOWNLOAD_DIR = "$LOWER_DATA_MEDIA_0/Download/.HollowMount"

    private val executor = Executors.newSingleThreadExecutor()
    private val mountedPackages = ConcurrentHashMap.newKeySet<String>()
    private val baseInitialized = AtomicBoolean(false)

    /**
     * Asynchronously initializes `/data/media/.hollow_mount`, evacuates and deletes any legacy
     * `/storage/emulated/0/Download/.HollowMount` directory so Google Files cannot read it, and
     * bind-mounts the master vault into Hollow Mount and all [isolatedPackages].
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
     * mount points are attached to `/data/media/.hollow_mount`.
     */
    fun ensurePackageMountedAsync(pkg: String) {
        val cleanPkg = IsolationRuleManager.sanitizePackageName(pkg)
        if (!IsolationRuleManager.isValidPackageName(cleanPkg)) return
        if (mountedPackages.contains(cleanPkg) && baseInitialized.get()) return
        executor.execute {
            try {
                syncAndMountBlocking(setOf(cleanPkg))
            } catch (_: Throwable) {
            }
        }
    }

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
            SAFE='$MASTER_SAFE_MIRROR'
            LOWER='$LOWER_DATA_MEDIA_0'
            MGR_PKG='${IsolationRuleManager.MODULE_PKG}'

            mkdir -p "${'$'}MASTER/Hollow_Drive" "${'$'}MASTER/Drives" "${'$'}MASTER/EncryptedDrives"
            mkdir -p "${'$'}SAFE/Hollow_Drive" "${'$'}SAFE/Drives" "${'$'}SAFE/EncryptedDrives"

            # 1. Restore any files from the unmounted hardlink mirror if an app uninstall unlinked them
            cp -anl "${'$'}SAFE/Hollow_Drive/." "${'$'}MASTER/Hollow_Drive/" 2>/dev/null || true
            cp -anl "${'$'}SAFE/Drives/." "${'$'}MASTER/Drives/" 2>/dev/null || true
            cp -anl "${'$'}SAFE/EncryptedDrives/." "${'$'}MASTER/EncryptedDrives/" 2>/dev/null || true

            # 2. Evacuate and delete legacy public /storage/emulated/0/Download/.HollowMount
            #    so Google Files and other apps with MANAGE_EXTERNAL_STORAGE cannot read it.
            for LEGACY_DIR in "$LEGACY_PUBLIC_DOWNLOAD_DIR" "${'$'}LOWER/Download/HollowMount" "${'$'}LOWER/.HollowMount" "${'$'}LOWER/Hollow_Workspace"; do
                if [ -d "${'$'}LEGACY_DIR" ]; then
                    if [ -d "${'$'}LEGACY_DIR/Hollow_Drive" ]; then
                        cp -a "${'$'}LEGACY_DIR/Hollow_Drive/." "${'$'}MASTER/Hollow_Drive/" 2>/dev/null || true
                    fi
                    if [ -d "${'$'}LEGACY_DIR/Drives" ]; then
                        cp -a "${'$'}LEGACY_DIR/Drives/." "${'$'}MASTER/Drives/" 2>/dev/null || true
                    fi
                    if [ -d "${'$'}LEGACY_DIR/EncryptedDrives" ]; then
                        cp -a "${'$'}LEGACY_DIR/EncryptedDrives/." "${'$'}MASTER/EncryptedDrives/" 2>/dev/null || true
                    fi
                    rm -rf "${'$'}LEGACY_DIR" 2>/dev/null || true
                fi
            done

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
                    # Preserve any files written into DST before the bind mount was attached
                    cp -a "${'$'}DST/." "${'$'}SRC/" 2>/dev/null || true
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

            # 3. Bind-mount the master vault into Hollow Mount's own private Android/data directory
            ensure_app_android_data_dir "${'$'}MGR_PKG"
            MGR_REL="Android/data/${'$'}MGR_PKG/files/.HollowMount"
            bind_all_trees "${'$'}MASTER/Hollow_Drive" "${'$'}MGR_REL/Hollow_Drive"
            bind_all_trees "${'$'}MASTER/Drives" "${'$'}MGR_REL/Drives"
            bind_all_trees "${'$'}MASTER/EncryptedDrives" "${'$'}MGR_REL/EncryptedDrives"

            for PID in ${'$'}(pidof "${'$'}MGR_PKG" 2>/dev/null); do
                if command -v nsenter >/dev/null 2>&1; then
                    nsenter -t "${'$'}PID" -m -- sh -c "
                        mkdir -p '/storage/emulated/0/${'$'}MGR_REL/Hollow_Drive' '/storage/emulated/0/${'$'}MGR_REL/Drives' '/storage/emulated/0/${'$'}MGR_REL/EncryptedDrives' 2>/dev/null || true
                        grep -Fq ' /storage/emulated/0/${'$'}MGR_REL/Hollow_Drive ' /proc/mounts || mount --bind '${'$'}MASTER/Hollow_Drive' '/storage/emulated/0/${'$'}MGR_REL/Hollow_Drive' 2>/dev/null || true
                        grep -Fq ' /storage/emulated/0/${'$'}MGR_REL/Drives ' /proc/mounts || mount --bind '${'$'}MASTER/Drives' '/storage/emulated/0/${'$'}MGR_REL/Drives' 2>/dev/null || true
                        grep -Fq ' /storage/emulated/0/${'$'}MGR_REL/EncryptedDrives ' /proc/mounts || mount --bind '${'$'}MASTER/EncryptedDrives' '/storage/emulated/0/${'$'}MGR_REL/EncryptedDrives' 2>/dev/null || true
                    " 2>/dev/null || true
                fi
            done

            mount_app_sandbox() {
                PKG="${'$'}1"
                ensure_app_android_data_dir "${'$'}PKG"
                APP_REL="Android/data/${'$'}PKG/files/.HollowMount"
                mkdir -p "${'$'}MASTER/Drives/${'$'}PKG" "${'$'}MASTER/EncryptedDrives/${'$'}PKG"
                bind_all_trees "${'$'}MASTER/Hollow_Drive" "${'$'}APP_REL/Hollow_Drive"
                bind_all_trees "${'$'}MASTER/Drives/${'$'}PKG" "${'$'}APP_REL/Separate_Drive"
                bind_all_trees "${'$'}MASTER/EncryptedDrives/${'$'}PKG" "${'$'}APP_REL/Encrypted_Drive"

                for PID in ${'$'}(pidof "${'$'}PKG" 2>/dev/null); do
                    if command -v nsenter >/dev/null 2>&1; then
                        nsenter -t "${'$'}PID" -m -- sh -c "
                            mkdir -p '/storage/emulated/0/${'$'}APP_REL/Hollow_Drive' '/storage/emulated/0/${'$'}APP_REL/Separate_Drive' '/storage/emulated/0/${'$'}APP_REL/Encrypted_Drive' 2>/dev/null || true
                            grep -Fq ' /storage/emulated/0/${'$'}APP_REL/Hollow_Drive ' /proc/mounts || mount --bind '${'$'}MASTER/Hollow_Drive' '/storage/emulated/0/${'$'}APP_REL/Hollow_Drive' 2>/dev/null || true
                            grep -Fq ' /storage/emulated/0/${'$'}APP_REL/Separate_Drive ' /proc/mounts || mount --bind '${'$'}MASTER/Drives/${'$'}PKG' '/storage/emulated/0/${'$'}APP_REL/Separate_Drive' 2>/dev/null || true
                            grep -Fq ' /storage/emulated/0/${'$'}APP_REL/Encrypted_Drive ' /proc/mounts || mount --bind '${'$'}MASTER/EncryptedDrives/${'$'}PKG' '/storage/emulated/0/${'$'}APP_REL/Encrypted_Drive' 2>/dev/null || true
                        " 2>/dev/null || true
                    fi
                done
            }

            $pkgLoopBuilder

            # 4. Set ownership (media_rw:media_rw = 1023:1023), world-shared permissions inside the vault, and SELinux label
            chown -R 1023:1023 "${'$'}MASTER" 2>/dev/null || true
            chmod -R 2777 "${'$'}MASTER" 2>/dev/null || true
            chcon -R u:object_r:media_rw_data_file:s0 "${'$'}MASTER" 2>/dev/null || true

            # 5. Update the unmounted hardlink mirror so uninstalling any app never loses data
            cp -al "${'$'}MASTER/Hollow_Drive/." "${'$'}SAFE/Hollow_Drive/" 2>/dev/null || true
            cp -al "${'$'}MASTER/Drives/." "${'$'}SAFE/Drives/" 2>/dev/null || true
            cp -al "${'$'}MASTER/EncryptedDrives/." "${'$'}SAFE/EncryptedDrives/" 2>/dev/null || true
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
            return true
        }
        return false
    }
}
