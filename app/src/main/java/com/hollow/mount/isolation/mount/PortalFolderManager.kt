package com.hollow.mount.isolation.mount

import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.os.Process
import com.hollow.mount.isolation.model.IsolationRuleManager
import com.hollow.mount.isolation.model.SettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

data class PortalFolderStatus(
    val enabled: Boolean = false,
    val isMounted: Boolean = false,
    val isBusy: Boolean = false,
    val relativePath: String = SettingsStore.DEFAULT_PORTAL_REL_PATH,
    val phoneVisiblePath: String = "/storage/emulated/0/${SettingsStore.DEFAULT_PORTAL_REL_PATH}",
    val sourceDrivePath: String = "/data/local/${IsolationRuleManager.DEFAULT_BASE_FOLDER_NAME}/Hollow_Drive/${PortalFolderManager.PORTAL_SUBDIR_NAME}",
    val hideFromGallery: Boolean = true,
    val vaultLocked: Boolean = false,
    val encryptedBacked: Boolean = false,
    val summary: String = "Off • Create a dedicated Portal folder backed by Hollow Drive",
    val lastDiagnostic: String? = null,
    val lastError: String? = null
)

data class PortalOpResult(
    val success: Boolean,
    val message: String
)

data class PortalExplorerFolder(
    val name: String,
    val relativePath: String,
    val childFolderCount: Int = -1,
    val totalItemCount: Int = -1,
    val isCurrentPortal: Boolean = false
)

/**
 * Exposes a dedicated `Hollow_Drive/Portal` folder inside shared phone storage
 * (`/storage/emulated/0/<Folder>`) using kernel bind-mounts underneath Android's FUSE /
 * MediaProvider layer (`/data/media/0/<Folder>` and `/mnt/pass_through/0/emulated/0/<Folder>`)
 * across PID 1, `MediaProvider`, `vold`, `installd`, `zygote64`/`usap64`, and active pass-through
 * namespaces.
 *
 * IMPORTANT SECURITY DESIGN:
 * Only the dedicated subfolder `/data/local/<vault>/Hollow_Drive/Portal` is mounted to Phone
 * Storage — NEVER the entire `Hollow_Drive` root! All existing private files and app folders
 * inside `Hollow_Drive` remain hidden and isolated from Phone Storage and third-party apps.
 *
 * Requires ZERO LSPosed, ZERO Zygisk, ZERO boot scripts (`service.sh`/`sepolicy.rule`), and works
 * identically with both Standard Directory Mode and kernel `dm-crypt` AES-256-XTS Encrypted Vault.
 */
object PortalFolderManager {

    const val PORTAL_SUBDIR_NAME = "Portal"
    private const val PREFS_RUNTIME = "hollow_portal_runtime"
    private const val K_LAST_MOUNTED_REL = "last_mounted_rel"

