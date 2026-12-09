/**
 * Centralized Obsidian Mist design tokens derived strictly from DESIGN.md.
 * Single source of truth for Web TypeScript components, theme defaults,
 * and synced Android theme assets (via scripts/generate-android-themes.ts).
 */

export const OBSIDIAN_MIST_COLORS = {
  primary: '#F4F7FA',
  accent: '#9DC5E3',
  dark: {
    canvas: '#0B0C0E',
    canvasHazeTop: '#1B1D20',
    canvasHazeEdge: '#445664',
    sidebarOpaque: '#13161B',
    panelOpaque: '#191D23',
    borderOpaque: '#2C343D',
    panel: '#FFFFFF0F',
    panelStrong: '#FFFFFF1A',
    rim: '#FFFFFF1F',
    divider: '#FFFFFF14',
    well: '#FFFFFF24',
    track: '#FFFFFF1A',
    ink: '#F4F7FA',
    secondary: '#A9B4BE',
    tertiary: '#6C7780',
    glow: '#9DC5E3',
    glowHalo: '#9DC5E359',
    positive: '#8FD3A6',
    negative: '#E8948A',
    amber: '#F0A93B',
  },
  light: {
    canvas: '#DCE9F2',
    canvasHazeTop: '#EEF4F8',
    canvasHazeEdge: '#B9CCDA',
    sidebarOpaque: '#E5F0F7',
    panelOpaque: '#F5F9FC',
    borderOpaque: '#C2D2DE',
    panel: '#FFFFFFB3',
    panelStrong: '#FFFFFFD9',
    rim: '#FFFFFFCC',
    divider: '#1012141A',
    well: '#10121414',
    track: '#1012141F',
    ink: '#101214',
    secondary: '#4A5560',
    tertiary: '#8593A0',
    glow: '#4F86B0',
    glowAccessible: '#336790',
    glowHalo: '#9DC5E366',
    positive: '#2F8A55',
    positiveAccessible: '#247245',
    negative: '#C2493E',
    amber: '#C98418',
  },
} as const;

export const OBSIDIAN_MIST_TYPOGRAPHY = {
  fontSans: '-apple-system, BlinkMacSystemFont, "SF Pro Text", "SF Pro Display", "PingFang SC", "Hiragino Sans GB", "Microsoft YaHei UI", system-ui, sans-serif',
  fontDisplay: '-apple-system, BlinkMacSystemFont, "SF Pro Display", "PingFang SC", "Hiragino Sans GB", "Microsoft YaHei UI", system-ui, sans-serif',
  fontMono: '"SF Mono", ui-monospace, "SFMono-Regular", Menlo, "Cascadia Code", Consolas, monospace',
  scale: {
    heroFigure: { sizePx: 44, weight: 500, lineHeight: 1.0, letterSpacingPx: -0.9 },
    figure: { sizePx: 36, weight: 500, lineHeight: 1.05, letterSpacingPx: -0.6 },
    headline: { sizePx: 25, weight: 400, payloadWeight: 600, lineHeight: 1.2, letterSpacingPx: -0.3 },
    statValue: { sizePx: 17, weight: 500, lineHeight: 1.2, letterSpacingPx: -0.2 },
    rowTitle: { sizePx: 15, weight: 600, lineHeight: 1.25, letterSpacingPx: -0.15 },
    value: { sizePx: 15, weight: 500, lineHeight: 1.2, letterSpacingPx: 0 },
    body: { sizePx: 14, weight: 400, lineHeight: 1.35, letterSpacingPx: -0.1 },
    delta: { sizePx: 12, weight: 500, lineHeight: 1.2, letterSpacingPx: 0 },
    meta: { sizePx: 12, weight: 400, lineHeight: 1.3, letterSpacingPx: 0 },
    microLabel: { sizePx: 10, weight: 500, lineHeight: 1.2, letterSpacingPx: 0.8, cjkLetterSpacingPx: 0.4 },
    tab: { sizePx: 10, weight: 500, lineHeight: 1.0, letterSpacingPx: 0 },
  },
} as const;

export const OBSIDIAN_MIST_RADII = {
  bar: 2,
  iconTile: 14,
  panel: 24,
  panelHero: 28,
  segment: 9999,
  pill: 9999,
  tabCapsule: 9999,
  glyphButton: 9999,
} as const;

export const OBSIDIAN_MIST_SPACING = {
  margin: 20,
  panelPadding: 16,
  panelGap: 14,
  sectionGap: 24,
  rowHeight: 50,
  iconTile: 48,
  glyphButton: 40,
  tabHeight: 60,
} as const;

export const OBSIDIAN_MIST_MOTION = {
  pressScale: 0.98,
  pressDurationMs: 120,
  springEase: 'cubic-bezier(.32, .72, 0, 1)',
} as const;

export const OBSIDIAN_MIST_SWATCHES = {
  dark: `radial-gradient(circle at 82% 18%, ${OBSIDIAN_MIST_COLORS.dark.canvasHazeEdge}, transparent 68%), linear-gradient(155deg, ${OBSIDIAN_MIST_COLORS.dark.canvasHazeTop} 0%, ${OBSIDIAN_MIST_COLORS.dark.canvas} 100%)`,
  light: `radial-gradient(circle at 82% 18%, ${OBSIDIAN_MIST_COLORS.light.canvasHazeEdge}, transparent 72%), linear-gradient(155deg, ${OBSIDIAN_MIST_COLORS.light.canvasHazeTop} 0%, ${OBSIDIAN_MIST_COLORS.light.canvas} 100%)`,
} as const;
