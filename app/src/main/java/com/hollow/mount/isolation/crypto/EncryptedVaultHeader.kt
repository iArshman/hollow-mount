package com.hollow.mount.isolation.crypto

import android.content.Context
import android.util.Base64
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Dual-slot key envelope for the dm-crypt AES-256-XTS Hollow Mount container.
 *
 * Slot 1 (Recovery Header — `/data/local/.hollow_vault.hdr`):
 *   Binary authenticated layout (`HLV1`):
 *     - Magic: 4 bytes (`H`, `L`, `V`, `1`)
 *     - PBKDF2 iterations: 4-byte big-endian int (default 200,000)
 *     - Salt: 16 random bytes
 *     - GCM IV: 12 random bytes
 *     - Wrapped key length: 2-byte unsigned short (80 bytes = 64-byte XTS key + 16-byte GCM tag)
 *     - AES-256-GCM ciphertext of the 512-bit dm-crypt master key (with magic+iterations+salt as AAD)
 *   Survives app uninstall, data wipe, or ROM reflash — entering the Recovery Passphrase unlocks
 *   the exact same 512-bit XTS key.
 *
 * Slot 2 (Hardware Keystore Fast-Unlock Cache — app-private SharedPreferences):
 *   Wraps the same 512-bit master key using [KeystoreMasterKeyProvider] (`hollow_dm_container_v1`)
 *   for fast (~80ms) auto-unlock during an already-authenticated boot session.
 */
object EncryptedVaultHeader {

    const val MASTER_KEY_BYTES = 64 // 512-bit key for aes-xts-plain64 (two 256-bit AES keys)
    const val DEFAULT_PBKDF2_ITERATIONS = 200_000

    private val MAGIC = byteArrayOf('H'.code.toByte(), 'L'.code.toByte(), 'V'.code.toByte(), '1'.code.toByte())
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private const val KEYSTORE_ALIAS = "hollow_dm_container_v1"
    private const val PREF_FILE = "hollow_dm_vault_keystore_slot"
    private const val KEY_WRAPPED_SLOT = "keystore_wrapped_xts_key"
    private const val KEY_UNLOCKED_BOOT_ID = "last_unlocked_boot_id"

    private val secureRandom = SecureRandom()

    fun generateMasterKey(): ByteArray = ByteArray(MASTER_KEY_BYTES).also { secureRandom.nextBytes(it) }

    fun toHex(key: ByteArray): String {
        val hexChars = CharArray(key.size * 2)
        val digits = "0123456789abcdef"
        for (i in key.indices) {
            val v = key[i].toInt() and 0xFF
            hexChars[i * 2] = digits[v ushr 4]
            hexChars[i * 2 + 1] = digits[v and 0x0F]
        }
        return String(hexChars)
    }

