import assert from 'node:assert/strict';
import { register } from 'node:module';
import { setTimeout as delay } from 'node:timers/promises';
import test from 'node:test';
import { parseHTML } from 'linkedom';
import { act, createElement } from 'react';

test('Orca panes can split, resize, retain mounted drafts, and restore a project layout', async () => {
  register('data:text/javascript,' + encodeURIComponent(`export function load(url, context, next) {
    return url.endsWith('.css') ? { format: 'module', source: '', shortCircuit: true } : next(url, context);
  }`), import.meta.url);
  const { window, document } = parseHTML('<html><body><div id="root"></div></body></html>');
  const saved = new Map<string, string>();
  const globals = {
    window, document, IS_REACT_ACT_ENVIRONMENT: true,
    localStorage: { getItem: (key: string) => saved.get(key) ?? null, setItem: (key: string, value: string) => saved.set(key, value) },
  };
  const previous = Object.keys(globals).map(key => [key, Object.getOwnPropertyDescriptor(globalThis, key)] as const);
  for (const [key, value] of Object.entries(globals)) Object.defineProperty(globalThis, key, { value, configurable: true });
  const { createRoot } = await import('react-dom/client');
  const { OrcaWorkspaceDock } = await import('../web/src/orca-workspace-dock.js');
  const container = document.getElementById('root')!;
  let root = createRoot(container);
  const render = (projectId = 'project', primary: 'runs' | 'room' = 'runs', focusRequest = 0) => act(async () => root.render(createElement(OrcaWorkspaceDock, {
    projectId, primary, focusRequest, run: createElement('textarea', { id: 'run-draft' }), room: 'Chat messages', inspect: 'Worker records',
  })));
  const button = (label: string) => [...container.querySelectorAll<HTMLButtonElement>('button')]
    .find(element => (element.getAttribute('aria-label') ?? element.textContent) === label);
  const click = async (label: string) => {
    const target = button(label);
    assert.ok(target, label);
    assert.equal(target.disabled, false);
    await act(async () => target.click());
  };
  const visible = () => [...container.querySelectorAll('.orca-dock-pane:not([hidden])')].map(node => node.getAttribute('aria-label'));
  const focused = () => container.querySelector('.orca-dock-pane[data-focused="true"]')?.getAttribute('aria-label');
  try {
    await render();
    assert.deepEqual(visible(), ['作业', '协作聊天']);
    const draft = document.querySelector<HTMLTextAreaElement>('#run-draft')!;
    draft.value = 'Unsaved plan';

    await click('向下分屏');
    assert.deepEqual(visible(), ['作业', '协作聊天', '工作树']);
    assert.equal(focused(), '工作树');
    const separator = container.querySelector('[role="separator"][aria-orientation="horizontal"]')!;
    await act(async () => {
      const event = new window.Event('keydown', { bubbles: true, cancelable: true });
      Object.defineProperty(event, 'key', { value: 'ArrowDown' });
      separator.dispatchEvent(event);
    });
    assert.equal(separator.getAttribute('aria-valuenow'), '54');

    await click('只显示当前面板');
    assert.deepEqual(visible(), ['工作树']);
    assert.equal(document.querySelector('#run-draft'), draft);
    assert.equal(draft.value, 'Unsaved plan');
    await delay(200);
    await act(async () => root.unmount());

    root = createRoot(container);
    await render();
    assert.deepEqual(visible(), ['工作树']);
    assert.equal(focused(), '工作树');
    await render('project', 'runs', 1);
    assert.deepEqual(visible(), ['作业']);
    assert.equal(focused(), '作业');
    await render('project', 'room', 2);
    assert.deepEqual(visible(), ['协作聊天']);
    assert.equal(focused(), '协作聊天');
    await render('another-project');
    assert.deepEqual(visible(), ['作业', '协作聊天']);
  } finally {
    await act(async () => root.unmount());
    for (const [key, descriptor] of previous) {
      if (descriptor) Object.defineProperty(globalThis, key, descriptor);
      else Reflect.deleteProperty(globalThis, key);
    }
  }
});
