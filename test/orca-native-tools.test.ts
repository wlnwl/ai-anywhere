import assert from 'node:assert/strict';
import { register } from 'node:module';
import test from 'node:test';
import { parseHTML } from 'linkedom';
import { act, createElement } from 'react';

test('Orca resumes the browser session unless the user explicitly applies the pairing offer', async () => {
  register('data:text/javascript,' + encodeURIComponent(`export function load(url, context, next) {
    return url.endsWith('.css') ? { format: 'module', source: '', shortCircuit: true } : next(url, context);
  }`), import.meta.url);
  const { window, document } = parseHTML('<html><body><div id="root"></div></body></html>');
  const globals = {
    window, document, IS_REACT_ACT_ENVIRONMENT: true,
    location: new URL('https://ai-anywhere.example.test/workspace'),
  };
  const saved = Object.keys(globals).map(key => [key, Object.getOwnPropertyDescriptor(globalThis, key)] as const);
  for (const [key, value] of Object.entries(globals)) Object.defineProperty(globalThis, key, { value, configurable: true });
  const { createRoot } = await import('react-dom/client');
  const { OrcaNativeTools } = await import('../web/src/orca-native-tools.js');
  const container = document.getElementById('root')!;
  const root = createRoot(container);
  const bareUrl = 'https://orca-runtime.example.test/web-index.html';
  const pairingUrl = bareUrl + '#pairing=synthetic-offer';
  let launches = 0;
  const request = async <T,>(action: string, payload: Record<string, unknown>): Promise<T> => {
    assert.equal(action, 'collab.openOrcaWorktree');
    assert.equal(payload.projectId, 'project');
    assert.equal(payload.workspaceId, 'space');
    launches++;
    return { webUrl: pairingUrl, path: 'D:/fixture' } as T;
  };
  const click = async (label: string) => {
    const target = [...container.querySelectorAll<HTMLButtonElement>('button')].find(button => button.textContent === label);
    assert.ok(target, label);
    await act(async () => target.click());
  };
  const frameSource = () => container.querySelector('iframe')?.getAttribute('src');
  const separateWindow = () => container.querySelector('a[target="_blank"]')?.getAttribute('href');
  try {
    await act(async () => root.render(createElement(OrcaNativeTools, { projectId: 'project', workspaceId: 'space', request })));
    assert.equal(frameSource(), undefined);

    await click('连接 Orca');
    assert.equal(frameSource(), bareUrl);
    assert.equal(separateWindow(), bareUrl);
    const initialFrame = container.querySelector('iframe');

    await click('使用配对链接');
    assert.equal(frameSource(), pairingUrl);
    assert.equal(separateWindow(), bareUrl);
    assert.notEqual(container.querySelector('iframe'), initialFrame);
    assert.equal(launches, 1);

    await click('重新连接');
    assert.equal(frameSource(), bareUrl);
    assert.equal(separateWindow(), bareUrl);
    assert.equal(launches, 2);
  } finally {
    await act(async () => root.unmount());
    for (const [key, previous] of saved) {
      if (previous) Object.defineProperty(globalThis, key, previous);
      else Reflect.deleteProperty(globalThis, key);
    }
  }
});
