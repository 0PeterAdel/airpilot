# AirPilot Root MCP + ngrok Bridge Plugin (`v1.6.0-beta.7`)

AirPilot's built-in **Root MCP + ngrok Bridge** plugin exposes a secure, local-first Model Context Protocol (MCP) server on rooted Android 11–16 devices (`minSdk = 30`, `compileSdk = 37`, `targetSdk = 36`, `io.airpilot.android`) with an optional `ngrok` tunnel supervisor, full **OAuth 2.1 + PKCE + RFC 9207 (`iss`) + Dynamic Client Registration** for ChatGPT / Claude / Cursor, persistent static-domain support across restarts, and guided WakeWord-style setup.

## Architecture

1. **Manifest & Encrypted Config (`RootBridgeConfigStore`)**
   - Plugin descriptor: `app/src/main/assets/plugins/root_mcp_bridge.json` (loaded by `PluginRegistry`).
   - All secrets — a cryptographically random 32-byte (256-bit) **Bearer token** and **ngrok authtoken** — are encrypted at rest with AES-256-GCM inside `AndroidKeyStore` (`KeyVault`), alongside a persistent static `ngrok` domain (`--url https://<domain>`) that stays locked across restarts, app updates, and phone reboots. No secrets are ever written to plaintext preferences, logs, or Git.
2. **Isolated Root Broker (`RootBroker`)**
   - The HTTP server runs as the normal unprivileged app UID; privileged commands execute in isolated `su` subprocesses with multi-path discovery (`/debug_ramdisk/su`, `/sbin/su`, `/system/xbin/su`, `/system/bin/su`, KernelSU/APatch/Magisk paths), interactive `su` fallback, and strict timeouts (`1..120s`).
   - Distinguishes `PERMISSION_DENIED` (`error=13` — Superuser not yet enabled in Magisk / KernelSU / APatch) from `NOT_ROOTED` and offers a 1-tap button to open the installed Root Manager.
   - **Instant Kill-Switch**: Toggling Root Broker OFF in `McpBridgeActivity` or from the persistent notification immediately enforces HTTP `403 Forbidden` on all `device.*` tools.
   - **Destructive Command Guardrails**: Blocks `rm -rf /` (and system/data/boot wipes), `mkfs*`, `dd if=` / `of=/dev/`, `reboot`, `fastboot`, and `flash*` unless `confirm_destructive=true` is explicitly provided.
   - **Audit Log**: Every tool invocation is appended as JSONL to `files/root_mcp_audit.jsonl` (`timestamp`, `tool`, `cmd_hash`, `exit_code`, `duration_ms`, `allowed`).
   - **Integrity**: Computes SHA-256 checksums for file reads, pre/post file writes, and screen captures.
3. **Local MCP HTTP/SSE + OAuth 2.1 Server (`LocalMcpHttpServer` + `McpOAuth2Manager`)**
   - Binds strictly to loopback `127.0.0.1:8765` (refuses `0.0.0.0` or external interfaces) and supports HTTP/1.1 `Content-Length`, `Transfer-Encoding: chunked`, `Expect: 100-continue`, `HEAD`, and CORS.
   - Enforces `Authorization: Bearer <token>` on every MCP/API endpoint (`/health`, `/tools`, `/tools/call`, `/mcp`, `/sse`), accepting either the master AirPilot Bearer Token or an OAuth 2.1 access token, and **rejects tokens in URL query parameters** with `401 Unauthorized`.
   - Publishes RFC 9728 (`/.well-known/oauth-protected-resource`), RFC 8414 (`/.well-known/oauth-authorization-server`), RFC 9207 (`iss` callback parameter), and RFC 7591 (`/oauth/register`) metadata plus PKCE (`S256`) browser consent (`/oauth/authorize`, `/oauth/token`).
   - **ChatGPT (`chatgpt.com/plugins`)**: Paste `https://<your-static-domain>/mcp`, select **Authentication → OAuth** (not *"OAuth or no authentication"*), click **Create as a plugin**, and paste your AirPilot Bearer Token on the consent screen.
   - Issued OAuth access & refresh tokens are stateless HMAC-SHA256 tokens derived from the master AirPilot Bearer Token, so connected sessions survive app restarts and phone reboots seamlessly while rotating the Bearer Token immediately revokes every issued OAuth session.
4. **1-Tap ngrok Engine (`NgrokBinaryManager`) & Tunnel Supervisor (`NgrokSupervisor`)**
   - Downloads the official statically-linked `ngrok` v3 ARM64/ARM binary automatically into `filesDir/bridge/ngrok` with 1 tap and ELF header verification (zero manual binary paths).
   - Generates a private `ngrok.yml` (`chmod 600`) with explicit `dns_resolver_ips` (`8.8.8.8`, `1.1.1.1`) so Go DNS resolution works reliably on Android without `/etc/resolv.conf`.
   - Automatically handles Android 10–15 W^X (`error=13`) by staging atomically (`mv -f`) with PID tracking (`/data/local/tmp/airpilot_ngrok.pid`) and launching via `su` when direct `execve` from `app_data_file` is blocked.
   - Supports persistent static domains (`--url https://<domain>`, claimable free at `https://dashboard.ngrok.com/domains`), polls `http://127.0.0.1:4040/api/tunnels` (plus stdout `url=https://...`), and reconnects automatically with exponential backoff (`2s -> 60s`).
5. **Android 15 Foreground Service (`RootMcpBridgeService`) & Auto-Restore (`BootAndPackageReceiver`)**
   - Declared with `android:exported="false"`, `android:stopWithTask="false"`, and `android:foregroundServiceType="specialUse|dataSync"`.
   - Holds `PARTIAL_WAKE_LOCK` and `WifiLock` while active, survives UI `finish()`, and automatically restarts after device reboot or app update when enabled.
   - Persistent `IMPORTANCE_LOW` ongoing notification showing `ROOT ON/OFF`, live ngrok URL, and quick actions: **Copy URL**, **Toggle Root**, and **Stop**.

## Endpoints & MCP Tools

| Endpoint | Method | Purpose |
| --- | --- | --- |
| `/.well-known/oauth-protected-resource` | `GET` | RFC 9728 Protected Resource Metadata (public for OAuth discovery) |
| `/.well-known/oauth-authorization-server` | `GET` | RFC 8414 Authorization Server Metadata (public for OAuth discovery) |
| `/oauth/register` | `POST` | RFC 7591 Dynamic Client Registration (ChatGPT / Claude / Cursor) |
| `/oauth/authorize` | `GET`/`POST` | Dark OLED consent screen verifying your AirPilot Bearer Token |
| `/oauth/token` | `POST` | OAuth 2.1 PKCE (`S256`) token & refresh exchange (double-POST safe) |
| `/health` | `GET` | Bridge health, root toggle/availability, ngrok state/URL, uptime |
| `/tools` | `GET` | Lists registered MCP tool schemas |
| `/tools/call` | `POST` | Direct REST tool invocation (`{"name": "...", "arguments": {...}}`) |
| `/mcp` | `POST`/`GET`/`DELETE` | Streamable HTTP MCP JSON-RPC 2.0 (`initialize`, `ping`, `tools/list`, `tools/call`) |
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
