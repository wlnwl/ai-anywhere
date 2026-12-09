import type { Appearance, ThemePalette } from './appearance';
import { mixThemeColors, readableThemeColor, themeContrast, themeLuminance, THEME_FALLBACK_COLORS, type ThemeColors } from './theme-import';
import { OBSIDIAN_MIST_COLORS } from './theme/tokens';
import { roomReplySurfacePairs } from '../../src/shared/room-reply-palette';

const accentsByPalette: Partial<Record<ThemePalette, readonly [string, string]>> = {
  'night-owl': ['#9BC5FF', '#E1AEF9'],
  prism: ['#BBA9FF', '#FFA9DA'],
  obsidian: [OBSIDIAN_MIST_COLORS.dark.glow, OBSIDIAN_MIST_COLORS.dark.positive],
  warm: ['#FFD18A', '#F5A8A0'],
  crystal: [OBSIDIAN_MIST_COLORS.light.glowAccessible, OBSIDIAN_MIST_COLORS.light.positiveAccessible],
  alabaster: ['#1C54AE', '#923A71'],
};

export function assistantReplyColors(canvas: string, appearance: Appearance, palette: ThemePalette, theme?: ThemeColors) {
  return replyColorsOnSurface(theme ? mixThemeColors(canvas, theme.panel, .4) : canvas, appearance, palette, theme);
}

export function roomAssistantReplyColors(slot: number, appearance: Appearance, palette: ThemePalette, theme?: ThemeColors) {
  const count = roomReplySurfacePairs.length;
  const day = appearance === 'day';
  const pair = roomReplySurfacePairs[slot % count];
  const base = pair[day ? 0 : 1];
  const tier = Math.floor(slot / count);
  const tint = mixThemeColors(base, theme?.panel ?? THEME_FALLBACK_COLORS[appearance].panel, .55);
  const surface = tier ? mixThemeColors(tint, day ? '#666666' : '#A0A0A0', .33 * tier / (tier + 4)) : tint;
  return replyColorsOnSurface(surface, appearance, palette, theme, mixThemeColors(pair[0], pair[1], day ? .85 : .15));
}

function replyColorsOnSurface(surface: string, appearance: Appearance, palette: ThemePalette, theme?: ThemeColors, identity?: string) {
  const [fallbackAccent, fallbackSecondary] = accentsByPalette[palette]
    ?? (appearance === 'day' ? ['#1253AB', '#78378E'] : ['#9BC5FF', '#E1AEF9']);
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
    body: readable(identity ? foreground : mixThemeColors(foreground, primary, .34)),
    ...(identity && { identity: readable(identity), meta: readable(theme?.muted ?? mixThemeColors(ink, surface, .34)) }),
    primary: readable(primary),
    secondary: readable(theme?.secondaryAccent ?? fallbackSecondary),
    code: readable(ink === '#000000' ? '#096B59' : '#9DE8CA'),
  };
}
