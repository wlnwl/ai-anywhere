import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { parseHTML } from 'linkedom';
import {
  getAppearance, getImportedTheme, getPalette, initializeAppearance, removeImportedTheme,
  GITHUB_THEME_PALETTES, setAppearance, setImportedTheme, setPalette,
} from '../web/src/appearance.js';
import { GRAPHITE_PALETTES } from '../web/src/graphite-palettes.js';
import { parseThemeImport, themeContrast, themeLuminance } from '../web/src/theme-import.js';

test('the Android bundle mirrors the web defaults and both palettes meet text contrast across surfaces', () => {
  const asset = new URL('../mobile-android/assets/graphite-themes.json', import.meta.url);
  const android = JSON.parse(readFileSync(asset, 'utf8'));
  assert.deepEqual(android, GRAPHITE_PALETTES.map(({ id, appearance, labelZh, source, colors }) =>
    ({ id, appearance, name: labelZh, source, colors })));
  for (const { id, colors } of GRAPHITE_PALETTES) {
    for (const ink of ['text', 'muted', 'accent', 'secondaryAccent'] as const) {
      for (const surface of ['background', 'sidebar', 'panel'] as const) {
        const ratio = themeContrast(themeLuminance(colors[ink]), themeLuminance(colors[surface]));
        assert.ok(ratio >= 4.5, `${id}: ${ink} on ${surface} has contrast ${ratio}`);
      }
    }
  }
});

test('GitHub and imported themes apply native tokens and restore independently in chat and workspace', () => {
  const { document } = parseHTML('<html><head><meta name="theme-color"></head></html>');
  const state = new Map<string, string>();
  const storage = {
    getItem: (key: string) => state.get(key) ?? null,
    setItem: (key: string, value: string) => { state.set(key, value); },
    removeItem: (key: string) => { state.delete(key); },
  };
  const oldDocument = Object.getOwnPropertyDescriptor(globalThis, 'document');
  const oldStorage = Object.getOwnPropertyDescriptor(globalThis, 'localStorage');
  Object.defineProperty(globalThis, 'document', { value: document, configurable: true });
  Object.defineProperty(globalThis, 'localStorage', { value: storage, configurable: true });
  try {
    const root = document.documentElement;
    initializeAppearance();
    setPalette('github-catppuccin-latte');
    assert.equal(getAppearance(), 'day');
    assert.equal(root.dataset.palette, 'github-catppuccin-latte');
    assert.equal(root.style.getPropertyValue('--theme-background'), '#EFF1F5');
    assert.equal(document.querySelector('meta')?.getAttribute('content'), '#EFF1F5');
    assert.equal(GITHUB_THEME_PALETTES.length, 7);

    initializeAppearance(true);
    assert.equal(getPalette(), 'graphite-night');
    assert.equal(root.dataset.externalPalette, '');
    assert.equal(root.style.getPropertyValue('--theme-background'), '#0B0C0E');
    assert.equal(root.style.getPropertyValue('--theme-accent'), '#9DC5E3');
    assert.equal(root.style.getPropertyValue('--theme-secondary-accent'), '#8FD3A6');

    const imported = parseThemeImport('codex-theme-v1:{"name":"Sample","variant":"dark","theme":{"surface":"#123","ink":"#EEE","accent":"#AAF"}}');
    assert.ok(imported);
    setImportedTheme(imported);
    assert.equal(getPalette(), 'imported');
    assert.equal(root.style.getPropertyValue('--theme-background'), '#112233');

    initializeAppearance();
    assert.equal(getPalette(), 'github-catppuccin-latte');
    assert.equal(getImportedTheme(), null);
    initializeAppearance(true);
    assert.equal(getPalette(), 'imported');
    assert.equal(getImportedTheme()?.name, 'Sample');

    setAppearance('day');
    assert.equal(getPalette(), 'graphite-day');
    assert.equal(root.style.getPropertyValue('--theme-background'), '#DCE9F2');
    assert.equal(root.style.getPropertyValue('--theme-accent'), '#336790');
    assert.equal(root.style.getPropertyValue('--theme-secondary-accent'), '#247245');
    setAppearance('night');
    assert.equal(getPalette(), 'imported');

    removeImportedTheme();
    initializeAppearance(true);
    assert.equal(getPalette(), 'graphite-night');
    assert.equal(getImportedTheme(), null);
    assert.equal(root.dataset.externalPalette, '');
  } finally {
    if (oldDocument) Object.defineProperty(globalThis, 'document', oldDocument);
    else Reflect.deleteProperty(globalThis, 'document');
    if (oldStorage) Object.defineProperty(globalThis, 'localStorage', oldStorage);
    else Reflect.deleteProperty(globalThis, 'localStorage');
  }
});
