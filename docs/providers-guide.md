# Free & Open-Source Provider Setup Guide

AirPilot works with zero paid subscriptions. Pick any provider below inside **AirPilot → Providers**:

## 1. Google Gemini (Free Tier — Works for Both Mode 1 Live & Mode 2 Smart Vision)
1. Get a free API key from `https://aistudio.google.com/apikey`.
2. In AirPilot → **Providers**, select **Google Gemini (Free Tier)**.
3. Default Smart Vision model: `gemini-2.5-flash` (or `gemini-2.5-flash-lite` for even faster replies).
4. Default Live Voice model: `gemini-2.5-flash-native-audio-preview-12-2025` (update to the latest Gemini Live model ID listed in Google AI Studio if Google rotates preview tags).
5. Paste your key, tap **Test Provider Connection**, then **Save Settings**.

## 2. OpenRouter (`:free` Models — Free Tier)
1. Create a key at `https://openrouter.ai/keys`.
2. Select **OpenRouter (Free & Paid Models)**.
3. Set any vision-capable `:free` model (for example `qwen/qwen2.5-vl-72b-instruct:free` or another currently active free vision model from OpenRouter's catalog).

## 3. Groq (Fast Free Tier)
1. Create a free key at `https://console.groq.com/keys`.
2. Select **Groq (Fast Free Tier)** and use a vision model such as `meta-llama/llama-4-scout-17b-16e-instruct`.

## 4. Ollama / LM Studio (100% Free, Local, & Private — No API Key)
1. Run Ollama on your computer on the same Wi-Fi (or over Tailscale):
   ```bash
   OLLAMA_HOST=0.0.0.0:11434 ollama serve
   ollama pull qwen2.5vl:7b
   ```
2. Select **Ollama / Local Server (100% Free)** in AirPilot.
3. Set Base URL to `http://<YOUR_PC_LAN_IP>:11434/v1` (leave API Key blank).
4. Tap **Test Provider Connection** and **Save Settings**.

> Note: AirPilot enforces `https://` for all public internet endpoints and only permits cleartext `http://` for loopback (`localhost`, `127.0.0.1`) and private LAN/Tailscale ranges (`192.168.x.x`, `10.x.x.x`, `172.16-31.x.x`, `100.x.x.x`).
