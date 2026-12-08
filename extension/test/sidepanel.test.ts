import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { createContext, runInContext } from 'node:vm';
import test from 'node:test';
import { parseHTML } from 'linkedom';
import { builtScript } from './built-script.js';

const extensionId = 'a'.repeat(32);
const origin = 'https://relay.example';
const tick = () => new Promise<void>((resolve) => setImmediate(resolve));

const bundledPanel = builtScript('sidepanel');
async function panelHarness(session: Record<string, any> = {}) {
  const { document } = parseHTML(await readFile('extension/dist/sidepanel.html', 'utf8'));
  const frame = document.querySelector('#chat') as HTMLIFrameElement;
  const posted: any[] = [];
  const frameWindow = { postMessage: (data: unknown, target: string) => posted.push({ data, target }) };
  Object.defineProperty(frame, 'contentWindow', { value: frameWindow });
  const listeners = new Map<string, (event: any) => void>();
  const timers: Array<() => void> = [];
  const sent: any[] = [];
  const permissions: any[] = [];
  const saved: Record<string, unknown> = { panelOrigin: origin };
  let storageChanged!: (changes: Record<string, unknown>, area: string) => void;
  const sessionSet = async (values: Record<string, any>) => {
    const changes: Record<string, unknown> = {};
    for (const [key, value] of Object.entries(values)) {
      if (session[key] !== value) changes[key] = { newValue: value, oldValue: session[key] };
      session[key] = value;
    }
    storageChanged(changes, 'session');
  };
  let permitted = true;
  let now = 10000;
  let nonce = 0;
  let openedSettings = 0;
  let tab = { id: 11, windowId: 7, url: 'https://page.example/article' };
  let onActivated!: (info: { windowId: number }) => void;
  let onUpdated!: (tabId: number, change: { status: string }) => void;
  let pendingPermission: Promise<boolean> | undefined;
  const dialog = document.querySelector('#control-dialog') as HTMLDialogElement;
  dialog.showModal = () => { openedSettings++; };
  dialog.close = () => {};
  const state: Record<string, any> = { connected: true, relayOnline: true, origin, environmentId: 'ecs', binding: null };
  const context = createContext({ document, URL, URLSearchParams, Error,
    Date: class extends Date { static now() { return now; } },
    crypto: { randomUUID: () => String(++nonce).padStart(32, '0') },
    window: { addEventListener: (name: string, handler: (event: any) => void) => listeners.set(name, handler) },
    setInterval: (callback: () => void) => { timers.push(callback); return timers.length; },
    chrome: { runtime: { id: extensionId, getManifest: () => ({ version_name: 'test-sidepanel' }),
      sendMessage: async (message: any) => { sent.push(message); return { ok: true, result: state }; } },
      windows: { getCurrent: async () => ({ id: 7 }) },
      tabs: { query: async (query: any) => { assert.equal(query.windowId, 7); return [tab]; },
        onActivated: { addListener: (listener: typeof onActivated) => { onActivated = listener; } },
        onUpdated: { addListener: (listener: typeof onUpdated) => { onUpdated = listener; } } },
      permissions: { contains: async () => permitted, request: async (request: any) => { permissions.push(request); return pendingPermission ?? permitted; } },
      storage: { local: { get: async () => saved, set: async (value: object) => Object.assign(saved, value) },
        onChanged: { addListener: (handler: typeof storageChanged) => { storageChanged = handler; } },
        session: { get: async () => ({ ...session }), set: sessionSet, remove: async (key: string) => {
          const oldValue = session[key]; delete session[key]; storageChanged({ [key]: {oldValue} }, 'session');
        } } },
    },
  });
  runInContext(await bundledPanel, context);
  await tick();
  const selection = (patch: object = {}) => ({ type: 'anywhere.sidepanel.selection', version: 1,
    channel: new URL(frame.src).searchParams.get('channel'), sequence: 1,
    environmentId: 'ecs', threadId: 'session-a', title: 'Current task', online: true, ...patch });
  const message = (data: object, source: unknown = frameWindow, eventOrigin = origin) => listeners.get('message')!({ data, source, origin: eventOrigin });
  return { document, frame, selection, message, sent, posted, permissions, saved, session, sessionSet, state,
    switchTab: async (next: typeof tab) => { tab = next; onActivated({ windowId: tab.windowId }); await tick(); },
    reloadTab: async () => { onUpdated(tab.id, { status: 'loading' }); await tick(); },
    delayPermission: (value: Promise<boolean>) => { pendingPermission = value; },
    setPermitted: (value: boolean) => { permitted = value; }, openedSettings: () => openedSettings,
    expire: async () => { now += 6000; timers.forEach((timer) => timer()); await tick(); },
  };
}

