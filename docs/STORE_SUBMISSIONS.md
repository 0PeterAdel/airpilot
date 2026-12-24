<!-- SPDX-License-Identifier: Apache-2.0
     Copyright 2026 Peter Adel / AirPilot Contributors
     https://github.com/0PeterAdel/airpilot -->
# AirPilot Store Submissions & Verification Guide (`v1.5.0`)

Verified release metadata for publishing and verifying **AirPilot** (`io.airpilot.android`).

## Core Release Facts

| Field | Value |
|---|---|
| App Name | `AirPilot` |
| Package ID | `io.airpilot.android` |
| Latest Version | `1.5.0` (`versionCode = 12`) |
| License | `Apache-2.0` |
| Developer / Author | `Peter Adel` |
| Contact Email | `1peteradel@gmail.com` |
| Repository | `https://github.com/0PeterAdel/airpilot` |
| Official Website | `https://0peteradel.github.io/airpilot/` |
| Privacy Policy URL | `https://0peteradel.github.io/airpilot/privacy.html` |
| Release URL | `https://github.com/0PeterAdel/airpilot/releases/tag/v1.5.0` |
| Direct APK URL | `https://github.com/0PeterAdel/airpilot/releases/latest/download/AirPilot.apk` |
| APK Size | `13,152,967` bytes (`12.54 MB`) |
| APK SHA-256 (`v1.5.0`) | `d27fe67b84cef37ddd347cc88f4dba83c7769929c49fcd3f52f2ddab347313dc` |
| Signing Cert SHA-256 | `77:F0:D3:90:22:53:B1:33:36:29:F0:01:93:08:37:CD:EA:AF:D3:D4:83:64:A9:FD:75:4D:AD:7E:E3:30:3F:6C` |
| VirusTotal (`v1.5.0`) | `0 / 59` — https://www.virustotal.com/gui/file/d27fe67b84cef37ddd347cc88f4dba83c7769929c49fcd3f52f2ddab347313dc |
| Android Compatibility | Android 11–16 (`minSdk = 30`, `targetSdk = 36`, `compileSdk = 37`), `arm64-v8a`, `armeabi-v7a` |
| Fastlane Metadata | `fastlane/metadata/android/en-US/` and `fastlane/metadata/android/ar/` |
| Store Icon (`512x512` PNG) | `fastlane/metadata/android/en-US/images/icon.png` |
| Feature Graphic (`1024x500` PNG) | `fastlane/metadata/android/en-US/images/featureGraphic.png` |
| Phone Screenshots (PNG) | `fastlane/metadata/android/en-US/images/phoneScreenshots/` |

---

## 1. IzzyOnDroid (Fastest FOSS Store — GitHub Release APK)

Submit a new issue at: https://gitlab.com/IzzyOnDroid/repo/-/issues/new

```markdown
### App Name
AirPilot

### Repository / Source URL
https://github.com/0PeterAdel/airpilot

### Package ID
io.airpilot.android

### License
Apache-2.0

### Summary
Open-source voice & screen AI agent for Android with offline wake word, Screen AirPilot overlay, Record by Demonstration routines, notification copilot, and free BYOK providers.

### Release Source
Signed universal release APK (`AirPilot.apk`) published via GitHub Releases:
https://github.com/0PeterAdel/airpilot/releases/tag/v1.5.0

- `dependenciesInfo { includeInApk = false }` is enabled in `app/build.gradle.kts`.
- Fastlane metadata (`en-US` and `ar`, icon, screenshots, and `changelogs/12.txt`) is located in `fastlane/metadata/android/`.
- VirusTotal scan (v1.5.0): 0/59 clean — https://www.virustotal.com/gui/file/d27fe67b84cef37ddd347cc88f4dba83c7769929c49fcd3f52f2ddab347313dc
- Signing Certificate SHA-256: `77:F0:D3:90:22:53:B1:33:36:29:F0:01:93:08:37:CD:EA:AF:D3:D4:83:64:A9:FD:75:4D:AD:7E:E3:30:3F:6C`

### Anti-Features / Notes
- `NonFreeNet`: Optional cloud AI providers (Google Gemini, OpenRouter, Groq, or user-configured OpenAI-compatible endpoints) using the user's own API keys. Local Ollama endpoints and offline routines work without any cloud provider or API key.
- Zero trackers, zero ads, no backend server, no proprietary SDKs.
```

---

## 2. F-Droid Official RFP (Request for Packaging)

Submit a new issue at: https://gitlab.com/fdroid/rfp/-/issues/new

