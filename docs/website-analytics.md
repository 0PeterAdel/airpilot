<!-- SPDX-License-Identifier: Apache-2.0
     Copyright 2026 Peter Adel / AirPilot Contributors
     https://github.com/0PeterAdel/airpilot -->

# AirPilot Website Analytics (Umami Cloud)

The AirPilot landing page (`https://0peteradel.github.io/airpilot/`) uses optional, cookieless **Umami Cloud** analytics injected at build time by [`.github/workflows/pages.yml`](../.github/workflows/pages.yml).

> **Note:** The AirPilot **Android app** (`io.airpilot.android`) remains 100% zero-trackers and zero-analytics. Tracking applies strictly to the project website.

## Setup (2 steps)

1. Create a free account at <https://cloud.umami.is> and add a website with domain **`0peteradel.github.io`** (you can keep the name `AirPilot Website`).
2. Copy the website's UUID (`Website ID`) and save it as a GitHub Actions repository variable named **`UMAMI_WEBSITE_ID`**:
   - Via GitHub UI: **Settings → Secrets and variables → Actions → Variables → New repository variable**
     - Name: `UMAMI_WEBSITE_ID`
     - Value: `<your-uuid>`
   - Or via `gh` CLI:
     ```bash
     gh variable set UMAMI_WEBSITE_ID --body "<your-uuid>"
     ```
   - *(Optional)* If you self-host Umami, also set `UMAMI_SCRIPT_URL` to `https://<your-host>/script.js`. Defaults to `https://cloud.umami.is/script.js`.
3. Re-run the **Deploy GitHub Pages** workflow (`workflow_dispatch` or push to `main`). The workflow validates the UUID and HTTPS script URL before injecting `<script defer src="..." data-website-id="..." data-domains="0peteradel.github.io"></script>` into `website/index.html` and `website/privacy.html`.

When `UMAMI_WEBSITE_ID` is empty, the workflow cleanly strips the `<!-- __AIRPILOT_ANALYTICS__ -->` placeholder and deploys without any analytics script.

## Tracked Events

In addition to automatic page views, timestamps, countries, referrers, devices, OS, and browsers, the following custom events are recorded:

| Event | Properties | Trigger / Location |
| --- | --- | --- |
| `download_apk` | `source`: `hero` \| `install` \| `closing` | Direct GitHub Releases `AirPilot.apk` download buttons |
| `download_uptodown` | `source`: `hero` \| `install` \| `closing` | Uptodown store badges |
| `download_obtainium` | `source`: `hero` \| `install` \| `closing` | Obtainium redirect badges |
| `copy_adb_install` | `os`: `unix` \| `win` | Copy button for the one-line ADB install command |
| `copy_sha256` | — | Copy button for the APK SHA-256 checksum |
| `cta_scroll_install` | `source`: `sticky_bar` \| `nav` \| `hero_adb` | In-page navigation CTAs scrolling to `#install` |
| `github_repo` | `source`: `nav` \| `footer` | Links to the main GitHub repository |
| `github_releases` | `source`: `install` \| `closing` \| `footer` | Links to GitHub Releases / release notes |
| `github_discussions` | `source`: `faq` \| `footer` | Links to GitHub Discussions |
| `github_security` | `source`: `footer` | Link to GitHub Security Advisories |
| `github_license` | `source`: `hero` \| `closing` \| `footer` | Links to the Apache 2.0 `LICENSE` file |
| `github_providers_guide` | `source`: `install` | Link to `docs/providers-guide.md` |
| `github_contribute` | `target`: `issues` \| `contributing` | Links inside the FAQ contribution answer |
| `virustotal_check` | `source`: `hero` \| `install` | Links to VirusTotal scan results |
| `privacy_policy` | `source`: `footer` | Footer link to `privacy.html` |
| `lang_switch` | `to`: `en` \| `ar` | Language switcher button clicks |
