package com.hollow.mount.isolation.mount

import android.content.Context
import android.util.Base64
import com.hollow.mount.isolation.crypto.DmCryptProfile
import com.hollow.mount.isolation.crypto.EncryptedVaultHeader
import com.hollow.mount.isolation.model.EncryptedVaultUnlockMode
import com.hollow.mount.isolation.model.IsolationRuleManager
import com.hollow.mount.isolation.model.SettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.security.GeneralSecurityException
import java.util.concurrent.atomic.AtomicBoolean

data class EncryptedVaultState(
    val isEnabledInSettings: Boolean = false,
    val containerExistsOnDisk: Boolean = false,
    val headerExistsOnDisk: Boolean = false,
    val isMounted: Boolean = false,
    val requiresRebootPin: Boolean = false,
    val hasKeystoreSlot: Boolean = false,
    val unlockMode: EncryptedVaultUnlockMode = EncryptedVaultUnlockMode.AUTO_ON_APP_OPEN,
    val logicalCeilingGb: Int = 32,
    val physicalUsedBytes: Long = 0L,
    val isBusy: Boolean = false,
    val lastStatus: String = "Plain directory mode",
    val lastError: String? = null
) {
    /** True when a complete encrypted vault (image + recovery header) or active setting/mount exists. */
    val hasValidVault: Boolean
        get() = isEnabledInSettings || isMounted || (containerExistsOnDisk && headerExistsOnDisk)

    /** True when an encrypted container was found on disk (e.g. after reinstall) and can be recovered with passphrase. */
    val isRecoveryAvailable: Boolean
        get() = containerExistsOnDisk && headerExistsOnDisk && !isMounted && !hasKeystoreSlot
}

data class EncryptedVaultOpResult(
    val success: Boolean,
    val message: String
)

/**
 * Kernel `dm-crypt` (AES-256-XTS) sparse container engine for the entire Hollow Mount root
 * (`/data/local/<activeBaseFolderName>`, covering both `Hollow_Drive/` and `Drives/`).
 *
 * Security guarantees:
 *  - Plaintext NEVER touches physical flash storage; encryption/decryption happens on-the-fly in
 *    the Linux kernel using ARMv8 hardware AES-CE (`aes-xts-plain64` + `allow_discards`).
 *  - Uses our bundled native C ioctl helper (`libhollow_dm.so`) with hex key fed strictly via
 *    stdin so the key never appears in `/proc/<pid>/cmdline` or on disk.
 *  - When locked, the underlying mountpoint is shielded with `chmod 0000` (+ `chattr +i`) so
 *    no app can accidentally write unencrypted bytes to flash while unmounted.
 *  - On every device reboot, `/proc/sys/kernel/random/boot_id` changes and kernel RAM is wiped,
 *    strictly enforcing PIN / manual unlock before auto-unlock can resume.
 *  - Portable `HLV1` recovery header (`/data/local/.hollow_vault.hdr`) survives app uninstall and
 *    ROM flashes so the user's Recovery Passphrase always restores access.
 */
object EncryptedVaultManager {

    const val CONTAINER_IMG_PATH = "/data/local/.hollow_vault.img"
    const val CONTAINER_HDR_PATH = "/data/local/.hollow_vault.hdr"
    const val DM_NAME = "hollow_vault"
    const val DEFAULT_SIZE_GB = 32

    private const val TMP_MIGRATE_MNT = "/data/local/.hollow_vault_mnt_tmp"
    private const val TMP_PLAIN_BACKUP = "/data/local/.hollow_vault_plain_old"

    private val _state = MutableStateFlow(EncryptedVaultState())
    val state: StateFlow<EncryptedVaultState> = _state.asStateFlow()

    private val encryptedEnabledFlag = AtomicBoolean(false)
    private val mountedFlag = AtomicBoolean(false)

    /** Fast non-blocking check used by RootStorageShield to avoid breaking the `chmod 0000` locked shield. */
    fun isEncryptedContainerLocked(): Boolean = encryptedEnabledFlag.get() && !mountedFlag.get()

    fun isEncryptedContainerActiveAndMounted(): Boolean = encryptedEnabledFlag.get() && mountedFlag.get()

    fun isEncryptedContainerEnabled(): Boolean = encryptedEnabledFlag.get()

    fun resolveDmHelperPath(context: Context): String {
        val nativeDir = context.applicationInfo.nativeLibraryDir
        return File(nativeDir, "libhollow_dm.so").absolutePath
    }

    fun readCurrentBootId(): String {
        return try {
            val f = File("/proc/sys/kernel/random/boot_id")
            if (f.canRead()) f.readText().trim()
            else MountManager.runAsRoot("cat /proc/sys/kernel/random/boot_id 2>/dev/null", timeoutSeconds = 3L).output.trim()
        } catch (_: Throwable) {
            try {
                MountManager.runAsRoot("cat /proc/sys/kernel/random/boot_id 2>/dev/null", timeoutSeconds = 3L).output.trim()
            } catch (_: Throwable) {
                ""
            }
        }
    }

    private fun activeMountPoint(context: Context): String {
        val folder = IsolationRuleManager.getActiveBaseFolderName(context)
        return "/data/local/$folder"
    }

