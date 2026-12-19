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
