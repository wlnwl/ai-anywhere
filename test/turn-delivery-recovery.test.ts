import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { TurnReceipts } from '../src/connector/turn-receipts.js';
import { BridgeRequestManager } from '../web/src/bridge-request-manager';
import { canRecheckReceipt, readOutbox, storeOutgoing, withOutgoingRows, type OutgoingTurn } from '../web/src/turn-outbox';

test('drop the reply after dispatch, refresh the phone and restart the connector: one turn and one message', async () => {
  const root = await mkdtemp(join(tmpdir(), 'aia-receipt-'));
  const path = join(root, 'receipts.sqlite');
  let ledger = await TurnReceipts.open(path);
  const storage = new Map<string, string>();
  const descriptor = Object.getOwnPropertyDescriptor(globalThis, 'sessionStorage');
  Object.defineProperty(globalThis, 'sessionStorage', { configurable: true, value: {
    get length() { return storage.size; }, key: (i: number) => [...storage.keys()][i],
    getItem: (key: string) => storage.get(key), setItem: (key: string, data: string) => storage.set(key, data),
    removeItem: (key: string) => storage.delete(key),
  } });
  try {
    const id = randomUUID(), owner = 'phone', threadId = 'chat';
    const payload = { submissionId: id, receiptGeneration: ledger.generation, threadId, text: 'run once' };
    const row: OutgoingTurn = { id, itemId: 'local', environment: 'pc', account: 'account', threadId,
      generation: ledger.generation, state: 'checking', submittedAt: 10, prompt: 'run once', visible: 'run once',
      turnText: 'run once', projectCwd: '', hasAttachment: false };
    storeOutgoing(row, id);
    let executions = 0;
    let hostReply: Promise<unknown>;
    const execute = async () => { executions++; return { threadId, turnId: 'turn', delivery: 'desktop' }; };
    const manager = new BridgeRequestManager({ isConnected: () => true, send(frame) {
      hostReply = ledger.submit(owner, frame.action, frame.payload, execute);
      return true; // Simulate losing the encrypted response before it reaches the phone.
    } });
    const lost = manager.request('turn.start', payload, { requestId: id, reconcileOnDisconnect: true });
    await hostReply!;
    manager.interrupt();
    await assert.rejects(lost, /turn_delivery_unconfirmed/);
    assert.equal(manager.replay(), 0);
    ledger.close();
    ledger = await TurnReceipts.open(path);
    const [restored] = readOutbox();
    assert.equal(restored.id, id);
    assert.equal(withOutgoingRows([], [restored]).length, 1);
    assert.deepEqual(ledger.lookup(owner, payload), { state: 'confirmed', result: { threadId, turnId: 'turn', delivery: 'desktop' } });
    assert.deepEqual(await ledger.submit(owner, 'turn.start', payload, execute), { threadId, turnId: 'turn', delivery: 'desktop' });
    assert.equal(executions, 1);
    await assert.rejects(ledger.submit(owner, 'turn.start', { ...payload, text: 'different' }, execute), /conflict/);
    assert.throws(() => ledger.lookup(owner, { ...payload, threadId: 'other' }), /target_mismatch/);
    assert.equal(ledger.lookup('other-phone', payload).state, 'rejected');
    storeOutgoing(null, id);
    const canonical = { id: 'server-item', historyTurnId: 'turn', kind: 'user' as const, text: 'run once' };
    // Equal text can be two legitimate sends. Until an ID proves which one was accepted,
    // keep both canonical bodies and render only a receipt for the uncorrelated submission.
    for (const state of ['checking', 'unknown'] as const) {
      assert.equal(canRecheckReceipt({ ...restored, state }, ledger.generation), state === 'unknown');
      assert.equal(canRecheckReceipt({ ...restored, state }, undefined), false, 'old connectors cannot verify receipts');
      assert.equal(canRecheckReceipt({ ...restored, state }, 'different'), false, 'different receipt store');
      const equalHistory = [canonical, { ...canonical, id: 'other-item', historyTurnId: 'other-turn' }];
      const rows = withOutgoingRows(equalHistory, [{ ...restored, state }]);
      assert.equal(rows.filter(item => item.text === canonical.text).length, 2);
      assert.equal(rows.filter(item => item.receiptOnly && !item.text && item.pendingSubmissionId === id).length, 1);
      assert.equal(withOutgoingRows([{ ...canonical, id: row.itemId }], [{ ...restored, state }]).length, 2,
        'a reused optimistic UI key in a canonical row does not prove a delivery');
    }
    assert.deepEqual(withOutgoingRows([canonical], readOutbox()), [canonical]);
  } finally {
    ledger.close();
    if (descriptor) Object.defineProperty(globalThis, 'sessionStorage', descriptor);
    else Reflect.deleteProperty(globalThis, 'sessionStorage');
    await rm(root, { recursive: true, force: true });
  }
});