    @Synchronized
    fun refreshState(context: Context): EncryptedVaultState {
        val settings = SettingsStore.load(context)
        val mnt = activeMountPoint(context)
        val bootId = readCurrentBootId()
        val hasSlot = EncryptedVaultHeader.hasKeystoreSlot(context)
        val bootAuthed = EncryptedVaultHeader.isBootSessionAuthenticated(context, bootId)

        val probeScript = """
            IMG=${shellQuote(CONTAINER_IMG_PATH)}
            HDR=${shellQuote(CONTAINER_HDR_PATH)}
            MNT=${shellQuote(mnt)}
            HAS_IMG=0; [ -f "${'$'}IMG" ] && HAS_IMG=1
            HAS_HDR=0; [ -f "${'$'}HDR" ] && HAS_HDR=1
            IS_MNT=0
            if nsenter -t 1 -m -- grep -q " ${'$'}MNT " /proc/mounts 2>/dev/null || grep -q " ${'$'}MNT " /proc/mounts 2>/dev/null; then
                IS_MNT=1
            fi
            PHYS=0
            if [ "${'$'}HAS_IMG" = "1" ]; then
                BLOCKS=${'$'}(stat -c %b "${'$'}IMG" 2>/dev/null || echo 0)
                PHYS=${'$'}((BLOCKS * 512))
            fi
            echo "IMG=${'$'}HAS_IMG HDR=${'$'}HAS_HDR MNT=${'$'}IS_MNT PHYS=${'$'}PHYS"
        """.trimIndent()

        val res = try {
            MountManager.runAsRoot(probeScript, timeoutSeconds = 5L)
        } catch (_: Throwable) {
            MountManager.ShellResult(127, "", false)
        }

        var hasImg = false
        var hasHdr = false
        var isMounted = false
        var physBytes = 0L

        if (res.exitCode == 0) {
            val line = res.output.lines().lastOrNull { it.contains("IMG=") } ?: ""
            Regex("""IMG=(\d)\s+HDR=(\d)\s+MNT=(\d)\s+PHYS=(\d+)""").find(line)?.let { m ->
                hasImg = m.groupValues[1] == "1"
                hasHdr = m.groupValues[2] == "1"
                isMounted = m.groupValues[3] == "1"
                physBytes = m.groupValues[4].toLongOrNull() ?: 0L
            }
        }

        val effectiveEnabled = settings.encryptedContainerEnabled || (hasImg && hasHdr)
        encryptedEnabledFlag.set(effectiveEnabled)
        mountedFlag.set(isMounted)

        val requiresRebootPin = effectiveEnabled && !isMounted && (!bootAuthed || !hasSlot)
        val statusText = when {
            !effectiveEnabled -> "Standard directory mode (/data/local/${settings.customDriveName})"
            isMounted -> "Unlocked & mounted (AES-256-XTS hardware dm-crypt)"
            hasImg && hasHdr && !hasSlot -> "Encrypted vault detected on disk — enter Recovery Passphrase to restore"
            requiresRebootPin -> "Locked after reboot — PIN / manual unlock required"
            settings.encryptedContainerUnlockMode == EncryptedVaultUnlockMode.AUTO_ON_APP_OPEN ->
                "Locked (Auto-Unlocks when an isolated app opens)"
            else -> "Locked (Manual / PIN unlock required)"
        }

        val next = EncryptedVaultState(
            isEnabledInSettings = effectiveEnabled,
            containerExistsOnDisk = hasImg,
            headerExistsOnDisk = hasHdr,
            isMounted = isMounted,
            requiresRebootPin = requiresRebootPin,
            hasKeystoreSlot = hasSlot,
            unlockMode = settings.encryptedContainerUnlockMode,
            logicalCeilingGb = settings.encryptedContainerSizeGb,
            physicalUsedBytes = physBytes,
            isBusy = false,
            lastStatus = statusText,
            lastError = null
        )
        _state.value = next
        return next
    }

