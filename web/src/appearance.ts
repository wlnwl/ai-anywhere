import { assistantReplyColors } from './reply-colors';
import { GRAPHITE_PALETTES } from './graphite-palettes';
import { GITHUB_THEME_PALETTES, type GitHubPaletteId } from './github-theme-palettes';
import { OBSIDIAN_MIST_SWATCHES } from './theme/tokens';
import { parseThemeImport, themeLuminance, type ImportedTheme, type ThemeColors } from './theme-import';

export { GITHUB_THEME_PALETTES };

export type Appearance = 'day' | 'night';
export type ThemePalette = (typeof GRAPHITE_PALETTES)[number]['id'] | 'night-owl' | 'prism' | 'obsidian' | 'warm' | 'crystal' | 'alabaster' | GitHubPaletteId | 'imported';
export type LayoutDensity = 'comfortable' | 'compact';

export const THEME_PALETTES: readonly { id: ThemePalette; appearance: Appearance; swatch: string; color: string; labelZh: string; labelEn: string; colors?: ThemeColors }[] = [
  ...GRAPHITE_PALETTES,
  { id: 'night-owl', appearance: 'night', swatch: 'linear-gradient(140deg, #011627 30%, #669df6)', color: '#011627', labelZh: '夜枭蓝', labelEn: 'Night Owl' },
  { id: 'prism', appearance: 'night', swatch: 'linear-gradient(140deg, #17133a 30%, #669df6)', color: '#0d0b1e', labelZh: '霓虹棱镜', labelEn: 'Neon Prism' },
  { id: 'obsidian', appearance: 'night', swatch: OBSIDIAN_MIST_SWATCHES.dark, color: '#0B0C0E', labelZh: '黑曜深邃', labelEn: 'Obsidian' },
  { id: 'warm', appearance: 'night', swatch: '#181613', color: '#10100f', labelZh: '暖炭柔暗', labelEn: 'Warm Coal' },
  { id: 'crystal', appearance: 'day', swatch: OBSIDIAN_MIST_SWATCHES.light, color: '#DCE9F2', labelZh: '晴空冰晶', labelEn: 'Crystal' },
  { id: 'alabaster', appearance: 'day', swatch: '#ebe6dc', color: '#ebe6dc', labelZh: '暖玉素笺', labelEn: 'Alabaster' },
];

const storageKey = 'codex-anywhere.appearance';
const paletteKey = 'codex-anywhere.palette';
const workspaceOwnedKey = 'codex-anywhere.workspace.surface';
const directAppearanceKey = 'codex-anywhere.direct.appearance';
const directPaletteKey = 'codex-anywhere.direct.palette';
const densityKey = 'codex-anywhere.density';
const themeProperties = {
  background: 'background', sidebar: 'sidebar', panel: 'panel', border: 'border',
  text: 'text', muted: 'muted', accent: 'accent', secondaryAccent: 'secondary-accent',
} satisfies Record<keyof ThemeColors, string>;
const listeners = new Set<() => void>();
const modes = ['day', 'night'] as const;
let preferredPalettes: Partial<Record<Appearance, ThemePalette>> = {};
let workspaceSurface = false;
let importedTheme: ImportedTheme | null = null;
let current: Appearance = 'night';
let currentPalette: ThemePalette = 'graphite-night';
let currentDensity: LayoutDensity = 'comfortable';

function paletteMeta(id: string | null): { id: ThemePalette; appearance: Appearance; color: string; colors?: ThemeColors } | undefined {
  if (id === 'imported' && importedTheme) {
    return { id, appearance: importedTheme.appearance, color: importedTheme.colors.background, colors: importedTheme.colors };
  }
  return THEME_PALETTES.find(item => item.id === id) ?? GITHUB_THEME_PALETTES.find(item => item.id === id);
}

function importedThemeKey() {
  return (workspaceSurface ? paletteKey : directPaletteKey) + '.import.v1';
}

function paletteFor(appearance: Appearance): ThemePalette {
  const preferred = preferredPalettes[appearance];
  if (preferred) return preferred;
  return appearance === 'day' ? 'graphite-day' : 'graphite-night';
}

