import type { ThemeColors } from './theme-import.js';

// Palette data from the MIT-licensed Woodfish registry, also used in Codex Powertools.
const woodfish = 'https://github.com/woodfishhhh/Woodfish-Theme/blob/506298b9a9ea848ec7f9a758cb27234cf357abe2/packages/theme-core/src/palettes/';
const presets = [
  { id: 'github-woodfish-neon', appearance: 'night', labelZh: 'Woodfish 霓虹', labelEn: 'Woodfish Neon', file: 'originals.ts',
    colors: ['#0D0B1E', '#090716', '#17133A', '#2A2356', '#E8E3FF', '#A9A3D9', '#FF2E97', '#00E5FF'] },
  { id: 'github-tokyo-night', appearance: 'night', labelZh: '东京夜色', labelEn: 'Tokyo Night', file: 'ported.ts',
    colors: ['#1A1B26', '#16161E', '#252734', '#101014', '#A9B1D6', '#878DAC', '#7AA2F7', '#BB9AF7'] },
  { id: 'github-catppuccin-mocha', appearance: 'night', labelZh: 'Catppuccin 摩卡', labelEn: 'Catppuccin Mocha', file: 'ported.ts',
    colors: ['#1E1E2E', '#11111B', '#313244', '#181825', '#CDD6F4', '#999FB9', '#CBA6F7', '#F5C2E7'] },
  { id: 'github-catppuccin-latte', appearance: 'day', labelZh: 'Catppuccin 拿铁', labelEn: 'Catppuccin Latte', file: 'ported.ts',
    colors: ['#EFF1F5', '#DCE0E8', '#FFFFFF', '#E6E9EF', '#4C4F69', '#5E6178', '#8839EF', '#EA76CB'] },
  { id: 'github-nord', appearance: 'night', labelZh: 'Nord 极地', labelEn: 'Nord', file: 'ported.ts',
    colors: ['#2E3440', '#2E3440', '#3B4252', '#3B4252', '#D8DEE9', '#A9AFBA', '#88C0D0', '#B48EAD'] },
  { id: 'github-dark', appearance: 'night', labelZh: 'GitHub 暗色', labelEn: 'GitHub Dark', file: 'ported.ts',
    colors: ['#0D1117', '#010409', '#161B22', '#30363D', '#E6EDF3', '#A5ABB1', '#4493F8', '#AB7DF8'] },
  { id: 'github-light', appearance: 'day', labelZh: 'GitHub 亮色', labelEn: 'GitHub Light', file: 'ported.ts',
    colors: ['#FFFFFF', '#F6F8FA', '#FFFFFF', '#D0D7DE', '#1F2328', '#626568', '#0969DA', '#8250DF'] },
] as const;

export type GitHubPaletteId = (typeof presets)[number]['id'];

export const GITHUB_THEME_PALETTES = presets.map(({ file, colors, ...info }) => {
  const [background, sidebar, panel, border, text, muted, accent, secondaryAccent] = colors;
  return {
    ...info,
    source: woodfish + file,
    swatch: `linear-gradient(140deg, ${background} 24%, ${accent} 70%, ${secondaryAccent})`,
    color: background,
    colors: { background, sidebar, panel, border, text, muted, accent, secondaryAccent } satisfies ThemeColors,
  };
});