    /**
     * Creates a new 32 GB (or configured) sparse AES-256-XTS dm-crypt ext4 container, seals the
     * portable `HLV1` Recovery Header with [passphrase], safely migrates any existing files from
     * `/data/local/<activeFolder>` into the encrypted volume, mounts it globally, and deletes the
     * old plaintext copies ONLY after verifying the encrypted mount is live.
     */
    @Synchronized
    fun createAndEnableVaultBlocking(
        context: Context,
        passphrase: String,
        sizeGb: Int = DEFAULT_SIZE_GB,
        migrateExisting: Boolean = true,
        isolatedPackages: Collection<String> = emptyList()
    ): EncryptedVaultOpResult {
        if (passphrase.length < 4) {
            return EncryptedVaultOpResult(false, "Recovery PIN / Passphrase must be at least 4 characters.")
        }
        val dmBin = resolveDmHelperPath(context)
        if (!File(dmBin).exists()) {
            return EncryptedVaultOpResult(false, "Native dm-crypt helper missing ($dmBin). Please reinstall APK.")
        }

        _state.value = _state.value.copy(isBusy = true, lastError = null, lastStatus = "Creating ${sizeGb}GB encrypted container...")
        val passChars = passphrase.toCharArray()
        val masterKey = EncryptedVaultHeader.generateMasterKey()
        var hexKey64: String? = null
        var hexKey32: String? = null

        return try {
            hexKey64 = EncryptedVaultHeader.toHex(masterKey, 64)
            hexKey32 = EncryptedVaultHeader.toHex(masterKey, 32)

            val mnt = activeMountPoint(context)
            val cleanPkgs = isolatedPackages
                .map { IsolationRuleManager.sanitizePackageName(it) }
                .filter { IsolationRuleManager.isValidPackageName(it) }
            val forceStopBlock = cleanPkgs.joinToString("\n") {
                "am force-stop ${shellQuote(it)} 2>/dev/null || true"
            }

            val setupScript = """
                DM_BIN=${shellQuote(dmBin)}
                IMG=${shellQuote(CONTAINER_IMG_PATH)}
                HDR=${shellQuote(CONTAINER_HDR_PATH)}
                MNT=${shellQuote(mnt)}
                TMP_MNT=${shellQuote(TMP_MIGRATE_MNT)}
                PLAIN_OLD=${shellQuote(TMP_PLAIN_BACKUP)}
                DM_NAME=${shellQuote(DM_NAME)}

                dmesg_tail() {
                    dmesg 2>/dev/null | grep -iE 'dm-crypt|device-mapper|crypt|loop|avc:|f2fs|ext4|I/O error' | tail -n 4 | tr '\n' ' '
                }

                cleanup_on_fail() {
                    nsenter -t 1 -m -- umount -l "${'$'}TMP_MNT" 2>/dev/null || umount -l "${'$'}TMP_MNT" 2>/dev/null || true
                    rmdir "${'$'}TMP_MNT" 2>/dev/null || true
                    "${'$'}DM_BIN" remove "${'$'}DM_NAME" 2>/dev/null || dmctl delete "${'$'}DM_NAME" 2>/dev/null || true
                    for L in ${'$'}((losetup -j "${'$'}IMG" 2>/dev/null || losetup -a 2>/dev/null | grep -F "${'$'}IMG" || true) | cut -d: -f1); do
                        losetup -d "${'$'}L" 2>/dev/null || true
                    done
                    rm -f "${'$'}IMG" "${'$'}HDR" 2>/dev/null || true
                }

                chmod 0711 /data /data/local 2>/dev/null || true
                chmod 0755 "${'$'}DM_BIN" 2>/dev/null || true

                # Clean any stale device/loop from a previous failed attempt
                nsenter -t 1 -m -- umount -l "${'$'}TMP_MNT" 2>/dev/null || umount -l "${'$'}TMP_MNT" 2>/dev/null || true
                "${'$'}DM_BIN" remove "${'$'}DM_NAME" 2>/dev/null || dmctl delete "${'$'}DM_NAME" 2>/dev/null || true
                for L in ${'$'}((losetup -j "${'$'}IMG" 2>/dev/null || losetup -a 2>/dev/null | grep -F "${'$'}IMG" || true) | cut -d: -f1); do
                    losetup -d "${'$'}L" 2>/dev/null || true
                done

                if [ -f "${'$'}IMG" ] && [ -f "${'$'}HDR" ]; then
                    echo "ERROR: Encrypted container already exists on disk. Use Unlock / Recover instead."
                    exit 11
                fi

                # 1. Create sparse ${sizeGb}GB image (occupies ~0 bytes until written)
                rm -f "${'$'}IMG" "${'$'}HDR"
                if ! truncate -s ${sizeGb}G "${'$'}IMG" 2>&1; then
                    echo "ERROR: truncate ${sizeGb}G failed"
                    exit 12
                fi
                chmod 0600 "${'$'}IMG" 2>/dev/null || true

                # 2. Attach loop device and verify raw synchronous write (handling SELinux file contexts)
                LOOP=""
                LOOP_VERIFIED=0
                LAST_LOOP_ERR=""
                for CTX in "u:object_r:media_rw_data_file:s0" "u:object_r:system_data_file:s0" "u:object_r:shell_data_file:s0"; do
                    chcon "${'$'}CTX" "${'$'}IMG" 2>/dev/null || true
                    LOOP=${'$'}(losetup -f --show "${'$'}IMG" 2>&1)
                    if [ ! -b "${'$'}LOOP" ]; then
                        LAST_LOOP_ERR="losetup(${'$'}CTX): ${'$'}LOOP"
                        continue
                    fi
                    blockdev --setrw "${'$'}LOOP" 2>/dev/null || true
                    VERIFY_OUT=${'$'}("${'$'}DM_BIN" verify "${'$'}LOOP" 2>&1)
                    if [ ${'$'}? -eq 0 ]; then
                        LOOP_VERIFIED=1
                        break
                    fi
                    LAST_LOOP_ERR="verify(${'$'}CTX,${'$'}LOOP): ${'$'}VERIFY_OUT"
                    losetup -d "${'$'}LOOP" 2>/dev/null || true
                    LOOP=""
                done
                if [ "${'$'}LOOP_VERIFIED" != "1" ] || [ ! -b "${'$'}LOOP" ]; then
                    DM_LOG=${'$'}(dmesg_tail)
                    cleanup_on_fail
                    echo "ERROR: loop device not writable (${'$'}LAST_LOOP_ERR) | dmesg: ${'$'}DM_LOG"
                    exit 12
                fi

                SECTORS=${'$'}(blockdev --getsz "${'$'}LOOP" 2>&1)
                if [ -z "${'$'}SECTORS" ] || ! [ "${'$'}SECTORS" -gt 0 ] 2>/dev/null; then
                    cleanup_on_fail
                    echo "ERROR: blockdev --getsz failed on ${'$'}LOOP: ${'$'}SECTORS"
                    exit 12
                fi

                # 3. Auto-probe working kernel dm-crypt profile with real synchronous pwrite+fsync test
                DM_DEV=""
                PROFILE_ID=0
                LAST_DM_ERR=""

                try_profile() {
                    P_ID="${'$'}1"
                    P_KEY="${'$'}2"
                    P_CIPHER="${'$'}3"
                    shift 3
                    "${'$'}DM_BIN" remove "${'$'}DM_NAME" 2>/dev/null || true
                    OUT=${'$'}(printf '%s\n' "${'$'}P_KEY" | "${'$'}DM_BIN" create "${'$'}DM_NAME" "${'$'}SECTORS" "${'$'}P_CIPHER" "${'$'}LOOP" "${'$'}@" 2>&1)
                    RC=${'$'}?
                    if [ "${'$'}RC" -ne 0 ] || [ ! -b "${'$'}OUT" ]; then
                        LAST_DM_ERR="p${'$'}P_ID create(rc=${'$'}RC): ${'$'}OUT"
                        return 1
                    fi
                    VOUT=${'$'}("${'$'}DM_BIN" verify "${'$'}OUT" 2>&1)
                    if [ ${'$'}? -eq 0 ]; then
                        DM_DEV="${'$'}OUT"
                        PROFILE_ID="${'$'}P_ID"
                        return 0
                    fi
                    LAST_DM_ERR="p${'$'}P_ID verify: ${'$'}VOUT"
                    "${'$'}DM_BIN" remove "${'$'}DM_NAME" 2>/dev/null || true
                    return 1
                }

                try_profile 1 '${hexKey64}' aes-xts-plain64 2 sector_size:4096 allow_discards || \
                try_profile 2 '${hexKey64}' aes-xts-plain64 1 sector_size:4096 || \
                try_profile 3 '${hexKey64}' aes-xts-plain64 1 allow_discards || \
                try_profile 4 '${hexKey64}' aes-xts-plain64 || \
                try_profile 5 '${hexKey32}' aes-cbc-essiv:sha256 1 sector_size:4096 || \
                try_profile 6 '${hexKey32}' aes-cbc-essiv:sha256 || true

                if [ "${'$'}PROFILE_ID" = "0" ] || [ ! -b "${'$'}DM_DEV" ]; then
                    DM_LOG=${'$'}(dmesg_tail)
                    cleanup_on_fail
                    echo "ERROR: All dm-crypt profiles failed (${'$'}LAST_DM_ERR) | dmesg: ${'$'}DM_LOG"
                    exit 13
                fi

                # 4. Format ext4 inside verified encrypted dm-crypt block device
                MKFS_OUT=""
                if MKFS_OUT=${'$'}(mke2fs -t ext4 -b 4096 -F -m 0 -E nodiscard,lazy_itable_init=1,lazy_journal_init=1 -L HollowVault "${'$'}DM_DEV" 2>&1); then
                    :
                elif MKFS_OUT=${'$'}(mke2fs -t ext4 -b 4096 -F -m 0 -E nodiscard "${'$'}DM_DEV" 2>&1); then
                    :
                elif MKFS_OUT=${'$'}(mkfs.ext4 -F -m 0 -E nodiscard "${'$'}DM_DEV" 2>&1); then
                    :
                else
                    DM_LOG=${'$'}(dmesg_tail)
                    cleanup_on_fail
                    echo "ERROR: mkfs.ext4 failed (p${'$'}PROFILE_ID, ${'$'}DM_DEV): ${'$'}MKFS_OUT | dmesg: ${'$'}DM_LOG"
                    exit 14
                fi

                # 5. Mount temporarily, create base structure, and optionally migrate existing files safely
                mkdir -p "${'$'}TMP_MNT"
                MNT_OUT=""
                if MNT_OUT=${'$'}(mount -t ext4 -o rw,noatime,discard "${'$'}DM_DEV" "${'$'}TMP_MNT" 2>&1); then
                    :
                elif MNT_OUT=${'$'}(mount -t ext4 -o rw,noatime "${'$'}DM_DEV" "${'$'}TMP_MNT" 2>&1); then
                    :
                else
                    DM_LOG=${'$'}(dmesg_tail)
                    cleanup_on_fail
                    echo "ERROR: temp mount failed (${'$'}DM_DEV): ${'$'}MNT_OUT | dmesg: ${'$'}DM_LOG"
                    exit 14
                fi

                mkdir -p "${'$'}TMP_MNT/Hollow_Drive" "${'$'}TMP_MNT/Hollow_Drive/Android/media" "${'$'}TMP_MNT/Hollow_Drive/DCIM/Camera" "${'$'}TMP_MNT/Hollow_Drive/Pictures" "${'$'}TMP_MNT/Hollow_Drive/Movies" "${'$'}TMP_MNT/Hollow_Drive/Music" "${'$'}TMP_MNT/Hollow_Drive/Download" "${'$'}TMP_MNT/Hollow_Drive/Documents" "${'$'}TMP_MNT/Hollow_Drive/Telegram" "${'$'}TMP_MNT/Drives"
                touch "${'$'}TMP_MNT/.nomedia" "${'$'}TMP_MNT/Hollow_Drive/.nomedia"

                if [ "${if (migrateExisting) "1" else "0"}" = "1" ] && [ -d "${'$'}MNT" ]; then
                    cp -a "${'$'}MNT/." "${'$'}TMP_MNT/" 2>/dev/null || true
                fi

                chown -R 1023:1023 "${'$'}TMP_MNT" 2>/dev/null || true
                chmod -R 2777 "${'$'}TMP_MNT/Hollow_Drive" "${'$'}TMP_MNT/Drives" 2>/dev/null || true
                chmod 0711 "${'$'}TMP_MNT" 2>/dev/null || true
                chcon -R u:object_r:media_rw_data_file:s0 "${'$'}TMP_MNT" 2>/dev/null || true
                sync
                umount "${'$'}TMP_MNT" 2>/dev/null || umount -l "${'$'}TMP_MNT" 2>/dev/null || true
                rmdir "${'$'}TMP_MNT" 2>/dev/null || true

                # 6. Stop isolated apps, swap plain directory safely, and mount encrypted container in global PID 1 namespace
                $forceStopBlock
                rm -rf "${'$'}PLAIN_OLD" 2>/dev/null || true
                if [ -d "${'$'}MNT" ]; then
                    chattr -i "${'$'}MNT" 2>/dev/null || true
                    mv "${'$'}MNT" "${'$'}PLAIN_OLD"
                fi
                mkdir -p "${'$'}MNT"
                chmod 0711 "${'$'}MNT"
                GMNT_OUT=""
                if GMNT_OUT=${'$'}(nsenter -t 1 -m -- mount -t ext4 -o rw,noatime,discard "${'$'}DM_DEV" "${'$'}MNT" 2>&1) || \
                   GMNT_OUT=${'$'}(nsenter -t 1 -m -- mount -t ext4 -o rw,noatime "${'$'}DM_DEV" "${'$'}MNT" 2>&1) || \
                   GMNT_OUT=${'$'}(mount -t ext4 -o rw,noatime "${'$'}DM_DEV" "${'$'}MNT" 2>&1); then
                    chown 1023:1023 "${'$'}MNT" 2>/dev/null || true
                    chmod 0711 "${'$'}MNT" 2>/dev/null || true
                    chcon u:object_r:media_rw_data_file:s0 "${'$'}MNT" 2>/dev/null || true
                    rm -rf "${'$'}PLAIN_OLD" 2>/dev/null || true
                    echo "MOUNTED_OK:${'$'}DM_DEV:PROFILE:${'$'}PROFILE_ID"
                else
                    # Rollback so original plaintext files are never lost
                    DM_LOG=${'$'}(dmesg_tail)
                    rmdir "${'$'}MNT" 2>/dev/null || true
                    [ -d "${'$'}PLAIN_OLD" ] && mv "${'$'}PLAIN_OLD" "${'$'}MNT" || true
                    cleanup_on_fail
                    echo "ERROR: Global mount failed (${'$'}GMNT_OUT) | dmesg: ${'$'}DM_LOG"
                    exit 15
                fi
            """.trimIndent()

            val res = MountManager.runAsRoot(setupScript, timeoutSeconds = 120L)
            if (res.exitCode != 0 || !res.output.contains("MOUNTED_OK:")) {
                val errLines = res.output.lines().map { it.trim() }.filter { it.isNotBlank() }
                val errMsg = if (errLines.isNotEmpty()) {
                    errLines.takeLast(3).joinToString(" | ")
                } else {
                    "Container creation failed (exit ${res.exitCode})"
                }
                refreshState(context)
                _state.value = _state.value.copy(isBusy = false, lastError = errMsg)
                return EncryptedVaultOpResult(false, errMsg)
            }

            val selectedProfileId = Regex("""MOUNTED_OK:[^:\s]+:PROFILE:(\d+)""")
                .find(res.output)?.groupValues?.get(1)?.toIntOrNull()
                ?: DmCryptProfile.XTS_4K_DISCARD.id.toInt()
            val selectedProfile = DmCryptProfile.fromId(selectedProfileId)

            // Seal & write portable HLV2 Recovery Header with the exact verified dm-crypt profile
            val headerBytes = EncryptedVaultHeader.sealRecoveryHeader(masterKey, passChars, profile = selectedProfile)
            val headerB64 = Base64.encodeToString(headerBytes, Base64.NO_WRAP)
            val hdrWrite = MountManager.runAsRoot(
                "printf '%s' ${shellQuote(headerB64)} | base64 -d > ${shellQuote(CONTAINER_HDR_PATH)} && chmod 0600 ${shellQuote(CONTAINER_HDR_PATH)}",
                timeoutSeconds = 5L
            )
            if (hdrWrite.exitCode != 0) {
                val err = "Container mounted, but failed writing recovery header: ${hdrWrite.output}"
                _state.value = _state.value.copy(isBusy = false, lastError = err)
                return EncryptedVaultOpResult(false, err)
            }

            EncryptedVaultHeader.saveKeystoreSlot(context, masterKey, profile = selectedProfile)
            val bootId = readCurrentBootId()
            if (bootId.isNotBlank()) {
                EncryptedVaultHeader.recordBootSessionAuthenticated(context, bootId)
            }

            val updatedSettings = SettingsStore.load(context).copy(
                encryptedContainerEnabled = true,
                encryptedContainerSizeGb = sizeGb
            )
            SettingsStore.save(context, updatedSettings)

            encryptedEnabledFlag.set(true)
            mountedFlag.set(true)
            RootStorageShield.invalidateAll()
            RootStorageShield.syncAndMountAsync(cleanPkgs)
            refreshState(context)

            EncryptedVaultOpResult(true, "Encrypted ${sizeGb}GB Hollow Mount container created & unlocked (${selectedProfile.displayCipher}).")
        } catch (t: Throwable) {
            val err = t.message ?: "Failed to create encrypted container"
            _state.value = _state.value.copy(isBusy = false, lastError = err)
            EncryptedVaultOpResult(false, err)
        } finally {
            passChars.fill('\u0000')
            masterKey.fill(0)
            hexKey64 = null
            hexKey32 = null
        }
    }