    /**
     * Wraps [masterKey] (64 bytes) with [passphrase] into the portable `HLV1` recovery header bytes.
     */
    fun sealRecoveryHeader(
        masterKey: ByteArray,
        passphrase: CharArray,
        iterations: Int = DEFAULT_PBKDF2_ITERATIONS
    ): ByteArray {
        require(masterKey.size == MASTER_KEY_BYTES) { "Master key must be $MASTER_KEY_BYTES bytes" }
        require(passphrase.size >= 4) { "Passphrase / PIN must be at least 4 characters" }

        val salt = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { secureRandom.nextBytes(it) }
        val kek = deriveKek(passphrase, salt, iterations)
        try {
            val aad = buildAad(iterations, salt)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(kek, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(aad)
            val ciphertext = cipher.doFinal(masterKey)

            val out = ByteArrayOutputStream(4 + 4 + SALT_BYTES + IV_BYTES + 2 + ciphertext.size)
            DataOutputStream(out).use { dos ->
                dos.write(MAGIC)
                dos.writeInt(iterations)
                dos.write(salt)
                dos.write(iv)
                dos.writeShort(ciphertext.size)
                dos.write(ciphertext)
            }
            return out.toByteArray()
        } finally {
            kek.fill(0)
        }
    }

    /**
     * Unwraps the 64-byte dm-crypt master key from a portable `HLV1` recovery header using [passphrase].
     * Throws [GeneralSecurityException] if the passphrase is wrong or the header was tampered with.
     */
    fun openRecoveryHeader(headerBytes: ByteArray, passphrase: CharArray): ByteArray {
        if (headerBytes.size < 4 + 4 + SALT_BYTES + IV_BYTES + 2 + MASTER_KEY_BYTES + 16) {
            throw GeneralSecurityException("Recovery header is truncated")
        }
        val dis = DataInputStream(ByteArrayInputStream(headerBytes))
        val magic = ByteArray(4).also { dis.readFully(it) }
        if (!magic.contentEquals(MAGIC)) {
            throw GeneralSecurityException("Invalid Hollow Vault header magic")
        }
        val iterations = dis.readInt()
        if (iterations < 10_000 || iterations > 2_000_000) {
            throw GeneralSecurityException("Unsupported PBKDF2 iteration count: $iterations")
        }
        val salt = ByteArray(SALT_BYTES).also { dis.readFully(it) }
        val iv = ByteArray(IV_BYTES).also { dis.readFully(it) }
        val cipherLen = dis.readUnsignedShort()
        if (cipherLen != MASTER_KEY_BYTES + 16) {
            throw GeneralSecurityException("Unexpected encrypted key length: $cipherLen")
        }
        val ciphertext = ByteArray(cipherLen).also { dis.readFully(it) }

        val kek = deriveKek(passphrase, salt, iterations)
        return try {
            val aad = buildAad(iterations, salt)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(kek, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(aad)
            val plainKey = cipher.doFinal(ciphertext)
            if (plainKey.size != MASTER_KEY_BYTES) {
                plainKey.fill(0)
                throw GeneralSecurityException("Recovered key has wrong length")
            }
            plainKey
        } finally {
            kek.fill(0)
        }
    }

    fun saveKeystoreSlot(context: Context, masterKey: ByteArray): Boolean {
        return try {
            val wrapped = KeystoreMasterKeyProvider(KEYSTORE_ALIAS).wrap(masterKey)
            val b64 = Base64.encodeToString(wrapped, Base64.NO_WRAP)
            context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_WRAPPED_SLOT, b64)
                .commit()
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun loadKeystoreSlot(context: Context): ByteArray? {
        return try {
            val b64 = context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
                .getString(KEY_WRAPPED_SLOT, null)
                ?: return null
            val wrapped = Base64.decode(b64, Base64.NO_WRAP)
            val key = KeystoreMasterKeyProvider(KEYSTORE_ALIAS).unwrap(wrapped)
            if (key.size == MASTER_KEY_BYTES) key else {
                key.fill(0)
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun hasKeystoreSlot(context: Context): Boolean {
        return !context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
            .getString(KEY_WRAPPED_SLOT, null)
            .isNullOrBlank()
    }

    fun clearKeystoreSlot(context: Context) {
        context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_WRAPPED_SLOT)
            .remove(KEY_UNLOCKED_BOOT_ID)
            .commit()
    }

    /**
     * Marks the current Linux kernel boot UUID as manually authenticated so Auto-Unlock on App Open
     * is permitted until the next device reboot or explicit manual lock.
     */
    fun recordBootSessionAuthenticated(context: Context, bootId: String) {
        if (bootId.isBlank()) return
        context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_UNLOCKED_BOOT_ID, bootId.trim())
            .commit()
    }

    fun clearBootSessionAuthenticated(context: Context) {
        context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_UNLOCKED_BOOT_ID)
            .commit()
    }

    fun isBootSessionAuthenticated(context: Context, currentBootId: String): Boolean {
        if (currentBootId.isBlank()) return false
        val saved = context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
            .getString(KEY_UNLOCKED_BOOT_ID, null)
            ?: return false
        return saved == currentBootId.trim()
    }

    private fun deriveKek(passphrase: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(passphrase, salt, iterations, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun buildAad(iterations: Int, salt: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(4 + 4 + salt.size)
        DataOutputStream(out).use { dos ->
            dos.write(MAGIC)
            dos.writeInt(iterations)
            dos.write(salt)
        }
        return out.toByteArray()
    }
}
