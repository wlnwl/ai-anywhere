import assert from 'node:assert/strict';
import test from 'node:test';
import { parseHTML } from 'linkedom';
import { act, createElement } from 'react';
import { createRoot } from 'react-dom/client';
import { StartupScreen } from '../web/src/startup-screen.js';

test('a slow connection can be retried once per wait and an offline screen does not offer a reconnect', async t => {
  const { window, document } = parseHTML('<html><body><div id="root"></div></body></html>');
  const globals = { window, document, IS_REACT_ACT_ENVIRONMENT: true };
  for (const [key, value] of Object.entries(globals)) {
    const original = Object.getOwnPropertyDescriptor(globalThis, key);
    Object.defineProperty(globalThis, key, { configurable: true, value });
    t.after(() => original ? Object.defineProperty(globalThis, key, original) : Reflect.deleteProperty(globalThis, key));
  }
  t.mock.timers.enable({ apis: ['setTimeout'] });
  const root = createRoot(document.getElementById('root')!);
  const reconnect = t.mock.fn();
  try {
    await act(async () => root.render(createElement(StartupScreen, { status: 'Connecting', onRetry: reconnect })));
    assert.equal(document.querySelector('[role="status"]')?.textContent, 'Connecting');
    assert.equal(document.querySelector('button'), null);
    await act(async () => t.mock.timers.tick(3500));
    const retry = document.querySelector('button');
    assert.ok(retry);
    await act(async () => retry.click());
    assert.equal(reconnect.mock.callCount(), 1);
    assert.equal(document.querySelector('button'), null);
    await act(async () => root.render(createElement(StartupScreen, { status: 'Offline' })));
    await act(async () => t.mock.timers.tick(4000));
    assert.equal(document.querySelector('[role="status"]')?.textContent, 'Offline');
    assert.equal(document.querySelector('button'), null);
  } finally {
    await act(async () => root.unmount());
  }
});
