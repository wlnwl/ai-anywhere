import assert from 'node:assert/strict';
import test from 'node:test';
import { MAX_THEME_IMPORT_LENGTH, parseThemeImport, themeLuminance } from '../web/src/theme-import.js';

// https://raw.githubusercontent.com/jzlosman/agent-paint/main/dist/chatgpt/nord.txt
const nord = 'codex-theme-v1:{"codeThemeId":"codex","theme":{"accent":"#88c0d0","contrast":60,"fonts":{"code":null,"ui":null},"ink":"#e5e9f0","opaqueWindows":true,"semanticColors":{"diffAdded":"#a3be8c","diffRemoved":"#bf616a","skill":"#b48ead"},"surface":"#2e3440"},"variant":"dark"}';

// https://raw.githubusercontent.com/shaw-baobao/codex-themes/main/themes/tokyo-night/theme.json
const tokyoNight = {
  name: 'Tokyo Night',
  mode: 'dark',
  theme: {
    accent: '#7aa2f7',
    background: '#1a1b26',
    foreground: '#c0caf5',
    surface: '#24283b',
    semanticColors: { skill: '#bb9af7' },
  },
};

test('imports the literal Agent Paint format and round-trips the stored palette', () => {
  const result = parseThemeImport('  ' + nord + '\n');
  assert.ok(result);
  assert.equal(result.appearance, 'night');
  assert.equal(result.colors.background, '#2E3440');
  assert.equal(result.colors.text, '#E5E9F0');
  assert.equal(result.colors.accent, '#88C0D0');
  assert.equal(result.colors.secondaryAccent, '#C3A5BD');
  assert.notEqual(result.colors.sidebar, result.colors.background);
  assert.notEqual(result.colors.panel, result.colors.sidebar);
  assert.deepEqual(parseThemeImport(JSON.stringify(result)), result);
});

test('imports standard and URL-safe base64 wrapped UTF-8', () => {
  const json = JSON.parse(nord.slice('codex-theme-v1:'.length));
  const payload = JSON.stringify({ ...json, name: '北境 🌌' });
  for (const encoding of ['base64', 'base64url'] as const) {
    const result = parseThemeImport('codex-theme-v1:' + Buffer.from(payload).toString(encoding));
    assert.equal(result?.name, '北境 🌌');
    assert.equal(result?.colors.background, '#2E3440');
  }
});

test('maps shaw-baobao source theme colors and derives missing surfaces', () => {
  const result = parseThemeImport(JSON.stringify(tokyoNight));
  assert.equal(result?.name, 'Tokyo Night');
  assert.equal(result?.appearance, 'night');
  assert.equal(result?.colors.background, '#1A1B26');
  assert.equal(result?.colors.panel, '#24283B');
  assert.equal(result?.colors.text, '#C0CAF5');
  assert.equal(result?.colors.secondaryAccent, '#BB9AF7');
});

test('maps a Powertools individual palette in source order', () => {
  const result = parseThemeImport(JSON.stringify({
    label: 'Woodfish Night Owl',
    mode: 'dark',
    colors: ['#011627', '#011627', '#0B253A', '#011627', '#D6DEEB', '#97a2b1', '#82AAFF', '#C792EA'],
  }));
  assert.deepEqual(result, {
    name: 'Woodfish Night Owl',
    appearance: 'night',
    colors: {
      background: '#011627', sidebar: '#011627', panel: '#0B253A', border: '#011627',
      text: '#D6DEEB', muted: '#97A2B1', accent: '#82AAFF', secondaryAccent: '#C792EA',
    },
  });
});

test('maps the VS Code Dark Modern color keys and tolerates trailing commas', () => {
  // https://raw.githubusercontent.com/microsoft/vscode/main/extensions/theme-defaults/themes/dark_modern.json
  const result = parseThemeImport(`{
    "name": "Dark Modern",
    "include": "./dark_plus.json",
    "colors": {
      "editor.background": "#1F1F1F",
      "editor.foreground": "#CCCCCC",
      "sideBar.background": "#181818",
      "sideBar.border": "#2B2B2B",
      "panel.background": "#181818",
      "descriptionForeground": "#9D9D9D",
      "textLink.foreground": "#4daafc",
      "editorGroup.border": "#FFFFFF17",
    },
  }`);
  assert.equal(result?.name, 'Dark Modern');
  assert.equal(result?.appearance, 'night');
  assert.equal(result?.colors.background, '#1F1F1F');
  assert.equal(result?.colors.sidebar, '#181818');
  assert.equal(result?.colors.border, '#2B2B2B');
  assert.equal(result?.colors.accent, '#4DAAFC');
});