    private val DISALLOWED_ROOT_DIRS = setOf("android", "lost+found", ".thumbnails")

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "HollowPortalSync").apply { isDaemon = true }
    }

    private val _status = MutableStateFlow(PortalFolderStatus())
    val status: StateFlow<PortalFolderStatus> = _status.asStateFlow()
    private val lastLoggedStatusEngine = AtomicReference<String?>(null)

    fun buildPhoneVisiblePath(relativePath: String): String {
        val clean = SettingsStore.sanitizePortalRelativePath(relativePath)
        return "/storage/emulated/0/$clean"
    }

    fun buildLowerMediaPath(relativePath: String): String {
        val clean = SettingsStore.sanitizePortalRelativePath(relativePath)
        return "/data/media/0/$clean"
    }

    fun buildSourcePortalPath(activeBase: String): String {
        val cleanBase = IsolationRuleManager.sanitizeFolderName(activeBase)
        return "/data/local/$cleanBase/Hollow_Drive/$PORTAL_SUBDIR_NAME"
    }

    /**
     * Normalizes a browsable parent path inside Phone Storage (`""` represents `/storage/emulated/0`).
     */
    fun normalizeBrowseParentPath(raw: String?): String {
        val norm = (raw ?: "").replace("\\", "/").replace("\u0000", "").trim()
        val parts = ArrayList<String>()
        for (seg in norm.split('/')) {
            val cleaned = seg.trim()
            when (cleaned) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
                else -> parts.add(cleaned)
            }
        }
        val joined = parts.joinToString("/")
        if (joined.isBlank()) return ""
        val firstLower = parts.first().lowercase()
        if (firstLower in DISALLOWED_ROOT_DIRS) return ""
        return joined
    }

    /**
     * Validates a single folder name to be created inside [parentRel].
     * Returns an error message string if invalid, or `null` if valid.
     */
    fun validateNewFolderName(parentRel: String, rawName: String): String? {
        val trimmed = rawName.trim()
        if (trimmed.isEmpty()) return "Enter a folder name."
        if (trimmed == "." || trimmed == "..") return "Invalid folder name."
        if (trimmed.contains('/') || trimmed.contains('\\') || trimmed.contains('\u0000')) {
            return "Folder name cannot contain slashes."
        }
        if (trimmed.startsWith(".")) return "Hidden dot-folders cannot be used as Portal."
        val normParent = normalizeBrowseParentPath(parentRel)
        if (normParent.isEmpty() && trimmed.lowercase() in DISALLOWED_ROOT_DIRS) {
            return "System folder '$trimmed' cannot be used as Portal."
        }
        if (trimmed.length > 80) return "Folder name is too long (max 80 characters)."
        return null
    }

    fun buildChildRelativePath(parentRel: String, childName: String): String {
        val normParent = normalizeBrowseParentPath(parentRel)
        val cleanChild = childName.trim()
        return if (normParent.isEmpty()) cleanChild else "$normParent/$cleanChild"
    }

    /**
     * Lists safe Phone Storage subdirectories under `/storage/emulated/0/<relativeParent>`
     * for the in-app Portal Folder Explorer. Uses direct Java File I/O when permitted and
     * falls back automatically to root listing of `/data/media/0/<relativeParent>` so it
     * works reliably even before All-Files access is granted.
     */
    fun listPhoneStorageFoldersBlocking(
        relativeParent: String,
        activePortalRel: String
    ): List<PortalExplorerFolder> {
        val normParent = normalizeBrowseParentPath(relativeParent)
        val normActive = SettingsStore.sanitizePortalRelativePath(activePortalRel)
        val isRoot = normParent.isEmpty()

        val javaDir = if (isRoot) File("/storage/emulated/0") else File("/storage/emulated/0/$normParent")
        val directChildren = runCatching {
            if (javaDir.exists() && javaDir.isDirectory && javaDir.canRead()) {
                javaDir.listFiles()?.filter { it.isDirectory }
            } else null
        }.getOrNull()

        val rawFolders: List<Triple<String, Int, Int>> = if (directChildren != null) {
            directChildren.mapNotNull { dir ->
                val name = dir.name
                if (name.startsWith(".")) return@mapNotNull null
                if (isRoot && name.lowercase() in DISALLOWED_ROOT_DIRS) return@mapNotNull null
                val visibleKids = runCatching {
                    dir.listFiles()?.filter { !it.name.startsWith(".") }
                }.getOrNull()
                val subDirCount = visibleKids?.count { it.isDirectory } ?: -1
                val totalCount = visibleKids?.size ?: -1
                Triple(name, subDirCount, totalCount)
            }
        } else {
            val lowerTarget = if (isRoot) "/data/media/0" else "/data/media/0/$normParent"
            val script = """
                TARGET=${shellQuote(lowerTarget)}
                if [ -d "${'$'}TARGET" ]; then
                    for D in "${'$'}TARGET"/*; do
                        [ -d "${'$'}D" ] || continue
                        BN=${'$'}(basename "${'$'}D")
                        printf '%s\n' "${'$'}BN"
                    done
                fi
            """.trimIndent()
            val res = runCatching { MountManager.runAsRoot(script, timeoutSeconds = 6L) }.getOrNull()
            val lines = res?.output?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
            lines.mapNotNull { name ->
                if (name.startsWith(".") || name == "*") return@mapNotNull null
                if (isRoot && name.lowercase() in DISALLOWED_ROOT_DIRS) return@mapNotNull null
                Triple(name, -1, -1)
            }
        }

        return rawFolders
            .distinctBy { it.first }
            .map { (name, subCount, totalCount) ->
                val childRel = buildChildRelativePath(normParent, name)
                PortalExplorerFolder(
                    name = name,
                    relativePath = childRel,
                    childFolderCount = subCount,
                    totalItemCount = totalCount,
                    isCurrentPortal = childRel.equals(normActive, ignoreCase = true)
                )
            }
            .sortedWith(
                compareByDescending<PortalExplorerFolder> { it.isCurrentPortal }
                    .thenBy { it.name.lowercase() }
            )
    }

    /**
     * Creates a new directory in Phone Storage (`/storage/emulated/0/<parent>/<name>`) with
     * proper `media_rw` ownership & SELinux context so both Android and HollowMount see it right away.
     * On success, [PortalOpResult.message] contains the sanitized relative path of the created folder.
     */
    fun createPhoneStorageFolderBlocking(
        relativeParent: String,
        folderName: String
    ): PortalOpResult {
        val validationErr = validateNewFolderName(relativeParent, folderName)
        if (validationErr != null) {
            return PortalOpResult(false, validationErr)
        }
        val childRel = SettingsStore.sanitizePortalRelativePath(
            buildChildRelativePath(relativeParent, folderName)
        )
        val phonePath = buildPhoneVisiblePath(childRel)
        val lowerPath = buildLowerMediaPath(childRel)

        val directOk = runCatching {
            val f = File(phonePath)
            f.exists() || f.mkdirs()
        }.getOrDefault(false)

        val rootScript = """
            DST=${shellQuote(lowerPath)}
            mkdir -p "${'$'}DST" 2>/dev/null || exit 1
            chown 1023:1023 "${'$'}DST" 2>/dev/null || true
            chmod 2777 "${'$'}DST" 2>/dev/null || true
            chcon u:object_r:media_rw_data_file:s0 "${'$'}DST" 2>/dev/null || true
            [ -d "${'$'}DST" ] && echo "CREATED_OK"
        """.trimIndent()
        val rootRes = runCatching { MountManager.runAsRoot(rootScript, timeoutSeconds = 6L) }.getOrNull()
        val rootOk = rootRes?.exitCode == 0 && rootRes.output.contains("CREATED_OK")

        return if (directOk || rootOk) {
            PortalOpResult(true, childRel)
        } else {
            PortalOpResult(false, "Could not create folder '$folderName'. Check storage/root access.")
        }
    }

    private fun getLastMountedRel(context: Context): String? {
        return runCatching {
            context.getSharedPreferences(PREFS_RUNTIME, Context.MODE_PRIVATE)
                .getString(K_LAST_MOUNTED_REL, null)
                ?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private fun setLastMountedRel(context: Context, rel: String?) {
        runCatching {
            val ed = context.getSharedPreferences(PREFS_RUNTIME, Context.MODE_PRIVATE).edit()
            if (rel.isNullOrBlank()) ed.remove(K_LAST_MOUNTED_REL) else ed.putString(K_LAST_MOUNTED_REL, rel)
            ed.commit()
        }
    }

    @Synchronized
    fun refreshStatusBlocking(context: Context): PortalFolderStatus {
        val settings = SettingsStore.load(context)
        val rel = SettingsStore.sanitizePortalRelativePath(settings.portalFolderRelativePath)
        val activeBase = IsolationRuleManager.getActiveBaseFolderName(context)
        val src = buildSourcePortalPath(activeBase)
        val lowerDst = buildLowerMediaPath(rel)
        val phoneDst = buildPhoneVisiblePath(rel)
        val vaultLocked = EncryptedVaultManager.isEncryptedContainerLocked()
        val encEnabled = EncryptedVaultManager.isEncryptedContainerEnabled()

        if (!settings.portalFolderEnabled) {
            val s = PortalFolderStatus(
                enabled = false,
                isMounted = false,
                isBusy = false,
                relativePath = rel,
                phoneVisiblePath = phoneDst,
                sourceDrivePath = src,
                hideFromGallery = settings.portalHideFromGallery,
                vaultLocked = vaultLocked,
                encryptedBacked = encEnabled,
                summary = "Off • Create a dedicated Portal folder backed by Hollow Drive"
            )
            _status.value = s
            return s
        }

        if (vaultLocked) {
            val s = PortalFolderStatus(
                enabled = true,
                isMounted = false,
                isBusy = false,
                relativePath = rel,
                phoneVisiblePath = phoneDst,
                sourceDrivePath = src,
                hideFromGallery = settings.portalHideFromGallery,
                vaultLocked = true,
                encryptedBacked = encEnabled,
                summary = "Sealed (Vault Locked) • Unlock Encrypted HollowMount to activate $phoneDst"
            )
            _status.value = s
            return s
        }

        val dmBin = EncryptedVaultManager.resolveDmHelperPath(context)
        val probeScript = """
            DM_BIN=${shellQuote(dmBin)}
            SRC=${shellQuote(src)}
            DST=${shellQuote(lowerDst)}
            if [ -e "${'$'}DM_BIN" ]; then chmod 0755 "${'$'}DM_BIN" 2>/dev/null || true; fi
            if [ -x "${'$'}DM_BIN" ]; then
                exec "${'$'}DM_BIN" portal-status "${'$'}SRC" "${'$'}DST"
            fi
            SRC_STAT=${'$'}(nsenter -t 1 -m -- stat -L -c '%d:%i' "${'$'}SRC" 2>/dev/null || stat -L -c '%d:%i' "${'$'}SRC" 2>/dev/null || echo '')
            DST_PID1=${'$'}(nsenter -t 1 -m -- stat -L -c '%d:%i' "${'$'}DST" 2>/dev/null || echo '')
            MP_PID=${'$'}(pidof com.android.providers.media.module com.google.android.providers.media.module android.process.media 2>/dev/null | awk '{print ${'$'}1}')
            DST_MP=""
            if [ -n "${'$'}MP_PID" ]; then
                DST_MP=${'$'}(nsenter -t "${'$'}MP_PID" -m -- stat -L -c '%d:%i' "${'$'}DST" 2>/dev/null || echo '')
            fi
            MATCH_1=0
            MATCH_MP=0
            [ -n "${'$'}SRC_STAT" ] && [ "${'$'}SRC_STAT" = "${'$'}DST_PID1" ] && MATCH_1=1
            if [ -z "${'$'}MP_PID" ] || { [ -n "${'$'}SRC_STAT" ] && [ "${'$'}SRC_STAT" = "${'$'}DST_MP" ]; }; then
                MATCH_MP=1
            fi
            echo "MATCH_1=${'$'}MATCH_1 MATCH_MP=${'$'}MATCH_MP SRC=${'$'}SRC_STAT DST1=${'$'}DST_PID1 DSTMP=${'$'}DST_MP ENGINE=FALLBACK"
        """.trimIndent()

        val res = runCatching { MountManager.runAsRoot(probeScript, timeoutSeconds = 6L) }.getOrNull()
        val line = res?.output?.lines()?.lastOrNull { it.contains("MATCH_1=") } ?: ""
        val match1 = line.contains("MATCH_1=1")
        val matchMp = line.contains("MATCH_MP=1")
        val isMounted = match1 && matchMp
        if (line.isNotEmpty()) {
            val usedNative = line.contains("ENGINE=NATIVE")
            val modeKey = if (usedNative) "NATIVE" else "FALLBACK"
            if (lastLoggedStatusEngine.getAndSet(modeKey) != modeKey) {
                MountManager.recordEngineLog(
                    component = "Portal",
                    usingNative = usedNative,
                    detail = "portal-status (active=$isMounted, path=$rel)"
                )
            }
        }

        val s = _status.value.copy(
            enabled = true,
            isMounted = isMounted,
            isBusy = false,
            relativePath = rel,
            phoneVisiblePath = phoneDst,
            sourceDrivePath = src,
            hideFromGallery = settings.portalHideFromGallery,
            vaultLocked = false,
            encryptedBacked = encEnabled,
            summary = if (isMounted) {
                val backing = if (encEnabled) "Encrypted Hollow_Drive/Portal" else "Hollow_Drive/Portal"
                "Active • $phoneDst → $backing"
            } else {
                "Not mounted yet • Tap Remount / Activate"
            }
        )
        _status.value = s
        return s
    }

    @Synchronized
    fun enableAndMountBlocking(
        context: Context,
        relativePath: String? = null,
        hideFromGallery: Boolean? = null
    ): PortalOpResult {
        val current = SettingsStore.load(context)
        val cleanRel = SettingsStore.sanitizePortalRelativePath(relativePath ?: current.portalFolderRelativePath)
        val hideGallery = hideFromGallery ?: current.portalHideFromGallery
        val oldMountedRel = getLastMountedRel(context)

        val updated = current.copy(
            portalFolderEnabled = true,
            portalFolderRelativePath = cleanRel,
            portalHideFromGallery = hideGallery
        )
        SettingsStore.save(context, updated)

        if (oldMountedRel != null && oldMountedRel != cleanRel) {
            unmountRelBlocking(context, oldMountedRel, removeEmptyDir = true)
        }

        if (EncryptedVaultManager.isEncryptedContainerLocked()) {
            refreshStatusBlocking(context)
            return PortalOpResult(
                true,
                "Portal saved ($cleanRel). Unlock Encrypted HollowMount to activate it in phone storage."
            )
        }

        return mountPortalInternalBlocking(context, cleanRel, hideGallery, repairAllExistingPermissions = true)
    }

    @Synchronized
    fun disableAndUnmountBlocking(context: Context): PortalOpResult {
        val current = SettingsStore.load(context)
        val cleanRel = SettingsStore.sanitizePortalRelativePath(current.portalFolderRelativePath)
        val oldRel = getLastMountedRel(context)

        SettingsStore.save(context, current.copy(portalFolderEnabled = false))

        val res = unmountRelBlocking(context, cleanRel, removeEmptyDir = true)
        if (oldRel != null && oldRel != cleanRel) {
            unmountRelBlocking(context, oldRel, removeEmptyDir = true)
        }
        setLastMountedRel(context, null)

        // Ensure Hollow_Drive root keeps .nomedia intact
        val activeBase = IsolationRuleManager.getActiveBaseFolderName(context)
        val driveRoot = "/data/local/$activeBase/Hollow_Drive"
        runCatching {
            MountManager.runAsRoot(
                "touch ${shellQuote("$driveRoot/.nomedia")} 2>/dev/null || true",
                timeoutSeconds = 4L
            )
        }

        refreshStatusBlocking(context)
        return res
    }

    /**
     * Called automatically before locking/disabling `dm-crypt` Encrypted HollowMount so the ext4
     * block device releases all bind-mount references (`EBUSY` prevention).
     */
    @Synchronized
    fun unmountPortalForVaultLockBlocking(context: Context): PortalOpResult {
        val current = SettingsStore.load(context)
        val rel = SettingsStore.sanitizePortalRelativePath(current.portalFolderRelativePath)
        val oldRel = getLastMountedRel(context)
        val res = unmountRelBlocking(context, rel, removeEmptyDir = false)
        if (oldRel != null && oldRel != rel) {
            unmountRelBlocking(context, oldRel, removeEmptyDir = false)
        }
        refreshStatusBlocking(context)
        return res
    }

    /**
     * Called on app startup, after Encrypted Vault unlock, or after vault folder rename.
     */
    @Synchronized
    fun syncWithCurrentStateBlocking(context: Context): PortalOpResult {
        val settings = SettingsStore.load(context)
        if (!settings.portalFolderEnabled) {
            refreshStatusBlocking(context)
            return PortalOpResult(true, "Portal folder disabled.")
        }
        if (EncryptedVaultManager.isEncryptedContainerLocked()) {
            unmountPortalForVaultLockBlocking(context)
            return PortalOpResult(true, "Vault locked; portal sealed.")
        }
        val rel = SettingsStore.sanitizePortalRelativePath(settings.portalFolderRelativePath)
        return mountPortalInternalBlocking(context, rel, settings.portalHideFromGallery, repairAllExistingPermissions = false)
    }

    fun syncWithCurrentStateAsync(context: Context) {
        val appCtx = context.applicationContext
        executor.execute {
            runCatching { syncWithCurrentStateBlocking(appCtx) }
        }
    }

    /**
     * Fast, non-destructive sync & lower-directory harvester called when HollowMount's File Manager
     * or Gallery refreshes. Ensures that:
     * 1. The Portal bind-mount is active in PID 1 and MediaProvider.
     * 2. Any files written to the underlying `/data/media/0/<rel>` directory by an unmounted app
     *    namespace are safely harvested into `Hollow_Drive/Portal`.
     * 3. All files inside `Hollow_Drive/Portal` have `1023:1023` and `2777`/`0666` permissions so
     *    HollowMount and external apps can immediately read and write them.
     */
    @Synchronized
    fun harvestAndRepairIfEnabledBlocking(context: Context): Boolean {
        val settings = SettingsStore.load(context)
        if (!settings.portalFolderEnabled) return false
        if (EncryptedVaultManager.isEncryptedContainerLocked()) return false

        val rel = SettingsStore.sanitizePortalRelativePath(settings.portalFolderRelativePath)
        val activeBase = IsolationRuleManager.getActiveBaseFolderName(context)
        val vaultRoot = "/data/local/$activeBase"
        val driveRoot = "$vaultRoot/Hollow_Drive"
        val src = "$driveRoot/$PORTAL_SUBDIR_NAME"
        val lowerDst = buildLowerMediaPath(rel)
        val hideFlag = if (settings.portalHideFromGallery) "1" else "0"

        val quickScript = """
            DRIVE_ROOT=${shellQuote(driveRoot)}
            SRC=${shellQuote(src)}
            REL=${shellQuote(rel)}
            DST_MEDIA=${shellQuote(lowerDst)}
            HIDE_GALLERY=$hideFlag

            mkdir -p "${'$'}SRC" 2>/dev/null || true
            if [ "${'$'}HIDE_GALLERY" = "1" ]; then
                touch "${'$'}SRC/.nomedia" 2>/dev/null || true
                chmod 0664 "${'$'}SRC/.nomedia" 2>/dev/null || true
            fi

            DRIVE_ROOT_STAT=${'$'}(nsenter -t 1 -m -- stat -L -c '%d:%i' "${'$'}DRIVE_ROOT" 2>/dev/null || stat -L -c '%d:%i' "${'$'}DRIVE_ROOT" 2>/dev/null || echo '')
            SRC_STAT=${'$'}(nsenter -t 1 -m -- stat -L -c '%d:%i' "${'$'}SRC" 2>/dev/null || stat -L -c '%d:%i' "${'$'}SRC" 2>/dev/null || echo '')
            DST_PID1=${'$'}(nsenter -t 1 -m -- stat -L -c '%d:%i' "${'$'}DST_MEDIA" 2>/dev/null || echo '')
            MP_PID=${'$'}(pidof com.android.providers.media.module com.google.android.providers.media.module android.process.media 2>/dev/null | awk '{print ${'$'}1}')
            DST_MP=""
            if [ -n "${'$'}MP_PID" ]; then
                DST_MP=${'$'}(nsenter -t "${'$'}MP_PID" -m -- stat -L -c '%d:%i' "${'$'}DST_MEDIA" 2>/dev/null || echo '')
            fi

            # Inspect true underlying /data/media/0/${'$'}REL via non-recursive bind probe in PID 1
            PROBE_MNT="/data/local/.hollow_lower_probe_${'$'}${'$'}"
            mkdir -p "${'$'}PROBE_MNT" 2>/dev/null || true
            if nsenter -t 1 -m -- mount --bind /data/media/0 "${'$'}PROBE_MNT" 2>/dev/null; then
                LOWER_DIR="${'$'}PROBE_MNT/${'$'}REL"
                LOWER_STAT=${'$'}(nsenter -t 1 -m -- stat -L -c '%d:%i' "${'$'}LOWER_DIR" 2>/dev/null || echo '')
                if [ -n "${'$'}LOWER_STAT" ] && [ -n "${'$'}SRC_STAT" ] && [ "${'$'}LOWER_STAT" != "${'$'}SRC_STAT" ] && [ "${'$'}LOWER_STAT" != "${'$'}DRIVE_ROOT_STAT" ]; then
                    nsenter -t 1 -m -- sh -c '
                        LOWER_D="${'$'}1"
                        SRC_D="${'$'}2"
                        [ -d "${'$'}LOWER_D" ] || exit 0
                        chmod 2777 "${'$'}LOWER_D" 2>/dev/null || true
                        for ITEM in "${'$'}LOWER_D"/* "${'$'}LOWER_D"/.[!.]* "${'$'}LOWER_D"/..?*; do
                            [ -e "${'$'}ITEM" ] || [ -L "${'$'}ITEM" ] || continue
                            BN=${'$'}(basename "${'$'}ITEM")
                            [ "${'$'}BN" = "." ] || [ "${'$'}BN" = ".." ] || [ "${'$'}BN" = ".nomedia" ] && continue
                            DEST="${'$'}SRC_D/${'$'}BN"
                            if [ -d "${'$'}ITEM" ] && [ -d "${'$'}DEST" ]; then
                                    cp -af "${'$'}ITEM/." "${'$'}DEST/" 2>/dev/null && rm -rf "${'$'}ITEM" 2>/dev/null || true
                                    chown -R 1023:1023 "${'$'}DEST" 2>/dev/null || true
                                    find "${'$'}DEST" -maxdepth 4 -type d -exec chmod 2777 {} + 2>/dev/null || true
                                    find "${'$'}DEST" -maxdepth 4 -type f -exec chmod 0666 {} + 2>/dev/null || true
                                    chcon -R u:object_r:media_rw_data_file:s0 "${'$'}DEST" 2>/dev/null || true
                                else
                                    if [ -e "${'$'}DEST" ]; then
                                        DEST="${'$'}SRC_D/${'$'}{BN}_${'$'}(date +%s)"
                                    fi
                                    if cp -af "${'$'}ITEM" "${'$'}DEST" 2>/dev/null && [ -e "${'$'}DEST" ]; then
                                        rm -rf "${'$'}ITEM" 2>/dev/null || true
                                        chown -R 1023:1023 "${'$'}DEST" 2>/dev/null || true
                                        [ -d "${'$'}DEST" ] && chmod -R 2777 "${'$'}DEST" 2>/dev/null || chmod 0666 "${'$'}DEST" 2>/dev/null || true
                                        chcon -R u:object_r:media_rw_data_file:s0 "${'$'}DEST" 2>/dev/null || true
                                    fi
                                fi
                            done
                        ' _ "${'$'}LOWER_DIR" "${'$'}SRC"
                    fi
                nsenter -t 1 -m -- umount "${'$'}PROBE_MNT" 2>/dev/null || nsenter -t 1 -m -- umount -l "${'$'}PROBE_MNT" 2>/dev/null || true
            fi
            rmdir "${'$'}PROBE_MNT" 2>/dev/null || true

            chown 1023:1023 "${'$'}SRC" "${'$'}SRC/.nomedia" 2>/dev/null || true
            chmod 2777 "${'$'}SRC" 2>/dev/null || true
            chcon u:object_r:media_rw_data_file:s0 "${'$'}SRC" "${'$'}SRC/.nomedia" 2>/dev/null || true

            NEED_REMOUNT=0
            if [ -z "${'$'}SRC_STAT" ] || [ "${'$'}DST_PID1" != "${'$'}SRC_STAT" ]; then
                NEED_REMOUNT=1
            fi
            if [ -n "${'$'}MP_PID" ] && [ "${'$'}DST_MP" != "${'$'}SRC_STAT" ]; then
                NEED_REMOUNT=1
            fi
            echo "NEED_REMOUNT=${'$'}NEED_REMOUNT"
        """.trimIndent()

        val res = runCatching { MountManager.runAsRoot(quickScript, timeoutSeconds = 8L) }.getOrNull()
        val needsRemount = res?.output?.contains("NEED_REMOUNT=1") != false
        if (needsRemount) {
            mountPortalInternalBlocking(context, rel, settings.portalHideFromGallery, repairAllExistingPermissions = false)
        }
        return true
    }

    @Synchronized
    fun diagnosePortalBlocking(context: Context): PortalOpResult {
        val st = refreshStatusBlocking(context)
        val rel = st.relativePath
        val activeBase = IsolationRuleManager.getActiveBaseFolderName(context)
        val driveRoot = "/data/local/$activeBase/Hollow_Drive"
        val src = buildSourcePortalPath(activeBase)
        val lowerDst = buildLowerMediaPath(rel)
        val phoneDst = buildPhoneVisiblePath(rel)
        val myPid = Process.myPid()

        val diagScript = """
            DRIVE_ROOT=${shellQuote(driveRoot)}
            SRC=${shellQuote(src)}
            DST=${shellQuote(lowerDst)}
            PT_DST=${shellQuote("/mnt/pass_through/0/emulated/0/$rel")}
            PHONE=${shellQuote(phoneDst)}
            MY_PID=$myPid

            echo "=== HollowMount Storage Portal Diagnostic ==="
            echo "Portal enabled: ${if (st.enabled) "YES" else "NO"}"
            echo "Vault encrypted locked: ${if (st.vaultLocked) "YES" else "NO"}"
            echo "Source Portal folder: ${'$'}SRC"
            echo "Phone visible folder: ${'$'}PHONE"

            DRIVE_STAT=${'$'}(nsenter -t 1 -m -- stat -L -c '%d:%i (%A %u:%g)' "${'$'}DRIVE_ROOT" 2>/dev/null || echo 'missing')
            SRC_STAT=${'$'}(nsenter -t 1 -m -- stat -L -c '%d:%i (%A %u:%g)' "${'$'}SRC" 2>/dev/null || echo 'missing')
            echo "Hollow_Drive root stat: ${'$'}DRIVE_STAT"
            echo "Portal folder stat (PID 1): ${'$'}SRC_STAT"

            DST1_STAT=${'$'}(nsenter -t 1 -m -- stat -L -c '%d:%i (%A %u:%g)' "${'$'}DST" 2>/dev/null || echo 'missing')
            echo "Lower /data/media stat (PID 1): ${'$'}DST1_STAT"

            if [ -n "${'$'}DRIVE_STAT" ] && [ "${'$'}DST1_STAT" = "${'$'}DRIVE_STAT" ]; then
                echo "ISOLATION_ERR: Phone folder points to whole Hollow_Drive root!"
            else
                echo "ISOLATION_OK: Existing Hollow_Drive root data is NOT exposed in ${'$'}PHONE"
            fi

            MP_PIDS=${'$'}(pidof com.android.providers.media.module com.google.android.providers.media.module android.process.media 2>/dev/null || true)
            if [ -n "${'$'}MP_PIDS" ]; then
                for P in ${'$'}MP_PIDS; do
                    MP_STAT=${'$'}(nsenter -t "${'$'}P" -m -- stat -L -c '%d:%i (%A %u:%g)' "${'$'}DST" 2>/dev/null || echo 'unreadable')
                    echo "MediaProvider pid=${'$'}P /data/media stat: ${'$'}MP_STAT"
                done
            else
                echo "MediaProvider PID: not running"
            fi

            if [ -d /mnt/pass_through/0/emulated/0 ]; then
                PT_STAT=${'$'}(nsenter -t 1 -m -- stat -L -c '%d:%i (%A %u:%g)' "${'$'}PT_DST" 2>/dev/null || echo 'missing')
                echo "PassThrough stat (PID 1): ${'$'}PT_STAT"
            fi

            SELF_FUSE_LS=${'$'}(nsenter -t "${'$'}MY_PID" -m -- ls -ld "${'$'}PHONE" 2>/dev/null || echo 'not_visible_in_fuse')
            echo "App FUSE view (${'$'}PHONE): ${'$'}SELF_FUSE_LS"

            echo "--- Live Read/Write Roundtrip ---"
            PROBE_NAME=".hollow_portal_probe_${'$'}${'$'}.tmp"
            if touch "${'$'}PHONE/${'$'}PROBE_NAME" 2>/dev/null; then
                if [ -e "${'$'}SRC/${'$'}PROBE_NAME" ] || nsenter -t 1 -m -- test -e "${'$'}SRC/${'$'}PROBE_NAME" 2>/dev/null; then
                    echo "ROUNDTRIP_OK: Write to ${'$'}PHONE/${'$'}PROBE_NAME appeared instantly in ${'$'}SRC"
                else
                    echo "ROUNDTRIP_MISMATCH: Written to ${'$'}PHONE but NOT found in ${'$'}SRC"
                fi
                rm -f "${'$'}PHONE/${'$'}PROBE_NAME" "${'$'}SRC/${'$'}PROBE_NAME" 2>/dev/null || true
            else
                echo "ROUNDTRIP_WRITE_SKIPPED_OR_DENIED (chmod/FUSE)"
            fi
        """.trimIndent()

        val res = runCatching { MountManager.runAsRoot(diagScript, timeoutSeconds = 10L) }
            .getOrElse { MountManager.ShellResult(1, it.message ?: "error", false) }

        val appCanSeeFolder = runCatching {
            val f = File(phoneDst)
            f.exists() && f.isDirectory
        }.getOrDefault(false)

        val fullReport = buildString {
            appendLine(res.output.trim())
            appendLine("Kotlin File(${phoneDst}).exists=${appCanSeeFolder} (AllFilesAccess=${if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager() else true})")
        }.trim()

        val roundtripOk = fullReport.contains("ROUNDTRIP_OK:") && !fullReport.contains("ISOLATION_ERR:")
        _status.value = st.copy(
            lastDiagnostic = fullReport,
            lastError = if (roundtripOk || !st.enabled) null else "Portal mount mismatch detected"
        )
        return PortalOpResult(roundtripOk || !st.enabled, fullReport)
    }

    private fun mountPortalInternalBlocking(
        context: Context,
        rel: String,
        hideFromGallery: Boolean,
        repairAllExistingPermissions: Boolean = false
    ): PortalOpResult {
        _status.value = _status.value.copy(isBusy = true, lastError = null)

        val activeBase = IsolationRuleManager.getActiveBaseFolderName(context)
        val vaultRoot = "/data/local/$activeBase"
        val driveRoot = "$vaultRoot/Hollow_Drive"
        val src = "$driveRoot/$PORTAL_SUBDIR_NAME"
        val lowerDst = buildLowerMediaPath(rel)
        val phoneDst = buildPhoneVisiblePath(rel)
        val myPid = Process.myPid()
        val dmBin = EncryptedVaultManager.resolveDmHelperPath(context)
        val encActive = EncryptedVaultManager.isEncryptedContainerEnabled()

        val script = """
            VAULT=${shellQuote(vaultRoot)}
            DRIVE_ROOT=${shellQuote(driveRoot)}
            SRC=${shellQuote(src)}
            REL=${shellQuote(rel)}
            DST_MEDIA=${shellQuote(lowerDst)}
            PHONE_DST=${shellQuote(phoneDst)}
            HIDE_GALLERY=${if (hideFromGallery) "1" else "0"}
            REPAIR_ALL=${if (repairAllExistingPermissions) "1" else "0"}
            MY_PID=$myPid
            DM_BIN=${shellQuote(dmBin)}
            DM_NAME=${shellQuote(EncryptedVaultManager.DM_NAME)}
            ENC_ACTIVE=${if (encActive) "1" else "0"}
            MARKER=${shellQuote(IsolationRuleManager.ENCRYPTED_MOUNT_MARKER)}
            if [ -e "${'$'}DM_BIN" ]; then chmod 0755 "${'$'}DM_BIN" 2>/dev/null || true; fi

            # 1. Ensure Hollow_Drive keeps .nomedia intact and create dedicated Portal subfolder (${'$'}SRC)
            chmod 0711 /data /data/local "${'$'}VAULT" 2>/dev/null || true
            mkdir -p "${'$'}DRIVE_ROOT" 2>/dev/null || true
            touch "${'$'}VAULT/.nomedia" "${'$'}DRIVE_ROOT/.nomedia" 2>/dev/null || true
            chown 1023:1023 "${'$'}DRIVE_ROOT" 2>/dev/null || true
            chmod 2777 "${'$'}DRIVE_ROOT" 2>/dev/null || true
            chcon u:object_r:media_rw_data_file:s0 "${'$'}DRIVE_ROOT" 2>/dev/null || true

            mkdir -p "${'$'}SRC" 2>/dev/null || true
            if [ ! -d "${'$'}SRC" ]; then
                echo "ERROR: Cannot create ${'$'}SRC"
                exit 10
            fi

            if [ "${'$'}HIDE_GALLERY" = "1" ]; then
                touch "${'$'}SRC/.nomedia" 2>/dev/null || true
                chmod 0664 "${'$'}SRC/.nomedia" 2>/dev/null || true
            else
                rm -f "${'$'}SRC/.nomedia" 2>/dev/null || true
            fi

            chown 1023:1023 "${'$'}SRC" 2>/dev/null || true
            chmod 2777 "${'$'}SRC" 2>/dev/null || true
            chcon u:object_r:media_rw_data_file:s0 "${'$'}SRC" 2>/dev/null || true

            DRIVE_ROOT_STAT=${'$'}(nsenter -t 1 -m -- stat -L -c '%d:%i' "${'$'}DRIVE_ROOT" 2>/dev/null || stat -L -c '%d:%i' "${'$'}DRIVE_ROOT" 2>/dev/null || echo '')
            SRC_STAT=${'$'}(nsenter -t 1 -m -- stat -L -c '%d:%i' "${'$'}SRC" 2>/dev/null || stat -L -c '%d:%i' "${'$'}SRC" 2>/dev/null || echo '')
            if [ -z "${'$'}SRC_STAT" ] || [ "${'$'}SRC_STAT" = "${'$'}DRIVE_ROOT_STAT" ]; then
                echo "ERROR: Invalid Portal source inode (${'$'}SRC)"
                exit 11
            fi

            umount_path_all_ns() {
                TP="${'$'}1"
                TP_ESC=${'$'}(printf '%s' "${'$'}TP" | sed 's/ /\\\\040/g')
                MNT_FILES=${'$'}(grep -l " ${'$'}TP_ESC " /proc/[0-9]*/mountinfo 2>/dev/null || true)
                SEEN_UMNT=""
                if grep -q " ${'$'}TP_ESC " /proc/1/mountinfo 2>/dev/null; then
                    nsenter -t 1 -m -- umount "${'$'}TP" 2>/dev/null || nsenter -t 1 -m -- umount -l "${'$'}TP" 2>/dev/null || true
                fi
                for MF in ${'$'}MNT_FILES; do
                    P="${'$'}{MF#/proc/}"
                    P="${'$'}{P%/mountinfo}"
                    [ -d "/proc/${'$'}P" ] || continue
                    NS=${'$'}(readlink "/proc/${'$'}P/ns/mnt" 2>/dev/null || true)
                    if [ -n "${'$'}NS" ]; then
                        case " ${'$'}SEEN_UMNT " in *" ${'$'}NS "*) continue ;; esac
                        SEEN_UMNT="${'$'}SEEN_UMNT ${'$'}NS"
                    fi
                    if grep -q " ${'$'}TP_ESC " "${'$'}MF" 2>/dev/null; then
                        nsenter -t "${'$'}P" -m -- umount "${'$'}TP" 2>/dev/null || nsenter -t "${'$'}P" -m -- umount -l "${'$'}TP" 2>/dev/null || true
                    fi
                done
                umount "${'$'}TP" 2>/dev/null || umount -l "${'$'}TP" 2>/dev/null || true
            }

            # 2. If DST_MEDIA currently has a stale/older bind-mount (e.g. previous full Hollow_Drive mount),
            #    unmount stale paths in ONE /proc scan across all namespaces before checking or migrating files.
            DST_CUR_STAT=${'$'}(nsenter -t 1 -m -- stat -L -c '%d:%i' "${'$'}DST_MEDIA" 2>/dev/null || echo '')
            REL_ESC=${'$'}(printf '%s' "${'$'}REL" | sed 's/ /\\\\040/g')
            if [ "${'$'}DST_CUR_STAT" != "${'$'}SRC_STAT" ]; then
                STALE_MIS=${'$'}(grep -l "/${'$'}REL_ESC " /proc/[0-9]*/mountinfo 2>/dev/null || true)
                if [ "${'$'}DST_CUR_STAT" = "${'$'}DRIVE_ROOT_STAT" ] || [ -n "${'$'}STALE_MIS" ]; then
                    if [ -x "${'$'}DM_BIN" ]; then
                        "${'$'}DM_BIN" portal-umount "${'$'}REL" >/dev/null 2>&1 || true
                    else
                        for BASE in /data/media/0 /mnt/pass_through/0/emulated/0 /mnt/runtime/default/emulated/0 /mnt/runtime/read/emulated/0 /mnt/runtime/write/emulated/0 /mnt/runtime/full/emulated/0 /mnt/androidwritable/0/emulated/0 /mnt/installer/0/emulated/0 /storage/emulated/0; do
                            TP="${'$'}BASE/${'$'}REL"
                            TP_ESC=${'$'}(printf '%s' "${'$'}TP" | sed 's/ /\\\\040/g')
                            if grep -q " ${'$'}TP_ESC " /proc/1/mountinfo ${'$'}STALE_MIS 2>/dev/null; then
                                umount_path_all_ns "${'$'}TP"
                            fi
                        done
                    fi
                    DST_CUR_STAT=${'$'}(nsenter -t 1 -m -- stat -L -c '%d:%i' "${'$'}DST_MEDIA" 2>/dev/null || echo '')
                fi
            fi

            # 3. Ensure parent folders and underlying mountpoint exist under /data/media/0 with valid media_rw permissions
            CUR_PARENT="/data/media/0"
            IFS='/'
            set -- ${'$'}REL
            unset IFS
            COUNT=${'$'}#
            IDX=0
            for SEG in "${'$'}@"; do
                IDX=${'$'}((IDX + 1))
                [ -z "${'$'}SEG" ] && continue
                CUR_PARENT="${'$'}CUR_PARENT/${'$'}SEG"
                if [ "${'$'}IDX" -lt "${'$'}COUNT" ]; then
                    if [ ! -d "${'$'}CUR_PARENT" ]; then
                        mkdir -p "${'$'}CUR_PARENT" 2>/dev/null || true
                        chown 1023:1023 "${'$'}CUR_PARENT" 2>/dev/null || true
                        chmod 0775 "${'$'}CUR_PARENT" 2>/dev/null || true
                        chcon u:object_r:media_rw_data_file:s0 "${'$'}CUR_PARENT" 2>/dev/null || true
                    fi
                fi
            done

            mkdir -p "${'$'}DST_MEDIA" 2>/dev/null || true
            if [ "${'$'}DST_CUR_STAT" != "${'$'}SRC_STAT" ]; then
                chown 1023:1023 "${'$'}DST_MEDIA" 2>/dev/null || true
                chmod 2777 "${'$'}DST_MEDIA" 2>/dev/null || true
                chcon u:object_r:media_rw_data_file:s0 "${'$'}DST_MEDIA" 2>/dev/null || true
            fi

            # 3b. Safely harvest any files sitting in the true underlying /data/media/0/${'$'}REL directory
            #     (even when /data/media/0/${'$'}REL is already covered by a bind-mount in PID 1!)
            #     using a non-recursive bind mount of /data/media/0 to a temporary probe directory.
            PROBE_MNT="/data/local/.hollow_lower_probe_${'$'}${'$'}"
            mkdir -p "${'$'}PROBE_MNT" 2>/dev/null || true
            if nsenter -t 1 -m -- mount --bind /data/media/0 "${'$'}PROBE_MNT" 2>/dev/null; then
                LOWER_DIR="${'$'}PROBE_MNT/${'$'}REL"
                LOWER_STAT=${'$'}(nsenter -t 1 -m -- stat -L -c '%d:%i' "${'$'}LOWER_DIR" 2>/dev/null || echo '')
                if [ -n "${'$'}LOWER_STAT" ] && [ "${'$'}LOWER_STAT" != "${'$'}SRC_STAT" ] && [ "${'$'}LOWER_STAT" != "${'$'}DRIVE_ROOT_STAT" ]; then
                    nsenter -t 1 -m -- sh -c '
                        LOWER_D="${'$'}1"
                        SRC_D="${'$'}2"
                        [ -d "${'$'}LOWER_D" ] || exit 0
                        chown 1023:1023 "${'$'}LOWER_D" 2>/dev/null || true
                        chmod 2777 "${'$'}LOWER_D" 2>/dev/null || true
                        chcon u:object_r:media_rw_data_file:s0 "${'$'}LOWER_D" 2>/dev/null || true
                        for ITEM in "${'$'}LOWER_D"/* "${'$'}LOWER_D"/.[!.]* "${'$'}LOWER_D"/..?*; do
                            [ -e "${'$'}ITEM" ] || [ -L "${'$'}ITEM" ] || continue
                            BN=${'$'}(basename "${'$'}ITEM")
                            [ "${'$'}BN" = "." ] || [ "${'$'}BN" = ".." ] || [ "${'$'}BN" = ".nomedia" ] && continue
                            DEST="${'$'}SRC_D/${'$'}BN"
                            if [ -d "${'$'}ITEM" ] && [ -d "${'$'}DEST" ]; then
                                cp -af "${'$'}ITEM/." "${'$'}DEST/" 2>/dev/null && rm -rf "${'$'}ITEM" 2>/dev/null || true
                                chown -R 1023:1023 "${'$'}DEST" 2>/dev/null || true
                                find "${'$'}DEST" -maxdepth 4 -type d -exec chmod 2777 {} + 2>/dev/null || true
                                find "${'$'}DEST" -maxdepth 4 -type f -exec chmod 0666 {} + 2>/dev/null || true
                                chcon -R u:object_r:media_rw_data_file:s0 "${'$'}DEST" 2>/dev/null || true
                            else
                                if [ -e "${'$'}DEST" ]; then
                                    DEST="${'$'}SRC_D/${'$'}{BN}_${'$'}(date +%s)"
                                fi
                                if cp -af "${'$'}ITEM" "${'$'}DEST" 2>/dev/null && [ -e "${'$'}DEST" ]; then
                                    rm -rf "${'$'}ITEM" 2>/dev/null || true
                                    chown -R 1023:1023 "${'$'}DEST" 2>/dev/null || true
                                    [ -d "${'$'}DEST" ] && chmod -R 2777 "${'$'}DEST" 2>/dev/null || chmod 0666 "${'$'}DEST" 2>/dev/null || true
                                    chcon -R u:object_r:media_rw_data_file:s0 "${'$'}DEST" 2>/dev/null || true
                                fi
                            fi
                        done
                    ' _ "${'$'}LOWER_DIR" "${'$'}SRC"
                fi
                nsenter -t 1 -m -- umount "${'$'}PROBE_MNT" 2>/dev/null || nsenter -t 1 -m -- umount -l "${'$'}PROBE_MNT" 2>/dev/null || true
            fi
            rmdir "${'$'}PROBE_MNT" 2>/dev/null || true

            # Ensure SRC root keeps media_rw ownership and world-accessible mode; only walk tree on explicit setup/remount
            chown 1023:1023 "${'$'}SRC" "${'$'}SRC/.nomedia" 2>/dev/null || true
            chmod 2777 "${'$'}SRC" 2>/dev/null || true
            chcon u:object_r:media_rw_data_file:s0 "${'$'}SRC" "${'$'}SRC/.nomedia" 2>/dev/null || true
            if [ "${'$'}REPAIR_ALL" = "1" ]; then
                find "${'$'}SRC" -maxdepth 4 \( ! -user 1023 -o ! -group 1023 \) -exec chown 1023:1023 {} + -exec chcon u:object_r:media_rw_data_file:s0 {} + 2>/dev/null || true
            fi

            if [ -x "${'$'}DM_BIN" ]; then
                exec "${'$'}DM_BIN" portal-mount "${'$'}VAULT" "${'$'}SRC" "${'$'}REL" "${'$'}DST_MEDIA" "${'$'}PHONE_DST" "${'$'}MY_PID" "${'$'}ENC_ACTIVE" "${'$'}DM_NAME" "${'$'}MARKER" "Hollow_Drive/$PORTAL_SUBDIR_NAME"
            fi

            DM_DEV=""
            MNT_OPTS="rw,noatime"
            if [ "${'$'}ENC_ACTIVE" = "1" ] && [ -x "${'$'}DM_BIN" ]; then
                DM_DEV=${'$'}("${'$'}DM_BIN" status "${'$'}DM_NAME" 2>/dev/null || true)
                if grep " ${'$'}VAULT " /proc/1/mounts 2>/dev/null | head -n1 | grep -q "discard"; then
                    MNT_OPTS="rw,noatime,discard"
                fi
            fi

            HOST_BASES=""
            for BASE in /mnt/pass_through/0/emulated /mnt/runtime/default/emulated /mnt/runtime/read/emulated /mnt/runtime/write/emulated /mnt/runtime/full/emulated /mnt/androidwritable/0/emulated /mnt/installer/0/emulated; do
                [ -d "${'$'}BASE/0" ] && HOST_BASES="${'$'}HOST_BASES ${'$'}BASE"
            done

            inspect_pid_mountinfo() {
                MI_PATH="${'$'}1"
                awk -v vault="${'$'}VAULT" -v dst_media="${'$'}DST_MEDIA" -v phone_dst="${'$'}PHONE_DST" -v rel="${'$'}REL" -v portal_needle="Hollow_Drive/$PORTAL_SUBDIR_NAME" -v host_bases="${'$'}HOST_BASES" '
                    BEGIN {
                        nb = split(host_bases, blist, " ")
                    }
                    {
                        mp=${'$'}5
                        gsub(/\\040/, " ", mp)
                        rt=${'$'}4
                        gsub(/\\040/, " ", rt)
                        fs=""
                        for (i=6; i<=NF; i++) {
                            if (${'$'}i == "-") { fs=${'$'}(i+1); break }
                        }
                        if (mp == vault) { vault_mnt=1 }
                        if (mp == "/data/media" || mp == "/data/media/0") { has_media=1 }
                        if (mp == "/storage/emulated" || mp == "/storage/emulated/0") {
                            if (index(rt, "Hollow_Drive") > 0 || index(rt, "Drives/") > 0 || index(rt, "empty_ro") > 0) { isolated=1 }
                            if (fs != "fuse" && fs != "fuseblk") { nonfuse=1 }
                        }
                        if (mp == dst_media && index(rt, portal_needle) > 0) { dst_ok=1 }
                        if (mp == phone_dst && index(rt, portal_needle) > 0) { phone_ok=1 }
                        for (k=1; k<=nb; k++) {
                            b=blist[k]
                            if (mp == b && (fs == "fuse" || fs == "fuseblk")) { fuse_b[k]=1 }
                            if (mp == (b "/0/" rel) && index(rt, portal_needle) > 0) { bound_b[k]=1 }
                        }
                    }
                    END {
                        if (isolated) { print "ISOLATED"; exit }
                        ntype = nonfuse ? "PASSTHROUGH" : (has_media ? "MEDIA" : "OTHER")
                        out = ntype " " (vault_mnt ? "1" : "0") " " (dst_ok ? "1" : "0") " " (phone_ok ? "1" : "0")
                        for (k=1; k<=nb; k++) {
                            if (!fuse_b[k] && !bound_b[k]) {
                                out = out " " blist[k]
                            }
                        }
                        print out
                    }
                ' "${'$'}MI_PATH" 2>/dev/null || echo "OTHER 0 0 0"
            }

            apply_portal_in_pid_batch() {
                TARGET_PID="${'$'}1"
                NEED_VAULT="${'$'}2"
                NEED_DST="${'$'}3"
                NEED_PHONE="${'$'}4"
                shift 4
                EXTRA_BASES="${'$'}*"

                # Fast exit: if everything is already verified mounted in mountinfo, zero nsenter calls needed
                if [ "${'$'}NEED_VAULT" = "0" ] && [ "${'$'}NEED_DST" = "0" ] && [ "${'$'}NEED_PHONE" = "0" ] && [ -z "${'$'}EXTRA_BASES" ]; then
                    return 0
                fi

                nsenter -t "${'$'}TARGET_PID" -m -- sh -c '
                    SRC="${'$'}1"; SRC_STAT="${'$'}2"; VAULT="${'$'}3"; MARKER="${'$'}4"
                    DM_DEV="${'$'}5"; MNT_OPTS="${'$'}6"; ENC_ACTIVE="${'$'}7"
                    DST_MEDIA="${'$'}8"; PHONE_DST="${'$'}9"; REL="${'$'}{10}"
                    NEED_VAULT="${'$'}{11}"; NEED_DST="${'$'}{12}"; NEED_PHONE="${'$'}{13}"
                    shift 13
                    if [ "${'$'}ENC_ACTIVE" = "1" ] && [ "${'$'}NEED_VAULT" = "1" ] && [ -b "${'$'}DM_DEV" ]; then
                        if [ ! -f "${'$'}VAULT/${'$'}MARKER" ]; then
                            mount -t ext4 -o "${'$'}MNT_OPTS" "${'$'}DM_DEV" "${'$'}VAULT" 2>/dev/null || true
                        fi
                    fi
                    if [ "${'$'}NEED_DST" = "1" ] && [ -d "${'$'}DST_MEDIA" ]; then
                        CUR=${'$'}(stat -L -c "%d:%i" "${'$'}DST_MEDIA" 2>/dev/null || echo "")
                        [ "${'$'}CUR" = "${'$'}SRC_STAT" ] || mount --bind "${'$'}SRC" "${'$'}DST_MEDIA" 2>/dev/null || true
                    fi
                    if [ "${'$'}NEED_PHONE" = "1" ]; then
                        [ -d "${'$'}PHONE_DST" ] || mkdir -p "${'$'}PHONE_DST" 2>/dev/null || true
                        CUR=${'$'}(stat -L -c "%d:%i" "${'$'}PHONE_DST" 2>/dev/null || echo "")
                        [ "${'$'}CUR" = "${'$'}SRC_STAT" ] || mount --bind "${'$'}SRC" "${'$'}PHONE_DST" 2>/dev/null || true
                    fi
                    for B in "${'$'}@"; do
                        [ -n "${'$'}B" ] || continue
                        TP="${'$'}B/0/${'$'}REL"
                        [ -d "${'$'}TP" ] || mkdir -p "${'$'}TP" 2>/dev/null || true
                        CUR=${'$'}(stat -L -c "%d:%i" "${'$'}TP" 2>/dev/null || echo "")
                        [ "${'$'}CUR" = "${'$'}SRC_STAT" ] || mount --bind "${'$'}SRC" "${'$'}TP" 2>/dev/null || true
                    done
                ' _ "${'$'}SRC" "${'$'}SRC_STAT" "${'$'}VAULT" "${'$'}MARKER" "${'$'}DM_DEV" "${'$'}MNT_OPTS" "${'$'}ENC_ACTIVE" "${'$'}DST_MEDIA" "${'$'}PHONE_DST" "${'$'}REL" "${'$'}NEED_VAULT" "${'$'}NEED_DST" "${'$'}NEED_PHONE" ${'$'}EXTRA_BASES 2>/dev/null || true
            }

            mount_portal_in_pid() {
                PID="${'$'}1"
                FORCE_CHECK="${'$'}{2:-0}"
                [ -d "/proc/${'$'}PID" ] || return 0
                INFO=${'$'}(inspect_pid_mountinfo "/proc/${'$'}PID/mountinfo")
                set -- ${'$'}INFO
                NTYPE="${'$'}1"; HAS_V="${'$'}2"; HAS_D="${'$'}3"; HAS_P="${'$'}4"
                [ "${'$'}NTYPE" = "ISOLATED" ] && return 0
                if [ "${'$'}FORCE_CHECK" = "0" ] && [ "${'$'}NTYPE" != "PASSTHROUGH" ] && [ "${'$'}NTYPE" != "MEDIA" ]; then
                    return 0
                fi
                shift 4 || true
                EXTRAS="${'$'}*"
                NEED_V=0; [ "${'$'}ENC_ACTIVE" = "1" ] && [ "${'$'}HAS_V" != "1" ] && NEED_V=1
                NEED_D=0; [ "${'$'}HAS_D" != "1" ] && NEED_D=1
                NEED_P=0; [ "${'$'}NTYPE" = "PASSTHROUGH" ] && [ "${'$'}HAS_P" != "1" ] && NEED_P=1
                if [ "${'$'}FORCE_CHECK" = "1" ]; then
                    NEED_D=1
                fi
                apply_portal_in_pid_batch "${'$'}PID" "${'$'}NEED_V" "${'$'}NEED_D" "${'$'}NEED_P" ${'$'}EXTRAS
            }

            # 4. Mount in PID 1 FIRST so master:N propagation handles child namespaces cleanly
            mount_portal_in_pid 1 1

            # 5. Mount explicitly into MediaProvider FUSE daemon, vold, installd, zygote, USAP, and HollowMount
            DAEMON_PIDS=${'$'}(pidof com.android.providers.media.module com.google.android.providers.media.module android.process.media vold installd zygote64 zygote usap64 usap32 2>/dev/null || true)
            SEEN_NS=${'$'}(readlink /proc/1/ns/mnt 2>/dev/null || true)
            for P in "${'$'}MY_PID" ${'$'}DAEMON_PIDS; do
                [ -n "${'$'}P" ] || continue
                [ -d "/proc/${'$'}P" ] || continue
                NS=${'$'}(readlink "/proc/${'$'}P/ns/mnt" 2>/dev/null || true)
                if [ -n "${'$'}NS" ]; then
                    case " ${'$'}SEEN_NS " in *" ${'$'}NS "*) continue ;; esac
                    SEEN_NS="${'$'}SEEN_NS ${'$'}NS"
                fi
                mount_portal_in_pid "${'$'}P" 1
            done

            # 6. Pre-filter /proc mountinfo in one fast grep pass so we skip kernel threads & native daemons,
            #    then inspect each unique namespace with ONE awk pass and zero nsenter calls when already propagated.
            CANDIDATE_MIS=${'$'}(grep -lE ' (/data/media|/storage/emulated)' /proc/[0-9]*/mountinfo 2>/dev/null || true)
            for MI in ${'$'}CANDIDATE_MIS; do
                P="${'$'}{MI#/proc/}"
                P="${'$'}{P%/mountinfo}"
                [ -d "/proc/${'$'}P" ] || continue
                NS=${'$'}(readlink "/proc/${'$'}P/ns/mnt" 2>/dev/null || true)
                if [ -n "${'$'}NS" ]; then
                    case " ${'$'}SEEN_NS " in *" ${'$'}NS "*) continue ;; esac
                    SEEN_NS="${'$'}SEEN_NS ${'$'}NS"
                fi
                mount_portal_in_pid "${'$'}P" 0
            done

            # 7. Verify mount in PID 1 and MediaProvider points strictly to SRC (Hollow_Drive/Portal), never DRIVE_ROOT
            VERIFY_1=${'$'}(nsenter -t 1 -m -- stat -L -c '%d:%i' "${'$'}DST_MEDIA" 2>/dev/null || echo '')
            if [ "${'$'}VERIFY_1" != "${'$'}SRC_STAT" ]; then
                echo "ERROR: PID 1 bind verification failed (src=${'$'}SRC_STAT, dst=${'$'}VERIFY_1)"
                exit 14
            fi

            MP_PID=${'$'}(pidof com.android.providers.media.module com.google.android.providers.media.module android.process.media 2>/dev/null | awk '{print ${'$'}1}')
            if [ -n "${'$'}MP_PID" ]; then
                VERIFY_MP=${'$'}(nsenter -t "${'$'}MP_PID" -m -- stat -L -c '%d:%i' "${'$'}DST_MEDIA" 2>/dev/null || echo '')
                if [ "${'$'}VERIFY_MP" != "${'$'}SRC_STAT" ]; then
                    echo "ERROR: MediaProvider (pid=${'$'}MP_PID) bind verification failed (src=${'$'}SRC_STAT, dst=${'$'}VERIFY_MP)"
                    exit 15
                fi
            fi

            echo "PORTAL_MOUNTED_OK:${'$'}SRC_STAT ENGINE=FALLBACK"
        """.trimIndent()

        val res = runCatching { MountManager.runAsRoot(script, timeoutSeconds = 20L) }
            .getOrElse { MountManager.ShellResult(1, it.message ?: "Mount failed", false) }

        if (res.exitCode != 0 || !res.output.contains("PORTAL_MOUNTED_OK:")) {
            val errLines = res.output.lines().map { it.trim() }.filter { it.isNotBlank() }
            val errMsg = if (errLines.isNotEmpty()) errLines.takeLast(2).joinToString(" | ")
            else "Failed to mount Portal Folder (exit ${res.exitCode})"
            MountManager.recordEngineLog(
                component = "Portal",
                usingNative = res.output.contains("ENGINE=NATIVE"),
                detail = "portal-mount failed ($rel): $errMsg"
            )
            val cur = refreshStatusBlocking(context)
            _status.value = cur.copy(isBusy = false, lastError = errMsg)
            return PortalOpResult(false, errMsg)
        }

        MountManager.recordEngineLog(
            component = "Portal",
            usingNative = res.output.contains("ENGINE=NATIVE"),
            detail = "portal-mount active ($phoneDst -> Hollow_Drive/$PORTAL_SUBDIR_NAME)"
        )
        setLastMountedRel(context, rel)
        refreshMediaStoreForPortal(context, phoneDst, hideFromGallery)

        val backing = if (encActive) "Encrypted Hollow_Drive/Portal" else "Hollow_Drive/Portal"
        val verifiedStatus = _status.value.copy(
            enabled = true,
            isMounted = true,
            isBusy = false,
            relativePath = rel,
            phoneVisiblePath = phoneDst,
            sourceDrivePath = src,
            hideFromGallery = hideFromGallery,
            vaultLocked = false,
            encryptedBacked = encActive,
            summary = "Active • $phoneDst → $backing",
            lastError = null
        )
        _status.value = verifiedStatus
        return PortalOpResult(
            true,
            "Portal active: $phoneDst writes directly to Hollow_Drive/$PORTAL_SUBDIR_NAME"
        )
    }

    private fun unmountRelBlocking(
        context: Context,
        rel: String,
        removeEmptyDir: Boolean
    ): PortalOpResult {
        val activeBase = IsolationRuleManager.getActiveBaseFolderName(context)
        val driveRoot = "/data/local/$activeBase/Hollow_Drive"
        val src = buildSourcePortalPath(activeBase)
        val lowerDst = buildLowerMediaPath(rel)
        val phoneDst = buildPhoneVisiblePath(rel)
        val removeFlag = if (removeEmptyDir) "1" else "0"

        val dmBin = EncryptedVaultManager.resolveDmHelperPath(context)
        val script = """
            DM_BIN=${shellQuote(dmBin)}
            DRIVE_ROOT=${shellQuote(driveRoot)}
            SRC=${shellQuote(src)}
            REL=${shellQuote(rel)}
            DST_MEDIA=${shellQuote(lowerDst)}
            PHONE_DST=${shellQuote(phoneDst)}
            REMOVE_EMPTY=$removeFlag
            if [ -e "${'$'}DM_BIN" ]; then chmod 0755 "${'$'}DM_BIN" 2>/dev/null || true; fi

            DRIVE_ROOT_STAT=${'$'}(nsenter -t 1 -m -- stat -L -c '%d:%i' "${'$'}DRIVE_ROOT" 2>/dev/null || stat -L -c '%d:%i' "${'$'}DRIVE_ROOT" 2>/dev/null || echo '')
            SRC_STAT=${'$'}(nsenter -t 1 -m -- stat -L -c '%d:%i' "${'$'}SRC" 2>/dev/null || stat -L -c '%d:%i' "${'$'}SRC" 2>/dev/null || echo '')

            umount_path_all_ns() {
                TP="${'$'}1"
                TP_ESC=${'$'}(printf '%s' "${'$'}TP" | sed 's/ /\\\\040/g')
                MNT_FILES=${'$'}(grep -l " ${'$'}TP_ESC " /proc/[0-9]*/mountinfo 2>/dev/null || true)
                SEEN_NS=""
                if grep -q " ${'$'}TP_ESC " /proc/1/mountinfo 2>/dev/null; then
                    nsenter -t 1 -m -- umount "${'$'}TP" 2>/dev/null || nsenter -t 1 -m -- umount -l "${'$'}TP" 2>/dev/null || true
                fi
                for MF in ${'$'}MNT_FILES; do
                    P="${'$'}{MF#/proc/}"
                    P="${'$'}{P%/mountinfo}"
                    [ -d "/proc/${'$'}P" ] || continue
                    NS=${'$'}(readlink "/proc/${'$'}P/ns/mnt" 2>/dev/null || true)
                    if [ -n "${'$'}NS" ]; then
                        case " ${'$'}SEEN_NS " in *" ${'$'}NS "*) continue ;; esac
                        SEEN_NS="${'$'}SEEN_NS ${'$'}NS"
                    fi
                    if grep -q " ${'$'}TP_ESC " "${'$'}MF" 2>/dev/null; then
                        nsenter -t "${'$'}P" -m -- umount "${'$'}TP" 2>/dev/null || nsenter -t "${'$'}P" -m -- umount -l "${'$'}TP" 2>/dev/null || true
                    fi
                done
                umount "${'$'}TP" 2>/dev/null || umount -l "${'$'}TP" 2>/dev/null || true
            }

            if [ -x "${'$'}DM_BIN" ]; then
                UMNT_NATIVE_OUT=${'$'}("${'$'}DM_BIN" portal-umount "${'$'}REL" 2>/dev/null || true)
            else
                UMNT_NATIVE_OUT=""
                for BASE in /data/media/0 /mnt/pass_through/0/emulated/0 /mnt/runtime/default/emulated/0 /mnt/runtime/read/emulated/0 /mnt/runtime/write/emulated/0 /mnt/runtime/full/emulated/0 /mnt/androidwritable/0/emulated/0 /mnt/installer/0/emulated/0 /storage/emulated/0; do
                    TP="${'$'}BASE/${'$'}REL"
                    umount_path_all_ns "${'$'}TP"
                done
            fi

            AFTER_STAT=${'$'}(nsenter -t 1 -m -- stat -L -c '%d:%i' "${'$'}DST_MEDIA" 2>/dev/null || echo '')
            if [ -n "${'$'}SRC_STAT" ] && [ "${'$'}AFTER_STAT" = "${'$'}SRC_STAT" ]; then
                echo "WARN: mount still referenced; lazy unmount attempted"
            elif [ -d "${'$'}DST_MEDIA" ] && [ -d "${'$'}SRC" ] && [ "${'$'}AFTER_STAT" != "${'$'}DRIVE_ROOT_STAT" ]; then
                # Harvest any files that may have landed in lower DST_MEDIA before removing empty mountpoint
                for ITEM in "${'$'}DST_MEDIA"/* "${'$'}DST_MEDIA"/.[!.]* "${'$'}DST_MEDIA"/..?*; do
                    [ -e "${'$'}ITEM" ] || [ -L "${'$'}ITEM" ] || continue
                    BN=${'$'}(basename "${'$'}ITEM")
                    [ "${'$'}BN" = "." ] || [ "${'$'}BN" = ".." ] || [ "${'$'}BN" = ".nomedia" ] && continue
                    DEST="${'$'}SRC/${'$'}BN"
                    if [ ! -e "${'$'}DEST" ]; then
                        cp -af "${'$'}ITEM" "${'$'}DEST" 2>/dev/null && rm -rf "${'$'}ITEM" 2>/dev/null || true
                    fi
                done
            fi

            if [ -d "${'$'}DST_MEDIA" ] && [ "${'$'}AFTER_STAT" != "${'$'}SRC_STAT" ]; then
                if [ "${'$'}REMOVE_EMPTY" = "1" ]; then
                    chmod 0775 "${'$'}DST_MEDIA" 2>/dev/null || true
                    rmdir "${'$'}DST_MEDIA" 2>/dev/null || true
                else
                    chmod 0000 "${'$'}DST_MEDIA" 2>/dev/null || true
                fi
            fi
            case "${'$'}UMNT_NATIVE_OUT" in
                *ENGINE=NATIVE*) echo "PORTAL_UNMOUNT_OK ENGINE=NATIVE" ;;
                *) echo "PORTAL_UNMOUNT_OK ENGINE=FALLBACK" ;;
            esac
        """.trimIndent()

        val res = runCatching { MountManager.runAsRoot(script, timeoutSeconds = 12L) }
            .getOrElse { MountManager.ShellResult(1, it.message ?: "Unmount failed", false) }

        val ok = res.exitCode == 0 && res.output.contains("PORTAL_UNMOUNT_OK")
        MountManager.recordEngineLog(
            component = "Portal",
            usingNative = res.output.contains("ENGINE=NATIVE"),
            detail = "portal-umount ($rel, ok=$ok)"
        )
        return if (ok) {
            PortalOpResult(true, "Portal folder unmounted cleanly.")
        } else {
            PortalOpResult(false, res.output.ifBlank { "Unmount failed (exit ${res.exitCode})" })
        }
    }

    /**
     * Notifies Android's MediaScanner about `.nomedia` state changes inside the Portal folder.
     *
     * CRITICAL: NEVER invoke `content delete --uri content://media/external/file` on a live mounted
     * folder! In Android's `MediaProvider.deleteInternal()`, deleting rows from `content://media/external/file`
     * physically executes `Os.unlink()` on the matched `_data` file paths on disk, which wipes user files
     * inside `Hollow_Drive/Portal`. Instead, `.nomedia` + `MediaScannerConnection.scanFile` non-destructively
     * marks items as `MEDIA_TYPE_NONE` (`media_type = 0`) without touching a single file on disk.
     */
    private fun refreshMediaStoreForPortal(context: Context, phoneDst: String, hideFromGallery: Boolean) {
        executor.execute {
            runCatching {
                val pathsToScan = if (hideFromGallery) {
                    arrayOf("$phoneDst/.nomedia", phoneDst)
                } else {
                    arrayOf(phoneDst)
                }
                MediaScannerConnection.scanFile(context.applicationContext, pathsToScan, null, null)
            }
        }
    }
}
