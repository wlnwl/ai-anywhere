export type Appearance = 'day' | 'night';
export type ThemePalette = 'obsidian' | 'warm' | 'crystal' | 'alabaster';
export type LayoutDensity = 'comfortable' | 'compact';

export const THEME_PALETTES: readonly { id: ThemePalette; appearance: Appearance; swatch: string; color: string; labelZh: string; labelEn: string }[] = [
  { id: 'obsidian', appearance: 'night', swatch: '#0b0b0d', color: '#0b0b0d', labelZh: '黑曜深邃', labelEn: 'Obsidian' },
  { id: 'warm', appearance: 'night', swatch: '#181613', color: '#10100f', labelZh: '暖炭柔暗', labelEn: 'Warm Coal' },
  { id: 'crystal', appearance: 'day', swatch: '#e8eef6', color: '#e8eef6', labelZh: '晴空冰晶', labelEn: 'Crystal' },
  { id: 'alabaster', appearance: 'day', swatch: '#ebe6dc', color: '#ebe6dc', labelZh: '暖玉素笺', labelEn: 'Alabaster' },
];

const storageKey = 'codex-anywhere.appearance';
const paletteKey = 'codex-anywhere.palette';
const densityKey = 'codex-anywhere.density';
const listeners = new Set<() => void>();
let current: Appearance = 'night';
let currentPalette: ThemePalette = 'obsidian';
let currentDensity: LayoutDensity = 'comfortable';

function paletteMeta(id: ThemePalette) {
  return THEME_PALETTES.find(item => item.id === id) ?? THEME_PALETTES[0];
}

function applyAppearance(appearance: Appearance, palette = currentPalette, density = currentDensity) {
  if (typeof document === 'undefined') return;
  document.documentElement.dataset.theme = appearance;
  document.documentElement.dataset.palette = palette;
  document.documentElement.dataset.density = density;
  document.querySelector('meta[name="theme-color"]')
    ?.setAttribute('content', paletteMeta(palette).color);
}

export function initializeAppearance() {
  try {
    const savedPalette = localStorage.getItem(paletteKey);
    const savedTheme = localStorage.getItem(storageKey);
    if (savedPalette === 'obsidian' || savedPalette === 'warm' || savedPalette === 'crystal' || savedPalette === 'alabaster') {
      currentPalette = savedPalette;
      current = paletteMeta(savedPalette).appearance;
    } else if (savedTheme === 'day' || savedTheme === 'night') {
      current = savedTheme;
      currentPalette = savedTheme === 'day' ? 'crystal' : 'obsidian';
    }
    const savedDensity = localStorage.getItem(densityKey);
    if (savedDensity === 'compact' || savedDensity === 'comfortable') currentDensity = savedDensity;
  } catch { /* Use the default theme when storage is blocked. */ }
  applyAppearance(current, currentPalette, currentDensity);
}

export const getAppearance = () => current;
export const getPalette = () => currentPalette;
export const getDensity = () => currentDensity;

export function subscribeAppearance(listener: () => void) {
  listeners.add(listener);
  return () => { listeners.delete(listener); };
}

export function setAppearance(appearance: Appearance) {
  const nextPalette: ThemePalette = appearance === 'day'
    ? (currentPalette === 'alabaster' ? 'alabaster' : 'crystal')
    : (currentPalette === 'warm' ? 'warm' : 'obsidian');
  if (appearance === current && nextPalette === currentPalette) return;
  current = appearance;
  currentPalette = nextPalette;
  applyAppearance(current, currentPalette, currentDensity);
  try {
    localStorage.setItem(storageKey, current);
    localStorage.setItem(paletteKey, currentPalette);
  } catch { /* The selected theme still applies for this page. */ }
  for (const listener of listeners) listener();
}

export function setPalette(palette: ThemePalette) {
  const nextAppearance = paletteMeta(palette).appearance;
  if (palette === currentPalette && nextAppearance === current) return;
  currentPalette = palette;
  current = nextAppearance;
  applyAppearance(current, currentPalette, currentDensity);
  try {
    localStorage.setItem(paletteKey, currentPalette);
    localStorage.setItem(storageKey, current);
  } catch { /* Persist skipped when storage is blocked. */ }
  for (const listener of listeners) listener();
}

export function setDensity(density: LayoutDensity) {
  if (density === currentDensity) return;
  currentDensity = density;
  applyAppearance(current, currentPalette, currentDensity);
  try { localStorage.setItem(densityKey, density); }
  catch { /* Persist skipped when storage is blocked. */ }
  for (const listener of listeners) listener();
}
