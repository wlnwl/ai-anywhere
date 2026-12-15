import assert from 'node:assert/strict';
import { resolveObjectURL } from 'node:buffer';
import { createHash } from 'node:crypto';
import { register } from 'node:module';
import test from 'node:test';
import { parseHTML } from 'linkedom';
import { act, createElement } from 'react';
import type { CollabProject, CollabTask } from '../src/shared/collaboration.js';
import { startWorkspaceList } from '../web/src/workspace-first-read.js';

register('data:text/javascript,' + encodeURIComponent(`export function load(url, context, next) {
    return url.endsWith('.css') ? { format: 'module', source: '', shortCircuit: true } : next(url, context);
  }`), import.meta.url);

test('the first workspace read asks for device counts only in the global task center', () => {
  const sent: Record<string, unknown>[] = [];
  const request = async (_: string, payload: Record<string, unknown>) => sent.push(payload);
  startWorkspaceList(request, '?center=tasks&project=team', false);
  startWorkspaceList(request, '?center=deliveries', false);
  startWorkspaceList(request, '?center=tasks', true);
  assert.deepEqual(sent, [{ projectId: 'team', includeDirectDevices: true }, { projectId: '' }, { projectId: '' }]);
});

test('task and delivery centers separate managed rounds, authorize downloads, inspect patches and return to the original workspace', async t => {
  const { window, document } = parseHTML('<html><body><main></main></body></html>');
  Object.assign(window.HTMLElement.prototype, {
    showModal() { this.setAttribute('open', ''); }, close() { this.removeAttribute('open'); },
    scrollIntoView() {},
  });
  Object.defineProperty(document, 'oninput', { value: null, configurable: true });
  const address = new URL('https://team.test/workspace?center=tasks');
  const access: string[] = [];
  const globals = { window, document, location: address, IS_REACT_ACT_ENVIRONMENT: true,
    requestAnimationFrame: (cb: FrameRequestCallback) => cb(0),
    fetch: async (url: string, options: RequestInit) => {
      assert.equal(new Headers(options.headers).get('Authorization'), 'Bearer ticket');
      access.push(url);
      return new Response('test');
    },
    history: { replaceState(_state: unknown, _title: string, url: URL) { address.href = url.href; } } };
  for (const [key, value] of Object.entries(globals)) {
    const old = Object.getOwnPropertyDescriptor(globalThis, key);
    Object.defineProperty(globalThis, key, { value, configurable: true });
    t.after(() => old ? Object.defineProperty(globalThis, key, old) : Reflect.deleteProperty(globalThis, key));
  }
  const { createRoot } = await import('react-dom/client');
  const { ProjectMemory, ProjectFailover } = await import('../web/src/project-memory.js');
  const { default: Board } = await import('../web/src/collaboration-board.js');
  const { workEntries, reportText } = await import('../web/src/work-center.js');
  const { verifyAttachment } = await import('../web/src/room-attachments.js');
  const root = createRoot(document.querySelector('main')!);
  const bare: CollabProject = { name: 'One', id: '1', context: '', createdAt: 1, members: [], tasks: [] };
  const bytes = 'test';
  const file = { id: 'file', projectId: '2', sha256: createHash('sha256').update(bytes).digest('hex'), size: 4, name: 'report.txt', createdAt: 2 };
  const signal = new AbortController().signal;
  await assert.rejects(verifyAttachment(new Blob(['fake']), file, signal), /integrity/);
  await assert.rejects(verifyAttachment(new Blob(['t']), file, signal), /integrity/);
  const multi = Buffer.alloc(2 * 1024 * 1024 + 1, 75);
  await verifyAttachment(new Blob([multi]), { size: multi.length, sha256: createHash('sha256').update(multi).digest('hex') }, signal);
  const base: CollabTask = { id: 'task', roomMessageId: 'post', roomCourtRun: 1, roomAgentName: 'Lead', status: 'completed',
    targetDeviceId: 'pc', deviceId: 'pc', fileIds: [], createdAt: 1, updatedAt: 1, result: 'Done', instructions: 'A', title: 'test' };
  const team: CollabProject = { ...bare, id: '2', name: 'Two', workspaces: [{ id: 'space', name: 'Android', createdAt: 1 }],
    roomMessages: [{ id: 'post', authorId: 'owner', authorName: 'owner', text: 'Upgrade flow', workspaceId: 'space', createdAt: 2,
      targetDeviceIds: ['pc'] }], tasks: [
      { ...base, id: 'previous', roomManaged: { phase: 'summary', verdict: 'blocked', attempt: 3 }, result: 'Earlier failed' },
      { ...base, roomCourtRun: 2, roomManaged: { phase: 'work', attempt: 1 }, publicationArtifacts: [file], worktreePatchHash: '12345',
        publicationTests: [{ command: 'node --test', exitCode: 0 }], updatedAt: 3 },
      { ...base, roomCourtRun: 2, id: 'verify', roomManaged: { phase: 'acceptance', attempt: 1, failureKind: 'evidence', recovery: 'verify',
        verdict: 'rework', reason: 'Missing record' } },
      { ...base, roomCourtRun: 2, id: 'summary', updatedAt: 5, roomManaged: { phase: 'summary', attempt: 2, verdict: 'passed',
        checklist: [{ kind: 'tests', label: 'Regression test', status: 'passed', evidence: 'node --test' }] },
        handover: {from: 'server', to: 'pc', at: 4, reason: 'Could not reach the original worker'} },
    ] };
  const active: CollabProject = { ...bare, tasks: [{ ...base, id: 'waiting', status: 'running', roomMessageId: undefined,
    roomCourtRun: undefined, title: 'Release', approval: { id: 'tool', summary: 'Device access', decision: null } }] };
  const handoff: CollabTask = { ...base, id: 'handoff', roomManaged: { phase: 'work', attempt: 2 }, worktreePatchHash: 'same' };
  const proof: CollabTask = { ...handoff, id: 'proof', roomManaged: {
    phase: 'work', attempt: 2, priorWorkId: handoff.id, recovery: 'verify',
  }, publicationTests: [{ command: 'node --test', exitCode: 0 }] };
  const [delivery] = workEntries([{ ...team, tasks: [handoff, proof] }], 'deliveries');
  assert.deepEqual(delivery.replaced, [handoff]);
  assert.equal(delivery.patches, 1);
  assert.equal(delivery.checks, 1);
  const { RoomThreadReceipt } = await import('../web/src/room-reply-progress.js');
  const { renderToStaticMarkup } = await import('react-dom/server');
  assert.match(renderToStaticMarkup(createElement(RoomThreadReceipt, {targets:['pc'], replies:[handoff, proof]})), /1\/1/);
  const projects = [active, team];
  const rows = workEntries(projects, 'tasks');
  assert.deepEqual(rows.map(row => row.state), ['completed', 'attention']);
  assert.match(reportText(rows[0]), /report.txt/);
  assert.equal(workEntries(projects, 'deliveries').length, 2);
  const requests: string[] = [];
  const request = async <T,>(action: string, payload: Record<string, unknown>) => {
    requests.push(action);
    if (action === 'collab.saveMemory') {
      assert.deepEqual(payload, {projectId: '2', kind: 'lesson', text: 'Done'});
      return { project: team } as T;
    }
    if (action === 'collab.list') return { projects, viewerId: 'owner', canManageChannels: true, directDevices: payload.includeDirectDevices ?
      [{ deviceId: 'pc', name: 'Workstation', online: true, approval: 1, partial: true },
       { deviceId: 'server', name: 'Cluster', online: false, approval: 6, running: 9 }] : undefined } as T;
    if (action === 'collab.taskPatch') {
      assert.deepEqual(payload, { projectId: '2', taskId: 'task' });
      return { content: 'diff --git a/demo b/demo' } as T;
    }
    if (action === 'collab.roomAttachmentGrant') {
      assert.deepEqual(payload, { projectId: '2' });
      return { url: '/api/room-attachments/2', expiresAt: Date.now() + 60000, token: 'ticket' } as T;
    }
    if (action === 'collab.room.received') return { project: team } as T;
    throw Error(action);
  };
  function find(selector: string) {
    const element = document.querySelector<HTMLElement>(selector);
    assert.ok(element, selector);
    return element;
  }
  const click = (selector: string) => act(async () => find(selector).click());
  try {
    await act(async () => root.render(createElement(Board, { view: 'board', setView() {}, onClose() {}, isOwner: true,
      relayOnline: true, request, revision: 0, deviceIds: ['pc'], onlineIds: ['pc'], labels: {} })));
    assert.match(find('.center-direct').textContent!, /运行 — · 审批 1\+/);
    assert.doesNotMatch(find('.center-direct').textContent!, /审批 6/);
    assert.equal(document.querySelectorAll('.center-list button').length, 2);
    assert.match(find('.center-stages').textContent!, /缺少凭据 · 仅补验/);
    assert.match(find('.center-details .managed-progress').textContent!, /已验收并汇总.*1\/1/);
    assert.match(find('.managed-checklist').textContent!, /Regression test/);
    assert.match(find('.managed-handover').textContent!, /Cluster.*Workstation/);
    await click('.project-memory-suggestion button');
    assert.equal(find('.project-memory-suggestion textarea').textContent, 'Done');
    assert.match(find('.project-memory-suggestion .collab-help').textContent!, /Two/);
    assert.ok(!requests.includes('collab.saveMemory'));
    await act(async () => { find('.project-memory-suggestion form').dispatchEvent(new window.Event('submit',{bubbles:true})); });
    assert.equal(requests.filter(action => action === 'collab.saveMemory').length, 1);
    await click('.center-counts button:nth-child(2)');
    assert.match(find('.center-details').textContent!, /Device access/);
    await click('.work-center > header button:nth-child(2)');
    assert.equal(address.searchParams.get('center'), 'deliveries');
    assert.equal(document.querySelectorAll('.center-list button').length, 2);
    await click('.center-counts button:nth-child(2)');
    assert.equal(document.querySelectorAll('.center-list button').length, 1);
    assert.equal(access.length, 0);
    await click('.center-delivery .room-attachment-item button');
    assert.deepEqual(access, ['/api/room-attachments/2/file']);
    assert.equal(find('.center-delivery .room-attachment-item pre').textContent, 'test');
    await click('.center-patch button');
    assert.match(find('.center-patch pre').textContent!, /diff --git/);
    await click('.center-tools .collab-primary');
    assert.equal(document.querySelector('.work-center'), null);
    assert.equal(address.searchParams.has('center'), false);
    assert.equal(address.searchParams.get('project'), '2');
    assert.equal(address.searchParams.get('workspace'), 'space');
    assert.match(find('.room-thread').textContent!, /Upgrade flow/);
    assert.match(find('.room-thread .managed-delivery').textContent!, /report.txt/);
    assert.equal(document.querySelectorAll('.room-thread .room-attachment-item').length, 1, 'do not repeat the accepted file in the worker bubble');
    const downloads: { name: string; blob: Blob }[] = [];
    window.HTMLAnchorElement.prototype.click = function () {
      const blob = resolveObjectURL(this.href);
      assert.ok(blob);
      downloads.push({ name: this.download, blob });
    };
    assert.equal(access.length, 1, 'showing the thread never prefetches a file');
    await click('.managed-delivery .room-attachment-item button:last-of-type');
    assert.deepEqual(access, ['/api/room-attachments/2/file', '/api/room-attachments/2/file']);
    assert.equal(downloads[0].name, 'report.txt');
    assert.equal(await downloads[0].blob.text(), 'test');
    await click('.managed-delivery .managed-patch button');
    assert.equal(downloads[1].name, 'task.patch');
    assert.match(await downloads[1].blob.text(), /diff --git/);
    await click('.managed-delivery .managed-export');
    const report = await downloads[2].blob.text();
    assert.match(report, /node --test · exit 0/);
    assert.match(report, /Regression test/);
    assert.doesNotMatch(report, /Earlier failed|Missing record/);
    assert.ok(!requests.some(action => action === 'collab.room.send'));

    const mutations: [string, Record<string, unknown>][] = [];
    const memory = { id: 'memo', text: 'JDK 21', kind: 'fact' as const, author: 'owner', updatedAt: 5 };
    const project = { ...team, failoverRoutes: ['pc', 'agy'], memory: [memory] };
    const policy = { project, busy: false, canManage: true, commit: async (action: string, payload: Record<string, unknown>) => {
      mutations.push([action, payload]);
      return project;
    }};
    await act(async () => root.render(createElement(ProjectMemory, policy)));
    await click('.project-memory article button');
    assert.match(find('.project-memory textarea').textContent!, /JDK 21/);
    await act(async () => { find('.project-memory form').dispatchEvent(new window.Event('submit', { bubbles: true })); });
    assert.deepEqual(mutations.pop(), ['collab.saveMemory', { projectId: '2', id: 'memo', kind: 'fact', text: 'JDK 21', expectedAt: 5 }]);
    await click('.project-memory article button:last-child');
    assert.equal(mutations.length, 0);
    await click('.project-memory article button');
    assert.deepEqual(mutations.pop(), ['collab.deleteMemory', { projectId: '2', id: 'memo', expectedAt: 5 }]);
    await act(async () => root.render(createElement(ProjectMemory, { ...policy, canManage: false })));
    assert.equal(document.querySelector('.project-memory button'), null);
    const agents = [{ id: 'pc', runtime: 'codex' }, { id: 'agy', runtime: 'antigravity' },
      { id: 'api:codex', runtime: 'codex' }].map(item => ({ ...item, name: item.id, availability: 'online' }));
    await act(async () => root.render(createElement(ProjectFailover, { ...policy, agents, name: id => id })));
    assert.doesNotMatch(find('.project-failover').textContent!, /api:codex/);
    await click('.project-failover > .collab-channel-actions:nth-of-type(2) button');
    await click('.project-failover .collab-primary');
    assert.deepEqual(mutations.pop(), ['collab.setFailover', { projectId: '2', routes: ['agy','pc'] }]);
  } finally { await act(async () => root.unmount()); }
});