test('side panel accepts only its own Web frame and fresh channel; a message never grants a page', async () => {
  const h = await panelHarness();
  const grant = h.document.querySelector('#grant') as HTMLButtonElement;
  assert.equal(grant.disabled, true);
  h.message(h.selection(), {}, origin);
  h.message(h.selection(), undefined, 'https://attacker.example');
  h.message(h.selection({ channel: 'f'.repeat(32) }));
  assert.equal(grant.disabled, true);
  h.message(h.selection());
  assert.equal(grant.disabled, false);
  assert.equal(h.sent.filter((message) => message.type === 'panel.grant').length, 0);
  grant.onclick!(new Event('click') as any); await tick();
  const request = h.sent.find((message) => message.type === 'panel.grant');
  assert.deepEqual(JSON.parse(JSON.stringify(h.permissions)), [{ origins: ['https://page.example/*'] }]);
  assert.equal(request.threadId, 'session-a');
  assert.equal(request.tabId, 11);
  assert.equal(request.windowId, 7);
  h.message(h.selection({ sequence: 1, threadId: 'stale-session' }));
  assert.match(h.document.querySelector('#session-title')!.textContent!, /Current task/);
  await h.expire();
  assert.equal(grant.disabled, true);
  (h.document.querySelector('#reload') as HTMLButtonElement).onclick!(new Event('click') as any);
  assert.equal(grant.disabled, true);
});

test('paired chat automatically connects page control and forwards only its outstanding association proof', async () => {
  const h = await panelHarness();
  h.state.relayOnline = false;
  h.message(h.selection({ authenticated: true, linkSupported: true }));
  await tick();
  assert.equal(h.sent.filter((v) => v.type === 'panel.connect').length, 1);
  assert.equal(h.openedSettings(), 0);
  assert.equal(h.permissions.length, 0);
  h.state.connecting = true;
  h.state.linkRequest = { channel: h.selection().channel, requestId: 'a'.repeat(32),
    challenge: 'b'.repeat(64), extensionOrigin: `chrome-extension://${extensionId}`, device: { id: 'c'.repeat(64), publicKey: 'd'.repeat(64) } };
  h.message(h.selection({ sequence: 2, authenticated: true, linkSupported: true }));
  assert.equal(h.posted.length, 1);
  assert.equal(h.posted[0].target, origin);
  const reply = { type: 'anywhere.sidepanel.link.response', channel: h.selection().channel,
    requestId: h.state.linkRequest.requestId, sponsor: { signature: 'fixture' } };
  h.message(reply, {}, origin);
  h.message(reply, undefined, 'https://attacker.example');
  h.message({ ...reply, requestId: 'wrong' });
  assert.equal(h.sent.some((v) => v.type === 'panel.link.complete'), false);
  h.message(reply); await tick();
  assert.equal(h.sent.filter((v) => v.type === 'panel.link.complete').length, 1);
  assert.equal(h.sent.some((v) => v.type === 'panel.grant'), false);
  assert.equal(h.permissions.length, 0);
});

