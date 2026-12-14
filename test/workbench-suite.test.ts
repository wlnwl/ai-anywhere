import assert from 'node:assert/strict';
import test from 'node:test';
import { parseHTML } from 'linkedom';
import { act, createElement } from 'react';
import { createRoot } from 'react-dom/client';
import {
  getAppearance,
  getDensity,
  getPalette,
  initializeAppearance,
  setAppearance,
  setDensity,
  setPalette,
  THEME_PALETTES,
} from '../web/src/appearance.js';
import { PromptChips } from '../web/src/prompt-chips.js';
import { SessionSidebar } from '../web/src/session-sidebar.js';
import type { BridgeRequest } from '../web/src/bridge-request-manager.js';
import { ContextTelemetryControl, WorkspaceSuiteControl } from '../web/src/workbench-suite.js';

function installDom(html = '<html><head><meta name="theme-color" content="#0b0b0d"></head><body><div id="root"></div></body></html>') {
  const { window, document } = parseHTML(html);
  const store = new Map<string, string>();
  const storage = {
    getItem: (key: string) => store.get(key) ?? null,
    setItem: (key: string, value: string) => { store.set(key, String(value)); },
    removeItem: (key: string) => { store.delete(key); },
    clear: () => { store.clear(); },
  };
  const globals = {
    window,
    document,
    localStorage: storage,
    navigator: { language: 'zh-CN' },
    IS_REACT_ACT_ENVIRONMENT: true,
  };
  const saved = Object.keys(globals).map(key => [key, Object.getOwnPropertyDescriptor(globalThis, key)] as const);
  for (const [key, value] of Object.entries(globals)) {
    Object.defineProperty(globalThis, key, { configurable: true, value });
  }
  return {
    window,
    document,
    storage,
    cleanup() {
      for (const [key, descriptor] of saved) {
        if (descriptor) Object.defineProperty(globalThis, key, descriptor);
        else Reflect.deleteProperty(globalThis, key);
      }
    },
  };
}

test('sidebar supplements local matches, cancels stale searches and leaves legacy lists local', async (t) => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  const env = installDom();
  const root = createRoot(env.document.getElementById('root')!);
  const seen: string[] = [];
  let slow!: (value: unknown) => void;
  let stale: AbortSignal | undefined;
  const request: BridgeRequest = async <T,>(action, payload, options) => {
    assert.equal(action, 'sessions.list');
    assert.equal(payload.sidebar, true);
    seen.push(String(payload.matchText));
    if (payload.matchText === 'slow') {
      stale = options?.signal;
      return await new Promise(resolve => { slow = resolve; }) as T;
    }
    return { matchedIds: ['b'] } as T;
  };
  const sessions = [{ id: 'a', title: 'Local match' }, { id: 'b', title: 'Long…', sidebarTruncated: true }];
  const show = (search: string, rows = sessions) => act(async () => {
    root.render(createElement(SessionSidebar, {
      open: true, environmentId: 'pc', environmentIds: ['pc'], onlineEnvironmentIds: ['pc'],
      selectedThreadId: 'a', executionState: 'idle', attention: {}, sessions: rows,
      searchOpen: true, search, historyRequest: request, onSearchChange() {}, onSearchOpenChange() {},
      onEnvironmentChange() {}, onNewSession() {}, onClose() {}, onSelect() {},
    }));
  });
  const advance = () => act(async () => { t.mock.timers.tick(210); });
  const titles = () => [...env.document.querySelectorAll('.session-title')].map(el => el.textContent);
  try {
    await show('s'); await show('slow'); await advance();
    await show('MATCH');
    assert.equal(stale?.aborted, true);
    assert.deepEqual(titles(), ['Local match']);
    await advance();
    assert.deepEqual(titles(), ['Local match', 'Long…']);
    await act(async () => { slow({ matchedIds: [] }); });
    assert.deepEqual(titles(), ['Local match', 'Long…']);
    await show('other', [{ id: 'c', title: 'Other' }]); await advance();
    assert.deepEqual(titles(), ['Other']);
    assert.deepEqual(seen, ['slow', 'match']);
  } finally {
    await act(async () => root.unmount());
    env.cleanup();
  }
});

