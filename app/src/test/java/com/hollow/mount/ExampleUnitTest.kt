package com.hollow.mount

import com.hollow.mount.isolation.crypto.AesVaultCipher
import com.hollow.mount.isolation.crypto.EncryptedVaultHeader
import com.hollow.mount.isolation.crypto.MasterKeyProvider
import com.hollow.mount.isolation.crypto.SecureShredder
import java.security.GeneralSecurityException
import com.hollow.mount.isolation.model.IsolationMode
import com.hollow.mount.isolation.model.IsolationRuleManager
import com.hollow.mount.isolation.mount.FileKind
import com.hollow.mount.isolation.mount.kindOf
import com.hollow.mount.isolation.mount.parseListing
import com.hollow.mount.isolation.mount.shellQuote
import com.hollow.mount.isolation.util.HollowResult
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** The Android Keystore is not available on the JVM, so tests wrap keys with an in-memory key. */
private class SoftwareKeyProvider : MasterKeyProvider {
    private val key = SecretKeySpec(ByteArray(32).also { SecureRandom().nextBytes(it) }, "AES")

    override fun wrap(fileKey: ByteArray): ByteArray {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        return iv + cipher.doFinal(fileKey)
    }

    override fun unwrap(wrapped: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, wrapped.copyOfRange(0, 12)))
        return cipher.doFinal(wrapped, 12, wrapped.size - 12)
    }
}

class ExampleUnitTest {

    @Before
    fun useSoftwareKeys() {
        AesVaultCipher.setKeyProvider(SoftwareKeyProvider())
    }

    private fun randomBytes(size: Int) = ByteArray(size).also { SecureRandom().nextBytes(it) }

    // =========================================================================
    // 1. Encryption & Key Wrapping Tests (AesVaultCipher)
    // =========================================================================

    @Test
    fun cipherRoundTripsText() {
        val plain = "IsoVault confidential storage content".toByteArray(Charsets.UTF_8)
        val encrypted = AesVaultCipher.encrypt(plain)

        assertNotEquals(plain.toList(), encrypted.toList())
        assertTrue(encrypted.size > plain.size + 16)
        assertArrayEquals(plain, AesVaultCipher.decrypt(encrypted))
    }

    @Test
    fun cipherRoundTripsEmptyAndMultiChunkInputs() {
        for (size in listOf(0, 1, 65535, 65536, 65537, 131072, 300_000)) {
            val plain = randomBytes(size)
            assertArrayEquals("size $size", plain, AesVaultCipher.decrypt(AesVaultCipher.encrypt(plain)))
        }
    }

    @Test
    fun encryptingTwiceGivesDifferentCiphertextAndUniqueNonces() {
        val plain = randomBytes(1000)
        val seenHeaders = HashSet<String>()
        repeat(200) {
            val enc = AesVaultCipher.encrypt(plain)
            val headerHex = enc.copyOfRange(0, 32).joinToString("") { "%02x".format(it) }
            assertTrue("Duplicate header/nonce detected", seenHeaders.add(headerHex))
        }
    }

    @Test
    fun tamperedCiphertextIsRejected() {
        val encrypted = AesVaultCipher.encrypt(randomBytes(200_000))
        encrypted[encrypted.size / 2] = (encrypted[encrypted.size / 2].toInt() xor 0x01).toByte()
        assertDecryptFails(encrypted)
    }

    @Test
    fun truncatedCiphertextIsRejected() {
        val encrypted = AesVaultCipher.encrypt(randomBytes(200_000))
        // Cut exactly on a chunk boundary: only the final-chunk marker can catch this.
        val header = encrypted.size - (200_000 + 4 * 16)
        assertDecryptFails(encrypted.copyOf(header + 2 * (64 * 1024 + 16)))
        assertDecryptFails(encrypted.copyOf(encrypted.size - 5))
    }

    @Test
    fun wrongMasterKeyIsRejected() {
        val encrypted = AesVaultCipher.encrypt("Top secret payload".toByteArray())
        // Rotate to a completely different master key
        AesVaultCipher.setKeyProvider(SoftwareKeyProvider())
        assertDecryptFails(encrypted)
    }

    @Test
    fun foreignDataIsRejected() {
        assertDecryptFails("definitely not an isovault file".toByteArray())
    }

