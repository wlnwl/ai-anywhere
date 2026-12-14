import assert from 'node:assert/strict';
import test from 'node:test';
import { ChannelHealth } from '../src/server/agent-health.js';
import { failureCondition } from '../src/shared/agent-health.js';
import { nativeFailure, probeNative, recordMuseConnection } from '../native-botark/health.js';
import type { NativeBotAccount } from '../native-botark/accounts.js';

test('health preserves only safe causes, cooldowns and real chat successes', async () => {
  let now = 100000;
  const health = new ChannelHealth(() => now);
  const id = 'api:one';
  assert.equal(health.read(id).state, 'unknown');
  await health.observe(id, async () => now += 120);
  const last = now;
  health.failure(id, new Error('abcd private text'));
  assert.equal(health.read(id).latencyMs, 120);
  assert.equal(health.read(id).failures, 0);
  for (const why of ['botark_native_turn_failed', 'botark_cloud_unreachable', 'agent_api_http_503']) health.failure(id, why);
  assert.throws(() => health.checkDispatch(id), /cooling_down/);
  health.checkDispatch('api:other');
  assert.equal(health.read(id).blockedUntil, now + 60000);
  now += 60000;
  health.checkDispatch(id);
  health.success(id, now - 5, true, now + 3600000);
  assert.equal(health.read(id).state, 'expiring');
  assert.equal(health.read(id).lastSuccess, last);
  assert.equal(health.read(id).failures, 0);
  now += 3600000;
  assert.equal(health.read(id).state, 'login');
  health.failure(id, new Error('agent_api_http_429'));
  await assert.rejects(health.observe(id, async () => assert.fail()), /429/);
  assert.equal(health.read(id).failures, 1);
  health.success(id, now, true);
  assert.equal(health.read(id).blockedUntil, undefined);
  health.failure(id, 'botark_native_login_required');
  assert.throws(() => health.checkDispatch(id), /login_required/);
  health.forget(id);
  assert.equal(health.read(id).state, 'unknown');
});
test('Dot and Cue preserve the distinction between auth, rate limits, credit, availability and ambiguous delivery', () => {
  for (const [code, state] of [[401, 'login'], [403, 'login'], [402, 'quota'], [429, 'limited'], [503, 'unavailable']] as const) {
    for (const e of [new Error('dot_init_failed_' + code), new Error('dot_send_failed_' + code),
      Object.assign(new Error('sensitive'), { status: code })]) {
      assert.equal(failureCondition(nativeFailure(e)[1]), state);
    }
  }
  assert.equal(failureCondition(nativeFailure(new Error('dot_send_unconfirmed'))[1]), 'uncertain');
  assert.equal(failureCondition(nativeFailure(new Error('private'))[1]), 'uncertain');
  assert.equal(failureCondition('private with 401 inside'), undefined);
});

const bot: NativeBotAccount = { botId: 'example', accountId: 'private', platform: 'dot', name: 'demo',
  accountName: 'local', status: 'online', sessionId: 'room' };
test('Muse health distinguishes reconnecting, login prompts, pending approval and ready sessions without sending', async () => {
  const muse: NativeBotAccount = { ...bot, platform: 'meta-muse' };
  type Checks = Parameters<typeof probeNative>[1];
  const probe = (session: Awaited<ReturnType<Checks['session']>>, status: NativeBotAccount['status'] = 'online') =>
    probeNative({ ...muse, status }, { session: async (botId, accountId) => {
      assert.equal(botId, 'muse');
      assert.equal(accountId, muse.accountId);
      return session;
    },
      cue: async () => assert.fail('wrong channel'), dot: async () => assert.fail('wrong channel') });
  await assert.rejects(probe(undefined), /native_unavailable/);
  const connected = { signedIn: true, ready: true };
  await assert.rejects(probe({ ...connected, ready: false }, 'busy'), /native_unavailable/);
  await assert.rejects(probe({ ...connected, phase: 'connecting' }), /native_unavailable/);
  await assert.rejects(probe({ ...connected, phaseDetail: 'Requires owner verification (CVM)' }), /login_required/);
  await assert.rejects(probe({ ...connected, phase: 'signed-out' }), /login_required/);
  const failed = { ...connected, ready: false };
  for (const [code, status, expected] of [
    ['signed_out', undefined, 'login_required'], ['cvm_required', undefined, 'login_required'],
    ['http', 401, 'login_required'], ['http', 429, 'limited'], ['http', 402, 'quota'],
    ['handshake_failed', 503, 'unavailable'], ['timeout', undefined, 'unavailable'],
  ] as const) {
    recordMuseConnection(failed, Object.assign(new Error('private gateway details'), { code, status }));
    await assert.rejects(probe(failed), { message: 'botark_native_' + expected });
    assert.deepEqual(failed, { signedIn: true, ready: false });
    await assert.rejects(probe({ ...failed }), /native_unavailable/);
  }
  recordMuseConnection(failed, { code: 'signed_out' });
  recordMuseConnection(failed);
  await assert.rejects(probe(failed), /native_unavailable/);
  await assert.rejects(probe({ ...connected, pendingApprovals: 1 }), /native_busy/);
  // The host rechecks the current account after the SDK completes, not the stale busy snapshot.
  assert.deepEqual(await probe(connected, 'busy'), { ok: true });
  assert.deepEqual(nativeFailure(new Error('botark_native_busy')), [409, 'botark_native_busy']);
  assert.deepEqual(await probe(connected), { ok: true });
});

test('native probe uses the selected account only, refreshes supported reads without creating a room or sending', async () => {
  const ops: string[] = [];
  const expires = Date.now() + 7200000;
  let active = 'dot';
  const checks: Parameters<typeof probeNative>[1] = {
    session: async () => ({ signedIn: false }),
    cue: async () => ({ ok: true, data: [{ id: 'cue', sessionId: 'room' }] }),
    dot: async req => {
      assert.equal(req.accountId, bot.accountId);
      ops.push(req.op);
      if (req.op === 'listDots') {
        assert.equal(req.ensureDefault, false);
        return { ok: true, data: { activeDot: { id: active, messagingRoomId: 'room' } } };
      }
      return { ok: true, data: { signedIn: true, accountId: 'private', activeDotId: 'dot',
        expiresAtMs: ops.length === 1 ? 1000 : expires } };
    },
  };
  assert.deepEqual(await probeNative(bot, checks), { ok: true, expiresAt: expires });
  assert.deepEqual(ops, ['authStatus', 'listDots', 'authStatus']);
  active = 'wrong';
  await assert.rejects(probeNative(bot, checks), /dot_room_changed/);
  await assert.rejects(probeNative({ ...bot, platform: 'meta-muse' }, checks), /login_required/);
  assert.deepEqual(await probeNative({ ...bot, platform: 'cue', cueAgentId: 'cue' }, checks), { ok: true });
  await assert.rejects(probeNative({ ...bot, platform: 'cue', cueAgentId: 'other' }, checks), /account_changed/);
});
