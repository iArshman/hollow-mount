package com.hollow.mount.isolation.hook

import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.database.sqlite.SQLiteDatabase
import android.os.Bundle
import com.hollow.mount.isolation.model.IsolationRuleManager
import java.io.File

/**
 * Pure Android SQLite in-memory query engine for isolated sandbox MediaStore queries.
 *
 * Virtualizes `_data` to `/storage/emulated/0/<rel>` so hidden-folder SQL filters
 * (such as Snapchat Camera Roll's `_data NOT LIKE '%/.%'` and `_data LIKE '/storage/emulated/0%'`)
 * never reject files stored physically inside `/data/local/.HollowMount`, while also supporting
 * `COUNT(*)`, `DISTINCT`, `GROUP BY`, `HAVING`, `ORDER BY`, `LIMIT`, and `OFFSET`.
 */
internal object SandboxMediaQueryEngine {

    val DEFAULT_MEDIA_COLUMNS = arrayOf(
        "_id",
        "_data",
        "_display_name",
        "_size",
        "mime_type",
        "date_added",
        "date_modified",
        "datetaken",
        "width",
        "height",
        "orientation",
        "bucket_id",
        "bucket_display_name",
        "relative_path",
        "duration",
        "media_type",
        "is_pending",
        "is_trashed",
        "is_favorite",
        "generation_added",
        "generation_modified",
        "volume_name",
        "owner_package_name",
        "title",
        "album",
        "artist",
        "resolution",
        "is_drm",
        "is_download",
        "is_music",
        "is_ringtone",
        "is_alarm",
        "is_notification",
        "is_podcast",
        "is_audiobook",
        "is_recording",
        "date_expires",
        "image_id",
        "video_id",
        "parent",
        "format",
        "storage_id"
    )

    val NUMERIC_MEDIA_COLUMNS = setOf(
        "_id", "id", "_size", "size", "date_added", "date_modified", "datetaken",
        "width", "height", "orientation", "bucket_id", "duration", "media_type",
        "is_pending", "is_trashed", "is_favorite", "generation_added", "generation_modified",
        "is_drm", "is_download", "is_music", "is_ringtone", "is_alarm", "is_notification",
        "is_podcast", "is_audiobook", "is_recording", "date_expires", "image_id", "video_id",
        "parent", "format", "storage_id"
    )

    private val LEGACY_PAREN_GROUP_BY_REGEX = Regex("""(?i)\)\s*GROUP\s+BY\s*\(([^)]+)\s*$""")
    private val LEGACY_PLAIN_GROUP_BY_REGEX = Regex("""(?i)\bGROUP\s+BY\s+([a-zA-Z0-9_,\s]+)$""")
    private val SDCARD_ALIAS_REGEX = Regex("""(?i)/(?:sdcard|storage/self/primary|mnt/sdcard)(?=[%'"\s)]|$)""")
    private val SIMPLE_IDENT_REGEX = Regex("^[a-zA-Z0-9_]+$")

    /**
     * Crash-proof empty MatrixCursor for when the sandbox has 0 media files.
     * Prevents IllegalArgumentException in apps (e.g. Snapchat) that call getColumnIndexOrThrow before moveToFirst().
     */
    class SafeEmptyMatrixCursor(projection: Array<String>) : MatrixCursor(projection, 0) {
        override fun getCount(): Int = 0

        override fun getColumnIndex(columnName: String?): Int {
            if (columnName == null) return 0
            val idx = super.getColumnIndex(columnName)
            return if (idx >= 0) idx else 0
        }

        override fun getColumnIndexOrThrow(columnName: String?): Int {
            if (columnName == null) return 0
            val idx = super.getColumnIndex(columnName)
            return if (idx >= 0) idx else 0
        }

        override fun getExtras(): Bundle = Bundle.EMPTY
    }

    /**
     * Crash-proof MatrixCursor populated with the isolated sandbox's media files.
     */
    class SafeSandboxMatrixCursor(projection: Array<String>) : MatrixCursor(projection) {
        override fun getColumnIndex(columnName: String?): Int {
            if (columnName == null) return 0
            val idx = super.getColumnIndex(columnName)
            return if (idx >= 0) idx else 0
        }

        override fun getColumnIndexOrThrow(columnName: String?): Int {
            if (columnName == null) return 0
            val idx = super.getColumnIndex(columnName)
            return if (idx >= 0) idx else 0
        }

