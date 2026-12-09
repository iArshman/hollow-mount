package com.hollow.mount.isolation.feature.files

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipFile

data class ArchiveEntryItem(
    val fullPath: String,
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val compressedBytes: Long,
    val lastModified: Long
)

/**
 * Read-only in-archive browser modeled on Findex's ArchiveBrowser:
 * - Lists entries inside ZIP/APK/JAR archives without extracting the whole archive.
 * - Extracts a single tapped entry into a self-cleaning preview cache (`cacheDir/archive-preview`)
 *   with strict Zip Slip path-traversal protection.
 */
object HollowArchiveBrowser {

    private const val PREVIEW_DIR = "archive-preview"
    private const val CACHE_TTL_MS = 60L * 60L * 1000L
    private const val MAX_LIST_ENTRIES = 50_000
    private const val MAX_PREVIEW_BYTES = 128L * 1024L * 1024L // 128 MiB cap

    suspend fun listAllEntries(archivePath: String): List<ArchiveEntryItem> = withContext(Dispatchers.IO) {
        val file = File(archivePath)
        com.hollow.mount.isolation.mount.RootStorageShield.ensureFileReadableBlocking(file)
        if (!file.exists() || !file.canRead()) return@withContext emptyList()
        val items = mutableListOf<ArchiveEntryItem>()
        ZipFile(file).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements() && items.size < MAX_LIST_ENTRIES) {
                currentCoroutineContext().ensureActive()
                val e = entries.nextElement()
                val normalized = e.name.replace('\\', '/').trimStart('/').trimEnd('/')
                if (normalized.isEmpty()) continue
                items += ArchiveEntryItem(
                    fullPath = normalized,
                    name = normalized.substringAfterLast('/'),
                    isDirectory = e.isDirectory,
                    sizeBytes = e.size.coerceAtLeast(0L),
                    compressedBytes = e.compressedSize.coerceAtLeast(0L),
                    lastModified = e.time.coerceAtLeast(0L)
                )
            }
        }
        items
    }

    /** Computes direct children of [currentDir] (empty string for archive root) from a flat entry list. */
    fun childrenAt(allEntries: List<ArchiveEntryItem>, currentDir: String): List<ArchiveEntryItem> {
        val prefix = if (currentDir.isEmpty()) "" else "${currentDir.trimEnd('/')}/"
        val folders = LinkedHashMap<String, ArchiveEntryItem>()
        val files = mutableListOf<ArchiveEntryItem>()

        for (entry in allEntries) {
            if (!entry.fullPath.startsWith(prefix)) continue
            val rest = entry.fullPath.removePrefix(prefix)
            if (rest.isEmpty()) continue
            val slash = rest.indexOf('/')
            if (slash >= 0) {
                val folderName = rest.substring(0, slash)
                val folderPath = "$prefix$folderName"
                if (folderPath !in folders) {
                    folders[folderPath] = ArchiveEntryItem(
                        fullPath = folderPath,
                        name = folderName,
                        isDirectory = true,
                        sizeBytes = 0L,
                        compressedBytes = 0L,
                        lastModified = entry.lastModified
                    )
                }
            } else if (entry.isDirectory) {
                folders[entry.fullPath] = entry
            } else {
                files += entry
            }
        }
        return folders.values.sortedBy { it.name.lowercase() } + files.sortedBy { it.name.lowercase() }
    }

    suspend fun extractEntryToPreviewCache(
        context: Context,
        archivePath: String,
        entryFullPath: String
    ): File = withContext(Dispatchers.IO) {
        val previewDir = File(context.cacheDir, PREVIEW_DIR).apply { mkdirs() }
        val cutoff = System.currentTimeMillis() - CACHE_TTL_MS
        previewDir.listFiles()?.forEach { old ->
            if (old.lastModified() < cutoff) old.deleteRecursively()
        }

        val slot = File(
            previewDir,
            "${archivePath.hashCode().toUInt()}-${entryFullPath.hashCode().toUInt()}"
        ).apply { mkdirs() }

        val safeLeaf = entryFullPath.substringAfterLast('/').replace("..", "_").ifBlank { "preview.bin" }
        val target = File(slot, safeLeaf)
        val slotCanon = slot.canonicalPath.trimEnd(File.separatorChar)
        val targetCanon = target.canonicalPath.trimEnd(File.separatorChar)
        require(targetCanon == slotCanon || targetCanon.startsWith("$slotCanon${File.separator}")) {
            "Invalid archive entry path"
        }

        if (target.isFile && target.length() > 0L) {
            target.setLastModified(System.currentTimeMillis())
            return@withContext target
        }

        try {
            val archiveFile = File(archivePath)
            com.hollow.mount.isolation.mount.RootStorageShield.ensureFileReadableBlocking(archiveFile)
            ZipFile(archiveFile).use { zip ->
                val zipEntry = zip.getEntry(entryFullPath)
                    ?: zip.getEntry("/$entryFullPath")
                    ?: throw IllegalStateException("Entry not found in archive")
                zip.getInputStream(zipEntry).use { input ->
                    FileOutputStream(target).use { output ->
                        val buf = ByteArray(64 * 1024)
                        var copied = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buf)
                            if (read < 0) break
                            copied += read
                            if (copied > MAX_PREVIEW_BYTES) {
                                throw java.io.IOException("Archive preview exceeds 128 MiB safety limit")
                            }
                            output.write(buf, 0, read)
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            try { target.delete() } catch (_: Throwable) {}
            throw t
        }
        target
    }
}

enum class ImageOutputFormat(val label: String, val ext: String) {
    WEBP("WebP", "webp"),
    JPEG("JPEG", "jpg"),
    PNG("PNG", "png")
}

data class ImageCompressConfig(
    val format: ImageOutputFormat = ImageOutputFormat.WEBP,
    val quality: Int = 80,
    val maxDimensionPx: Int? = null,
    val replaceOriginal: Boolean = false
)

data class ImageCompressOutcome(
    val processed: Int,
    val savedBytes: Long,
    val outputFiles: List<File>
)

/**
 * Pure-Android batch image compressor & format converter modeled on Findex's ImageTransformer.
 * Preserves EXIF orientation, respects cancellation, and skips animated WebP/GIF safely.
 */
object HollowImageCompressor {

    suspend fun compressFiles(
        paths: List<String>,
        config: ImageCompressConfig,
        onItemProgress: (index: Int, total: Int, name: String) -> Unit
    ): ImageCompressOutcome = withContext(Dispatchers.IO) {
        var processed = 0
        var savedBytes = 0L
        val outputs = mutableListOf<File>()

        paths.forEachIndexed { index, path ->
            currentCoroutineContext().ensureActive()
            val src = File(path)
            com.hollow.mount.isolation.mount.RootStorageShield.ensureFileReadableBlocking(src)
            if (!src.isFile || !src.canRead()) return@forEachIndexed
            onItemProgress(index, paths.size, src.name)

            val ext = src.extension.lowercase()
            if (ext == "gif" || isAnimatedWebp(src)) return@forEachIndexed

            val origSize = src.length()
            if (origSize <= 0L) return@forEachIndexed
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(src.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@forEachIndexed

            val maxDim = config.maxDimensionPx
            var sample = 1
            if (maxDim != null && maxDim > 0) {
                while ((bounds.outWidth / sample) > maxDim * 2 || (bounds.outHeight / sample) > maxDim * 2) {
                    sample *= 2
                }
            }

            var bitmap = BitmapFactory.decodeFile(
                src.absolutePath,
                BitmapFactory.Options().apply { inSampleSize = sample }
            ) ?: return@forEachIndexed

            try {
                bitmap = applyExif(src, bitmap)
                if (maxDim != null && maxDim > 0) {
                    val curMax = maxOf(bitmap.width, bitmap.height)
                    if (curMax > maxDim) {
                        val scale = maxDim.toFloat() / curMax.toFloat()
                        val w = (bitmap.width * scale).toInt().coerceAtLeast(1)
                        val h = (bitmap.height * scale).toInt().coerceAtLeast(1)
                        val resized = Bitmap.createScaledBitmap(bitmap, w, h, true)
                        if (resized !== bitmap) bitmap.recycle()
                        bitmap = resized
                    }
                }

                val parent = src.parentFile ?: return@forEachIndexed
                val baseName = src.nameWithoutExtension
                val targetFile = if (config.replaceOriginal && src.extension.equals(config.format.ext, ignoreCase = true)) {
                    src
                } else if (config.replaceOriginal) {
                    File(parent, "$baseName.${config.format.ext}")
                } else {
                    uniqueOut(parent, "${baseName}_compressed", config.format.ext)
                }

                val tmp = File(parent, ".compress_${System.nanoTime()}.${config.format.ext}")
                try {
                    val compressedOk = FileOutputStream(tmp).use { out ->
                        val compressFmt = when (config.format) {
                            ImageOutputFormat.JPEG -> Bitmap.CompressFormat.JPEG
                            ImageOutputFormat.PNG -> Bitmap.CompressFormat.PNG
                            ImageOutputFormat.WEBP -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                Bitmap.CompressFormat.WEBP_LOSSY
                            } else {
                                @Suppress("DEPRECATION")
                                Bitmap.CompressFormat.WEBP
                            }
                        }
                        bitmap.compress(compressFmt, config.quality.coerceIn(20, 100), out)
                    }
                    if (!compressedOk || !tmp.isFile || tmp.length() <= 0L) {
                        tmp.delete()
                        return@forEachIndexed
                    }

                    val newSize = tmp.length()
                    val moved = if (tmp.renameTo(targetFile)) {
                        true
                    } else {
                        try {
                            tmp.copyTo(targetFile, overwrite = true)
                            tmp.delete()
                            targetFile.isFile && targetFile.length() > 0L
                        } catch (_: Throwable) {
                            false
                        }
                    }
                    if (!moved) {
                        tmp.delete()
                        return@forEachIndexed
                    }
                    if (config.replaceOriginal && src.absolutePath != targetFile.absolutePath) {
                        src.delete()
                    }

                    FileThumbnailEngine.invalidate(src.absolutePath)
                    FileThumbnailEngine.invalidate(targetFile.absolutePath)
                    savedBytes += (origSize - newSize).coerceAtLeast(0L)
                    outputs += targetFile
                    processed++
                } finally {
                    if (tmp.exists()) tmp.delete()
                }
            } finally {
                if (!bitmap.isRecycled) bitmap.recycle()
            }
        }
        ImageCompressOutcome(processed, savedBytes, outputs)
    }

    private fun isAnimatedWebp(file: File): Boolean = try {
        val buf = ByteArray(21)
        val n = file.inputStream().use { it.read(buf) }
        n >= 21 &&
            buf[0] == 'R'.code.toByte() && buf[1] == 'I'.code.toByte() &&
            buf[2] == 'F'.code.toByte() && buf[3] == 'F'.code.toByte() &&
            buf[8] == 'W'.code.toByte() && buf[9] == 'E'.code.toByte() &&
            buf[10] == 'B'.code.toByte() && buf[11] == 'P'.code.toByte() &&
            buf[12] == 'V'.code.toByte() && buf[13] == 'P'.code.toByte() &&
            buf[14] == '8'.code.toByte() && buf[15] == 'X'.code.toByte() &&
            (buf[20].toInt() and 0x02) != 0
    } catch (_: Throwable) {
        false
    }

    private fun applyExif(file: File, src: Bitmap): Bitmap {
        val orientation = try {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        } catch (_: Throwable) {
            ExifInterface.ORIENTATION_NORMAL
        }
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.preScale(1f, -1f)
            else -> return src
        }
        return try {
            val out = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
            if (out !== src) src.recycle()
            out
        } catch (_: Throwable) {
            src
        }
    }

    private fun uniqueOut(dir: File, base: String, ext: String): File {
        var f = File(dir, "$base.$ext")
        var i = 1
        while (f.exists()) {
            f = File(dir, "${base}_$i.$ext")
            i++
        }
        return f
    }
}