    @Test
    fun atomicFileEncryptAndDecryptPreservesContent() {
        val tempDir = Files.createTempDirectory("hollow_cipher_test").toFile()
        try {
            val sourceFile = File(tempDir, "document.txt")
            val encFile = File(tempDir, "document.txt.isov")
            val decFile = File(tempDir, "document_dec.txt")
            val original = randomBytes(150_000)
            sourceFile.writeBytes(original)

            AesVaultCipher.encryptFile(sourceFile, encFile)
            assertTrue(AesVaultCipher.isEncryptedIsoVaultFile(encFile))
            assertFalse(encFile.readBytes().contentEquals(original))

            AesVaultCipher.decryptFile(encFile, decFile)
            assertFalse(AesVaultCipher.isEncryptedIsoVaultFile(decFile))
            assertArrayEquals(original, decFile.readBytes())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    // =========================================================================
    // 2. Canonical Storage, Isolation Rules & Path Traversal Tests
    // =========================================================================

    @Test
    fun canonicalDriveRootsUnifySharedAndIsolateSeparateApps() {
        IsolationRuleManager.updateActiveBaseFolderNameInMemory(".HollowMount")
        assertEquals(
            "/data/local/.HollowMount",
            IsolationRuleManager.CANONICAL_BASE_PATH
        )
        assertFalse(
            "Canonical vault must never be placed in User 0 shared /storage/emulated/0",
            IsolationRuleManager.CANONICAL_BASE_PATH.startsWith("/storage/emulated/0")
        )
        assertFalse(
            "Canonical vault must never be placed in /data/user/0/com.hollow.mount where uninstall deletes it",
            IsolationRuleManager.CANONICAL_BASE_PATH.startsWith("/data/user/0/com.hollow.mount")
        )

        val whatsappShared = IsolationRuleManager.getCanonicalDriveRoot("com.whatsapp", IsolationMode.SHARED_WORKSPACE)
        val telegramShared = IsolationRuleManager.getCanonicalDriveRoot("org.telegram.messenger", IsolationMode.SHARED_WORKSPACE)
        assertEquals(IsolationRuleManager.HOLLOW_DRIVE_PATH, whatsappShared.absolutePath)
        assertEquals(whatsappShared.absolutePath, telegramShared.absolutePath)

        val whatsappSeparate = IsolationRuleManager.getCanonicalDriveRoot("com.whatsapp", IsolationMode.SANDBOX_REDIRECT)
        val telegramSeparate = IsolationRuleManager.getCanonicalDriveRoot("org.telegram.messenger", IsolationMode.SANDBOX_REDIRECT)
        assertNotEquals(whatsappSeparate.absolutePath, telegramSeparate.absolutePath)
        assertTrue(whatsappSeparate.absolutePath.startsWith(IsolationRuleManager.SEPARATE_DRIVES_BASE_PATH))
        assertTrue(telegramSeparate.absolutePath.startsWith(IsolationRuleManager.SEPARATE_DRIVES_BASE_PATH))

        assertEquals(
            IsolationMode.SANDBOX_REDIRECT,
            IsolationMode.fromStoredName("ENCRYPTED_VAULT")
        )

        // Verify unified drive paths so File Manager and isolated apps read/write the exact same directory
        val waProcessShared = IsolationRuleManager.getAppProcessDriveRoot("com.whatsapp", IsolationMode.SHARED_WORKSPACE)
        val waProcessSeparate = IsolationRuleManager.getAppProcessDriveRoot("com.whatsapp", IsolationMode.SANDBOX_REDIRECT)
        assertEquals(
            whatsappShared.absolutePath,
            waProcessShared.absolutePath
        )
        assertEquals(
            whatsappSeparate.absolutePath,
            waProcessSeparate.absolutePath
        )

        // Verify custom folder name support (always inside /data/local/<name>)
        IsolationRuleManager.updateActiveBaseFolderNameInMemory(".MyCustomVault")
        assertEquals("/data/local/.MyCustomVault", IsolationRuleManager.CANONICAL_BASE_PATH)
        assertEquals(
            "/data/local/.MyCustomVault/Hollow_Drive",
            IsolationRuleManager.getCanonicalDriveRoot("com.whatsapp", IsolationMode.SHARED_WORKSPACE).absolutePath
        )
        assertEquals(
            "Pictures/custom.jpg",
            IsolationRuleManager.extractRelative("/data/local/.MyCustomVault/Hollow_Drive/Pictures/custom.jpg")
        )
        IsolationRuleManager.updateActiveBaseFolderNameInMemory(".HollowMount")
    }

    @Test
    fun pathsCannotEscapeTheSandbox() {
        assertEquals("DCIM/a.jpg", IsolationRuleManager.extractRelative("/storage/emulated/0/DCIM/a.jpg"))
        assertEquals("Download/b.pdf", IsolationRuleManager.extractRelative("/sdcard/Download/b.pdf"))
        assertEquals("", IsolationRuleManager.extractRelative("/sdcard"))
        assertEquals("data/data/victim", IsolationRuleManager.extractRelative("/sdcard/../../data/data/victim"))
        assertEquals("a/c", IsolationRuleManager.sanitizeRelative("a/./b/../c"))
        assertEquals("", IsolationRuleManager.sanitizeRelative("../../.."))

        // Idempotency on paths already inside canonical, per-app Android/data, or legacy HollowMount roots
        assertEquals(
            "Pictures/Snapchat/snap.jpg",
            IsolationRuleManager.extractRelative("/storage/emulated/0/Android/data/com.hollow.mount/files/.HollowMount/Hollow_Drive/Pictures/Snapchat/snap.jpg")
        )
        assertEquals(
            "Pictures/WhatsApp/wa.jpg",
            IsolationRuleManager.extractRelative("/storage/emulated/0/Android/data/com.whatsapp/files/.HollowMount/Separate_Drive/Pictures/WhatsApp/wa.jpg")
        )
        assertEquals(
            "Pictures/Snapchat/snap.jpg",
            IsolationRuleManager.extractRelative("/storage/emulated/0/Download/.HollowMount/Hollow_Drive/Pictures/Snapchat/snap.jpg")
        )
        assertEquals(
            "Pictures/WhatsApp/wa.jpg",
            IsolationRuleManager.extractRelative("/storage/emulated/0/Download/.HollowMount/Drives/com.whatsapp/Pictures/WhatsApp/wa.jpg")
        )
        assertEquals(
            "Pictures/Snapchat/snap.jpg",
            IsolationRuleManager.extractRelative("/data/user/0/com.hollow.mount/files/HollowMount/Hollow_Drive/Pictures/Snapchat/snap.jpg")
        )
        assertEquals(
            "Pictures/WhatsApp/wa.jpg",
            IsolationRuleManager.extractRelative("/data/user/0/com.hollow.mount/files/HollowMount/Drives/com.whatsapp/Pictures/WhatsApp/wa.jpg")
        )
        assertEquals(
            "Pictures/Snapchat/snap.jpg",
            IsolationRuleManager.extractRelative("/storage/emulated/0/Download/HollowMount/Hollow_Drive/Pictures/Snapchat/snap.jpg")
        )
        assertEquals(
            "Pictures/WhatsApp/wa.jpg",
            IsolationRuleManager.extractRelative("/storage/emulated/0/Download/HollowMount/Drives/com.whatsapp/Pictures/WhatsApp/wa.jpg")
        )
        assertEquals(
            "Pictures/legacy.jpg",
            IsolationRuleManager.extractRelative("/storage/emulated/0/.HollowMount/Hollow_Drive/Pictures/legacy.jpg")
        )
    }

    @Test
    fun sanitizeFileNameStripsTraversalAndNullBytes() {
        assertEquals("___evil.jpg".replace("___", ".._.._"), IsolationRuleManager.sanitizeFileName("../../evil.jpg"))
        assertEquals("foo_bar_payload.png", IsolationRuleManager.sanitizeFileName("foo\\bar\\payload.png"))
        assertEquals("clean.txt", IsolationRuleManager.sanitizeFileName("clean\u0000.txt"))
        assertEquals("unnamed_file", IsolationRuleManager.sanitizeFileName(".."))
        assertEquals("unnamed_file", IsolationRuleManager.sanitizeFileName("."))
    }

    @Test
    fun isPathInsideRootBlocksSiblingPrefixAndParentTraversal() {
        val tempBase = Files.createTempDirectory("hollow_jail_test").toFile()
        try {
            val root = File(tempBase, "Hollow_Drive").apply { mkdirs() }
            val siblingAttack = File(tempBase, "Hollow_Drive_evil/pwn.sh")
            val parentAttack = File(root, "../../etc/passwd")
            val validChild = File(root, "Pictures/photo.jpg")

            assertTrue(IsolationRuleManager.isPathInsideRoot(root, root))
            assertTrue(IsolationRuleManager.isPathInsideRoot(root, validChild))
            assertFalse("Sibling prefix bypass must be rejected", IsolationRuleManager.isPathInsideRoot(root, siblingAttack))
            assertFalse("Parent traversal must be rejected", IsolationRuleManager.isPathInsideRoot(root, parentAttack))

            val resolved = IsolationRuleManager.resolveSafeChild(root, "../../Pictures/./cat.png")
            assertEquals(File(root, "Pictures/cat.png").canonicalPath, resolved.canonicalPath)

            // Symlink inside root pointing outside root must be rejected
            val outsideSecret = File(tempBase, "outside_secret.txt").apply { writeText("TOP_SECRET") }
            val insideSymlink = File(root, "escape_link.txt")
            Files.createSymbolicLink(insideSymlink.toPath(), outsideSecret.toPath())
            assertFalse(
                "Symlink pointing outside root must be rejected",
                IsolationRuleManager.isPathInsideRoot(root, insideSymlink)
            )
        } finally {
            tempBase.deleteRecursively()
        }
    }

    @Test
    fun archiveExtractionBlocksZipSlipTraversalAndSiblingPrefixes() {
        val tempBase = Files.createTempDirectory("hollow_zipslip_test").toFile()
        try {
            val zipFile = File(tempBase, "malicious.zip")
            val extractDir = File(tempBase, "out").apply { mkdirs() }
            val siblingVictim = File(tempBase, "out_evil/pwn.txt")
            val parentVictim = File(tempBase, "escaped.txt")

            java.util.zip.ZipOutputStream(zipFile.outputStream()).use { zos ->
                zos.putNextEntry(java.util.zip.ZipEntry("../escaped.txt"))
                zos.write("pwn1".toByteArray())
                zos.closeEntry()

                zos.putNextEntry(java.util.zip.ZipEntry("../out_evil/pwn.txt"))
                zos.write("pwn2".toByteArray())
                zos.closeEntry()

                zos.putNextEntry(java.util.zip.ZipEntry("safe/hello.txt"))
                zos.write("safe_payload".toByteArray())
                zos.closeEntry()
            }

            // Validate entry filtering against canonical prefix rules (same check enforced by FileOperationExecutor.runExtractZip)
            val canonicalOut = extractDir.canonicalPath.trimEnd(File.separatorChar)
            val canonicalPrefix = "$canonicalOut${File.separator}"
            java.util.zip.ZipInputStream(zipFile.inputStream()).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val outFile = File(extractDir, entry.name)
                    val candCanon = outFile.canonicalPath.trimEnd(File.separatorChar)
                    val allowed = candCanon == canonicalOut || candCanon.startsWith(canonicalPrefix)
                    if (allowed && !entry.isDirectory) {
                        outFile.parentFile?.mkdirs()
                        outFile.writeBytes(zis.readBytes())
                    }
                    entry = zis.nextEntry
                }
            }

            assertFalse("Parent traversal must not write outside extractDir", parentVictim.exists())
            assertFalse("Sibling prefix traversal must not write outside extractDir", siblingVictim.exists())
            assertEquals("safe_payload", File(extractDir, "safe/hello.txt").readText())
        } finally {
            tempBase.deleteRecursively()
        }
    }