test('proposed manual plans are actionable before any tasks exist and merge into confirmed runs', async () => {
  const { workEntries } = await import('../web/src/work-center.js');
  const project: CollabProject = { name: 'Test', id: 'p', context: '', createdAt: 1, members: [], tasks: [],
    publications: [{id: 'pub', authorId: 'owner', authorName: 'Owner', goal: 'test', constraints: '', acceptance: 'pass',
      status: 'proposed', manual: true, revision: 1, createdAt: 2, workspaceId: 'space'}] };
  const waiting = workEntries([project], 'tasks');
  assert.deepEqual(waiting.map(row => [row.state, row.run?.id]), [['attention', 'pub']]);
  assert.equal(waiting[0].tasks.length, 0);
  assert.equal(workEntries([project], 'deliveries').length, 0);
  project.publications![0].status = 'executing';
  project.tasks.push({id: 'worker', title: 'go', createdAt: 4, updatedAt: 4, fileIds: [], targetDeviceId: 'pc',
    deviceId: 'pc', publicationId: 'pub', instructions: '', status: 'running', result: ''});
  assert.deepEqual(workEntries([project], 'tasks').map(row => [row.key, row.state]), [[waiting[0].key, 'running']]);
  project.publications![0].archivedAt = 5;
  assert.equal(workEntries([project], 'tasks').length, 0);
});

