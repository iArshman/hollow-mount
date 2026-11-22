package com.hollow.mount

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.hollow.mount.isolation.hook.SandboxMediaQueryEngine
import com.hollow.mount.isolation.model.IsolationMode
import com.hollow.mount.isolation.model.IsolationRuleManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExampleRobolectricTest {

    @Test
    fun `read string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Hollow Mount", appName)
    }

    @Test
    fun `storage isolation rules publish and persist in shared prefs`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        IsolationRuleManager.updateRule(
            packageName = "com.whatsapp",
            mode = IsolationMode.SANDBOX_REDIRECT,
            blockRootPollution = true,
            whitelistedFolders = setOf("Documents", "Download")
        )

        val prefs = IsolationRuleManager.getReadableSharedPrefs(context)
        assertTrue(prefs.getBoolean("com.whatsapp_configured", false))
        assertTrue(prefs.getBoolean("com.whatsapp_isolated", false))
        assertEquals(IsolationMode.SANDBOX_REDIRECT.name, prefs.getString("com.whatsapp_mode", ""))
    }

    @Test
    fun `snapchat camera roll media queries return hollow drive items without dot-folder rejection`() {
        val tempRoot = File(System.getProperty("java.io.tmpdir"), "hollow_snap_test_${System.nanoTime()}")
        val sandboxRoot = File(tempRoot, ".HollowMount/Hollow_Drive")
        val picFile = File(sandboxRoot, "Pictures/snap_photo.jpg")
        val vidFile = File(sandboxRoot, "Movies/snap_clip.mp4")
        picFile.parentFile?.mkdirs()
        vidFile.parentFile?.mkdirs()
        picFile.writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 16))
        vidFile.writeBytes(byteArrayOf(0, 0, 0, 24, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte()))

        try {
            val nowMs = System.currentTimeMillis()
            val items = listOf(
                SandboxMediaQueryEngine.MediaRowInput(
                    file = picFile,
                    virtualId = 100_000_001L,
                    sizeBytes = picFile.length(),
                    lastModifiedMs = nowMs,
                    mimeType = "image/jpeg",
                    width = 1080,
                    height = 1920,
                    durationMs = null
                ),
                SandboxMediaQueryEngine.MediaRowInput(
                    file = vidFile,
                    virtualId = 100_000_002L,
                    sizeBytes = vidFile.length(),
                    lastModifiedMs = nowMs - 5_000L,
                    mimeType = "video/mp4",
                    width = null,
                    height = null,
                    durationMs = null
                )
            )
            val baseCols = LinkedHashSet<String>().apply {
                addAll(SandboxMediaQueryEngine.DEFAULT_MEDIA_COLUMNS)
            }

            // 1. Snapchat Camera Roll query filtering out hidden dot-folders (`_data NOT LIKE '%/.%'`)
            //    and requiring `duration > 0` for videos and `/storage/emulated/0%` prefix
            val snapCursor = SandboxMediaQueryEngine.executeQuery(
                sandboxRoot = sandboxRoot,
                items = items,
                requestedProjection = arrayOf("_id", "_data", "media_type", "duration", "mime_type", "bucket_display_name"),
                mergedColumns = baseCols,
                rawSelection = "(media_type = 1 OR (media_type = 3 AND duration > 0)) AND _size > 0 AND _data NOT LIKE '%/.%' AND _data LIKE '/storage/emulated/0%' AND is_pending = 0 AND is_trashed = 0 AND date_expires IS NULL",
                rawSelectionArgs = null,
                bundleGroupBy = null,
                bundleHaving = null,
                cleanSortOrder = "COALESCE(datetaken, date_modified * 1000) DESC, _id DESC",
                limit = 50,
                offset = 0
            )
            snapCursor.use { c ->
                assertEquals("Snapchat Camera Roll must see both image and video from .HollowMount", 2, c.count)
                assertTrue(c.moveToFirst())
                val firstData = c.getString(c.getColumnIndex("_data"))
                assertTrue("Virtualized _data must start with /storage/emulated/0/", firstData.startsWith("/storage/emulated/0/"))
                assertFalse("Virtualized _data must never expose /.HollowMount", firstData.contains("/.HollowMount"))
            }

            // 2. Snapchat COUNT(*) aggregate query must return actual count (2), never 0/null
            val countCursor = SandboxMediaQueryEngine.executeQuery(
                sandboxRoot = sandboxRoot,
                items = items,
                requestedProjection = arrayOf("COUNT(*)"),
                mergedColumns = LinkedHashSet<String>().apply { add("COUNT(*)"); addAll(baseCols) },
                rawSelection = "(media_type = 1 OR media_type = 3) AND _data NOT LIKE '%/.%'",
                rawSelectionArgs = null,
                bundleGroupBy = null,
                bundleHaving = null,
                cleanSortOrder = "",
                limit = null,
                offset = 0
            )
            countCursor.use { c ->
                assertEquals(1, c.count)
                assertTrue(c.moveToFirst())
                assertEquals(2L, c.getLong(0))
            }

            // 3. Legacy GROUP BY bucket_id folder query (used by Camera Roll folder view)
            val groupCursor = SandboxMediaQueryEngine.executeQuery(
                sandboxRoot = sandboxRoot,
                items = items,
                requestedProjection = arrayOf("bucket_id", "bucket_display_name", "COUNT(*)"),
                mergedColumns = baseCols,
                rawSelection = "(media_type = 1 OR media_type = 3)) GROUP BY (bucket_id",
                rawSelectionArgs = null,
                bundleGroupBy = null,
                bundleHaving = null,
                cleanSortOrder = "",
                limit = null,
                offset = 0
            )
            groupCursor.use { c ->
                assertEquals(2, c.count)
            }

            // 4. WhatsApp exact vault path lookup (`WHERE _data = ?` with /data/local/.HollowMount path)
            val waCursor = SandboxMediaQueryEngine.executeQuery(
                sandboxRoot = sandboxRoot,
                items = items,
                requestedProjection = arrayOf("_id", "_data", "_display_name"),
                mergedColumns = baseCols,
                rawSelection = "_data = ?",
                rawSelectionArgs = arrayOf(picFile.absolutePath),
                bundleGroupBy = null,
                bundleHaving = null,
                cleanSortOrder = "",
                limit = null,
                offset = 0
            )
            waCursor.use { c ->
                assertEquals("WhatsApp lookup using physical vault path must still match", 1, c.count)
                assertTrue(c.moveToFirst())
                assertEquals("snap_photo.jpg", c.getString(c.getColumnIndex("_display_name")))
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `app lock pin and safe folder encryption pin are completely separate`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.clearAppLockPin(context)
        com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.clearPin(context)

        com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.setAppLockPin(context, "1111")
        assertTrue(com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.isAppLockConfigured(context))
        assertFalse(com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.isPinConfigured(context))

        com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.setPin(context, "9999")
        assertTrue(com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.isPinConfigured(context))

        // App Lock PIN ("1111") must NOT unlock Safe Folder ("9999"), and vice-versa
        assertFalse(com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.verifyAndUnlock(context, "1111"))
        assertTrue(com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.verifyAndUnlock(context, "9999"))

        assertFalse(com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.verifyAndUnlockApp(context, "9999"))
        assertTrue(com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.verifyAndUnlockApp(context, "1111"))
    }
}