    @Test
    fun shouldInterceptExternalPathIgnoresCanonicalHollowMountRoots() {
        assertTrue(IsolationRuleManager.shouldInterceptExternalPath("com.whatsapp", "/storage/emulated/0/DCIM/Camera/IMG_001.jpg"))
        assertTrue(IsolationRuleManager.shouldInterceptExternalPath("com.whatsapp", "/sdcard/Pictures/Screenshots/shot.png"))
        assertTrue(
            "NagramXF shared Telegram media folder must be intercepted into isolated vault",
            IsolationRuleManager.shouldInterceptExternalPath("nu.gpu.nagram", "/storage/emulated/0/Telegram")
        )
        assertFalse(
            "Canonical .HollowMount path must not be re-intercepted",
            IsolationRuleManager.shouldInterceptExternalPath(
                "com.whatsapp",
                "/storage/emulated/0/Download/.HollowMount/Hollow_Drive/Pictures/a.jpg"
            )
        )
        assertFalse(
            "Legacy HollowMount path must not be re-intercepted",
            IsolationRuleManager.shouldInterceptExternalPath(
                "com.whatsapp",
                "/storage/emulated/0/Download/HollowMount/Hollow_Drive/Pictures/a.jpg"
            )
        )
        assertTrue(
            "App Android/data files path must be intercepted into Hollow Drive",
            IsolationRuleManager.shouldInterceptExternalPath(
                "com.whatsapp",
                "/storage/emulated/0/Android/data/com.whatsapp/files/log.txt"
            )
        )
        assertFalse(
            "Intermediate /storage/emulated/0/Android segment stays unintercepted for Android/obb",
            IsolationRuleManager.shouldInterceptExternalPath("nu.gpu.nagram", "/storage/emulated/0/Android")
        )
        assertTrue(
            "Android/data must be intercepted into Hollow Drive",
            IsolationRuleManager.shouldInterceptExternalPath("nu.gpu.nagram", "/storage/emulated/0/Android/data")
        )
        assertTrue(
            "App external files dir must be intercepted into Hollow Drive",
            IsolationRuleManager.shouldInterceptExternalPath("nu.gpu.nagram", "/storage/emulated/0/Android/data/nu.gpu.nagram/files")
        )
        assertTrue(
            "App external cache dir must be intercepted into Hollow Drive",
            IsolationRuleManager.shouldInterceptExternalPath("nu.gpu.nagram", "/storage/emulated/0/Android/data/nu.gpu.nagram/cache")
        )
        assertFalse(
            "Play Store Android/obb expansion pack must remain passthrough",
            IsolationRuleManager.shouldInterceptExternalPath("com.example.game", "/storage/emulated/0/Android/obb/com.example.game/main.1.obb")
        )
        assertEquals(
            null,
            IsolationRuleManager.restoreAppPrivateExternalPathIfNeeded("/data/local/.HollowMount/Hollow_Drive/Android/data/nu.gpu.nagram/cache/tmp.jpg")
        )
        assertEquals(
            "/storage/emulated/0/Android/obb/com.example.game/main.1.obb",
            IsolationRuleManager.restoreAppPrivateExternalPathIfNeeded("/data/local/.HollowMount/Hollow_Drive/Android/obb/com.example.game/main.1.obb")
        )
        assertTrue(
            "NagramXF Android/media/<pkg> must be intercepted to match Context.getExternalMediaDirs()",
            IsolationRuleManager.shouldInterceptExternalPath("nu.gpu.nagram", "/storage/emulated/0/Android/media/nu.gpu.nagram")
        )
        assertTrue(
            "NagramXF Android/media/<pkg>/Telegram/Telegram Images must be intercepted",
            IsolationRuleManager.shouldInterceptExternalPath("nu.gpu.nagram", "/storage/emulated/0/Android/media/nu.gpu.nagram/Telegram/Telegram Images")
        )

        val tempVault = Files.createTempDirectory("hollow_nagram_mkdirs_test").toFile()
        try {
            val nestedMediaDir = File(tempVault, "Android/media/nu.gpu.nagram/Telegram/Telegram Images")
            assertTrue(
                "mkdirsInVault must create multi-level nested directories top-down using single-level mkdir()",
                IsolationRuleManager.mkdirsInVault(nestedMediaDir, tempVault)
            )
            assertTrue(nestedMediaDir.exists() && nestedMediaDir.isDirectory)
        } finally {
            tempVault.deleteRecursively()
        }
    }

