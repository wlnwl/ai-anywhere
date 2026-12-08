import type { Appearance, ThemePalette } from './appearance';
import { mixThemeColors, readableThemeColor, themeContrast, themeLuminance, type ThemeColors } from './theme-import';

const accentsByPalette: Partial<Record<ThemePalette, readonly [string, string]>> = {
  'night-owl': ['#9BC5FF', '#E1AEF9'],
  prism: ['#BBA9FF', '#FFA9DA'],
  obsidian: ['#86C9F8', '#D6BBFB'],
  warm: ['#FFD18A', '#F5A8A0'],
  crystal: ['#1253AB', '#78378E'],
  alabaster: ['#1C54AE', '#923A71'],
};

export function assistantReplyColors(canvas: string, appearance: Appearance, palette: ThemePalette, theme?: ThemeColors) {
  const [fallbackAccent, fallbackSecondary] = accentsByPalette[palette]
    ?? (appearance === 'day' ? ['#1253AB', '#78378E'] : ['#9BC5FF', '#E1AEF9']);
  const surface = theme ? mixThemeColors(canvas, theme.panel, .4) : canvas;
  const surfaceLuminance = themeLuminance(surface);
  const ink = surfaceLuminance >= .179 ? '#000000' : '#FFFFFF';
  const inkLuminance = themeLuminance(ink);
  const primary = theme?.accent ?? fallbackAccent;
  const detail = readableThemeColor(
    mixThemeColors(surface, primary, .11), surface, value => themeContrast(value, inkLuminance),
  );
  const detailLuminance = themeLuminance(detail);
  const readable = (color: string) => readableThemeColor(color, ink,
    value => Math.min(themeContrast(value, surfaceLuminance), themeContrast(value, detailLuminance)),
  );
  const foreground = theme?.text ?? mixThemeColors(ink, surface, .1);
  return {
    surface,
    detail,
    ink,
    body: readable(mixThemeColors(foreground, primary, .34)),
    primary: readable(primary),
    secondary: readable(theme?.secondaryAccent ?? fallbackSecondary),
    code: readable(ink === '#000000' ? '#096B59' : '#9DE8CA'),
  };
}
