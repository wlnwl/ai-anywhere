export type Appearance = 'day' | 'night';
export type ThemePalette = 'night-owl' | 'prism' | 'obsidian' | 'warm' | 'crystal' | 'alabaster';
export type LayoutDensity = 'comfortable' | 'compact';

export const THEME_PALETTES: readonly { id: ThemePalette; appearance: Appearance; swatch: string; color: string; labelZh: string; labelEn: string }[] = [
  { id: 'night-owl', appearance: 'night', swatch: 'linear-gradient(140deg, #011627 30%, #669df6)', color: '#011627', labelZh: '夜枭蓝', labelEn: 'Night Owl' },
  { id: 'prism', appearance: 'night', swatch: 'linear-gradient(140deg, #17133a 30%, #669df6)', color: '#0d0b1e', labelZh: '霓虹棱镜', labelEn: 'Neon Prism' },
  { id: 'obsidian', appearance: 'night', swatch: '#0b0b0d', color: '#0b0b0d', labelZh: '黑曜深邃', labelEn: 'Obsidian' },
  { id: 'warm', appearance: 'night', swatch: '#181613', color: '#10100f', labelZh: '暖炭柔暗', labelEn: 'Warm Coal' },
  { id: 'crystal', appearance: 'day', swatch: '#e8eef6', color: '#e8eef6', labelZh: '晴空冰晶', labelEn: 'Crystal' },
  { id: 'alabaster', appearance: 'day', swatch: '#ebe6dc', color: '#ebe6dc', labelZh: '暖玉素笺', labelEn: 'Alabaster' },
];

const storageKey = 'codex-anywhere.appearance';
const paletteKey = 'codex-anywhere.palette';
const workspaceOwnedKey = 'codex-anywhere.workspace.surface';
const directAppearanceKey = 'codex-anywhere.direct.appearance';
const directPaletteKey = 'codex-anywhere.direct.palette';
const densityKey = 'codex-anywhere.density';
const listeners = new Set<() => void>();
const modes = ['day', 'night'] as const;
let preferredPalettes: Partial<Record<Appearance, ThemePalette>> = {};
let workspaceSurface = false;
let current: Appearance = 'night';
let currentPalette: ThemePalette = 'night-owl';
let currentDensity: LayoutDensity = 'comfortable';

function paletteMeta(id: string | null) {
  return THEME_PALETTES.find(item => item.id === id);
}

function paletteFor(appearance: Appearance): ThemePalette {
  const preferred = preferredPalettes[appearance];
  if (preferred) return preferred;
  if (appearance === 'day') return 'crystal';
  return workspaceSurface ? 'obsidian' : 'night-owl';
}

function applyAppearance(appearance: Appearance, palette = currentPalette, density = currentDensity) {
  if (typeof document === 'undefined') return;
  document.documentElement.dataset.theme = appearance;
  document.documentElement.dataset.palette = palette;
  document.documentElement.dataset.density = density;
  document.querySelector('meta[name="theme-color"]')
    ?.setAttribute('content', paletteMeta(palette)!.color);
}

