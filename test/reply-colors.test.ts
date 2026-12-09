import assert from 'node:assert/strict';
import test from 'node:test';
import { roomReplyAuthorId, roomReplySlots, roomReplySurfacePairs } from '../src/shared/room-reply-palette.js';
import { GITHUB_THEME_PALETTES, THEME_PALETTES } from '../web/src/appearance.js';
import { assistantReplyColors, roomAssistantReplyColors } from '../web/src/reply-colors.js';
import { parseThemeImport, themeContrast, themeLuminance } from '../web/src/theme-import.js';

function assertReadable(colors: ReturnType<typeof assistantReplyColors>) {
  for (const key of ['body', 'primary', 'secondary', 'code', 'ink', 'identity', 'meta'] as const) {
    const ink = colors[key];
    if (!ink) continue;
    for (const bg of [colors.surface, colors.detail]) {
      const ratio = themeContrast(themeLuminance(ink), themeLuminance(bg));
      assert.ok(ratio >= 4.5, `${key} ${ink} against ${bg}: ${ratio}`);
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
    for (const slot of roomReplySurfacePairs.keys()) {
      assertReadable(roomAssistantReplyColors(slot, imported.appearance, 'imported', imported.colors));
    }
    assert.notEqual(colors.primary, accent);
    assert.notEqual(colors.body, surface);
  }
});

test('room palettes give different agents readable solid backgrounds in day and night modes', () => {
  for (const palette of [...THEME_PALETTES.map(item => ({ ...item, colors: undefined })), ...GITHUB_THEME_PALETTES]) {
    const surfaces = new Set<string>();
    for (let slot = 0; slot < 96; slot += 1) {
      const colors = roomAssistantReplyColors(slot, palette.appearance, palette.id, palette.colors);
      assertReadable(colors);
      surfaces.add(colors.surface);
    }
    assert.equal(surfaces.size, 96);
  }
});

test('room palette reserves collision-free slots for stable roster IDs before processing history', () => {
  const first = 'api:dot:d';
  const second = 'api:dot:h';
  assert.equal(roomReplySlots([first], []).get(first), roomReplySlots([second], []).get(second));
  const slots = roomReplySlots([second, first], ['historical']);
  assert.notEqual(slots.get(first), slots.get(second));
  const updated = roomReplySlots([first, second], ['historical', first, second, 'later']);
  assert.equal(updated.get(first), slots.get(first));
  assert.equal(updated.get(second), slots.get(second));
  assert.equal(updated.get('historical'), slots.get('historical'));
  assert.equal(roomReplyAuthorId({ roomBotId: 'bot:research', targetDeviceId: first, deviceId: first, id: 'reply' }), 'bot:research');
  assert.equal(roomReplyAuthorId({ targetDeviceId: null, deviceId: second, id: 'legacy' }), second);
});
