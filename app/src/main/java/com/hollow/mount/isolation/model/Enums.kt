package com.hollow.mount.isolation.model

enum class IsolationMode(
    val title: String,
    val description: String,
    val badge: String
) {
    SHARED_WORKSPACE(
        title = "Shared Private Drive (Default)",
        description = "Stores app files inside your main Private Drive, shared across isolated apps.",
        badge = "Private Drive"
    ),
    SANDBOX_REDIRECT(
        title = "Separate App Folder",
        description = "Gives this app its own isolated folder, separate from other apps.",
        badge = "Separate Folder"
    ),
    FAKE_EMPTY(
        title = "Empty Gallery",
        description = "Shows an empty gallery and folder list so your personal media stays hidden.",
        badge = "Empty Gallery"
    ),
    READ_ONLY(
        title = "View Only",
        description = "Stops the app from creating extra files or folders on your phone.",
        badge = "View Only"
    );

    companion object {
        fun fromStoredName(name: String?, fallback: IsolationMode = SHARED_WORKSPACE): IsolationMode {
            if (name.isNullOrBlank()) return fallback
            if (name == "ENCRYPTED_VAULT") return SANDBOX_REDIRECT
            return try {
                valueOf(name)
            } catch (_: Exception) {
                fallback
            }
        }
    }
}

enum class MountEngineStatus {
    ACTIVE_LSPOSED,
    STANDALONE_USERSPACE,
    ROOT_FUSE_ATTACHED,
    INACTIVE
}

/**
 * Selectable launcher icon styles for Hollow Mount.
 * Supports Android 12+ dynamic wallpaper-reactive colors and Android 13+ monochrome themed icons.
 */
enum class HollowIconTheme(
    val label: String,
    val subtitle: String,
    val aliasClassName: String?
) {
    DYNAMIC_MATERIAL_YOU(
        label = "Dynamic",
        subtitle = "Adapts to wallpaper & Material You",
        aliasClassName = null // Uses default MainActivity with drawable-v31 dynamic vectors + monochrome
    ),
    CYBER_ECLIPSE(
        label = "Cyber Cyan",
        subtitle = "Obsidian & electric cyan portal",
        aliasClassName = "com.hollow.mount.MainActivityCyberAlias"
    ),
    CRIMSON_VOID(
        label = "Crimson",
        subtitle = "Carbon black & crimson ring",
        aliasClassName = "com.hollow.mount.MainActivityCrimsonAlias"
    ),
    OBSIDIAN_MINIMAL(
        label = "Minimal",
        subtitle = "Stealth monochrome titanium",
        aliasClassName = "com.hollow.mount.MainActivityMinimalAlias"
    )
}

/**
 * Unlock policy for the encrypted Hollow Mount container.
 * Note: After a device reboot, PIN / manual unlock is ALWAYS required regardless of mode.
 */
enum class EncryptedVaultUnlockMode(
    val title: String,
    val subtitle: String
) {
    AUTO_ON_APP_OPEN(
        title = "Auto-unlock when apps open",
        subtitle = "Unlocks automatically in the background once you've entered your PIN after a restart."
    ),
    MANUAL_PIN_SESSION(
        title = "Always ask for password",
        subtitle = "Stays locked until you open Hollow Mount and unlock it manually."
    );

    companion object {
        fun fromStoredName(name: String?): EncryptedVaultUnlockMode {
            if (name.isNullOrBlank()) return AUTO_ON_APP_OPEN
            return try {
                valueOf(name)
            } catch (_: Exception) {
                AUTO_ON_APP_OPEN
            }
        }
    }
}

