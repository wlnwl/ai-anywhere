import assert from 'node:assert/strict';
import test from 'node:test';
import { createElement } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import { parseHTML } from 'linkedom';
import { threeProvincesRoles } from '../src/shared/three-provinces.js';
import { exportBotTemplate, readBotTemplate } from '../web/src/project-bot-template.js';

test('all nine roles can be imported individually in either language and appear in the English picker', async t => {
  const previous = Object.getOwnPropertyDescriptor(globalThis, 'window');
  Object.defineProperty(globalThis, 'window', { value: { __CODEX_ANYWHERE_CONFIG__: { locale: 'en' } }, configurable: true });
  t.after(() => {
    if (previous) Object.defineProperty(globalThis, 'window', previous);
    else Reflect.deleteProperty(globalThis, 'window');
  });
  const { OrcaBotPresetPicker } = await import('../web/src/orca-bot-preset-picker.js');
  const html = renderToStaticMarkup(createElement(OrcaBotPresetPicker, { choose() {}, back() {} }));
  const { document } = parseHTML(html);
  const names = [...document.querySelectorAll('section[aria-label="Three Departments and Six Ministries"] strong')].map(el => el.textContent);
  assert.deepEqual(names, threeProvincesRoles.map(role => role.en.name));
  assert.equal(new Set(names).size, 9);
  for (const role of threeProvincesRoles) {
    for (const { name, instructions } of [role, role.en]) {
      assert.deepEqual(readBotTemplate(exportBotTemplate({ name, instructions })), { name, instructions });
    }
  }
});
