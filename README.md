# AirPilot

**Open-source, free-first, multi-provider voice & screen agent for Android (No Root, No ChatGPT Pro Subscription Required).**

AirPilot lets an AI assistant see your Android screen, understand interactive UI elements (`#1..#N`), and safely tap, swipe, and type on your behalf — powered by **Google Gemini (Free Tier)**, **OpenRouter (`:free` models)**, **Groq**, **local Ollama / LM Studio**, or any **OpenAI-compatible API**.

## Dual-Mode Architecture (Mode 1 + Mode 2 in One APK)

| Mode | How It Works | Supported Providers | Voice |
|---|---|---|---|
| **Mode 1: Gemini Live** | Real-time bidirectional WebSocket (`BidiGenerateContent`) streaming 16 kHz mic audio + 1 FPS JPEG screen frames + tool calls | Google Gemini Live API (Free Tier key) | Full-duplex voice in & 24 kHz audio out with barge-in |
| **Mode 2: Smart Vision** | On-device agent loop combining JPEG screenshots **+ Android Accessibility UI Tree (`#1..#N`)** | Gemini Flash Free Tier, OpenRouter (`:free`), Groq, Ollama / LM Studio (local), Custom OpenAI-Compatible | Free Android `SpeechRecognizer` + optional Android TTS + instant Arabic/English commands (0 tokens) |

## Built-In Safety & Privacy
- **Rootless Android Accessibility Engine:** Works on Android 13+ (`minSdk 33`) across all ABIs (`arm64-v8a`, `armeabi-v7a`, `x86_64`) without heavy WebRTC native libraries.
- **Hard Security Guards:** Automatically blocks password fields (`isPassword` / sensitive `InputType`), permission dialogs (`permissioncontroller`), package installers, and lock screens.
- **Arabic + English On-Device Safety Gate:** Shows an interactive floating **Allow / Cancel** confirmation card before irreversible actions (`Send`, `Delete`, `Pay`, `Submit`, `إرسال`, `حذف`, `دفع`, `شراء`, multiline text).
- **Encrypted Key Vault:** API keys are encrypted at rest with AES-256-GCM inside `AndroidKeyStore`.
- **Instant Human Takeover:** Touching the screen or locking the phone immediately interrupts the agent.

## Getting an APK via GitHub Actions

1. Push this repository to GitHub (or open a Pull Request).
2. Open the **Actions** tab → **Android CI & Debug APK** → download **`AirPilot-debug-apk`**.
3. For signed release builds, configure these GitHub Repository Secrets and push a tag `v0.1.0`:
   - `AIRPILOT_KEYSTORE_BASE64`
   - `AIRPILOT_KEYSTORE_PASSWORD`
   - `AIRPILOT_KEY_ALIAS`
   - `AIRPILOT_KEY_PASSWORD`

## Provider Setup Guide
See [docs/providers-guide.md](docs/providers-guide.md) for free setup instructions for Google AI Studio (Gemini), OpenRouter `:free`, Groq, and local Ollama.

## Building Locally
Requires JDK 21 and Android SDK 36 (`ANDROID_HOME`):

```bash
./gradlew testDebugUnitTest lintDebug assembleDebug
```

## License & Attribution
MIT License — see [LICENSE](LICENSE) and [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
