import assert from 'node:assert/strict';
import { register } from 'node:module';
import test from 'node:test';
import { parseHTML } from 'linkedom';
import { act, createElement } from 'react';
import type { CollabProject } from '../src/shared/collaboration.js';

test('create coordinator and Three Departments rooms from the workbench, bind bot routes and follow the conversation', async t => {
  register('data:text/javascript,' + encodeURIComponent(`export function load(url, context, next) {
    return url.endsWith('.css') ? { format: 'module', source: '', shortCircuit: true } : next(url, context);
  }`), import.meta.url);
  const { window, document } = parseHTML('<html><body><main></main></body></html>');
  Object.assign(window.HTMLElement.prototype, {
    showModal() { this.setAttribute('open', ''); },
    close() { this.removeAttribute('open'); },
  });
  Object.defineProperty(document, 'oninput', { value: null, configurable: true });
  const address = new URL('https://team.test/workspace');
  const globals = { window, document, location: address, IS_REACT_ACT_ENVIRONMENT: true,
    requestAnimationFrame: (cb: FrameRequestCallback) => cb(0),
    history: { replaceState(_state: unknown, _title: string, url: URL) { address.href = url.href; } } };
  for (const [key, value] of Object.entries(globals)) {
    const old = Object.getOwnPropertyDescriptor(globalThis, key);
    Object.defineProperty(globalThis, key, { value, configurable: true });
    t.after(() => old ? Object.defineProperty(globalThis, key, old) : Reflect.deleteProperty(globalThis, key));
  }
  const { createRoot } = await import('react-dom/client');
  const { default: Board } = await import('../web/src/collaboration-board.js');
  const root = createRoot(document.querySelector('main')!);
  const source: CollabProject = { id: 'source', name: 'Existing', context: '', createdAt: 1,
    members: [{ deviceId: 'pc', enabled: true, workspace: 'D:/dev' }], tasks: [] };
  const team: CollabProject = { ...source, id: 'team', name: '总指挥聊天室', roomResponderIds: ['lead'],
    coordinatorRoom: { leadBotId: 'lead', workerBotIds: ['worker', 'second'] },
    bots: [{ id: 'lead', routeId: 'pc', name: '总指挥', instructions: '' },
      { id: 'worker', routeId: 'pc', name: '执行 Bot 1', instructions: '' },
      { id: 'second', routeId: 'api:test', name: '执行 Bot 2', instructions: '' }],
    members: [...source.members, { deviceId: 'api:test', enabled: true, workspace: '' }] };
  const projects = [source];
  const catalog = ['pc', 'api:test', 'unbound', 'offline'].map(id => ({ id, name: id, aliases: [], runtime: 'test', online: id !== 'offline', publicationRead: true }));
  const writes: { action: string; payload: Record<string, unknown> }[] = [];
  let supported = true;
  let courtSupported = false;
  let createdTeam = team;
  let canManage = false;
  let canContinueCourt = false;
  const request = async <T,>(action: string, payload: Record<string, unknown>) => {
    if (action === 'collab.list') return { projects, coordinatorRoomTemplate: supported, threeProvincesRoomTemplate: courtSupported,
      agentHealth: [{ id: 'api:test', state: 'login', failures: 1, probe: true }],
      replyOptions: { failed: 'ready' },
      canManageChannels: canManage, canContinueCourt, agentCatalog: catalog, viewerId: 'user' } as T;
    if (action === 'collab.files.list') return { files: [] } as T;
    if (action === 'agent.probe') {
      assert.deepEqual(payload, { id: 'api:test' });
      return { id: 'api:test', state: 'healthy', checkedAt: 100, failures: 0 } as T;
    }
    writes.push({ action, payload });
    if (action === 'collab.createProject' && writes.length === 1) throw Error('request_timeout');
    if (action === 'collab.createProject') {
      if (!projects.some(project => project.id === createdTeam.id)) projects.push(createdTeam);
      return { project: createdTeam } as T;
    }
    if (action === 'collab.room.send' && payload.projectId === 'court') throw Error('collab_court_offices_unavailable');
    if (action === 'collab.room.continueCourt') {
      const prior = createdTeam.tasks.find(task => task.id === payload.expectedDispatchId)!;
      createdTeam.tasks = [...createdTeam.tasks, { ...prior, id: 'resumed-draft', roomCourtStage: 'draft', roomCourtRun: 2,
        status: 'queued', roomSummaryTaskIds: undefined, result: '' }];
      return { project: createdTeam } as T;
    }
    if (action === 'collab.setManagedPolicy') {
      createdTeam.managedPolicy = payload.policy as typeof createdTeam.managedPolicy;
      return { project: createdTeam } as T;
    }
    if (action === 'collab.configureCoordinator') {
      if (payload.projectId === 'court') {
        createdTeam.coordinatorRoom = { ...createdTeam.coordinatorRoom!, managed: payload.managed === true,
          managedWorkspace: payload.managedWorkspace as string | undefined };
        return { project: createdTeam } as T;
      }
      team.coordinatorId = payload.coordinatorId as string || undefined;
      team.roomResponderIds = [team.coordinatorId ?? 'lead'];
    }
    return { project: team } as T;
  };
  let renderKey = 0;
  const open = (owner: boolean) => act(async () => root.render(createElement(Board, { key: ++renderKey,
    view: 'board', setView() {}, onClose() {}, isOwner: owner, relayOnline: true, request, revision: 0, deviceIds: ['pc'], onlineIds: ['pc'], labels: {} })));
  const element = <E extends Element>(selector: string) => {
    const el = document.querySelector<E>(selector);
    assert.ok(el, selector);
    return el;
  };
  const click = (selector: string) => act(async () => element<HTMLElement>(selector).click());
  const choose = (name: string, value: string) => act(async () => {
    const selector = 'select[name="' + name + '"]';
    // linkedom only clears the previous selection within the same optgroup.
    for (const previous of document.querySelectorAll<HTMLOptionElement>(selector + ' option[selected]')) previous.selected = false;
    element<HTMLOptionElement>(selector + ' option[value="' + value + '"]').selected = true;
    element(selector).dispatchEvent(new window.Event('change', { bubbles: true }));
  });
  const submit = (selector: string) => act(async () => {
    element(selector).dispatchEvent(new window.Event('submit', { bubbles: true, cancelable: true }));
  });
  try {
    for (const [owner, capability] of [[false, true], [true, false]]) {
      supported = capability;
      await open(owner);
      await click('.workspace-project-add');
      assert.ok(document.querySelector('.project-create-form'));
      assert.equal(document.querySelector('[name=roomTemplate]'), null);
    }
    supported = true;
    await open(true);
    await click('.workspace-project-add');
    await choose('roomTemplate', 'coordinator');
    assert.equal(document.querySelector('[value=three-provinces]'), null);
    assert.equal(element<HTMLSelectElement>('[name=coordinatorRouteId]').value, 'pc');
    assert.equal(document.querySelector('[value=offline]'), null);
    assert.equal(element<HTMLButtonElement>('.project-create-form .collab-primary').disabled, false);
    await choose('coordinatorRouteId', 'unbound');
    assert.ok(document.querySelector('[name=workspace-unbound]'));
    assert.equal(element<HTMLButtonElement>('.project-create-form .collab-primary').disabled, true);
    await choose('coordinatorRouteId', 'pc');
    await click('.project-create-form details > button');
    await choose('worker-1', 'api:test');
    await submit('.project-create-form');
    assert.match(element('.collab-error').textContent!, /request_timeout/);
    await submit('.project-create-form');
    const createId = writes[0].payload.createId;
    assert.match(String(createId), /^[a-f0-9-]{36}$/);
    assert.deepEqual(writes[1], writes[0]);
    assert.deepEqual(writes[0], { action: 'collab.createProject', payload: { name: '总指挥聊天室', context: '', createId, roomTemplate: 'coordinator',
      coordinatorRouteId: 'pc', workerRouteIds: ['pc', 'api:test'], sourceProjectId: 'source' } });
    assert.equal(address.searchParams.get('section'), 'room');
    assert.equal(address.searchParams.get('project'), 'team');
    assert.equal(element('.room-heading h3').textContent, '总指挥聊天室');
    assert.match(element('.room-empty').textContent!, /把第一项任务交给总指挥/);
    assert.equal(element('.room-auto-names').textContent, '总指挥');
    assert.match(element('.room-api-notice').textContent!, /分工时可能向模型 API/);
    const input = element<HTMLTextAreaElement>('.room-mention-field textarea');
    const goal = '整理发布清单';
    const descriptor = Object.getOwnPropertyDescriptor(window.HTMLTextAreaElement.prototype, 'value')!;
    descriptor.set!.call(input, goal);
    await act(async () => { input.dispatchEvent(new window.Event('input', { bubbles: true })); });
    await submit('form.room-composer');
    assert.equal(writes[2]?.action, 'collab.room.send');
    assert.equal(writes[2]?.payload.projectId, 'team');
    assert.equal(writes[2]?.payload.text, goal);
    assert.deepEqual(writes[2]?.payload.targetDeviceIds, []);
    catalog.find(route => route.id === 'api:test')!.runtime = 'botark-dot';
    await open(true);
    assert.equal(element('.room-heading h3').textContent, '总指挥聊天室');
    assert.equal(document.querySelector('.room-api-notice'), null);
    async function settings() {
      const button = [...document.querySelectorAll('button')].find(node => node.getAttribute('aria-label') === '项目设置');
      assert.ok(button);
      await act(async () => button.click());
      return element<HTMLSelectElement>('dialog[open] select[name=projectCoordinatorId]');
    }
    assert.equal((await settings()).disabled, true);
    canManage = true;
    address.searchParams.set('section', 'settings');
    await open(true);
    const picker = () => element<HTMLSelectElement>('dialog[open] select[name=projectCoordinatorId]');
    assert.equal(document.querySelector('[name=managed]'), null);
    assert.deepEqual([...picker().querySelectorAll('optgroup')].map(group => group.label || group.getAttribute('label')), ['项目 Bot', 'Agent']);
    assert.deepEqual([...picker().querySelectorAll('option')].map(option => option.value), ['', 'lead', 'worker', 'second', 'pc', 'api:test']);
    for (const id of ['worker', 'pc', '']) {
      await choose('projectCoordinatorId', id);
      assert.deepEqual(writes.at(-1), { action: 'collab.configureCoordinator', payload: { projectId: 'team', coordinatorId: id || null } });
      await open(true);
      assert.equal(picker().value, id);
    }
    team.bots = [];
    await open(true);
    const emptyGroup = element('select[name=projectCoordinatorId] optgroup[label="项目 Bot"]');
    assert.match(emptyGroup.querySelector('option[disabled]')?.textContent ?? '', /还没有 Bot/);
    const createBot = element<HTMLButtonElement>('section:has(>h3>label[for=project-coordinator]) button');
    await import('../web/src/project-bot-dialog.js');
    await act(async () => createBot.click());
    assert.ok(document.querySelector('dialog.project-bot-dialog[open]'));
    assert.ok(document.querySelector('dialog.workspace-tool-drawer[open]'));

    // A relay can advertise the two templates independently. Only owners can instantiate either.
    supported = false;
    courtSupported = true;
    address.search = '?project=source';
    await open(false);
    await click('.workspace-project-add');
    assert.equal(document.querySelector('[name=roomTemplate]'), null);
    const { threeProvincesRoles } = await import('../src/shared/three-provinces.js');
    const [lead, ...workers] = threeProvincesRoles;
    createdTeam = { ...source, id: 'court', name: '三省六部', coordinatorId: lead.id, roomResponderIds: [lead.id],
      coordinatorRoom: { template: 'three-provinces', leadBotId: lead.id, workerBotIds: workers.map(worker => worker.id),
        draftBotId: workers[0].id, reviewBotId: workers[1].id },
      bots: threeProvincesRoles.map(role => ({ id: role.id, name: role.name, instructions: role.instructions, routeId: 'pc' })) };
    for (const override of [false, true]) {
      address.search = '?project=source';
      await open(true);
      await click('.workspace-project-add');
      assert.equal(document.querySelector('[value=coordinator]'), null);
      await choose('roomTemplate', 'three-provinces');
      assert.equal(element<HTMLInputElement>('[name=name]').placeholder, '三省六部');
      assert.equal(element('[name=coordinatorRouteId]').parentElement!.firstChild!.textContent!.trim(), '尚书省（总指挥、派工与汇总）使用的 Agent');
      assert.equal(element<HTMLButtonElement>('.project-create-form .collab-primary').disabled, false);
      const workerPickers = [...document.querySelectorAll<HTMLSelectElement>('select[name^="worker-"]')];
      assert.equal(workerPickers.length, 8);
      assert.deepEqual(workerPickers.map(el => el.parentElement!.firstChild!.textContent!.trim()), workers.map(role => role.name));
      assert.equal(document.querySelector('.project-worker-choice button'), null);
      assert.equal(document.querySelector('.project-create-form details > button'), null);
      if (override) {
        await choose('worker-4', 'unbound');
        assert.ok(document.querySelector('[name=workspace-unbound]'));
        assert.equal(element<HTMLButtonElement>('.project-create-form .collab-primary').disabled, true);
        await choose('worker-4', 'api:test');
      }
      await submit('.project-create-form');
      const expectedRoutes = workers.map((_, index) => override && index === 4 ? 'api:test' : 'pc');
      assert.deepEqual(writes.at(-1), { action: 'collab.createProject', payload: { createId: writes.at(-1)!.payload.createId,
        name: '三省六部', context: '', roomTemplate: 'three-provinces', coordinatorRouteId: 'pc', workerRouteIds: expectedRoutes, sourceProjectId: 'source' } });
      assert.equal(address.searchParams.get('section'), 'room');
      assert.equal(element('.room-heading h3').textContent, '三省六部');
      assert.match(element('.room-empty').textContent!, /中书省起草，门下省复核/);
    }
    const courtInput = element<HTMLTextAreaElement>('.room-mention-field textarea');
    descriptor.set!.call(courtInput, goal);
    await act(async () => { courtInput.dispatchEvent(new window.Event('input', { bubbles: true })); });
    await submit('form.room-composer');
    assert.match(element('.collab-error').textContent!, /中书省、门下省.*通道在线/);
    assert.equal(courtInput.value, goal);

    createdTeam.roomMessages = [{ id: 'post', authorId: 'user', authorName: 'Owner', text: goal, targetDeviceIds: [lead.id], createdAt: 1 }];
    const task = { title: goal, instructions: '', roomMessageId: 'post', targetDeviceId: 'pc', deviceId: null, fileIds: [],
      status: 'queued' as const, result: '', createdAt: 1, updatedAt: 1 };
    createdTeam.tasks = [
      { ...task, id: 'draft', roomCourtStage: 'draft', roomBotId: workers[0].id, roomAgentName: '中书省' },
      { ...task, id: 'review', roomCourtStage: 'review', roomBotId: workers[1].id, roomSummaryTaskIds: ['draft'] },
      { ...task, id: 'dispatch', roomCourtStage: 'dispatch', roomBotId: lead.id, roomSummaryTaskIds: ['draft', 'review'] },
    ];
    await open(true);
    assert.deepEqual([...document.querySelectorAll('.room-role')].map(el => el.textContent), ['起草', '复核', '调度']);
    assert.equal(element('.room-response .room-byline strong').textContent, '中书省（拟案与任务拆解）');
    assert.equal(createdTeam.tasks[0].roomAgentName, '中书省');
    assert.match(element('.room-history').textContent!, /等待中书省草案/);
    assert.match(element('.room-history').textContent!, /等待门下省审议/);

    createdTeam.tasks[1].roomDispatchIssue = 'collab_room_revision_unavailable';
    await open(true);
    assert.match(element('.room-history').textContent!, /自动修订未启动，原执行节点当前不可用/);
    delete createdTeam.tasks[1].roomDispatchIssue;
    createdTeam.tasks.push(
      { ...task, id: 'revision', roomCourtStage: 'draft', roomCourtRevision: true, roomBotId: workers[0].id },
      { ...task, id: 're-review', roomCourtStage: 'review', roomCourtRevision: true, roomBotId: workers[1].id, roomSummaryTaskIds: ['revision'] },
    );
    await open(true);
    assert.equal(document.querySelectorAll('.room-thread').length, 1);
    assert.deepEqual([...document.querySelectorAll('.room-role')].map(el => el.textContent), ['起草', '复核', '调度', '修订', '复审']);
    assert.match(element('.room-history').textContent!, /等待中书省修订稿/);

    canContinueCourt = true;
    await open(true);
    assert.equal(document.querySelector('.room-court-continue'), null);
    createdTeam.tasks.forEach(task => { task.status = 'completed'; });
    canContinueCourt = false;
    await open(false);
    assert.equal(document.querySelector('.room-court-continue'), null);

    canContinueCourt = true;
    await open(true);
    assert.equal(element('.room-court-continue button').textContent, '继续原帖');
    await click('.room-court-continue button');
    const checkbox = element<HTMLInputElement>('.room-court-continue input[type="checkbox"]');
    assert.equal(Boolean(checkbox.checked), false);
    checkbox.checked = true;
    element<HTMLTextAreaElement>('.room-court-continue textarea').value = '  继续处理示例项目的单元测试  ';
    await submit('.room-court-continue form');
    assert.deepEqual(writes.at(-1), { action: 'collab.room.continueCourt', payload: {
      projectId: 'court', messageId: 'post', expectedDispatchId: 'dispatch',
      note: '继续处理示例项目的单元测试', androidDiagnostics: true,
    } });
    assert.equal(document.querySelectorAll('.room-thread').length, 1);
    assert.match(element('.room-thread .room-court-round').textContent!, /第 2 轮/);
    assert.equal(document.querySelector('.room-court-continue'), null);

    // Managed mode is opt-in, scoped to the team owner, and does not change the selected lead.
    address.search = '?project=court&section=settings';
    await open(false);
    assert.equal(document.querySelector('[name=managed]'), null);
    await open(true);
    const management = 'section[aria-label="总指挥托管模式"]';
    const toggle = async (enabled: boolean) => {
      const check = element<HTMLInputElement>('input[name=managed]');
      check.checked = enabled;
      await act(async () => check.click());
    };
    assert.match(element(management).textContent!, /已关闭/);
    assert.equal(document.querySelector('input[name=managedWorkspace]'), null);
    await toggle(true);
    const directory = element<HTMLInputElement>('input[name=managedWorkspace]');
    Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value')!.set!.call(directory, '  D:/dev/example-app  ');
    await act(async () => { directory.dispatchEvent(new window.Event('input', { bubbles: true })); });
    await click(management + ' button');
    assert.deepEqual(writes.at(-1), { action: 'collab.configureCoordinator', payload: {
      projectId: 'court', coordinatorId: lead.id, managed: true, managedWorkspace: 'D:/dev/example-app',
    } });
    assert.match(element(management).textContent!, /已开启/);
    assert.equal(element<HTMLInputElement>('.managed-limits input[name=writeTransfer]').disabled, true);
    assert.match(element(management).textContent!, /4\.0.*最多返工 2 次/s);
    const minutes = element<HTMLInputElement>('.managed-limits input[name=maxMinutes]');
    assert.equal(minutes.value, '120');
    const updateMinutes = async (text: string) => {
      Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value')!.set!.call(minutes, text);
      await act(async () => { minutes.dispatchEvent(new window.Event('input', { bubbles: true })); });
      await click('.managed-limits button');
    };
    await updateMinutes('0');
    assert.match(element('.managed-limits [role=alert]').textContent!, /5–480/);
    await updateMinutes('80');
    assert.deepEqual(writes.at(-1), { action: 'collab.setManagedPolicy', payload: {projectId: 'court',
      policy: {maxMinutes:80,maxParallel:4,maxReworks:2,maxRepeated:2,diagnostics:true,writeTransfer:false} } });
    assert.equal(element<HTMLInputElement>('.managed-limits input[name=maxMinutes]').value, '80');
    const rework = element<HTMLInputElement>('.managed-limits input[name=maxReworks]');
    Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value')!.set!.call(rework, '0');
    await act(async () => { rework.dispatchEvent(new window.Event('input', { bubbles: true })); });
    await click('.managed-limits button');
    assert.match(element(management).textContent!, /自动返工已关闭/);
    address.search = '?project=court&section=room';
    canContinueCourt = false;
    await open(false);
    assert.match(element('.room-targets-label').textContent!, /仅聊天/);
    canContinueCourt = true;
    createdTeam.tasks = createdTeam.tasks.filter(task => task.id !== 'resumed-draft');
    await open(true);
    assert.match(element('.room-targets-label').textContent!, /总指挥托管/);
    await click('.room-court-continue button');
    assert.match(element('.room-court-continue form').textContent!, /本轮由总指挥托管/);
    assert.equal(document.querySelector('.room-court-continue input[type=checkbox]'), null);
    await submit('.room-court-continue form');
    assert.deepEqual(writes.at(-1), { action: 'collab.room.continueCourt', payload: {
      projectId: 'court', messageId: 'post', expectedDispatchId: 'dispatch',
    } });
    createdTeam.tasks.at(-1)!.status = 'completed';
    const managedTask = { ...task, roomCourtRun: 2, roomParentTaskId: 'dispatch2', status: 'running' as const };
    createdTeam.tasks.push({ ...task, id: 'dispatch2', roomCourtStage: 'dispatch', roomCourtRun: 2, status: 'completed',
      roomManaged: { phase: 'office', attempt: 1, verdict: 'blocked', reason: '尚书省未返回有效分工' } });
    await open(true);
    assert.match(element('.room-thread .collab-error').textContent!, /托管受阻 · 尚书省未返回有效分工/);
    createdTeam.tasks.at(-1)!.roomManaged = { phase: 'office', attempt: 1 };
    createdTeam.tasks.push({ ...managedTask, id: 'build', roomAgentName: '工部', roomManaged: { phase: 'work', attempt: 1 } });
    await open(true);
    const receipt = () => element('.room-thread .room-thread-receipt').textContent!;
    assert.match(receipt(), /正在执行.*0\/1/);
    createdTeam.tasks.at(-1)!.roomManaged!.activity = { stage: 'build', sequence: 1,
      progressAt: 10, heartbeatAt: 13, warning: 'stalled' };
    await open(true);
    assert.match(receipt(), /长时间没有新进展.*正在编译/);
    createdTeam.tasks.at(-1)!.roomManaged!.reconnectingAt = 10;
    await open(true);
    assert.match(receipt(), /等待自动恢复/);
    assert.match(element('.room-thread').textContent!, /连接中断，等待自动恢复/);
    createdTeam.tasks.at(-1)!.status = 'completed';
    const artifact = { id: 'old', createdAt: 10, name: 'old.apk', size: 8, sha256: 'a'.repeat(64), projectId: createdTeam.id };
    createdTeam.tasks.at(-1)!.publicationArtifacts = [artifact];
    createdTeam.tasks.at(-1)!.result = 'Task finished without a final message.';
    await open(true);
    assert.match(receipt(), /执行回报 0\/1.*未完成 1/);
    createdTeam.tasks.at(-1)!.result = '已完成构建';
    createdTeam.tasks.push({ ...managedTask, id: 'verify', roomManaged: { phase: 'acceptance', attempt: 1 },
      roomSummaryTaskIds: ['build'], instructions: 'internal-check-prompt' });
    await open(true);
    assert.match(receipt(), /正在自动验收.*1\/1/);
    assert.equal([...document.querySelectorAll('.room-role')].at(-1)?.textContent, '自动验收');
    assert.doesNotMatch(element('.room-thread').textContent!, /internal-check-prompt/);
    assert.doesNotMatch(element('.room-thread').textContent!, /等待自动恢复/);
    createdTeam.tasks.at(-1)!.status = 'completed';
    createdTeam.tasks.at(-1)!.result = '验收通过\n声称已完成';
    createdTeam.tasks.at(-1)!.roomManaged = { phase: 'acceptance', attempt: 1, verdict: 'rework', reason: '缺少安装记录' };
    createdTeam.tasks.push({ ...managedTask, id: 'redo', roomManaged: { phase: 'work', attempt: 2 } });
    await open(true);
    assert.match(receipt(), /正在返工/);
    assert.match(element('.room-thread').textContent!, /退回返工 · 缺少安装记录/);
    assert.doesNotMatch(element('.room-thread').textContent!, /声称已完成/);
    createdTeam.tasks.at(-1)!.status = 'completed';
    createdTeam.tasks.at(-1)!.result = '复测完成';
    createdTeam.tasks.at(-1)!.publicationArtifacts = [{ ...artifact, id: 'new', name: 'latest.apk' }];
    createdTeam.tasks.push({ ...managedTask, id: 'recheck', status: 'completed',
      roomManaged: { phase: 'acceptance', attempt: 2, verdict: 'blocked', reason: '设备离线' } });
    await open(true);
    assert.match(element('.room-thread .collab-error').textContent!, /托管受阻 · 设备离线/);
    assert.doesNotMatch(receipt(), /已验收并汇总/);
    assert.equal(document.querySelector('.managed-delivery'), null);
    createdTeam.tasks.at(-1)!.roomManaged = { phase: 'acceptance', attempt: 2, verdict: 'passed' };
    createdTeam.tasks.push({ ...task, roomCourtRun: 2, roomReturnForTaskId: 'dispatch2', roomSummaryTaskIds: ['redo', 'recheck'],
      id: 'summary', status: 'completed', roomManaged: { phase: 'summary', attempt: 2, verdict: 'passed' }, result: '新版已完成' });
    await open(true);
    assert.equal(document.querySelectorAll('.room-thread').length, 1);
    assert.match(receipt(), /已验收并汇总/);
    assert.match(element('.room-thread').textContent!, /新版已完成/);
    assert.match(element('.managed-delivery').textContent!, /latest\.apk/);
    assert.doesNotMatch(element('.managed-delivery').textContent!, /old\.apk/);
    assert.match(element('.managed-previous').textContent!, /old\.apk/);
    assert.equal(element('.managed-previous').hasAttribute('open'), false);
    assert.equal(document.querySelectorAll('.room-thread .room-attachment-item').length, 2);
    const jump = element<HTMLElement>('.managed-progress');
    let reachedCard = false;
    jump.scrollIntoView = () => { reachedCard = true; };
    await click('.managed-jump');
    assert.equal(reachedCard, true);
    createdTeam.tasks.at(-1)!.roomManaged!.systemSummaryCause = 'collab_room_no_final_reply';
    await open(true);
    assert.match(receipt(), /已验收 · 系统汇总/);
    assert.equal([...document.querySelectorAll('.room-thread .room-response .room-byline strong')].at(-1)?.textContent, '系统');
    assert.doesNotMatch(element('.room-thread').textContent!, /collab_room_no_final_reply/);
    address.search = '?project=court&section=settings';
    await open(true);
    await toggle(false);
    await click(management + ' button');
    assert.deepEqual(writes.at(-1), { action: 'collab.configureCoordinator', payload: {
      projectId: 'court', coordinatorId: lead.id, managed: false,
    } });
    assert.match(element(management).textContent!, /已关闭/);
    const research = { ...source, members: team.members, roomMessages: [{ id: 'question', text: 'test',
      createdAt: 1, authorId: 'user', authorName: 'User', targetDeviceIds: ['pc', 'api:test'] }],
      tasks: [{ ...task, roomMessageId: 'question', id: 'ok', status: 'completed', result: 'Keep' },
        { ...task, roomMessageId: 'question', id: 'failed', targetDeviceId: 'api:test',
          status: 'failed', result: 'agent_login_required', updatedAt: 33 }] } as CollabProject;
    projects[0] = research;
    address.search = '?project=source&section=room';
    await open(true);
    assert.equal(document.querySelectorAll('.room-retry').length, 1);
    assert.equal(document.querySelectorAll('[data-phase="attention"]').length, 1);
    await click('.room-retry button');
    assert.equal(writes.at(-1)?.action, 'collab.room.retry');
    assert.deepEqual(writes.at(-1)?.payload, { projectId: 'source', messageId: 'question', taskId: 'failed', expectedAt: 33 });
    await click('[aria-label="Agent 健康中心"]');
    assert.ok(document.querySelector('.agent-health-sheet[open]'));
    assert.match(element('.agent-health-sheet [data-state="login"]').textContent!, /需要重新登录/);
    await click('.agent-health-sheet li[data-state="login"] button');
    assert.equal(document.querySelectorAll('.agent-health-sheet li[data-state="healthy"]').length, 1);
    assert.equal(writes.at(-1)?.action, 'collab.room.retry');
  } finally { await act(async () => root.unmount()); }
});
