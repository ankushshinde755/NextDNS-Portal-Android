# NextDNS Portal for Android

![Platform](https://img.shields.io/badge/Platform-Android%208.0%2B%20(API%2026--36)-3DDC84?style=flat-square&logo=android&logoColor=white)
![Language](https://img.shields.io/badge/Language-Kotlin%20(Pure%20SDK)-7F52FF?style=flat-square&logo=kotlin&logoColor=white)
![APK Size](https://img.shields.io/badge/Release%20APK-49.4%20KB-0070F3?style=flat-square)
![License](https://img.shields.io/badge/License-MIT-blue?style=flat-square)

An ultra-lightweight (**49.4 KB** R8-minified release APK), privacy-hardened native Android client for managing your [NextDNS](https://my.nextdns.io) profiles, logs, blocklists, and settings—built 100% with the pure Android SDK and zero third-party UI or networking bloat.

---

## Key Features

- **Ultra-Lightweight Footprint (49.4 KB):** Built using native Android Views and the system WebView engine—zero Jetpack Compose, AndroidX, or external SDK dependencies.
- **Persistent Login & Encrypted Credential Vault:** Keeps `CookieManager` and DOM storage persisted across app restarts, backed by an optional local auto-fill vault for instant login recovery.
- **Auto Profile ID Detection & 1-Tap Private DNS Copy:** Automatically extracts your 6-character NextDNS Profile ID from SPA navigation (`my.nextdns.io/<id>`), copies `<id>.dns.nextdns.io` with Android 13+ sensitive clipboard masking, and opens Android's Private DNS settings in one tap.
- **Instant Section Dock & Quick Domain Rule Modal (`+Rule`):** Jump directly to **Profiles**, **Setup**, **Security**, **Privacy**, **Parental**, **Denylist**, **Allowlist**, **Analytics**, **Logs**, and **Settings**, or add a domain to your Denylist/Allowlist from anywhere.
- **True Desktop Layout Mode (`1150px` Viewport):** Injects a desktop viewport meta tag alongside a desktop User-Agent so wide Analytics and Logs tables render cleanly on mobile screens.
- **Native CSV & Config Downloads:** Built-in `DownloadManager` integration with session cookie forwarding for exporting NextDNS logs and `.mobileconfig` profiles.

---

## Security & Privacy Architecture

- **Hardware-Backed AES-256-GCM Encryption:** All stored credentials, saved Profile IDs, and session paths are encrypted at rest using a 256-bit key inside `AndroidKeyStore` with a fresh 12-byte random IV on every write.
- **Native Biometric Fingerprint Lock:** Uses `android.hardware.biometrics.BiometricPrompt` (`BIOMETRIC_STRONG` + device credential fallback) and automatically re-locks whenever the app moves to the background (`onStop()`).
- **Screen Capture Protection (`FLAG_SECURE`):** Prevents screenshots, screen recordings, and Recent Apps thumbnail previews of sensitive DNS logs.
- **Strict Foreground-Only Network Policy:** Zero background services, notifications, or `WorkManager` jobs. Leaving the app (`onPause()`/`onStop()`) immediately halts active loads, pauses WebView timers, and sets `blockNetworkLoads = true`.
- **Hardened WebView Sandbox:**
  - Strict HTTPS-only navigation locked to `nextdns.io` domains (`handler.cancel()` on any SSL certificate error).
  - Origin-verified `@JavascriptInterface` bridge (`window.location.origin === 'https://my.nextdns.io'`).
  - File access (`allowFileAccess`, `allowContentAccess`), third-party cookies, and Android cloud/ADB backups (`android:allowBackup="false"`) are completely disabled.

---

## Project Structure

```text
NextDNS-Portal-Android/
├── app/
│   ├── src/
│   │   └── main/
│   │       ├── kotlin/com/ankush/nextdnsportal/MainActivity.kt
│   │       ├── res/
│   │       └── AndroidManifest.xml
│   ├── module.toml
│   └── proguard-rules.pro
├── .gitignore
├── LICENSE
└── README.md
```

---

## Building from Source

This project is structured for **CodeAssist** (on-device Android IDE) and standard Kotlin/Android toolchains targeting `compileSdk 36` / `minSdk 26`:

1. Clone or download this repository.
2. Open the project in **CodeAssist** on Android.
3. Configure your own signing keystore under **Project Settings → Build → release** (never commit `.jks` or `.keystore` files).
4. Build the **Release** variant with R8 shrinking enabled (`app-release.apk`).

---

## Disclaimer

This is an independent, unofficial open-source client and is not affiliated with, endorsed by, or sponsored by NextDNS Inc.