```markdown
### App Information
* **Name:** AirPilot
* **Package ID:** `io.airpilot.android`
* **License:** Apache-2.0
* **Source Code:** https://github.com/0PeterAdel/airpilot
* **Website:** https://0peteradel.github.io/airpilot/
* **Issue Tracker:** https://github.com/0PeterAdel/airpilot/issues
* **Latest Tag:** `v1.5.0` (`versionCode = 12`)
* **Fastlane Metadata:** https://github.com/0PeterAdel/airpilot/tree/main/fastlane/metadata/android (`en-US`, `ar`, `512x512` PNG icon, PNG phone screenshots, `changelogs/12.txt`)

### Description
Open-source voice & screen AI agent for Android (11–16) with Bring-Your-Own-Key free/paid AI providers (Gemini Live, OpenRouter OAuth PKCE, Groq, local Ollama, Custom OpenAI-compatible), offline wake word & voiceprint matching, Screen AirPilot floating overlay, Record by Demonstration routines with 4-tier self-healing, event triggers, and optional RAM-only Notification Copilot.

### Build & Compliance Notes
* Standard Gradle Kotlin DSL build (`./gradlew assembleRelease`), `minSdk 30`, `targetSdk 36`, `compileSdk 37`, Java 17.
* `dependenciesInfo { includeInApk = false }` is already enabled in `app/build.gradle.kts`.
* No proprietary Google Play Services / Firebase / Crashlytics / analytics / ad SDKs.
* Dependency note for F-Droid review: includes `com.microsoft.onnxruntime:onnxruntime-android:1.21.1` from Maven Central (MIT-licensed, used for optional offline wake word / voiceprint matching) and `dev.rikka.shizuku:api` / `provider:13.1.5` (Apache-2.0).
* Anti-Feature note: `NonFreeNet` when users choose cloud AI providers with their own API keys; local Ollama and offline routines work with no cloud API key.
```

---

## 3. Obtainium Public Directory (`ImranR98/apps.obtainium.imranr.dev`)

Verified `CONTRIBUTING.md` eligibility criteria in `ImranR98/apps.obtainium.imranr.dev`:
- GitHub source repositories must have **at least 100 stars**.
- Source repository must be **at least 8 months old**.

> AirPilot's direct **1-Tap Obtainium button** on the website and README already works immediately and tracks every new GitHub Release (`v1.5.0` and future versions) with pinned signing cert SHA-256 verification.

Once the repository meets both criteria, open a PR adding `public/data/apps/complex/io.airpilot.android.json`:

```json
{
  "configs": [
    {
      "id": "io.airpilot.android",
      "url": "https://github.com/0PeterAdel/airpilot",
      "author": "0PeterAdel",
      "name": "AirPilot",
      "preferredApkIndex": 0,
      "additionalSettings": "{\"includePrereleases\":false,\"fallbackToOlderReleases\":true,\"autoApkFilterByArch\":true,\"appName\":\"AirPilot\",\"appAuthor\":\"Peter Adel\",\"allowedSigningCertHashes\":\"77:F0:D3:90:22:53:B1:33:36:29:F0:01:93:08:37:CD:EA:AF:D3:D4:83:64:A9:FD:75:4D:AD:7E:E3:30:3F:6C\",\"about\":\"Open-source voice & screen AI agent for Android with offline routines\",\"versionDetection\":true}"
    }
  ],
  "icon": "https://raw.githubusercontent.com/0PeterAdel/airpilot/main/fastlane/metadata/android/en-US/images/icon.png",
  "categories": ["automation", "utilities"],
  "description": {
    "en": "Open-source voice & screen AI agent for Android with offline wake word, routines, and free BYOK providers.",
    "ar": "وكيل ذكاء اصطناعي مفتوح المصدر للصوت والشاشة على أندرويد بمزودين مجانيين وروتينات أوفلاين."
  }
}
```

---

## 4. Commercial / OEM Stores & APK Portals (Free Developer Accounts)

Use these exact values across **Uptodown**, **Samsung Galaxy Store**, **Xiaomi GetApps**, **Huawei AppGallery**, **Amazon Appstore**, and **APKMirror**:

- **Name:** `AirPilot`
- **Package Name:** `io.airpilot.android`
- **Category:** `Productivity` (or `Tools` / `Utilities` if `Productivity` is unavailable)
- **Age Rating:** `All Ages` (or `Everyone`)
- **Official Website:** `https://0peteradel.github.io/airpilot/`
- **Privacy Policy URL:** `https://0peteradel.github.io/airpilot/privacy.html`
- **Developer Name:** `Peter Adel`
- **Nationality / Country:** `Egypt`
- **Contact Email:** `1peteradel@gmail.com`
- **Short Description (EN):** see `fastlane/metadata/android/en-US/short_description.txt`
- **Full Description (EN):** see `fastlane/metadata/android/en-US/full_description.txt`
- **Short / Full Description (AR):** see `fastlane/metadata/android/ar/`
- **Icon (`512x512` PNG):** `fastlane/metadata/android/en-US/images/icon.png`
- **Feature Graphic (`1024x500` PNG):** `fastlane/metadata/android/en-US/images/featureGraphic.png`
- **Screenshots (PNG):** `fastlane/metadata/android/en-US/images/phoneScreenshots/1_welcome.png` .. `5_accessibility.png`
- **Signing Cert SHA-256:** `77:F0:D3:90:22:53:B1:33:36:29:F0:01:93:08:37:CD:EA:AF:D3:D4:83:64:A9:FD:75:4D:AD:7E:E3:30:3F:6C`
