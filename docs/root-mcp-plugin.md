# AirPilot Root MCP + ngrok Bridge Plugin (`v1.6.0-beta.2`)

AirPilot's built-in **Root MCP + ngrok Bridge** plugin exposes a secure, local-first Model Context Protocol (MCP) server on rooted Android 11–16 devices (`minSdk = 30`, `compileSdk = 37`, `targetSdk = 36`, `io.airpilot.android`) with an optional `ngrok` tunnel supervisor.

## Architecture

1. **Manifest & Encrypted Config (`RootBridgeConfigStore`)**
   - Plugin descriptor: `app/src/main/assets/plugins/root_mcp_bridge.json` (loaded by `PluginRegistry`).
   - All secrets — a cryptographically random 32-byte (256-bit) **Bearer token** and optional **ngrok authtoken** — are encrypted at rest with AES-256-GCM inside `AndroidKeyStore` (`KeyVault`). No secrets are ever written to plaintext preferences, logs, or Git.
2. **Isolated Root Broker (`RootBroker`)**
   - The HTTP server runs as the normal unprivileged app UID; privileged commands execute in isolated `su -c` subprocesses with strict timeouts (`1..120s`).
   - **Instant Kill-Switch**: Toggling Root Broker OFF in `McpBridgeActivity` or from the persistent notification immediately enforces HTTP `403 Forbidden` on all `device.*` tools.
   - **Destructive Command Guardrails**: Blocks `rm -rf /` (and system/data/boot wipes), `mkfs*`, `dd if=` / `of=/dev/`, `reboot`, `fastboot`, and `flash*` unless `confirm_destructive=true` is explicitly provided.
   - **Audit Log**: Every tool invocation is appended as JSONL to `files/root_mcp_audit.jsonl` (`timestamp`, `tool`, `cmd_hash`, `exit_code`, `duration_ms`, `allowed`).
   - **Integrity**: Computes SHA-256 checksums for file reads, pre/post file writes, and screen captures.
3. **Local MCP HTTP/SSE Server (`LocalMcpHttpServer`)**
   - Binds strictly to loopback `127.0.0.1:8765` (refuses `0.0.0.0` or external interfaces).
   - Enforces `Authorization: Bearer <token>` on **every** endpoint (`/health`, `/tools`, `/tools/call`, `/mcp`, `/sse`) using constant-time comparison and **rejects tokens in URL query parameters** with `401 Unauthorized`.
   - Enforces `max_payload_bytes` (default `4 MiB`, returns `413 Payload Too Large` on overflow).
4. **ngrok Tunnel Supervisor (`NgrokSupervisor`)**
   - Runs `ngrok http 127.0.0.1:8765 --log=stdout` passing `NGROK_AUTHTOKEN` via process environment (never CLI arguments).
   - Auto-discovers `ngrok` across app `nativeLibraryDir`, `files/bin/ngrok`, Termux (`/data/data/com.termux/files/usr/bin/ngrok`), and `/data/local/tmp/ngrok`.
   - Polls `http://127.0.0.1:4040/api/tunnels` to extract the public HTTPS URL and reconnects automatically with exponential backoff (`2s -> 60s`).
5. **Android 15 Foreground Service (`RootMcpBridgeService`)**
   - Declared with `android:exported="false"`, `android:stopWithTask="false"`, and `android:foregroundServiceType="specialUse|dataSync"`.
   - Holds `PARTIAL_WAKE_LOCK` and `WifiLock` while active and survives UI `finish()`.
   - Persistent `IMPORTANCE_LOW` ongoing notification showing `ROOT ON/OFF`, live ngrok URL, and quick actions: **Copy URL**, **Toggle Root**, and **Stop**.

## Endpoints & MCP Tools

| Endpoint | Method | Purpose |
| --- | --- | --- |
| `/health` | `GET` | Bridge health, root toggle/availability, ngrok state/URL, uptime |
| `/tools` | `GET` | Lists registered MCP tool schemas |
| `/tools/call` | `POST` | Direct REST tool invocation (`{"name": "...", "arguments": {...}}`) |
| `/mcp` | `POST` | MCP JSON-RPC 2.0 (`initialize`, `ping`, `tools/list`, `tools/call`) |
| `/sse` | `GET` | Server-Sent Events transport announcing `/mcp` endpoint & heartbeats |

### Registered Tools
- `health` — Bridge health, root availability (`su -c id`), ngrok URL, and uptime.
- `device.shell_su` — Execute `su -c` command (`cmd`, `timeout_sec <= 120`, `confirm_destructive`).
- `device.fs_list` — List directory entries (`path`, `max_entries`).
- `device.fs_read` — Read byte slice (`path`, `offset`, `limit`, `encoding`: `utf8|base64`) with `sha256`.
- `device.fs_write` — Write bytes (`path`, `content`, `encoding`, `append`, `confirm_destructive`) with `sha256_before`, `sha256_after`, and `verified`.
- `device.screen_capture` — Capture PNG via `su -c screencap -p` with `sha256` and optional `chunk_size`/`chunk_index`.
- `device.screen_stream` — Manage TTL-bounded temporary screen streaming sessions (`start`, `status`, `frame`, `stop`) with auto-expiry.
- `device.input_control` — Inject `tap`, `swipe`, `text`, or `key` events via `su -c input`.

## Quick Verification Example

```bash
# Unauthenticated request -> 401 Unauthorized
curl -i http://127.0.0.1:8765/health

# Query-param token -> 401 Unauthorized (rejected)
curl -i "http://127.0.0.1:8765/health?token=$TOKEN"

# Authenticated health check -> 200 OK
curl -H "Authorization: Bearer $TOKEN" http://127.0.0.1:8765/health

# MCP JSON-RPC tools/list
curl -X POST http://127.0.0.1:8765/mcp \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}'
```
