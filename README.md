# NextDNS Portal for Android

[![GitHub Release](https://img.shields.io/github/v/release/ankushshinde755/NextDNS-Portal-Android?style=for-the-badge&color=007AFF&label=Release)](https://github.com/ankushshinde755/NextDNS-Portal-Android/releases/latest)
[![APK Size](https://img.shields.io/badge/Release%20APK-49.4%20KB-00C853?style=for-the-badge&logo=android&logoColor=white)](https://github.com/ankushshinde755/NextDNS-Portal-Android/releases/download/v1.0.0/NextDNS-Portal-v1.0.0.apk)
[![Obtainium](https://img.shields.io/badge/Get%20it%20on-Obtainium-673AB7?style=for-the-badge)](https://apps.obtainium.imranr.dev/redirect?r=obtainium%3A%2F%2Fapp%2F%7B%22id%22%3A%22com.ankush.nextdnsportal%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Fankushshinde755%2FNextDNS-Portal-Android%22%2C%22author%22%3A%22ankushshinde755%22%2C%22name%22%3A%22NextDNS%20Portal%22%7D)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg?style=for-the-badge)](https://github.com/ankushshinde755/NextDNS-Portal-Android/blob/main/LICENSE)

An ultra-lightweight (**49.4 KB**), privacy-first native Android client for [NextDNS](https://my.nextdns.io) built purely on the standard Android SDK with zero third-party dependencies.

### [Download NextDNS-Portal-v1.0.0.apk (49.4 KB)](https://github.com/ankushshinde755/NextDNS-Portal-Android/releases/download/v1.0.0/NextDNS-Portal-v1.0.0.apk)

---

## Key Features

- **Ultra-Compact Footprint (~49.4 KB):** Built using pure native `android.*` APIs and Android's system WebViewâ€”no Jetpack Compose, AndroidX, or bloated third-party libraries.
- **Persistent Login & Encrypted Credential Vault:** Keeps your NextDNS session active across restarts via hardened `CookieManager` persistence, backed by an optional auto-fill vault.
- **Auto Profile ID Detection & 1-Tap Private DNS Copy:** Automatically parses your 6-character profile ID (`my.nextdns.io/<id>`), copies `<id>.dns.nextdns.io` with Android 13+ sensitive clipboard masking, and opens Android's Private DNS settings in one tap.
- **Instant Tab Dock:** Fast bottom navigation bar for **Profiles**, **Setup**, **Security**, **Privacy**, **Parental**, **Denylist**, **Allowlist**, **Analytics**, **Logs**, and **Settings**.
- **`+Block` Quick Domain Modal:** Add domains directly to your Denylist or Allowlist from anywhere in the app.
- **`1150px` Desktop Mode & Fullscreen HUD:** Toggle desktop viewport scaling for dense Logs/Analytics tables and collapse the top/bottom bars anytime.

---

## Security & Privacy Architecture

- **Hardware-Backed AES-256-GCM Encryption:** All saved vault credentials, detected Profile IDs, and last visited routes are encrypted on-device using a 256-bit key inside `AndroidKeyStore`.
- **Biometric Fingerprint Lock & `FLAG_SECURE`:** Uses native `android.hardware.biometrics.BiometricPrompt` (`BIOMETRIC_STRONG` + device credential fallback), locks automatically when leaving the app, and blocks screenshots and Recent Apps previews.
- **Strict Foreground-Only Network Policy:** Zero background services, `WorkManager` jobs, or notification permissions. Immediately pauses WebView timers, JavaScript execution, and network loads (`blockNetworkLoads = true`) on `onPause()` / `onStop()`.
- **Origin-Locked Bridge & HTTPS Enforcement:** `@JavascriptInterface` hooks verify `https://my.nextdns.io` origin, third-party cookies and local file access are disabled, invalid SSL certificates are hard-canceled, and cloud/ADB backups are disabled (`allowBackup="false"`).

---

## Installation

### Option 1: Direct APK Download
1. Download **[NextDNS-Portal-v1.0.0.apk](https://github.com/ankushshinde755/NextDNS-Portal-Android/releases/download/v1.0.0/NextDNS-Portal-v1.0.0.apk)**.
2. Open the downloaded APK on your Android 8.0+ (API 26+) device and confirm installation.

### Option 2: Automatic Updates via Obtainium
1. Tap the **[Get it on Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium%3A%2F%2Fapp%2F%7B%22id%22%3A%22com.ankush.nextdnsportal%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Fankushshinde755%2FNextDNS-Portal-Android%22%2C%22author%22%3A%22ankushshinde755%22%2C%22name%22%3A%22NextDNS%20Portal%22%7D)** badge above (or open **Obtainium** â†’ **Add App**).
2. Paste the repository URL:
   ```text
   https://github.com/ankushshinde755/NextDNS-Portal-Android
   ```

---

## Project Structure

```text
NextDNS-Portal-Android/
â”œâ”€â”€ app/
â”‚   â”œâ”€â”€ src/main/
â”‚   â”‚   â”œâ”€â”€ kotlin/com/ankush/nextdnsportal/MainActivity.kt
â”‚   â”‚   â”œâ”€â”€ res/
â”‚   â”‚   â”‚   â”œâ”€â”€ drawable/ic_launcher_foreground.xml
â”‚   â”‚   â”‚   â”œâ”€â”€ mipmap-anydpi-v26/
â”‚   â”‚   â”‚   â”œâ”€â”€ values/
â”‚   â”‚   â”‚   â””â”€â”€ xml/data_extraction_rules.xml
â”‚   â”‚   â””â”€â”€ AndroidManifest.xml
â”‚   â”œâ”€â”€ module.toml
â”‚   â””â”€â”€ proguard-rules.pro
â”œâ”€â”€ .gitignore
â”œâ”€â”€ LICENSE
â””â”€â”€ README.md
```

---

## Building from Source

Designed for on-device compilation with **CodeAssist** (or any Gradle/TOML Android toolchain targeting SDK 36, minSdk 26):

1. Clone the repository:
   ```bash
   git clone https://github.com/ankushshinde755/NextDNS-Portal-Android.git
   ```
2. Open the project in **CodeAssist**.
3. Configure your signing keystore under **Project Settings â†’ Build â†’ release** with R8 minification and resource shrinking enabled.
4. Run **Assemble Release** to generate the signed APK.

---

## License

Released under the [MIT License](https://github.com/ankushshinde755/NextDNS-Portal-Android/blob/main/LICENSE) â€” Copyright (c) 2026 Ankush Shinde.
