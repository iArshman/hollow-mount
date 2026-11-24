package com.hollow.mount.isolation.mount

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Single persistent `su` root shell kept alive across commands.
 *
 * Eliminates the ~500ms–1500ms per-command overhead of spawning a fresh `su` process and
 * completing root-daemon IPC on every operation. Each script executes inside an isolated `sh`
 * heredoc with a per-call unique sentinel so:
 *  - Scripts containing `exit N`, `set -e`, `cd`, functions, or complex quoting never kill or
 *    pollute the persistent `su` session.
 *  - Exact shell exit codes (`$?`) are returned reliably.
 *  - Zero busy-wait polling: a dedicated daemon reader pushes output into a blocking queue with
 *    immediate EOF detection if `su` ever terminates unexpectedly.
 */
internal object PersistentRootShell {

    private const val EOF_TOKEN = "__HOLLOW_SHELL_EOF_INTERNAL__"

    private val lock = Any()
    private val seq = AtomicLong(0L)
    private val isAlive = AtomicBoolean(false)
    private val unavailable = AtomicBoolean(false)
    private val warmupExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "HollowRootWarmup").apply { isDaemon = true }
    }

    @Volatile
    private var process: Process? = null
    private var writer: BufferedWriter? = null
    private var lineQueue: LinkedBlockingQueue<String>? = null
    private var readerThread: Thread? = null

    private fun isProcessAlive(p: Process?): Boolean {
        if (p == null) return false
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            p.isAlive
        } else {
            try {
                p.exitValue()
                false
            } catch (_: IllegalThreadStateException) {
                true
            }
        }
    }

    /** Warms up the persistent root shell asynchronously on a background thread (non-blocking). */
    fun warmUpAsync() {
        if (isAlive.get() && isProcessAlive(process)) return
        if (unavailable.get()) return
        warmupExecutor.execute {
            try {
                start()
            } catch (_: Throwable) {
            }
        }
    }

    fun start(): Boolean = synchronized(lock) {
        if (isAlive.get() && isProcessAlive(process) && writer != null && lineQueue != null) {
            return true
        }
        stopLocked()
        return try {
            val p = ProcessBuilder("su").redirectErrorStream(true).start()
            val w = BufferedWriter(OutputStreamWriter(p.outputStream))
            val r = BufferedReader(InputStreamReader(p.inputStream))
            val q = LinkedBlockingQueue<String>()
            val rt = Thread({
                try {
                    while (true) {
                        val line = r.readLine() ?: break
                        q.offer(line)
                    }
                } catch (_: Throwable) {
                } finally {
                    isAlive.set(false)
                    q.offer(EOF_TOKEN)
                }
            }, "HollowRootShellReader").apply {
                isDaemon = true
                start()
            }
            process = p
            writer = w
            lineQueue = q
            readerThread = rt
            isAlive.set(true)
            unavailable.set(false)

            val probe = execLocked("echo ok", timeoutMs = 3000L)
            if (probe.exitCode == 0 && probe.output.contains("ok")) {
                true
            } else {
                stopLocked()
                false
            }
        } catch (_: Throwable) {
            unavailable.set(true)
            stopLocked()
            false
        }
    }

    fun exec(script: String, timeoutMs: Long = 20_000L): MountManager.ShellResult {
        synchronized(lock) {
            if (!isAlive.get() || !isProcessAlive(process) || writer == null || lineQueue == null) {
                if (!start()) {
                    return MountManager.ShellResult(127, "su is not available", false)
                }
            }
            val first = execLocked(script, timeoutMs)
            // If the persistent shell died right before/during write (not a timeout), restart once and retry
            if (!first.timedOut && first.exitCode == 127 && !unavailable.get()) {
                if (start()) {
                    return execLocked(script, timeoutMs)
                }
            }
            return first
        }
    }

    private fun execLocked(script: String, timeoutMs: Long): MountManager.ShellResult {
        val w = writer ?: return MountManager.ShellResult(127, "su is not available", false)
        val q = lineQueue ?: return MountManager.ShellResult(127, "su is not available", false)

        // Drain any stale lines before dispatching the new command
        q.clear()

        val id = seq.incrementAndGet()
        val eofMarker = "__HOLLOW_EOF_${id}_${System.nanoTime()}__"
        val donePrefix = "__HOLLOW_DONE_${id}__:"
        val normalizedScript = script.replace("\r\n", "\n").trimEnd('\n')

        return try {
            // Run inside a subshell heredoc so `exit N`, `cd`, or variables never kill/pollute `su`
            w.write("sh <<'$eofMarker'\n")
            w.write(normalizedScript)
            w.write("\n$eofMarker\n")
            w.write("__hollow_rc=\$?\n")
            w.write("printf '\\n$donePrefix%d\\n' \"\$__hollow_rc\"\n")
            w.flush()

            val output = StringBuilder()
            val deadline = System.currentTimeMillis() + timeoutMs.coerceAtLeast(500L)
            var exitCode: Int? = null
            var eofHit = false

            while (true) {
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0L) break
                val line = q.poll(remaining, TimeUnit.MILLISECONDS) ?: break
                if (line == EOF_TOKEN) {
                    eofHit = true
                    break
                }
                if (line.startsWith(donePrefix)) {
                    exitCode = line.removePrefix(donePrefix).trim().toIntOrNull() ?: 0
                    break
                }
                output.appendLine(line)
            }

            when {
                exitCode != null -> MountManager.ShellResult(exitCode, output.toString().trim(), false)
                eofHit -> {
                    stopLocked()
                    MountManager.ShellResult(127, output.toString().trim(), false)
                }
                else -> {
                    // Command timed out: tear down the stuck shell so the next call gets a clean one
                    stopLocked()
                    MountManager.ShellResult(124, output.toString().trim(), true)
                }
            }
        } catch (e: Throwable) {
            stopLocked()
            MountManager.ShellResult(127, "su exec failed: ${e.message}", false)
        }
    }

    fun stop() = synchronized(lock) {
        stopLocked()
    }

    private fun stopLocked() {
        isAlive.set(false)
        try {
            writer?.write("exit\n")
            writer?.flush()
        } catch (_: Throwable) {
        }
        try { writer?.close() } catch (_: Throwable) {}
        try { process?.destroy() } catch (_: Throwable) {}
        writer = null
        process = null
        lineQueue = null
        readerThread = null
    }
}
