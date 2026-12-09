package com.hollow.mount.isolation.model

import android.content.Context

/** Monochromatic dark background surface preset: Standard Play-Store charcoal vs true AMOLED black. */
enum class DarkThemeSurface(val title: String, val subtitle: String) {
    NORMAL_DARK("Standard Dark", "Play Store neutral grey (#1F1F1F) for LCD & everyday clarity"),
    AMOLED("AMOLED Black", "True pitch black (#000000) for OLED displays");

    companion object {
        fun fromStoredName(raw: String?): DarkThemeSurface {
            return entries.firstOrNull { it.name == raw } ?: NORMAL_DARK
        }
    }
}

/** Manager-wide switches shown in Settings and TopAppBar. */
data class AppSettings(
    /** Master switch for the root-only volume features (attach, detach, seal). */
    val rootVolumesEnabled: Boolean = false,
    /** Seal (encrypt and wipe) a volume whenever it is detached. */
    val encryptVolumesAtRest: Boolean = true,
    /** Material 3 Pro Dark Theme toggle (enabled by default). */
    val darkTheme: Boolean = true,
    /** Monochromatic dark surface variant (Standard Dark charcoal vs AMOLED pitch black). */
    val darkThemeSurface: DarkThemeSurface = DarkThemeSurface.NORMAL_DARK,
    /** Material You Dynamic Color on Android 12+. */
    val dynamicColor: Boolean = false,
    /** Selected Hollow Mount launcher icon style (kept minimal on main). */
    val hollowIconTheme: HollowIconTheme = HollowIconTheme.OBSIDIAN_MINIMAL,
    /** Custom name for the root Hollow Mount folder on /data/local/<customDriveName>. */
    val customDriveName: String = IsolationRuleManager.DEFAULT_BASE_FOLDER_NAME,
    /** Whether Hollow Mount's launcher icon is hidden from the home screen launcher. */
    val hideAppFromLauncher: Boolean = false,
    /** Whether whole-vault kernel dm-crypt (AES-256-XTS) container mode is active. */
    val encryptedContainerEnabled: Boolean = false,
    /** Unlock behavior: Auto-Unlock on App Open vs Manual / PIN Session Unlock (reboot always locks). */
    val encryptedContainerUnlockMode: EncryptedVaultUnlockMode = EncryptedVaultUnlockMode.AUTO_ON_APP_OPEN,
    /** Maximum logical ceiling (in GB) of the sparse encrypted ext4 container (default 32 GB). */
    val encryptedContainerSizeGb: Int = 32,
    /** Whether the user has completed the initial Getting Started & permissions walkthrough. */
    val onboardingCompleted: Boolean = false,
    /** Expose Hollow_Drive/Portal directly inside shared storage (/storage/emulated/0/<portalFolderRelativePath>). */
    val portalFolderEnabled: Boolean = false,
    /** Relative path inside /storage/emulated/0/ for the direct Storage Portal Folder. */
    val portalFolderRelativePath: String = SettingsStore.DEFAULT_PORTAL_REL_PATH,
    /** Keep .nomedia inside the Portal subfolder so system Gallery hides portal media while apps read/write directly. */
    val portalHideFromGallery: Boolean = true
)

object SettingsStore {
    private const val FILE = "isovault_settings"
    private const val K_ROOT = "root_volumes_enabled"
    private const val K_ENCRYPT = "encrypt_volumes_at_rest"
    private const val K_DARK = "dark_theme_v2"
    private const val K_DARK_SURFACE = "dark_theme_surface_v1"
    private const val K_DYNAMIC = "dynamic_color"
    private const val K_HOLLOW_ICON_THEME = "hollow_icon_theme"
    private const val K_CUSTOM_DRIVE_NAME = "custom_drive_name"
    private const val K_HIDE_APP = "hide_app_from_launcher"
    private const val K_ENC_CONTAINER_ENABLED = "encrypted_container_enabled"
    private const val K_ENC_CONTAINER_UNLOCK_MODE = "encrypted_container_unlock_mode"
    private const val K_ENC_CONTAINER_SIZE_GB = "encrypted_container_size_gb"
    private const val K_ONBOARDING_COMPLETED = "onboarding_completed_v1"
    private const val K_PORTAL_ENABLED = "portal_folder_enabled_v1"
    private const val K_PORTAL_REL_PATH = "portal_folder_rel_path_v1"
    private const val K_PORTAL_HIDE_GALLERY = "portal_hide_from_gallery_v1"

    const val DEFAULT_PORTAL_REL_PATH = "Hollow_Portal"

