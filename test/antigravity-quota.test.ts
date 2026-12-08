import assert from 'node:assert/strict';
import test from 'node:test';
import { parseAntigravityQuota, readAntigravityQuota } from '../src/connector/antigravity-quota.js';

function response(buckets: unknown[]) {
  return JSON.stringify({ status: 'SUCCESS', response: 'private account text', account: 'private',
    command: { name: 'usage', data: { groups: [{ name: 'Gemini Models', buckets }] } } });
}

test('actual agy usage schema maps remaining fractions and ignores account metadata', () => {
  const data = parseAntigravityQuota(response([
    { id: 'gemini-weekly', window: 'weekly', remaining_fraction: 0.498, reset_time: '2026-12-13T06:38:16Z', token: 'secret' },
    { id: 'gemini-5h', window: '5h', remaining_fraction: 1, reset_time: '1970-01-01T00:00:00Z' },
  ]));
  assert.deepEqual(data.rateLimitsByLimitId['gemini-weekly'], {
    limitId: 'gemini-weekly', limitName: 'Gemini Models', secondary: null,
    primary: { usedPercent: 50.2, windowDurationMins: 10080, resetsAt: Date.parse('2026-12-13T06:38:16Z') / 1000 },
  });
  assert.equal(data.rateLimitsByLimitId['gemini-5h'].primary!.usedPercent, 0);
  assert.equal(data.rateLimitsByLimitId['gemini-5h'].primary!.resetsAt, null);
  assert.doesNotMatch(JSON.stringify(data), /private|secret|token|account/);
});

test('missing, out of range and wrong-typed quota never becomes zero usage', () => {
  for (const fraction of [undefined, null, '1', -0.2, 1.2]) {
    const item = parseAntigravityQuota(response([{ id: 'missing', remaining_fraction: fraction }])).rateLimitsByLimitId.missing;
    assert.equal(item.primary, null);
    assert.equal(item.unavailableReason, 'missing_window');
  }
  assert.equal(parseAntigravityQuota('not JSON').unavailableReason, 'invalid_response');
  assert.equal(parseAntigravityQuota(response([])).unavailableReason, 'no_windows');
  assert.equal(parseAntigravityQuota('{"status":"ERROR","response":"private"}').unavailableReason, 'read_failed');
});

test('agy reader uses the configured CLI identity directory and a bounded read-only invocation', async () => {
  const calls: unknown[] = [];
  const result = await readAntigravityQuota({ bin: '/test/agy', appDataDir: '/test/profile', execFileFn: ((bin, args, options, done) => {
    calls.push([bin, args, options]); done(null, response([{ id: 'test', remaining_fraction: 0.5 }]), '');
  }) as any });
  assert.equal(result.rateLimitsByLimitId.test.primary!.usedPercent, 50);
  assert.deepEqual(calls, [['/test/agy', ['usage', '--json', '--app-data-dir', '/test/profile'], { windowsHide: true, timeout: 20000, maxBuffer: 1048576 }]]);
});

test('agy failures return fixed public reasons without stderr or credentials', async () => {
  for (const [error, stderr, reason] of [
    [{ code: 'ENOENT' }, '', 'cli_unavailable'], [{ killed: true }, '', 'timed_out'],
    [{ code: 1 }, 'not logged in private@example.invalid', 'authentication_required'],
    [{ code: 1 }, 'unknown command usage', 'unsupported'],
    [{ code: 1 }, 'private access token', 'read_failed'],
  ] as const) {
    const result = await readAntigravityQuota({ execFileFn: ((_b, _a, _o, done) => done(error, '', stderr)) as any });
    assert.equal(result.unavailableReason, reason);
    assert.deepEqual(result.rateLimitsByLimitId, {});
    assert.doesNotMatch(JSON.stringify(result), /private|token|@/);
  }
});
