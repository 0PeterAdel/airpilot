# AirPilot Root MCP & ngrok Bridge Plugin (Beta Scaffold)

This directory contains the beta plugin contract and bridge specification inspired by FreeMCP (`free-device-to-mcp`) for rooted Android devices running AirPilot (Android 11–16 / `minSdk = 30`).

## Architecture
- **Foreground Service + Persistent Notification**: Keeps the MCP server and `ngrok` supervisor alive across OEM background killers.
- **Root Broker (`su -c`)**: Isolates privileged operations behind an explicit `root_enabled` toggle, command guardrails, audit logging, and SHA-256 verification.
- **Tunnel Supervisor**: Manages `ngrok http 127.0.0.1:8765` with health checks and mandatory `Authorization: Bearer <token>`.

## Planned MCP Tools
- `device.shell_su`
- `device.fs_list` / `device.fs_read` / `device.fs_write`
- `device.screen_capture` / `device.screen_stream`
- `device.input_control`
