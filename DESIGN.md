---
version: alpha
name: Obsidian Mist
description: "Black glass with a cold breath on it: a near-black canvas fogged toward glacier blue-grey at the edges, frosted-smoke panels with a 1pt rim light, and thin white line icons. One element per screen glows in glacier blue — a dial arc or light-trail chart — and headlines turn Semibold only on payload words."
colors:
  primary: "#F4F7FA"
  accent: "#9DC5E3"
  dark:
    canvas: "#0B0C0E"
    canvas-haze-top: "#1B1D20"
    canvas-haze-edge: "#445664"
    panel: "#FFFFFF0F"
    panel-strong: "#FFFFFF1A"
    rim: "#FFFFFF1F"
    divider: "#FFFFFF14"
    well: "#FFFFFF24"
    track: "#FFFFFF1A"
    ink: "#F4F7FA"
    secondary: "#A9B4BE"
    tertiary: "#6C7780"
    glow: "#9DC5E3"
    glow-halo: "#9DC5E359"
    positive: "#8FD3A6"
    negative: "#E8948A"
    amber: "#F0A93B"
  light:
    canvas: "#DCE9F2"
    canvas-haze-top: "#EEF4F8"
    canvas-haze-edge: "#B9CCDA"
    panel: "#FFFFFFB3"
    panel-strong: "#FFFFFFD9"
    rim: "#FFFFFFCC"
    divider: "#1012141A"
    well: "#10121414"
    track: "#1012141F"
    ink: "#101214"
    secondary: "#4A5560"
    tertiary: "#8593A0"
    glow: "#4F86B0"
    glow-halo: "#9DC5E366"
    positive: "#2F8A55"
    negative: "#C2493E"
    amber: "#C98418"
typography:
  hero-figure: { fontFamily: SF Pro Display, fontSize: 44px, fontWeight: 500, lineHeight: 1.0, letterSpacing: -0.9px }
  figure: { fontFamily: SF Pro Display, fontSize: 36px, fontWeight: 500, lineHeight: 1.05, letterSpacing: -0.6px }
  headline: { fontFamily: SF Pro Display, fontSize: 25px, fontWeight: 400, lineHeight: 1.2, letterSpacing: -0.3px }
  stat-value: { fontFamily: SF Pro Text, fontSize: 17px, fontWeight: 500, lineHeight: 1.2, letterSpacing: -0.2px }
  row-title: { fontFamily: SF Pro Text, fontSize: 15px, fontWeight: 600, lineHeight: 1.25, letterSpacing: -0.15px }
  body: { fontFamily: SF Pro Text, fontSize: 14px, fontWeight: 400, lineHeight: 1.35, letterSpacing: -0.1px }
  value: { fontFamily: SF Pro Text, fontSize: 15px, fontWeight: 500, lineHeight: 1.2, letterSpacing: 0px }
  delta: { fontFamily: SF Pro Text, fontSize: 12px, fontWeight: 500, lineHeight: 1.2, letterSpacing: 0px }
  meta: { fontFamily: SF Pro Text, fontSize: 12px, fontWeight: 400, lineHeight: 1.3, letterSpacing: 0px }
  micro-label: { fontFamily: SF Pro Text, fontSize: 10px, fontWeight: 500, lineHeight: 1.2, letterSpacing: 0.8px }
  tab: { fontFamily: SF Pro Text, fontSize: 10px, fontWeight: 500, lineHeight: 1.0, letterSpacing: 0px }
rounded:
  bar: 2px
  icon-tile: 14px
  segment: 9999px
  panel: 24px
  panel-hero: 28px
  pill: 9999px
  tab-capsule: 9999px
  glyph-button: 9999px
spacing:
  margin: 20px
  panel-padding: 16px
  panel-gap: 14px
  section-gap: 24px
  row-height: 50px
  icon-tile: 48px
  glyph-button: 40px
  tab-height: 60px
---

## Project overrides

