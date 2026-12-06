import assert from 'node:assert/strict';
import { createHash, randomUUID } from 'node:crypto';
import { mkdtemp, rm } from 'node:fs/promises';
import { register } from 'node:module';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { parseHTML } from 'linkedom';
import { act, createElement, Fragment } from 'react';
import { CollaborationBoard } from '../src/server/collaboration-board.js';
import type { CollabProject, CollabPublication, CollabTask } from '../src/shared/collaboration.js';
import { comparePublicationFile, parsePublicationPatch } from '../src/shared/publication-review.js';

const header = 'diff --git a/feature.txt b/feature.txt\n--- a/feature.txt\n+++ b/feature.txt\n';
const leftPatch = header + '@@ -1,3 +1,4 @@\n One\n-Two\n+Option A\n+One more line\n Three\n';
const rightPatch = header + '@@ -1,3 +1,2 @@\n One\n-Two\n-Three\n+Option B\n\\ No newline at end of file\n';

test('candidate comparison reconstructs overlapping edits from the common source and maintains line numbers', () => {
  const [left] = parsePublicationPatch(leftPatch);
  const [right] = parsePublicationPatch(rightPatch);
  assert.deepEqual(left.hunks[0].rows[1], { before: 2, text: 'Two' });
  assert.deepEqual(right.hunks[0].rows.at(-1), { after: 2, text: 'Option B', noNewline: true });
  assert.deepEqual(comparePublicationFile(left, right), [{ leftStart: 2, rightStart: 2,
    left: [{ text: 'Option A' }, { text: 'One more line' }, { text: 'Three' }], right: [{ text: 'Option B', noNewline: true }] }]);
  assert.deepEqual(comparePublicationFile(left, left), []);
  const [addition] = parsePublicationPatch('diff --git a/add b/add\n--- /dev/null\n+++ b/add\n@@ -0,0 +1,2 @@\n+intro\n+last\n');
  assert.deepEqual(comparePublicationFile(addition), [{ leftStart: 1, rightStart: 1,
    left: [{ text: 'intro' }, { text: 'last' }], right: [] }]);
  assert.equal(parsePublicationPatch('diff --git "a/\u00e9.txt" "b/\\303\\251.txt"\n--- "a/\\303\\251.txt"\n+++ "b/\\303\\251.txt"\n@@ -1 +1 @@\n-a\n+b\n')[0].path, 'é.txt');
});