test('a background approval opens its own session and does not replace running or unread markers elsewhere', async () => {
  const env = installDom();
  const root = createRoot(env.document.getElementById('root')!);
  let selected = 'b';
  const show = (waitingOnApproval: boolean) => act(async () => {
    root.render(createElement(SessionSidebar, {
      open: true, environmentId: 'pc', environmentIds: ['pc'], onlineEnvironmentIds: ['pc'],
      selectedThreadId: selected, executionState: 'running', attention: { a: 'running', c: 'unread' },
      sessions: [{ id: 'a', title: 'Task A', status: 'active', waitingOnApproval },
        { id: 'b', title: 'Task B' }, { id: 'c', title: 'Task C' }],
      searchOpen: false, search: '', onSearchChange() {}, onSearchOpenChange() {},
      onEnvironmentChange() {}, onNewSession() {}, onClose() {}, onSelect(session) { selected = session.id; },
    }));
  });
  try {
    await show(true);
    const cards = env.document.querySelectorAll<HTMLButtonElement>('.session-card');
    assert.match(cards[0].textContent!, /Task A.*待审批/);
    assert.equal(cards[0].querySelector('.session-running-dot'), null);
    assert.ok(cards[1].querySelector('.session-running-dot'));
    assert.ok(cards[2].querySelector('.session-unread-dot'));
    assert.equal(selected, 'b');
    await act(async () => cards[0].click());
    assert.equal(selected, 'a');
    await show(false);
    assert.doesNotMatch(cards[0].textContent!, /待审批/);
    assert.ok(cards[0].querySelector('.session-running-dot'));
  } finally {
    await act(async () => root.unmount());
    env.cleanup();
  }
});

test('direct chat defaults to midnight and mist and remembers explicit palettes', () => {
  const env = installDom();
  try {
    assert.deepEqual(THEME_PALETTES.map(item => item.id), ['graphite-night', 'graphite-day', 'night-owl', 'prism', 'obsidian', 'warm', 'crystal', 'alabaster']);
    env.storage.setItem('codex-anywhere.appearance', 'night');
    initializeAppearance();
    assert.equal(getPalette(), 'graphite-night');
    assert.equal(env.document.querySelector('meta[name="theme-color"]')?.getAttribute('content'), '#0B0C0E');
    setAppearance('day');
    assert.equal(getPalette(), 'graphite-day');
    assert.equal(env.document.querySelector('meta[name="theme-color"]')?.getAttribute('content'), '#DCE9F2');
    setAppearance('night');
    assert.equal(getPalette(), 'graphite-night');
    assert.equal(env.storage.getItem('codex-anywhere.palette'), null);

    initializeAppearance(true);
    assert.equal(getPalette(), 'graphite-night');
    setPalette('warm');
    initializeAppearance(true);
    assert.equal(getPalette(), 'warm');
    assert.equal(getAppearance(), 'night');
    assert.equal(env.document.documentElement.dataset.theme, 'night');
    assert.equal(env.document.documentElement.dataset.palette, 'warm');

    setPalette('alabaster');
    assert.equal(getPalette(), 'alabaster');
    assert.equal(getAppearance(), 'day');
    assert.equal(env.document.documentElement.dataset.theme, 'day');
    assert.equal(env.document.documentElement.dataset.palette, 'alabaster');
    assert.equal(env.document.querySelector('meta[name="theme-color"]')?.getAttribute('content'), '#ebe6dc');

    setAppearance('night');
    assert.equal(getPalette(), 'warm');
    setAppearance('day');
    assert.equal(getPalette(), 'alabaster');
    setDensity('compact');
    assert.equal(getDensity(), 'compact');
    assert.equal(env.document.documentElement.dataset.density, 'compact');

    env.storage.setItem('codex-anywhere.palette', 'crystal');
    env.storage.setItem('codex-anywhere.density', 'comfortable');
    initializeAppearance(true);
    assert.equal(getPalette(), 'crystal');
    assert.equal(getAppearance(), 'day');
    assert.equal(getDensity(), 'comfortable');
    setAppearance('night');
    assert.equal(getPalette(), 'warm');
    setAppearance('day');
    assert.equal(getPalette(), 'crystal');
    setPalette('obsidian');
    initializeAppearance(true);
    assert.equal(getPalette(), 'obsidian');
  } finally {
    env.cleanup();
  }
});