test('expands short hex and adjusts low-contrast foregrounds while preserving surfaces', () => {
  const result = parseThemeImport(JSON.stringify({
    label: 'Soft White',
    mode: 'light',
    colors: ['#fff', '#eee', '#ddd', '#ccc', '#eee', '#fff', '#fed', '#eee'],
  }));
  assert.ok(result);
  assert.equal(result.appearance, 'day');
  assert.equal(result.colors.background, '#FFFFFF');
  assert.equal(result.colors.sidebar, '#EEEEEE');
  assert.equal(result.colors.panel, '#DDDDDD');
  assert.notEqual(result.colors.text, '#EEEEEE');
  assert.notEqual(result.colors.muted, '#FFFFFF');
  assert.notEqual(result.colors.accent, '#FFEEDD');
  assert.ok(Object.values(result.colors).every(color => /^#[0-9A-F]{6}$/.test(color)));
  assert.deepEqual(parseThemeImport(JSON.stringify(result)), result);
});

test('rejects malformed input, oversized input and unsafe color values', () => {
  const unsafeColors = [
    'red', '#112233CC', '#bad;', '#123\n', 'var(--anything)', 'url(https://example.invalid/x)',
    '#112233; background-image:url(https://example.invalid/x)', 'rgb(17, 34, 51)',
  ];
  for (const color of unsafeColors) {
    assert.equal(parseThemeImport(JSON.stringify({ ...tokyoNight, theme: { ...tokyoNight.theme, accent: color } })), null);
  }

  for (const input of [
    '',
    '[]',
    '"#F00"',
    '{"appearance":"night","colors":{"background":"#fff"}}',
    '{"label":"incomplete","mode":"dark","colors":["#fff"]}',
    '{"include":"https://example.invalid/remote-theme.json"}',
    '{"theme":{"background":"#000","foreground":"#fff"}}',
    'codex-theme-v1:###',
    'codex-theme-v1:/A==',
    'codex-theme-v1:eyJ9',
    nord + ' '.repeat(MAX_THEME_IMPORT_LENGTH),
  ]) {
    assert.equal(parseThemeImport(input), null, input.slice(0, 60));
  }
});

test('adjusts the clashing panel and retains a readable foreground across mixed surfaces', () => {
  const result = parseThemeImport(JSON.stringify({
    label: 'Mixed Surfaces',
    mode: 'dark',
    colors: ['#000', '#292929', '#fff', '#888', '#fff', '#ccc', '#0bf', '#f8f'],
  }));
  assert.ok(result);
  const { background, sidebar, panel, text, muted, accent, secondaryAccent } = result.colors;
  assert.equal(background, '#000000');
  assert.equal(sidebar, '#292929');
  assert.notEqual(panel, '#FFFFFF');
  assert.equal(text, '#FFFFFF');
  for (const foreground of [text, muted, accent, secondaryAccent]) {
    for (const surface of [background, sidebar, panel]) {
      assert.ok((themeLuminance(foreground) + 0.05) / (themeLuminance(surface) + 0.05) >= 4.5);
    }
  }
  assert.deepEqual(parseThemeImport(JSON.stringify(result)), result);
});

test('normalization ignores extra CSS and URLs and treats the name as text', () => {
  const result = parseThemeImport(JSON.stringify({
    ...tokyoNight,
    name: 'A "quote",} name',
    css: 'body { background-image: url(https://example.invalid/x); }',
    include: 'https://example.invalid/remote-theme.json',
    ['__proto__']: { accent: 'url(https://example.invalid/extra)' },
  }));
  assert.equal(result?.name, 'A "quote",} name');
  assert.equal(result?.colors.accent, '#7AA2F7');
  assert.deepEqual(Object.keys(result ?? {}), ['name', 'appearance', 'colors']);
  assert.deepEqual(Object.keys(result?.colors ?? {}), [
    'background', 'sidebar', 'panel', 'border', 'text', 'muted', 'accent', 'secondaryAccent',
  ]);
});