test('reconciliation fences a late request and distinguishes active, rejected and unknown outcomes', async () => {
  const ledger = await TurnReceipts.open(':memory:');
  const owner = 'phone', frame = () => ({ submissionId: randomUUID(), threadId: 'chat', receiptGeneration: ledger.generation });
  try {
    const late = frame();
    assert.equal(ledger.lookup(owner, late).state, 'rejected');
    await assert.rejects(ledger.submit(owner, 'turn.start', late, () => assert.fail('fenced request executed')), /turn_not_sent/);
    const flight = frame();
    let finish!: () => void;
    const pending = ledger.submit(owner, 'turn.steer', flight, () => new Promise(resolve => {
      finish = () => resolve({ threadId: 'chat', turnId: 'existing' });
    }));
    assert.equal(ledger.lookup(owner, flight).state, 'pending');
    await assert.rejects(ledger.submit(owner, 'turn.steer', flight, () => assert.fail('concurrent duplicate')), /unconfirmed/);
    finish(); await pending;
    for (const [message, state] of [['desktop_image_unsupported', 'rejected'], ['desktop_delivery_timeout', 'unknown']]) {
      const attempted = frame();
      await assert.rejects(ledger.submit(owner, 'turn.start', attempted, async () => { throw new Error(message); }));
      assert.equal(ledger.lookup(owner, attempted).state, state);
    }
    assert.throws(() => ledger.lookup(owner, { ...late, receiptGeneration: 'different' }), /store_changed/);
  } finally { ledger.close(); }
});

test('an interrupted dispatch stays unknown on a replacement connector and is never executed again', async () => {
  const root = await mkdtemp(join(tmpdir(), 'aia-receipt-active-'));
  const path = join(root, 'receipts.sqlite'), oldHost = await TurnReceipts.open(path);
  const replacement = await TurnReceipts.open(path);
  const frame = { submissionId: randomUUID(), receiptGeneration: oldHost.generation, threadId: 'chat' };
  let finish!: () => void;
  try {
    const old = oldHost.submit('phone', 'turn.start', frame, () => new Promise(resolve => {
      finish = () => resolve({ threadId: 'chat' });
    }));
    const checkOnly = { ...frame, verifyOnly: true };
    assert.equal(replacement.lookup('phone', checkOnly).state, 'unknown');
    await assert.rejects(replacement.submit('phone', 'turn.start', frame, () => assert.fail('restarted request twice')), /unconfirmed/);
    finish(); await old;
    assert.equal(replacement.lookup('phone', checkOnly).state, 'confirmed');
    const unseen = { ...frame, submissionId: randomUUID() };
    assert.equal(replacement.lookup('phone', { ...unseen, verifyOnly: true }).state, 'unknown');
    // A manual check cannot dispatch or fence a legitimate request still on its way to the host.
    assert.deepEqual(await oldHost.submit('phone', 'turn.start', unseen, async () => ({ threadId: 'chat' })), { threadId: 'chat' });
  } finally {
    replacement.close(); oldHost.close();
    await rm(root, { recursive: true, force: true });
  }
});