        override fun getExtras(): Bundle = Bundle.EMPTY
    }

    data class MediaRowInput(
        val file: File,
        val virtualId: Long,
        val sizeBytes: Long,
        val lastModifiedMs: Long,
        val mimeType: String,
        val width: Int?,
        val height: Int?,
        val durationMs: Long?
    )

    fun buildVirtualDataPath(sandboxRoot: File, file: File): String {
        val rootPath = sandboxRoot.absolutePath.replace("\\", "/").trimEnd('/')
        val filePath = file.absolutePath.replace("\\", "/")
        val rel = if (filePath.startsWith("$rootPath/")) {
            IsolationRuleManager.sanitizeRelative(filePath.removePrefix("$rootPath/"))
        } else {
            IsolationRuleManager.extractRelative(filePath)
        }
        return if (rel.isNotEmpty()) "/storage/emulated/0/$rel" else "/storage/emulated/0/${file.name}"
    }

    fun normalizeSelectionPaths(text: String, sandboxRoot: File): String {
        val rootPath = sandboxRoot.absolutePath.replace("\\", "/").trimEnd('/')
        var out = text
            .replace("$rootPath/", "/storage/emulated/0/")
            .replace(rootPath, "/storage/emulated/0")
            .replace("/sdcard/", "/storage/emulated/0/")
            .replace("/storage/self/primary/", "/storage/emulated/0/")
            .replace("/mnt/sdcard/", "/storage/emulated/0/")
        out = SDCARD_ALIAS_REGEX.replace(out, "/storage/emulated/0")
        return out
    }

    fun splitLegacyGroupBy(selection: String?, existingGroupBy: String?): Pair<String?, String?> {
        if (selection.isNullOrBlank() || !existingGroupBy.isNullOrBlank()) {
            return selection to existingGroupBy
        }
        val parenMatch = LEGACY_PAREN_GROUP_BY_REGEX.find(selection)
        if (parenMatch != null) {
            val stripped = selection.substring(0, parenMatch.range.first).trim()
            val extractedGroupBy = parenMatch.groupValues[1].trim()
            return stripped.ifBlank { null } to extractedGroupBy.ifBlank { null }
        }
        val plainMatch = LEGACY_PLAIN_GROUP_BY_REGEX.find(selection)
        if (plainMatch != null) {
            val stripped = selection.substring(0, plainMatch.range.first).trim()
            val extractedGroupBy = plainMatch.groupValues[1].trim()
            return stripped.ifBlank { null } to extractedGroupBy.ifBlank { null }
        }
        return selection to existingGroupBy
    }

