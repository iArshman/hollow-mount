package com.hollow.mount.isolation.feature.files

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.hollow.mount.isolation.model.IsolationRuleManager
import com.hollow.mount.isolation.util.formatBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

sealed class FileOpTask(
    val id: String = UUID.randomUUID().toString(),
    val title: String
) {
    class Copy(val sources: List<String>, val destinationDir: String) :
        FileOpTask(title = "Copying ${sources.size} item(s)")

    class Move(val sources: List<String>, val destinationDir: String) :
        FileOpTask(title = "Moving ${sources.size} item(s)")

    class CopyToHollowDrive(val sources: List<String>, val hollowRoot: String, val move: Boolean) :
        FileOpTask(title = "${if (move) "Moving" else "Copying"} ${sources.size} item(s) to Hollow Drive")

    class Trash(val paths: List<String>) :
        FileOpTask(title = "Moving ${paths.size} item(s) to Recycle Bin")

    class RestoreTrash(val ids: List<String>) :
        FileOpTask(title = "Restoring ${ids.size} item(s)")

    class DeleteForever(val paths: List<String>, val trashIds: List<String> = emptyList()) :
        FileOpTask(title = "Deleting ${paths.size + trashIds.size} item(s)")

    class CompressZip(val paths: List<String>, val destinationZipPath: String) :
        FileOpTask(title = "Compressing to ZIP")

    class ExtractZip(val zipPath: String, val destinationDir: String) :
        FileOpTask(title = "Extracting archive")

    class CompressImages(val paths: List<String>, val config: ImageCompressConfig) :
        FileOpTask(title = "Compressing ${paths.size} image(s)")
}

