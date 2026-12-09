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

    @Test
    fun `pin rejects fewer than 4 chars and triggers cooldown after 5 wrong attempts`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.clearPin(context)

        var threwOnShortPin = false
        try {
            com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.setPin(context, "123")
        } catch (_: IllegalArgumentException) {
            threwOnShortPin = true
        }
        assertTrue("PIN shorter than 4 characters must throw IllegalArgumentException", threwOnShortPin)

        com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.setPin(context, "2468")
        assertEquals(0L, com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.getRemainingCooldownSeconds(context, isAppLock = false))

        repeat(5) {
            assertFalse(com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.verifyAndUnlock(context, "0000"))
        }

        val cooldownSec = com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.getRemainingCooldownSeconds(context, isAppLock = false)
        assertTrue("Cooldown must activate after 5 failed attempts", cooldownSec > 0L)
        assertFalse(
            "Even the valid PIN must be blocked during active lockout",
            com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.verifyAndUnlock(context, "2468")
        )
    }

    @Test
    fun `trash manager preserves corrupt index file instead of wiping it`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val indexFile = File(context.filesDir, "hollow_trash_index.json")
        val corruptJson = "{not_valid_json_array"
        indexFile.writeText(corruptJson)

        try {
            com.hollow.mount.isolation.feature.files.HollowTrashManager.init(context)
            com.hollow.mount.isolation.feature.files.HollowTrashManager.reloadFromDisk()

            assertTrue("Corrupt index file must remain intact on disk", indexFile.exists())
            assertEquals("Corrupt index content must not be overwritten", corruptJson, indexFile.readText())
            assertTrue("Loaded items should be empty while index is corrupt", com.hollow.mount.isolation.feature.files.HollowTrashManager.items.value.isEmpty())
        } finally {
            indexFile.delete()
        }
    }

    @Test
    fun `zip slip extraction via FileOperationExecutor ignores traversal and preserves valid files`() = kotlinx.coroutines.runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val baseDir = File(context.cacheDir, "zip_exec_test_${System.nanoTime()}").apply { mkdirs() }
        try {
            val zipFile = File(baseDir, "test.zip")
            val outDir = File(baseDir, "target").apply { mkdirs() }
            val evilTarget = File(baseDir, "target_sibling/evil.txt")

            java.util.zip.ZipOutputStream(zipFile.outputStream()).use { zos ->
                zos.putNextEntry(java.util.zip.ZipEntry("../target_sibling/evil.txt"))
                zos.write("bad".toByteArray())
                zos.closeEntry()

                zos.putNextEntry(java.util.zip.ZipEntry("nested/good.txt"))
                zos.write("good".toByteArray())
                zos.closeEntry()
            }

            val result = com.hollow.mount.isolation.feature.files.FileOperationExecutor.execute(
                context = context,
                task = com.hollow.mount.isolation.feature.files.FileOpTask.ExtractZip(
                    zipPath = zipFile.absolutePath,
                    destinationDir = outDir.absolutePath
                ),
                onProgress = {}
            )

            assertTrue(result.succeeded)
            assertFalse("Sibling prefix Zip-Slip target must not be created", evilTarget.exists())
            assertEquals("good", File(outDir, "nested/good.txt").readText())
        } finally {
            baseDir.deleteRecursively()
        }
    }

    @Test
    fun `image compressor preserves skipped originals and leaves no temp files on replace`() = kotlinx.coroutines.runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dir = File(context.cacheDir, "img_compress_test_${System.nanoTime()}").apply { mkdirs() }
        try {
            // 1. Empty 0-byte file must be skipped safely without deletion
            val emptyJpg = File(dir, "empty.jpg").apply { writeBytes(ByteArray(0)) }
            val skipOutcome = com.hollow.mount.isolation.feature.files.HollowImageCompressor.compressFiles(
                paths = listOf(emptyJpg.absolutePath),
                config = com.hollow.mount.isolation.feature.files.ImageCompressConfig(
                    format = com.hollow.mount.isolation.feature.files.ImageOutputFormat.WEBP,
                    quality = 80,
                    replaceOriginal = true
                ),
                onItemProgress = { _, _, _ -> }
            )
            assertEquals(0, skipOutcome.processed)
            assertTrue("Empty file must not be deleted on skipped compression", emptyJpg.exists())

            // 2. Animated WebP must be skipped without deletion even with replaceOriginal = true
            val animWebp = File(dir, "anim.webp").apply {
                val hdr = ByteArray(21)
                "RIFF".toByteArray().copyInto(hdr, 0)
                "WEBP".toByteArray().copyInto(hdr, 8)
                "VP8X".toByteArray().copyInto(hdr, 12)
                hdr[20] = 0x02
                writeBytes(hdr)
            }
            val animOutcome = com.hollow.mount.isolation.feature.files.HollowImageCompressor.compressFiles(
                paths = listOf(animWebp.absolutePath),
                config = com.hollow.mount.isolation.feature.files.ImageCompressConfig(
                    format = com.hollow.mount.isolation.feature.files.ImageOutputFormat.JPEG,
                    quality = 80,
                    replaceOriginal = true
                ),
                onItemProgress = { _, _, _ -> }
            )
            assertEquals(0, animOutcome.processed)
            assertTrue("Animated WebP must remain intact", animWebp.exists())

            // 3. Valid bitmap with replaceOriginal = true produces converted file & removes temp files
            val validPng = File(dir, "sample.png")
            val bmp = android.graphics.Bitmap.createBitmap(32, 32, android.graphics.Bitmap.Config.ARGB_8888)
            validPng.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()

            val okOutcome = com.hollow.mount.isolation.feature.files.HollowImageCompressor.compressFiles(
                paths = listOf(validPng.absolutePath),
                config = com.hollow.mount.isolation.feature.files.ImageCompressConfig(
                    format = com.hollow.mount.isolation.feature.files.ImageOutputFormat.WEBP,
                    quality = 80,
                    replaceOriginal = true
                ),
                onItemProgress = { _, _, _ -> }
            )
            assertEquals(1, okOutcome.processed)
            assertFalse("Original PNG should be replaced by new WebP", validPng.exists())
            assertTrue("Converted WebP output must exist", File(dir, "sample.webp").exists())
            assertTrue(
                "Temporary .compress_* files must be cleaned up",
                dir.listFiles()?.none { it.name.startsWith(".compress_") } == true
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `lsposed status detection is strictly inactive without real hook and active when hook callback fires`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        com.hollow.mount.isolation.hook.IsoVaultHookBridge.resetHookStateForTests()
        com.hollow.mount.isolation.provider.IsoVaultConfigProvider.resetRemoteHookActivityForTests()

        try {
            // Without LSPosed loaded, both XSharedPrefs check and FrameworkStatus MUST report inactive
            assertFalse(
                "isXSharedPrefsHooked must never report fake active under Robolectric",
                IsolationRuleManager.isXSharedPrefsHooked(context)
            )
            val inactiveStatus = com.hollow.mount.isolation.hook.IsoVaultHookBridge.checkStatus(context)
            assertFalse(
                "IsoVaultHookBridge must report inactive when LSPosed has not hooked the process",
                inactiveStatus.isHookActive
            )
            assertEquals(0, inactiveStatus.hookVersion)
            assertTrue(
                "Inactive summary must clearly indicate Inactive",
                inactiveStatus.summary.startsWith("Inactive")
            )

            // When StorageIsolationHook invokes onXposedModuleLoaded, status must turn active
            val now = System.currentTimeMillis()
            com.hollow.mount.isolation.hook.IsoVaultHookBridge.onXposedModuleLoaded(
                com.hollow.mount.isolation.hook.IsoVaultHookBridge.HOOK_SPEC_VERSION,
                now
            )
            val activeStatus = com.hollow.mount.isolation.hook.IsoVaultHookBridge.checkStatus(context)
            assertTrue("Status must be active once real hook callback fired", activeStatus.isHookActive)
            assertEquals(com.hollow.mount.isolation.hook.IsoVaultHookBridge.HOOK_SPEC_VERSION, activeStatus.hookVersion)
            assertEquals(now, activeStatus.lastHeartbeatMs)
            assertTrue(activeStatus.summary.startsWith("Active"))
        } finally {
            com.hollow.mount.isolation.hook.IsoVaultHookBridge.resetHookStateForTests()
            com.hollow.mount.isolation.provider.IsoVaultConfigProvider.resetRemoteHookActivityForTests()
        }
    }

    @Test
    fun `portal folder settings sanitize unsafe paths and control gallery nomedia policy`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = com.hollow.mount.isolation.model.SettingsStore

        // Default and traversal / protected Android folder rejections
        assertEquals(store.DEFAULT_PORTAL_REL_PATH, store.sanitizePortalRelativePath(""))
        assertEquals(store.DEFAULT_PORTAL_REL_PATH, store.sanitizePortalRelativePath("   "))
        assertEquals(store.DEFAULT_PORTAL_REL_PATH, store.sanitizePortalRelativePath("../.."))
        assertEquals(store.DEFAULT_PORTAL_REL_PATH, store.sanitizePortalRelativePath("Android/data/com.foo"))
        assertEquals(store.DEFAULT_PORTAL_REL_PATH, store.sanitizePortalRelativePath(".thumbnails"))
        assertEquals(store.DEFAULT_PORTAL_REL_PATH, store.sanitizePortalRelativePath("lost+found"))

        // Valid relative paths normalized cleanly
        assertEquals("Hollow_Portal", store.sanitizePortalRelativePath("/Hollow_Portal/"))
        assertEquals("Download/Hollow_Portal", store.sanitizePortalRelativePath("\\Download\\../Download/Hollow_Portal\\"))

        // Gallery .nomedia policy: Portal hides from system Gallery unless Portal is enabled AND portalHideFromGallery == false
        val base = store.load(context)
        store.save(
            context,
            base.copy(
                portalFolderEnabled = false,
                portalFolderRelativePath = "Download/HollowVault",
                portalHideFromGallery = false
            )
        )
        assertTrue(
            "When Portal is disabled, Portal .nomedia must stay hidden from Gallery",
            store.shouldHidePortalFromGallery(context)
        )

        store.save(
            context,
            base.copy(
                portalFolderEnabled = true,
                portalFolderRelativePath = "Download/HollowVault",
                portalHideFromGallery = true
            )
        )
        val reloadedHidden = store.load(context)
        assertTrue(reloadedHidden.portalFolderEnabled)
        assertEquals("Download/HollowVault", reloadedHidden.portalFolderRelativePath)
        assertTrue(reloadedHidden.portalHideFromGallery)
        assertTrue(store.shouldHidePortalFromGallery(context))

        store.save(
            context,
            base.copy(
                portalFolderEnabled = true,
                portalFolderRelativePath = "Download/HollowVault",
                portalHideFromGallery = false
            )
        )
        assertFalse(
            "When Portal is enabled with hideFromGallery=false, Portal .nomedia should be omitted",
            store.shouldHidePortalFromGallery(context)
        )

        val portalSrc = com.hollow.mount.isolation.mount.PortalFolderManager.buildSourcePortalPath(".HollowMount")
        assertTrue(
            "Portal source MUST be dedicated Hollow_Drive/Portal subfolder, never Hollow_Drive root",
            portalSrc.endsWith("/Hollow_Drive/Portal")
        )
    }
}

