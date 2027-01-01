# Free & Open-Source Provider Setup Guide

AirPilot works with zero paid subscriptions. Open **AirPilot → ••• → AI Provider & Models** to connect any provider below:

## 1. Google Gemini (Free Tier — Default for Live Voice)
1. Get a free API key from `https://aistudio.google.com/apikey`.
2. Select **Google Gemini**.
3. Tap **Paste Google AI Studio key** (or paste into the encrypted API key field).
4. AirPilot checks the available models. Auto favors full Flash over comparable Lite models for screen control and ranks conversational models separately for Live Voice. Turbo and Data Saver favor lighter vision models. A stronger reasoning model can help when ordinary steps fail. To reselect models for the current profile, tap **Refresh list** and save. This replaces manual selections. Actual speed, cost and quotas depend on your provider.
5. Tap **Verify connection**, then **Save settings**.

> Your Google AI Studio key is stored encrypted inside `AndroidKeyStore` and shared automatically with **Gemini Live Voice**.

## 2. OpenRouter (`:free` Vision & Reasoning Models)
1. Select **OpenRouter**.
2. Tap **Sign in with OpenRouter** (official OAuth 2.0 PKCE loopback flow — no backend or client secret), *or* create a key at `https://openrouter.ai/keys` and paste it.
3. AirPilot automatically loads the live catalog and prioritizes currently active `:free` vision models.

## 3. Groq (Fast Free Tier)
1. Create a free key at `https://console.groq.com/keys`.
2. Select **Groq**, paste your key, and AirPilot fetches available models automatically.

## 4. Ollama / LM Studio (100% Free, Local & Private — No API Key)
1. Run Ollama on your computer on the same Wi-Fi (or over Tailscale):
   ```bash
   OLLAMA_HOST=0.0.0.0:11434 ollama serve
   ollama pull qwen2.5vl:7b
   ```
2. Select **Ollama / Local Server** in AirPilot.
3. Set Server URL to `http://<YOUR_PC_LAN_IP>:11434/v1` (no API key required).
4. Tap **Verify connection** and **Save settings**.

> Note: AirPilot enforces `https://` (`wss://` for Gemini Live) on all public internet endpoints and only allows cleartext `http://` for loopback (`localhost`, `127.0.0.1`) and private LAN/Tailscale ranges (`192.168.x.x`, `10.x.x.x`, `172.16-31.x.x`, `100.x.x.x`).
