package com.hollow.mount.isolation.feature.files

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.media.ThumbnailUtils
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.LruCache
import android.util.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Collections

/**
 * High-performance 2-tier thumbnail engine modeled on Findex's Thumbnails pipeline:
 * - Parallelism capped at 3 concurrent decoders so fast scrolling stays 60/120fps smooth.
 * - Memory LruCache + persistent WebP disk cache keyed by (path, lastModified, maxSidePx).
 * - Negative/missing-thumb cache so audio files without album art or unreadable files aren't re-decoded.
 * - Supports Images (with EXIF rotation), Videos, PDF first-page, Audio album art, and APK icons.
 */
@OptIn(ExperimentalCoroutinesApi::class)
object FileThumbnailEngine {

    private const val DISK_CACHE_DIR = "hollow_thumbs_v2"
    private const val MAX_DISK_CACHE_BYTES = 32L * 1024L * 1024L

    private val thumbDispatcher = Dispatchers.IO.limitedParallelism(3)

    private val memoryCache = object : LruCache<String, Bitmap>(160) {}

    private val missingThumbKeys: MutableSet<String> = Collections.synchronizedSet(
        Collections.newSetFromMap(
            object : LinkedHashMap<String, Boolean>(512, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean =
                    size > 2048
            }
        )
    )

    @Volatile
    private var trimCounter = 0

    fun shouldLoadThumbnail(entry: FileEntryItem): Boolean {
        if (entry.isDirectory) return false
        return when (entry.category) {
            FileCategory.IMAGE,
            FileCategory.VIDEO,
            FileCategory.AUDIO,
            FileCategory.APK -> true
            FileCategory.PDF_OR_DOC -> entry.extension == "pdf"
            else -> false
        }
    }

    fun peekMemory(entry: FileEntryItem, maxSidePx: Int): Bitmap? {
        val key = buildKey(entry.path, entry.lastModified, maxSidePx)
        return memoryCache.get(key)
    }

    suspend fun load(context: Context, entry: FileEntryItem, maxSidePx: Int = 192): Bitmap? {
        if (!shouldLoadThumbnail(entry)) return null
        val key = buildKey(entry.path, entry.lastModified, maxSidePx)

        memoryCache.get(key)?.let { return it }
        if (key in missingThumbKeys) return null

        return withContext(thumbDispatcher) {
            memoryCache.get(key)?.let { return@withContext it }
            if (key in missingThumbKeys) return@withContext null

            val diskFile = diskFileFor(context, key)
            if (diskFile.isFile && diskFile.length() > 0L) {
                val cached = try {
                    BitmapFactory.decodeFile(diskFile.absolutePath)
                } catch (_: Throwable) {
                    null
                }
                if (cached != null) {
                    diskFile.setLastModified(System.currentTimeMillis())
                    memoryCache.put(key, cached)
                    return@withContext cached
                } else {
                    try { diskFile.delete() } catch (_: Throwable) {}
                }
            }

            val file = File(entry.path)
            if (!file.exists() || !file.canRead()) {
                missingThumbKeys.add(key)
                return@withContext null
            }

            val decoded = decodeFresh(context, file, entry, maxSidePx)
            if (decoded == null) {
                missingThumbKeys.add(key)
                return@withContext null
            }

            memoryCache.put(key, decoded)
            persistToDisk(context, diskFile, decoded)
            decoded
        }
    }

    fun invalidate(path: String) {
        missingThumbKeys.removeAll { it.startsWith("$path|") }
        // Evict matching memory entries conservatively
        val snapshot = memoryCache.snapshot()
        for (k in snapshot.keys) {
            if (k.startsWith("$path|")) {
                memoryCache.remove(k)
            }
        }
    }