test('direct chat migrates the legacy Prism default and retains a new explicit Prism selection', () => {
  const env = installDom();
  try {
    const legacy = {
      'codex-anywhere.appearance': 'night',
      'codex-anywhere.palette': 'prism',
      'codex-anywhere.palette.night': 'prism',
      'codex-anywhere.palette.day': 'alabaster',
    };
    for (const [key, value] of Object.entries(legacy)) env.storage.setItem(key, value);

    initializeAppearance();
    assert.equal(getPalette(), 'graphite-night');
    assert.equal(env.document.documentElement.dataset.palette, 'graphite-night');
    setAppearance('day');
    initializeAppearance();
    assert.equal(getPalette(), 'alabaster');
    setAppearance('night');
    assert.equal(getPalette(), 'graphite-night');

    setPalette('prism');
    initializeAppearance();
    assert.equal(getPalette(), 'prism');
    setAppearance('day');
    setAppearance('night');
    initializeAppearance();
    assert.equal(getPalette(), 'prism');

    setPalette('warm');
    setAppearance('day');
    initializeAppearance(true);
    assert.equal(getAppearance(), 'night');
    assert.equal(getPalette(), 'prism');
    for (const [key, value] of Object.entries(legacy)) assert.equal(env.storage.getItem(key), value);
    initializeAppearance();
    assert.equal(getPalette(), 'alabaster');
    setAppearance('night');
    assert.equal(getPalette(), 'warm');
  } finally {
    env.cleanup();
  }
});

test('direct chat keeps its appearance separate from the workspace defaults', () => {
  const env = installDom();
  try {
    initializeAppearance();
    setPalette('prism');
    setPalette('alabaster');

    initializeAppearance(true);
    assert.equal(getAppearance(), 'night');
    assert.equal(getPalette(), 'graphite-night');
    assert.equal(env.storage.getItem('codex-anywhere.appearance'), null);
    assert.equal(env.storage.getItem('codex-anywhere.palette'), null);
    setPalette('warm');

    initializeAppearance();
    assert.equal(getPalette(), 'alabaster');
    setAppearance('night');
    assert.equal(getPalette(), 'prism');
    initializeAppearance(true);
    assert.equal(getPalette(), 'warm');
  } finally {
    env.cleanup();
  }
});

test('workspace theme selections never leak into direct chat defaults or toggled direct appearance', () => {
  const env = installDom();
  try {
    // Workspace chosen first on a fresh browser must not override direct chat defaults.
    initializeAppearance(true);
    setPalette('warm');
    initializeAppearance();
    assert.equal(getAppearance(), 'night');
    assert.equal(getPalette(), 'graphite-night');

    // Toggling day/night in direct chat keeps direct chat isolated from later workspace edits.
    setAppearance('day');
    setAppearance('night');
    initializeAppearance(true);
    setPalette('alabaster');
    initializeAppearance();
    assert.equal(getAppearance(), 'night');
    assert.equal(getPalette(), 'graphite-night');
    initializeAppearance(true);
    assert.equal(getAppearance(), 'day');
    assert.equal(getPalette(), 'alabaster');
  } finally {
    env.cleanup();
  }
});

