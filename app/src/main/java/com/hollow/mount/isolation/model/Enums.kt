package com.hollow.mount.isolation.model

enum class IsolationMode(
    val title: String,
    val description: String,
    val badge: String
) {
    SHARED_WORKSPACE(
        title = "Hollow Drive (Default)",
        description = "Connects this app to Hollow Drive — the default shared virtual storage and gallery used across isolated apps.",
        badge = "Hollow Drive"
    ),
    SANDBOX_REDIRECT(
        title = "Separate App Drive",
        description = "Assigns this app its own Separate Drive that appears below Hollow Drive in Files like an SD card.",
        badge = "Separate Drive"
    ),
    FAKE_EMPTY(
        title = "Blank Gallery",
        description = "Shows an empty gallery and folder list so your personal media stays unseen.",
        badge = "Blank Gallery"
    ),
    READ_ONLY(
        title = "View Only",
        description = "Stops the app from creating extra clutter or hidden folders on your phone.",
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
 * Unlock policy for the dm-crypt encrypted Hollow Mount container.
 * Note: After a device reboot, PIN / manual unlock is ALWAYS required regardless of mode.
 */
enum class EncryptedVaultUnlockMode(
    val title: String,
    val subtitle: String
) {
    AUTO_ON_APP_OPEN(
        title = "Auto-Unlock on App Open",
        subtitle = "Unlocks automatically (~80ms) when an isolated app opens. Still requires PIN/manual unlock after reboot."
    ),
    MANUAL_PIN_SESSION(
        title = "Manual / PIN Session Unlock",
        subtitle = "Stays locked until you manually unlock with your Recovery PIN/Passphrase inside Hollow Mount."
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

