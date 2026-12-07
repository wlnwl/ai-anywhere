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
  let width = 1280;
  const viewportListeners = new Set<() => void>();
  Object.defineProperties(window, {
    innerWidth: { get: () => width },
    matchMedia: { value: () => ({
      get matches() { return width < 760; },
      addEventListener: (_type: string, change: () => void) => viewportListeners.add(change),
      removeEventListener: (_type: string, change: () => void) => viewportListeners.delete(change),
    }) },
  });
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
  const render = (projectId = 'project', primary: 'runs' | 'room' = 'runs', focusRequest = 0,
    options?: { simple?: boolean; native?: string; openNative?: boolean; closeNativeRequest?: number }) => act(async () => root.render(createElement(OrcaWorkspaceDock, {
      projectId, primary, focusRequest, run: createElement('textarea', { id: 'run-draft' }), room: 'Chat messages', inspect: 'Worker records', ...options,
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
  const openMenu = async (kind: 'open' | 'layout') => {
    const trigger = container.querySelector<HTMLButtonElement>(`.orca-dock-pane[data-focused="true"] .orca-pane-${kind}`);
    assert.ok(trigger);
    await act(async () => trigger.click());
    assert.equal(trigger.getAttribute('aria-expanded'), 'true');
  };
  try {
    await render();
    assert.deepEqual(visible(), ['协作聊天', '作业']);
    const percentage = (style: string) => Math.round(Number.parseFloat(style.slice('calc('.length)));
    assert.equal(percentage(container.querySelector<HTMLElement>('#orca-pane-project-room')!.style.width), 56);
    const draft = document.querySelector<HTMLTextAreaElement>('#run-draft')!;
    draft.value = 'Unsaved plan';
    await render('project', 'room', 1, { simple: true });
    assert.deepEqual(visible(), ['协作聊天']);
    assert.equal(container.querySelector('.orca-dock-pane-title, .orca-dock-divider'), null);
    await render('project', 'room', 1, { simple: false });
    assert.deepEqual(visible(), ['协作聊天', '作业']);
    assert.equal(document.querySelector('#run-draft'), draft);
    assert.equal(draft.value, 'Unsaved plan');

    await openMenu('layout');
    await click('向下分屏');
    assert.deepEqual(visible(), ['协作聊天', '作业', '工作树']);
    assert.equal(focused(), '工作树');
    const separator = container.querySelector('[role="separator"][aria-orientation="horizontal"]')!;
    await act(async () => {
      const event = new window.Event('keydown', { bubbles: true, cancelable: true });
      Object.defineProperty(event, 'key', { value: 'ArrowDown' });
      separator.dispatchEvent(event);
    });
    assert.equal(separator.getAttribute('aria-valuenow'), '54');

    await openMenu('layout');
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
    assert.deepEqual(visible(), ['协作聊天', '作业']);

    await render('legacy', 'room', 0, { openNative: true });
    assert.equal(button('本地终端与预览'), undefined);
    await render('legacy', 'room', 0, { openNative: true, native: 'PTY session' });
    assert.deepEqual(visible(), ['协作聊天', '作业', '本地终端与预览']);
    assert.equal(focused(), '本地终端与预览');
    const nativePane = container.querySelector<HTMLElement>('#orca-pane-legacy-native')!;
    assert.equal(percentage(nativePane.style.height), 50);
    await openMenu('open');
    await click('工作树');
    assert.deepEqual(visible(), ['协作聊天', '作业', '工作树', '本地终端与预览']);
    assert.equal(percentage(nativePane.style.height), 50);
    await click('关闭工作树面板');
    await render('legacy', 'room', 0, { openNative: true, native: 'PTY session', closeNativeRequest: 1 });
    assert.deepEqual(visible(), ['协作聊天', '作业']);
    assert.equal(container.textContent?.includes('PTY session'), false);

    await openMenu('layout');
    await click('对话 + Diff');
    assert.deepEqual(visible(), ['协作聊天', '工作树']);
    await openMenu('layout');
    await click('三栏工程');
    assert.deepEqual(visible(), ['协作聊天', '作业', '工作树']);
    assert.equal(container.querySelectorAll('[role="separator"][aria-orientation="vertical"]').length, 2);
    await openMenu('open');
    await click('本地终端与预览');
    assert.deepEqual(visible(), ['协作聊天', '作业', '工作树', '本地终端与预览']);

    await act(async () => { width = 390; viewportListeners.forEach(change => change()); });
    assert.deepEqual(visible(), ['协作聊天']);
    assert.equal(button('本地终端与预览'), undefined);
    await click('作业');
    assert.deepEqual(visible(), ['作业']);
    await act(async () => { width = 1280; viewportListeners.forEach(change => change()); });
    assert.deepEqual(visible(), ['协作聊天', '作业', '工作树', '本地终端与预览']);
  } finally {
    await act(async () => root.unmount());
    for (const [key, descriptor] of previous) {
      if (descriptor) Object.defineProperty(globalThis, key, descriptor);
      else Reflect.deleteProperty(globalThis, key);
    }
  }
});