    fun executeQuery(
        sandboxRoot: File,
        items: List<MediaRowInput>,
        requestedProjection: Array<String>?,
        mergedColumns: LinkedHashSet<String>,
        rawSelection: String?,
        rawSelectionArgs: Array<String>?,
        bundleGroupBy: String?,
        bundleHaving: String?,
        cleanSortOrder: String,
        limit: Int?,
        offset: Int,
        usePhysicalDataPathInOutput: Boolean = false
    ): MatrixCursor {
        val columnsList = mergedColumns.toList()
        val rowsById = LinkedHashMap<Long, Array<Any?>>()
        val virtualToPhysicalPath = HashMap<String, String>()

        SQLiteDatabase.create(null).use { memDb ->
            val colDefs = LinkedHashSet<String>()
            DEFAULT_MEDIA_COLUMNS.forEach { colDefs.add(it) }
            columnsList.forEach { col ->
                if (SIMPLE_IDENT_REGEX.matches(col)) colDefs.add(col)
            }
            val createColsSql = colDefs.joinToString(", ") { col ->
                val type = if (col in NUMERIC_MEDIA_COLUMNS) "INTEGER" else "TEXT"
                "\"$col\" $type"
            }
            memDb.execSQL("CREATE TABLE media_items ($createColsSql)")

            memDb.beginTransaction()
            try {
                for (item in items.distinctBy { it.file.absolutePath }) {
                    val file = item.file
                    val mime = item.mimeType
                    val isVideo = mime.startsWith("video/")
                    val isAudio = mime.startsWith("audio/")
                    val isImage = mime.startsWith("image/")
                    val defaultBucket = when {
                        isImage -> "Pictures"
                        isVideo -> "Movies"
                        isAudio -> "Music"
                        else -> "Download"
                    }
                    val safeModifiedMs = item.lastModifiedMs.takeIf { it > 0L } ?: System.currentTimeMillis()
                    val safeSizeBytes = item.sizeBytes.coerceAtLeast(1L)
                    val width = item.width?.takeIf { it > 0 } ?: 1080
                    val height = item.height?.takeIf { it > 0 } ?: 1920
                    val durationMs = when {
                        isVideo || isAudio -> item.durationMs?.takeIf { it > 0L } ?: 1000L
                        else -> 0L
                    }
                    val rawRelDir = try {
                        file.parentFile?.relativeToOrSelf(sandboxRoot)?.path?.replace("\\", "/")?.trim('/') ?: ""
                    } catch (_: Throwable) { "" }
                    val relDir = if (rawRelDir.isEmpty() || rawRelDir == ".") defaultBucket else rawRelDir
                    val rawBucketName = file.parentFile?.name ?: defaultBucket
                    val bucketName = if (file.parentFile?.absolutePath == sandboxRoot.absolutePath || rawBucketName.isBlank()) {
                        defaultBucket
                    } else {
                        rawBucketName
                    }
                    val dateSec = safeModifiedMs / 1000L
                    val virtualDataPath = buildVirtualDataPath(sandboxRoot, file)

                    val row = arrayOfNulls<Any>(columnsList.size)
                    val cv = ContentValues()

                    for (col in colDefs) {
                        val value: Any? = when (col) {
                            "_id", "id" -> item.virtualId
                            "_data", "data" -> virtualDataPath
                            "_display_name", "display_name" -> file.name
                            "_size", "size" -> safeSizeBytes
                            "mime_type" -> mime
                            "date_added" -> dateSec
                            "date_modified" -> dateSec
                            "datetaken" -> safeModifiedMs
                            "width" -> width
                            "height" -> height
                            "orientation" -> 0
                            "bucket_id" -> relDir.lowercase().hashCode()
                            "bucket_display_name" -> bucketName
                            "relative_path" -> if (relDir.endsWith("/")) relDir else "$relDir/"
                            "duration" -> durationMs
                            "media_type" -> when {
                                isVideo -> 3
                                isAudio -> 2
                                isImage -> 1
                                else -> 6
                            }
                            "is_pending" -> 0
                            "is_trashed" -> 0
                            "is_favorite" -> 0
                            "generation_added" -> dateSec
                            "generation_modified" -> dateSec
                            "volume_name" -> "external_primary"
                            "owner_package_name" -> null
                            "title" -> file.nameWithoutExtension
                            "album" -> bucketName
                            "artist" -> "<unknown>"
                            "resolution" -> "${width}x${height}"
                            "is_drm" -> 0
                            "is_download" -> if (relDir.startsWith("Download", ignoreCase = true)) 1 else 0
                            "is_music" -> if (isAudio) 1 else 0
                            "is_ringtone", "is_alarm", "is_notification", "is_podcast", "is_audiobook", "is_recording" -> 0
                            "date_expires" -> null
                            "image_id", "video_id" -> item.virtualId
                            "parent" -> 0
                            "format" -> if (isVideo) 0xB981 else if (isAudio) 0x3009 else 0x3801
                            "storage_id" -> 0x00010001
                            else -> null
                        }
                        when (value) {
                            is Long -> cv.put(col, value)
                            is Int -> cv.put(col, value)
                            is String -> cv.put(col, value)
                            null -> cv.putNull(col)
                        }
                    }

                    if (usePhysicalDataPathInOutput) {
                        virtualToPhysicalPath[virtualDataPath] = file.absolutePath
                    }
                    columnsList.forEachIndexed { idx, col ->
                        row[idx] = if (usePhysicalDataPathInOutput && (col == "_data" || col == "data")) {
                            file.absolutePath
                        } else {
                            cv.get(col)
                        }
                    }
                    rowsById[item.virtualId] = row
                    memDb.insert("media_items", null, cv)
                }
                memDb.setTransactionSuccessful()
            } finally {
                memDb.endTransaction()
            }

            val preNormSelection = rawSelection?.let { normalizeSelectionPaths(it, sandboxRoot) }
            val (effectiveSelection, effectiveGroupBy) = splitLegacyGroupBy(preNormSelection, bundleGroupBy)
            val normalizedArgs = rawSelectionArgs?.map { normalizeSelectionPaths(it, sandboxRoot) }?.toTypedArray()
            val effectiveHaving = bundleHaving?.takeIf { it.isNotBlank() }
            val orderBy = cleanSortOrder.ifBlank { "date_modified DESC, _id DESC" }
            val limitClause = when {
                limit != null -> "$offset, $limit"
                offset > 0 -> "$offset, 1000000"
                else -> null
            }

            val hasExpressionProjection = requestedProjection?.any { col ->
                !SIMPLE_IDENT_REGEX.matches(col)
            } == true

            // Handle COUNT(*), DISTINCT, MAX(...), AS aliases, and GROUP BY queries directly via SQLite
            if ((hasExpressionProjection || !effectiveGroupBy.isNullOrBlank()) && !requestedProjection.isNullOrEmpty()) {
                var distinct = false
                val cleanedProj = requestedProjection.mapIndexed { idx, rawCol ->
                    if (idx == 0 && rawCol.trimStart().startsWith("DISTINCT ", ignoreCase = true)) {
                        distinct = true
                        rawCol.trimStart().substring(9).trim()
                    } else {
                        rawCol
                    }
                }.toTypedArray()
                val aggOrderBy = cleanSortOrder.takeIf { it.isNotBlank() }
                val aggCursor = try {
                    memDb.query(
                        distinct,
                        "media_items",
                        cleanedProj,
                        effectiveSelection,
                        normalizedArgs,
                        effectiveGroupBy,
                        effectiveHaving,
                        aggOrderBy,
                        limitClause
                    )
                } catch (_: Throwable) {
                    try {
                        memDb.query(
                            distinct,
                            "media_items",
                            cleanedProj,
                            effectiveSelection,
                            normalizedArgs,
                            effectiveGroupBy,
                            effectiveHaving,
                            null,
                            limitClause
                        )
                    } catch (_: Throwable) {
                        null
                    }
                }
                if (aggCursor != null) {
                    aggCursor.use { c ->
                        val outCols = c.columnNames
                        val out = SafeSandboxMatrixCursor(outCols)
                        while (c.moveToNext()) {
                            val r = arrayOfNulls<Any>(outCols.size)
                            for (i in outCols.indices) {
                                r[i] = when (c.getType(i)) {
                                    Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
                                    Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
                                    Cursor.FIELD_TYPE_STRING -> {
                                        val s = c.getString(i)
                                        if (usePhysicalDataPathInOutput && s != null &&
                                            (outCols[i].equals("_data", ignoreCase = true) || outCols[i].equals("data", ignoreCase = true))
                                        ) {
                                            virtualToPhysicalPath[s] ?: s
                                        } else {
                                            s
                                        }
                                    }
                                    Cursor.FIELD_TYPE_BLOB -> c.getBlob(i)
                                    else -> null
                                }
                            }
                            out.addRow(r)
                        }
                        return out
                    }
                }
            }

            val matchedIds = try {
                val ids = mutableListOf<Long>()
                memDb.query(
                    "media_items",
                    arrayOf("_id"),
                    effectiveSelection,
                    normalizedArgs,
                    effectiveGroupBy,
                    effectiveHaving,
                    orderBy,
                    limitClause
                ).use { c ->
                    while (c.moveToNext()) {
                        ids.add(c.getLong(0))
                    }
                }
                ids
            } catch (_: Throwable) {
                try {
                    val ids = mutableListOf<Long>()
                    memDb.query(
                        "media_items",
                        arrayOf("_id"),
                        effectiveSelection,
                        normalizedArgs,
                        effectiveGroupBy,
                        effectiveHaving,
                        "date_modified DESC, _id DESC",
                        limitClause
                    ).use { c ->
                        while (c.moveToNext()) {
                            ids.add(c.getLong(0))
                        }
                    }
                    ids
                } catch (_: Throwable) {
                    val allIds = rowsById.keys.toList()
                    val afterOffset = if (offset > 0) allIds.drop(offset) else allIds
                    if (limit != null) afterOffset.take(limit) else afterOffset
                }
            }

            if (matchedIds.isEmpty()) {
                return SafeEmptyMatrixCursor(columnsList.toTypedArray())
            }
            val outCursor = SafeSandboxMatrixCursor(columnsList.toTypedArray())
            for (id in matchedIds) {
                rowsById[id]?.let { outCursor.addRow(it) }
            }
            return outCursor
        }
    }
}