test('an already-open panel authorizes a newly selected tab using only the current chat Session', async () => {
  const h = await panelHarness();
  h.state.connected = false; // A previous environment can be offline; the worker selects the chat environment.
  h.message(h.selection({ environmentId: 'pc', threadId: 'session-b' }));
  await h.switchTab({ id: 12, windowId: 7, url: 'https://new-site.example/layers' });
  const grant = h.document.querySelector('#grant') as HTMLButtonElement;
  assert.equal(grant.disabled, false);
  grant.onclick!(new Event('click') as any); await tick();
  const request = h.sent.find((message) => message.type === 'panel.grant');
  assert.equal(request.tabId, 12);
  assert.equal(request.environmentId, 'pc');
  assert.equal(request.threadId, 'session-b');
  assert.deepEqual(JSON.parse(JSON.stringify(h.permissions)), [{ origins: ['https://new-site.example/*'] }]);
  assert.equal(h.openedSettings(), 0);
});

test('denied site access never grants a page or reports a normal website as restricted', async () => {
  const h = await panelHarness();
  h.message(h.selection()); h.setPermitted(false);
  (h.document.querySelector('#grant') as HTMLButtonElement).onclick!(new Event('click') as any); await tick();
  assert.equal(h.sent.some((message) => message.type === 'panel.grant'), false);
  assert.match(h.document.querySelector('#browser-status')!.textContent!, /未允许当前站点访问/);
  await h.switchTab({ id: 12, windowId: 7, url: 'chrome://extensions/' });
  assert.equal((h.document.querySelector('#grant') as HTMLButtonElement).disabled, true);
});

test('compact authorization state follows both the current page and selected Session', async () => {
  const h = await panelHarness();
  h.state.binding = { environmentId: 'ecs', threadId: 'session-a', title: 'Current task', origin: 'https://page.example' };
  h.state.currentManaged = true;
  h.message(h.selection());
  const grant = h.document.querySelector('#grant') as HTMLButtonElement;
  const status = h.document.querySelector('#browser-status') as HTMLElement;
  assert.equal(grant.textContent, '已授权');
  assert.equal(grant.disabled, true);
  assert.equal(status.hidden, true);
  assert.match(h.document.querySelector('#authorization-details')!.textContent!, /Current task\nhttps:\/\/page.example/);
  h.message(h.selection({ sequence: 2, threadId: 'session-b', title: 'Another task' }));
  assert.equal(grant.textContent, '授权当前页');
  assert.equal(grant.disabled, false);
  assert.equal(status.hidden, false);
  assert.match(status.textContent!, /此页已授权给「Current task」/);
  assert.equal(h.sent.some((message) => message.type === 'panel.grant'), false);
  h.state.currentManaged = false;
  h.message(h.selection({ sequence: 3 }));
  assert.equal(grant.textContent, '授权当前页');
  assert.equal(grant.disabled, false);
  h.state.relayOnline = false;
  h.message(h.selection({ sequence: 4 }));
  assert.equal(grant.textContent, '重新连接');
});

test('permission prompts cannot transfer consent after the chat Session or document changes', async () => {
  for (const change of ['session', 'document', 'tab', 'stale', 'chat-reload']) {
    const h = await panelHarness(); h.message(h.selection());
    let settle!: (value: boolean) => void;
    h.delayPermission(new Promise((resolve) => { settle = resolve; }));
    (h.document.querySelector('#grant') as HTMLButtonElement).onclick!(new Event('click') as any);
    if (change === 'session') h.message(h.selection({ sequence: 2, threadId: 'session-b' }));
    if (change === 'document') await h.reloadTab();
    if (change === 'tab') await h.switchTab({ id: 12, windowId: 7, url: 'https://page.example/article' });
    if (change === 'stale') await h.expire();
    if (change === 'chat-reload') {
      (h.document.querySelector('#reload') as HTMLButtonElement).onclick!(new Event('click') as any);
      h.message(h.selection());
    }
    settle(true); await tick();
    assert.equal(h.sent.some((message) => message.type === 'panel.grant'), false, change);
    assert.match(h.document.querySelector('#browser-status')!.textContent!, /页面或当前会话已变化/);
  }
});

