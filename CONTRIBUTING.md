# Contributing to AirPilot

Thanks for helping make AirPilot better!

## Getting started
1. Fork the repository and create a focused branch (`feat/...`, `fix/...`, `docs/...`).
2. Never commit API keys, keystores, or personal screenshots containing tokens or private chats.
3. Keep changes scoped and add JVM unit tests under `app/src/test/java/io/airpilot/android/` for any new logic.

## Local checks
With JDK 17/21 and Android SDK 36 (`ANDROID_HOME` configured):
```bash
./gradlew testDebugUnitTest lintDebug assembleDebug
```
GitHub Actions runs the same three checks on every pull request and publishes a debug APK artifact with its SHA-256 checksum.

## Pull requests
- Describe what changed and why.
- Include test results (or note what could not be verified locally).
- Follow existing Kotlin/OLED UI conventions documented in `DESIGN.md`.
