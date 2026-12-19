# Product — AirPilot

**AirPilot** is an open-source, free-tier-friendly Android voice and vision agent (`io.airpilot.android`, Apache License 2.0) that operates any non-sensitive app on your phone using your own AI provider credentials — no paid proxy subscription required.

## Core modes
- **Gemini Live Mode**: Real-time bidirectional voice + screen WebSocket (`BidiGenerateContent`) with barge-in audio flushing and tool calling.
- **Smart Vision Mode**: Works with any vision-capable provider (OpenRouter `:free`, Google Gemini Free Tier, Groq, local Ollama, or OpenAI-compatible servers) combined with Android's Accessibility UI tree (`#N`) to tap accurately while saving quota.

## Key capabilities (v2)
- **Frictionless setup**: 1-tap OpenRouter OAuth 2.0 PKCE sign-in, instant live model discovery on key paste, smart auto-selection of fast Vision / Thinking / Live Voice models, and transparent HTTP 429/503 fallback.
- **On-device Memory & Learning**: Private local SQLite store (`airpilot_memory.db`) holding user preferences, distilled app playbooks, and rolling 14-day task history with strict prompt-injection fencing and sensitive-app exclusion.
- **Pure OLED experience**: 4-step tactile onboarding, animated AirPilot Orb, 3D orbiting installed apps, device-aware Samsung/Android Restricted Settings walkthrough, Dynamic-Island floating pill with 5-band FFT `VoiceBars`, 1×1 Home Screen widget, and Quick Settings tile.
- **Privacy & safety by default**: `AndroidKeyStore` AES-256-GCM key vault, `allowBackup="false"`, password/OTP/banking exclusion, human-touch instant takeover, and optional confirmation before Send/Delete/Pay/Submit actions.
