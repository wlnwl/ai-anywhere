import assert from 'node:assert/strict';
import { register } from 'node:module';
import test from 'node:test';
import { parseHTML } from 'linkedom';
import { act, createElement } from 'react';
import type { CollabProject, CollabPublication, CollabTask } from '../src/shared/collaboration.js';

test('the workbench guides run actions and keeps canvas edits safe across tabs and plan revisions', async () => {
  register('data:text/javascript,' + encodeURIComponent(`export function load(url, context, next) {
    return url.endsWith('.css') ? {format:'module',source:'',shortCircuit:true} : next(url, context);
  }`), import.meta.url);
  const { window, document } = parseHTML('<html><body><div id="root"></div></body></html>');
  const globals = { window, document, IS_REACT_ACT_ENVIRONMENT: true };
  const previous = Object.keys(globals).map(key => [key, Object.getOwnPropertyDescriptor(globalThis, key)] as const);
  for (const [key, value] of Object.entries(globals)) Object.defineProperty(globalThis, key, { value, configurable: true });
  const { createRoot } = await import('react-dom/client');
  const { PublicationWorkbench } = await import('../web/src/publication-workbench.js');
  const root = createRoot(document.getElementById('root')!);
  const agents = ['Planner', 'Worker A', 'Worker B', 'Reviewer'].map((name, index) => ({
    id: String(index), name, online: true, publicationRead: true,
  }));
  const plan = { reviewerId: '3', steps: [
    { key: 'first', title: 'Scan', assigneeId: '1', permission: 'read' as const, paths: [], dependsOn: [], deliverable: 'Notes' },
    { key: 'last', title: 'Describe', assigneeId: '1', permission: 'read' as const, paths: [], dependsOn: [], deliverable: 'Summary' },
  ] };
  const run: CollabPublication = { id: 'run', goal: 'Understand the project', constraints: 'Stay within the repository',
    acceptance: 'Record concrete findings', authorId: 'owner', authorName: 'Owner', status: 'proposed', revision: 1, createdAt: 1, plan };
  let project: CollabProject = { id: 'project', name: 'Example', context: '', members: [], tasks: [], createdAt: 1, publications: [run] };
  let viewerId = 'owner';
  const saved: { action: string; payload: Record<string, unknown> }[] = [];
  const render = async () => act(async () => root.render(createElement(PublicationWorkbench, {
    project, agents, viewerId, selectedId: project.publications![0].id, busy: false, select() {},
    name: id => agents.find(agent => agent.id === id)?.name || id,
    commit: async (action, payload) => { saved.push({ action, payload }); return undefined; },
    loadPatch: async () => '',
  })));
  const button = (label: string) => [...document.querySelectorAll<HTMLButtonElement>('button')]
    .find(element => element.textContent === label);
  const click = async (element: HTMLElement | undefined) => {
    assert.ok(element);
    assert.equal(element.hasAttribute('disabled'), false);
    await act(async () => element.click());
  };
  const node = (title: string) => [...document.querySelectorAll<HTMLButtonElement>('.run-node')].find(element => element.querySelector('strong')?.textContent === title);
  const primary = () => document.querySelector<HTMLButtonElement>('.run-overview .run-next-action button');
  const openRun = async (changes: Partial<CollabPublication>, tasks: CollabTask[] = []) => {
    project = { ...project, publications: [{ ...run, id: 'another-run', ...changes }], tasks };
    await render();
  };
  try {
    await render();
    assert.equal(primary()?.textContent, '确认方案并开工');
    assert.ok(document.querySelector('.run-inspector-pane[hidden]'));
    await click(node('Describe'));
    assert.equal(document.querySelector('.run-inspector-pane[hidden]'), null);
    await click(button('收起步骤属性'));
    await click([...document.querySelectorAll<HTMLButtonElement>('.run-agent-palette button')].find(item => item.textContent?.includes('Worker B')));
    assert.equal(primary()?.textContent, '保存方案');
    assert.ok(primary()?.disabled);
    assert.ok(document.getElementById(primary()!.getAttribute('aria-describedby')!));
    assert.match(node('未命名步骤')!.textContent!, /Worker B/);
    await click(button('移除步骤'));
    await click(node('Scan'));
    await click(button('连接选中步骤'));
    await click(node('Describe'));
    const line = document.querySelector('path[aria-label="Scan → Describe"]');
    assert.ok(line);
    assert.match(document.querySelector('.run-link-details')!.textContent!, /Scan → Describe/);
    await click(button('连接选中步骤'));
    await click(node('Scan'));
    assert.match(document.querySelector('.collab-error')!.textContent!, /循环/);
    assert.equal(document.querySelectorAll('.run-graph-link').length, 1);
    await click(button('取消连接'));
    await act(async () => {
      const key = new window.Event('keydown', { bubbles: true, cancelable: true });
      Object.defineProperty(key, 'key', { value: 'Enter' });
      line.dispatchEvent(key);
    });
    await click(button('移除这条依赖'));
    assert.equal(document.querySelectorAll('.run-graph-link').length, 0);

    const graph = document.querySelector<HTMLDivElement>('.run-graph')!;
    graph.getBoundingClientRect = () => ({ left: 0, top: 0, width: 600, height: 156 } as DOMRect);
    await act(async () => {
      const drop = new window.Event('drop', { bubbles: true, cancelable: true });
      Object.defineProperties(drop, {
        clientX: { value: 30 }, clientY: { value: 20 },
        dataTransfer: { value: { types: ['application/x-aianywhere-agent'], getData: () => '2' } },
      });
      node('Scan')!.dispatchEvent(drop);
    });
    assert.match(node('Scan')!.textContent!, /Worker B/);
    project = { ...project, publications: [{ ...run, revision: 2 }] };
    await render();
    assert.ok(document.querySelector('.run-draft-conflict'));
    assert.match(node('Scan')!.textContent!, /Worker B/);
    assert.equal(button('保存方案')!.hasAttribute('disabled'), true);
    await click(button('重新应用我的编辑'));
    assert.equal(document.querySelector('.run-draft-conflict'), null);
    await click(button('保存方案'));
    assert.equal(saved[0].action, 'collab.updatePublicationPlan');
    assert.equal(saved[0].payload.revision, 2);
    const proposal = saved[0].payload.plan as typeof plan;
    assert.equal(proposal.steps[0].assigneeId, '2');
    assert.deepEqual(proposal.steps[1].dependsOn, []);

    await openRun({ status: 'blocked', blocker: 'collab_publication_member_offline' });
    assert.ok(primary()?.disabled);
    assert.ok(document.querySelector('.run-overview .publication-blocker')?.textContent);
    viewerId = 'guest';
    await openRun({});
    assert.equal(primary(), null);
    viewerId = 'owner';
    await openRun({ revision: 4 });
    await click(primary()!);
    assert.deepEqual(saved[1], { action: 'collab.confirmPublication', payload: {
      projectId: 'project', publicationId: 'another-run', revision: 4,
    } });

    const worker: CollabTask = { id: 'worker', title: 'Inspect code', instructions: '', targetDeviceId: '1', deviceId: '1',
      publicationId: 'another-run', publicationRole: 'work', status: 'running', workerAttempt: 1,
      workerEvents: [{ id: 'ask', attempt: 1, event: 'ask', message: 'Which branch?', createdAt: 3 }],
      fileIds: [], result: '', createdAt: 1, updatedAt: 3 };
    await openRun({ status: 'executing', confirmedAt: 2 }, [worker]);
    assert.equal(primary()?.textContent, '答复 Agent');
    await click(primary()!);
    assert.ok(document.querySelector('textarea[name="reply"]'));
    assert.match(document.querySelector('.run-view-tabs [aria-current]')!.textContent!, /执行/);
    viewerId = 'guest';
    await render();
    assert.equal(primary()?.textContent, '查看 Agent 提问');
    assert.equal(document.querySelector('textarea[name="reply"]'), null);
    viewerId = 'owner';
    await openRun({ status: 'executing', confirmedAt: 2 }, [{ ...worker, approval: { id: 'p', summary: 'Access requested', decision: null } }]);
    assert.equal(primary()?.textContent, '查看审批请求');
    await click(primary()!);
    assert.match(document.querySelector('.run-view-tabs [aria-current]')!.textContent!, /执行/);
    await openRun({ status: 'executing', mode: 'compare', confirmedAt: 2 }, [
      { ...worker, status: 'completed', worktreePatchHash: 'abc' },
    ]);
    assert.equal(primary()?.textContent, '对比候选改动');
    await click(primary()!);
    assert.ok(document.querySelector('.run-compare'));
    await openRun({ status: 'completed' });
    await click(primary()!);
    assert.ok(document.querySelector('.run-delivery'));
    assert.equal(saved.length, 2);
  } finally {
    await act(async () => root.unmount());
    for (const [key, value] of previous) {
      if (value) Object.defineProperty(globalThis, key, value);
      else Reflect.deleteProperty(globalThis, key);
    }
  }
});