    private fun decodeFresh(
        context: Context,
        file: File,
        entry: FileEntryItem,
        maxSidePx: Int
    ): Bitmap? {
        return try {
            when (entry.category) {
                FileCategory.IMAGE -> decodeImageThumb(file, maxSidePx)
                FileCategory.VIDEO -> decodeVideoThumb(file, maxSidePx)
                FileCategory.AUDIO -> decodeAudioCoverArt(file, maxSidePx)
                FileCategory.APK -> decodeApkIcon(context, file, maxSidePx)
                FileCategory.PDF_OR_DOC -> if (entry.extension == "pdf") decodePdfFirstPage(file, maxSidePx) else null
                else -> null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun decodeImageThumb(file: File, maxSidePx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while ((bounds.outWidth / sample) > maxSidePx * 2 || (bounds.outHeight / sample) > maxSidePx * 2) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val raw = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        val rotated = applyExifOrientation(file, raw)
        return scaleDownIfNeeded(rotated, maxSidePx)
    }

    private fun applyExifOrientation(file: File, bitmap: Bitmap): Bitmap {
        val orientation = try {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        } catch (_: Throwable) {
            ExifInterface.ORIENTATION_NORMAL
        }
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            else -> return bitmap
        }
        return try {
            val out = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (out !== bitmap) bitmap.recycle()
            out
        } catch (_: Throwable) {
            bitmap
        }
    }

    private fun decodeVideoThumb(file: File, maxSidePx: Int): Bitmap? {
        val modern = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                ThumbnailUtils.createVideoThumbnail(file, Size(maxSidePx, maxSidePx), null)
            } catch (_: Throwable) {
                null
            }
        } else {
            null
        }
        if (modern != null) return scaleDownIfNeeded(modern, maxSidePx)

        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val frame = retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime()
            frame?.let { scaleDownIfNeeded(it, maxSidePx) }
        } catch (_: Throwable) {
            null
        } finally {
            try { retriever.release() } catch (_: Throwable) {}
        }
    }

    private fun decodeAudioCoverArt(file: File, maxSidePx: Int): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val art = retriever.embeddedPicture ?: return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(art, 0, art.size, bounds)
            var sample = 1
            while ((bounds.outWidth / sample) > maxSidePx * 2 || (bounds.outHeight / sample) > maxSidePx * 2) {
                sample *= 2
            }
            val decoded = BitmapFactory.decodeByteArray(
                art,
                0,
                art.size,
                BitmapFactory.Options().apply { inSampleSize = sample }
            )
            decoded?.let { scaleDownIfNeeded(it, maxSidePx) }
        } catch (_: Throwable) {
            null
        } finally {
            try { retriever.release() } catch (_: Throwable) {}
        }
    }

    private fun decodePdfFirstPage(file: File, maxSidePx: Int): Bitmap? {
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                if (renderer.pageCount <= 0) return null
                renderer.openPage(0).use { page ->
                    val ratio = page.width.toFloat().coerceAtLeast(1f) / page.height.toFloat().coerceAtLeast(1f)
                    val targetW: Int
                    val targetH: Int
                    if (ratio >= 1f) {
                        targetW = maxSidePx
                        targetH = (maxSidePx / ratio).toInt().coerceAtLeast(1)
                    } else {
                        targetH = maxSidePx
                        targetW = (maxSidePx * ratio).toInt().coerceAtLeast(1)
                    }
                    val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(bmp)
                    canvas.drawColor(Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bmp
                }
            }
        }
    }

    private fun decodeApkIcon(context: Context, file: File, maxSidePx: Int): Bitmap? {
        val pm = context.packageManager
        val pkgInfo = pm.getPackageArchiveInfo(file.absolutePath, 0)
        val appInfo = pkgInfo?.applicationInfo ?: return null
        appInfo.sourceDir = file.absolutePath
        appInfo.publicSourceDir = file.absolutePath
        val drawable = appInfo.loadIcon(pm) ?: return null
        val size = maxSidePx.coerceIn(96, 192)

        if (drawable is BitmapDrawable && drawable.bitmap != null && !drawable.bitmap.isRecycled) {
            return scaleDownIfNeeded(drawable.bitmap, size)
        }

        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && drawable is AdaptiveIconDrawable) {
            val inset = size / 4
            drawable.background?.let { bg ->
                bg.setBounds(-inset, -inset, size + inset, size + inset)
                bg.draw(canvas)
            }
            drawable.foreground?.let { fg ->
                fg.setBounds(-inset, -inset, size + inset, size + inset)
                fg.draw(canvas)
            }
        } else {
            drawable.setBounds(0, 0, size, size)
            drawable.draw(canvas)
        }
        return out
    }

    private fun scaleDownIfNeeded(src: Bitmap, maxSidePx: Int): Bitmap {
        val maxDim = maxOf(src.width, src.height)
        if (maxDim <= maxSidePx) return src
        val scale = maxSidePx.toFloat() / maxDim.toFloat()
        val w = (src.width * scale).toInt().coerceAtLeast(1)
        val h = (src.height * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, w, h, true)
    }

    private fun buildKey(path: String, lastModified: Long, maxSidePx: Int): String =
        "$path|$lastModified|$maxSidePx"

    private fun diskFileFor(context: Context, key: String): File {
        val dir = File(context.cacheDir, DISK_CACHE_DIR).apply { if (!exists()) mkdirs() }
        val hash = sha256Short(key)
        return File(dir, "$hash.webp")
    }

    private fun persistToDisk(context: Context, target: File, bitmap: Bitmap) {
        try {
            val tmp = File(target.parentFile, "${target.name}.tmp")
            FileOutputStream(tmp).use { out ->
                val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    @Suppress("DEPRECATION")
                    Bitmap.CompressFormat.WEBP
                }
                bitmap.compress(format, 82, out)
            }
            if (!tmp.renameTo(target)) {
                tmp.delete()
            }
            if (++trimCounter % 24 == 0) {
                trimDiskCache(context)
            }
        } catch (_: Throwable) {
        }
    }

    private fun trimDiskCache(context: Context) {
        try {
            val dir = File(context.cacheDir, DISK_CACHE_DIR)
            val files = dir.listFiles() ?: return
            var total = files.sumOf { it.length() }
            if (total <= MAX_DISK_CACHE_BYTES) return
            val sorted = files.sortedBy { it.lastModified() }
            val targetSize = (MAX_DISK_CACHE_BYTES * 0.75).toLong()
            for (f in sorted) {
                if (total <= targetSize) break
                val len = f.length()
                if (f.delete()) total -= len
            }
        } catch (_: Throwable) {
        }
    }

    private fun sha256Short(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        val sb = StringBuilder(32)
        for (i in 0 until 16) {
            sb.append(String.format("%02x", digest[i]))
        }
        return sb.toString()
    }
}