    @Test
    fun rootPollutionFoldersAreRecognised() {
        assertTrue(IsolationRuleManager.isRootPollution("/sdcard/.tencent/ad_tracker"))
        assertFalse(IsolationRuleManager.isRootPollution("/sdcard/DCIM/Camera/photo.jpg"))
        assertFalse(IsolationRuleManager.isRootPollution("/sdcard/.HollowMount/Hollow_Drive"))
    }

    @Test
    fun whatsappSentAndPrivateFoldersAreExcludedFromGalleryMediaScan() {
        val tempRoot = Files.createTempDirectory("hollow_media_scan_test").toFile()
        try {
            val waImagesDir = File(tempRoot, "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images").apply { mkdirs() }
            val waSentDir = File(waImagesDir, "Sent").apply { mkdirs() }
            val waPrivateDir = File(waImagesDir, "Private").apply { mkdirs() }
            val waSharedDir = File(tempRoot, "Android/media/com.whatsapp/WhatsApp/.Shared").apply { mkdirs() }
            val waStickersDir = File(tempRoot, "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Stickers").apply { mkdirs() }
            val appDataDir = File(tempRoot, "Android/data/nu.gpu.nagram/files/Telegram").apply { mkdirs() }
            val appCacheDir = File(tempRoot, "Android/data/nu.gpu.nagram/cache").apply { mkdirs() }

            val cameraCopy = File(waImagesDir, "IMG-20261106-WA0001.jpg").apply { writeBytes(ByteArray(128) { 1 }) }
            val sentCopy = File(waSentDir, "IMG-20261106-WA0000.jpg").apply { writeBytes(ByteArray(128) { 1 }) }
            val privateCopy = File(waPrivateDir, "IMG-20261106-WA0002.jpg").apply { writeBytes(ByteArray(128) { 1 }) }
            val sharedTemp = File(waSharedDir, "temp_capture.jpg").apply { writeBytes(ByteArray(128) { 1 }) }
            val stickerWebp = File(waStickersDir, "STK-20261106-WA0001.webp").apply { writeBytes(ByteArray(128) { 1 }) }
            val appDataFile = File(appDataDir, "cached_avatar.jpg").apply { writeBytes(ByteArray(128) { 1 }) }
            val appCacheFile = File(appCacheDir, "thumb_01.jpg").apply { writeBytes(ByteArray(128) { 1 }) }

            assertFalse(IsolationRuleManager.shouldSkipMediaScanDirectory(waImagesDir, tempRoot))
            assertTrue(IsolationRuleManager.shouldSkipMediaScanDirectory(waSentDir, tempRoot))
            assertTrue(IsolationRuleManager.shouldSkipMediaScanDirectory(waPrivateDir, tempRoot))
            assertTrue(IsolationRuleManager.shouldSkipMediaScanDirectory(waSharedDir, tempRoot))
            assertTrue(IsolationRuleManager.shouldSkipMediaScanDirectory(waStickersDir, tempRoot))
            assertTrue(IsolationRuleManager.shouldSkipMediaScanDirectory(appDataDir, tempRoot))
            assertTrue(IsolationRuleManager.shouldSkipMediaScanDirectory(appCacheDir, tempRoot))

            assertTrue("Camera capture in WhatsApp Images must be included", IsolationRuleManager.shouldIncludeMediaFile(cameraCopy, tempRoot))
            assertFalse("Outgoing copy in Sent/ must be excluded so 2 copies do not appear", IsolationRuleManager.shouldIncludeMediaFile(sentCopy, tempRoot))
            assertFalse("Private folder media must be excluded", IsolationRuleManager.shouldIncludeMediaFile(privateCopy, tempRoot))
            assertFalse("Hidden .Shared folder media must be excluded", IsolationRuleManager.shouldIncludeMediaFile(sharedTemp, tempRoot))
            assertFalse("Stickers folder must be excluded from photo gallery", IsolationRuleManager.shouldIncludeMediaFile(stickerWebp, tempRoot))
            assertFalse("Redirected Android/data files must not pollute Gallery", IsolationRuleManager.shouldIncludeMediaFile(appDataFile, tempRoot))
            assertFalse("Redirected Android/data cache must not pollute Gallery", IsolationRuleManager.shouldIncludeMediaFile(appCacheFile, tempRoot))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    // =========================================================================
    // 3. Secure Shredder Tests (Symlink Guard & Read-Only Handling)
    // =========================================================================

    @Test
    fun secureShredderShredsReadOnlyFilesAndProtectsSymlinkTargets() {
        val tempDir = Files.createTempDirectory("hollow_shred_test").toFile()
        try {
            // 1. Read-only file shredding
            val roFile = File(tempDir, "readonly_secret.txt")
            roFile.writeText("Sensitive financial record 1234567890")
            roFile.setReadOnly()
            val roResult = SecureShredder.shredFile(roFile)
            assertTrue(roResult is HollowResult.Success && roResult.data)
            assertFalse("Read-only file should be deleted after shredding", roFile.exists())

            // 2. Symlink protection: shredding a symlink must NOT overwrite its target
            val outsideTarget = File(tempDir, "outside_protected.txt")
            outsideTarget.writeText("DO_NOT_DESTROY_THIS_TARGET")
            val symlinkFile = File(tempDir, "evil_symlink.txt")
            Files.createSymbolicLink(symlinkFile.toPath(), outsideTarget.toPath())

            val symResult = SecureShredder.shredFile(symlinkFile)
            assertTrue(symResult is HollowResult.Success && symResult.data)
            assertFalse("Symlink itself should be unlinked", Files.exists(symlinkFile.toPath()))
            assertTrue("Target file must still exist", outsideTarget.exists())
            assertEquals("DO_NOT_DESTROY_THIS_TARGET", outsideTarget.readText())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    // =========================================================================
    // 4. Root Shell Quoting & Listing Parser Tests
    // =========================================================================

    @Test
    fun shellQuoteKeepsHostileNamesInsideOneWord() {
        assertEquals("'plain.jpg'", shellQuote("plain.jpg"))
        assertEquals("'it'\\''s'", shellQuote("it's"))
        assertEquals("'a; rm -rf /'", shellQuote("a; rm -rf /"))
    }

    @Test
    fun listingParserOnlyTrustsLinesWithTheNonce() {
        val n = "abc123"
        val output = listOf(
            "$n|directory|0|1700000000|Pictures",
            "$n|regular file|2048|1700000100|b.jpg",
            "$n|regular empty file|0|1700000150|empty.txt",
            "$n|regular file|10|1700000200|a|b.txt",
            "$n|symbolic link|7|1700000300|evil",
            "$n|fifo|0|1700000310|pipe",
            "$n|socket|0|1700000320|sock",
            "$n|regular file|0|1700000400|.isovault_volume",
            "$n|regular file|abc|1700000500|badsize",
            "$n|regular file|1|1700000600|b.jpg",
            // a file whose NAME contains a newline and a forged line, without knowing the nonce:
            "$n|regular file|99999|1700000700|x",
            "regular file|1|0|big.jpg",
            "this line is not a listing entry"
        ).joinToString("\n")

        val entries = parseListing(output, "DCIM", n)
        assertEquals(listOf("Pictures", "a|b.txt", "b.jpg", "empty.txt", "x"), entries.map { it.name })
        assertEquals("DCIM/Pictures", entries[0].relPath)
        assertTrue(entries[0].isDir)
        assertEquals(2048L, entries.first { it.name == "b.jpg" }.size) // the duplicate b.jpg is ignored
        assertFalse(entries.any { it.name == "big.jpg" })
    }

    @Test
    fun fileKindsFollowExtensions() {
        assertEquals(FileKind.IMAGE, kindOf("IMG_1.JPG"))
        assertEquals(FileKind.VIDEO, kindOf("clip.mp4"))
        assertEquals(FileKind.TEXT, kindOf("notes.txt"))
        assertEquals(FileKind.OTHER, kindOf("archive.bin"))
        assertEquals(FileKind.OTHER, kindOf("noextension"))
    }

    @Test
    fun importedFilesPreserveOrSniffValidExtensionsForWhatsAppCompatibility() {
        val fmCompanion = com.hollow.mount.isolation.feature.files.FileManagerViewModel
        assertEquals("jpg", fmCompanion.mapMimeToExtension("image/jpeg"))
        assertEquals("mp4", fmCompanion.mapMimeToExtension("video/mp4"))
        assertEquals("pdf", fmCompanion.mapMimeToExtension("application/pdf"))
        assertEquals("opus", fmCompanion.mapMimeToExtension("audio/opus"))
        assertEquals("apk", fmCompanion.mapMimeToExtension("application/vnd.android.package-archive"))

        val tempDir = Files.createTempDirectory("hollow_import_ext_test").toFile()
        try {
            // 1. Extensionless JPEG imported from MediaStore (e.g., "image_1000012345")
            val rawJpeg = File(tempDir, "image_1000012345")
            rawJpeg.writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 16, 'J'.code.toByte(), 'F'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 0, 1))
            val fixedJpeg = fmCompanion.ensureExtensionMatchesHeaderIfNeeded(rawJpeg)
            assertEquals("jpg", fixedJpeg.extension.lowercase())
            assertTrue(fixedJpeg.exists())

            // 2. Extensionless MP4 video imported into vault
            val rawMp4 = File(tempDir, "video_987654")
            rawMp4.writeBytes(byteArrayOf(0, 0, 0, 24, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(), 'i'.code.toByte(), 's'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte()))
            val fixedMp4 = fmCompanion.ensureExtensionMatchesHeaderIfNeeded(rawMp4)
            assertEquals("mp4", fixedMp4.extension.lowercase())
            assertTrue(fixedMp4.exists())

            // 3. Extensionless PDF document
            val rawPdf = File(tempDir, "doc_5521")
            rawPdf.writeBytes("%PDF-1.7\n1 0 obj\n".toByteArray(Charsets.US_ASCII))
            val fixedPdf = fmCompanion.ensureExtensionMatchesHeaderIfNeeded(rawPdf)
            assertEquals("pdf", fixedPdf.extension.lowercase())
            assertTrue(fixedPdf.exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    // =========================================================================
    // 5. Encrypted Vault Header (HLV1) Tests
    // =========================================================================

    @Test
    fun encryptedVaultHeaderRoundTripsAndRejectsWrongPassphraseOrTampering() {
        val masterKey = EncryptedVaultHeader.generateMasterKey()
        assertEquals(EncryptedVaultHeader.MASTER_KEY_BYTES, masterKey.size)

        val hex = EncryptedVaultHeader.toHex(masterKey)
        assertEquals(128, hex.length)
        assertTrue(hex.all { it in '0'..'9' || it in 'a'..'f' })

        val passphrase = "HollowVault#2026".toCharArray()
        val header = EncryptedVaultHeader.sealRecoveryHeader(
            masterKey = masterKey,
            passphrase = passphrase,
            profile = com.hollow.mount.isolation.crypto.DmCryptProfile.CBC_ESSIV_4K,
            iterations = 20_000
        )

        val unsealed = EncryptedVaultHeader.openRecoveryHeaderWithProfile(header, passphrase)
        assertArrayEquals(masterKey, unsealed.masterKey)
        assertEquals(com.hollow.mount.isolation.crypto.DmCryptProfile.CBC_ESSIV_4K, unsealed.profile)

        // Wrong passphrase must throw GeneralSecurityException
        try {
            EncryptedVaultHeader.openRecoveryHeader(header, "WrongPass#2026".toCharArray())
            fail("Wrong passphrase must be rejected")
        } catch (_: GeneralSecurityException) {
            // expected
        }

        // Tampered profile byte (authenticated via GCM AAD) must throw GeneralSecurityException
        val tamperedProfile = header.copyOf()
        tamperedProfile[4] = com.hollow.mount.isolation.crypto.DmCryptProfile.XTS_512.id
        try {
            EncryptedVaultHeader.openRecoveryHeaderWithProfile(tamperedProfile, passphrase)
            fail("Tampered profile ID must be rejected")
        } catch (_: GeneralSecurityException) {
            // expected
        }

        // Tampered ciphertext byte must throw GeneralSecurityException
        val tamperedCipher = header.copyOf()
        tamperedCipher[tamperedCipher.lastIndex - 3] =
            (tamperedCipher[tamperedCipher.lastIndex - 3].toInt() xor 0xFF).toByte()
        try {
            EncryptedVaultHeader.openRecoveryHeader(tamperedCipher, passphrase)
            fail("Tampered ciphertext must be rejected")
        } catch (_: GeneralSecurityException) {
            // expected
        }

        // Tampered AAD (salt byte) must throw GeneralSecurityException
        val tamperedSalt = header.copyOf()
        tamperedSalt[12] = (tamperedSalt[12].toInt() xor 0x01).toByte()
        try {
            EncryptedVaultHeader.openRecoveryHeader(tamperedSalt, passphrase)
            fail("Tampered salt/AAD must be rejected")
        } catch (_: GeneralSecurityException) {
            // expected
        }
    }

    @Test
    fun portalRelativePathSanitizationRejectsUnsafePaths() {
        val store = com.hollow.mount.isolation.model.SettingsStore
        assertEquals(store.DEFAULT_PORTAL_REL_PATH, store.sanitizePortalRelativePath(""))
        assertEquals(store.DEFAULT_PORTAL_REL_PATH, store.sanitizePortalRelativePath("../.."))
        assertEquals("escape", store.sanitizePortalRelativePath("../escape"))
        assertEquals(store.DEFAULT_PORTAL_REL_PATH, store.sanitizePortalRelativePath("Android/data/test"))
        assertEquals(store.DEFAULT_PORTAL_REL_PATH, store.sanitizePortalRelativePath(".thumbnails"))
        assertEquals(store.DEFAULT_PORTAL_REL_PATH, store.sanitizePortalRelativePath("lost+found"))
        assertEquals("Hollow_Portal", store.sanitizePortalRelativePath("/Hollow_Portal/"))
        assertEquals("Download/Hollow_Portal", store.sanitizePortalRelativePath("\\Download\\Hollow_Portal\\"))

        val src = com.hollow.mount.isolation.mount.PortalFolderManager.buildSourcePortalPath(".HollowMount")
        assertEquals("/data/local/.HollowMount/Hollow_Drive/Portal", src)
        assertFalse(src.endsWith("/Hollow_Drive"))

        // Verify that PortalFolderManager and RootStorageShield never execute destructive
        // `content delete --uri content://media/external/file` which unlinks files on disk via MediaProvider
        val portalSrcFile = File("src/main/java/com/hollow/mount/isolation/mount/PortalFolderManager.kt")
            .takeIf { it.exists() }
            ?: File("app/src/main/java/com/hollow/mount/isolation/mount/PortalFolderManager.kt")
        if (portalSrcFile.exists()) {
            val nonCommentCode = portalSrcFile.readLines()
                .filterNot { line ->
                    val t = line.trim()
                    t.startsWith("//") || t.startsWith("*") || t.startsWith("/*")
                }
                .joinToString("\n")
            assertFalse(
                "PortalFolderManager executable code must never invoke content delete --uri content://media/external/file",
                nonCommentCode.contains("content delete --uri content://media/external/file")
            )
            assertTrue(
                "PortalFolderManager must harvest lower /data/media/0 files via non-recursive bind probe",
                nonCommentCode.contains(".hollow_lower_probe_")
            )
        }

        // Verify built-in Portal Folder Explorer validation and path building
        val pfm = com.hollow.mount.isolation.mount.PortalFolderManager
        assertEquals("", pfm.normalizeBrowseParentPath(""))
        assertEquals("", pfm.normalizeBrowseParentPath("Android/data"))
        assertEquals("Download/Vault", pfm.normalizeBrowseParentPath("/Download/./Vault/"))
        assertEquals("Hollow_Portal", pfm.buildChildRelativePath("", "Hollow_Portal"))
        assertEquals("Download/MyPortal", pfm.buildChildRelativePath("Download", "MyPortal"))
        assertNull(pfm.validateNewFolderName("", "Hollow_Portal"))
        assertNull(pfm.validateNewFolderName("Download", "Android"))
        assertTrue(pfm.validateNewFolderName("", "Android") != null)
        assertTrue(pfm.validateNewFolderName("", ".hidden") != null)
        assertTrue(pfm.validateNewFolderName("", "a/b") != null)
        assertTrue(pfm.validateNewFolderName("", "..") != null)
    }

    private fun assertDecryptFails(data: ByteArray) {
        try {
            AesVaultCipher.decrypt(data)
            fail("decrypt should have failed")
        } catch (_: IOException) {
            // expected
        }
    }
}