test('ContextTelemetryControl renders context vial, turn stage, quota limits, and switches palette', async () => {
  const env = installDom();
  initializeAppearance();
  const root = createRoot(env.document.getElementById('root')!);
  let quotaCalls = 0;
  const selectedViews: string[] = [];
  try {
    await act(async () => {
      root.render(createElement(ContextTelemetryControl, {
        online: true,
        executionState: 'running',
        contextUsage: { tokens: 194_000, contextWindow: 512_000 },
        progress: {
          plan: { current: 2, total: 5 },
          files: { changed: 3, additions: 42, deletions: 7 },
        },
        modelLabel: 'gpt-5.4',
        effortLabel: 'medium',
        permissionLabel: 'Ask',
        codexReplies: { view: 'full', change: view => selectedViews.push(view) },
        canLoadQuota: true,
        loadQuota: async () => {
          quotaCalls += 1;
          return {
            rateLimits: {
              limitId: 'codex',
              limitName: null,
              primary: { usedPercent: 28, windowDurationMins: 300, resetsAt: null },
              secondary: { usedPercent: 14, windowDurationMins: 10080, resetsAt: null },
            },
            rateLimitsByLimitId: null,
          };
        },
      }));
    });

    const trigger = env.document.querySelector<HTMLButtonElement>('.suite-vial-trigger')!;
    assert.ok(trigger);
    assert.match(trigger.textContent ?? '', /38%/);

    await act(async () => {
      trigger.dispatchEvent(new env.window.Event('click', { bubbles: true }));
    });
    await act(async () => Promise.resolve());

    assert.equal(quotaCalls, 1);
    const dialog = env.document.querySelector('[role="dialog"]')!;
    assert.ok(dialog);
    assert.match(dialog.textContent ?? '', /38% \(194K \/ 512K\)/);
    assert.match(dialog.textContent ?? '', /2\/5/);
    assert.match(dialog.textContent ?? '', /\+42/);
    assert.match(dialog.textContent ?? '', /-7/);

    const replies = dialog.querySelector('[aria-label="Codex 回复显示"]')!;
    const [resultsOnly, full] = replies.querySelectorAll('button');
    assert.equal(full.getAttribute('aria-pressed'), 'true');
    assert.equal(resultsOnly.getAttribute('aria-pressed'), 'false');
    await act(async () => { resultsOnly.dispatchEvent(new env.window.Event('click', { bubbles: true })); });
    assert.deepEqual(selectedViews, ['summary']);

    const chips = [...dialog.querySelectorAll('button')];
    const warmChip = chips.find(btn => (btn.textContent ?? '').includes('暖炭柔暗'))!;
    const prismChip = chips.find(btn => (btn.textContent ?? '').includes('霓虹棱镜'))!;
    assert.ok(warmChip);
    await act(async () => {
      warmChip.dispatchEvent(new env.window.Event('click', { bubbles: true }));
    });
    assert.equal(env.document.documentElement.dataset.palette, 'warm');
    await act(async () => {
      prismChip.dispatchEvent(new env.window.Event('click', { bubbles: true }));
    });
    assert.equal(env.document.documentElement.dataset.palette, 'prism');
    assert.equal(prismChip.getAttribute('aria-pressed'), 'true');
    const nightOwlChip = chips.find(btn => (btn.textContent ?? '').includes('夜枭蓝'))!;
    await act(async () => {
      nightOwlChip.dispatchEvent(new env.window.Event('click', { bubbles: true }));
    });
    assert.equal(env.document.documentElement.dataset.palette, 'night-owl');
    assert.equal(nightOwlChip.getAttribute('aria-pressed'), 'true');

    const compactToggle = dialog.querySelector<HTMLButtonElement>('.suite-density-toggle')!;
    await act(async () => {
      compactToggle.dispatchEvent(new env.window.Event('click', { bubbles: true }));
    });
    assert.equal(env.document.documentElement.dataset.density, 'compact');
  } finally {
    await act(async () => root.unmount());
    setPalette('obsidian');
    setDensity('comfortable');
    env.cleanup();
  }
});