- **Cross-platform tokens**: All Obsidian Mist colors, typography, radii, spacing, and press motion live in centralized token files for both Web (`web/src/theme/tokens.ts`, `web/src/theme/obsidian-mist.scss`) and native Android (`mobile-android/src/local/ai/anywhere/DesignTokens.java`).
- **Default dark & light themes (v0.8.44 pipeline)**: Preserve stored default palette IDs `graphite-night` (dark primary, "黑曜冷雾 / Obsidian Mist") and `graphite-day` (light "Mist" derivative, "冰川浅雾 / Glacier Mist") via `web/src/graphite-palettes.ts` synced to `mobile-android/assets/graphite-themes.json`, while also harmonizing `obsidian` / `crystal`. Secondary built-in presets (`night-owl`, `prism`, `warm`, `alabaster`), all 7 GitHub themes, custom theme import, and compact density remain 100% preserved.
- **WCAG AA opaque fallback pairs**: In `graphite-palettes.ts` / `graphite-themes.json` (used where opaque surfaces & ≥4.5:1 ink contrast are required across text/muted/accent/secondary), Light Mist uses `#336790` (glacier ink) and `#247245` (sage ink) for ≥4.7:1 contrast on `#DCE9F2`/`#E5F0F7`/`#F5F9FC`, while luminous emitted glows keep exact `#9DC5E3` (dark) and `#4F86B0` (light).
- **Desktop Web & Android workspaces**: Keep desktop multi-pane layout (sidebar rail, conversation stage, outline drawer, publication/run workbench, collaboration room split view) and all Android 0.8.44 standalone phone Agent workspaces (`LocalAgentUi`, `AssistWorkspace`, `ResearchRoomUi`, `AssistantChats`, `TaskInboxUi`) fully intact, applying Obsidian Mist surfaces, 1px rim lights, typography, and accent restraint idiomatically.
- **Controls & CJK typography**: Primary send and confirmation pills use high-contrast monochrome ink fills (`#F4F7FA` / `#0B0C0E` in dark; `#101214` / `#F4F7FA` in light); glacier `#9DC5E3` / `#4F86B0` is reserved for one restrained focus/live-status glow per screen. Chinese copy uses PingFang SC / Microsoft YaHei UI / system sans with Regular vs Semibold contrast, `+0.4px` micro-label tracking (no CJK uppercase), and `tabular-nums` for telemetry, quotas, timers, and diffs.

# Design System: Obsidian Mist (iOS)

All dimensions are iOS points (front matter writes px; 1px = 1pt). Reference device: iPhone 17 Pro, 402pt wide.

## 1. Visual Theme & Atmosphere

Obsidian Mist is black glass with a cold breath on it. Canvas `#0B0C0E` is never flat: a slow vertical haze lifts it to `#1B1D20` and bleeds blue-grey `#445664` into the edges, like fog behind glass. On it sit **frosted-smoke panels** — white 6–10 % over heavy blur, 1pt rim of white 12 % — panes of smoked glass, not grey boxes.

The signature move is **glow, not fill**: each screen owns exactly one luminous element in glacier `#9DC5E3` — the home dial's arc with a bright head dot, or the price line drawn as a light trail. Everything else is white, grey and thin line work.

One neo-grotesk carries the voice: headlines are one sentence where Regular turns **Semibold only on the payload words**, under a 10pt uppercase tracked eyebrow. Figures are Medium 36–44, compact units. Dark is the primary mode; light ("mist") is a derivative.

**Key Characteristics:**
- Canvas `#0B0C0E` hazed to `#1B1D20` / `#445664` edges, never flat black
- Frosted panels: white 6 % + `.ultraThinMaterial`, 1pt rim white 12 %, radius 24, no shadow
- One glacier glow per screen (dial arc or chart trail) with luminous head dot
- 10pt uppercase micro-labels, +0.8pt tracking, tertiary `#6C7780`
- 1.5pt line icons, white 80 %; 40pt frosted circular glyph buttons
- Floating frosted tab capsule, selected item in a lighter inner capsule
- Deltas muted sage `#8FD3A6` / coral `#E8948A`
- Dense lists in one frosted panel, 8 % dividers, never panel-in-panel

## 2. Color Palette & Roles

### Ink
- **Ink** `#F4F7FA`: headline payload, figures, tickers, prices (17.8:1 on canvas).
- **Secondary** `#A9B4BE`: headline Regular words, sector/company names (9.4:1).
- **Tertiary** `#6C7780`: micro-labels, axis dates, units (4.1:1 — metadata only).
- **Icons**: white 80 % line glyphs.

### Surfaces
- **Canvas** `#0B0C0E` + haze gradient — the only background.
- **Panel** white 6 % over blur (`panel-strong` 10 %); rim white 12 %.
- **Well** white 14 %: selected chip/segment/tab, toggle-on track.
- **Divider** white 8 % (0.5pt); **Track** white 10 %.

### Accent discipline
- **Glacier** `#9DC5E3`: only emitted light — arc, chart trail, head dot, halo 35 % blur 12pt. Never a fill or text.
- **Positive / Negative** `#8FD3A6` / `#E8948A`: signed delta text only, never fills.
- **Amber** `#F0A93B`: streak/score badges only.
- Light: mist `#DCE9F2`, panels white 70 %, ink `#101214`, glow `#4F86B0`.

## 3. Typography & Hierarchy