for (const annotatedOnly of [false, true]) test(annotatedOnly ? 'the publisher can send reviewed line notes back to the original candidate only' :
  'line notes are publisher-only, version-bound, idempotent, and carried to the matching review and rework', async t => {
  const directory = await mkdtemp(join(tmpdir(), 'aianywhere-review-'));
  t.after(() => rm(directory, { recursive: true, force: true }));
  const db = join(directory, 'board.json');
  const baseline = '1'.repeat(40);
  const agents = ['a', 'b', 'reviewer'].map(id => ({ id, name: id, aliases: [], runtime: 'codex', online: true,
    publicationRead: true, publicationWrite: id !== 'reviewer', publicationBaseline: baseline }));
  const directoryService = { agents: () => agents, identityForRoute: (id: string) => 'fixture-' + id };
  const { identityForRoute: identity } = directoryService;
  const board = new CollaborationBoard(db, () => [], directoryService);
  const projectId = board.edit('collab.createProject', { name: 'Notes' }, identity).project.id;
  for (const { id } of agents) board.edit('collab.configureMember', { projectId, deviceId: id, enabled: true, workspace: directory }, identity);
  const author = { id: 'author', name: 'The author' }, publicationId = randomUUID();
  board.publication('collab.publishTask', { projectId, messageId: publicationId, goal: 'Improve feature', manual: true, mode: 'compare' }, author);
  const req = { projectId, publicationId, revision: 2 };
  board.publication('collab.updatePublicationPlan', { ...req, revision: 1, plan: { reviewerId: 'reviewer', steps: ['a', 'b'].map(id => ({
    key: id, title: id, assigneeId: id, permission: 'write', paths: ['feature.txt'], dependsOn: [], deliverable: 'Patch',
  })) } }, author);
  board.publication('collab.confirmPublication', req, author);
  const capabilities = { publicationRead: true, publicationWrite: true };
  const worker = board.claim('a', identity('a'), true, capabilities).assignment!;
  const candidateReq = { ...req, taskId: worker.task.id, claimId: worker.claimId };
  board.recordWorktree('a', identity('a'), { ...candidateReq, path: directory, branch: 'work-a', base: baseline });
  const hash = createHash('sha256').update(leftPatch).digest('hex');
  board.finish('a', identity('a'), { ...candidateReq, status: 'completed', result: 'Proposed', worktreePatch: leftPatch, worktreePatchHash: hash });
  const line = { ...req, taskId: worker.task.id, patchHash: hash, annotationId: randomUUID(), path: 'feature.txt',
    side: 'after', line: 2, message: 'Keep the public API compatible here' };
  const annotate = (patch: typeof line, by = author) => board.publication('collab.annotatePublicationCandidate', patch, by);
  assert.throws(() => annotate(line, { id: 'other', name: 'other' }), /author_required/);
  assert.throws(() => annotate({ ...line, patchHash: '2'.repeat(64) }), /invalid_candidate/);
  assert.throws(() => annotate({ ...line, path: 'other.txt' }), /invalid_annotation/);
  assert.throws(() => annotate({ ...line, line: 10 }), /invalid_annotation/);
  annotate(line);
  annotate(line);
  assert.throws(() => annotate({ ...line, message: 'changed duplicate' }), /annotation_conflict/);
  const project = () => board.list().projects[0];
  assert.equal(project().publications![0].candidateAnnotations!.length, 1);
  board.publication('collab.choosePublicationCandidate', { ...req, taskId: worker.task.id, patchHash: hash }, author);
  const reviewer = board.claim('reviewer', identity('reviewer'), true, capabilities).assignment!;
  assert.ok(reviewer.previousResults.some(item => item.includes(line.message) && item.includes(hash)));
  board.finish('reviewer', identity('reviewer'), { projectId, taskId: reviewer.task.id, claimId: reviewer.claimId, status: 'completed',
    result: JSON.stringify({ decision: annotatedOnly ? 'pass' : 'changes_requested', evidence: 'Reviewed the public API.' }) });
  if (annotatedOnly) agents[1].online = false;
  board.publication('collab.revisePublication', { ...req, reviewTaskId: reviewer.task.id,
    ...(annotatedOnly && { annotatedTaskId: worker.task.id, patchHash: hash }) }, author);
  assert.throws(() => annotate({ ...line, annotationId: randomUUID() }), /invalid_candidate/);
  const revised = board.claim('a', identity('a'), true, capabilities).assignment!;
  assert.notEqual(revised.task.id, worker.task.id);
  assert.ok(revised.previousResults.some(item => item.includes(line.message) && item.includes(hash)));
  const replacement = board.claim('b', identity('b'), true, capabilities).assignment;
  if (annotatedOnly) {
    assert.equal(replacement, null);
    assert.equal(revised.task.reworkOfCandidateId, worker.task.id);
    assert.ok(revised.previousResults.some(item => item.includes('referencePatch') && item.includes('Option A')));
    assert.equal(project().publications![0].selectedCandidateId, undefined);
  } else assert.ok(replacement!.previousResults.every(item => !item.includes(line.message)));
  const restored = new CollaborationBoard(db, () => [], directoryService).list().projects[0];
  assert.deepEqual(restored.publications![0].candidateAnnotations, project().publications![0].candidateAnnotations);
});

