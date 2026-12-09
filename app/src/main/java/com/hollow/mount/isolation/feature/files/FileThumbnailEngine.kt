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
import com.hollow.mount.isolation.crypto.KeystoreMasterKeyProvider
import com.hollow.mount.isolation.model.IsolationRuleManager
import com.hollow.mount.isolation.mount.EncryptedVaultManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.security.Security
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

/**
 * High-performance 2-tier thumbnail engine modeled on Findex's Thumbnails pipeline:
 * - Parallelism capped at 3 concurrent decoders so fast scrolling stays 60/120fps smooth.
 * - Memory LruCache (sized in KB) + persistent WebP disk cache keyed by (path, lastModified, maxSidePx).
 * - Option B privacy hardening: thumbnails for vault paths or when Encrypted Hollow Mount is enabled
 *   are AES-256-GCM wrapped using hardware Android Keystore (`hollow_thumb_cache_v1`) before hitting disk,
 *   and caches are wiped immediately when locking the vault.
 */
@OptIn(ExperimentalCoroutinesApi::class)
object FileThumbnailEngine {

    private const val DISK_CACHE_DIR = "hollow_thumbs_v2"
    private const val THUMB_KEYSTORE_ALIAS = "hollow_thumb_cache_v1"
    private const val MAX_DISK_CACHE_BYTES = 32L * 1024L * 1024L

    private val thumbDispatcher = Dispatchers.IO.limitedParallelism(3)
    private val thumbKeyProvider by lazy { KeystoreMasterKeyProvider(THUMB_KEYSTORE_ALIAS) }

    private val memoryCache = object : LruCache<String, Bitmap>(24 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.allocationByteCount / 1024).coerceAtLeast(1)
    }

    private val missingThumbKeys: MutableSet<String> = Collections.synchronizedSet(
        Collections.newSetFromMap(
            object : LinkedHashMap<String, Boolean>(512, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean =
                    size > 2048
            }
        )
    )

    private val trimCounter = AtomicInteger(0)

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

            val encryptedDisk = shouldEncryptDiskThumb(entry)
            val diskFile = diskFileFor(context, key, encryptedDisk)
            if (diskFile.isFile && diskFile.length() > 0L) {
                val cached = readCachedThumb(diskFile, encryptedDisk)
                if (cached != null) {
                    diskFile.setLastModified(System.currentTimeMillis())
                    memoryCache.put(key, cached)
                    return@withContext cached
                } else {
                    try { diskFile.delete() } catch (_: Throwable) {}
                }
            }

            val file = File(entry.path)
            if (!com.hollow.mount.isolation.mount.RootStorageShield.ensureFileReadableBlocking(file)) {
                if (!IsolationRuleManager.isVaultPath(file.absolutePath) && file.exists()) {
                    missingThumbKeys.add(key)
                }
                return@withContext null
            }

            val decoded = decodeFresh(context, file, entry, maxSidePx)
            if (decoded == null) {
                missingThumbKeys.add(key)
                return@withContext null
            }

            memoryCache.put(key, decoded)
            persistToDisk(context, diskFile, decoded, encryptedDisk)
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

    fun clearAllCaches(context: Context) {
        memoryCache.evictAll()
        missingThumbKeys.clear()
        try {
            File(context.cacheDir, DISK_CACHE_DIR).deleteRecursively()
            File(context.cacheDir, "gallery").deleteRecursively()
        } catch (_: Throwable) {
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

    private fun shouldEncryptDiskThumb(entry: FileEntryItem): Boolean =
        EncryptedVaultManager.isEncryptedContainerEnabled() ||
            entry.category == FileCategory.ENCRYPTED_VAULT ||
            IsolationRuleManager.isVaultPath(entry.path)

    private fun isHardwareKeystoreAvailable(): Boolean =
        Security.getProvider("AndroidKeyStore") != null

    private fun diskFileFor(context: Context, key: String, encrypted: Boolean): File {
        val dir = File(context.cacheDir, DISK_CACHE_DIR).apply { if (!exists()) mkdirs() }
        val hash = sha256Short(key)
        return File(dir, if (encrypted) "$hash.wenc" else "$hash.webp")
    }

    private fun readCachedThumb(diskFile: File, encrypted: Boolean): Bitmap? {
        return try {
            if (!encrypted) {
                BitmapFactory.decodeFile(diskFile.absolutePath)
            } else {
                if (!isHardwareKeystoreAvailable()) return null
                val wrapped = diskFile.readBytes()
                val plainWebp = thumbKeyProvider.unwrap(wrapped)
                try {
                    BitmapFactory.decodeByteArray(plainWebp, 0, plainWebp.size)
                } finally {
                    plainWebp.fill(0)
                }
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun persistToDisk(context: Context, target: File, bitmap: Bitmap, encrypted: Boolean) {
        try {
            if (encrypted && !isHardwareKeystoreAvailable()) {
                return
            }
            val webpBuf = ByteArrayOutputStream()
            val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
            if (!bitmap.compress(format, 82, webpBuf)) return
            val plainBytes = webpBuf.toByteArray()
            val outBytes = if (encrypted) {
                try {
                    thumbKeyProvider.wrap(plainBytes)
                } finally {
                    plainBytes.fill(0)
                }
            } else {
                plainBytes
            }

            val tmp = File(target.parentFile, "${target.name}.tmp")
            FileOutputStream(tmp).use { it.write(outBytes) }
            if (!tmp.renameTo(target)) {
                tmp.delete()
            } else if (encrypted) {
                // Remove any legacy unencrypted .webp twin for the same hash
                val legacyPlain = File(target.parentFile, target.name.removeSuffix(".wenc") + ".webp")
                if (legacyPlain.exists()) legacyPlain.delete()
            }
            if (trimCounter.incrementAndGet() % 24 == 0) {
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