| Role | Font | Size | Weight | Tracking | Use |
|---|---|---|---|---|---|
| Hero Figure | SF Pro Display | 44pt | 500 | −0.9 | Dial value, detail price |
| Figure | SF Pro Display | 36pt | 500 | −0.6 | Return figure |
| Headline | SF Pro Display | 25pt | 400 / 600 | −0.3 | Mixed-weight sentence, 2 lines max |
| Stat Value | SF Pro Text | 17pt | 500 | −0.2 | Stat grid, mover prices |
| Row Title | SF Pro Text | 15pt | 600 | −0.15 | Ticker, nav title |
| Value | SF Pro Text | 15pt | 500 | 0 | Right-aligned price in rows |
| Body | SF Pro Text | 14pt | 400 | −0.1 | Labels, sub-headline |
| Delta | SF Pro Text | 12pt | 500 | 0 | Signed % in sage/coral |
| Meta | SF Pro Text | 12pt | 400 | 0 | Names, captions |
| Micro-label | SF Pro Text | 10pt | 500 | +0.8 | UPPERCASE eyebrows, axis |
| Tab | SF Pro Text | 10pt | 500 | 0 | Tab capsule labels |

Principles: −1 % tracking ≥ 14pt; figures `.monospacedDigit()`, compact units (`3.84M`, `1h 23m`). Timers may use a segmented/LCD digit face. **Chinese:** PingFang SC Light for the sentence, PingFang SC Semibold for the key words; digits and tickers stay Latin SF Pro; drop micro-label tracking to +0.4 and never uppercase-transform CJK.

## 4. Component & Surface Craft

- **Glow dial**: 280pt, centred; ring of 120 1pt ticks, white 10 %. Arc 3pt glacier, 12pt halo, round cap, clockwise from 7 o'clock; 8pt white head dot with bloom. Inside: micro-label → hero figure → delta line → micro-label count.
- **Index chips**: three equal frosted pills, 52pt, 8pt gap; micro-label over value + delta.
- **Movers panel**: three columns, 0.5pt vertical dividers; eyebrow, ticker, meta, 36pt sparkline, stat value, delta.
- **List panel**: rows 50pt; leading 48×36 icon tile (radius 14, white 6 %, rim) with white sparkline; ticker/meta left, value/delta right; dividers inset to text edge; centred secondary "more ⌄" footer.
- **Filter chips**: 32pt capsules, rim only, count in tertiary; selected = Well fill.
- **Segmented control**: 32pt capsule, rim; selected segment Well, ink 13/600.
- **Glyph buttons**: 40pt frosted circles, rim, 18pt line glyph.
- **Alert rows**: 20pt line glyph, title with Semibold amount, meta caption; toggle 51×31, on = Well track + white knob, off = white 8 % + grey knob.
- **Tab capsule**: floating, 244×60pt, `panel-strong` + blur + rim; 3 items, 24pt glyph over label; selected = 84×48 Well capsule, ink; others secondary.

## 5. Layout, Spacing & Rhythm

- Margin 20pt; panel padding 16; gap 14; section gap 24.
- Eyebrow 16pt below status bar; headline +6pt; first module +20pt.
- Dial 24pt below headline; summary +24pt; chips +20pt.
- Charts sit on canvas (no panel), 200–220pt tall, axis micro-labels 8pt below.
- Bottom inset ≥ 104pt; tab capsule floats 24pt above safe area.
- 4pt grid; ≤ 4 panels per screen.

## 6. Data, Media & Interactive States

- **Light-trail chart**: 2pt `#DDEBF5` stroke, 10pt glacier halo, no fill; 6pt end dot + bloom. HIGH/LOW callouts micro-label + Value; previous close as dotted white 15 % line.
- **Bars**: 4pt, radius 2, track white 10 %, fill white 85 %; values right-aligned tabular.
- **Range slider**: 2pt track white 15 %, fill white 70 %, 8pt knob.
- **Sparklines**: 1pt white 70 %, never glacier.
- **Deltas**: always signed (`+`/U+2212), sage/coral.
- **Empty state**: 32pt line glyph white 40 %, mixed-weight sentence, secondary caption; no glow.
- **Selected**: Well. **Pressed**: `panel-strong`, scale 0.98, 120ms. **Disabled**: 40 %.

## 7. Do's & Don'ts

**Do**
- Give every screen exactly one glacier glow: the hero dial or the chart.
- Semibold only the headline's payload words.
- Group dense rows inside one frosted panel with 8 % dividers.
- Depth = blur + 1pt rim light.

**Don't**
- Never use saturated neon; deltas stay muted.
- Never use purple gradients.
- Never use opaque grey cards on black.
- Never more than one glowing element per screen.
- Never stack frosted panels inside frosted panels.
- No drop shadows, filled icons or glacier buttons.
- No amber outside streak/score badges.
