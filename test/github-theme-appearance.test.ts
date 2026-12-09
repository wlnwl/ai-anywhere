import assert from 'node:assert/strict';
import test from 'node:test';
import { parseHTML } from 'linkedom';
import {
  getAppearance, getImportedTheme, getPalette, initializeAppearance, removeImportedTheme,
  GITHUB_THEME_PALETTES, setAppearance, setImportedTheme, setPalette,
} from '../web/src/appearance.js';
import { parseThemeImport } from '../web/src/theme-import.js';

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
    assert.equal(root.style.getPropertyValue('--theme-background'), '#141414');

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
