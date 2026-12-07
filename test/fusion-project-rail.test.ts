import assert from 'node:assert/strict';
import { register } from 'node:module';
import test from 'node:test';
import { parseHTML } from 'linkedom';
import { act, createElement, useState } from 'react';
import type { CollabProject } from '../src/shared/collaboration.js';

test('project navigation opens a single controlled run editor and targets the selected Agent and worktree', async () => {
  register('data:text/javascript,' + encodeURIComponent(`export function load(url, context, next) {
    return url.endsWith('.css') ? { format: 'module', source: '', shortCircuit: true } : next(url, context);
  }`), import.meta.url);
  const { window, document } = parseHTML('<html><body><div id="root"></div></body></html>');
  const viewport = new window.EventTarget();
  const globals = { window, document, matchMedia: () => viewport, innerWidth: 1200, IS_REACT_ACT_ENVIRONMENT: true };
  const previous = Object.keys(globals).map(key => [key, Object.getOwnPropertyDescriptor(globalThis, key)] as const);
  for (const [key, value] of Object.entries(globals)) Object.defineProperty(globalThis, key, { value, configurable: true });
  const { createRoot } = await import('react-dom/client');
  const { PublicationWorkbench } = await import('../web/src/publication-workbench.js');
  const { FusionProjectRail } = await import('../web/src/fusion-project-rail.js');
  const root = createRoot(document.getElementById('root')!);
  const project: CollabProject = {
    id: 'project', name: 'Example', context: '', members: [], createdAt: 1,
    publications: [{
      id: 'run', goal: 'Review a change', authorId: 'owner', authorName: 'Owner', constraints: '', acceptance: '',
      status: 'completed', revision: 1, createdAt: 2,
    }],
    tasks: [{
      id: 'task', title: 'Review', instructions: '', targetDeviceId: 'device', publicationId: 'run',
      fileIds: [], status: 'completed', deviceId: 'device', result: '', createdAt: 2, updatedAt: 3,
      worktree: { path: 'D:/worker/review', branch: 'review-branch', base: 'base' },
    }],
  };
  const clicks: string[] = [];
  const name = (id: string) => id;
  function Workspace() {
    const [creating, setCreating] = useState(false);
    return createElement(FusionProjectRail, {
      project, engineering: true, changeMode() {}, currentRunId: 'run', creatingRun: creating, busy: false, name,
      agents: [{ id: 'assistant-1', name: 'Dot', online: true, group: 'assistant' }],
      openChat() {}, selectRun: id => clicks.push(id), createRun: () => setCreating(true), createBot: () => clicks.push('new-bot'),
      selectAgent: id => clicks.push(id), selectWorktree: task => clicks.push(task.id), selectTool() {},
      children: createElement(PublicationWorkbench, {
        project, selectedId: 'run', busy: false, agents: [], name, select() {}, commit: async () => undefined,
        loadPatch: async () => '', externalNavigation: { creating, onCreatingChange: setCreating },
      }),
    });
  }
  const button = (label: RegExp) => [...document.querySelectorAll<HTMLButtonElement>('button')]
    .find(item => label.test(item.getAttribute('aria-label') ?? item.textContent!));
  const click = async (label: RegExp) => {
    const element = button(label);
    assert.ok(element, String(label));
    await act(async () => element.click());
  };
  try {
    await act(async () => root.render(createElement(Workspace)));
    assert.equal([...document.querySelectorAll('button')].filter(item => item.textContent?.includes('新建作业')).length, 1);
    await click(/新建作业/);
    assert.ok(document.querySelector('.publication-form'));
    await click(/^取消$/);
    assert.equal(document.querySelector('.publication-form'), null);
    await click(/Review a change/);
    await click(/review-branch/);
    await click(/Dot/);
    assert.deepEqual(clicks, ['run', 'task', 'assistant-1']);
    await click(/收起项目导航/);
    assert.equal(document.querySelector('.fusion-rail-scroll')?.hasAttribute('hidden'), true);
    assert.ok(document.querySelector('.run-overview'));
    await click(/展开项目导航/);
    const divider = document.querySelector('[role=separator]')!;
    await act(async () => {
      const event = new window.Event('keydown', { bubbles: true, cancelable: true });
      Object.defineProperty(event, 'key', { value: 'ArrowRight' });
      divider.dispatchEvent(event);
    });
    assert.equal(divider.getAttribute('aria-valuenow'), '256');

    const resize = async (width: number) => {
      Object.defineProperty(window, 'innerWidth', { value: width, configurable: true });
      const event = new window.Event('change');
      Object.defineProperty(event, 'matches', { value: width <= 760 });
      await act(async () => { viewport.dispatchEvent(event); });
    };
    const drawer = document.querySelector('.fusion-rail-scroll')!;
    await resize(390);
    assert.equal(drawer.hasAttribute('hidden'), true);
    await click(/展开项目导航/);
    await click(/新建 Bot/);
    assert.equal(clicks.at(-1), 'new-bot');
    assert.equal(drawer.hasAttribute('hidden'), true);
    await click(/展开项目导航/);
    await click(/关闭项目导航/);
    assert.equal(drawer.hasAttribute('hidden'), true);
    await resize(1200);
    assert.equal(drawer.hasAttribute('hidden'), false);
  } finally {
    await act(async () => root.unmount());
    for (const [key, descriptor] of previous) {
      if (descriptor) Object.defineProperty(globalThis, key, descriptor);
      else Reflect.deleteProperty(globalThis, key);
    }
  }
});
