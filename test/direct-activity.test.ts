import assert from 'node:assert/strict';
import test from 'node:test';
import { DirectActivity } from '../src/server/direct-activity.js';
import { directTaskCounts } from '../src/shared/session-status.js';

test('task center transmits only running and approval counts and tracks incomplete results', () => {
  const rows = [{ state: 'running', title: 'private user title' }, { state: 'approval', threadId: 'private' },
    { state: 'running', args: 'private' }];
  assert.deepEqual(directTaskCounts({rows,complete: true}, false), { running: 2, approval: 1, partial: false });
  assert.equal(directTaskCounts({rows,complete: true}, true).partial, true);
  assert.equal(directTaskCounts({rows,complete: false}, false).partial, true);
});

test('task counts expire, are not inherited on reconnect, and reject repeated or crossed replies', () => {
  const db = new DirectActivity<object>();
  const current = {}, replacement = {};
  const ids: string[] = [];
  const ask = (id: string) => ids.push(id);
  const sample = { running: 2, approval: 1, partial: false };
  assert.equal(db.read(current, ask, 100), undefined);
  assert.equal(db.read(current, ask, 110), undefined);
  assert.equal(ids.length, 1);
  assert.throws(() => db.record(replacement,ids[0],sample,130));
  assert.throws(() => db.record(current,ids[0],{...sample,approval:-1},140));
  assert.equal(db.record(current,ids[0],{...sample,hidden:'sensitive'},150), true);
  assert.throws(() => db.record(current,ids[0],sample,155));
  assert.deepEqual(db.read(current,ask,180),{...sample,updatedAt:150});
  assert.equal(db.read(replacement,ask,190),undefined);
  assert.equal(db.read(current,ask,40_000),undefined);
  assert.throws(() => db.record(replacement,ids[1],sample,40_001));
});
