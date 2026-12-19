# Third-Party Notices & Attribution

AirPilot is an independent, open-source project licensed under the **MIT License** (see [LICENSE](LICENSE)).
AirPilot is **not affiliated with, endorsed by, or sponsored by** Fun, Inc. (Joyride), OpenAI, Google, OpenRouter, or Groq.

---

## 1. Joyride (`fundotinc/joyride`) — Selected `kernel/service/` Primitives (MIT License)

AirPilot adapts a small set of low-level Android Accessibility & overlay helper primitives solely from Joyride's root **MIT-licensed** `kernel/service/` module:

- `input/GestureDispatcher.kt` (gesture dispatch synchronized with cursor)
- `input/SafeTextEditor.kt` (safe IME text entry without touching the clipboard)
- `input/SystemGuards.kt` (password/system/installer blocking guards)
- `service/ControlAccessibilityService.kt` (window target resolution & focus tracking)
- `overlay/CursorIdle.kt`, `overlay/InkMarks.kt`, `overlay/BubbleDrawable.kt`, `overlay/BannerView.kt`, `overlay/InkView.kt`, `overlay/PointerView.kt`, `overlay/OverlayManager.kt`

**Explicit exclusions:** AirPilot does **not** include, copy, or redistribute:
- Any file under Joyride's `app/src/main/java/inc/fun/joyride/art/` directory (Apache-2.0 / Fun Limited Liability Company).
- Any Joyride binary or visual asset (`cursor.png`, `allow_restricted_settings.mp4`, `fun_mark.xml`, the "Joy" two-eyed mascot, or screenshots).
- Any OpenAI Skydive / WebRTC / ChatGPT authentication or proxy code.

All AirPilot branding, geometric cyan glider icon, OLED design system (`DarkSheets`, `AirPilotOrbView`, `AppOrbitView`, `RestrictedSettingsGuideView`, `FloatingHudPill`, `VoiceBarsView`, `VoiceLevels`), Gemini Live WebSocket engine, OpenRouter OAuth PKCE flow, `SmartModelSelector`, `ResilientVisionProvider`, `ModelCatalog`, `KeyVault`, `MemoryEngine` / SQLite database, `OnDeviceSafetyGate`, `UiTreeExtractor`, `AgentOrchestrator`, `InstantCommands`, `MemoryActivity`, `ProviderSettingsActivity`, `MainActivity`, and Arabic localization are original AirPilot work.

### Original MIT License Notice (Joyride)

```text
MIT License

Copyright (c) 2026 Thomas Dimson and contributors

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

Source: https://github.com/fundotinc/joyride

---

## 2. Freefall (`walidboulanouar/freefall`) — Architectural Inspiration (MIT License)

AirPilot took architectural inspiration (no verbatim code copied) from Freefall's multi-provider HTTP/WebSocket design, Gemini Live context compression / session resumption concepts, prompt-injection fencing for local memory, and multilingual safety keywords.

```text
MIT License

Copyright (c) 2026 Freefall contributors

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

Source: https://github.com/walidboulanouar/freefall

---

## 3. Runtime Libraries (Apache License 2.0)

- **OkHttp** — https://square.github.io/okhttp/ (Apache License 2.0)
- **Kotlin Coroutines** — https://github.com/Kotlin/kotlinx.coroutines (Apache License 2.0)
- **AndroidX Activity** — https://developer.android.com/jetpack/androidx (Apache License 2.0)
