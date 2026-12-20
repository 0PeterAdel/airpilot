# Changelog

## v1.2.0 (Turbo Speed Engine, Modular App Skills & Slow-Network Resilience)
- **Adaptive Frame Pipeline & Event-Driven UI Settle (`PR #23`)**: Lowered default capture to `720p/Q58` with in-place `512p/Q42` low-bandwidth downscaling (zero Android 14+ `MediaProjection` restarts), zero-GC bitmap reuse, 64-point luma change detection, guaranteed fresh `captureFreshFrame()`, 40 ms `AudioStreamer` chunks, `NetworkQualityMonitor`, `ControlAccessibilityService.awaitUiSettle`, and `GeminiLiveTransport` 48 KB WebSocket backpressure guard + `MEDIA_RESOLUTION_LOW` + `contextWindowCompression` + fast `450ms` VAD + safe minimal-setup fallback + exponential-backoff reconnect.
- **Compound Macro Tools, Deep-Links & Modular Android Skills (`PR #24`)**: Added `tap_and_type`, `search_in_app` (direct deep-links for YouTube, Maps, Play Store, Web + local search macro for other apps), `scroll_to_text`, `run_steps` (batching up to 4 micro-actions in Gemini Live), `device_shortcut` (`set_timer`/`set_alarm` with normal `SET_ALARM` permission, safe `open_dialer` prefill, `media_control`), lazy per-app `AppSkillsRegistry` + OEM hints, priority-ranked `UiTreeExtractor` + `TreeConfidence`, and expanded bilingual Arabic/English `InstantCommands` v2.
- **Latency-Aware Model Engine & Slow-Network Fast Path (`PR #25`)**: Shared warm `OkHttpClient` pool (`18s`/`28s` timeouts), `ModelLatencyTracker` (60s circuit breaker + EWMA auto-promotion), Smart Vision UI-Tree Text-First fast path on slow networks (`~1.5 KB` payload), Dark OLED `Speed & network mode` picker (`Auto` / `Turbo` / `Data Saver`), and `"Pick fastest model"` network latency benchmark.
- **Real-Device Verification**: Passed full UI, persistence, deep-link latency (`467–841ms`), memory, and zero-crash `logcat` QA on Xiaomi `24115RA8EG` (Android 15 / HyperOS).
- **Automatic Mandatory In-App Updates**: Added `AppUpdateManager` and non-dismissible Dark OLED `MandatoryUpdateDialog` backed by official GitHub Releases with strict HTTPS host allowlisting, cached offline enforcement, on-device SHA-256 verification (via asset `digest` or `SHA256SUMS`), live download progress, and native `FileProvider` Package Installer handoff (with GitHub Release fallback).
- **HyperOS / MIUI Keep-Alive Hardening**: Added `android:stopWithTask="false"` on both services, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` 1-tap exemption shortcut, live Keep Controls Alive Dark OLED checklist (Battery status badge, HyperOS Autostart, Lock in Recents 🔒 against `OneKeyClean`, and “Pause app activity if unused” reminder), and first-time Xiaomi onboarding prompt.

## v1.1.0 (Turbo Navigation, HyperOS Accessibility Fix & Attribution)
- **Turbo Navigation Engine (`PR #17`)**: Added bilingual Arabic/English `open_app(query)` via `PackageManager` (`<200 ms`, zero home-screen swiping), instant `list_installed_apps`, `open_settings`, `web_search`, `open_url` (validated `http/https`), `find_and_tap` (protected by `OnDeviceSafetyGate`), `LoopDetector` Anti-Loop recovery, immediate `+300 ms` screen refresh, opt-in floating OLED Answer Card, and Digital Assistant launch gesture.
- **HyperOS / Xiaomi Accessibility Recovery (`PR #16`)**: Fixed post-swipe Accessibility disconnect and ghost-enabled OS state detection via `AccessibilityHealth` so users are no longer falsely prompted to re-enable AirPilot Controls.
- **Launch Website (`PR #18–#20`)**: Published and rebuilt [0peteradel.github.io/airpilot](https://0peteradel.github.io/airpilot/) with Daylight Studio × Pure OLED Hardware design, interactive 4-state simulator (zero ghost overlap), uncropped Android 15 screenshots, and native Arabic RTL.
- **Attribution & Provenance Hardening**: Strengthened Apache 2.0 `NOTICE` (Section 4(d) attribution & Section 6 trademark non-grant), added per-file `SPDX-License-Identifier: Apache-2.0` headers across all Kotlin source/test and web files, added `CITATION.cff`, and documented `Trademarks & Attribution` in `README.md`.

## v1.0.1 (Universal Android 11–16 Support)
- **Android 11–12 (`API 30–32`) Support**: Lowered `minSdk` from `33` to `30` inside a single universal `AirPilot.apk` supporting **Android 11–16**.
- **Runtime-Adaptive Accessibility IME Bridge**: Isolated Android 13+'s `InputMethod.AccessibilityInputConnection` inside an `@RequiresApi(33)` helper (`res/xml-v33/accessibility.xml` + `Api33ImeHelper`), falling back cleanly to `ACTION_SET_TEXT` and `ACTION_IME_ENTER` on Android 11–12.
- **API 30–32 Safety Fixes**: Added version-guarded `getParcelableExtra` and `registerReceiver` in `AgentForegroundService`, added `android:fullBackupContent="false"` for API 30 privacy parity, and hid the Android 13+ Restricted Settings walkthrough on Android 11–12.
- **Install & Security Docs**: Documented Play Protect sideload behavior, one-line ADB install, and VirusTotal `0/65` scan transparency.

## v1.0.0 (First Public Release — Apache License 2.0)
- **License Upgrade**: Switched AirPilot to **Apache License 2.0** (`LICENSE`, `NOTICE`) with full clean-room implementations across every source file in `app/src/main/`.
- **Clean-Room Rewrites**: Rewrote `SystemGuards`, `SafeTextEditor`, `ControlAccessibilityService`, `BannerView`, `PointerView`, `InkView`, and `OverlayManager` from scratch using AirPilot's own OLED capsule/glider design and removed legacy unused helpers (`CursorIdle`, `InkMarks`, `BubbleDrawable`).
- **Ready for Public Release**: Updated bilingual strings (`Apache 2.0`), `THIRD_PARTY_NOTICES.md`, `PRODUCT.md`, and `README.md` (`airpilot-release.p12` PKCS12 keystore command matching `release.yml`).

## v0.2.3 (Public Release Readiness & Real-Device QA)
- **Home & Live Voice Simplification**: Hidden Smart Vision switcher and bottom composer from Home so launching goes directly into **Gemini Live Voice + Screen**; Google AI Studio key powers Live Voice automatically by default.
- **Dark OLED Bottom Sheets (`DarkSheets.kt`)**: Replaced every stock Android `Spinner`, `PopupMenu`, and white `AlertDialog` with full-width (`100%`) searchable Dark OLED sheets, `[FREE]` / `[LIVE]` / `Connected` badges, and full edge-to-edge bottom navigation/IME insets.
- **Connected Multi-Provider Switcher**: Shows active provider pill on Home when 2+ provider keys are linked and masked key cards (`AIzaS••••7890`) in Settings with Replace/Disconnect actions.
- **Live Model Filtering & Scroll Clipping**: Fixed `SmartModelSelector` and `ModelCatalog` to auto-select `gemini-4-live` (excluding translate/transcribe/robotics models) and remove image-only models (`nano-banana-*`, `*-image`) from Vision/Thinking sheets; clipped `ScrollView` content strictly below the status bar clock.
- **License & IP Compliance**: Audited all source files and assets and removed legacy references prior to the Apache License 2.0 clean-room release (`v1.0.0`).
- **Real-Device Verification**: 14/14 automated + visual checks passed via `uiautomator2` on `Xiaomi 24115RA8EG` (Android 15) with `0` crashes.

## v0.2.0 (v2 Experience & Intelligence Upgrade)
- **Frictionless Provider Setup**:
  - Added 1-tap **Sign in with OpenRouter** using official OAuth 2.0 PKCE (`S256`) loopback flow (zero backend, zero client secret).
  - Added automatic live model discovery the moment an API key is pasted or OAuth sign-in finishes.
  - Added `SmartModelSelector` to automatically pick the fastest Vision, Deep Thinking, and Gemini Live Voice models — with manual override dropdowns.
  - Added `ResilientVisionProvider` for automatic failover on HTTP `429`/`5xx`, timeouts, or empty replies.
- **On-Device Memory & Learning (`io.airpilot.android.memory`)**:
  - Added local SQLite store (`airpilot_memory.db`) for user preferences, distilled app playbooks, and rolling 14-day task history.
  - Added `"Remember that ..."` / `"افتكر إن ..."` instant zero-token commands.
  - Added prompt-injection fencing and automatic redaction for passwords, OTPs, API keys, and banking/wallet apps.
  - Added `MemoryActivity` UI to browse, add, pin, delete, pause, or clear memory.
- **OLED Redesign & Animations**:
  - Added 4-step tactile onboarding: animated `AirPilotOrbView`, provider connect, `AppOrbitView` with real installed app icons, and device-aware `RestrictedSettingsGuideView`.
  - Added glowing `204dp` Start/Stop orb launchpad, segmented mode toggle, free voice/text composer bar, and minimal `•••` menu.
  - Added Dynamic-Island `FloatingHudPill` with live 5-band Goertzel FFT `VoiceBarsView` and 1-tap red Stop button.
  - Added 1×1 `AirPilotWidget` Home Screen widget and post-session pin prompt.
  - Added full Arabic (`values-ar`) localization, RTL mirroring, and complete Android 15/16 edge-to-edge `WindowInsets` padding.
- **Public Release Readiness**:
  - Added `PRODUCT.md`, `DESIGN.md`, `CONTRIBUTING.md`, `SECURITY.md`, `CHANGELOG.md`, GitHub issue/PR templates, and F-Droid `fastlane/metadata` scaffolding.

## v0.1.0 (Initial MVP)
- Standalone Android voice & vision agent supporting Gemini Live WebSocket and multi-provider Smart Vision (`Gemini`, `OpenRouter`, `Groq`, `Ollama`, custom OpenAI-compatible).
- Android Accessibility UI tree (`#N`) extraction, safe text editing, `OnDeviceSafetyGate`, `AndroidKeyStore` vault, Quick Settings tile, live model catalog dropdown, Gemini thinking-token headroom, and GitHub Actions CI/Release APK workflows.