function applyAppearance(appearance: Appearance, palette = currentPalette, density = currentDensity) {
  if (typeof document === 'undefined') return;
  const root = document.documentElement;
  const meta = paletteMeta(palette)!;
  root.dataset.theme = appearance;
  root.dataset.palette = palette;
  root.dataset.density = density;
  if (meta.colors) {
    root.dataset.externalPalette = '';
    for (const [key, property] of Object.entries(themeProperties)) {
      root.style.setProperty('--theme-' + property, meta.colors[key as keyof ThemeColors]);
    }
    root.style.setProperty('--theme-accent-ink', themeLuminance(meta.colors.accent) > .179 ? '#000000' : '#FFFFFF');
  } else if ('externalPalette' in root.dataset) {
    delete root.dataset.externalPalette;
    for (const property of Object.values(themeProperties)) root.style.removeProperty('--theme-' + property);
    root.style.removeProperty('--theme-accent-ink');
  }
  for (const [role, value] of Object.entries(assistantReplyColors(meta.color, appearance, palette, meta.colors))) {
    root.style.setProperty('--reply-' + role, value);
  }
  document.querySelector('meta[name="theme-color"]')?.setAttribute('content', meta.color);
}

export function initializeAppearance(workspace = false) {
  workspaceSurface = workspace;
  importedTheme = null;
  preferredPalettes = {};
  current = 'night';
  currentDensity = 'comfortable';
  try {
    const data = localStorage.getItem(importedThemeKey());
    if (data) importedTheme = parseThemeImport(data);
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
            if (preferred.id !== 'prism' && preferred.id !== 'imported') preferredPalettes[mode] = preferred.id;
          }
        }
        const savedPalette = paletteMeta(localStorage.getItem(paletteKey));
        const savedTheme = localStorage.getItem(storageKey);
        if (savedPalette) {
          migrated = true;
          current = savedPalette.appearance;
          if (savedPalette.id !== 'prism' && savedPalette.id !== 'imported') preferredPalettes[current] = savedPalette.id;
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
export const getAppearanceColors = () => paletteMeta(currentPalette)?.colors;
export const getDensity = () => currentDensity;
export const getImportedTheme = () => importedTheme;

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
  const appearance = paletteMeta(palette)?.appearance;
  if (!appearance) return;
  if (workspaceSurface && palette === currentPalette && preferredPalettes[appearance] === palette) return;
  preferredPalettes[appearance] = palette;
  selectPalette(appearance, palette, true);
}

export function setImportedTheme(theme: ImportedTheme) {
  const previousMode = importedTheme?.appearance;
  importedTheme = theme;
  if (previousMode && previousMode !== theme.appearance && preferredPalettes[previousMode] === 'imported') {
    delete preferredPalettes[previousMode];
  }
  try { localStorage.setItem(importedThemeKey(), JSON.stringify(theme)); }
  catch { /* Keep the theme active for this page when storage is blocked. */ }
  preferredPalettes[theme.appearance] = 'imported';
  selectPalette(theme.appearance, 'imported', true);
}

export function removeImportedTheme() {
  if (!importedTheme) return;
  const mode = importedTheme.appearance;
  importedTheme = null;
  if (preferredPalettes[mode] === 'imported') delete preferredPalettes[mode];
  try {
    localStorage.removeItem(importedThemeKey());
    const preference = `${workspaceSurface ? paletteKey : directPaletteKey}.${mode}`;
    if (localStorage.getItem(preference) === 'imported') localStorage.removeItem(preference);
  } catch { /* Remove the in-memory theme when storage is blocked. */ }
  if (currentPalette === 'imported') selectPalette(current, paletteFor(current), true);
  else for (const listener of listeners) listener();
}

export function setDensity(density: LayoutDensity) {
  if (density === currentDensity) return;
  currentDensity = density;
  applyAppearance(current, currentPalette, currentDensity);
  try { localStorage.setItem(densityKey, density); }
  catch { /* Persist skipped when storage is blocked. */ }
  for (const listener of listeners) listener();
}
