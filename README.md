# AirPilot

[![Android CI](https://github.com/0PeterAdel/airpilot/actions/workflows/ci.yml/badge.svg)](https://github.com/0PeterAdel/airpilot/actions/workflows/ci.yml)
[![License: Apache 2.0](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)

**Open-source, free-tier-friendly Android voice & vision agent.** Control apps on your phone using your own AI keys — **no paid proxy subscription required.**

[Download Latest APK](https://github.com/0PeterAdel/airpilot/releases) · [English](#quick-start) · [العربية](#البدء-السريع-بالعربية) · [Providers Guide](docs/providers-guide.md)

---

## Highlights

- **Live Voice First**
  - **Gemini Live** — Real-time bidirectional voice + screen WebSocket (`BidiGenerateContent`) with barge-in audio flushing, live 5-band FFT voice bars, and Accessibility tool calling.
  - **Multi-Provider Ready** — Google AI Studio powers Live Voice by default; OpenRouter (`:free` models + OAuth PKCE), Groq, Ollama, and custom OpenAI-compatible endpoints are supported for verification and background vision/thinking models.
- **Frictionless Provider Setup**
  - **1-tap OpenRouter OAuth PKCE sign-in** (zero backend, zero client secret).
  - Instant live model discovery the moment you sign in or paste an API key.
  - **Smart Auto-Selection** picks fast Vision, deep Thinking, and Live Voice models automatically — with transparent `429`/`503` failover and manual override dropdowns.
- **On-Device Memory & Learning**
  - Private local SQLite database (`airpilot_memory.db`) storing user preferences, distilled **App Playbooks**, and rolling 14-day task history.
  - Say *"Remember that …"* or *"افتكر إن …"* to save preferences locally with zero tokens.
  - Prompt-injection fencing + automatic redaction of passwords, OTPs, API keys, and banking/wallet apps.
- **Clean OLED Interface**
  - Pure `#000000` canvas, animated AirPilot Orb, 3D orbiting installed apps, device-aware Samsung/Android Restricted Settings walkthrough, Dynamic-Island floating `VoiceBars` pill with 1-tap red Stop, 1×1 Home Screen widget, Quick Settings tile, and full English + Arabic (RTL) UI.

---

## Supported Providers

| Provider | Sign-In / Connect | Free Tier? | Notes |
|---|---|---|---|
| **OpenRouter** | 1-tap **Sign in with OpenRouter** (OAuth PKCE) or paste key | Yes (`:free` vision models) | Auto-picks top free multimodal models |
| **Google Gemini** | Paste free AI Studio key | Yes (+ **Gemini Live** voice) | Supports real-time voice + screen WebSocket |
| **Groq** | Paste free GroqCloud key | Yes | Ultra-fast OpenAI-compatible inference |
| **Ollama (Local)** | LAN / Tailscale URL | 100% Free & Private | No API key needed |
| **Custom OpenAI-Compatible** | Base URL + optional key | Depends on host | LM Studio, vLLM, LiteLLM, DeepSeek, etc. |

---

## Quick Start

1. Download and install the latest universal APK (**Android 11–16**) from [Releases](https://github.com/0PeterAdel/airpilot/releases) (or Actions artifacts).
   - *Google Play Protect notice (sideloaded APK)*: Because AirPilot uses Android's `AccessibilityService` and is distributed outside Google Play, Play Protect Enhanced Fraud Protection may block browser downloads. You can verify the APK against `SHA256SUMS`, install cleanly via ADB (`adb install -r AirPilot.apk`), or temporarily pause Play Protect scanning during install and re-enable it immediately after.
2. Open **AirPilot** → tap **Get started**.
3. Sign in with **OpenRouter** (1 tap) or paste a free **Gemini** / **Groq** key — models load and auto-select automatically.
4. Enable **AirPilot Controls** in **Accessibility Settings**:
   - *Android 13–16 / Samsung Galaxy (sideloaded APK)*: open **App info → ⋮ → Allow restricted settings**, then enable **Accessibility → Installed apps → AirPilot Controls**.
5. Tap the glowing **Start** orb!

---

## البدء السريع بالعربية

1. حمّل وثبّت أحدث نسخة APK موحّدة (**أندرويد 11–16**) من صفحة [Releases](https://github.com/0PeterAdel/airpilot/releases).
   - *ملاحظة Google Play Protect*: لأن التطبيق يستخدم `AccessibilityService` ومُحمَّل خارج متجر Google Play، قد يحظر Play Protect التثبيت من المتصفح مؤقتًا. يمكنك التحقق من `SHA256SUMS` والتثبيت عبر ADB (`adb install -r AirPilot.apk`)، أو إيقاف فحص Play Protect مؤقتًا أثناء التثبيت ثم إعادة تفعيله فورًا.
2. افتح تطبيق **AirPilot** واضغط **ابدأ الآن**.
3. سجّل الدخول عبر **OpenRouter** بضغطة واحدة، أو الصق مفتاح **Gemini** / **Groq** المجاني (أو رابط **Ollama** المحلي) — سيتم جلب أفضل وأسرع الموديلات واختيارها تلقائياً.
4. فعّل **تحكم AirPilot** من **إعدادات إمكانية الوصول**:
   - *لأجهزة Samsung Galaxy وأندرويد 13–16*: افتح **معلومات التطبيق ← ⋮ ← السماح بالإعدادات المقيّدة**، ثم **إمكانية الوصول ← التطبيقات المثبّتة ← تحكم AirPilot**.
5. اضغط زر **ابدأ** الدائري المضيء للبدء!

---

## Building & Signing Release APKs

CI builds and tests every push/PR automatically using GitHub Actions (JDK 21 + Android SDK 36).

To enable signed Release APKs in `.github/workflows/release.yml`, generate a private keystore locally (never commit it!) and upload it to **Settings → Secrets and variables → Actions**:

```bash
keytool -genkeypair -v -storetype PKCS12 -keystore airpilot-release.p12 -alias airpilot \
  -keyalg RSA -keysize 4096 -validity 10000
base64 -w0 airpilot-release.p12
```

Add these 4 repository secrets:
- `AIRPILOT_KEYSTORE_BASE64`
- `AIRPILOT_KEYSTORE_PASSWORD`
- `AIRPILOT_KEY_ALIAS`
- `AIRPILOT_KEY_PASSWORD`

Tag a version (`git tag -a v1.0.0 -m "AirPilot v1.0.0" && git push origin v1.0.0`) to produce a draft GitHub Release with the APK and `SHA256SUMS`.

---

## Security & Attribution

See [SECURITY.md](SECURITY.md), [CONTRIBUTING.md](CONTRIBUTING.md), [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md), [DESIGN.md](DESIGN.md), [NOTICE](NOTICE), and [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md). Licensed under the [Apache License 2.0](LICENSE).

AirPilot is an independent open-source project and is not affiliated with Google, OpenAI, OpenRouter, or Groq.
