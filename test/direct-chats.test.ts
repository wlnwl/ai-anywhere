import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { mkdir, mkdtemp, rename, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { DirectChats } from '../src/server/direct-chats.js';

test('private delivery can be observed before a reply and survives a later generation error', async t => {
  const directory = await mkdtemp(join(tmpdir(), 'direct-delivery-'));
  t.after(() => rm(directory, { recursive: true, force: true }));
  let accepted!: () => void;
  const entered = new Promise<void>(resolve => { accepted = resolve; });
  let fail!: () => void;
  const generation = new Promise<void>(resolve => { fail = resolve; });
  let closed!: () => void;
  const settled = new Promise<void>(resolve => { closed = resolve; });
  const store = new DirectChats(directory, async (_id, _text, _req, _signal, received) => {
    received(); received(); accepted();
    await generation;
    throw new Error('agent_api_output_limit');
  }, () => {}, closed);
  assert.equal(store.send('a', 'agent', 'a1', 'Hello', false).receivedAt, undefined);
  await entered;
  const pending = store.history('a', 'agent', undefined).turns[0];
  assert.equal(pending.status, 'pending');
  assert.ok(pending.receivedAt);
  fail();
  await settled;
  const saved = new DirectChats(directory, async () => '', () => {}, () => {}).history('a', 'agent', undefined).turns[0];
  assert.equal(saved.receivedAt, pending.receivedAt);
  assert.equal(saved.status, 'failed');
});

test('a persisted pending turn becomes an uncertain delivery after restart and its request cannot be replayed', async (t) => {
  const root = await mkdtemp(join(tmpdir(), 'anywhere-private-'));
  t.after(() => rm(root, { recursive: true, force: true }));
  const hash = (v: string) => createHash('sha256').update(v).digest('hex');
  const directory = join(root, hash(JSON.stringify(['member', 'cue'])));
  await mkdir(directory);
  const seed = { clientMessageId: 'once', text: 'only once', status: 'pending', createdAt: 11, updatedAt: 11 };
  await writeFile(join(directory, hash('once') + '.json'), JSON.stringify(seed));
  let sends = 0;
  const make = () =>
    new DirectChats(
      root,
      async () => {
        sends++;
        return 'reply';
      },
      () => {},
      () => {}
    );
  const store = make();
  const { turns } = store.history('member', 'cue', undefined);
  assert.equal(turns[0].status, 'failed');
  assert.equal(turns[0].error, 'direct_delivery_unknown');
  assert.equal(store.send('member', 'cue', 'once', 'only once', false).error, 'direct_delivery_unknown');
  assert.throws(() => store.send('member', 'cue', 'once', 'different message', false), /direct_message_id_conflict/);
  assert.equal(sends, 0);
  assert.deepEqual(make().history('member', 'cue', undefined).turns, turns);
  assert.deepEqual(store.history('other', 'cue', undefined).turns, []);
  assert.deepEqual(store.history('member', 'another-cue', undefined).turns, []);
});

test('history pagination preserves all receipts in chronological order and rejects invalid identifiers and oversized messages', () => {
  const store = new DirectChats(
    null,
    async () => {
      throw new Error('must not dispatch');
    },
    () => {},
    () => {}
  );
  for (let i = 0; i < 45; i++) store.send('u', 'dot', 'id' + String(i).padStart(2, '0'), 'busy ' + i, true);
  const latest = store.history('u', 'dot', undefined);
  assert.equal(latest.turns.length, 40);
  assert.equal(latest.hasMore, true);
  const earlier = store.history('u', 'dot', latest.turns[0].clientMessageId);
  assert.equal(earlier.turns.length, 5);
  assert.equal(earlier.hasMore, false);
  assert.deepEqual(
    [...earlier.turns, ...latest.turns].map((t) => t.text),
    Array.from({ length: 45 }, (_, i) => 'busy ' + i)
  );
  assert.throws(() => store.history('u', 'dot', 'absent'), /direct_history_cursor_invalid/);
  assert.throws(() => store.send('u', 'dot', '../escape', 'text', false), /direct_message_id_invalid/);
  assert.throws(() => store.send('u', 'dot', 'ok', ' '.repeat(10), false), /direct_message_invalid/);
  assert.throws(() => store.send('u', 'dot', 'ok', 'a'.repeat(64_001), false), /direct_message_invalid/);
});

test('direct receipts keep the Dot bridge error private to the sending account', async () => {
  let settled!: () => void;
  const finished = new Promise<void>(resolve => { settled = resolve; });
  const chats = new DirectChats(null, async () => { throw new Error('dot_no_subscription'); }, () => {}, settled);
  chats.send('sender', 'bridge', 'original', 'Question', false);
  await finished;
  assert.equal(chats.history('sender', 'bridge', undefined).turns[0].error, 'dot_no_subscription');
  assert.equal(chats.history('sender', 'bridge', undefined).turns[0].receivedAt, undefined);
  assert.deepEqual(chats.history('another-account', 'bridge', undefined).turns, []);
});

test('a failed receipt write can be retried from history without resending to the provider', async (t) => {
  const root = await mkdtemp(join(tmpdir(), 'anywhere-receipt-'));
  t.after(() => rm(root, { recursive: true, force: true }));
  const dir = join(
    root,
    createHash('sha256')
      .update(JSON.stringify(['member', 'cue']))
      .digest('hex')
  );
  let answer!: (value: string) => void,
    release!: () => void,
    sent = 0;
  const settled = new Promise<void>((r) => {
    release = r;
  });
  const store = new DirectChats(
    root,
    async () => {
      sent++;
      return new Promise<string>((r) => {
        answer = r;
      });
    },
    () => {},
    () => release()
  );
  store.send('member', 'cue', 'abc', 'original request', false);
  await rename(dir, dir + '-held');
  await writeFile(dir, 'unavailable in this fixture');
  t.mock.method(console, 'error', () => {});
  answer('real reply');
  await settled;
  assert.throws(() => store.history('member', 'cue', undefined), /direct_history_unavailable/);
  await rm(dir);
  await rename(dir + '-held', dir);
  assert.equal(store.history('member', 'cue', undefined).turns[0].reply, 'real reply');
  assert.equal(store.send('member', 'cue', 'abc', 'original request', false).status, 'completed');
  assert.equal(sent, 1);
});
