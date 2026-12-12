// Run with node --import tsx scripts/benchmark-history.mjs [rows] [samples].
import assert from 'node:assert/strict';
import { mergeHistorySnapshot } from '../web/src/history-utils.ts';

const rows = Number(process.argv[2] ?? 1000);
const samples = Number(process.argv[3] ?? 7);
assert.ok(Number.isInteger(rows) && rows >= 30 && Number.isInteger(samples) && samples > 0);

for (const singleTurn of [true, false]) {
  const row = index => ({
    id: 'message-' + index,
    kind: singleTurn || index % 2 ? 'assistant' : 'user',
    text: 'agent ' + index + ' ' + 'progress '.repeat(18),
    completedAt: 1_800_000_000 + index,
    historyTurnId: singleTurn ? 'long-turn' : 'turn-' + Math.floor(index / 2),
    historySource: 'rollout',
  });
  const current = Array.from({ length: rows }, (_, i) => row(i));
  if (!singleTurn) current.push({ id: 'pending', kind: 'user', text: 'next request', transient: true });
  const latest = Array.from({ length: 30 }, (_, i) => ({ ...row(rows - 29 + i), id: 'tail:' + i }));
  const turns = new Set(latest.map(item => item.historyTurnId));
  const expected = current.slice(0, rows).map(item => item.id).concat('tail:29');
  if (!singleTurn) expected.push('pending');
  const times = [];
  for (let sample = -1; sample < samples; sample++) {
    const start = performance.now();
    const merged = mergeHistorySnapshot(current, latest, turns, { partial: true });
    const elapsed = performance.now() - start;
    assert.deepEqual(merged.map(item => item.id), expected);
    if (sample >= 0) times.push(elapsed);
  }
  times.sort((a, b) => a - b);
  console.log({ scenario: singleTurn ? 'long turn' : 'pending input', rows, samples,
    medianMs: Number(times[Math.floor(samples / 2)].toFixed(2)) });
}
