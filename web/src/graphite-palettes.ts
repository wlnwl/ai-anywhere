import type { ThemeColors } from './theme-import.js';
import { OBSIDIAN_MIST_COLORS, OBSIDIAN_MIST_SWATCHES } from './theme/tokens.js';

// Keep the stored palette IDs so existing selections follow the updated Web and Android colors.
const variants = [
  {
    id: 'graphite-night', appearance: 'night', labelZh: '黑曜冷雾', labelEn: 'Obsidian Mist',
    swatch: OBSIDIAN_MIST_SWATCHES.dark,
    colors: {
      background: OBSIDIAN_MIST_COLORS.dark.canvas,
      sidebar: OBSIDIAN_MIST_COLORS.dark.sidebarOpaque,
      panel: OBSIDIAN_MIST_COLORS.dark.panelOpaque,
      border: OBSIDIAN_MIST_COLORS.dark.borderOpaque,
      text: OBSIDIAN_MIST_COLORS.dark.ink,
      muted: OBSIDIAN_MIST_COLORS.dark.secondary,
      accent: OBSIDIAN_MIST_COLORS.dark.glow,
      secondaryAccent: OBSIDIAN_MIST_COLORS.dark.positive,
    },
  },
  {
    id: 'graphite-day', appearance: 'day', labelZh: '冰川浅雾', labelEn: 'Glacier Mist',
    swatch: OBSIDIAN_MIST_SWATCHES.light,
    colors: {
      background: OBSIDIAN_MIST_COLORS.light.canvas,
      sidebar: OBSIDIAN_MIST_COLORS.light.sidebarOpaque,
      panel: OBSIDIAN_MIST_COLORS.light.panelOpaque,
      border: OBSIDIAN_MIST_COLORS.light.borderOpaque,
      text: OBSIDIAN_MIST_COLORS.light.ink,
      muted: OBSIDIAN_MIST_COLORS.light.secondary,
      accent: OBSIDIAN_MIST_COLORS.light.glowAccessible,
      secondaryAccent: OBSIDIAN_MIST_COLORS.light.positiveAccessible,
    },
  },
] as const satisfies readonly { id: string; appearance: string; labelZh: string; labelEn: string; swatch: string; colors: ThemeColors }[];

export const GRAPHITE_PALETTES = variants.map(theme => ({
  ...theme,
  color: theme.colors.background,
  source: 'https://stringers.io/styles/cards/obsidian-mist.md',
}));
