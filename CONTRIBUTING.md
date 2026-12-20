# Contributing to AirPilot

Thank you for helping build **AirPilot** — an open-source, free-first Android voice & vision AI agent!
All contributors are expected to follow our [Code of Conduct](CODE_OF_CONDUCT.md) and [Security Policy](SECURITY.md).

---

## Development Setup

### Requirements
- **JDK 21** (or JDK 17+)
- **Android SDK 36** (`platforms;android-36`, `build-tools;36.0.0`) with `ANDROID_HOME` configured
- **Android device (Android 11+ / API 30+)** or emulator with USB debugging enabled for on-device verification (`adb`)

### Clone & Build
```bash
git clone https://github.com/0PeterAdel/airpilot.git
cd airpilot
./gradlew testDebugUnitTest lintDebug assembleDebug
```

Install the debug APK on a connected Android device:
```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

> **No local Android SDK?** Every pull request automatically runs unit tests, Android Lint, and builds a downloadable `AirPilot-debug.apk` artifact in GitHub Actions.

---

## Project Structure

```text
app/src/main/java/io/airpilot/android/
├── accessibility/  # Android AccessibilityService, gesture dispatch, UI tree extraction
├── agent/          # Core agent orchestrator, Gemini Live WebSocket client, tool execution
├── capture/        # Screen capture & MediaProjection helpers
├── input/          # Accessibility IME & safe text editing
├── memory/         # On-device SQLite memory, preferences, app playbooks, PII redaction
├── overlay/        # Floating VoiceBars HUD, pointer & ink overlays, OLED banners
├── providers/      # Provider registry, OAuth PKCE, live model catalog & smart auto-selection
├── safety/         # System guards, sensitive-app exclusions, human-control interrupts
├── service/        # Foreground agent service & Quick Settings tile
├── ui/             # Pure-black OLED screens, bottom sheets, onboarding, RTL/Arabic UI
└── widget/         # 1×1 Home Screen launch widget

app/src/test/java/io/airpilot/android/
└── ...             # JVM unit tests (model selection, OAuth PKCE, memory, parsing, guards)
```

---

## Branching, Commits & Pull Requests

1. **Never push directly to `main`.** Fork the repository and create a focused branch from an up-to-date `main`:
   - Format: `type/short-kebab-name`
   - Allowed types: `feat`, `fix`, `docs`, `style`, `refactor`, `test`, `chore`, `perf`, `ci`, `build`, `revert`, `security`
   - Examples: `feat/add-mistral-provider`, `fix/rtl-sheet-padding`, `docs/improve-ollama-guide`
2. **Use Conventional Commits** for commits and **PR titles**:
   - Format: `type(scope): short lowercase summary` (scope optional)
   - Example PR title: `feat(providers): add Mistral free tier preset`
3. **Squash Merge policy**:
   - Pull requests are **squash-merged** into `main` using the PR title as the commit subject, so keep each PR focused on one logical change and write a clear PR title and description.
   - Merged head branches are deleted automatically.
4. **Fill out the PR template honestly**:
   - Explain *what* changed, *why*, and *how to review/test*.
   - Record real verification status (`PASS`, `FAIL`, or `NOT RUN` with reason). Never claim a check or device test ran if it did not.
   - Include screenshots for UI changes (ideally checking both English LTR and Arabic RTL).

---

## Engineering & Safety Standards

- **Privacy & secrets**: Never commit `.env` files, API keys, keystores (`*.p12`, `*.jks`, `*.keystore`), `local.properties`, or screenshots containing real tokens or private chats.
- **Original clean-room code**: All contributions must be original work (or properly licensed compatible dependencies declared in `THIRD_PARTY_NOTICES.md`) under the [Apache License 2.0](LICENSE).
- **UI & Accessibility**: Follow the pure-black OLED design system in [DESIGN.md](DESIGN.md). Respect status bar and gesture navigation insets, full-width dark bottom sheets, and Arabic RTL (`res/values-ar/`).
- **Tests**: Add or update JVM unit tests under `app/src/test/java/io/airpilot/android/` for any new provider, parser, memory rule, or safety guard.

---

## Need Help or Have an Idea?

- **Questions & ideas**: Start a thread in [GitHub Discussions](https://github.com/0PeterAdel/airpilot/discussions).
- **Bugs or feature requests**: Open an issue using our structured templates.
- **Security vulnerabilities**: Report privately via [Security Advisories](https://github.com/0PeterAdel/airpilot/security/advisories/new) — see [SECURITY.md](SECURITY.md).
