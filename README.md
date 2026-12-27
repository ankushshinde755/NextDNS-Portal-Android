# NextDNS Portal for Android

[![GitHub Release](https://img.shields.io/github/v/release/ankushshinde755/NextDNS-Portal-Android?style=for-the-badge&color=2563EB)](https://github.com/ankushshinde755/NextDNS-Portal-Android/releases/latest)
[![APK Size](https://img.shields.io/badge/Release%20APK-49.4%20KB-10B981?style=for-the-badge)](https://github.com/ankushshinde755/NextDNS-Portal-Android/releases/latest)
[![Obtainium](https://img.shields.io/badge/Get%20it%20on-Obtainium-8B5CF6?style=for-the-badge)](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22com.ankush.nextdnsportal%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Fankushshinde755%2FNextDNS-Portal-Android%22%2C%22author%22%3A%22ankushshinde755%22%2C%22name%22%3A%22NextDNS%20Portal%22%7D)
[![License: MIT](https://img.shields.io/badge/License-MIT-334155?style=for-the-badge)](LICENSE)

> **1-Tap Download:** [**Download Latest Release APK (49.4 KB)**](https://github.com/ankushshinde755/NextDNS-Portal-Android/releases/latest)

An ultra-lightweight (**49.4 KB** R8-minified APK), pure-Android SDK client for **NextDNS** (`my.nextdns.io`) engineered for persistent login sessions, hardware-backed encryption, biometric fingerprint protection, and strict foreground-only network execution.

---

## Features

- **Ultra-Lightweight Pure SDK Footprint:** Built with 100% native Android SDK classes (`WebView`, `BiometricPrompt`, `AndroidKeyStore`, `DownloadManager`) and `kotlin-stdlib` only. Zero Jetpack Compose, AndroidX, or third-party bloat.
- **Persistent Login & Encrypted Auto-Fill Vault:** Preserves NextDNS session cookies across restarts (`CookieManager` + DOM Storage) and stores backup credentials encrypted locally for React-compatible auto-fill.
- **Encrypted Multi-Profile Switcher (`ID: xxxxxx`):** Automatically captures 6-character NextDNS Profile IDs across React SPA route changes (`history.pushState`/`popstate`) and lets you switch between up to 10 saved profiles in one tap.
- **1-Tap Private DNS Hostname & Settings:** Copies `<id>.dns.nextdns.io` to your clipboard with Android 13+ `EXTRA_IS_SENSITIVE` masking and launches Android's Private DNS settings.
- **Quick Domain Rule Modal (`+ Rule`):** Add any domain directly to your active profile's **Denylist** or **Allowlist** from anywhere in the app.
- **Two-Tier Navigation Dock & Desktop Mode:** Scrollable NextDNS section tabs with active state highlighting (`Profiles`, `Setup`, `Security`, `Privacy`, `Parental`, `Denylist`, `Allowlist`, `Analytics`, `Logs`, `Settings`) plus a dedicated utility bar (`Back`, `Desktop: ON/OFF` with `1150px` viewport injection, `Lock: ON/OFF`, and `Top`).
- **Collapsible Full-Screen HUD:** Hide or restore the top bar and bottom dock anytime (`â–²` / `â–¼`).

---

## Security & Privacy Architecture

- **Hardware-Backed AES-256-GCM Encryption:** Credentials, active Profile ID, saved profile list, and last visited route are encrypted via `AndroidKeyStore` (`256-bit` AES-GCM with a randomized 12-byte IV per write).
- **Biometric Fingerprint Lock & Screen Protection:** Native `BiometricPrompt` (`BIOMETRIC_STRONG` + device PIN/pattern fallback), automatic re-lock on backgrounding (`onStop`), and `WindowManager.LayoutParams.FLAG_SECURE` to block screenshots and Recent Apps previews.
- **Strict Foreground-Only Network Policy:** Zero background services, `WorkManager` jobs, or notification permissions. Immediately pauses WebView timers, JavaScript execution, and network loads (`blockNetworkLoads = true`) on `onPause()` / `onStop()`.
- **Origin-Locked Bridge & HTTPS Enforcement:** `@JavascriptInterface` hooks verify `https://my.nextdns.io` origin, third-party cookies and local file access are disabled, invalid SSL certificates are hard-canceled, and cloud/ADB backups are disabled (`allowBackup="false"`).

---

## Installation

### Option 1: Direct APK Download
1. Open the [Latest GitHub Release](https://github.com/ankushshinde755/NextDNS-Portal-Android/releases/latest) and download the `.apk` asset.
2. Open the downloaded APK on your Android 8.0+ (API 26+) device and confirm installation.

### Option 2: Automatic Updates via Obtainium
1. Tap the **Get it on Obtainium** badge above (or open Obtainium -> **Add App**).
2. Paste the repository URL:
   ```text
   https://github.com/ankushshinde755/NextDNS-Portal-Android
   ```

---

## Project Structure

```text
NextDNS-Portal-Android/
+-- app/
|   +-- src/main/
|   |   +-- kotlin/com/ankush/nextdnsportal/MainActivity.kt
|   |   +-- res/
|   |   |   +-- drawable/ic_launcher_foreground.xml
|   |   |   +-- mipmap-anydpi-v26/
|   |   |   +-- values/
|   |   |   +-- xml/data_extraction_rules.xml
|   |   +-- AndroidManifest.xml
|   +-- module.toml
|   +-- proguard-rules.pro
+-- .gitignore
+-- LICENSE
+-- README.md
+-- release.sh
```

---

## Building from Source

Designed for on-device compilation with **CodeAssist** (or any Gradle/TOML Android toolchain targeting SDK 36, minSdk 26):

1. Clone the repository:
   ```bash
   git clone https://github.com/ankushshinde755/NextDNS-Portal-Android.git
   ```
2. Open the project in **CodeAssist**.
3. Configure your signing keystore under **Project Settings -> Build -> release** with R8 minification and resource shrinking enabled.
4. Run **Assemble Release** to generate the signed APK.

---

## License

Released under the [MIT License](LICENSE).
