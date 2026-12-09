package com.hollow.mount.isolation.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.FileProvider
import com.hollow.mount.isolation.feature.gallery.GalleryMediaItem
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import java.util.UUID

object ShareHelper {

    private const val AUTHORITY_SUFFIX = ".fileprovider"

    fun guessMimeType(filename: String): String {
        val ext = filename.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext.isEmpty()) return "*/*"
        return when (ext) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "bmp" -> "image/bmp"
            "svg" -> "image/svg+xml"
            "mp4" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "3gp" -> "video/3gpp"
            "mp3" -> "audio/mpeg"
            "ogg" -> "audio/ogg"
            "wav" -> "audio/wav"
            "m4a" -> "audio/mp4"
            "flac" -> "audio/flac"
            "pdf" -> "application/pdf"
            "txt", "log", "md" -> "text/plain"
            "json" -> "application/json"
            "zip" -> "application/zip"
            "apk" -> "application/vnd.android.package-archive"
            "csv" -> "text/csv"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
        }
    }

    private fun pruneOldSharedTemp(shareRoot: File) {
        val cutoff = System.currentTimeMillis() - 60L * 60L * 1000L
        shareRoot.listFiles()?.forEach { child ->
            if (child.lastModified() < cutoff) {
                child.deleteRecursively()
            }
        }
    }

    private fun getShareableUri(context: Context, file: File): Uri {
        com.hollow.mount.isolation.mount.RootStorageShield.ensureFileReadableBlocking(file)
        val authority = "${context.packageName}$AUTHORITY_SUFFIX"
        return try {
            FileProvider.getUriForFile(context, authority, file)
        } catch (_: IllegalArgumentException) {
            // Fallback for paths outside configured FileProvider roots: stage into an isolated UUID subdir
            val shareRoot = File(context.cacheDir, "shared_temp").apply { mkdirs() }
            pruneOldSharedTemp(shareRoot)
            val sessionDir = File(shareRoot, UUID.randomUUID().toString()).apply { mkdirs() }
            val safeName = File(file.name).name.ifBlank { "shared_file" }
            val staged = File(sessionDir, safeName)
            FileInputStream(file).use { input ->
                FileOutputStream(staged).use { output ->
                    input.copyTo(output)
                }
            }
            FileProvider.getUriForFile(context, authority, staged)
        }
    }

    fun shareFile(
        context: Context,
        file: File,
        mimeType: String? = null,
        title: String? = null
    ) {
        if (!com.hollow.mount.isolation.mount.RootStorageShield.ensureFileReadableBlocking(file) || file.isDirectory) {
            Toast.makeText(context, "Cannot share directory or missing file", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val uri = getShareableUri(context, file)
            val type = mimeType ?: guessMimeType(file.name)
            val intent = Intent(Intent.ACTION_SEND).apply {
                this.type = type
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val chooser = Intent.createChooser(intent, title ?: "Share ${file.name}").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
        } catch (e: Exception) {
            Toast.makeText(context, "Failed to share: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    fun shareMultipleFiles(
        context: Context,
        files: List<File>,
        title: String? = null
    ) {
        val validFiles = files.filter {
            com.hollow.mount.isolation.mount.RootStorageShield.ensureFileReadableBlocking(it) && !it.isDirectory
        }
        if (validFiles.isEmpty()) {
            Toast.makeText(context, "No files available to share", Toast.LENGTH_SHORT).show()
            return
        }
        if (validFiles.size == 1) {
            shareFile(context, validFiles.first(), title = title)
            return
        }
        try {
            val uris = ArrayList<Uri>()
            for (f in validFiles) {
                uris.add(getShareableUri(context, f))
            }

            // Determine broad MIME type
            val firstMime = guessMimeType(validFiles.first().name)
            val broadType = if (validFiles.all { guessMimeType(it.name).substringBefore('/') == firstMime.substringBefore('/') }) {
                "${firstMime.substringBefore('/')}/*"
            } else {
                "*/*"
            }

            val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = broadType
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val chooser = Intent.createChooser(intent, title ?: "Share ${validFiles.size} files").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
        } catch (e: Exception) {
            Toast.makeText(context, "Failed to share files: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    fun shareGalleryMediaItem(
        context: Context,
        item: GalleryMediaItem,
        title: String? = null
    ) {
        val file = item.localFile
        if (file != null && file.exists()) {
            shareFile(context, file, title = title ?: "Share ${item.name}")
            return
        }
        if (item.contentUri != null) {
            try {
                val mime = guessMimeType(item.name)
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = mime
                    putExtra(Intent.EXTRA_STREAM, item.contentUri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val chooser = Intent.createChooser(intent, title ?: "Share ${item.name}").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(chooser)
            } catch (e: Exception) {
                Toast.makeText(context, "Failed to share: ${e.message}", Toast.LENGTH_SHORT).show()
            }
            return
        }
        Toast.makeText(context, "Unable to access file stream for sharing", Toast.LENGTH_SHORT).show()
    }

    fun openFileWithSystem(context: Context, file: File) {
        if (!com.hollow.mount.isolation.mount.RootStorageShield.ensureFileReadableBlocking(file) || file.isDirectory) {
            Toast.makeText(context, "File does not exist", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val uri = getShareableUri(context, file)
            val mime = guessMimeType(file.name)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val chooser = Intent.createChooser(intent, "Open ${file.name}").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
        } catch (e: Exception) {
            Toast.makeText(context, "No compatible app found to open ${file.name}", Toast.LENGTH_SHORT).show()
        }
    }

    fun playVideo(context: Context, file: File) {
        openFileWithSystem(context, file)
    }

    fun playMediaItem(context: Context, item: GalleryMediaItem) {
        val file = item.localFile
        if (file != null && file.exists()) {
            playVideo(context, file)
            return
        }
        if (item.contentUri != null) {
            try {
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(item.contentUri, guessMimeType(item.name))
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            } catch (e: Exception) {
                Toast.makeText(context, "No video player found", Toast.LENGTH_SHORT).show()
            }
            return
        }
        Toast.makeText(context, "Unable to play media", Toast.LENGTH_SHORT).show()
    }
}