test('candidate review opens both annotated baseline and two-candidate code with the exact note anchor', async () => {
  register('data:text/javascript,' + encodeURIComponent(`export function load(url, context, next) {
    return url.endsWith('.css') ? { format: 'module', source: '', shortCircuit: true } : next(url, context);
  }`), import.meta.url);
  const { window, document } = parseHTML('<html><body><div id="root"></div></body></html>');
  Object.defineProperty(document, 'oninput', { value: null });
  const globals = { window, document, React: { createElement, Fragment }, IS_REACT_ACT_ENVIRONMENT: true };
  const previous = Object.keys(globals).map(key => [key, Object.getOwnPropertyDescriptor(globalThis, key)] as const);
  for (const [key, value] of Object.entries(globals)) Object.defineProperty(globalThis, key, { value, configurable: true });
  const { createRoot } = await import('react-dom/client');
  const { PublicationCandidateReview } = await import('../web/src/publication-candidate-review.js');
  const root = createRoot(document.getElementById('root')!);
  const extraFile = 'diff --git a/notes/context.md b/notes/context.md\nnew file mode 100644\n--- /dev/null\n+++ b/notes/context.md\n@@ -0,0 +1 @@\n+Candidate context\n';
  const leftReviewPatch = leftPatch + extraFile;
  const aHash = createHash('sha256').update(leftReviewPatch).digest('hex');
  const bHash = createHash('sha256').update(rightPatch).digest('hex');
  const base = 'a'.repeat(40);
  const run: CollabPublication = { id: 'run', authorId: 'owner', authorName: 'Owner', goal: 'Compare', constraints: '', acceptance: '',
    revision: 3, round: 1, createdAt: 1, status: 'executing', mode: 'compare', plan: { reviewerId: 'reviewer', baseline: base, steps: [] } };
  const candidates: CollabTask[] = [['a', aHash, 'Choice A'], ['b', bHash, 'Choice B']].map(([id, worktreePatchHash, title]) => ({
    id, title, worktreePatchHash, worktree: { base, path: '/work', branch: 'work-' + id }, instructions: '', result: '', targetDeviceId: id,
    deviceId: id, fileIds: [], status: 'completed', createdAt: 1, updatedAt: 1,
  }));
  const project: CollabProject = { id: 'project', name: 'Project', context: '', members: [], tasks: candidates, createdAt: 1 };
  const messages: Array<{ action: string; payload: Record<string, unknown> }> = [];
  const click = async (selector: string) => {
    const target = document.querySelector<HTMLButtonElement>(selector)!;
    assert.ok(target, selector);
    await act(async () => target.click());
  };
  try {
    await act(async () => root.render(createElement(PublicationCandidateReview, { projectId: project.id, candidates, run,
      viewerId: 'owner', busy: false, loadPatch: async id => id === 'a' ? leftReviewPatch : rightPatch,
      commit: async (action, payload) => { messages.push({ action, payload }); return project; },
    })));
    await click('.candidate-diff-modes button:first-child');
    assert.match(document.querySelector('.candidate-diff-code')?.textContent ?? '', /Option A/);
    assert.deepEqual([...document.querySelectorAll('.candidate-file-marker')].map(file => file.getAttribute('data-change')), ['M', 'A']);
    await click('.candidate-files button:nth-child(2)');
    assert.equal(document.querySelector('.candidate-files button[aria-current=true] strong')?.textContent, 'context.md');
    assert.equal(document.querySelector('.candidate-file-heading')?.textContent, 'notes/context.md');
    assert.match(document.querySelector('.candidate-diff-code')?.textContent ?? '', /Candidate context/);
    await click('.candidate-files button:first-child');
    await click('button[aria-label="批注修改后第2行"]');
    assert.ok(document.querySelector('.candidate-diff-code .candidate-note-form'));
    const field = document.querySelector<HTMLTextAreaElement>('.candidate-note-form textarea')!;
    Object.getOwnPropertyDescriptor(window.HTMLTextAreaElement.prototype, 'value')!.set!.call(field, 'Cover the original flow');
    await act(async () => { field.dispatchEvent(new window.Event('input', { bubbles: true })); });
    await act(async () => { document.querySelector('.candidate-note-form')!.dispatchEvent(new window.Event('submit', { bubbles: true, cancelable: true })); });
    const { annotationId, ...payload } = messages[0].payload;
    assert.equal(typeof annotationId, 'string');
    assert.deepEqual(messages[0].action, 'collab.annotatePublicationCandidate');
    assert.deepEqual(payload, { projectId: 'project', publicationId: 'run', revision: 3, taskId: 'a', patchHash: aHash,
      path: 'feature.txt', side: 'after', line: 2, message: 'Cover the original flow' });
    await click('.candidate-diff-modes button:nth-child(2)');
    assert.deepEqual([...document.querySelectorAll('.candidate-pair-block .candidate-diff-code')].map(el => el.textContent?.includes('Option A')), [true, false]);
    assert.match(document.querySelector('.candidate-pair-block')?.textContent ?? '', /Option B/);
  } finally {
    await act(async () => root.unmount());
    for (const [key, descriptor] of previous) {
      if (descriptor) Object.defineProperty(globalThis, key, descriptor);
      else Reflect.deleteProperty(globalThis, key);
    }
  }
});
