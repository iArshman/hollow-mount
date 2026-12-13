package com.hollow.mount.isolation.mount

import android.content.Context
import android.os.Process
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

data class EncryptedVaultState(
    val isEnabledInSettings: Boolean = false,
    val containerExistsOnDisk: Boolean = false,
    val headerExistsOnDisk: Boolean = false,
    val isMounted: Boolean = false,
    val isManuallyLocked: Boolean = false,
    val requiresRebootPin: Boolean = false,
    val hasKeystoreSlot: Boolean = false,
    val unlockMode: EncryptedVaultUnlockMode = EncryptedVaultUnlockMode.AUTO_ON_APP_OPEN,
    val logicalCeilingGb: Int = 32,
    val physicalUsedBytes: Long = 0L,
    val vaultFilesUsedBytes: Long = 0L,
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
 * Kernel `dm-crypt` (AES-256-XTS / CBC-ESSIV) sparse container engine for the entire Hollow Mount
 * root (`/data/local/<activeBaseFolderName>`, covering both `Hollow_Drive/` and `Drives/`).
 *
 * Android Mount-Namespace Architecture (Android 10–16, Magisk / KernelSU / APatch):
 *  - On modern Android, `/data` is `MS_PRIVATE` and `zygote64`, `com.hollow.mount`, and every app
 *    run in isolated mount namespaces. Mounting ONLY in PID 1 does NOT propagate to `com.hollow.mount`
 *    or apps!
 *  - Therefore, Unlock mounts the EXACT SAME `$DM_DEV` ext4 superblock across:
 *      1. PID 1 (`init`)
 *      2. `com.hollow.mount`'s own PID (`Process.myPid()`) — so File Manager, Gallery & Provider see it
 *      3. All `zygote64` / `zygote` / `usap64` / `usap32` / `webview_zygote` PIDs — so EVERY newly
 *         launched app inherits the encrypted mount automatically
 *      4. Any already-running isolated app PIDs (plus on-demand via [ensureMountedInPidIfNeeded]
 *         from `Binder.getCallingPid()` in `IsoVaultConfigProvider`).
 *  - Lock sweeps EVERY unique mount namespace in `/proc/[0-9]*`, unmounts `$MNT` everywhere, wipes
 *    the AES key in kernel RAM (`libhollow_dm.so remove`), detaches the loop device, and seals the
 *    underlying empty mountpoint with `chmod 0000` + `chattr +i`.
 */
object EncryptedVaultManager {

    const val CONTAINER_IMG_PATH = "/data/local/.hollow_vault.img"
    const val CONTAINER_HDR_PATH = "/data/local/.hollow_vault.hdr"
    const val DM_NAME = "hollow_vault"
    const val DEFAULT_SIZE_GB = 32
    const val MOUNT_MARKER = IsolationRuleManager.ENCRYPTED_MOUNT_MARKER

    private const val TMP_MIGRATE_MNT = "/data/local/.hollow_vault_mnt_tmp"
    private const val TMP_PLAIN_BACKUP = "/data/local/.hollow_vault_plain_old"

    private val _state = MutableStateFlow(EncryptedVaultState())
    val state: StateFlow<EncryptedVaultState> = _state.asStateFlow()

    private val encryptedEnabledFlag = AtomicBoolean(false)
    private val mountedFlag = AtomicBoolean(false)
    private val hasProbedOnce = AtomicBoolean(false)
    private val lastLoggedProbeEngine = AtomicReference<String?>(null)
    private val mountedPidsCache = ConcurrentHashMap.newKeySet<Int>()

    /** Fast synchronous seed from SharedPreferences during Application.onCreate() (<1ms, no root shell). */
    fun initFlagsFromSettings(context: Context) {
        try {
            val enabled = SettingsStore.load(context).encryptedContainerEnabled
            encryptedEnabledFlag.set(enabled)
            if (enabled && !hasProbedOnce.get()) {
                // Fail-closed until refreshState() confirms live mount in this process
                IsolationRuleManager.setEncryptedVaultLockState(
                    context = context,
                    enabled = true,
                    locked = !mountedFlag.get()
                )
            }
        } catch (_: Throwable) {}
    }

    /** Ensures real kernel/namespace mount state has been probed at least once before Binder IPC decisions. */
    fun ensureStateProbed(context: Context) {
        if (!hasProbedOnce.get()) {
            refreshState(context)
        }
    }

    /** Fast non-blocking check used by RootStorageShield, FileManager, Gallery & Provider. */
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

    /**
     * Reusable shell snippet defining `mount_all_namespaces` so PID 1, `com.hollow.mount` (`MY_PID`),
     * all Zygote/USAP processes (for all future apps), and running isolated apps all share the exact
     * same mounted kernel ext4 superblock on `$MNT`.
     */
    private fun mountAllNamespacesShellHelper(myPid: Int, cleanPkgs: Collection<String>): String {
        val pkgPidArgs = cleanPkgs.joinToString(" ") { shellQuote(it) }
        return """
            MNT_OPTS="rw,noatime,discard"

            detect_existing_mnt_opts() {
                if grep -q " ${'$'}MNT " /proc/1/mounts 2>/dev/null; then
                    if grep " ${'$'}MNT " /proc/1/mounts 2>/dev/null | head -n1 | grep -q "discard"; then
                        MNT_OPTS="rw,noatime,discard"
                    else
                        MNT_OPTS="rw,noatime"
                    fi
                    return 0
                fi
                return 1
            }

            mount_in_pid_ns() {
                TARGET_PID="${'$'}1"
                [ -d "/proc/${'$'}TARGET_PID" ] || return 1
                if grep -q " ${'$'}MNT " "/proc/${'$'}TARGET_PID/mounts" 2>/dev/null; then
                    return 0
                fi
                # Always pass exact matching MNT_OPTS so ext4 mount_bdev() never returns EBUSY
                nsenter -t "${'$'}TARGET_PID" -m -- mount -t ext4 -o "${'$'}MNT_OPTS" "${'$'}DM_DEV" "${'$'}MNT" 2>&1
            }

            mount_all_namespaces() {
                MY_PID=$myPid
                MOUNT_ERR=""

                if [ -e "${'$'}DM_BIN" ]; then chmod 0755 "${'$'}DM_BIN" 2>/dev/null || true; fi
                if [ -x "${'$'}DM_BIN" ]; then
                    "${'$'}DM_BIN" ns-mount-ext4 "${'$'}MY_PID" "${'$'}DM_DEV" "${'$'}MNT" ${shellQuote(MOUNT_MARKER)} "${'$'}IMG" $pkgPidArgs
                    return ${'$'}?
                fi

                # 1. Mount ONCE in PID 1 first: on Android /data is shared in init and slave (master:N)
                #    in zygote64 & all apps, so this single mount propagates cleanly to every app!
                if ! detect_existing_mnt_opts; then
                    if OUT=${'$'}(nsenter -t 1 -m -- mount -t ext4 -o rw,noatime,discard "${'$'}DM_DEV" "${'$'}MNT" 2>&1); then
                        MNT_OPTS="rw,noatime,discard"
                    elif OUT=${'$'}(nsenter -t 1 -m -- mount -t ext4 -o rw,noatime "${'$'}DM_DEV" "${'$'}MNT" 2>&1); then
                        MNT_OPTS="rw,noatime"
                    else
                        MOUNT_ERR="${'$'}OUT"
                    fi
                fi

                # 2. Verify & only mount explicitly in any namespace that did NOT receive shared propagation
                ZYG_PIDS=${'$'}(pidof zygote64 zygote usap64 usap32 webview_zygote com.android.providers.media.module com.google.android.providers.media.module android.process.media vold 2>/dev/null || true)
                APP_PIDS=""
                for PKG in $pkgPidArgs; do
                    P_LIST=${'$'}(pidof "${'$'}PKG" 2>/dev/null || true)
                    [ -n "${'$'}P_LIST" ] && APP_PIDS="${'$'}APP_PIDS ${'$'}P_LIST"
                done

                SEEN_NS=${'$'}(readlink /proc/1/ns/mnt 2>/dev/null || true)
                for P in "${'$'}MY_PID" ${'$'}ZYG_PIDS ${'$'}APP_PIDS; do
                    [ -n "${'$'}P" ] || continue
                    [ -d "/proc/${'$'}P" ] || continue
                    grep -q " ${'$'}MNT " "/proc/${'$'}P/mounts" 2>/dev/null && continue
                    NS=${'$'}(readlink "/proc/${'$'}P/ns/mnt" 2>/dev/null || true)
                    if [ -n "${'$'}NS" ]; then
                        case " ${'$'}SEEN_NS " in *" ${'$'}NS "*) continue ;; esac
                        SEEN_NS="${'$'}SEEN_NS ${'$'}NS"
                    fi
                    OUT=${'$'}(mount_in_pid_ns "${'$'}P" 2>&1) || MOUNT_ERR="${'$'}OUT"
                done

                # Hard check: com.hollow.mount's OWN mount namespace MUST see the mounted ext4
                if ! grep -q " ${'$'}MNT " "/proc/${'$'}MY_PID/mounts" 2>/dev/null; then
                    OUT=${'$'}(mount_in_pid_ns "${'$'}MY_PID" 2>&1) || MOUNT_ERR="${'$'}OUT"
                fi
                if grep -q " ${'$'}MNT " "/proc/${'$'}MY_PID/mounts" 2>/dev/null; then
                    nsenter -t "${'$'}MY_PID" -m -- sh -c '
                        M="${'$'}1"
                        touch "${'$'}M/$MOUNT_MARKER" 2>/dev/null || true
                        chmod 0644 "${'$'}M/$MOUNT_MARKER" 2>/dev/null || true
                        chown 1023:1023 "${'$'}M" 2>/dev/null || true
                        chmod 0711 "${'$'}M" 2>/dev/null || true
                        chcon u:object_r:media_rw_data_file:s0 "${'$'}M" "${'$'}M/$MOUNT_MARKER" 2>/dev/null || true
                    ' -- "${'$'}MNT" 2>/dev/null || true
                    return 0
                fi
                echo "${'$'}MOUNT_ERR"
                return 1
            }
        """.trimIndent()
    }

    /**
     * Reusable shell snippet defining `unmount_all_namespaces` which:
     *  1. Releases any non-manager process holding open file descriptors inside `$MNT` so clean
     *     unmount succeeds (preventing `umount -l` from leaving `dm-crypt` & `loop` stuck busy).
     *  2. Unmounts `$MNT` in PID 1 FIRST (propagates cleanly to all `master:N` slave namespaces).
     *  3. Sweeps any remaining unique mount namespaces in `/proc/[0-9]*`.
     */
    private fun unmountAllNamespacesShellHelper(myPid: Int = Process.myPid()): String {
        return """
            unmount_all_namespaces() {
                MY_SELF_PID=$myPid

                if [ -e "${'$'}DM_BIN" ]; then chmod 0755 "${'$'}DM_BIN" 2>/dev/null || true; fi
                if [ -x "${'$'}DM_BIN" ]; then
                    "${'$'}DM_BIN" ns-umount-all "${'$'}MNT" "${'$'}MY_SELF_PID"
                    return ${'$'}?
                fi

                # Fast O(1)-fork check: if MNT is not mounted in ANY namespace, return immediately (<10ms)
                MNT_FILES=${'$'}(grep -l " ${'$'}MNT " /proc/[0-9]*/mounts 2>/dev/null || true)
                if [ -z "${'$'}MNT_FILES" ]; then
                    echo "UNMOUNT_OK ENGINE=FALLBACK"
                    return 0
                fi

                # Flush & fstrim from PID 1 if mounted there
                if grep -q " ${'$'}MNT " /proc/1/mounts 2>/dev/null; then
                    nsenter -t 1 -m -- sh -c 'sync; fstrim "$1" 2>/dev/null || true' -- "${'$'}MNT" 2>/dev/null || true
                fi
                sync

                # Try clean unmount in PID 1 FIRST (propagates to all master:N slave namespaces instantly)
                if grep -q " ${'$'}MNT " /proc/1/mounts 2>/dev/null; then
                    if ! nsenter -t 1 -m -- umount "${'$'}MNT" 2>/dev/null; then
                        # Only if EBUSY: use single-process lsof/fuser (NEVER per-FD shell loops!) to release external holders
                        BUSY_PIDS=${'$'}(lsof "${'$'}MNT" 2>/dev/null | tail -n +2 | cut -c1-20 | tr -s ' ' | cut -d' ' -f2 || true)
                        for BP in ${'$'}BUSY_PIDS; do
                            case "${'$'}BP" in ''|*[!0-9]*) continue ;; esac
                            [ "${'$'}BP" = "1" ] && continue
                            [ "${'$'}BP" = "${'$'}MY_SELF_PID" ] && continue
                            [ "${'$'}BP" = "${'$'}${'$'}" ] && continue
                            [ "${'$'}BP" = "${'$'}PPID" ] && continue
                            kill -9 "${'$'}BP" 2>/dev/null || true
                        done
                        nsenter -t 1 -m -- umount "${'$'}MNT" 2>/dev/null || \
                        nsenter -t 1 -m -- umount -l "${'$'}MNT" 2>/dev/null || true
                    fi
                fi

                # Sweep ONLY namespaces that still list MNT after PID 1 unmount (usually 0!)
                REM_FILES=${'$'}(grep -l " ${'$'}MNT " /proc/[0-9]*/mounts 2>/dev/null || true)
                SEEN_NS=${'$'}(readlink /proc/1/ns/mnt 2>/dev/null || true)
                for MF in ${'$'}REM_FILES; do
                    P="${'$'}{MF#/proc/}"
                    P="${'$'}{P%/mounts}"
                    [ -d "/proc/${'$'}P" ] || continue
                    NS=${'$'}(readlink "/proc/${'$'}P/ns/mnt" 2>/dev/null || true)
                    if [ -n "${'$'}NS" ]; then
                        case " ${'$'}SEEN_NS " in *" ${'$'}NS "*) continue ;; esac
                        SEEN_NS="${'$'}SEEN_NS ${'$'}NS"
                    fi
                    nsenter -t "${'$'}P" -m -- umount "${'$'}MNT" 2>/dev/null || \
                    nsenter -t "${'$'}P" -m -- umount -l "${'$'}MNT" 2>/dev/null || true
                done
                umount "${'$'}MNT" 2>/dev/null || umount -l "${'$'}MNT" 2>/dev/null || true
                echo "UNMOUNT_OK ENGINE=FALLBACK"
            }
        """.trimIndent()
    }

    /**
     * Fast (~5ms) on-demand mount propagation for an already-running isolated app process
     * (identified by `Binder.getCallingPid()` in `IsoVaultConfigProvider`) when the encrypted
     * container is already unlocked in kernel.
     */
    fun ensureMountedInPidIfNeeded(context: Context, targetPid: Int): Boolean {
        if (!isEncryptedContainerActiveAndMounted()) return false
        if (targetPid <= 1) return false
        if (mountedPidsCache.contains(targetPid)) return true

        val dmBin = resolveDmHelperPath(context)
        val mnt = activeMountPoint(context)
        val script = """
            DM_BIN=${shellQuote(dmBin)}
            MNT=${shellQuote(mnt)}
            DM_NAME=${shellQuote(DM_NAME)}
            TPID=$targetPid
            [ -d "/proc/${'$'}TPID" ] || exit 1
            if grep -q " ${'$'}MNT " "/proc/${'$'}TPID/mounts" 2>/dev/null; then
                echo "PID_MNT_OK"
                exit 0
            fi
            DM_DEV=${'$'}("${'$'}DM_BIN" status "${'$'}DM_NAME" 2>/dev/null || true)
            [ -b "${'$'}DM_DEV" ] || exit 2
            MNT_OPTS="rw,noatime"
            if grep " ${'$'}MNT " /proc/1/mounts 2>/dev/null | head -n1 | grep -q "discard"; then
                MNT_OPTS="rw,noatime,discard"
            fi
            if nsenter -t "${'$'}TPID" -m -- mount -t ext4 -o "${'$'}MNT_OPTS" "${'$'}DM_DEV" "${'$'}MNT" 2>/dev/null; then
                echo "PID_MNT_OK"
                exit 0
            fi
            exit 3
        """.trimIndent()

        return try {
            val res = MountManager.runAsRoot(script, timeoutSeconds = 4L)
            val ok = res.exitCode == 0 && res.output.contains("PID_MNT_OK")
            if (ok) mountedPidsCache.add(targetPid)
            ok
        } catch (_: Throwable) {
            false
        }
    }

    private fun encodeHexBytes(key: ByteArray, lengthBytes: Int): ByteArray {
        val len = lengthBytes.coerceIn(0, key.size)
        val hexDigits = "0123456789abcdef".toByteArray(Charsets.US_ASCII)
        val out = ByteArray(len * 2 + 1)
        for (i in 0 until len) {
            val v = key[i].toInt() and 0xFF
            out[i * 2] = hexDigits[v ushr 4]
            out[i * 2 + 1] = hexDigits[v and 0x0F]
        }
        out[len * 2] = '\n'.code.toByte()
        return out
    }

    /**
     * Runs `libhollow_dm.so create ...` via `su -c "exec ..."` and streams the ASCII hex key directly
     * into the native binary's stdin pipe so no shell variable, `printf` script, or persistent root shell
     * history ever sees key material.
     */
    private fun runDmCreateWithStdinKey(
        dmBin: String,
        dmName: String,
        sectors: String,
        profile: DmCryptProfile,
        loopDev: String,
        masterKey: ByteArray,
        timeoutSeconds: Long = 10L
    ): MountManager.ShellResult {
        val cmdStr = buildList {
            add("exec")
            add(shellQuote(dmBin))
            add("create")
            add(shellQuote(dmName))
            add(shellQuote(sectors))
            add(shellQuote(profile.cipherSpec))
            add(shellQuote(loopDev))
            profile.extraArgs.forEach { add(shellQuote(it)) }
        }.joinToString(" ")

        val hexStdinBytes = encodeHexBytes(masterKey, profile.keyBytes)
        var process: java.lang.Process? = null
        return try {
            process = ProcessBuilder("su", "-c", cmdStr)
                .redirectErrorStream(true)
                .start()
            process.outputStream.use { os ->
                os.write(hexStdinBytes)
                os.flush()
            }
            val outputBuf = StringBuilder()
            val readerThread = Thread({
                try {
                    process.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { line ->
                            if (outputBuf.isNotEmpty()) outputBuf.append('\n')
                            outputBuf.append(line)
                        }
                    }
                } catch (_: Throwable) {}
            }, "HollowDmStdinReader").apply { isDaemon = true; start() }

            val finished = process.waitFor(timeoutSeconds, java.util.concurrent.TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                readerThread.join(500L)
                MountManager.ShellResult(-1, outputBuf.toString().trim(), true)
            } else {
                readerThread.join(500L)
                MountManager.ShellResult(process.exitValue(), outputBuf.toString().trim(), false)
            }
        } catch (t: Throwable) {
            MountManager.ShellResult(-1, t.message ?: "su dm create failed", false)
        } finally {
            hexStdinBytes.fill(0)
            try { process?.destroy() } catch (_: Throwable) {}
        }
    }

    @Synchronized
    fun refreshState(context: Context): EncryptedVaultState {
        val settings = SettingsStore.load(context)
        val mnt = activeMountPoint(context)
        val dmBin = resolveDmHelperPath(context)
        val myPid = Process.myPid()
        val bootId = readCurrentBootId()
        val hasSlot = EncryptedVaultHeader.hasKeystoreSlot(context)
        val bootAuthed = EncryptedVaultHeader.isBootSessionAuthenticated(context, bootId)

        val probeScript = """
            DM_BIN=${shellQuote(dmBin)}
            DM_NAME=${shellQuote(DM_NAME)}
            IMG=${shellQuote(CONTAINER_IMG_PATH)}
            HDR=${shellQuote(CONTAINER_HDR_PATH)}
            MNT=${shellQuote(mnt)}
            MY_PID=$myPid
            if [ -e "${'$'}DM_BIN" ]; then chmod 0755 "${'$'}DM_BIN" 2>/dev/null || true; fi
            if [ -x "${'$'}DM_BIN" ]; then
                exec "${'$'}DM_BIN" vault-probe "${'$'}DM_NAME" "${'$'}IMG" "${'$'}HDR" "${'$'}MNT" "${'$'}MY_PID"
            fi
            HAS_IMG=0; [ -f "${'$'}IMG" ] && HAS_IMG=1
            HAS_HDR=0; [ -f "${'$'}HDR" ] && HAS_HDR=1
            IS_MNT_SELF=0
            if grep -q " ${'$'}MNT " "/proc/${'$'}MY_PID/mounts" 2>/dev/null; then
                IS_MNT_SELF=1
            fi
            DM_DEV=""
            [ -x "${'$'}DM_BIN" ] && DM_DEV=${'$'}("${'$'}DM_BIN" status "${'$'}DM_NAME" 2>/dev/null || true)

            # Self-heal: if dm-crypt is active in kernel & mounted in init, match its exact options when binding into MY_PID + zygote
            if [ "${'$'}IS_MNT_SELF" = "0" ] && [ -b "${'$'}DM_DEV" ]; then
                if grep -q " ${'$'}MNT " /proc/1/mounts 2>/dev/null; then
                    MNT_OPTS="rw,noatime"
                    if grep " ${'$'}MNT " /proc/1/mounts 2>/dev/null | head -n1 | grep -q "discard"; then
                        MNT_OPTS="rw,noatime,discard"
                    fi
                    ZYG_PIDS=${'$'}(pidof zygote64 zygote usap64 usap32 webview_zygote 2>/dev/null || true)
                    SEEN_NS=""
                    for P in "${'$'}MY_PID" ${'$'}ZYG_PIDS; do
                        [ -d "/proc/${'$'}P" ] || continue
                        grep -q " ${'$'}MNT " "/proc/${'$'}P/mounts" 2>/dev/null && continue
                        NS=${'$'}(readlink "/proc/${'$'}P/ns/mnt" 2>/dev/null || true)
                        if [ -n "${'$'}NS" ]; then
                            case " ${'$'}SEEN_NS " in *" ${'$'}NS "*) continue ;; esac
                            SEEN_NS="${'$'}SEEN_NS ${'$'}NS"
                        fi
                        nsenter -t "${'$'}P" -m -- mount -t ext4 -o "${'$'}MNT_OPTS" "${'$'}DM_DEV" "${'$'}MNT" 2>/dev/null || true
                    done
                    if grep -q " ${'$'}MNT " "/proc/${'$'}MY_PID/mounts" 2>/dev/null; then
                        IS_MNT_SELF=1
                    fi
                fi
            fi

            PHYS=0
            if [ "${'$'}HAS_IMG" = "1" ]; then
                BLOCKS=${'$'}(stat -c %b "${'$'}IMG" 2>/dev/null || echo 0)
                PHYS=${'$'}((BLOCKS * 512))
            fi
            FILES_BYTES=0
            if [ "${'$'}IS_MNT_SELF" = "1" ]; then
                # O(1) instant superblock usage via POSIX df -Pk (handles wrapped device lines safely)
                DF_OUT=${'$'}(nsenter -t "${'$'}MY_PID" -m -- df -Pk "${'$'}MNT" 2>/dev/null || nsenter -t "${'$'}MY_PID" -m -- df -k "${'$'}MNT" 2>/dev/null || true)
                F_KB=${'$'}(printf '%s\n' "${'$'}DF_OUT" | awk '${'$'}NF ~ /^\// && NF>=5 {print ${'$'}(NF-3); exit}')
                case "${'$'}F_KB" in ''|*[!0-9]*) F_KB=0 ;; esac
                FILES_BYTES=${'$'}((F_KB * 1024))
            fi
            echo "IMG=${'$'}HAS_IMG HDR=${'$'}HAS_HDR MNT=${'$'}IS_MNT_SELF PHYS=${'$'}PHYS FILES=${'$'}FILES_BYTES ENGINE=FALLBACK"
        """.trimIndent()

        val res = try {
            MountManager.runAsRoot(probeScript, timeoutSeconds = 8L)
        } catch (_: Throwable) {
            MountManager.ShellResult(127, "", false)
        }

        val prev = _state.value
        var hasImg = prev.containerExistsOnDisk
        var hasHdr = prev.headerExistsOnDisk
        var isMounted = prev.isMounted
        var physBytes = prev.physicalUsedBytes
        var filesBytes = prev.vaultFilesUsedBytes

        if (res.exitCode == 0) {
            val line = res.output.lines().lastOrNull { it.contains("IMG=") } ?: ""
            Regex("""IMG=(\d)\s+HDR=(\d)\s+MNT=(\d)\s+PHYS=(\d+)(?:\s+FILES=(\d+))?""").find(line)?.let { m ->
                hasImg = m.groupValues[1] == "1"
                hasHdr = m.groupValues[2] == "1"
                isMounted = m.groupValues[3] == "1"
                physBytes = m.groupValues[4].toLongOrNull() ?: 0L
                filesBytes = m.groupValues.getOrNull(5)?.toLongOrNull() ?: 0L
            }
            val usedNative = line.contains("ENGINE=NATIVE")
            val modeKey = if (usedNative) "NATIVE" else "FALLBACK"
            if (lastLoggedProbeEngine.getAndSet(modeKey) != modeKey) {
                MountManager.recordEngineLog(
                    component = "Vault",
                    usingNative = usedNative,
                    detail = "vault-probe (mounted=$isMounted, files=${filesBytes}B, phys=${physBytes}B)"
                )
            }
        }
        if (isMounted && filesBytes <= 0L) {
            filesBytes = runCatching {
                val st = android.os.StatFs(mnt)
                (st.totalBytes - st.availableBytes).coerceAtLeast(0L)
            }.getOrDefault(0L)
        }

        val effectiveEnabled = settings.encryptedContainerEnabled || (hasImg && hasHdr) || isMounted
        val manuallyLocked = !isMounted && EncryptedVaultHeader.isManuallyLocked(context)
        encryptedEnabledFlag.set(effectiveEnabled)
        mountedFlag.set(isMounted)
        hasProbedOnce.set(true)
        if (!isMounted) {
            mountedPidsCache.clear()
        } else {
            mountedPidsCache.add(myPid)
        }

        IsolationRuleManager.setEncryptedVaultLockState(
            context = context,
            enabled = effectiveEnabled,
            locked = effectiveEnabled && !isMounted
        )

        val savedProfile = EncryptedVaultHeader.getSavedProfile(context)
        val requiresRebootPin = effectiveEnabled && !isMounted && (!bootAuthed || !hasSlot)
        val statusText = when {
            !effectiveEnabled -> "Standard directory mode (/data/local/${settings.customDriveName})"
            isMounted -> "Unlocked & mounted (${savedProfile.displayCipher} hardware dm-crypt)"
            hasImg && hasHdr && !hasSlot -> "Encrypted vault detected on disk — enter Recovery Passphrase to restore"
            requiresRebootPin -> "Locked after reboot — PIN / manual unlock required"
            manuallyLocked -> "Manually locked — isolated apps see 0 files until you tap Unlock"
            settings.encryptedContainerUnlockMode == EncryptedVaultUnlockMode.AUTO_ON_APP_OPEN ->
                "Locked (Auto-Unlocks when an isolated app opens)"
            else -> "Locked (Manual / PIN unlock required)"
        }

        val next = EncryptedVaultState(
            isEnabledInSettings = effectiveEnabled,
            containerExistsOnDisk = hasImg,
            headerExistsOnDisk = hasHdr,
            isMounted = isMounted,
            isManuallyLocked = manuallyLocked,
            requiresRebootPin = requiresRebootPin,
            hasKeystoreSlot = hasSlot,
            unlockMode = settings.encryptedContainerUnlockMode,
            logicalCeilingGb = settings.encryptedContainerSizeGb,
            physicalUsedBytes = physBytes,
            vaultFilesUsedBytes = filesBytes,
            isBusy = false,
            lastStatus = statusText,
            lastError = null
        )
        _state.value = next
        return next
    }

    /**
     * Creates a new 32 GB (or configured) sparse dm-crypt ext4 container, seals the portable `HLV2`
     * Recovery Header with [passphrase], safely migrates any existing files from
     * `/data/local/<activeFolder>` into the encrypted volume, mounts it across PID 1, `zygote64`,
     * `com.hollow.mount`, and active apps, and deletes the old plaintext copies ONLY after verifying
     * the encrypted mount is live inside `com.hollow.mount`'s own mount namespace.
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

        return try {
            val mnt = activeMountPoint(context)
            val myPid = Process.myPid()
            val cleanPkgs = isolatedPackages
                .map { IsolationRuleManager.sanitizePackageName(it) }
                .filter { IsolationRuleManager.isValidPackageName(it) }
            val forceStopBlock = cleanPkgs.joinToString("\n") {
                "am force-stop ${shellQuote(it)} 2>/dev/null || true"
            }

            // Harvest any pending files from lower /data/media/0/<rel> into Hollow_Drive/Portal,
            // then detach the Portal bind-mount BEFORE migrating and swapping $MNT so the bind-mount
            // never stays attached to $PLAIN_OLD and 100% of Portal files migrate into encrypted ext4.
            runCatching { PortalFolderManager.harvestAndRepairIfEnabledBlocking(context) }
            runCatching { PortalFolderManager.unmountPortalForVaultLockBlocking(context) }

            // Phase 1: Prepare sparse image & verified writable loop device (no key material in shell)
            val loopPrepScript = """
                DM_BIN=${shellQuote(dmBin)}
                IMG=${shellQuote(CONTAINER_IMG_PATH)}
                HDR=${shellQuote(CONTAINER_HDR_PATH)}
                MNT=${shellQuote(mnt)}
                TMP_MNT=${shellQuote(TMP_MIGRATE_MNT)}
                DM_NAME=${shellQuote(DM_NAME)}

                dmesg_tail() {
                    dmesg 2>/dev/null | grep -iE 'dm-crypt|device-mapper|crypt|loop|avc:|f2fs|ext4|I/O error' | tail -n 4 | tr '\n' ' '
                }

                ${unmountAllNamespacesShellHelper()}

                cleanup_on_fail() {
                    nsenter -t 1 -m -- umount -l "${'$'}TMP_MNT" 2>/dev/null || umount -l "${'$'}TMP_MNT" 2>/dev/null || true
                    rmdir "${'$'}TMP_MNT" 2>/dev/null || true
                    unmount_all_namespaces
                    "${'$'}DM_BIN" remove "${'$'}DM_NAME" 2>/dev/null || dmctl delete "${'$'}DM_NAME" 2>/dev/null || true
                    for L in ${'$'}((losetup -j "${'$'}IMG" 2>/dev/null || losetup -a 2>/dev/null | grep -F "${'$'}IMG" || true) | cut -d: -f1); do
                        losetup -d "${'$'}L" 2>/dev/null || true
                    done
                    rm -f "${'$'}IMG" "${'$'}HDR" 2>/dev/null || true
                }

                chmod 0711 /data /data/local 2>/dev/null || true
                chmod 0755 "${'$'}DM_BIN" 2>/dev/null || true

                # Clean any stale device/loop/immutable seal from a previous install or failed attempt
                nsenter -t 1 -m -- umount -l "${'$'}TMP_MNT" 2>/dev/null || umount -l "${'$'}TMP_MNT" 2>/dev/null || true
                unmount_all_namespaces
                chattr -i "${'$'}MNT" 2>/dev/null || true
                chmod 0711 "${'$'}MNT" 2>/dev/null || true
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
                echo "LOOP_READY:${'$'}LOOP:${'$'}SECTORS"
            """.trimIndent()

            val prepRes = MountManager.runAsRoot(loopPrepScript, timeoutSeconds = 25L)
            val readyLine = prepRes.output.lines().lastOrNull { it.startsWith("LOOP_READY:") }
            if (prepRes.exitCode != 0 || readyLine == null) {
                val errLines = prepRes.output.lines().map { it.trim() }.filter { it.isNotBlank() }
                val errMsg = if (errLines.isNotEmpty()) errLines.takeLast(3).joinToString(" | ")
                    else "Loop preparation failed (exit ${prepRes.exitCode})"
                PortalFolderManager.syncWithCurrentStateAsync(context)
                refreshState(context)
                _state.value = _state.value.copy(isBusy = false, lastError = errMsg)
                return EncryptedVaultOpResult(false, errMsg)
            }
            val readyParts = readyLine.removePrefix("LOOP_READY:").split(":", limit = 2)
            val loopDev = readyParts.getOrNull(0)?.trim().orEmpty()
            val sectors = readyParts.getOrNull(1)?.trim().orEmpty()
            if (loopDev.isBlank() || sectors.isBlank()) {
                PortalFolderManager.syncWithCurrentStateAsync(context)
                refreshState(context)
                return EncryptedVaultOpResult(false, "Malformed loop device info: $readyLine")
            }

            // Phase 2: Auto-probe kernel dm-crypt profile piping hex key via ProcessBuilder stdin
            var selectedProfile: DmCryptProfile? = null
            var createdDmDev = ""
            var lastDmErr = ""
            for (profile in DmCryptProfile.entries) {
                MountManager.runAsRoot("${shellQuote(dmBin)} remove ${shellQuote(DM_NAME)} 2>/dev/null || true", timeoutSeconds = 5L)
                val createRes = runDmCreateWithStdinKey(dmBin, DM_NAME, sectors, profile, loopDev, masterKey)
                val candidateDev = createRes.output.lines().lastOrNull { it.startsWith("/dev/") }?.trim().orEmpty()
                if (createRes.exitCode == 0 && candidateDev.isNotBlank()) {
                    val verifyRes = MountManager.runAsRoot("${shellQuote(dmBin)} verify ${shellQuote(candidateDev)} 2>&1", timeoutSeconds = 6L)
                    if (verifyRes.exitCode == 0) {
                        selectedProfile = profile
                        createdDmDev = candidateDev
                        break
                    } else {
                        lastDmErr = "p${profile.id} verify: ${verifyRes.output}"
                        MountManager.runAsRoot("${shellQuote(dmBin)} remove ${shellQuote(DM_NAME)} 2>/dev/null || true", timeoutSeconds = 5L)
                    }
                } else {
                    lastDmErr = "p${profile.id} create(rc=${createRes.exitCode}): ${createRes.output}"
                }
            }

            if (selectedProfile == null || createdDmDev.isBlank()) {
                val diagRes = MountManager.runAsRoot(
                    """
                        DM_BIN=${shellQuote(dmBin)}
                        IMG=${shellQuote(CONTAINER_IMG_PATH)}
                        DM_NAME=${shellQuote(DM_NAME)}
                        DM_LOG=${'$'}(dmesg 2>/dev/null | grep -iE 'dm-crypt|device-mapper|crypt|loop|avc:|f2fs|ext4|I/O error' | tail -n 4 | tr '\n' ' ')
                        "${'$'}DM_BIN" remove "${'$'}DM_NAME" 2>/dev/null || dmctl delete "${'$'}DM_NAME" 2>/dev/null || true
                        losetup -d ${shellQuote(loopDev)} 2>/dev/null || true
                        rm -f "${'$'}IMG" 2>/dev/null || true
                        echo "DMESG:${'$'}DM_LOG"
                    """.trimIndent(),
                    timeoutSeconds = 8L
                )
                val errMsg = "ERROR: All dm-crypt profiles failed ($lastDmErr) | ${diagRes.output}"
                PortalFolderManager.syncWithCurrentStateAsync(context)
                refreshState(context)
                _state.value = _state.value.copy(isBusy = false, lastError = errMsg)
                return EncryptedVaultOpResult(false, errMsg)
            }

            // Phase 3: Format ext4, temp mount, migrate existing files strictly checking exit codes, and mount across namespaces
            val setupScript = """
                DM_BIN=${shellQuote(dmBin)}
                DM_DEV=${shellQuote(createdDmDev)}
                IMG=${shellQuote(CONTAINER_IMG_PATH)}
                HDR=${shellQuote(CONTAINER_HDR_PATH)}
                MNT=${shellQuote(mnt)}
                TMP_MNT=${shellQuote(TMP_MIGRATE_MNT)}
                PLAIN_OLD=${shellQuote(TMP_PLAIN_BACKUP)}
                DM_NAME=${shellQuote(DM_NAME)}
                PROFILE_ID=${selectedProfile.id.toInt()}

                dmesg_tail() {
                    dmesg 2>/dev/null | grep -iE 'dm-crypt|device-mapper|crypt|loop|avc:|f2fs|ext4|I/O error' | tail -n 4 | tr '\n' ' '
                }

                ${unmountAllNamespacesShellHelper()}
                ${mountAllNamespacesShellHelper(myPid, cleanPkgs)}

                cleanup_on_fail() {
                    nsenter -t 1 -m -- umount -l "${'$'}TMP_MNT" 2>/dev/null || umount -l "${'$'}TMP_MNT" 2>/dev/null || true
                    rmdir "${'$'}TMP_MNT" 2>/dev/null || true
                    unmount_all_namespaces
                    "${'$'}DM_BIN" remove "${'$'}DM_NAME" 2>/dev/null || dmctl delete "${'$'}DM_NAME" 2>/dev/null || true
                    for L in ${'$'}((losetup -j "${'$'}IMG" 2>/dev/null || losetup -a 2>/dev/null | grep -F "${'$'}IMG" || true) | cut -d: -f1); do
                        losetup -d "${'$'}L" 2>/dev/null || true
                    done
                    rm -f "${'$'}IMG" "${'$'}HDR" 2>/dev/null || true
                }

                # 4. Format lean sparse ext4 inside verified encrypted dm-crypt block device (~18MB metadata instead of 516MB)
                MKFS_OUT=""
                if MKFS_OUT=${'$'}(mke2fs -t ext4 -b 4096 -i 65536 -J size=8 -F -m 0 -E nodiscard,lazy_itable_init=1,lazy_journal_init=1 -L HollowVault "${'$'}DM_DEV" 2>&1); then
                    :
                elif MKFS_OUT=${'$'}(mke2fs -t ext4 -b 4096 -F -m 0 -E nodiscard,lazy_itable_init=1,lazy_journal_init=1 -L HollowVault "${'$'}DM_DEV" 2>&1); then
                    :
                elif MKFS_OUT=${'$'}(mkfs.ext4 -F -m 0 -E nodiscard "${'$'}DM_DEV" 2>&1); then
                    :
                else
                    DM_LOG=${'$'}(dmesg_tail)
                    cleanup_on_fail
                    echo "ERROR: mkfs.ext4 failed (p${'$'}PROFILE_ID, ${'$'}DM_DEV): ${'$'}MKFS_OUT | dmesg: ${'$'}DM_LOG"
                    exit 14
                fi

                # 5. Mount temporarily, create base structure + encrypted marker, and migrate existing files safely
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

                mkdir -p "${'$'}TMP_MNT/Hollow_Drive" "${'$'}TMP_MNT/Hollow_Drive/Portal" "${'$'}TMP_MNT/Hollow_Drive/Android/media" "${'$'}TMP_MNT/Hollow_Drive/DCIM/Camera" "${'$'}TMP_MNT/Hollow_Drive/Pictures" "${'$'}TMP_MNT/Hollow_Drive/Movies" "${'$'}TMP_MNT/Hollow_Drive/Music" "${'$'}TMP_MNT/Hollow_Drive/Download" "${'$'}TMP_MNT/Hollow_Drive/Documents" "${'$'}TMP_MNT/Hollow_Drive/Telegram" "${'$'}TMP_MNT/Drives"
                touch "${'$'}TMP_MNT/.nomedia" "${'$'}TMP_MNT/Hollow_Drive/.nomedia" "${'$'}TMP_MNT/$MOUNT_MARKER"

                if [ "${if (migrateExisting) "1" else "0"}" = "1" ] && [ -d "${'$'}MNT" ]; then
                    if [ -n "${'$'}(ls -A "${'$'}MNT" 2>/dev/null || true)" ]; then
                        if ! CP_OUT=${'$'}(cp -a "${'$'}MNT/." "${'$'}TMP_MNT/" 2>&1); then
                            cleanup_on_fail
                            echo "ERROR: Migration copy failed (original files preserved intact): ${'$'}CP_OUT"
                            exit 14
                        fi
                    fi
                    touch "${'$'}TMP_MNT/$MOUNT_MARKER"
                fi

                chown -R 1023:1023 "${'$'}TMP_MNT" 2>/dev/null || true
                chmod -R 2777 "${'$'}TMP_MNT/Hollow_Drive" "${'$'}TMP_MNT/Drives" 2>/dev/null || true
                chmod 0711 "${'$'}TMP_MNT" 2>/dev/null || true
                chmod 0644 "${'$'}TMP_MNT/$MOUNT_MARKER" 2>/dev/null || true
                chcon -R u:object_r:media_rw_data_file:s0 "${'$'}TMP_MNT" 2>/dev/null || true
                sync
                umount "${'$'}TMP_MNT" 2>/dev/null || umount -l "${'$'}TMP_MNT" 2>/dev/null || true
                rmdir "${'$'}TMP_MNT" 2>/dev/null || true

                # 6. Stop isolated apps, swap plain directory safely, and mount across ALL Android mount namespaces
                $forceStopBlock
                rm -rf "${'$'}PLAIN_OLD" 2>/dev/null || true
                if [ -d "${'$'}MNT" ]; then
                    chattr -i "${'$'}MNT" 2>/dev/null || true
                    chmod 0711 "${'$'}MNT" 2>/dev/null || true
                    mv "${'$'}MNT" "${'$'}PLAIN_OLD"
                fi
                mkdir -p "${'$'}MNT"
                chmod 0711 "${'$'}MNT"
                GMNT_OUT=${'$'}(mount_all_namespaces 2>&1)
                if [ ${'$'}? -eq 0 ]; then
                    rm -rf "${'$'}PLAIN_OLD" 2>/dev/null || true
                    echo "MOUNTED_OK:${'$'}DM_DEV:PROFILE:${'$'}PROFILE_ID"
                else
                    # Rollback so original plaintext files are never lost
                    DM_LOG=${'$'}(dmesg_tail)
                    rmdir "${'$'}MNT" 2>/dev/null || true
                    [ -d "${'$'}PLAIN_OLD" ] && mv "${'$'}PLAIN_OLD" "${'$'}MNT" || true
                    cleanup_on_fail
                    echo "ERROR: Multi-namespace mount failed (${'$'}GMNT_OUT) | dmesg: ${'$'}DM_LOG"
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
                PortalFolderManager.syncWithCurrentStateAsync(context)
                refreshState(context)
                _state.value = _state.value.copy(isBusy = false, lastError = errMsg)
                return EncryptedVaultOpResult(false, errMsg)
            }

            val selectedProfileId = Regex("""MOUNTED_OK:[^:\s]+:PROFILE:(\d+)""")
                .find(res.output)?.groupValues?.get(1)?.toIntOrNull()
                ?: DmCryptProfile.XTS_4K_DISCARD.id.toInt()
            val activeProfile = DmCryptProfile.fromId(selectedProfileId)

            val headerBytes = EncryptedVaultHeader.sealRecoveryHeader(masterKey, passChars, profile = activeProfile)
            val headerB64 = Base64.encodeToString(headerBytes, Base64.NO_WRAP)
            val hdrWrite = MountManager.runAsRoot(
                """
                    HDR=${shellQuote(CONTAINER_HDR_PATH)}
                    TMP="${'$'}HDR.tmp"
                    (printf '%s\n' ${shellQuote(headerB64)} | base64 -d > "${'$'}TMP" 2>/dev/null || \
                     printf '%s\n' ${shellQuote(headerB64)} | busybox base64 -d > "${'$'}TMP" 2>/dev/null || \
                     printf '%s\n' ${shellQuote(headerB64)} | /data/adb/ksu/bin/busybox base64 -d > "${'$'}TMP" 2>/dev/null) && \
                    [ -s "${'$'}TMP" ] && \
                    chmod 0600 "${'$'}TMP" && \
                    mv -f "${'$'}TMP" "${'$'}HDR" && \
                    sync
                """.trimIndent(),
                timeoutSeconds = 8L
            )
            if (hdrWrite.exitCode != 0) {
                // Roll back so we never leave a live mounted container without its recovery header
                MountManager.runAsRoot(
                    """
                        DM_BIN=${shellQuote(dmBin)}
                        IMG=${shellQuote(CONTAINER_IMG_PATH)}
                        HDR=${shellQuote(CONTAINER_HDR_PATH)}
                        MNT=${shellQuote(mnt)}
                        DM_NAME=${shellQuote(DM_NAME)}
                        ${unmountAllNamespacesShellHelper(myPid)}
                        unmount_all_namespaces
                        "${'$'}DM_BIN" remove "${'$'}DM_NAME" 2>/dev/null || dmctl delete "${'$'}DM_NAME" 2>/dev/null || true
                        for L in ${'$'}((losetup -j "${'$'}IMG" 2>/dev/null || losetup -a 2>/dev/null | grep -F "${'$'}IMG" || true) | cut -d: -f1); do
                            losetup -d "${'$'}L" 2>/dev/null || true
                        done
                        rm -f "${'$'}IMG" "${'$'}HDR" "${'$'}HDR.tmp" 2>/dev/null || true
                        chattr -i "${'$'}MNT" 2>/dev/null || true
                        chmod 0711 "${'$'}MNT" 2>/dev/null || true
                    """.trimIndent(),
                    timeoutSeconds = 12L
                )
                PortalFolderManager.syncWithCurrentStateAsync(context)
                refreshState(context)
                val err = "Failed writing recovery header (rolled back safely): ${hdrWrite.output}"
                _state.value = _state.value.copy(isBusy = false, lastError = err)
                return EncryptedVaultOpResult(false, err)
            }

            EncryptedVaultHeader.saveKeystoreSlot(context, masterKey, profile = selectedProfile)
            EncryptedVaultHeader.setManuallyLocked(context, false)
            val bootId = readCurrentBootId()
            if (bootId.isNotBlank()) {
                EncryptedVaultHeader.recordBootSessionAuthenticated(context, bootId)
            }

            val updatedSettings = SettingsStore.load(context).copy(
                encryptedContainerEnabled = true,
                encryptedContainerSizeGb = sizeGb
            )
            SettingsStore.save(context, updatedSettings)
            com.hollow.mount.IsoVaultApp.instanceOrNull()?.settingsRepository?.syncFromStore()

            encryptedEnabledFlag.set(true)
            mountedFlag.set(true)
            mountedPidsCache.clear()
            mountedPidsCache.add(myPid)
            IsolationRuleManager.setEncryptedVaultLockState(context, enabled = true, locked = false)
            RootStorageShield.invalidateAll()
            runCatching { PortalFolderManager.syncWithCurrentStateBlocking(context) }
            RootStorageShield.syncAndMountAsync(cleanPkgs)
            refreshState(context)

            EncryptedVaultOpResult(true, "Encrypted ${sizeGb}GB HollowMount created & mounted across all namespaces (${selectedProfile.displayCipher}).")
        } catch (t: Throwable) {
            val err = t.message ?: "Failed to create encrypted container"
            _state.value = _state.value.copy(isBusy = false, lastError = err)
            EncryptedVaultOpResult(false, err)
        } finally {
            passChars.fill('\u0000')
            masterKey.fill(0)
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
        val dmBin = resolveDmHelperPath(context)
        if (!File(dmBin).exists()) {
            return EncryptedVaultOpResult(false, "Native dm-crypt helper missing ($dmBin).")
        }
        _state.value = _state.value.copy(isBusy = true, lastError = null, lastStatus = "Deriving key & unlocking container...")
        val passChars = passphrase.toCharArray()
        var masterKey: ByteArray? = null
        var prepThread: Thread? = null
        var prepResultHolder: MountManager.ShellResult? = null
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

            // Overlap loop-device setup (root shell) with 200k-round PBKDF2 key derivation (CPU)
            val prepScript = buildContainerPrepScript(dmBin)
            prepThread = Thread({
                prepResultHolder = runCatching {
                    MountManager.runAsRoot(prepScript, timeoutSeconds = 12L)
                }.getOrElse {
                    MountManager.ShellResult(-1, it.message ?: "Prep failed", false)
                }
            }, "HollowVaultLoopPrep").apply { isDaemon = true; start() }

            val unsealed = try {
                EncryptedVaultHeader.openRecoveryHeaderWithProfile(headerBytes, passChars)
            } catch (_: GeneralSecurityException) {
                runCatching { prepThread?.join(5000L) }
                cleanupUnusedLoopFromPrep(prepResultHolder)
                val msg = "Incorrect Recovery PIN or Passphrase."
                _state.value = _state.value.copy(isBusy = false, lastError = msg)
                return EncryptedVaultOpResult(false, msg)
            }
            masterKey = unsealed.masterKey

            runCatching { prepThread.join(12_500L) }
            val mountRes = mountContainerWithKeyLocked(
                context = context,
                masterKey = masterKey,
                profile = unsealed.profile,
                isolatedPackages = isolatedPackages,
                precomputedPrepRes = prepResultHolder
            )
            if (!mountRes.success) {
                _state.value = _state.value.copy(isBusy = false, lastError = mountRes.message)
                return mountRes
            }

            EncryptedVaultHeader.saveKeystoreSlot(context, masterKey, profile = unsealed.profile)
            EncryptedVaultHeader.setManuallyLocked(context, false)
            val bootId = readCurrentBootId()
            if (bootId.isNotBlank()) {
                EncryptedVaultHeader.recordBootSessionAuthenticated(context, bootId)
            }

            val currentSettings = SettingsStore.load(context)
            if (!currentSettings.encryptedContainerEnabled) {
                SettingsStore.save(context, currentSettings.copy(encryptedContainerEnabled = true))
                com.hollow.mount.IsoVaultApp.instanceOrNull()?.settingsRepository?.syncFromStore()
            }

            EncryptedVaultOpResult(true, "Encrypted HollowMount unlocked (${unsealed.profile.displayCipher}).")
        } catch (t: Throwable) {
            runCatching { prepThread?.join(3000L) }
            cleanupUnusedLoopFromPrep(prepResultHolder)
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
     * Strictly refuses to auto-unlock:
     *  - After a device reboot until the user manually authenticates once in the current boot session.
     *  - While the user has explicitly tapped "Lock" ([EncryptedVaultHeader.isManuallyLocked]).
     *  - When Manual / PIN session mode is selected.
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
        if (fromAppAutoUnlock) {
            if (settings.encryptedContainerUnlockMode != EncryptedVaultUnlockMode.AUTO_ON_APP_OPEN) {
                return EncryptedVaultOpResult(false, "Manual PIN session mode active.")
            }
            if (EncryptedVaultHeader.isManuallyLocked(context)) {
                return EncryptedVaultOpResult(false, "Vault was manually locked — tap Unlock in HollowMount.")
            }
        }

        val bootId = readCurrentBootId()
        if (!EncryptedVaultHeader.isBootSessionAuthenticated(context, bootId)) {
            refreshState(context)
            return EncryptedVaultOpResult(false, "Device rebooted — PIN / manual unlock required.")
        }

        val unsealed = EncryptedVaultHeader.loadKeystoreSlotWithProfile(context)
            ?: return EncryptedVaultOpResult(false, "Hardware Keystore slot missing — enter Recovery Passphrase.")

        _state.value = _state.value.copy(isBusy = true, lastError = null, lastStatus = "Unlocking container...")
        return try {
            val res = mountContainerWithKeyLocked(context, unsealed.masterKey, unsealed.profile, isolatedPackages)
            if (res.success) {
                EncryptedVaultHeader.setManuallyLocked(context, false)
            } else {
                _state.value = _state.value.copy(isBusy = false, lastError = res.message)
                refreshState(context)
            }
            res
        } catch (t: Throwable) {
            val msg = t.message ?: "Unlock failed"
            _state.value = _state.value.copy(isBusy = false, lastError = msg)
            EncryptedVaultOpResult(false, msg)
        } finally {
            unsealed.masterKey.fill(0)
        }
    }

    /**
     * Immediately locks the encrypted container across EVERY Linux mount namespace on the device:
     *  1. Force-stops all active isolated apps & kills stale external processes holding FDs on `$MNT`.
     *  2. Unmounts `$MNT` in PID 1 FIRST (propagating to all `master:N` slave namespaces) and sweeps
     *     any remaining private mount namespaces.
     *  3. Zeroizes AES-256 key in kernel RAM & destroys `hollow_vault` (`libhollow_dm.so remove`),
     *     then detaches backing loop device.
     *  4. Hard-verifies that `$MNT` is unmounted AND `hollow_vault` is gone (never fakes success).
     *  5. Seals underlying empty mountpoint with `chmod 0000` + `chattr +i`, marks manual lock if
     *     user-initiated, and publishes locked flag to `XSharedPreferences`.
     */
    @Synchronized
    fun lockVaultBlocking(
        context: Context,
        isolatedPackages: Collection<String> = emptyList(),
        requirePinNextUnlock: Boolean = false,
        isManualLock: Boolean = true
    ): EncryptedVaultOpResult {
        _state.value = _state.value.copy(isBusy = true, lastError = null, lastStatus = "Locking & zeroizing kernel key...")
        val dmBin = resolveDmHelperPath(context)
        val mnt = activeMountPoint(context)
        val myPid = Process.myPid()
        val cleanPkgs = isolatedPackages
            .map { IsolationRuleManager.sanitizePackageName(it) }
            .filter { IsolationRuleManager.isValidPackageName(it) }
            .distinct()
        val forceStopBlock = cleanPkgs.joinToString("\n") {
            "am force-stop ${shellQuote(it)} 2>/dev/null || true"
        }

        // Harvest any pending lower /data/media/0/<rel> files into Hollow_Drive/Portal,
        // then release Storage Portal bind-mount BEFORE unmounting dm-crypt ext4
        runCatching { PortalFolderManager.harvestAndRepairIfEnabledBlocking(context) }
        PortalFolderManager.unmountPortalForVaultLockBlocking(context)

        val lockScript = """
            DM_BIN=${shellQuote(dmBin)}
            IMG=${shellQuote(CONTAINER_IMG_PATH)}
            MNT=${shellQuote(mnt)}
            DM_NAME=${shellQuote(DM_NAME)}
            MY_PID=$myPid

            ${unmountAllNamespacesShellHelper(myPid)}

            # 1. Force-stop isolated apps so open file descriptors release immediately
            $forceStopBlock

            # 2 & 3. Release FDs, sync, fstrim, and cleanly unmount across PID 1 & all namespaces
            unmount_all_namespaces

            # 4. Wipe kernel key & remove dm-crypt mapping
            RM_ERR=""
            if [ -x "${'$'}DM_BIN" ]; then
                RM_OUT=${'$'}("${'$'}DM_BIN" remove "${'$'}DM_NAME" 2>&1) || RM_ERR="${'$'}RM_OUT"
            fi
            if [ -n "${'$'}("${'$'}DM_BIN" status "${'$'}DM_NAME" 2>/dev/null || true)" ]; then
                dmctl delete "${'$'}DM_NAME" 2>/dev/null || true
            fi

            # 5. Detach any loop device backing the container image
            for L in ${'$'}((losetup -j "${'$'}IMG" 2>/dev/null || losetup -a 2>/dev/null | grep -F "${'$'}IMG" || true) | cut -d: -f1); do
                losetup -d "${'$'}L" 2>/dev/null || true
            done

            # 6. Hard-verify unmount & dm-crypt destruction before sealing mountpoint
            STILL_MNT=0
            grep -q " ${'$'}MNT " /proc/1/mounts 2>/dev/null && STILL_MNT=1
            grep -q " ${'$'}MNT " "/proc/${'$'}MY_PID/mounts" 2>/dev/null && STILL_MNT=1
            STILL_DM=${'$'}("${'$'}DM_BIN" status "${'$'}DM_NAME" 2>/dev/null || true)

            if [ "${'$'}STILL_MNT" = "1" ]; then
                echo "ERROR: Vault mountpoint still busy after unmount (close files in other apps and retry)"
                exit 20
            fi

            # 7. Seal underlying mountpoint so no app can read/write unencrypted plaintext while locked
            chattr -i "${'$'}MNT" 2>/dev/null || true
            mkdir -p "${'$'}MNT" 2>/dev/null || true
            rm -f "${'$'}MNT/$MOUNT_MARKER" 2>/dev/null || true
            chmod 0000 "${'$'}MNT" 2>/dev/null || true
            chattr +i "${'$'}MNT" 2>/dev/null || true

            if [ -n "${'$'}STILL_DM" ]; then
                echo "LOCKED_WARN: Unmounted & sealed, but dm-crypt device still busy (${'$'}STILL_DM: ${'$'}RM_ERR)"
                exit 0
            fi
            echo "LOCKED_OK"
        """.trimIndent()

        val res = MountManager.runAsRoot(lockScript, timeoutSeconds = 15L)
        val unmountedOk = res.exitCode == 0 && (res.output.contains("LOCKED_OK") || res.output.contains("LOCKED_WARN:"))
        MountManager.recordEngineLog(
            component = "Vault",
            usingNative = res.output.contains("ENGINE=NATIVE"),
            detail = "ns-umount-all lock (ok=$unmountedOk)"
        )
        if (unmountedOk) {
            if (requirePinNextUnlock) {
                EncryptedVaultHeader.clearBootSessionAuthenticated(context)
            }
            EncryptedVaultHeader.setManuallyLocked(context, isManualLock)
            mountedFlag.set(false)
            mountedPidsCache.clear()
            IsolationRuleManager.setEncryptedVaultLockState(context, enabled = true, locked = true)
            RootStorageShield.invalidateAll()
            com.hollow.mount.isolation.feature.files.FileThumbnailEngine.clearAllCaches(context)
        }
        refreshState(context)

        return when {
            res.exitCode == 0 && res.output.contains("LOCKED_OK") ->
                EncryptedVaultOpResult(true, "HollowMount locked — kernel key zeroized, all apps see 0 files until Unlock.")
            res.exitCode == 0 && res.output.contains("LOCKED_WARN:") ->
                EncryptedVaultOpResult(true, res.output.substringAfter("LOCKED_WARN:").trim())
            else -> {
                val err = res.output.ifBlank { "Lock failed (exit ${res.exitCode})" }
                _state.value = _state.value.copy(isBusy = false, lastError = err)
                EncryptedVaultOpResult(false, err)
            }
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
                """
                    HDR=${shellQuote(CONTAINER_HDR_PATH)}
                    TMP="${'$'}HDR.new"
                    (printf '%s\n' ${shellQuote(newB64)} | base64 -d > "${'$'}TMP" 2>/dev/null || \
                     printf '%s\n' ${shellQuote(newB64)} | busybox base64 -d > "${'$'}TMP" 2>/dev/null || \
                     printf '%s\n' ${shellQuote(newB64)} | /data/adb/ksu/bin/busybox base64 -d > "${'$'}TMP" 2>/dev/null) && \
                    [ -s "${'$'}TMP" ] && \
                    chmod 0600 "${'$'}TMP" && \
                    mv -f "${'$'}TMP" "${'$'}HDR" && \
                    sync
                """.trimIndent(),
                timeoutSeconds = 8L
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
     * to standard `/data/local/<activeFolder>`, unmounts/destroys the dm-crypt image across all
     * namespaces, and clears the Keystore slot. Requires verifying the Recovery Passphrase first.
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
        val myPid = Process.myPid()
        val cleanPkgs = isolatedPackages
            .map { IsolationRuleManager.sanitizePackageName(it) }
            .filter { IsolationRuleManager.isValidPackageName(it) }
        val forceStopBlock = cleanPkgs.joinToString("\n") {
            "am force-stop ${shellQuote(it)} 2>/dev/null || true"
        }

        // Harvest any pending lower /data/media/0/<rel> files into Hollow_Drive/Portal,
        // then release Storage Portal bind-mount BEFORE unmounting dm-crypt ext4
        runCatching { PortalFolderManager.harvestAndRepairIfEnabledBlocking(context) }
        PortalFolderManager.unmountPortalForVaultLockBlocking(context)

        val disableScript = """
            DM_BIN=${shellQuote(dmBin)}
            IMG=${shellQuote(CONTAINER_IMG_PATH)}
            HDR=${shellQuote(CONTAINER_HDR_PATH)}
            MNT=${shellQuote(mnt)}
            STAGE=${shellQuote(TMP_PLAIN_BACKUP)}
            DM_NAME=${shellQuote(DM_NAME)}
            MY_PID=$myPid

            ${unmountAllNamespacesShellHelper()}

            $forceStopBlock
            rm -rf "${'$'}STAGE" 2>/dev/null || true
            mkdir -p "${'$'}STAGE"
            # Copy from MY_PID's mounted encrypted ext4 view into STAGE and fail closed if copy errors
            CP_ERR=""
            if ! CP_ERR=${'$'}(nsenter -t "${'$'}MY_PID" -m -- cp -a "${'$'}MNT/." "${'$'}STAGE/" 2>&1 || cp -a "${'$'}MNT/." "${'$'}STAGE/" 2>&1); then
                rm -rf "${'$'}STAGE" 2>/dev/null || true
                echo "ERROR: Extract copy failed (encrypted container untouched): ${'$'}CP_ERR"
                exit 21
            fi
            rm -f "${'$'}STAGE/$MOUNT_MARKER" 2>/dev/null || true
            sync

            unmount_all_namespaces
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
        com.hollow.mount.IsoVaultApp.instanceOrNull()?.settingsRepository?.syncFromStore()
        encryptedEnabledFlag.set(false)
        mountedFlag.set(false)
        mountedPidsCache.clear()
        IsolationRuleManager.setEncryptedVaultLockState(context, enabled = false, locked = false)
        RootStorageShield.invalidateAll()
        RootStorageShield.syncAndMountAsync(cleanPkgs)
        runCatching { PortalFolderManager.syncWithCurrentStateBlocking(context) }
        refreshState(context)

        return EncryptedVaultOpResult(true, "Encrypted container disabled and files restored to standard HollowMount.")
    }

    /**
     * Force-stops a package when isolation is enabled so persistent background apps
     * (e.g. Telegram / AyuGram) restart cleanly with Xposed hooks attached and inherit
     * the active dm-crypt mount namespace.
     */
    fun onPackageEnabledAsync(
        context: Context,
        enabledPkg: String
    ) {
        val cleanPkg = IsolationRuleManager.sanitizePackageName(enabledPkg)
        if (!IsolationRuleManager.isValidPackageName(cleanPkg)) return
        Thread({
            try {
                MountManager.runAsRoot("am force-stop ${shellQuote(cleanPkg)} 2>/dev/null || true", timeoutSeconds = 5L)
            } catch (_: Throwable) {
            }
        }, "HollowForceStopOnEnable").apply { isDaemon = true; start() }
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
                    lockVaultBlocking(context, emptyList(), requirePinNextUnlock = false, isManualLock = false)
                }
            } catch (_: Throwable) {
            }
        }, "HollowAutoLock").apply { isDaemon = true; start() }
    }

    private fun buildContainerPrepScript(dmBin: String): String = """
        DM_BIN=${shellQuote(dmBin)}
        IMG=${shellQuote(CONTAINER_IMG_PATH)}
        DM_NAME=${shellQuote(DM_NAME)}
        if [ ! -f "${'$'}IMG" ]; then
            echo "ERROR: Container image missing at ${'$'}IMG"
            exit 10
        fi
        chmod 0711 /data /data/local 2>/dev/null || true
        chmod 0755 "${'$'}DM_BIN" 2>/dev/null || true
        DM_DEV=${'$'}("${'$'}DM_BIN" status "${'$'}DM_NAME" 2>/dev/null || true)
        if [ -n "${'$'}DM_DEV" ] && [ -b "${'$'}DM_DEV" ]; then
            echo "REUSE_DM:${'$'}DM_DEV"
            exit 0
        fi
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
        if [ -z "${'$'}SECTORS" ] || ! [ "${'$'}SECTORS" -gt 0 ] 2>/dev/null; then
            losetup -d "${'$'}LOOP" 2>/dev/null || true
            echo "ERROR: blockdev --getsz failed on ${'$'}LOOP: ${'$'}SECTORS"
            exit 12
        fi
        echo "NEED_DM:${'$'}LOOP:${'$'}SECTORS"
    """.trimIndent()

    private fun cleanupUnusedLoopFromPrep(prepRes: MountManager.ShellResult?) {
        val needLine = prepRes?.output?.lines()?.lastOrNull { it.startsWith("NEED_DM:") } ?: return
        val loopDev = needLine.removePrefix("NEED_DM:").split(":", limit = 2).getOrNull(0)?.trim().orEmpty()
        if (loopDev.startsWith("/dev/")) {
            runCatching {
                MountManager.runAsRoot("losetup -d ${shellQuote(loopDev)} 2>/dev/null || true", timeoutSeconds = 4L)
            }
        }
    }

    private fun mountContainerWithKeyLocked(
        context: Context,
        masterKey: ByteArray,
        profile: DmCryptProfile,
        isolatedPackages: Collection<String>,
        precomputedPrepRes: MountManager.ShellResult? = null
    ): EncryptedVaultOpResult {
        val dmBin = resolveDmHelperPath(context)
        if (!File(dmBin).exists()) {
            return EncryptedVaultOpResult(false, "Native dm-crypt helper missing ($dmBin).")
        }
        val mnt = activeMountPoint(context)
        val myPid = Process.myPid()
        val cleanPkgs = isolatedPackages
            .map { IsolationRuleManager.sanitizePackageName(it) }
            .filter { IsolationRuleManager.isValidPackageName(it) }

        // Phase 1: Check existing dm-crypt status or attach loop device (uses precomputed result if overlapped with PBKDF2)
        val prepRes = precomputedPrepRes ?: MountManager.runAsRoot(buildContainerPrepScript(dmBin), timeoutSeconds = 12L)
        if (prepRes.exitCode != 0) {
            val errLines = prepRes.output.lines().map { it.trim() }.filter { it.isNotBlank() }
            val err = if (errLines.isNotEmpty()) errLines.takeLast(3).joinToString(" | ") else "Prep failed (exit ${prepRes.exitCode})"
            return EncryptedVaultOpResult(false, err)
        }

        val reuseLine = prepRes.output.lines().lastOrNull { it.startsWith("REUSE_DM:") }
        val needLine = prepRes.output.lines().lastOrNull { it.startsWith("NEED_DM:") }
        val dmDev: String = when {
            reuseLine != null -> reuseLine.removePrefix("REUSE_DM:").trim()
            needLine != null -> {
                val parts = needLine.removePrefix("NEED_DM:").split(":", limit = 2)
                val loopDev = parts.getOrNull(0)?.trim().orEmpty()
                val sectors = parts.getOrNull(1)?.trim().orEmpty()
                if (loopDev.isBlank() || sectors.isBlank()) {
                    return EncryptedVaultOpResult(false, "Invalid loop prep output: $needLine")
                }
                val createRes = runDmCreateWithStdinKey(dmBin, DM_NAME, sectors, profile, loopDev, masterKey)
                val candidateDev = createRes.output.lines().lastOrNull { it.startsWith("/dev/") }?.trim().orEmpty()
                if (createRes.exitCode != 0 || candidateDev.isBlank()) {
                    MountManager.runAsRoot(
                        "${shellQuote(dmBin)} remove ${shellQuote(DM_NAME)} 2>/dev/null || true; losetup -d ${shellQuote(loopDev)} 2>/dev/null || true",
                        timeoutSeconds = 6L
                    )
                    return EncryptedVaultOpResult(
                        false,
                        "ERROR: dm-crypt create (${profile.name}) failed (rc=${createRes.exitCode}): ${createRes.output}"
                    )
                }
                candidateDev
            }
            else -> return EncryptedVaultOpResult(false, "Unexpected dm prep response: ${prepRes.output}")
        }

        // Phase 3: Unseal mountpoint, mount ext4 across all Android namespaces, and report O(1) usage stats in one call
        val mountScript = """
            DM_BIN=${shellQuote(dmBin)}
            IMG=${shellQuote(CONTAINER_IMG_PATH)}
            MNT=${shellQuote(mnt)}
            DM_NAME=${shellQuote(DM_NAME)}
            DM_DEV=${shellQuote(dmDev)}
            MY_PID=$myPid

            ${mountAllNamespacesShellHelper(myPid, cleanPkgs)}

            # Unseal underlying mountpoint just before mounting across all namespaces
            chattr -i "${'$'}MNT" 2>/dev/null || true
            mkdir -p "${'$'}MNT"
            chmod 0711 "${'$'}MNT"

            MNT_OUT=${'$'}(mount_all_namespaces 2>&1)
            if [ ${'$'}? -eq 0 ]; then
                case "${'$'}MNT_OUT" in
                    MOUNTED_OK:*)
                        printf '%s\n' "${'$'}MNT_OUT" | grep 'MOUNTED_OK:' | tail -n1
                        ;;
                    *)
                        PHYS=0
                        if [ -f "${'$'}IMG" ]; then
                            BLOCKS=${'$'}(stat -c %b "${'$'}IMG" 2>/dev/null || echo 0)
                            PHYS=${'$'}((BLOCKS * 512))
                        fi
                        DF_OUT=${'$'}(nsenter -t "${'$'}MY_PID" -m -- df -Pk "${'$'}MNT" 2>/dev/null || nsenter -t "${'$'}MY_PID" -m -- df -k "${'$'}MNT" 2>/dev/null || true)
                        F_KB=${'$'}(printf '%s\n' "${'$'}DF_OUT" | awk '${'$'}NF ~ /^\// && NF>=5 {print ${'$'}(NF-3); exit}')
                        case "${'$'}F_KB" in ''|*[!0-9]*) F_KB=0 ;; esac
                        FILES_BYTES=${'$'}((F_KB * 1024))
                        echo "MOUNTED_OK:${'$'}DM_DEV PHYS=${'$'}PHYS FILES=${'$'}FILES_BYTES ENGINE=FALLBACK"
                        ;;
                esac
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
            MountManager.recordEngineLog(
                component = "Vault",
                usingNative = res.output.contains("ENGINE=NATIVE"),
                detail = "ns-mount-ext4 failed: $err"
            )
            return EncryptedVaultOpResult(false, err)
        }

        val okLine = res.output.lines().lastOrNull { it.contains("MOUNTED_OK:") }.orEmpty()
        MountManager.recordEngineLog(
            component = "Vault",
            usingNative = okLine.contains("ENGINE=NATIVE"),
            detail = "ns-mount-ext4 unlocked across namespaces ($dmDev)"
        )
        val statsMatch = Regex("""PHYS=(\d+)\s+FILES=(\d+)""").find(okLine)
        val physBytes = statsMatch?.groupValues?.getOrNull(1)?.toLongOrNull() ?: _state.value.physicalUsedBytes
        var filesBytes = statsMatch?.groupValues?.getOrNull(2)?.toLongOrNull() ?: 0L
        if (filesBytes <= 0L) {
            filesBytes = runCatching {
                val st = android.os.StatFs(mnt)
                (st.totalBytes - st.availableBytes).coerceAtLeast(0L)
            }.getOrDefault(0L)
        }

        encryptedEnabledFlag.set(true)
        mountedFlag.set(true)
        hasProbedOnce.set(true)
        mountedPidsCache.clear()
        mountedPidsCache.add(myPid)
        IsolationRuleManager.setEncryptedVaultLockState(context, enabled = true, locked = false)

        val settings = SettingsStore.load(context)
        _state.value = EncryptedVaultState(
            isEnabledInSettings = true,
            containerExistsOnDisk = true,
            headerExistsOnDisk = true,
            isMounted = true,
            isManuallyLocked = false,
            requiresRebootPin = false,
            hasKeystoreSlot = true,
            unlockMode = settings.encryptedContainerUnlockMode,
            logicalCeilingGb = settings.encryptedContainerSizeGb,
            physicalUsedBytes = physBytes,
            vaultFilesUsedBytes = filesBytes,
            isBusy = false,
            lastStatus = "Unlocked & mounted (${profile.displayCipher} hardware dm-crypt)",
            lastError = null
        )

        // Mount Portal synchronously BEFORE scheduling RootStorageShield async sync so RootStorageShield
        // never contends for PersistentRootShell.lock while Unlock is finishing.
        RootStorageShield.invalidateAll()
        runCatching { PortalFolderManager.syncWithCurrentStateBlocking(context) }
        RootStorageShield.syncAndMountAsync(cleanPkgs)
        return EncryptedVaultOpResult(true, "Mounted encrypted container across all namespaces.")
    }
}
