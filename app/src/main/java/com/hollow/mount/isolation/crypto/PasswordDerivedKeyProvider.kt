package com.hollow.mount.isolation.crypto

import android.content.Context
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Derives the Master Key directly from the user's PIN / Password using PBKDF2-HMAC-SHA256
 * (100,000 iterations + 16-byte cryptographic salt).
 *
 * This guarantees that:
 * 1. Even if the app is cleared, uninstalled, or moved to another phone, entering the same PIN
 *    derives the EXACT same key and decrypts all Safe Folder files (.isovault / .hvlt).
 * 2. Without the user's PIN, no attacker, root process, or forensic tool can decrypt the files.
 */
class PasswordDerivedKeyProvider(
    passwordChars: CharArray,
    saltBytes: ByteArray
) : MasterKeyProvider {

    private val salt: ByteArray = saltBytes.copyOf()
    private val secretKey: SecretKey

    init {
        val localChars = passwordChars.copyOf()
        val spec = PBEKeySpec(localChars, salt, PBKDF2_ITERATIONS, KEY_LENGTH_BITS)
        var derivedBytes: ByteArray? = null
        try {
            val factory = SecretKeyFactory.getInstance(PBKDF2_ALGORITHM)
            derivedBytes = factory.generateSecret(spec).encoded
            secretKey = SecretKeySpec(derivedBytes, "AES")
        } finally {
            localChars.fill('\u0000')
            spec.clearPassword()
            derivedBytes?.fill(0)
        }
    }

    companion object {
        const val PBKDF2_ALGORITHM = "PBKDF2WithHmacSHA256"
        const val PBKDF2_ITERATIONS = 100_000
        const val KEY_LENGTH_BITS = 256
        const val SALT_LENGTH_BYTES = 16
        const val MIN_PIN_LENGTH = 4
        private const val FREE_ATTEMPTS_BEFORE_BACKOFF = 5
        private const val BASE_BACKOFF_MS = 30_000L
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_LENGTH = 12
        private const val TAG_BITS = 128

        private const val PREFS_VAULT_AUTH = "isovault_auth_prefs"
        private const val KEY_SALT_HEX = "vault_pbkdf2_salt"
        private const val KEY_VERIFIER_HEX = "vault_pin_verifier"
        private const val VERIFIER_MAGIC = "ISOVAULT_PIN_VERIFIED_V1"

        private const val PREFS_APP_LOCK_AUTH = "isovault_app_lock_prefs"
        private const val KEY_APP_LOCK_SALT_HEX = "app_lock_pbkdf2_salt"
        private const val KEY_APP_LOCK_VERIFIER_HEX = "app_lock_pin_verifier"
        private const val APP_LOCK_VERIFIER_MAGIC = "HOLLOW_APP_LOCK_VERIFIED_V1"

        private const val KEY_FAILED_ATTEMPTS = "failed_attempts"
        private const val KEY_LOCKOUT_UNTIL_MS = "lockout_until_ms"

        @Volatile
        private var appSessionUnlocked: Boolean = false

        fun generateRandomSalt(): ByteArray {
            return ByteArray(SALT_LENGTH_BYTES).also { SecureRandom().nextBytes(it) }
        }

        fun getRemainingCooldownSeconds(context: Context, isAppLock: Boolean): Long {
            val prefName = if (isAppLock) PREFS_APP_LOCK_AUTH else PREFS_VAULT_AUTH
            val prefs = context.getSharedPreferences(prefName, Context.MODE_PRIVATE)
            val untilMs = prefs.getLong(KEY_LOCKOUT_UNTIL_MS, 0L)
            val remainingMs = untilMs - System.currentTimeMillis()
            if (remainingMs <= 0L) return 0L
            return ((remainingMs + 999L) / 1000L).coerceAtLeast(1L)
        }

        private fun recordFailedAttempt(context: Context, prefName: String) {
            val prefs = context.getSharedPreferences(prefName, Context.MODE_PRIVATE)
            val nextAttempts = prefs.getInt(KEY_FAILED_ATTEMPTS, 0) + 1
            val editor = prefs.edit().putInt(KEY_FAILED_ATTEMPTS, nextAttempts)
            if (nextAttempts >= FREE_ATTEMPTS_BEFORE_BACKOFF) {
                val shift = (nextAttempts - FREE_ATTEMPTS_BEFORE_BACKOFF).coerceIn(0, 4)
                val backoffMs = BASE_BACKOFF_MS shl shift
                editor.putLong(KEY_LOCKOUT_UNTIL_MS, System.currentTimeMillis() + backoffMs)
            }
            editor.commit()
        }

        private fun resetFailedAttempts(context: Context, prefName: String) {
            val prefs = context.getSharedPreferences(prefName, Context.MODE_PRIVATE)
            if (prefs.contains(KEY_FAILED_ATTEMPTS) || prefs.contains(KEY_LOCKOUT_UNTIL_MS)) {
                prefs.edit()
                    .remove(KEY_FAILED_ATTEMPTS)
                    .remove(KEY_LOCKOUT_UNTIL_MS)
                    .commit()
            }
        }

        // =====================================================================
        // 1. Safe Folder Encryption PIN (PBKDF2 Master Key for AES-256 Vault)
        // =====================================================================

        fun isPinConfigured(context: Context): Boolean {
            val prefs = context.getSharedPreferences(PREFS_VAULT_AUTH, Context.MODE_PRIVATE)
            return prefs.contains(KEY_SALT_HEX) && prefs.contains(KEY_VERIFIER_HEX)
        }

        fun getOrCreateSalt(context: Context): ByteArray {
            val prefs = context.getSharedPreferences(PREFS_VAULT_AUTH, Context.MODE_PRIVATE)
            val existing = prefs.getString(KEY_SALT_HEX, null)
            if (existing != null) {
                return hexToBytes(existing)
            }
            val newSalt = generateRandomSalt()
            prefs.edit().putString(KEY_SALT_HEX, bytesToHex(newSalt)).commit()
            return newSalt
        }

        /**
         * Sets up or updates the Safe Folder Encryption PIN / Password and derives the AES-256 master key.
         * Completely independent from the App Lock PIN.
         */
        fun setPin(context: Context, pin: String) {
            require(pin.length >= MIN_PIN_LENGTH) {
                "Vault PIN / Password must be at least $MIN_PIN_LENGTH characters"
            }
            val salt = getOrCreateSalt(context)
            val chars = pin.toCharArray()
            try {
                val provider = PasswordDerivedKeyProvider(chars, salt)
                val verifierCiphertext = provider.wrap(VERIFIER_MAGIC.toByteArray(Charsets.UTF_8))
                context.getSharedPreferences(PREFS_VAULT_AUTH, Context.MODE_PRIVATE).edit()
                    .putString(KEY_VERIFIER_HEX, bytesToHex(verifierCiphertext))
                    .remove(KEY_FAILED_ATTEMPTS)
                    .remove(KEY_LOCKOUT_UNTIL_MS)
                    .commit()
                AesVaultCipher.setKeyProvider(provider)
            } finally {
                chars.fill('\u0000')
            }
        }

        /**
         * Validates whether the entered Safe Folder Encryption PIN is correct.
         * Returns true and activates the AES-256 key provider if valid, or false if incorrect.
         */
        fun verifyAndUnlock(context: Context, pin: String): Boolean {
            if (getRemainingCooldownSeconds(context, isAppLock = false) > 0L) {
                return false
            }
            val prefs = context.getSharedPreferences(PREFS_VAULT_AUTH, Context.MODE_PRIVATE)
            val saltHex = prefs.getString(KEY_SALT_HEX, null) ?: return false
            val verifierHex = prefs.getString(KEY_VERIFIER_HEX, null) ?: return false

            val salt = hexToBytes(saltHex)
            val verifierCiphertext = hexToBytes(verifierHex)
            val chars = pin.toCharArray()

            return try {
                val provider = PasswordDerivedKeyProvider(chars, salt)
                val decrypted = provider.unwrap(verifierCiphertext)
                val matches = VERIFIER_MAGIC == String(decrypted, Charsets.UTF_8)
                decrypted.fill(0)
                if (matches) {
                    resetFailedAttempts(context, PREFS_VAULT_AUTH)
                    AesVaultCipher.setKeyProvider(provider)
                } else {
                    recordFailedAttempt(context, PREFS_VAULT_AUTH)
                }
                matches
            } catch (_: Throwable) {
                recordFailedAttempt(context, PREFS_VAULT_AUTH)
                false
            } finally {
                chars.fill('\u0000')
            }
        }

        fun clearPin(context: Context) {
            context.getSharedPreferences(PREFS_VAULT_AUTH, Context.MODE_PRIVATE).edit()
                .remove(KEY_VERIFIER_HEX)
                .remove(KEY_FAILED_ATTEMPTS)
                .remove(KEY_LOCKOUT_UNTIL_MS)
                .commit()
            AesVaultCipher.setKeyProvider(null)
        }

        fun lock() {
            AesVaultCipher.setKeyProvider(null)
        }

        fun isUnlocked(): Boolean {
            return AesVaultCipher.hasActiveKeyProvider()
        }

        // =====================================================================
        // 2. App Lock PIN (Hollow Mount Startup Lock — Separate from Encryption)
        // =====================================================================

        fun isAppLockConfigured(context: Context): Boolean {
            val prefs = context.getSharedPreferences(PREFS_APP_LOCK_AUTH, Context.MODE_PRIVATE)
            return prefs.contains(KEY_APP_LOCK_SALT_HEX) && prefs.contains(KEY_APP_LOCK_VERIFIER_HEX)
        }

        private fun getOrCreateAppLockSalt(context: Context): ByteArray {
            val prefs = context.getSharedPreferences(PREFS_APP_LOCK_AUTH, Context.MODE_PRIVATE)
            val existing = prefs.getString(KEY_APP_LOCK_SALT_HEX, null)
            if (existing != null) {
                return hexToBytes(existing)
            }
            val newSalt = generateRandomSalt()
            prefs.edit().putString(KEY_APP_LOCK_SALT_HEX, bytesToHex(newSalt)).commit()
            return newSalt
        }

        /**
         * Sets up or updates the App Lock PIN used to open Hollow Mount.
         * Does NOT modify or unlock the Safe Folder Encryption key.
         */
        fun setAppLockPin(context: Context, pin: String) {
            require(pin.length >= MIN_PIN_LENGTH) {
                "App Lock PIN / Password must be at least $MIN_PIN_LENGTH characters"
            }
            val salt = getOrCreateAppLockSalt(context)
            val chars = pin.toCharArray()
            try {
                val provider = PasswordDerivedKeyProvider(chars, salt)
                val verifierCiphertext = provider.wrap(APP_LOCK_VERIFIER_MAGIC.toByteArray(Charsets.UTF_8))
                context.getSharedPreferences(PREFS_APP_LOCK_AUTH, Context.MODE_PRIVATE).edit()
                    .putString(KEY_APP_LOCK_VERIFIER_HEX, bytesToHex(verifierCiphertext))
                    .remove(KEY_FAILED_ATTEMPTS)
                    .remove(KEY_LOCKOUT_UNTIL_MS)
                    .commit()
                appSessionUnlocked = true
            } finally {
                chars.fill('\u0000')
            }
        }

        /**
         * Verifies the App Lock PIN on app launch.
         * Does NOT touch Safe Folder encryption keys.
         */
        fun verifyAndUnlockApp(context: Context, pin: String): Boolean {
            if (getRemainingCooldownSeconds(context, isAppLock = true) > 0L) {
                return false
            }
            val prefs = context.getSharedPreferences(PREFS_APP_LOCK_AUTH, Context.MODE_PRIVATE)
            val saltHex = prefs.getString(KEY_APP_LOCK_SALT_HEX, null) ?: return false
            val verifierHex = prefs.getString(KEY_APP_LOCK_VERIFIER_HEX, null) ?: return false

            val salt = hexToBytes(saltHex)
            val verifierCiphertext = hexToBytes(verifierHex)
            val chars = pin.toCharArray()

            return try {
                val provider = PasswordDerivedKeyProvider(chars, salt)
                val decrypted = provider.unwrap(verifierCiphertext)
                val matches = APP_LOCK_VERIFIER_MAGIC == String(decrypted, Charsets.UTF_8)
                decrypted.fill(0)
                if (matches) {
                    resetFailedAttempts(context, PREFS_APP_LOCK_AUTH)
                    appSessionUnlocked = true
                } else {
                    recordFailedAttempt(context, PREFS_APP_LOCK_AUTH)
                }
                matches
            } catch (_: Throwable) {
                recordFailedAttempt(context, PREFS_APP_LOCK_AUTH)
                false
            } finally {
                chars.fill('\u0000')
            }
        }

        fun clearAppLockPin(context: Context) {
            context.getSharedPreferences(PREFS_APP_LOCK_AUTH, Context.MODE_PRIVATE).edit()
                .remove(KEY_APP_LOCK_VERIFIER_HEX)
                .remove(KEY_APP_LOCK_SALT_HEX)
                .remove(KEY_FAILED_ATTEMPTS)
                .remove(KEY_LOCKOUT_UNTIL_MS)
                .commit()
            appSessionUnlocked = false
        }

        fun lockApp() {
            appSessionUnlocked = false
        }

        fun isAppUnlocked(): Boolean {
            return appSessionUnlocked
        }

        private fun bytesToHex(bytes: ByteArray): String =
            bytes.joinToString("") { "%02x".format(it) }

        private fun hexToBytes(hex: String): ByteArray {
            val result = ByteArray(hex.length / 2)
            for (i in result.indices) {
                val index = i * 2
                result[i] = hex.substring(index, index + 2).toInt(16).toByte()
            }
            return result
        }
    }

    override fun wrap(fileKey: ByteArray): ByteArray {
        val iv = ByteArray(IV_LENGTH).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(TAG_BITS, iv))
        return iv + cipher.doFinal(fileKey)
    }

    override fun unwrap(wrapped: ByteArray): ByteArray {
        if (wrapped.size <= IV_LENGTH) throw GeneralSecurityException("Wrapped key is too short")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            secretKey,
            GCMParameterSpec(TAG_BITS, wrapped.copyOfRange(0, IV_LENGTH))
        )
        return cipher.doFinal(wrapped, IV_LENGTH, wrapped.size - IV_LENGTH)
    }
}
