package com.hollow.mount.isolation.mount

import com.hollow.mount.isolation.model.IsolationRuleManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Root-assisted storage permission & migration manager for Android 10–16.
 *
 * Ensures `/data/media/0/<activeBaseFolderName>` (`/storage/emulated/0/<activeBaseFolderName>`)
 * has `0777` permissions, valid User-0 fscrypt encryption policy, and `media_rw` ownership so
 * both Hollow Mount's File Manager and all hooked target apps read and write from the exact
 * same physical directories without cross-fscrypt bind-mount errors or SELinux denials.
 */
object RootStorageShield {

    const val MASTER_VAULT_ROOT = "/data/media/0/.HollowMount"
    const val MASTER_HOLLOW_DRIVE = "$MASTER_VAULT_ROOT/Hollow_Drive"
    const val MASTER_DRIVES_BASE = "$MASTER_VAULT_ROOT/Drives"

    private const val LOWER_DATA_MEDIA_0 = "/data/media/0"
    private const val LEGACY_DATA_MEDIA_VAULT = "/data/media/.hollow_mount"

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
     * Fast root permission & SELinux context repair on `/data/media/0/<activeBaseFolderName>`
     * so Hollow Mount's File Manager and Gallery can read/write any subfolder or file immediately.
     */
    fun repairVaultPermissionsBlocking(): Boolean {
        val folderName = IsolationRuleManager.getActiveBaseFolderName()
        val activeVaultPath = "$LOWER_DATA_MEDIA_0/$folderName"
        val script = """
            VAULT=${shellQuote(activeVaultPath)}
            MGR_PKG='${IsolationRuleManager.MODULE_PKG}'
            appops set "${'$'}MGR_PKG" MANAGE_EXTERNAL_STORAGE allow 2>/dev/null || true
            appops set "${'$'}MGR_PKG" LEGACY_storage allow 2>/dev/null || true
            mkdir -p "${'$'}VAULT/Hollow_Drive" "${'$'}VAULT/Drives" 2>/dev/null || true
            touch "${'$'}VAULT/.nomedia" "${'$'}VAULT/Hollow_Drive/.nomedia" 2>/dev/null || true
            chown -R 1023:1023 "${'$'}VAULT" 2>/dev/null || true
            chmod -R 2777 "${'$'}VAULT" 2>/dev/null || true
            restorecon -R "${'$'}VAULT" 2>/dev/null || true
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
        val activeVaultPath = "$LOWER_DATA_MEDIA_0/$folderName"

        val pkgLoopBuilder = StringBuilder()
        for (pkg in allPkgs) {
            if (!IsolationRuleManager.isValidPackageName(pkg)) continue
            val qPkg = shellQuote(pkg)
            pkgLoopBuilder.append("prepare_app_sandbox $qPkg\n")
        }

        val innerScript = """
            VAULT=${shellQuote(activeVaultPath)}
            LOWER='$LOWER_DATA_MEDIA_0'
            LEGACY_MASTER='$LEGACY_DATA_MEDIA_VAULT'
            MGR_PKG='${IsolationRuleManager.MODULE_PKG}'

            # 1. Grant Hollow Mount full storage access via appops so File Manager never fails
            appops set "${'$'}MGR_PKG" MANAGE_EXTERNAL_STORAGE allow 2>/dev/null || true
            appops set "${'$'}MGR_PKG" LEGACY_storage allow 2>/dev/null || true
            pm grant "${'$'}MGR_PKG" android.permission.READ_EXTERNAL_STORAGE 2>/dev/null || true
            pm grant "${'$'}MGR_PKG" android.permission.WRITE_EXTERNAL_STORAGE 2>/dev/null || true

            # 2. Unmount any stale Android/data/.HollowMount bind mounts from previous versions and heal SELinux contexts
            grep -F '.HollowMount' /proc/mounts 2>/dev/null | awk '{print ${'$'}2}' | sort -r | while read -r MNT_TARGET; do
                if [ -n "${'$'}MNT_TARGET" ]; then
                    umount -l "${'$'}MNT_TARGET" 2>/dev/null || true
                fi
            done
            restorecon -R "${'$'}LOWER/Android/data/${'$'}MGR_PKG" 2>/dev/null || true

            # 3. Ensure active vault directories exist inside User 0 media storage (/data/media/0/<folderName>)
            mkdir -p "${'$'}VAULT/Hollow_Drive" "${'$'}VAULT/Drives" 2>/dev/null || true
            touch "${'$'}VAULT/.nomedia" "${'$'}VAULT/Hollow_Drive/.nomedia" 2>/dev/null || true

            # 4. Migrate any files from legacy /data/media/.hollow_mount or Android/data/.HollowMount if present
            if [ -d "${'$'}LEGACY_MASTER/Hollow_Drive" ]; then
                cp -rn "${'$'}LEGACY_MASTER/Hollow_Drive/." "${'$'}VAULT/Hollow_Drive/" 2>/dev/null || true
            fi
            if [ -d "${'$'}LEGACY_MASTER/Drives" ]; then
                cp -rn "${'$'}LEGACY_MASTER/Drives/." "${'$'}VAULT/Drives/" 2>/dev/null || true
            fi
            if [ -d "${'$'}LOWER/Android/data/${'$'}MGR_PKG/files/.HollowMount/Hollow_Drive" ]; then
                cp -rn "${'$'}LOWER/Android/data/${'$'}MGR_PKG/files/.HollowMount/Hollow_Drive/." "${'$'}VAULT/Hollow_Drive/" 2>/dev/null || true
            fi

            prepare_app_sandbox() {
                PKG="${'$'}1"
                mkdir -p "${'$'}VAULT/Drives/${'$'}PKG" 2>/dev/null || true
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

            # 5. Ensure world-accessible permissions inside the vault and proper Android media_rw ownership & SELinux context
            chown -R 1023:1023 "${'$'}VAULT" 2>/dev/null || true
            chmod -R 2777 "${'$'}VAULT" 2>/dev/null || true
            restorecon -R "${'$'}VAULT" 2>/dev/null || true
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
