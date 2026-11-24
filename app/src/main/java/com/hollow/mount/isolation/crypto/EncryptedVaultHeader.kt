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
 * Kernel `dm-crypt` cipher/sector profile persisted inside the authenticated `HLV2` recovery header
 * so unlock & post-uninstall recovery always mount with the exact cipher and sector geometry used
 * during container creation.
 */
enum class DmCryptProfile(
    val id: Byte,
    val cipherSpec: String,
    val keyBytes: Int,
    val extraArgs: List<String>,
    val displayCipher: String
) {
    XTS_4K_DISCARD(1, "aes-xts-plain64", 64, listOf("2", "sector_size:4096", "allow_discards"), "AES-256-XTS (4K)"),
    XTS_4K(2, "aes-xts-plain64", 64, listOf("1", "sector_size:4096"), "AES-256-XTS (4K)"),
    XTS_512_DISCARD(3, "aes-xts-plain64", 64, listOf("1", "allow_discards"), "AES-256-XTS"),
    XTS_512(4, "aes-xts-plain64", 64, emptyList(), "AES-256-XTS"),
    CBC_ESSIV_4K(5, "aes-cbc-essiv:sha256", 32, listOf("1", "sector_size:4096"), "AES-256-CBC-ESSIV"),
    CBC_ESSIV_512(6, "aes-cbc-essiv:sha256", 32, emptyList(), "AES-256-CBC-ESSIV");

    companion object {
        fun fromId(id: Int): DmCryptProfile =
            entries.firstOrNull { it.id.toInt() == id } ?: XTS_512_DISCARD
    }
}

data class UnsealedVaultKey(
    val masterKey: ByteArray,
    val profile: DmCryptProfile
)

/**
 * Dual-slot key envelope for the dm-crypt Hollow Mount container.
 *
 * Slot 1 (Recovery Header — `/data/local/.hollow_vault.hdr`):
 *   Binary authenticated layout (`HLV2`, backwards-compatible with `HLV1`):
 *     - Magic: 4 bytes (`H`, `L`, `V`, `2`)
 *     - Profile ID: 1 byte ([DmCryptProfile.id]) — authenticated via GCM AAD
 *     - PBKDF2 iterations: 4-byte big-endian int (default 200,000)
 *     - Salt: 16 random bytes
 *     - GCM IV: 12 random bytes
 *     - Wrapped key length: 2-byte unsigned short (80 bytes = 64-byte master key + 16-byte GCM tag)
 *     - AES-256-GCM ciphertext of the 512-bit dm-crypt master key
 *   Survives app uninstall, data wipe, or ROM reflash — entering the Recovery Passphrase unlocks
 *   the exact same master key and dm-crypt profile.
 *
 * Slot 2 (Hardware Keystore Fast-Unlock Cache — app-private SharedPreferences):
 *   Wraps the same 512-bit master key using [KeystoreMasterKeyProvider] (`hollow_dm_container_v1`)
 *   for fast (~80ms) auto-unlock during an already-authenticated boot session.
 */
object EncryptedVaultHeader {

    const val MASTER_KEY_BYTES = 64 // 512-bit key for aes-xts-plain64 (first 32 bytes used for CBC-ESSIV)
    const val DEFAULT_PBKDF2_ITERATIONS = 200_000

    private val MAGIC_V1 = byteArrayOf('H'.code.toByte(), 'L'.code.toByte(), 'V'.code.toByte(), '1'.code.toByte())
    private val MAGIC_V2 = byteArrayOf('H'.code.toByte(), 'L'.code.toByte(), 'V'.code.toByte(), '2'.code.toByte())
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private const val KEYSTORE_ALIAS = "hollow_dm_container_v1"
    private const val PREF_FILE = "hollow_dm_vault_keystore_slot"
    private const val KEY_WRAPPED_SLOT = "keystore_wrapped_xts_key"
    private const val KEY_PROFILE_ID = "keystore_dm_profile_id"
    private const val KEY_UNLOCKED_BOOT_ID = "last_unlocked_boot_id"

    private val secureRandom = SecureRandom()

    fun generateMasterKey(): ByteArray = ByteArray(MASTER_KEY_BYTES).also { secureRandom.nextBytes(it) }

    fun toHex(key: ByteArray, lengthBytes: Int = key.size): String {
        val len = lengthBytes.coerceIn(0, key.size)
        val hexChars = CharArray(len * 2)
        val digits = "0123456789abcdef"
        for (i in 0 until len) {
            val v = key[i].toInt() and 0xFF
            hexChars[i * 2] = digits[v ushr 4]
            hexChars[i * 2 + 1] = digits[v and 0x0F]
        }
        return String(hexChars)
    }