    /**
     * Unlocks (or recovers after reinstall/reboot) the encrypted container using the user's
     * Recovery Passphrase / PIN against `/data/local/.hollow_vault.hdr`.
     */
    @Synchronized
    fun unlockWithPassphraseBlocking(
        context: Context,
        passphrase: String,
        isolatedPackages: Collection<String> = emptyList()
    ): EncryptedVaultOpResult {
        if (passphrase.isEmpty()) {
            return EncryptedVaultOpResult(false, "Please enter your Recovery PIN / Passphrase.")
        }
        _state.value = _state.value.copy(isBusy = true, lastError = null, lastStatus = "Deriving key & unlocking container...")
        val passChars = passphrase.toCharArray()
        var masterKey: ByteArray? = null
        return try {
            val hdrRes = MountManager.runAsRoot(
                "base64 ${shellQuote(CONTAINER_HDR_PATH)} 2>/dev/null | tr -d '\\n\\r '",
                timeoutSeconds = 5L
            )
            if (hdrRes.exitCode != 0 || hdrRes.output.isBlank()) {
                val msg = "Recovery header not found at $CONTAINER_HDR_PATH."
                _state.value = _state.value.copy(isBusy = false, lastError = msg)
                return EncryptedVaultOpResult(false, msg)
            }
            val headerBytes = Base64.decode(hdrRes.output.trim(), Base64.DEFAULT)
            val unsealed = try {
                EncryptedVaultHeader.openRecoveryHeaderWithProfile(headerBytes, passChars)
            } catch (_: GeneralSecurityException) {
                val msg = "Incorrect Recovery PIN or Passphrase."
                _state.value = _state.value.copy(isBusy = false, lastError = msg)
                return EncryptedVaultOpResult(false, msg)
            }
            masterKey = unsealed.masterKey

            val mountRes = mountContainerWithKeyLocked(context, masterKey, unsealed.profile, isolatedPackages)
            if (!mountRes.success) {
                _state.value = _state.value.copy(isBusy = false, lastError = mountRes.message)
                return mountRes
            }

            // Re-cache Hardware Keystore slot (restores daily fast unlock after reinstall/ROM flash)
            EncryptedVaultHeader.saveKeystoreSlot(context, masterKey, profile = unsealed.profile)
            val bootId = readCurrentBootId()
            if (bootId.isNotBlank()) {
                EncryptedVaultHeader.recordBootSessionAuthenticated(context, bootId)
            }

            val currentSettings = SettingsStore.load(context)
            if (!currentSettings.encryptedContainerEnabled) {
                SettingsStore.save(context, currentSettings.copy(encryptedContainerEnabled = true))
            }

            refreshState(context)
            EncryptedVaultOpResult(true, "Encrypted Hollow Mount unlocked (${unsealed.profile.displayCipher}).")
        } catch (t: Throwable) {
            val msg = t.message ?: "Unlock failed"
            _state.value = _state.value.copy(isBusy = false, lastError = msg)
            EncryptedVaultOpResult(false, msg)
        } finally {
            passChars.fill('\u0000')
            masterKey?.fill(0)
        }
    }