test('rework keeps accepted reports but excludes replaced files, checks and patches from the current delivery', async () => {
  const { workEntries } = await import('../web/src/work-center.js');
  const base: CollabTask = { id: 'old', title: 'build', targetDeviceId: 'pc', deviceId: 'pc', instructions: '', result: '',
    status: 'completed', roomMessageId: 'post', roomManaged: {phase: 'work',attempt: 1}, createdAt: 1, updatedAt: 1, fileIds: [] };
  const file = { id: 'old-file', projectId: 'p', createdAt: 1, size: 3, name: 'sample.apk', sha256: 'a'.repeat(64) };
  const project: CollabProject = {id: 'p', name: 'Test', context: '', createdAt: 1, members: [], tasks: [
    { ...base, artifactIssue: 'upload_failed', worktreePatchHash: 'old', publicationArtifacts: [file],
      publicationTests: [{command: 'npm test', exitCode: 1}] },
    { ...base, id: 'retained', publicationTests: [{command: 'npm run check', exitCode: 0}] },
    { ...base, id: 'replacement', roomManaged: {phase: 'work',attempt: 2,priorWorkId: 'old'},
      worktreePatchHash: 'latest', publicationTests: [{command: 'npm test', exitCode: 0}],
      publicationArtifacts: [{...file,id:'latest-file'}] },
    { ...base, id: 'summary', roomManaged: {phase: 'summary',attempt: 2,verdict: 'passed',retainedWorkIds: ['retained']} },
  ] };
  const [entry] = workEntries([project], 'deliveries');
  assert.deepEqual([entry.files,entry.checks,entry.patches,entry.state], [1,2,1,'completed']);
  assert.deepEqual(entry.current.map(task => task.id), ['retained', 'replacement', 'summary']);
  assert.deepEqual(entry.replaced.map(task => task.id), ['old']);
});