export function initializeAppearance(workspace = false) {
  workspaceSurface = workspace;
  preferredPalettes = {};
  current = 'night';
  currentDensity = 'comfortable';
  try {
    if (workspace) {
      for (const mode of modes) {
        const preferred = paletteMeta(localStorage.getItem(`${paletteKey}.${mode}`));
        if (preferred?.appearance === mode) preferredPalettes[mode] = preferred.id;
      }
      const savedPalette = paletteMeta(localStorage.getItem(paletteKey));
      const savedTheme = localStorage.getItem(storageKey);
      if (savedPalette) {
        current = savedPalette.appearance;
        preferredPalettes[current] = savedPalette.id;
      } else if (savedTheme === 'day' || savedTheme === 'night') {
        current = savedTheme;
      }
    } else {
      const directAppearance = localStorage.getItem(directAppearanceKey);
      const hasDirectState = directAppearance !== null
        || modes.some(mode => localStorage.getItem(`${directPaletteKey}.${mode}`) !== null);
      if (!hasDirectState && !localStorage.getItem(workspaceOwnedKey)) {
        let migrated = false;
        for (const mode of modes) {
          const preferred = paletteMeta(localStorage.getItem(`${paletteKey}.${mode}`));
          if (preferred?.appearance === mode) {
            migrated = true;
            // Older versions saved the default Prism palette in the shared keys.
            if (preferred.id !== 'prism') preferredPalettes[mode] = preferred.id;
          }
        }
        const savedPalette = paletteMeta(localStorage.getItem(paletteKey));
        const savedTheme = localStorage.getItem(storageKey);
        if (savedPalette) {
          migrated = true;
          current = savedPalette.appearance;
          if (savedPalette.id !== 'prism') preferredPalettes[current] = savedPalette.id;
        } else if (savedTheme === 'day' || savedTheme === 'night') {
          migrated = true;
          current = savedTheme;
        }
        if (migrated) {
          localStorage.setItem(directAppearanceKey, current);
          for (const mode of modes) {
            const saved = preferredPalettes[mode];
            if (saved) localStorage.setItem(`${directPaletteKey}.${mode}`, saved);
          }
        }
      }
      for (const mode of modes) {
        const preferred = paletteMeta(localStorage.getItem(`${directPaletteKey}.${mode}`));
        if (preferred?.appearance === mode) preferredPalettes[mode] = preferred.id;
      }
      if (directAppearance === 'day' || directAppearance === 'night') current = directAppearance;
    }
    const savedDensity = localStorage.getItem(densityKey);
    if (savedDensity === 'compact' || savedDensity === 'comfortable') currentDensity = savedDensity;
  } catch { /* Use the default theme when storage is blocked. */ }
  currentPalette = paletteFor(current);
  applyAppearance(current, currentPalette, currentDensity);
}

export const getAppearance = () => current;
export const getPalette = () => currentPalette;
export const getDensity = () => currentDensity;

export function subscribeAppearance(listener: () => void) {
  listeners.add(listener);
  return () => { listeners.delete(listener); };
}

function selectPalette(appearance: Appearance, palette: ThemePalette, explicit = false) {
  currentPalette = palette;
  current = appearance;
  applyAppearance(current, currentPalette, currentDensity);
  try {
    if (workspaceSurface) {
      localStorage.setItem(workspaceOwnedKey, '1');
      const preferred = preferredPalettes[current];
      if (preferred) localStorage.setItem(paletteKey, preferred);
      else localStorage.removeItem(paletteKey);
      localStorage.setItem(storageKey, current);
      for (const mode of modes) {
        const saved = preferredPalettes[mode];
        if (saved) localStorage.setItem(`${paletteKey}.${mode}`, saved);
      }
    } else {
      if (explicit) localStorage.setItem(`${directPaletteKey}.${current}`, palette);
      localStorage.setItem(directAppearanceKey, current);
    }
  } catch { /* Persist skipped when storage is blocked. */ }
  for (const listener of listeners) listener();
}

export function setAppearance(appearance: Appearance) {
  if (appearance !== current) selectPalette(appearance, paletteFor(appearance));
}

export function setPalette(palette: ThemePalette) {
  const appearance = paletteMeta(palette)!.appearance;
  if (workspaceSurface && palette === currentPalette && preferredPalettes[appearance] === palette) return;
  preferredPalettes[appearance] = palette;
  selectPalette(appearance, palette, true);
}

export function setDensity(density: LayoutDensity) {
  if (density === currentDensity) return;
  currentDensity = density;
  applyAppearance(current, currentPalette, currentDensity);
  try { localStorage.setItem(densityKey, density); }
  catch { /* Persist skipped when storage is blocked. */ }
  for (const listener of listeners) listener();
}
