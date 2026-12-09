package com.hollow.mount.isolation.feature.files

import android.content.Context
import android.os.Environment
import com.hollow.mount.isolation.model.IsolationRuleManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

data class HollowTrashItem(
    val id: String,
    val batchId: String,
    val name: String,
    val originalPath: String,
    val trashPath: String,
    val sizeBytes: Long,
    val isDirectory: Boolean,
    val deletedAt: Long
) {
    fun daysRemaining(now: Long = System.currentTimeMillis()): Int {
        val elapsed = (now - deletedAt).coerceAtLeast(0L)
        val leftMs = (HollowTrashManager.RETENTION_MS - elapsed).coerceAtLeast(0L)
        return ((leftMs + TimeUnit.DAYS.toMillis(1) - 1) / TimeUnit.DAYS.toMillis(1)).toInt()
    }
}

/**
 * Privacy-preserving 30-day Recycle Bin modeled on Findex's TrashRepository:
 * - Files deleted from Hollow Drive stay inside Hollow Drive's `.HollowTrash` (never leaking out of the encrypted vault).
 * - Files deleted from Phone Storage go into `/storage/emulated/0/.HollowTrash` (with app-internal fallback).
 * - Uses instant same-volume `renameTo()` first, falling back to copy+delete across volumes.
 * - Supports instant batch Undo, individual/bulk Restore, Delete Forever, and automatic 30-day expiration purge.
 */
object HollowTrashManager {

    const val TRASH_DIR_NAME = ".HollowTrash"
    val RETENTION_MS: Long = TimeUnit.DAYS.toMillis(30)

    private const val INDEX_FILE_NAME = "hollow_trash_index.json"
    private val lock = Any()

