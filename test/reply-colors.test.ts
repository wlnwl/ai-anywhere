import assert from 'node:assert/strict';
import test from 'node:test';
import { GITHUB_THEME_PALETTES, THEME_PALETTES } from '../web/src/appearance.js';
import { assistantReplyColors } from '../web/src/reply-colors.js';
import { parseThemeImport, themeContrast, themeLuminance } from '../web/src/theme-import.js';

function assertReadable(colors: ReturnType<typeof assistantReplyColors>) {
  for (const key of ['body', 'primary', 'secondary', 'code', 'ink'] as const) {
    for (const bg of [colors.surface, colors.detail]) {
      const ratio = themeContrast(themeLuminance(colors[key]), themeLuminance(bg));
      assert.ok(ratio >= 4.5, `${key} ${colors[key]} against ${bg}: ${ratio}`);
    }
  }
}

test('built-in and GitHub reply palettes meet 4.5:1 on both text and inline-code surfaces', () => {
  for (const item of THEME_PALETTES) assertReadable(assistantReplyColors(item.color, item.appearance, item.id));
  for (const item of GITHUB_THEME_PALETTES) {
    assertReadable(assistantReplyColors(item.color, item.appearance, item.id, item.colors));
  }
});

test('imported theme colors close to their backgrounds are adjusted for readable replies', () => {
  for (const [mode, surface, accent] of [
    ['light', '#EFF1F5', '#F3EDF4'],
    ['dark', '#2E3440', '#37394B'],
    ['dark', '#767676', '#8088A0'],
  ]) {
    const imported = parseThemeImport(JSON.stringify({
      label: 'Low contrast',
      mode,
      colors: [surface, surface, surface, surface, surface, surface, accent, surface],
    }));
    assert.ok(imported);
    const colors = assistantReplyColors(imported.colors.background, imported.appearance, 'imported', imported.colors);
    assertReadable(colors);
    assert.notEqual(colors.primary, accent);
    assert.notEqual(colors.body, surface);
  }
});
