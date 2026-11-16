<div align="center">

# Hollow Mount

**Per-app storage isolation, virtual drives, and an encrypted file vault for Android 10–16.**

*Keep personal photos, downloads, and documents completely invisible to social and messaging apps—while giving isolated apps a clean, native-speed workspace of their own.*

![Android](https://img.shields.io/badge/Android-10%20--%2016%20(API%2029--36)-111111?style=flat-square&logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-111111?style=flat-square&logo=kotlin&logoColor=white)
![Material 3](https://img.shields.io/badge/UI-Material%203%20OLED-111111?style=flat-square)
![Encryption](https://img.shields.io/badge/Crypto-AES--256--GCM-111111?style=flat-square)
![Framework](https://img.shields.io/badge/Engine-LSPosed%20%2B%20Root%20Mount-111111?style=flat-square)

</div>

---

## Why Hollow Mount?

Modern Android apps routinely demand broad media and storage access just to send a photo or save a file—exposing your personal camera roll, downloads, and private documents while cluttering `/storage/emulated/0` with unwanted folders.

**Hollow Mount** intercepts storage and gallery access per app and redirects it into an off-grid vault inside `/data/local/.HollowMount`:

- **Invisible to User 0 & System Gallery:** Vault files live outside `/storage/emulated/0`, preventing Google Photos, stock galleries, and unisolated apps from indexing or browsing them.
- **Survives App Uninstall:** Stored outside `/data/user/0/com.hollow.mount`, so reinstalling or updating Hollow Mount never wipes your vault data.
- **Zero-Duplicate Media Handling:** Native thumbnail decoding for images & videos, real file-header MIME sniffing on import, and automatic exclusion of `Sent/`, `Private/`, and `.Shared/` clutter from in-app gallery pickers.

---

## UI / UX Showcase

Crafted in **Jetpack Compose + Material 3** with an OLED monochrome palette, dynamic Material You support, and crisp **Plus Jakarta Sans** & **JetBrains Mono** typography.

<table>
  <tr>
    <td align="center" width="25%">
      <img src="docs/screenshots/ui_storage_isolate.jpg" alt="Storage Isolate Dashboard" width="220"/><br/>
      <sub><b>Storage Isolate</b><br/>1-tap per-app toggles, isolation mode badges & whitelist rules</sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/screenshots/ui_files_hub.jpg" alt="Hollow Files Browse Hub" width="220"/><br/>
      <sub><b>Hollow Files Hub</b><br/>Google Files-style category tiles, Safe Folder & drive switcher</sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/screenshots/ui_gallery_vault.jpg" alt="Isolated Gallery and Safe Folder" width="220"/><br/>
      <sub><b>Gallery & Safe Folder</b><br/>AES-256-GCM encrypted media grid & PIN-derived key unlock</sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/screenshots/ui_mount_terminal.jpg" alt="System and Mount Terminal" width="220"/><br/>
      <sub><b>Mount Terminal</b><br/>Live LSPosed/root health telemetry, mounts & boot script tools</sub>
    </td>
  </tr>
</table>

---

## Core Features

### 1. Granular Per-App Isolation Modes
Configure exact storage behavior independently for every installed app:

| Mode | Behavior | Best For |
| :--- | :--- | :--- |
| **Hollow Workspace** (`SHARED_WORKSPACE`) | Connects the app to shared `Hollow_Drive` storage and gallery—only files inside Hollow Drive are visible. | Messaging & social apps sharing media safely (WhatsApp, AyuGram, Snapchat) |
| **Per-App Sandbox** (`SANDBOX_REDIRECT`) | Gives the app its own isolated virtual drive under `Drives/<package>` with zero cross-app visibility. | Sensitive apps needing strict per-app storage separation |
| **Blank Gallery** (`FAKE_EMPTY`) | Returns empty `MediaStore` cursors and empty media folders while allowing normal app operation. | Apps that demand photo permissions but shouldn't see any media |
| **Read-Only** (`READ_ONLY`) | Allows reads inside the sandbox while blocking writes, `mkdir`, `rename`, and root folder pollution. | Preventing stray cache/tracker folders on storage |

### 2. Built-in Hollow Files & Media Gallery
- **Unified Storage Hub:** Browse **Hollow Drive**, per-app **Separate Drives**, and **Phone Storage (`/storage/emulated/0`)** in one place with instant copy/move into isolated drives.
- **Smart Media Categories:** Instant breakdowns for **Images, Videos, Audio, Documents, Archives (ZIP), and Apps (APKs)**.
- **Optimized Video & Image Previews:** Fast video frame thumbnails (`MediaMetadataRetriever`), zoomable lightbox, favorites, and album view.
- **Import Integrity:** Preserves and sniffs magic-byte file headers during import so WhatsApp, Telegram forks, and Snapchat never reject imported media as unsupported.
- **Full Archive & Sharing Tools:** Multi-select bulk operations, ZIP compress/extract with Zip-Slip traversal protection, rename, checksum inspection, and `FileProvider` sharing.

### 3. AES-256-GCM Safe Folder & Dual PIN Security
- **Separate Keys & PINs:** Dedicated **App Lock PIN** protects opening Hollow Mount itself, while an independent **Safe Folder PIN** derives a PBKDF2 + AES-256-GCM key to encrypt confidential notes, photos, and documents (`.isov`).
- **Cryptographic Persistence:** Because the encryption key is derived cleanly from your Safe Folder PIN + salt, your encrypted files remain recoverable across reinstalls.
- **Secure Shredder:** Overwrites and unlinks deleted sensitive files safely (with symlink-escape guards).

### 4. Privacy & Stealth Controls
- **System Picker Policy (`ALLOW` / `BLOCK`):** Either allow on-demand Android Photo Picker selections (atomically copied into the app's sandbox) or block system pickers altogether per app.
- **Anti-Leak Shielding:** Automatically swaps `MediaScannerConnection.scanFile`, `ACTION_MEDIA_SCANNER_SCAN_FILE`, and `ContentResolver.call("scan_file")` so system `MediaProvider` never indexes vault files.
- **Adaptive Launcher Icons & Stealth Name:** Switch home screen icons between **Dynamic Material You**, **Cyber Eclipse**, **Crimson Void**, and **Obsidian Minimal**, and customize the underlying `/data/local/<folderName>` vault name.
- **Root Mount Namespace Manager (Optional):** Bind-mounts per-app volumes (`nsenter`) and generates Magisk / KernelSU / APatch boot scripts directly from the built-in terminal.

---

## Architecture Overview

Hollow Mount pairs an **authenticated ContentProvider IPC bridge** with a **5-layer LSPosed/Vector hook engine** and an **optional Root Storage Shield**:

```text
Target App Process (LSPosed / Vector)               Hollow Mount Manager (com.hollow.mount)
├── Layer 1: MediaStore & ContentResolver           ├── Jetpack Compose Material 3 UI
│   └── query / insert / openFile / scan_file       │   ├── AppsScreen & Mode Rules
├── Layer 2: SQLiteSession Cursor Guard             │   ├── FilesScreen + GalleryScreen
├── Layer 3: System Photo & File Picker Hook        │   ├── VaultScreen (AES-256-GCM Locker)
├── Layer 4: java.io.File & BitmapFactory           │   └── SettingsScreen & MountTerminal
│   └── lexical canonicalPath + top-down mkdirs     ├── IsoVaultConfigProvider (UID-Verified IPC)
└── Layer 5: libcore.io (IoBridge / BlockGuardOs)   └── RootStorageShield (su / nsenter)
    └── StorageManager + Environment getters            └── /data/local/.HollowMount (1023:1023, 2777, :s0)
```

### Multi-App Vault Safety
- **No `realpath("/data")` EACCES crashes:** Lexical path normalization and top-down single-level `mkdir()` (`mkdirsInVault`) bypass Bionic `lstat("/data")` denials on Android 10–16.
- **MCS Category Normalization:** `RootStorageShield` enforces shared `media_rw` (`1023:1023`), `2777` mode, and category-free `u:object_r:media_rw_data_file:s0` labels so multiple isolated apps (e.g. WhatsApp + Telegram forks) can share `Hollow_Drive/Android/media` without SELinux MCS category lockouts.

---

## Project Structure

```text
app/src/main/java/com/hollow/mount/
├── MainActivity.kt                         # Single-activity Compose host & App Lock gate
├── IsoVaultApp.kt                          # Room DB, repository graph & root vault sync
├── ui/theme/                               # OLED Material 3 schemes, Jakarta & JetBrains Mono fonts
└── isolation/
    ├── crypto/                             # AES-256-GCM cipher, PBKDF2 key provider, SecureShredder
    ├── data/                               # Room DAO/Entities + Settings/Config/Vault repositories
    ├── feature/                            # Compose screens & ViewModels (Apps, Files, Gallery, Vault, Terminal, Settings)
    ├── hook/                               # StorageIsolationHook (5-layer LSPosed engine) & bridge
    ├── model/                              # IsolationMode, PickerPolicy, IsolationRuleManager
    ├── mount/                              # RootStorageShield, MountManager (nsenter), RootFileBrowser
    ├── pkg/                                # Installed app scanner
    ├── provider/                           # IsoVaultConfigProvider (UID-checked FD & stat bridge)
    └── ui/                                 # Reusable Compose UI components & ViewModel factory
```

---

## Requirements & Setup

- **Android Version:** Android 10 – 16 (API 29 – 36)
- **Root Environment:** Magisk, KernelSU, or APatch (for vault permission initialization and optional namespace bind mounts)
- **Xposed Framework:** Actively maintained LSPosed / Vector fork (e.g., JingMatrix LSPosed or Vector) with Zygisk enabled

### Installation
1. Install the Hollow Mount APK and grant **All Files Access** + **Root (`su`)** permission when prompted.
2. Enable **Hollow Mount** inside **LSPosed / Vector Manager** and check the target apps you want to isolate in the module's scope.
3. Open **Hollow Mount → Storage Isolate**, enable an app, choose its isolation mode, and force-stop/relaunch the target app.

---

## Building from Source

```bash
# Compile Debug APK
./gradlew assembleDebug

# Run JVM & Robolectric unit tests
./gradlew :app:testDebugUnitTest
```

---

## License

This project is intended for personal privacy, storage sandboxing, and security research on rooted Android devices.
