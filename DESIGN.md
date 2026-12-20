# Design System — AirPilot v2

## Aesthetic direction
Quiet **OLED Precision** — true `#000000` black canvas with `#111318` elevated surfaces, single `1dp` translucent hairlines (`#232836`), and **one signature luminous focal element per screen** (the cobalt-cyan AirPilot Orb).

## Color tokens (`res/values/colors.xml` & `UiKit.kt`)
| Token | Hex | Role |
|---|---|---|
| `bg_primary` | `#000000` | OLED canvas |
| `bg_surface` | `#111318` | Primary card / sheet / composer |
| `bg_surface_alt` | `#181C24` | Input / secondary pill / icon chip |
| `border_subtle` | `#232836` | Single hairline border (no ghost double shadows) |
| `cta_fill` / `cta_ink` | `#FFFFFF` / `#0A0D12` | High-contrast primary action pill (>19:1) |
| `accent_primary` | `#3B82F6` | Orb core & active toggles |
| `accent_cyan` | `#22D3EE` | Active Live presence & links |
| `status_ok` | `#22C55E` | Verified connections / high-confidence playbooks |
| `status_warn` | `#F59E0B` | Missing Accessibility / fallback notice |
| `status_stop` | `#EF4444` | Stop button & destructive actions only |
| `text_primary` | `#F4F6FA` | Headings & primary copy (>18:1 on `#000000`) |
| `text_secondary` | `#A1A8B3` | Captions & metadata (>8.5:1 on `#000000`) |

## Layout & ergonomics
- Full edge-to-edge `WindowInsets.Type.systemBars() | displayCutout() | ime()` padding on every screen (Android 15/16 `targetSdk = 36`).
- Full RTL mirroring (`android:supportsRtl="true"`, `values-ar/strings.xml`, `autoMirrored="true"` directional icons).
- Primary CTA height: `54dp` full pill (`999dp` radius) with spring press feedback (`scale 0.965f` → `OvershootInterpolator`).
- All continuous animations honor `ValueAnimator.areAnimatorsEnabled()` for reduced motion.
- Icons are crisp single-weight vector drawables (no emoji standing in for UI icons).

---

## Web Launch Site Design System (Daylight Studio × Pure OLED Hardware)

### Aesthetic direction
**"Daylight Studio × Pure OLED Hardware"** — a tactile Warm Alabaster editorial canvas (`#F7F6F2`) paired with cool titanium architectural studio plinths (`#E5ECF4 → #EDEFF2`) where AirPilot's real Pure OLED (`#090C11`) Android 15 hardware frames stand out with razor-sharp figure-ground contrast. The page opens inside a framed Daylight Architectural Hero card (`#E2ECF7 → #EDF2F8 → #F4F5F2`) and closes inside an inverted Pure OLED Obsidian showcase card (`#090C11`).

### Typography pairing
| Role | Font Family | Weights | Tracking / Leading |
|---|---|---|---|
| Display (Latin) | `Bricolage Grotesque` (variable `opsz`) | `600`, `700`, `800` | Hero `-0.04em` / `0.98`; H2 `-0.034em` / `1.04` |
| Body & UI (Latin) | `DM Sans` | `400`, `500`, `600`, `700` | `0` / `1.6` |
| Arabic RTL (`html[lang="ar"]`) | `IBM Plex Sans Arabic` | `400`, `500`, `600`, `700` | `0` / display `1.16`, body `1.68` |
| Code & data (`<code>`, `<pre>`) | `JetBrains Mono` | `400`, `500` | `0` / `1.55` (checksums, ADB commands, tool names only) |

Type scale: Hero `h1` `clamp(3.1rem, 5.8vw, 5.15rem)`, Section `h2` `clamp(2.2rem, 4.1vw, 3.35rem)`, `h3` `clamp(1.12rem, 1.45vw, 1.3rem)`, Lead `clamp(1.04rem, 1.3vw, 1.18rem)`, Body `0.97rem`, Small `0.875rem`, XS `0.78rem`.

