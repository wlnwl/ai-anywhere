import type { ThemeColors } from './theme-import.js';

// Keep the stored palette IDs so existing selections follow the updated Web and Android colors.
const variants = [
  {
    id: 'graphite-night', appearance: 'night', labelZh: '夜蓝 · 柔紫', labelEn: 'Midnight violet',
    colors: { background: '#0B1026', sidebar: '#10162C', panel: '#171F39', border: '#303B58',
      text: '#EEF0FF', muted: '#A6B0CA', accent: '#B6A3FF', secondaryAccent: '#70D8DB' },
  },
  {
    id: 'graphite-day', appearance: 'day', labelZh: '雾白 · 柔紫', labelEn: 'Lavender mist',
    colors: { background: '#F4F4FB', sidebar: '#EBEDF8', panel: '#FEFEFF', border: '#CED2E4',
      text: '#222843', muted: '#56617B', accent: '#694DB7', secondaryAccent: '#15757D' },
  },
] as const satisfies readonly { id: string; appearance: string; labelZh: string; labelEn: string; colors: ThemeColors }[];

export const GRAPHITE_PALETTES = variants.map(theme => ({
  ...theme, color: theme.colors.background, swatch: theme.colors.accent,
  source: 'https://stringers.io/styles/cards/graphite-query.md',
}));