    private val _items = MutableStateFlow<List<HollowTrashItem>>(emptyList())
    val items: StateFlow<List<HollowTrashItem>> = _items.asStateFlow()

    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        if (appContext == null) {
            appContext = context.applicationContext
        }
        reloadFromDisk()
    }

    private fun indexFile(context: Context): File = File(context.filesDir, INDEX_FILE_NAME)

    private fun resolveTrashDirFor(context: Context, source: File): File {
        val abs = source.absolutePath
        val vaultRoot = FileManagerViewModel.resolveHollowDriveRoot(context)
        val sepBase = File(IsolationRuleManager.SEPARATE_DRIVES_BASE_PATH)
        return when {
            IsolationRuleManager.isVaultPath(abs) -> {
                if (abs.startsWith(sepBase.absolutePath)) {
                    File(sepBase, TRASH_DIR_NAME).also { IsolationRuleManager.mkdirsInVault(it) }
                } else {
                    File(vaultRoot, TRASH_DIR_NAME).also { IsolationRuleManager.mkdirsInVault(it) }
                }
            }
            else -> {
                val ext = Environment.getExternalStorageDirectory()
                if (ext != null && ext.exists() && ext.canWrite()) {
                    File(ext, TRASH_DIR_NAME).apply { mkdirs() }
                } else {
                    File(context.filesDir, TRASH_DIR_NAME).apply { mkdirs() }
                }
            }
        }
    }

    fun reloadFromDisk() {
        val ctx = appContext ?: return
        synchronized(lock) {
            val file = indexFile(ctx)
            if (!file.exists()) {
                _items.value = emptyList()
                return
            }
            val loaded = mutableListOf<HollowTrashItem>()
            var parseFailed = false
            try {
                val arr = JSONArray(file.readText())
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val trashPath = obj.optString("trashPath")
                    if (trashPath.isBlank()) continue
                    val tf = File(trashPath)
                    // Keep entries when vault is temporarily locked so we don't drop encrypted trash records
                    val keepRecord = tf.exists() || (
                        IsolationRuleManager.isVaultPath(trashPath) &&
                            com.hollow.mount.isolation.mount.EncryptedVaultManager.isEncryptedContainerLocked()
                        )
                    if (!keepRecord) continue
                    loaded += HollowTrashItem(
                        id = obj.optString("id", UUID.randomUUID().toString()),
                        batchId = obj.optString("batchId", ""),
                        name = obj.optString("name", tf.name),
                        originalPath = obj.optString("originalPath", ""),
                        trashPath = trashPath,
                        sizeBytes = obj.optLong("sizeBytes", 0L),
                        isDirectory = obj.optBoolean("isDirectory", false),
                        deletedAt = obj.optLong("deletedAt", System.currentTimeMillis())
                    )
                }
            } catch (_: Throwable) {
                parseFailed = true
            }
            if (!parseFailed) {
                loaded.sortByDescending { it.deletedAt }
                _items.value = loaded
                saveLocked(ctx, loaded)
            }
        }
    }

    private fun saveLocked(context: Context, list: List<HollowTrashItem>) {
        try {
            val arr = JSONArray()
            for (item in list) {
                arr.put(
                    JSONObject().apply {
                        put("id", item.id)
                        put("batchId", item.batchId)
                        put("name", item.name)
                        put("originalPath", item.originalPath)
                        put("trashPath", item.trashPath)
                        put("sizeBytes", item.sizeBytes)
                        put("isDirectory", item.isDirectory)
                        put("deletedAt", item.deletedAt)
                    }
                )
            }
            val target = indexFile(context)
            val tmp = File(context.filesDir, "$INDEX_FILE_NAME.tmp")
            tmp.writeText(arr.toString())
            if (!tmp.renameTo(target)) {
                target.writeText(arr.toString())
                tmp.delete()
            }
        } catch (_: Throwable) {
        }
    }

    /** Moves a single file/folder into `.HollowTrash` and records it under [batchId]. */
    fun trashSingleBlocking(context: Context, source: File, batchId: String): HollowTrashItem? {
        init(context)
        if (!source.exists()) return null
        val trashDir = resolveTrashDirFor(context, source)
        if (IsolationRuleManager.isVaultPath(trashDir.absolutePath)) {
            IsolationRuleManager.makeWorldAccessibleInVault(trashDir)
        }
        val id = UUID.randomUUID().toString()
        val safeName = source.name.replace('/', '_')
        val dest = File(trashDir, "${id.take(12)}_$safeName")
        val sizeBytes = calculateSize(source)
        val isDir = source.isDirectory

        val moved = source.renameTo(dest) || run {
            try {
                if (isDir) {
                    source.copyRecursively(dest, overwrite = false)
                } else {
                    source.copyTo(dest, overwrite = false)
                }
                source.deleteRecursively()
                dest.exists()
            } catch (_: Throwable) {
                dest.deleteRecursively()
                false
            }
        }
        if (!moved) return null

        val entry = HollowTrashItem(
            id = id,
            batchId = batchId,
            name = source.name,
            originalPath = source.absolutePath,
            trashPath = dest.absolutePath,
            sizeBytes = sizeBytes,
            isDirectory = isDir,
            deletedAt = System.currentTimeMillis()
        )
        synchronized(lock) {
            val next = listOf(entry) + _items.value.filterNot { it.id == entry.id }
            _items.value = next
            saveLocked(context, next)
        }
        FileThumbnailEngine.invalidate(source.absolutePath)
        return entry
    }

    /** Restores a trashed entry back to its original path (unique name on clash). */
    fun restoreSingleBlocking(context: Context, id: String): File? {
        init(context)
        val item = _items.value.firstOrNull { it.id == id } ?: return null
        val src = File(item.trashPath)
        if (!src.exists()) {
            removeRecord(context, id)
            return null
        }
        val origFile = File(item.originalPath.ifBlank { File(FileManagerViewModel.resolveHollowDriveRoot(context), item.name).absolutePath })
        val parent = origFile.parentFile ?: FileManagerViewModel.resolveHollowDriveRoot(context)
        if (!parent.exists()) {
            if (IsolationRuleManager.isVaultPath(parent.absolutePath)) {
                IsolationRuleManager.mkdirsInVault(parent)
            } else {
                parent.mkdirs()
            }
        }

        val dest = uniqueTarget(parent, origFile.name)
        val moved = src.renameTo(dest) || run {
            try {
                if (src.isDirectory) {
                    src.copyRecursively(dest, overwrite = false)
                } else {
                    src.copyTo(dest, overwrite = false)
                }
                src.deleteRecursively()
                dest.exists()
            } catch (_: Throwable) {
                dest.deleteRecursively()
                false
            }
        }
        if (!moved) return null

        if (IsolationRuleManager.isVaultPath(dest.absolutePath)) {
            IsolationRuleManager.makeWorldAccessibleInVault(dest)
        }
        removeRecord(context, id)
        return dest
    }

    fun deleteForeverSingleBlocking(context: Context, id: String): Boolean {
        init(context)
        val item = _items.value.firstOrNull { it.id == id } ?: return false
        val file = File(item.trashPath)
        val ok = !file.exists() || file.deleteRecursively()
        if (ok) removeRecord(context, id)
        return ok
    }

    fun idsForBatch(batchId: String): List<String> =
        _items.value.filter { it.batchId == batchId }.map { it.id }

    suspend fun purgeExpired(context: Context): Int = withContext(Dispatchers.IO) {
        init(context)
        val cutoff = System.currentTimeMillis() - RETENTION_MS
        val expired = _items.value.filter { it.deletedAt < cutoff }
        var count = 0
        for (item in expired) {
            if (deleteForeverSingleBlocking(context, item.id)) count++
        }
        count
    }

    private fun removeRecord(context: Context, id: String) {
        synchronized(lock) {
            val next = _items.value.filterNot { it.id == id }
            _items.value = next
            saveLocked(context, next)
        }
    }

    private fun calculateSize(file: File): Long {
        if (file.isFile) return file.length()
        var total = 0L
        try {
            file.walkTopDown().maxDepth(8).forEach { f ->
                if (f.isFile) total += f.length()
            }
        } catch (_: Throwable) {
        }
        return total
    }

    private fun uniqueTarget(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (candidate.exists()) {
            candidate = File(dir, "$base ($i)$ext")
            i++
        }
        return candidate
    }
}