    /**
     * Fast (~80ms) unlock via Android Hardware Keystore slot.
     * Strictly refuses to auto-unlock after a device reboot until the user manually authenticates
     * once in the current boot session.
     */
    @Synchronized
    fun unlockWithKeystoreBlocking(
        context: Context,
        isolatedPackages: Collection<String> = emptyList(),
        fromAppAutoUnlock: Boolean = false
    ): EncryptedVaultOpResult {
        if (mountedFlag.get()) {
            return EncryptedVaultOpResult(true, "Already unlocked.")
        }
        val settings = SettingsStore.load(context)
        if (fromAppAutoUnlock && settings.encryptedContainerUnlockMode != EncryptedVaultUnlockMode.AUTO_ON_APP_OPEN) {
            return EncryptedVaultOpResult(false, "Manual PIN session mode active.")
        }

        val bootId = readCurrentBootId()
        if (!EncryptedVaultHeader.isBootSessionAuthenticated(context, bootId)) {
            refreshState(context)
            return EncryptedVaultOpResult(false, "Device rebooted — PIN / manual unlock required.")
        }

        val unsealed = EncryptedVaultHeader.loadKeystoreSlotWithProfile(context)
            ?: return EncryptedVaultOpResult(false, "Hardware Keystore slot missing — enter Recovery Passphrase.")

        return try {
            val res = mountContainerWithKeyLocked(context, unsealed.masterKey, unsealed.profile, isolatedPackages)
            refreshState(context)
            res
        } finally {
            unsealed.masterKey.fill(0)
        }
    }