test('the managed card tracks the active phase, skips superseded receipts and never treats heartbeats as progress', async t => {
  const { RoomThreadReceipt } = await import('../web/src/room-reply-progress.js');
  const { renderToStaticMarkup } = await import('react-dom/server');
  const { workEntries } = await import('../web/src/work-center.js');
  const start = Date.UTC(2026, 11, 15);
  t.mock.timers.enable({ apis: ['Date'], now: start + 32_000 });
  const base: CollabTask = { id: 'draft', title: 'work', roomMessageId: 'post', roomCourtRun: 2, instructions: '', fileIds: [],
    status: 'completed', targetDeviceId: 'node', deviceId: 'node', createdAt: start, updatedAt: start + 1_000, result: 'OK' };
  const office = { phase: 'office', attempt: 1 } as const;
  const worker = { phase: 'work', attempt: 1 } as const;
  const active: CollabTask = { ...base, id: 'fix', roomAgentName: '工部', status: 'running', updatedAt: start + 31_000,
    roomManaged: { ...worker, attempt: 2, priorWorkId: 'old',
      activity: { stage: 'build', progressAt: start + 7_000, heartbeatAt: start + 31_000, sequence: 1 } } };
  const tasks: CollabTask[] = [
    { ...base, id: 'prior', roomCourtRun: 1, roomManaged: { phase: 'summary', attempt: 1, verdict: 'passed' }, createdAt: start - 50_000 },
    { ...base, roomCourtStage: 'draft', roomManaged: office },
    { ...base, id: 'review', roomCourtStage: 'review', roomManaged: office },
    { ...base, id: 'dispatch', roomCourtStage: 'dispatch', roomManaged: office },
    { ...base, id: 'old', roomManaged: worker },
    { ...base, id: 'kept', roomManaged: worker },
    { ...base, id: 'queued', status: 'queued', roomManaged: { ...worker, attempt: 2, queueIssue: 'capacity' } },
    active,
    { ...base, id: 'accept', roomManaged: { phase: 'acceptance', attempt: 2, retainedWorkIds: ['kept'] }, status: 'queued' },
    { ...base, id: 'summary', roomManaged: { phase: 'summary', attempt: 2, retainedWorkIds: ['kept'] }, status: 'queued' },
  ];
  function card() {
    const html = renderToStaticMarkup(createElement(RoomThreadReceipt, { targets: [], replies: tasks }));
    return parseHTML('<html><body>' + html + '</body></html>').document.body;
  }
  const project: CollabProject = { id: 'p', name: 'Team', members: [], createdAt: 1, tasks, context: '' };
  const [entry] = workEntries([project], 'tasks');
  assert.equal(entry.focus?.id, 'fix');
  const live = card();
  assert.match(live.textContent!, /工部.*正在编译/);
  assert.match(live.textContent!, /执行回报 1\/3.*待回报 2.*沿用 1 份回执/);
  assert.equal(live.querySelector('[aria-current="step"]')?.textContent, '执行');
  assert.equal(live.querySelectorAll('[data-step-state="done"]').length, 3);
  assert.equal(live.querySelector('.managed-elapsed')?.textContent, '已用时 00:32');
  assert.equal(live.querySelector('.managed-last time')?.getAttribute('dateTime'), new Date(start + 7_000).toISOString());
  active.roomManaged!.reconnectingAt = start + 30_000;
  assert.match(card().textContent!, /工部.*等待自动恢复/);
  delete active.roomManaged!.reconnectingAt;
  active.approval = { id: 'secret', summary: 'cmd', decision: null };
  assert.match(card().textContent!, /工部.*等待审批/);
  assert.doesNotMatch(card().textContent!, /secret|cmd/);
  delete active.approval;
  for (const task of tasks) task.status = 'completed';
  tasks.at(-1)!.updatedAt = start + 20_000;
  tasks.at(-1)!.roomManaged!.verdict = 'blocked';
  tasks.at(-1)!.roomManaged!.reason = '缺少测试记录';
  active.updatedAt = start + 17_000;
  assert.match(card().textContent!, /托管受阻.*缺少测试记录/);
  assert.equal(card().querySelector('.managed-elapsed')?.textContent, '用时 00:20');
  assert.equal(card().querySelector('.managed-delivery'), null);
  tasks.at(-1)!.roomManaged!.verdict = 'passed';
  tasks.at(-1)!.roomManaged!.systemSummaryCause = 'collab_room_no_final_reply';
  assert.match(card().textContent!, /已验收 · 系统汇总/);
  assert.doesNotMatch(card().textContent!, /collab_room_no_final_reply/);
  const [delivered] = workEntries([project], 'tasks');
  assert.equal(delivered.managed?.accepted, true);
  assert.deepEqual(delivered.managed?.workers.map(worker => worker.id), ['kept', 'queued', 'fix']);
  tasks.push({ ...base, id: 'resumed', roomCourtRun: 3, roomCourtStage: 'draft', roomManaged: office, status: 'running' });
  assert.match(card().textContent!, /正在拟案/);
  assert.doesNotMatch(card().textContent!, /已验收|系统汇总|执行回报/);
  assert.equal(workEntries([project], 'tasks')[0].managed?.accepted, false);
});

