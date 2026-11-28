<div align="center">

# Hollow Mount

**Per-app storage isolation, virtual drives, and an optional 32 GB AES-256-XTS encrypted vault for Android 10–16.**

*Keep personal photos, downloads, and documents completely invisible to social and messaging apps—while giving isolated apps a clean, native-speed workspace of their own.*

[![Latest Release](https://img.shields.io/github/v/release/iArshman/hollow-mount?style=flat-square&label=Latest%20Release&color=111111)](https://github.com/iArshman/hollow-mount/releases/latest)
![Android](https://img.shields.io/badge/Android-10%20--%2016%20(API%2029--36)-111111?style=flat-square&logo=android&logoColor=white)
![Material 3](https://img.shields.io/badge/UI-Material%203%20Expressive-111111?style=flat-square)
![Crypto](https://img.shields.io/badge/Vault-AES--256--XTS%20%2B%20AES--256--GCM-111111?style=flat-square)
![Framework](https://img.shields.io/badge/Engine-LSPosed%20%2B%20Root%20Mount-111111?style=flat-square)

[**Download Latest APK**](https://github.com/iArshman/hollow-mount/releases/latest) · [**All Releases**](https://github.com/iArshman/hollow-mount/releases)

</div>

---

## Why Hollow Mount?

Modern Android apps routinely demand broad media and storage access just to share a photo or save a file—exposing your personal camera roll, downloads, and private documents while cluttering `/storage/emulated/0` with stray folders.

**Hollow Mount** intercepts storage and gallery access per app and redirects it into an isolated off-grid container:

- **Invisible to System Gallery & Unisolated Apps:** Vault files reside outside `/storage/emulated/0`, preventing Google Photos, stock galleries, and non-isolated apps from indexing or browsing them.
- **Zero-Leak Media Handling:** Native thumbnail previews for images and videos, real header-based MIME handling on import, and automatic filtering of clutter folders from in-app galleries.
- **Survives App Updates & Reinstalls:** Vault workspaces are stored independently outside standard app data directories.

---

## Key Features

### 1. Granular Per-App Isolation Modes
Configure exact storage behavior independently for each app:

| Mode | Behavior | Best For |
| :--- | :--- | :--- |
| **Hollow Workspace** | Connects the app to shared `Hollow_Drive` storage and gallery—only files inside Hollow Drive are visible. | Messaging & social apps sharing media safely |
| **Per-App Sandbox** | Gives the app its own dedicated virtual drive with zero cross-app visibility. | Sensitive apps needing strict per-app separation |
| **Blank Gallery** | Returns empty media cursors and empty media folders while allowing normal app operation. | Apps that demand photo permissions but shouldn't see your media |
| **Read-Only** | Allows reads inside the sandbox while blocking stray writes and root folder pollution. | Keeping shared storage clean |

### 2. Optional 32 GB Encrypted Hollow Mount (`dm-crypt` AES-256-XTS)
- **Whole-Container Encryption:** Store your entire Hollow Drive inside a sparse kernel `dm-crypt` (`AES-256-XTS`) encrypted ext4 container that uses space dynamically as you add files.
- **1-Tap Lock & Unlock:** Lock or unlock directly from the Home dashboard card with passphrase recovery protection.
- **Safe Folder (AES-256-GCM):** Independent PIN-derived encryption locker inside Hollow Files for sensitive photos, videos, and documents.

### 3. Built-in Hollow Files & Media Hub
- Browse **Hollow Drive**, per-app **Separate Drives**, and **Phone Storage** side by side with fast copy/move into isolated drives.
- Category breakdowns for Images, Videos, Audio, Documents, Archives (ZIP), and Apps (APKs), plus built-in compression/extraction and native Android sharing.

### 4. Built-in Release Updater & Notifications
- Automatically checks this repository for new official releases and notifies you when a newer version is published.

---

## Requirements & Setup

- **Android Version:** Android 10 – 16 (API 29 – 36)
- **Root Environment:** Magisk, KernelSU, or APatch
- **Xposed Framework:** Active LSPosed / Vector fork with Zygisk enabled

### Quick Start
1. Download and install the latest APK from [**Releases**](https://github.com/iArshman/hollow-mount/releases/latest).
2. Complete the **Getting Started** setup to grant **All Files Access**, **Notifications**, and **Root (`su`)**.
3. Enable **Hollow Mount** inside **LSPosed / Vector Manager** and select your target apps in the module scope.
4. Add apps in **Hollow Mount → Isolated Apps**, choose their isolation mode, and force-stop/reopen the target app.