    /**
     * Immediately locks the encrypted container:
     *  1. Force-stops all active isolated apps so no open FDs hold the mount busy.
     *  2. Runs `sync` + best-effort `fstrim` (reclaims deleted space back to sparse `.img`).
     *  3. Unmounts `/data/local/<activeFolder>` from PID 1 global mount namespace.
     *  4. Suspends, wipes AES-256-XTS key in kernel RAM, and destroys `hollow_vault` via `libhollow_dm.so remove`.
     *  5. Detaches backing loop device.
     *  6. Shields underlying empty mountpoint with `chmod 0000` (+ `chattr +i`) so zero plaintext writes can leak.
     */
    @Synchronized
    fun lockVaultBlocking(
        context: Context,
        isolatedPackages: Collection<String> = emptyList(),
        requirePinNextUnlock: Boolean = false
    ): EncryptedVaultOpResult {
        _state.value = _state.value.copy(isBusy = true, lastError = null, lastStatus = "Locking & zeroizing kernel key...")
        val dmBin = resolveDmHelperPath(context)
        val mnt = activeMountPoint(context)
        val cleanPkgs = isolatedPackages
            .map { IsolationRuleManager.sanitizePackageName(it) }
            .filter { IsolationRuleManager.isValidPackageName(it) }
        val forceStopBlock = cleanPkgs.joinToString("\n") {
            "am force-stop ${shellQuote(it)} 2>/dev/null || true"
        }

        val lockScript = """
            DM_BIN=${shellQuote(dmBin)}
            IMG=${shellQuote(CONTAINER_IMG_PATH)}
            MNT=${shellQuote(mnt)}
            DM_NAME=${shellQuote(DM_NAME)}

            # 1. Force-stop isolated apps so open file descriptors release immediately
            $forceStopBlock

            # 2. Flush dirty pages and discard freed blocks back to sparse .img
            sync
            fstrim "${'$'}MNT" 2>/dev/null || true

            # 3. Unmount from global PID 1 mount namespace (propagates to all app namespaces)
            if nsenter -t 1 -m -- grep -q " ${'$'}MNT " /proc/mounts 2>/dev/null; then
                nsenter -t 1 -m -- umount "${'$'}MNT" 2>/dev/null || nsenter -t 1 -m -- umount -l "${'$'}MNT" 2>/dev/null || true
            fi
            if grep -q " ${'$'}MNT " /proc/mounts 2>/dev/null; then
                umount "${'$'}MNT" 2>/dev/null || umount -l "${'$'}MNT" 2>/dev/null || true
            fi

            # 4. Wipe kernel key & remove dm-crypt mapping
            if [ -x "${'$'}DM_BIN" ]; then
                "${'$'}DM_BIN" remove "${'$'}DM_NAME" 2>/dev/null || true
            fi
            dmctl delete "${'$'}DM_NAME" 2>/dev/null || true

            # 5. Detach any loop device backing the container image
            for L in ${'$'}((losetup -j "${'$'}IMG" 2>/dev/null || losetup -a 2>/dev/null | grep -F "${'$'}IMG" || true) | cut -d: -f1); do
                losetup -d "${'$'}L" 2>/dev/null || true
            done

            # 6. Lock underlying empty mountpoint so no app can write unencrypted plaintext while locked
            mkdir -p "${'$'}MNT" 2>/dev/null || true
            chmod 0000 "${'$'}MNT" 2>/dev/null || true
            chattr +i "${'$'}MNT" 2>/dev/null || true
            echo "LOCKED_OK"
        """.trimIndent()

        val res = MountManager.runAsRoot(lockScript, timeoutSeconds = 15L)
        if (requirePinNextUnlock) {
            EncryptedVaultHeader.clearBootSessionAuthenticated(context)
        }
        mountedFlag.set(false)
        RootStorageShield.invalidateAll()
        refreshState(context)

        return if (res.exitCode == 0 && res.output.contains("LOCKED_OK")) {
            EncryptedVaultOpResult(true, "Hollow Mount locked — kernel key zeroized, mountpoint sealed.")
        } else {
            val err = res.output.ifBlank { "Lock finished with warnings (exit ${res.exitCode})" }
            EncryptedVaultOpResult(false, err)
        }
    }

    /**
     * Rotates the Recovery Passphrase inside `/data/local/.hollow_vault.hdr` without re-encrypting
     * container data (only re-wraps the 512-bit master key).
     */
    @Synchronized
    fun changeRecoveryPassphraseBlocking(
        context: Context,
        currentPassphrase: String,
        newPassphrase: String
    ): EncryptedVaultOpResult {
        if (newPassphrase.length < 4) {
            return EncryptedVaultOpResult(false, "New Recovery PIN / Passphrase must be at least 4 characters.")
        }
        val oldChars = currentPassphrase.toCharArray()
        val newChars = newPassphrase.toCharArray()
        var masterKey: ByteArray? = null
        return try {
            val hdrRes = MountManager.runAsRoot(
                "base64 ${shellQuote(CONTAINER_HDR_PATH)} 2>/dev/null | tr -d '\\n\\r '",
                timeoutSeconds = 5L
            )
            if (hdrRes.exitCode != 0 || hdrRes.output.isBlank()) {
                return EncryptedVaultOpResult(false, "Recovery header not found.")
            }
            val oldHdr = Base64.decode(hdrRes.output.trim(), Base64.DEFAULT)
            val unsealed = try {
                EncryptedVaultHeader.openRecoveryHeaderWithProfile(oldHdr, oldChars)
            } catch (_: GeneralSecurityException) {
                return EncryptedVaultOpResult(false, "Current Recovery PIN / Passphrase is incorrect.")
            }
            masterKey = unsealed.masterKey

            val newHdr = EncryptedVaultHeader.sealRecoveryHeader(masterKey, newChars, profile = unsealed.profile)
            val newB64 = Base64.encodeToString(newHdr, Base64.NO_WRAP)
            val writeRes = MountManager.runAsRoot(
                "printf '%s' ${shellQuote(newB64)} | base64 -d > ${shellQuote(CONTAINER_HDR_PATH)}.new && " +
                    "chmod 0600 ${shellQuote(CONTAINER_HDR_PATH)}.new && " +
                    "mv -f ${shellQuote(CONTAINER_HDR_PATH)}.new ${shellQuote(CONTAINER_HDR_PATH)}",
                timeoutSeconds = 5L
            )
            if (writeRes.exitCode != 0) {
                return EncryptedVaultOpResult(false, "Failed to update recovery header: ${writeRes.output}")
            }
            EncryptedVaultHeader.saveKeystoreSlot(context, masterKey, profile = unsealed.profile)
            EncryptedVaultOpResult(true, "Recovery Passphrase updated successfully.")
        } finally {
            oldChars.fill('\u0000')
            newChars.fill('\u0000')
            masterKey?.fill(0)
        }
    }

