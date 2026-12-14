import assert from 'node:assert/strict';
import test from 'node:test';
import { SessionStatusOverlay } from '../src/shared/session-status.js';

test('pushed status wins over a delayed list and clears on completion without touching other rows', () => {
  const overlay = new SessionStatusOverlay();
  const rows = [{ id: 'a', status: 'notLoaded' }, { id: 'b', status: 'idle' }];
  overlay.accept({ revision: 2, threads: [{ id: 'a', status: 'active' }] }, 0);
  assert.equal(overlay.accept({ revision: 1, threads: [{ id: 'a', status: 'idle' }] }, 1), false);
  const running = overlay.apply(rows, '', 1);
  assert.equal(running[0].status, 'active');
  assert.equal(running[1], rows[1]);
  assert.equal(overlay.apply(running, '', 1), running, 'no render needed for identical statuses');
  overlay.accept({ revision: 3, threads: [{ id: 'a', status: 'idle' }] }, 2);
  assert.equal(overlay.apply(running, '', 3)[0].status, 'idle');
  assert.equal(overlay.apply(running, 'a', 3)[0].status, 'active', 'owned turn remains authoritative');
});

test('repeated cached responses cannot keep stale statuses alive; channels have independent revisions', () => {
  const overlay = new SessionStatusOverlay();
  const snapshot = { revision: 8, threads: [{ id: 'a', status: 'active' }] };
  const rows = [{ id: 'a', status: 'notLoaded' }];
  overlay.accept(snapshot, 0);
  overlay.accept(snapshot, 14_000);
  assert.equal(overlay.apply(rows, '', 15_001), rows);
  const reconnected = new SessionStatusOverlay();
  assert.equal(reconnected.accept({ revision: 1, threads: [{ id: 'a', status: 'idle' }] }), true);
  assert.equal(reconnected.apply(rows)[0].status, 'idle');
});

test('an approval flag changes even when the Desktop status stays active', () => {
  const overlay = new SessionStatusOverlay();
  const rows = [{ id: 'a', status: 'active', waitingOnApproval: false }, { id: 'b', status: 'idle' }];
  overlay.accept({ revision: 2, threads: [{ id: 'a', status: 'active', waitingOnApproval: true }] });
  const waiting = overlay.apply(rows);
  assert.equal(waiting[0].waitingOnApproval, true);
  assert.equal(waiting[1], rows[1]);
  assert.equal(overlay.apply(waiting), waiting);
  assert.equal(overlay.accept({ revision: 1, threads: [{ id: 'a', status: 'active', waitingOnApproval: false }] }), false);
  assert.equal(overlay.apply(rows)[0].waitingOnApproval, true);
  overlay.accept({ revision: 3, threads: [{ id: 'a', status: 'active', waitingOnApproval: false }] });
  assert.equal(overlay.apply(waiting)[0].waitingOnApproval, false);
  overlay.accept({ revision: 4, threads: [{ id: 'a', status: 'idle' }] });
  assert.equal(overlay.apply(waiting)[0].waitingOnApproval, false);
});

test('background approval events stay scoped to their channel and are cleared by resolution or completion', () => {
  const rows = [{ id: 'a', status: 'active', waitingOnApproval: false }, { id: 'b', status: 'active' }];
  for (const event of ['approval.resolved', 'turn.ended', 'turn.error']) {
    const overlay = new SessionStatusOverlay();
    overlay.observeApproval('approval.requested', { threadId: 'a' });
    const waiting = overlay.apply(rows, 'b');
    assert.equal(waiting[0].waitingOnApproval, true);
    assert.equal(waiting[1], rows[1]);
    assert.equal(overlay.apply(rows, 'b')[0].waitingOnApproval, true, 'a list refresh cannot lose the event');
    assert.equal(new SessionStatusOverlay().apply(rows), rows, 'another computer has independent state');
    overlay.observeApproval(event, { threadId: 'a' });
    assert.equal(overlay.apply(waiting, 'b')[0].waitingOnApproval, false);
  }
});

test('a desktop push updates a background row and a subsequent status snapshot can clear it', () => {
  const rows = [{ id: 'a', status: 'active', waitingOnApproval: false }];
  const overlay = new SessionStatusOverlay();
  overlay.observeApproval('desktop.state', { threadId: 'a', status: 'active', waitingOnApproval: true });
  const waiting = overlay.apply(rows);
  assert.equal(waiting[0].waitingOnApproval, true);
  overlay.observeApproval('desktop.state', { threadId: 'a', status: 'unknown', waitingOnApproval: false });
  assert.equal(overlay.apply(waiting), waiting);
  overlay.accept({ revision: 1, threads: [{ id: 'a', status: 'active', waitingOnApproval: false }] });
  assert.equal(overlay.apply(waiting)[0].waitingOnApproval, false);
});

test('an earlier list response cannot remove a just-arrived approval or reopen one just resolved', () => {
  const overlay = new SessionStatusOverlay();
  for (const waiting of [true, false]) {
    const started = overlay.approvalRevision;
    overlay.observeApproval(waiting ? 'approval.requested' : 'approval.resolved', {threadId:'a'});
    const old = [{ id:'a', status:'active', waitingOnApproval:!waiting }];
    overlay.acceptList(old, started);
    assert.equal(overlay.apply(old)[0].waitingOnApproval,waiting);
  }
});

test('an authoritative list clears a missed resolution and can report a later request on the same thread', () => {
  const overlay = new SessionStatusOverlay();
  overlay.restoreApprovals([{ threadId: 'a' }]);
  const running = [{ id: 'a', status: 'active', waitingOnApproval: undefined }];
  overlay.acceptList(running);
  assert.equal(overlay.apply(running)[0].waitingOnApproval, true);
  const idle = [{ id: 'a', status: 'idle', waitingOnApproval: undefined }];
  overlay.acceptList(idle);
  assert.ok(!overlay.apply(idle)[0].waitingOnApproval);
  overlay.observeApproval('approval.resolved', { threadId: 'a' });
  const later = [{ id: 'a', status: 'active', waitingOnApproval: true }];
  overlay.acceptList(later);
  assert.equal(overlay.apply(later)[0].waitingOnApproval, true);
});