    fun sanitizePortalRelativePath(raw: String?): String {
        val norm = (raw ?: "").replace("\\", "/").replace("\u0000", "").trim()
        val parts = ArrayList<String>()
        for (seg in norm.split('/')) {
            val cleaned = seg.trim()
            when (cleaned) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
                else -> parts.add(cleaned)
            }
        }
        val joined = parts.joinToString("/")
        if (joined.isBlank()) return DEFAULT_PORTAL_REL_PATH
        val lower = joined.lowercase()
        if (lower == "android" ||
            lower.startsWith("android/") ||
            lower == ".thumbnails" ||
            lower == "lost+found"
        ) {
            return DEFAULT_PORTAL_REL_PATH
        }
        return joined
    }

    fun shouldHidePortalFromGallery(context: Context): Boolean {
        val s = load(context)
        return !(s.portalFolderEnabled && !s.portalHideFromGallery)
    }

    fun load(context: Context): AppSettings {
        val p = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val activeVaultFolder = IsolationRuleManager.getActiveBaseFolderName(context)
        val storedDriveName = p.getString(K_CUSTOM_DRIVE_NAME, null)
            ?.takeIf { it.isNotBlank() && it != "Hollow Drive" }
            ?: activeVaultFolder
        if (storedDriveName != activeVaultFolder) {
            IsolationRuleManager.updateActiveBaseFolderNameInMemory(storedDriveName)
        }
        val onboardingDone = if (p.contains(K_ONBOARDING_COMPLETED)) {
            p.getBoolean(K_ONBOARDING_COMPLETED, false)
        } else {
            val hasPriorSettings = p.all.isNotEmpty()
            val hasPriorRules = runCatching {
                context.getSharedPreferences("isovault_isolation_rules", Context.MODE_PRIVATE).all.isNotEmpty()
            }.getOrDefault(false)
            val isExistingInstall = hasPriorSettings || hasPriorRules
            if (isExistingInstall) {
                p.edit().putBoolean(K_ONBOARDING_COMPLETED, true).commit()
            }
            isExistingInstall
        }
        return AppSettings(
            rootVolumesEnabled = p.getBoolean(K_ROOT, false),
            encryptVolumesAtRest = p.getBoolean(K_ENCRYPT, true),
            darkTheme = p.getBoolean(K_DARK, true),
            darkThemeSurface = DarkThemeSurface.fromStoredName(p.getString(K_DARK_SURFACE, null)),
            dynamicColor = p.getBoolean(K_DYNAMIC, false),
            hollowIconTheme = HollowIconTheme.OBSIDIAN_MINIMAL,
            customDriveName = storedDriveName,
            hideAppFromLauncher = p.getBoolean(K_HIDE_APP, false),
            encryptedContainerEnabled = p.getBoolean(K_ENC_CONTAINER_ENABLED, false),
            encryptedContainerUnlockMode = EncryptedVaultUnlockMode.fromStoredName(
                p.getString(K_ENC_CONTAINER_UNLOCK_MODE, null)
            ),
            encryptedContainerSizeGb = p.getInt(K_ENC_CONTAINER_SIZE_GB, 32).coerceIn(4, 128),
            onboardingCompleted = onboardingDone,
            portalFolderEnabled = p.getBoolean(K_PORTAL_ENABLED, false),
            portalFolderRelativePath = sanitizePortalRelativePath(p.getString(K_PORTAL_REL_PATH, DEFAULT_PORTAL_REL_PATH)),
            portalHideFromGallery = p.getBoolean(K_PORTAL_HIDE_GALLERY, true)
        )
    }

    fun save(context: Context, settings: AppSettings) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putBoolean(K_ROOT, settings.rootVolumesEnabled)
            .putBoolean(K_ENCRYPT, settings.encryptVolumesAtRest)
            .putBoolean(K_DARK, settings.darkTheme)
            .putString(K_DARK_SURFACE, settings.darkThemeSurface.name)
            .putBoolean(K_DYNAMIC, settings.dynamicColor)
            .putString(K_HOLLOW_ICON_THEME, settings.hollowIconTheme.name)
            .putString(K_CUSTOM_DRIVE_NAME, settings.customDriveName)
            .putBoolean(K_HIDE_APP, settings.hideAppFromLauncher)
            .putBoolean(K_ENC_CONTAINER_ENABLED, settings.encryptedContainerEnabled)
            .putString(K_ENC_CONTAINER_UNLOCK_MODE, settings.encryptedContainerUnlockMode.name)
            .putInt(K_ENC_CONTAINER_SIZE_GB, settings.encryptedContainerSizeGb)
            .putBoolean(K_ONBOARDING_COMPLETED, settings.onboardingCompleted)
            .putBoolean(K_PORTAL_ENABLED, settings.portalFolderEnabled)
            .putString(K_PORTAL_REL_PATH, sanitizePortalRelativePath(settings.portalFolderRelativePath))
            .putBoolean(K_PORTAL_HIDE_GALLERY, settings.portalHideFromGallery)
            .commit()
    }
}