    /**
     * Wraps [masterKey] (64 bytes) and [profile] with [passphrase] into the portable `HLV2` recovery header.
     */
    fun sealRecoveryHeader(
        masterKey: ByteArray,
        passphrase: CharArray,
        profile: DmCryptProfile = DmCryptProfile.XTS_4K_DISCARD,
        iterations: Int = DEFAULT_PBKDF2_ITERATIONS
    ): ByteArray {
        require(masterKey.size == MASTER_KEY_BYTES) { "Master key must be $MASTER_KEY_BYTES bytes" }
        require(passphrase.size >= 4) { "Passphrase / PIN must be at least 4 characters" }

        val salt = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { secureRandom.nextBytes(it) }
        val kek = deriveKek(passphrase, salt, iterations)
        try {
            val aad = buildAadV2(profile.id, iterations, salt)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(kek, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(aad)
            val ciphertext = cipher.doFinal(masterKey)

            val out = ByteArrayOutputStream(4 + 1 + 4 + SALT_BYTES + IV_BYTES + 2 + ciphertext.size)
            DataOutputStream(out).use { dos ->
                dos.write(MAGIC_V2)
                dos.writeByte(profile.id.toInt())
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
     * Unwraps the 64-byte dm-crypt master key and [DmCryptProfile] from a portable `HLV1`/`HLV2`
     * recovery header using [passphrase].
     * Throws [GeneralSecurityException] if the passphrase is wrong or the header was tampered with.
     */
    fun openRecoveryHeaderWithProfile(headerBytes: ByteArray, passphrase: CharArray): UnsealedVaultKey {
        if (headerBytes.size < 4 + 4 + SALT_BYTES + IV_BYTES + 2 + MASTER_KEY_BYTES + 16) {
            throw GeneralSecurityException("Recovery header is truncated")
        }
        val dis = DataInputStream(ByteArrayInputStream(headerBytes))
        val magic = ByteArray(4).also { dis.readFully(it) }
        val isV2 = when {
            magic.contentEquals(MAGIC_V2) -> true
            magic.contentEquals(MAGIC_V1) -> false
            else -> throw GeneralSecurityException("Invalid Hollow Vault header magic")
        }

        val profileIdByte: Byte = if (isV2) {
            if (headerBytes.size < 4 + 1 + 4 + SALT_BYTES + IV_BYTES + 2 + MASTER_KEY_BYTES + 16) {
                throw GeneralSecurityException("Recovery header v2 is truncated")
            }
            dis.readByte()
        } else {
            DmCryptProfile.XTS_512_DISCARD.id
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
            val aad = if (isV2) buildAadV2(profileIdByte, iterations, salt) else buildAadV1(iterations, salt)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(kek, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(aad)
            val plainKey = cipher.doFinal(ciphertext)
            if (plainKey.size != MASTER_KEY_BYTES) {
                plainKey.fill(0)
                throw GeneralSecurityException("Recovered key has wrong length")
            }
            UnsealedVaultKey(plainKey, DmCryptProfile.fromId(profileIdByte.toInt()))
        } finally {
            kek.fill(0)
        }
    }

    /** Backwards-compatible helper returning only the 64-byte master key. */
    fun openRecoveryHeader(headerBytes: ByteArray, passphrase: CharArray): ByteArray {
        return openRecoveryHeaderWithProfile(headerBytes, passphrase).masterKey
    }

    fun saveKeystoreSlot(
        context: Context,
        masterKey: ByteArray,
        profile: DmCryptProfile = DmCryptProfile.XTS_4K_DISCARD
    ): Boolean {
        return try {
            val wrapped = KeystoreMasterKeyProvider(KEYSTORE_ALIAS).wrap(masterKey)
            val b64 = Base64.encodeToString(wrapped, Base64.NO_WRAP)
            context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_WRAPPED_SLOT, b64)
                .putInt(KEY_PROFILE_ID, profile.id.toInt())
                .commit()
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun loadKeystoreSlotWithProfile(context: Context): UnsealedVaultKey? {
        return try {
            val prefs = context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
            val b64 = prefs.getString(KEY_WRAPPED_SLOT, null) ?: return null
            val profileId = prefs.getInt(KEY_PROFILE_ID, DmCryptProfile.XTS_512_DISCARD.id.toInt())
            val wrapped = Base64.decode(b64, Base64.NO_WRAP)
            val key = KeystoreMasterKeyProvider(KEYSTORE_ALIAS).unwrap(wrapped)
            if (key.size == MASTER_KEY_BYTES) {
                UnsealedVaultKey(key, DmCryptProfile.fromId(profileId))
            } else {
                key.fill(0)
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun getSavedProfile(context: Context): DmCryptProfile {
        val prefs = context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
        val id = prefs.getInt(KEY_PROFILE_ID, DmCryptProfile.XTS_4K_DISCARD.id.toInt())
        return DmCryptProfile.fromId(id)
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
            .remove(KEY_PROFILE_ID)
            .remove(KEY_UNLOCKED_BOOT_ID)
            .remove("manually_locked")
            .commit()
    }

    fun setManuallyLocked(context: Context, locked: Boolean) {
        context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
            .edit()
            .putBoolean("manually_locked", locked)
            .commit()
    }

    fun isManuallyLocked(context: Context): Boolean {
        return context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
            .getBoolean("manually_locked", false)
    }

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

    private fun buildAadV1(iterations: Int, salt: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(4 + 4 + salt.size)
        DataOutputStream(out).use { dos ->
            dos.write(MAGIC_V1)
            dos.writeInt(iterations)
            dos.write(salt)
        }
        return out.toByteArray()
    }

    private fun buildAadV2(profileId: Byte, iterations: Int, salt: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(4 + 1 + 4 + salt.size)
        DataOutputStream(out).use { dos ->
            dos.write(MAGIC_V2)
            dos.writeByte(profileId.toInt())
            dos.writeInt(iterations)
            dos.write(salt)
        }
        return out.toByteArray()
    }
}