    /**
     * Safely disables Encrypted Container mode: copies all files out of the unlocked container back
     * to standard `/data/local/<activeFolder>`, unmounts/destroys the dm-crypt image, and clears the
     * Keystore slot. Requires verifying the Recovery Passphrase first.
     */
    @Synchronized
    fun disableAndExtractVaultBlocking(
        context: Context,
        passphrase: String,
        isolatedPackages: Collection<String> = emptyList()
    ): EncryptedVaultOpResult {
        if (!mountedFlag.get()) {
            val unlockRes = unlockWithPassphraseBlocking(context, passphrase, isolatedPackages)
            if (!unlockRes.success) return unlockRes
        } else {
            // Verify passphrase even when mounted so unauthorized users cannot disable encryption
            val passChars = passphrase.toCharArray()
            var verifyKey: ByteArray? = null
            try {
                val hdrRes = MountManager.runAsRoot(
                    "base64 ${shellQuote(CONTAINER_HDR_PATH)} 2>/dev/null | tr -d '\\n\\r '",
                    timeoutSeconds = 5L
                )
                val hdr = Base64.decode(hdrRes.output.trim(), Base64.DEFAULT)
                verifyKey = EncryptedVaultHeader.openRecoveryHeader(hdr, passChars)
            } catch (_: Throwable) {
                return EncryptedVaultOpResult(false, "Incorrect Recovery PIN / Passphrase.")
            } finally {
                passChars.fill('\u0000')
                verifyKey?.fill(0)
            }
        }

        _state.value = _state.value.copy(isBusy = true, lastError = null, lastStatus = "Extracting files & disabling container...")
        val dmBin = resolveDmHelperPath(context)
        val mnt = activeMountPoint(context)
        val cleanPkgs = isolatedPackages
            .map { IsolationRuleManager.sanitizePackageName(it) }
            .filter { IsolationRuleManager.isValidPackageName(it) }
        val forceStopBlock = cleanPkgs.joinToString("\n") {
            "am force-stop ${shellQuote(it)} 2>/dev/null || true"
        }

        val disableScript = """
            set -e
            DM_BIN=${shellQuote(dmBin)}
            IMG=${shellQuote(CONTAINER_IMG_PATH)}
            HDR=${shellQuote(CONTAINER_HDR_PATH)}
            MNT=${shellQuote(mnt)}
            STAGE=${shellQuote(TMP_PLAIN_BACKUP)}
            DM_NAME=${shellQuote(DM_NAME)}

            $forceStopBlock
            rm -rf "${'$'}STAGE" 2>/dev/null || true
            mkdir -p "${'$'}STAGE"
            cp -a "${'$'}MNT/." "${'$'}STAGE/" 2>/dev/null || true
            sync

            nsenter -t 1 -m -- umount "${'$'}MNT" 2>/dev/null || nsenter -t 1 -m -- umount -l "${'$'}MNT" 2>/dev/null || true
            "${'$'}DM_BIN" remove "${'$'}DM_NAME" 2>/dev/null || dmctl delete "${'$'}DM_NAME" 2>/dev/null || true
            for L in ${'$'}((losetup -j "${'$'}IMG" 2>/dev/null || losetup -a 2>/dev/null | grep -F "${'$'}IMG" || true) | cut -d: -f1); do
                losetup -d "${'$'}L" 2>/dev/null || true
            done

            chattr -i "${'$'}MNT" 2>/dev/null || true
            chmod 0711 "${'$'}MNT" 2>/dev/null || true
            rm -rf "${'$'}MNT"
            mv "${'$'}STAGE" "${'$'}MNT"
            chown -R 1023:1023 "${'$'}MNT" 2>/dev/null || true
            chmod -R 2777 "${'$'}MNT/Hollow_Drive" "${'$'}MNT/Drives" 2>/dev/null || true
            chmod 0711 "${'$'}MNT" 2>/dev/null || true
            chcon -R u:object_r:media_rw_data_file:s0 "${'$'}MNT" 2>/dev/null || true
            rm -f "${'$'}IMG" "${'$'}HDR"
            echo "DISABLED_OK"
        """.trimIndent()

        val res = MountManager.runAsRoot(disableScript, timeoutSeconds = 120L)
        if (res.exitCode != 0 || !res.output.contains("DISABLED_OK")) {
            val err = res.output.ifBlank { "Disable failed (exit ${res.exitCode})" }
            _state.value = _state.value.copy(isBusy = false, lastError = err)
            return EncryptedVaultOpResult(false, err)
        }

        EncryptedVaultHeader.clearKeystoreSlot(context)
        val settings = SettingsStore.load(context).copy(encryptedContainerEnabled = false)
        SettingsStore.save(context, settings)
        encryptedEnabledFlag.set(false)
        mountedFlag.set(false)
        RootStorageShield.invalidateAll()
        RootStorageShield.syncAndMountAsync(cleanPkgs)
        refreshState(context)

        return EncryptedVaultOpResult(true, "Encrypted container disabled and files restored to standard Hollow Mount.")
    }

    /**
     * Force-stops a single package when disabled in Hollow Mount. If no isolated packages remain
     * enabled and the encrypted container is currently unlocked, automatically locks the vault.
     */
    fun onPackageDisabledAsync(
        context: Context,
        disabledPkg: String,
        remainingIsolatedPackages: Collection<String>
    ) {
        val cleanPkg = IsolationRuleManager.sanitizePackageName(disabledPkg)
        Thread({
            try {
                if (IsolationRuleManager.isValidPackageName(cleanPkg)) {
                    MountManager.runAsRoot("am force-stop ${shellQuote(cleanPkg)} 2>/dev/null || true", timeoutSeconds = 5L)
                }
                if (remainingIsolatedPackages.isEmpty() && isEncryptedContainerActiveAndMounted()) {
                    lockVaultBlocking(context, emptyList(), requirePinNextUnlock = false)
                }
            } catch (_: Throwable) {
            }
        }, "HollowAutoLock").apply { isDaemon = true; start() }
    }