### Three-role color system (`website/tokens.css` — zero raw hex in `website/styles.css`)
| Role | Token | Value | Contrast check |
|---|---|---|---|
| Surface — Canvas | `--bg-page` | `#F7F6F2` | Base editorial canvas |
| Surface — Band | `--bg-subtle` | `#EEEDE7` | Alternating limestone band |
| Surface — Hero | `--bg-hero` | `linear-gradient(160deg, #E2ECF7 0%, #EDF2F8 52%, #F4F5F2 100%)` | Framed opening card |
| Surface — Plinth | `--bg-plinth` | `linear-gradient(155deg, #E5ECF4 0%, #EDEFF2 58%, #E6E9EE 100%)` | Demo phone studio backdrop |
| Surface — Hardware / Closing | `--bg-oled` | `#090C11` | Android bezels, code block, closing card |
| Surface — Hairline | `--border-hairline` | `rgba(11, 15, 23, 0.11)` | Open editorial dividers |
| Ink — Primary | `--ink-primary` | `#0B0F17` | `17.74:1` on `#F7F6F2`, `16.05:1` on `#E2ECF7` |
| Ink — Secondary | `--ink-secondary` | `#475162` | `7.41:1` on `#F7F6F2`, `6.70:1` on `#E2ECF7` |
| Ink — Muted | `--ink-muted` | `#5C6678` | `5.35:1` on `#F7F6F2`, `4.85:1` on `#E2ECF7` |
| Ink — On Dark | `--ink-on-dark` / `--ink-on-dark-muted` | `#F4F6FA` / `#A1A9B8` | `18.10:1` / `8.28:1` on `#090C11` |
| Accent — Signal Cyan (light) | `--accent` | `#02677E` | `5.99:1` on `#F7F6F2`, `5.42:1` on `#E2ECF7`, `5.52:1` on `#EEEDE7` |
| Accent — Signal Cyan (dark) | `--accent-bright` | `#22D3EE` | `10.84:1` on `#090C11` (OLED phone UI & closing card only) |
| Accent — Soft Tint | `--accent-soft` | `rgba(2, 122, 148, 0.085)` | Active comparison column tint |
| Functional Status (light) | `--status-ok` / `--status-stop` | `#166534` / `#B91C1C` | `6.08:1` on `#EEEDE7` / `5.52:1` on `#EEEDE7` |

### Layout rhythm & whitespace
No two consecutive sections share a layout pattern:
1. **Framed Daylight Hero** (`#E2ECF7 → #F4F5F2`, inline navbar inside top of frame, scrolled slim sticky bar only after leaving Hero): editorial left column + emerging real Android 15 phone (`screen-providers.webp`) + sculptural rounded 3D AirPilot cursor (**no circle around cursor**).
2. **`#demo` — Interactive Hairline Split**: flat hairline-divided state rows on start + framed titanium plinth holding the opaque 4-state Android 15 simulator on end, with corner circular Replay/Pause controls.
3. **`#screens` — Flipped Limestone Gallery**: uncropped full-height Android 15 phone (`height: clamp(480px, 64vh, 600px)`) on start + hairline typographic selector rows on end.
4. **`#compare` — Open Architectural Spec Table**: alabaster canvas, borderless-outer horizontal-rule table with tinted `AirPilot` column capped by `--accent`.
5. **`#install` — Two-Column Utility Blueprint**: limestone band, asymmetric open columns divided by a single vertical hairline (direct APK + SHA-256 on start, OS-tabbed OLED ADB command block on end).
6. **`#faq` — Editorial Split Accordion**: alabaster canvas, sticky left heading + single-column hairline `<details>` accordion on end.
7. **Closing Pure OLED Showcase (`#get-app`)**: framed rounded `#090C11` card inverting back into AirPilot's OLED identity with a centered tilted Android 15 phone (`screen-access.webp`) rising from the bottom edge.
8. **Minimal Footer**: single horizontal link row + copyright + independence disclaimer.

### Explicit Anti-Slop Contract (STRICTLY FORBIDDEN)
- NO generic dark "AI SaaS" purple/blue glowing blurred radial blobs.
- NO default flat Inter-everywhere typography hierarchy.
- NO repetitive bordered card stacks (in `#demo`, `#screens`, `#install`, or `#faq`).
- NO empty placeholder boxes, fake grey rectangles, or decorative `01/02` numbering.
- NO floating translucent pill navbar bleeding over scrolled content.
- NO circle or orb ring surrounding the Hero sculptural rounded cursor.
- NO translucent overlay double-exposure inside `#demo` screen transitions (all app views are 100% opaque with synchronized hide/slide).
- NO raw hex literals in `website/styles.css`.
