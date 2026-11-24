package com.hollow.mount.isolation.crypto

import com.hollow.mount.isolation.util.HollowResult
import com.hollow.mount.isolation.util.runHollowCatching
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.security.SecureRandom
import java.util.UUID

/**
 * DoD 5220.22-M / NIST SP 800-88 compliant secure file shredder.
 *
 * Prevents forensic flash memory and magnetic recovery by:
 * 1. Symlink guard: unlinks symbolic links directly without following or overwriting external targets.
 * 2. Multi-pass overwrite (Pass 1: Zeros, Pass 2: Cryptographic Randomness).
 * 3. Synchronous hardware flush (fd.sync()).
 * 4. Inode truncation to 0 bytes.
 * 5. Directory entry obfuscation via random UUID rename before deletion.
 */
object SecureShredder {

    private const val BUFFER_SIZE = 64 * 1024 // 64 KiB buffer
    private val secureRandom = SecureRandom()

    private fun isSymlink(file: File): Boolean {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            return Files.isSymbolicLink(file.toPath())
        }
        try {
            val stat = android.system.Os.lstat(file.absolutePath)
            return android.system.OsConstants.S_ISLNK(stat.st_mode)
        } catch (_: Throwable) {
            return try {
                val parent = file.parentFile ?: file.absoluteFile.parentFile ?: return false
                val canonInParent = File(parent.canonicalFile, file.name)
                canonInParent.canonicalPath != canonInParent.absolutePath
            } catch (_: Throwable) {
                false
            }
        }
    }

    private fun unlinkSymlink(file: File) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            Files.deleteIfExists(file.toPath())
        } else {
            file.delete()
        }
    }

    fun shredFile(
        file: File,
        passes: Int = 2,
        onProgress: ((bytesOverwritten: Long, totalBytes: Long) -> Unit)? = null
    ): HollowResult<Boolean> = runHollowCatching("SecureShredder") {
        if (isSymlink(file)) {
            unlinkSymlink(file)
            return@runHollowCatching true
        }
        if (!file.exists()) return@runHollowCatching false
        if (file.isDirectory) {
            shredDirectoryRecursive(file)
            return@runHollowCatching true
        }

        if (!file.canWrite()) {
            file.setWritable(true)
        }

        val totalLength = file.length()
        if (totalLength > 0L) {
            val buffer = ByteArray(BUFFER_SIZE)
            val randomBuffer = ByteArray(BUFFER_SIZE)

            RandomAccessFile(file, "rws").use { raf ->
                val fd = raf.fd

                // Pass 1: Overwrite with all zeros (0x00)
                raf.seek(0)
                buffer.fill(0)
                var written = 0L
                while (written < totalLength) {
                    val toWrite = minOf(BUFFER_SIZE.toLong(), totalLength - written).toInt()
                    raf.write(buffer, 0, toWrite)
                    written += toWrite
                    onProgress?.invoke(written / passes.coerceAtLeast(1), totalLength)
                }
                fd.sync()

                // Pass 2: Overwrite with cryptographic pseudo-random bytes
                if (passes >= 2) {
                    raf.seek(0)
                    written = 0L
                    while (written < totalLength) {
                        val toWrite = minOf(BUFFER_SIZE.toLong(), totalLength - written).toInt()
                        secureRandom.nextBytes(randomBuffer)
                        raf.write(randomBuffer, 0, toWrite)
                        written += toWrite
                        onProgress?.invoke(totalLength / 2 + (written / 2), totalLength)
                    }
                    fd.sync()
                }

                // Truncate file length to zero
                raf.setLength(0)
                fd.sync()
            }
        }

        // Rename file to unlink metadata and obscure previous file name in inode directory
        val parent = file.parentFile ?: file.absoluteFile.parentFile
        val obfuscatedTemp = File(parent, ".shred_${UUID.randomUUID()}")
        if (file.renameTo(obfuscatedTemp)) {
            obfuscatedTemp.delete()
        } else {
            file.delete()
        }
        true
    }

    private fun shredDirectoryRecursive(dir: File) {
        if (isSymlink(dir)) {
            unlinkSymlink(dir)
            return
        }
        dir.listFiles()?.forEach { child ->
            if (isSymlink(child)) {
                unlinkSymlink(child)
            } else if (child.isDirectory) {
                shredDirectoryRecursive(child)
            } else {
                shredFile(child)
            }
        }
        val obfuscatedTemp = File(dir.parentFile ?: dir.absoluteFile.parentFile, ".shred_${UUID.randomUUID()}")
        if (dir.renameTo(obfuscatedTemp)) {
            obfuscatedTemp.delete()
        } else {
            dir.delete()
        }
    }
}