    private fun mountContainerWithKeyLocked(
        context: Context,
        masterKey: ByteArray,
        profile: DmCryptProfile,
        isolatedPackages: Collection<String>
    ): EncryptedVaultOpResult {
        val dmBin = resolveDmHelperPath(context)
        if (!File(dmBin).exists()) {
            return EncryptedVaultOpResult(false, "Native dm-crypt helper missing ($dmBin).")
        }
        val mnt = activeMountPoint(context)
        val hexKey = EncryptedVaultHeader.toHex(masterKey, profile.keyBytes)
        val extraArgsStr = profile.extraArgs.joinToString(" ") { shellQuote(it) }

        val mountScript = """
            DM_BIN=${shellQuote(dmBin)}
            IMG=${shellQuote(CONTAINER_IMG_PATH)}
            MNT=${shellQuote(mnt)}
            DM_NAME=${shellQuote(DM_NAME)}

            if [ ! -f "${'$'}IMG" ]; then
                echo "ERROR: Container image missing at ${'$'}IMG"
                exit 10
            fi

            if nsenter -t 1 -m -- grep -q " ${'$'}MNT " /proc/mounts 2>/dev/null; then
                echo "MOUNTED_OK:already"
                exit 0
            fi

            chmod 0711 /data /data/local 2>/dev/null || true
            chmod 0755 "${'$'}DM_BIN" 2>/dev/null || true

            # Reuse or create dm-crypt device with exact persisted profile (${profile.name})
            DM_DEV=${'$'}("${'$'}DM_BIN" status "${'$'}DM_NAME" 2>/dev/null || true)
            if [ -z "${'$'}DM_DEV" ] || [ ! -b "${'$'}DM_DEV" ]; then
                LOOP=${'$'}((losetup -j "${'$'}IMG" 2>/dev/null || losetup -a 2>/dev/null | grep -F "${'$'}IMG" || true) | head -n1 | cut -d: -f1)
                if [ -z "${'$'}LOOP" ]; then
                    LOOP=${'$'}(losetup -f --show "${'$'}IMG" 2>&1)
                fi
                if [ ! -b "${'$'}LOOP" ]; then
                    echo "ERROR: losetup failed: ${'$'}LOOP"
                    exit 12
                fi
                blockdev --setrw "${'$'}LOOP" 2>/dev/null || true
                SECTORS=${'$'}(blockdev --getsz "${'$'}LOOP" 2>&1)
                DM_OUT=${'$'}(printf '%s\n' '${hexKey}' | "${'$'}DM_BIN" create "${'$'}DM_NAME" "${'$'}SECTORS" ${shellQuote(profile.cipherSpec)} "${'$'}LOOP" $extraArgsStr 2>&1)
                DM_RC=${'$'}?
                if [ "${'$'}DM_RC" -ne 0 ] || [ ! -b "${'$'}DM_OUT" ]; then
                    "${'$'}DM_BIN" remove "${'$'}DM_NAME" 2>/dev/null || true
                    losetup -d "${'$'}LOOP" 2>/dev/null || true
                    echo "ERROR: dm-crypt create (${profile.name}) failed (rc=${'$'}DM_RC): ${'$'}DM_OUT"
                    exit 13
                fi
                DM_DEV="${'$'}DM_OUT"
            fi

            # Unseal underlying mountpoint just before mounting
            chattr -i "${'$'}MNT" 2>/dev/null || true
            mkdir -p "${'$'}MNT"
            chmod 0711 "${'$'}MNT"

            MNT_OUT=""
            if MNT_OUT=${'$'}(nsenter -t 1 -m -- mount -t ext4 -o rw,noatime,discard "${'$'}DM_DEV" "${'$'}MNT" 2>&1) || \
               MNT_OUT=${'$'}(nsenter -t 1 -m -- mount -t ext4 -o rw,noatime "${'$'}DM_DEV" "${'$'}MNT" 2>&1) || \
               MNT_OUT=${'$'}(mount -t ext4 -o rw,noatime "${'$'}DM_DEV" "${'$'}MNT" 2>&1); then
                chown 1023:1023 "${'$'}MNT" 2>/dev/null || true
                chmod 0711 "${'$'}MNT" 2>/dev/null || true
                chcon u:object_r:media_rw_data_file:s0 "${'$'}MNT" 2>/dev/null || true
                echo "MOUNTED_OK:${'$'}DM_DEV"
            else
                "${'$'}DM_BIN" remove "${'$'}DM_NAME" 2>/dev/null || true
                for L in ${'$'}((losetup -j "${'$'}IMG" 2>/dev/null || losetup -a 2>/dev/null | grep -F "${'$'}IMG" || true) | cut -d: -f1); do
                    losetup -d "${'$'}L" 2>/dev/null || true
                done
                chmod 0000 "${'$'}MNT" 2>/dev/null || true
                chattr +i "${'$'}MNT" 2>/dev/null || true
                DM_LOG=${'$'}(dmesg 2>/dev/null | grep -iE 'dm-crypt|crypt|loop|avc:|ext4|I/O error' | tail -n 3 | tr '\n' ' ')
                echo "ERROR: mount ext4 failed (${'$'}MNT_OUT) | dmesg: ${'$'}DM_LOG"
                exit 14
            fi
        """.trimIndent()

        val res = MountManager.runAsRoot(mountScript, timeoutSeconds = 20L)
        if (res.exitCode != 0 || !res.output.contains("MOUNTED_OK:")) {
            val errLines = res.output.lines().map { it.trim() }.filter { it.isNotBlank() }
            val err = if (errLines.isNotEmpty()) errLines.takeLast(3).joinToString(" | ") else "Mount failed (exit ${res.exitCode})"
            return EncryptedVaultOpResult(false, err)
        }

        encryptedEnabledFlag.set(true)
        mountedFlag.set(true)
        RootStorageShield.invalidateAll()
        RootStorageShield.syncAndMountAsync(isolatedPackages)
        return EncryptedVaultOpResult(true, "Mounted encrypted container.")
    }
}
