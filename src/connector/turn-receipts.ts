import { randomUUID, createHash } from 'node:crypto';
import { mkdirSync } from 'node:fs';
import { dirname } from 'node:path';
import type { DatabaseSync } from 'node:sqlite';
import { definitelyNotSubmitted } from '../shared/turn-delivery.js';

type Result = { threadId?: string; turnId?: string; delivery?: string; executionRoute?: string };
type Row = { state: 'pending' | 'confirmed' | 'rejected' | 'unknown'; target: string; fingerprint: string; result: string; error: string };

export class TurnReceipts {
  readonly generation: string;
  private readonly active = new Set<string>();

  static async open(path: string) {
    const { DatabaseSync } = await import('node:sqlite');
    if (path !== ':memory:') mkdirSync(dirname(path), { recursive: true, mode: 0o700 });
    return new TurnReceipts(new DatabaseSync(path));
  }

  private constructor(private readonly db: DatabaseSync) {
    db.exec(`CREATE TABLE IF NOT EXISTS installation (id INTEGER PRIMARY KEY, generation TEXT NOT NULL);
      CREATE TABLE IF NOT EXISTS deliveries (owner TEXT NOT NULL, id TEXT NOT NULL, target TEXT NOT NULL,
      fingerprint TEXT NOT NULL, state TEXT NOT NULL, result TEXT NOT NULL DEFAULT '', error TEXT NOT NULL DEFAULT '',
      PRIMARY KEY(owner, id)) WITHOUT ROWID;`);
    db.prepare('INSERT OR IGNORE INTO installation VALUES(1, ?)').run(randomUUID());
    this.generation = String(db.prepare('SELECT generation FROM installation WHERE id=1').get()!.generation);
  }

  close() { this.db.close(); }

  private check(owner: string | undefined, payload: Record<string, any>) {
    if (!owner || typeof payload.submissionId !== 'string' || !/^[a-f0-9-]{36}$/i.test(payload.submissionId)) {
      throw new Error('turn_delivery_invalid');
    }
    if (payload.receiptGeneration !== this.generation) throw new Error('turn_receipt_store_changed');
    return [owner, payload.submissionId] as const;
  }

  private row(owner: string, id: string) {
    return this.db.prepare('SELECT target, fingerprint, state, result, error FROM deliveries WHERE owner=? AND id=?')
      .get(owner, id) as Row | undefined;
  }

  lookup(owner: string | undefined, payload: Record<string, any>) {
    const [who, id] = this.check(owner, payload);
    const target = String(payload.threadId || '');
    // Closing an unseen ID atomically makes "not sent" true even if its original frame arrives later.
    if (payload.verifyOnly !== true) {
      this.db.prepare("INSERT OR IGNORE INTO deliveries(owner,id,target,fingerprint,state,error) VALUES(?,?,?,'','rejected','turn_not_sent')")
        .run(who, id, target);
    }
    const row = this.row(who, id);
    if (!row) return { state: 'unknown' };
    if (row.target !== target) throw new Error('turn_delivery_target_mismatch');
    if (row.state === 'confirmed') return { state: 'confirmed', result: JSON.parse(row.result) as Result };
    if (row.state === 'rejected') return { state: 'rejected', error: row.error };
    return { state: this.active.has(who + ':' + id) ? 'pending' : 'unknown' };
  }

  async submit(owner: string | undefined, action: string, payload: Record<string, any>, dispatch: () => Promise<Result>) {
    const [who, id] = this.check(owner, payload);
    const fingerprint = createHash('sha256').update(JSON.stringify([action, payload])).digest('hex');
    const target = String(payload.threadId || '');
    const inserted = this.db.prepare("INSERT OR IGNORE INTO deliveries(owner,id,target,fingerprint,state) VALUES(?,?,?,?,'pending')")
      .run(who, id, target, fingerprint);
    if (!inserted.changes) {
      const existing = this.row(who, id)!;
      if (existing.target !== target || (existing.fingerprint && existing.fingerprint !== fingerprint)) throw new Error('turn_delivery_conflict');
      if (existing.state === 'confirmed') return JSON.parse(existing.result) as Result;
      throw new Error(existing.error || 'turn_delivery_unconfirmed');
    }
    const key = who + ':' + id;
    this.active.add(key);
    try {
      const result = await dispatch();
      if (!result?.threadId || (target && result.threadId !== target)) throw new Error('session_delivery_mismatch');
      const { threadId, turnId, delivery, executionRoute } = result;
      this.db.prepare("UPDATE deliveries SET state='confirmed',result=? WHERE owner=? AND id=?")
        .run(JSON.stringify({ threadId, turnId, delivery, executionRoute }), who, id);
      return result;
    } catch (error) {
      const code = error instanceof Error ? error.message : '';
      const rejected = definitelyNotSubmitted(code);
      this.db.prepare('UPDATE deliveries SET state=?,error=? WHERE owner=? AND id=?')
        .run(rejected ? 'rejected' : 'unknown', rejected ? code : '', who, id);
      throw error;
    } finally {
      this.active.delete(key);
    }
  }
}
