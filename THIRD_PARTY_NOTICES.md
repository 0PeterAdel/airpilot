# Third-Party Notices

AirPilot is an independent, original open-source project licensed under the **Apache License, Version 2.0** (see [LICENSE](LICENSE) and [NOTICE](NOTICE)).

AirPilot is **not affiliated with, endorsed by, or sponsored by** Google, OpenAI, OpenRouter, or Groq.

## Runtime Dependencies (Apache License 2.0)

- **OkHttp** — https://square.github.io/okhttp/ (Apache License 2.0)
- **Kotlin Coroutines** — https://github.com/Kotlin/kotlinx.coroutines (Apache License 2.0)
- **AndroidX Activity** — https://developer.android.com/jetpack/androidx (Apache License 2.0)
- **Microsoft ONNX Runtime for Android** (`onnxruntime-android`) — https://github.com/microsoft/onnxruntime (MIT License)

## Optional On-Demand Downloaded Models (Not Bundled in APK)

- **Silero VAD (`silero_vad.onnx`, v5.1.2)** — https://github.com/snakers4/silero-vad (MIT License)
- **openWakeWord Feature Extractors (`melspectrogram.onnx`, `embedding_model.onnx`, v0.5.1)** — https://github.com/dscripka/openWakeWord (Apache License 2.0; `embedding_model.onnx` derives from Google's `speech_embedding` Apache 2.0 module)

## Test Dependencies

- **JUnit 4** — https://junit.org/junit4/ (Eclipse Public License 1.0)
- **org.json** — https://github.com/stleary/JSON-java (Public Domain / JSON License)
- **OkHttp MockWebServer** — https://square.github.io/okhttp/ (Apache License 2.0)

## Clean-Room Status

All source files under `app/src/main/`, vector drawables, UI components, accessibility/overlay services, Gemini Live WebSocket engine, OpenRouter OAuth PKCE client, smart model selector, on-device SQLite memory engine, and Arabic/English localization are original AirPilot implementations. No third-party app source files or binary assets are bundled in this repository.