test('side panel rejects pairing secrets as saved addresses and handles denied host permission without navigating', async () => {
  const h = await panelHarness();
  const previous = h.frame.src;
  const form = h.document.querySelector('#open-form') as HTMLFormElement;
  const address = h.document.querySelector('#relay-url') as HTMLInputElement;
  address.value = origin + '/#pair=secret';
  form.onsubmit!({ preventDefault() {} } as any); await tick();
  assert.equal(h.permissions.length, 0);
  assert.equal(h.frame.src, previous);
  address.value = 'https://another-relay.example'; h.setPermitted(false);
  form.onsubmit!({ preventDefault() {} } as any); await tick();
  assert.deepEqual(JSON.parse(JSON.stringify(h.permissions)), [{ origins: ['https://another-relay.example/*'] }]);
  assert.equal(h.saved.panelOrigin, origin);
  assert.equal(h.frame.src, previous);
  assert.match(h.document.querySelector('#setup-error')!.textContent!, /需要允许访问/);
});

test('right-click quote selects the research room, validates the frame/account and waits for a durable draft acknowledgement', async () => {
  const h = await panelHarness();
  const id = '8e67c292-3523-42c3-aac7-33a67e7e6eb5';
  const quote = { id, text: '独立选文', url: 'https://source.example/article' };
  const key = 'research:7:quote:' + id;
  await h.sessionSet({ [key]: {...quote, origin, accountId:'member', createdAt: 1}, 'research:7:view': true });
  await tick();
  assert.equal(new URL(h.frame.src).searchParams.get('view'), 'research');
  assert.equal(new URL(h.frame.src).searchParams.get('section'), 'room');
  const channel = new URL(h.frame.src).searchParams.get('channel');
  const ready = { type: 'anywhere.research.ready', channel, accountId: 'member' };
  h.message(ready, {}, origin); h.message(ready, undefined, 'https://other.example'); h.message({...ready, channel: 'stale'});
  h.message({...ready, accountId:'wrong'});
  assert.equal(h.posted.length, 0);
  h.message(ready);
  assert.deepEqual(JSON.parse(JSON.stringify(h.posted[0])), {data:{type:'anywhere.research.quote', channel, accountId:'member',quote},target:origin});
  assert.ok(h.session[key]);
  const ack = {type:'anywhere.research.ack', channel, accountId:'member', id};
  h.message({...ack, id:'old'}); h.message({...ack, accountId:'wrong'});
  assert.ok(h.session[key]);
  h.message(ack); await tick();
  assert.equal(h.session[key], undefined);
  const reopened = await panelHarness(h.session);
  assert.equal(new URL(reopened.frame.src).searchParams.get('view'), 'research');
  reopened.message({...ready, channel:new URL(reopened.frame.src).searchParams.get('channel')});
  assert.equal(reopened.posted.length, 0);
  assert.ok(h.sent.every(request => request.type === 'status'));
});

test('a newly queued quote is bound to the receiving account before its first delivery', async () => {
  const id = '5eab8af6-9913-4c64-8cc9-375255ebc430';
  const key = 'research:7:quote:' + id;
  const h = await panelHarness({ 'research:7:view': true, [key]: {id, text:'段落', url:'https://source.example/', origin:'', accountId:'', createdAt:1} });
  const ready = {type:'anywhere.research.ready', channel:new URL(h.frame.src).searchParams.get('channel'), accountId:'first'};
  h.message(ready); await tick();
  assert.equal(h.session[key].origin, origin); assert.equal(h.session[key].accountId, 'first');
  assert.equal(h.posted.length, 1);
  const reopened = await panelHarness(h.session);
  reopened.message({...ready, accountId:'second', channel:new URL(reopened.frame.src).searchParams.get('channel')});
  assert.equal(reopened.posted.length, 0);
  assert.equal(reopened.document.querySelector('#quote-issue')!.hasAttribute('hidden'),false);
  (reopened.document.querySelector('#discard-quote') as HTMLButtonElement).click();
  await tick(); assert.equal(h.session[key], undefined);
});
