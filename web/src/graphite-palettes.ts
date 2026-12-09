import type { ThemeColors } from './theme-import.js';

// Source for the Web and bundled Android variants. Light teal is darkened for text controls.
const variants = [
  {
    id: 'graphite-night', appearance: 'night', labelZh: '石墨 · 深色', labelEn: 'Graphite dark',
    colors: { background: '#141414', sidebar: '#191919', panel: '#1F1F1F', border: '#4A4A4A',
      text: '#D9D9D6', muted: '#AAAAA7', accent: '#22B8CF', secondaryAccent: '#A0D3D9' },
  },
  {
    id: 'graphite-day', appearance: 'day', labelZh: '石墨 · 浅色', labelEn: 'Graphite light',
    colors: { background: '#F2F2F0', sidebar: '#ECECEA', panel: '#FFFFFF', border: '#B9B9B6',
      text: '#2B2B2B', muted: '#646461', accent: '#006C7C', secondaryAccent: '#375F67' },
  },
] as const satisfies readonly { id: string; appearance: string; labelZh: string; labelEn: string; colors: ThemeColors }[];

export const GRAPHITE_PALETTES = variants.map(theme => ({
  ...theme, color: theme.colors.background, swatch: theme.colors.accent,
  source: 'https://stringers.io/styles/cards/graphite-query.md',
}));