test('download resumes a short authenticated response, verifies SHA-256, and handles legacy servers without mixing versions', async () => {
  const { readAttachment } = await import('../web/src/room-attachments.js');
  const signal = new AbortController().signal;
  const file = { id: 'apk', projectId: 'team', createdAt: 1, name: 'app.apk', size: 4,
    sha256: createHash('sha256').update('test').digest('hex') };
  const progress = { chunks: [] as Blob[], size: 0 };
  const read = (response: Response, offset?: number) => readAttachment(async (url, options) => {
    assert.equal(url, '/apk');
    assert.equal(new Headers(options?.headers).get('Range'), offset ? 'bytes=' + offset + '-' : null);
    assert.equal(new Headers(options?.headers).get('If-Range'), offset ? '"' + file.sha256 + '"' : null);
    return response;
  }, file, progress, signal, () => {});
  await assert.rejects(read(new Response('te')), /unavailable/);
  assert.equal(progress.size, 2);
  const partial = (text: string, range = 'bytes 2-3/4') => new Response(text, { status: 206, headers: { 'Content-Range': range } });
  const apk = await read(partial('st'), 2);
  assert.equal(await apk.text(), 'test');
  assert.equal(apk.type, 'application/vnd.android.package-archive');
  assert.equal(progress.size, 0);
  await assert.rejects(read(new Response('te')), /unavailable/);
  await assert.rejects(read(partial('st', 'bytes 1-2/4'), 2), /integrity/);
  assert.equal(progress.size, 0);
  await assert.rejects(read(new Response('te')), /unavailable/);
  await assert.rejects(read(partial('xx'), 2), /integrity/);
  assert.equal(progress.size, 0);
  await assert.rejects(read(new Response('te')), /unavailable/);
  assert.equal(await (await read(new Response('test'), 2)).text(), 'test');
});