data class ActiveFileOperation(
    val opId: String,
    val title: String,
    val currentItemName: String,
    val completedItems: Int,
    val totalItems: Int,
    val completedBytes: Long,
    val totalBytes: Long,
    val pendingQueueCount: Int
) {
    val progressFraction: Float
        get() = when {
            totalBytes > 0L -> (completedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            totalItems > 0 -> (completedItems.toFloat() / totalItems.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }

    val percentInt: Int
        get() = (progressFraction * 100f).toInt().coerceIn(0, 100)
}

data class FileOperationResult(
    val opId: String,
    val message: String,
    val succeeded: Boolean,
    val cancelled: Boolean = false,
    val trashBatchId: String? = null
)

/**
 * Queued background operation manager modeled on Findex's OperationManager.
 * Operations run inside [FileOperationForegroundService] so minimizing the app never interrupts transfers.
 */
object FileOperationQueue {

    private val queue = ArrayDeque<FileOpTask>()
    private val _active = MutableStateFlow<ActiveFileOperation?>(null)
    val active: StateFlow<ActiveFileOperation?> = _active.asStateFlow()

    private val _results = MutableSharedFlow<FileOperationResult>(
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val results: SharedFlow<FileOperationResult> = _results.asSharedFlow()

    @Volatile
    private var cancelCallback: (() -> Unit)? = null

    private val fallbackScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun enqueue(context: Context, task: FileOpTask) {
        val appCtx = context.applicationContext
        synchronized(queue) {
            queue.addLast(task)
        }
        try {
            ContextCompat.startForegroundService(
                appCtx,
                Intent(appCtx, FileOperationForegroundService::class.java).apply {
                    action = FileOperationForegroundService.ACTION_START
                }
            )
        } catch (_: Throwable) {
            // Graceful fallback if OS restricts FGS start from background state
            fallbackScope.launch {
                drainDirectly(appCtx)
            }
        }
    }

    fun cancelCurrent(context: Context) {
        cancelCallback?.invoke()
        try {
            context.applicationContext.startService(
                Intent(context.applicationContext, FileOperationForegroundService::class.java).apply {
                    action = FileOperationForegroundService.ACTION_CANCEL
                }
            )
        } catch (_: Throwable) {
        }
    }

    internal fun setCancelCallback(cb: (() -> Unit)?) {
        cancelCallback = cb
    }

    internal fun poll(): FileOpTask? = synchronized(queue) { queue.removeFirstOrNull() }

    internal fun pendingCount(): Int = synchronized(queue) { queue.size }

    internal fun publishActive(state: ActiveFileOperation?) {
        _active.value = state
    }

    internal fun publishResult(result: FileOperationResult) {
        _results.tryEmit(result)
    }

    private suspend fun drainDirectly(context: Context) {
        while (true) {
            val next = poll() ?: break
            val result = FileOperationExecutor.execute(context, next) { progress ->
                publishActive(progress.copy(pendingQueueCount = pendingCount()))
            }
            publishResult(result)
        }
        publishActive(null)
    }
}

/**
 * Chunked 256 KB cancellable file operation engine modeled on Findex's FileOperationExecutor:
 * - Same-volume Move tries instant `File.renameTo()` first, falling back to chunked copy + delete.
 * - Checks cancellation every 256 KB and cleans up partial destination files or archives.
 * - Never overwrites existing files (auto-generates `name (1).ext`).
 * - Prevents copying/moving a folder into itself.
 * - Automatically repairs Hollow Drive DAC/SELinux permissions after vault writes.
 */
object FileOperationExecutor {

    private const val BUFFER_SIZE = 256 * 1024
    private const val REPORT_INTERVAL_MS = 120L

    suspend fun execute(
        context: Context,
        task: FileOpTask,
        onProgress: (ActiveFileOperation) -> Unit
    ): FileOperationResult = withContext(Dispatchers.IO) {
        var lastReportAt = 0L
        fun emitProgress(
            currentName: String,
            completedItems: Int,
            totalItems: Int,
            completedBytes: Long,
            totalBytes: Long,
            force: Boolean = false
        ) {
            val now = System.currentTimeMillis()
            if (!force && now - lastReportAt < REPORT_INTERVAL_MS) return
            lastReportAt = now
            onProgress(
                ActiveFileOperation(
                    opId = task.id,
                    title = task.title,
                    currentItemName = currentName,
                    completedItems = completedItems,
                    totalItems = totalItems,
                    completedBytes = completedBytes,
                    totalBytes = totalBytes,
                    pendingQueueCount = FileOperationQueue.pendingCount()
                )
            )
        }

        try {
            when (task) {
                is FileOpTask.Copy -> runTransfer(
                    task = task,
                    sources = task.sources,
                    destDir = File(task.destinationDir),
                    move = false,
                    emitProgress = ::emitProgress
                )
                is FileOpTask.Move -> runTransfer(
                    task = task,
                    sources = task.sources,
                    destDir = File(task.destinationDir),
                    move = true,
                    emitProgress = ::emitProgress
                )
                is FileOpTask.CopyToHollowDrive -> runCopyToHollowDrive(
                    task = task,
                    emitProgress = ::emitProgress
                )
                is FileOpTask.Trash -> runTrash(context, task, ::emitProgress)
                is FileOpTask.RestoreTrash -> runRestoreTrash(context, task, ::emitProgress)
                is FileOpTask.DeleteForever -> runDeleteForever(context, task, ::emitProgress)
                is FileOpTask.CompressZip -> runCompressZip(task, ::emitProgress)
                is FileOpTask.ExtractZip -> runExtractZip(task, ::emitProgress)
                is FileOpTask.CompressImages -> runCompressImages(task, ::emitProgress)
            }
        } catch (_: CancellationException) {
            FileOperationResult(
                opId = task.id,
                message = "Operation cancelled.",
                succeeded = false,
                cancelled = true
            )
        } catch (t: Throwable) {
            FileOperationResult(
                opId = task.id,
                message = t.message?.take(120) ?: "Operation failed.",
                succeeded = false
            )
        }
    }

    private suspend fun runTransfer(
        task: FileOpTask,
        sources: List<String>,
        destDir: File,
        move: Boolean,
        emitProgress: (String, Int, Int, Long, Long, Boolean) -> Unit
    ): FileOperationResult {
        destDir.mkdirs()
        val files = sources.map { File(it) }.filter { it.exists() }
        val totalBytes = files.sumOf { measureSize(it) }
        var doneBytes = 0L
        var doneItems = 0
        var skippedSelf = 0

        emitProgress(files.firstOrNull()?.name ?: "", 0, files.size, 0L, totalBytes, true)

        for (src in files) {
            currentCoroutineContext().ensureActive()
            if (src.isDirectory && IsolationRuleManager.isPathInsideRoot(src, destDir)) {
                skippedSelf++
                continue
            }
            val target = uniqueDestination(destDir, src.name)

            // Fast path: same-volume instant rename for Move
            if (move && src.renameTo(target)) {
                val sz = measureSize(target)
                doneBytes += sz
                doneItems++
                if (IsolationRuleManager.isVaultPath(target.absolutePath)) {
                    IsolationRuleManager.makeWorldAccessibleInVault(target)
                }
                FileThumbnailEngine.invalidate(src.absolutePath)
                emitProgress(target.name, doneItems, files.size, doneBytes, totalBytes, false)
                continue
            }

            copyRecursivelyChunked(src, target) { chunkBytes, name ->
                doneBytes += chunkBytes
                emitProgress(name, doneItems, files.size, doneBytes, totalBytes, false)
            }
            if (IsolationRuleManager.isVaultPath(target.absolutePath)) {
                IsolationRuleManager.makeWorldAccessibleInVault(target)
            }
            if (move) {
                src.deleteRecursively()
                FileThumbnailEngine.invalidate(src.absolutePath)
            }
            doneItems++
            emitProgress(target.name, doneItems, files.size, doneBytes, totalBytes, false)
        }

        if (doneItems > 0 && IsolationRuleManager.isVaultPath(destDir.absolutePath)) {
            com.hollow.mount.isolation.mount.RootStorageShield.repairVaultPermissionsBlocking(destDir)
        }

        val verb = if (move) "Moved" else "Copied"
        val extra = if (skippedSelf > 0) " ($skippedSelf skipped: cannot move folder into itself)" else ""
        return FileOperationResult(
            opId = task.id,
            message = "$verb $doneItems item(s) to ${destDir.name}$extra.",
            succeeded = doneItems > 0
        )
    }

    private suspend fun runCopyToHollowDrive(
        task: FileOpTask.CopyToHollowDrive,
        emitProgress: (String, Int, Int, Long, Long, Boolean) -> Unit
    ): FileOperationResult {
        val hollowRoot = File(task.hollowRoot).apply { mkdirs() }
        val sources = task.sources.map { File(it) }.filter { it.exists() }
        val totalBytes = sources.sumOf { measureSize(it) }
        var doneBytes = 0L
        var doneItems = 0

        emitProgress(sources.firstOrNull()?.name ?: "", 0, sources.size, 0L, totalBytes, true)

        for (src in sources) {
            currentCoroutineContext().ensureActive()
            val targetFolder = if (src.isDirectory) {
                hollowRoot
            } else {
                val sub = when (inferQuickCategory(src)) {
                    FileCategory.IMAGE -> "Pictures"
                    FileCategory.VIDEO -> "Movies"
                    FileCategory.AUDIO -> "Music"
                    else -> "Download"
                }
                File(hollowRoot, sub).apply { mkdirs() }
            }
            val dst = uniqueDestination(targetFolder, src.name)

            if (task.move && src.renameTo(dst)) {
                doneBytes += measureSize(dst)
                IsolationRuleManager.makeWorldAccessibleInVault(dst, hollowRoot)
                FileThumbnailEngine.invalidate(src.absolutePath)
                doneItems++
                emitProgress(dst.name, doneItems, sources.size, doneBytes, totalBytes, false)
                continue
            }

            copyRecursivelyChunked(src, dst) { chunkBytes, name ->
                doneBytes += chunkBytes
                emitProgress(name, doneItems, sources.size, doneBytes, totalBytes, false)
            }
            IsolationRuleManager.makeWorldAccessibleInVault(dst, hollowRoot)
            if (task.move) {
                src.deleteRecursively()
                FileThumbnailEngine.invalidate(src.absolutePath)
            }
            doneItems++
            emitProgress(dst.name, doneItems, sources.size, doneBytes, totalBytes, false)
        }

        if (doneItems > 0) {
            com.hollow.mount.isolation.mount.RootStorageShield.repairVaultPermissionsBlocking()
        }
        val verb = if (task.move) "Moved" else "Copied"
        return FileOperationResult(
            opId = task.id,
            message = "$verb $doneItems item(s) to Hollow Drive.",
            succeeded = doneItems > 0
        )
    }

    private suspend fun runTrash(
        context: Context,
        task: FileOpTask.Trash,
        emitProgress: (String, Int, Int, Long, Long, Boolean) -> Unit
    ): FileOperationResult {
        val batchId = task.id
        var trashed = 0
        val total = task.paths.size
        emitProgress("", 0, total, 0L, 0L, true)

        task.paths.forEachIndexed { idx, path ->
            currentCoroutineContext().ensureActive()
            val src = File(path)
            emitProgress(src.name, idx, total, 0L, 0L, false)
            if (HollowTrashManager.trashSingleBlocking(context, src, batchId) != null) {
                trashed++
            }
        }
        return FileOperationResult(
            opId = task.id,
            message = "Moved $trashed item(s) to Recycle Bin.",
            succeeded = trashed > 0,
            trashBatchId = if (trashed > 0) batchId else null
        )
    }

    private suspend fun runRestoreTrash(
        context: Context,
        task: FileOpTask.RestoreTrash,
        emitProgress: (String, Int, Int, Long, Long, Boolean) -> Unit
    ): FileOperationResult {
        var restored = 0
        val total = task.ids.size
        var touchedVault = false
        emitProgress("", 0, total, 0L, 0L, true)

        task.ids.forEachIndexed { idx, id ->
            currentCoroutineContext().ensureActive()
            val restoredFile = HollowTrashManager.restoreSingleBlocking(context, id)
            if (restoredFile != null) {
                restored++
                if (IsolationRuleManager.isVaultPath(restoredFile.absolutePath)) {
                    touchedVault = true
                }
                emitProgress(restoredFile.name, idx + 1, total, 0L, 0L, false)
            }
        }
        if (touchedVault) {
            com.hollow.mount.isolation.mount.RootStorageShield.repairVaultPermissionsBlocking()
        }
        return FileOperationResult(
            opId = task.id,
            message = "Restored $restored item(s).",
            succeeded = restored > 0
        )
    }

    private suspend fun runDeleteForever(
        context: Context,
        task: FileOpTask.DeleteForever,
        emitProgress: (String, Int, Int, Long, Long, Boolean) -> Unit
    ): FileOperationResult {
        val total = task.paths.size + task.trashIds.size
        var deleted = 0
        emitProgress("", 0, total, 0L, 0L, true)

        task.trashIds.forEachIndexed { idx, id ->
            currentCoroutineContext().ensureActive()
            if (HollowTrashManager.deleteForeverSingleBlocking(context, id)) deleted++
            emitProgress("Cleaning bin...", idx + 1, total, 0L, 0L, false)
        }
        task.paths.forEachIndexed { idx, path ->
            currentCoroutineContext().ensureActive()
            val f = File(path)
            emitProgress(f.name, task.trashIds.size + idx + 1, total, 0L, 0L, false)
            if (f.exists() && f.deleteRecursively()) {
                FileThumbnailEngine.invalidate(path)
                deleted++
            }
        }
        return FileOperationResult(
            opId = task.id,
            message = "Permanently deleted $deleted item(s).",
            succeeded = deleted > 0
        )
    }

    private suspend fun runCompressZip(
        task: FileOpTask.CompressZip,
        emitProgress: (String, Int, Int, Long, Long, Boolean) -> Unit
    ): FileOperationResult {
        val zipFile = File(task.destinationZipPath)
        zipFile.parentFile?.mkdirs()
        val sources = task.paths.map { File(it) }.filter { it.exists() }
        val totalBytes = sources.sumOf { measureSize(it) }
        var doneBytes = 0L

        emitProgress(zipFile.name, 0, sources.size, 0L, totalBytes, true)

        try {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile))).use { zos ->
                val buf = ByteArray(BUFFER_SIZE)
                suspend fun addNode(node: File, entryPath: String) {
                    currentCoroutineContext().ensureActive()
                    if (node.isDirectory) {
                        if (IsolationRuleManager.isVaultPath(node.absolutePath) && !node.canRead()) {
                            com.hollow.mount.isolation.mount.RootStorageShield.repairVaultPermissionsBlocking(node)
                        }
                        val children = node.listFiles() ?: emptyArray()
                        if (children.isEmpty()) {
                            zos.putNextEntry(ZipEntry("$entryPath/"))
                            zos.closeEntry()
                        } else {
                            for (c in children) {
                                addNode(c, "$entryPath/${c.name}")
                            }
                        }
                    } else {
                        com.hollow.mount.isolation.mount.RootStorageShield.ensureFileReadableBlocking(node)
                        zos.putNextEntry(ZipEntry(entryPath))
                        BufferedInputStream(FileInputStream(node)).use { bis ->
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val n = bis.read(buf)
                                if (n < 0) break
                                zos.write(buf, 0, n)
                                doneBytes += n
                                emitProgress(node.name, 0, sources.size, doneBytes, totalBytes, false)
                            }
                        }
                        zos.closeEntry()
                    }
                }
                for (src in sources) {
                    addNode(src, src.name)
                }
            }
            if (IsolationRuleManager.isVaultPath(zipFile.absolutePath)) {
                IsolationRuleManager.makeWorldAccessibleInVault(zipFile)
            }
            return FileOperationResult(
                opId = task.id,
                message = "Created ${zipFile.name} (${formatBytes(zipFile.length())}).",
                succeeded = true
            )
        } catch (e: Throwable) {
            // Delete half-written archive on cancel or failure
            try { zipFile.delete() } catch (_: Throwable) {}
            throw e
        }
    }

    private suspend fun runExtractZip(
        task: FileOpTask.ExtractZip,
        emitProgress: (String, Int, Int, Long, Long, Boolean) -> Unit
    ): FileOperationResult {
        val maxExtractEntries = 10_000
        val maxExtractBytes = 2L * 1024L * 1024L * 1024L // 2 GiB safety limit
        val zipFile = File(task.zipPath)
        com.hollow.mount.isolation.mount.RootStorageShield.ensureFileReadableBlocking(zipFile)
        val outDir = File(task.destinationDir).also {
            if (IsolationRuleManager.isVaultPath(it.absolutePath)) {
                IsolationRuleManager.mkdirsInVault(it)
            } else {
                it.mkdirs()
            }
        }
        val canonicalOut = outDir.canonicalPath.trimEnd(File.separatorChar)
        val canonicalOutPrefix = "$canonicalOut${File.separator}"
        val totalBytes = zipFile.length().coerceAtLeast(1L)
        var extracted = 0
        var entriesSeen = 0
        var writtenBytes = 0L

        emitProgress(zipFile.name, 0, 1, 0L, totalBytes, true)

        ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zis ->
            val buf = ByteArray(BUFFER_SIZE)
            var entry = zis.nextEntry
            while (entry != null) {
                currentCoroutineContext().ensureActive()
                entriesSeen++
                if (entriesSeen > maxExtractEntries) {
                    throw java.io.IOException("Archive exceeds maximum supported entry count ($maxExtractEntries)")
                }
                val outFile = File(outDir, entry.name)
                val candCanon = outFile.canonicalPath.trimEnd(File.separatorChar)
                if (candCanon != canonicalOut && !candCanon.startsWith(canonicalOutPrefix)) {
                    zis.closeEntry()
                    entry = zis.nextEntry
                    continue
                }
                if (entry.isDirectory) {
                    if (IsolationRuleManager.isVaultPath(outFile.absolutePath)) {
                        IsolationRuleManager.mkdirsInVault(outFile)
                    } else {
                        outFile.mkdirs()
                    }
                } else {
                    outFile.parentFile?.let { parent ->
                        if (IsolationRuleManager.isVaultPath(parent.absolutePath)) {
                            IsolationRuleManager.mkdirsInVault(parent)
                        } else {
                            parent.mkdirs()
                        }
                    }
                    try {
                        BufferedOutputStream(FileOutputStream(outFile)).use { bos ->
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val n = zis.read(buf)
                                if (n < 0) break
                                writtenBytes += n
                                if (writtenBytes > maxExtractBytes) {
                                    throw java.io.IOException("Archive exceeded maximum uncompressed size limit (2 GiB)")
                                }
                                bos.write(buf, 0, n)
                                emitProgress(outFile.name, extracted, extracted + 1, writtenBytes.coerceAtMost(totalBytes), totalBytes, false)
                            }
                        }
                    } catch (e: Throwable) {
                        try { outFile.delete() } catch (_: Throwable) {}
                        throw e
                    }
                    extracted++
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        if (IsolationRuleManager.isVaultPath(outDir.absolutePath)) {
            IsolationRuleManager.makeWorldAccessibleInVault(outDir)
            com.hollow.mount.isolation.mount.RootStorageShield.repairVaultPermissionsBlocking(outDir)
        }
        return FileOperationResult(
            opId = task.id,
            message = "Extracted $extracted file(s) into ${outDir.name}.",
            succeeded = true
        )
    }

    private suspend fun runCompressImages(
        task: FileOpTask.CompressImages,
        emitProgress: (String, Int, Int, Long, Long, Boolean) -> Unit
    ): FileOperationResult {
        emitProgress("", 0, task.paths.size, 0L, 0L, true)
        val outcome = HollowImageCompressor.compressFiles(task.paths, task.config) { idx, total, name ->
            emitProgress(name, idx + 1, total, 0L, 0L, false)
        }
        val firstParent = outcome.outputFiles.firstOrNull()?.parentFile
        if (firstParent != null && IsolationRuleManager.isVaultPath(firstParent.absolutePath)) {
            outcome.outputFiles.forEach { IsolationRuleManager.makeWorldAccessibleInVault(it) }
            com.hollow.mount.isolation.mount.RootStorageShield.repairVaultPermissionsBlocking(firstParent)
        }
        val saved = formatBytes(outcome.savedBytes)
        return FileOperationResult(
            opId = task.id,
            message = "Compressed ${outcome.processed} image(s) to ${task.config.format.label} (saved $saved).",
            succeeded = outcome.processed > 0
        )
    }

    private suspend fun copyRecursivelyChunked(
        src: File,
        dst: File,
        onChunk: (Long, String) -> Unit
    ) {
        currentCoroutineContext().ensureActive()
        if (src.isDirectory) {
            if (IsolationRuleManager.isVaultPath(src.absolutePath) && !src.canRead()) {
                com.hollow.mount.isolation.mount.RootStorageShield.repairVaultPermissionsBlocking(src)
            }
            dst.mkdirs()
            val children = src.listFiles() ?: return
            for (child in children) {
                copyRecursivelyChunked(child, File(dst, child.name), onChunk)
            }
            return
        }
        com.hollow.mount.isolation.mount.RootStorageShield.ensureFileReadableBlocking(src)
        dst.parentFile?.mkdirs()
        val buf = ByteArray(BUFFER_SIZE)
        try {
            FileInputStream(src).use { input ->
                FileOutputStream(dst).use { output ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buf)
                        if (read < 0) break
                        output.write(buf, 0, read)
                        onChunk(read.toLong(), src.name)
                    }
                }
            }
        } catch (e: Throwable) {
            // Clean up half-written destination file on cancel or I/O error
            try { dst.delete() } catch (_: Throwable) {}
            throw e
        }
    }

    private fun measureSize(file: File): Long {
        if (file.isFile) return file.length()
        var total = 0L
        try {
            file.walkTopDown().maxDepth(12).forEach { f ->
                if (f.isFile) total += f.length()
            }
        } catch (_: Throwable) {
        }
        return total
    }

    private fun uniqueDestination(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var idx = 1
        while (candidate.exists()) {
            candidate = File(dir, "$base ($idx)$ext")
            idx++
        }
        return candidate
    }

    private fun inferQuickCategory(file: File): FileCategory {
        val ext = file.name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "svg" -> FileCategory.IMAGE
            "mp4", "mkv", "mov", "webm", "avi", "3gp" -> FileCategory.VIDEO
            "mp3", "m4a", "wav", "ogg", "flac", "aac", "opus" -> FileCategory.AUDIO
            else -> FileCategory.OTHER
        }
    }
}