test('agy quota opens without account-switch permission, refreshes, and distinguishes offline from 0%', async () => {
  const env = installDom();
  const root = createRoot(env.document.getElementById('root')!);
  let reads = 0;
  const loadQuota = async () => ({
    provider: 'antigravity', rateLimits: null,
    rateLimitsByLimitId: { 'gemini-5h': {
      limitId: 'gemini-5h', limitName: 'Gemini Models', secondary: null,
      primary: { usedPercent: ++reads === 1 ? 96 : 100, windowDurationMins: 300, resetsAt: null },
    } },
  });
  const render = (online: boolean) => act(async () => root.render(createElement(ContextTelemetryControl, {
    online, executionState: 'idle', contextUsage: null, progress: {}, quotaProvider: 'antigravity', canLoadQuota: true, loadQuota,
  })));
  try {
    await render(true);
    const trigger = env.document.querySelector<HTMLButtonElement>('[aria-label="agy 剩余额度"]')!;
    assert.equal(trigger.textContent, '额度');
    await act(async () => trigger.click());
    const quota = env.document.querySelector('.suite-quota-wrap')!;
    assert.match(quota.textContent!, /剩余 4%/);
    assert.doesNotMatch(quota.textContent!, /账号/);
    const refresh = quota.querySelector<HTMLButtonElement>('button')!;
    await act(async () => refresh.click());
    assert.match(quota.textContent!, /剩余 0%/);
    await render(false);
    assert.match(quota.textContent!, /设备离线/);
    assert.doesNotMatch(quota.textContent!, /剩余 0%/);
    assert.equal(refresh.disabled, true);
    assert.equal(reads, 2);
  } finally {
    await act(async () => root.unmount());
    env.cleanup();
  }
});

test('WorkspaceSuiteControl reports direct responders, online workers, tasks, and PromptChips emits selections', async () => {
  const env = installDom();
  const root = createRoot(env.document.getElementById('root')!);
  const switched: string[] = [];
  const picked: string[] = [];
  try {
    await act(async () => {
      root.render(createElement('div', null,
        createElement(WorkspaceSuiteControl, {
          project: {
            id: 'proj-1',
            name: 'AI Anywhere',
            sharedDocument: '',
            createdAt: '2026-12-06T00:00:00Z',
            updatedAt: '2026-12-06T00:00:00Z',
            members: [],
            messages: [],
            tasks: [
              { id: 't1', title: 'One', assigneeDeviceId: 'api:muse', prompt: 'p1', status: 'running', createdAt: '', updatedAt: '' },
              { id: 't2', title: 'Two', assigneeDeviceId: 'dev-1', prompt: 'p2', status: 'completed', createdAt: '', updatedAt: '' },
            ],
          },
          agents: [
            { id: 'api:muse', name: 'Muse', runtime: 'botark-muse', online: true },
            { id: 'dev-1', name: 'Office', online: true },
            { id: 'api:extra', name: 'Extra API', runtime: 'anthropic', online: true },
          ],
          onSwitchTab: tab => switched.push(tab),
        }),
        createElement(PromptChips, {
          chips: [
            { id: 'sum', label: '总结进展', prompt: '请总结进展。' },
            { id: 'fix', label: '排查问题', prompt: '请排查问题。' },
          ],
          onPick: prompt => picked.push(prompt),
        }),
      ));
    });

    const suiteBtn = env.document.querySelector<HTMLButtonElement>('.suite-workspace-trigger')!;
    await act(async () => {
      suiteBtn.dispatchEvent(new env.window.Event('click', { bubbles: true }));
    });
    const dialog = env.document.querySelector('[role="dialog"]')!;
    assert.match(dialog.textContent ?? '', /AI Anywhere/);
    assert.match(dialog.textContent ?? '', /1 位直答助手/);

    const tasksTabBtn = [...dialog.querySelectorAll('button')].find(btn => btn.textContent === 'Tasks' || btn.textContent === '任务进度')!;
    await act(async () => {
      tasksTabBtn.dispatchEvent(new env.window.Event('click', { bubbles: true }));
    });
    assert.deepEqual(switched, ['tasks']);

    const chipBtn = env.document.querySelector<HTMLButtonElement>('.prompt-chips button')!;
    await act(async () => {
      chipBtn.dispatchEvent(new env.window.Event('click', { bubbles: true }));
    });
    assert.deepEqual(picked, ['请总结进展。']);
  } finally {
    await act(async () => root.unmount());
    env.cleanup();
  }
});
