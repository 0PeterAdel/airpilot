# Security Policy

## Privacy & safety guarantees
- **Local encrypted credentials**: API keys (including OpenRouter OAuth keys) are encrypted at rest with AES-256-GCM inside `AndroidKeyStore` and excluded from cloud backups (`allowBackup="false"`).
- **Strict transport security**: Remote endpoints require `https://` (`wss://` for Gemini Live). Cleartext `http://` is permitted only for loopback or private LAN servers (`localhost`, `127.0.0.1`, `192.168.x.x`, `10.x.x.x`, `172.16-31.x.x`, `100.x.x.x`).
- **On-device Memory & Learning**: Stored strictly in app-private SQLite (`airpilot_memory.db`). Password fields, OTPs/2FA codes, API-key-like tokens, and banking/wallet/authenticator apps are automatically excluded. All recalled memory is wrapped inside prompt-injection fence delimiters.
- **Human control**: One-tap Stop button stays reachable on the floating HUD pill across every app; human touch immediately interrupts audio playback and cancels pending Smart Vision actions.

## Reporting a vulnerability
Please do **not** open a public GitHub issue for security vulnerabilities. Use GitHub's **Security Advisories** tab (`Report a vulnerability`) on `0PeterAdel/airpilot` with reproduction steps and affected version.
