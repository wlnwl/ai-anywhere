import { randomUUID } from 'node:crypto';

type Counts = { running: number; approval: number; partial: boolean; updatedAt: number };

// Bound to a signed live socket. A disconnected device never inherits an old count.
export class DirectActivity<Socket extends object> {
  private readonly rows = new WeakMap<Socket, { requestedAt: number; id?: string; counts?: Counts }>();

  read(socket: Socket, refresh: (id: string) => void, now = Date.now()) {
    const row = this.rows.get(socket) ?? { requestedAt: -Infinity };
    if (now - row.requestedAt >= (row.id ? 22_000 : 10_000)) {
      row.requestedAt = now;
      row.id = randomUUID();
      this.rows.set(socket, row);
      refresh(row.id);
    }
    return row.counts && now - row.counts.updatedAt < 35_000 ? row.counts : undefined;
  }

  record(socket: Socket, id: string, value: Record<string, unknown>, now = Date.now()) {
    const row = this.rows.get(socket);
    const { running, approval, partial } = value;
    if (!id || row?.id !== id || now - row.requestedAt >= 22_000 || typeof partial !== 'boolean' ||
        typeof running !== 'number' || !Number.isSafeInteger(running) || running < 0 ||
        typeof approval !== 'number' || !Number.isSafeInteger(approval) || approval < 0) {
      throw new Error('collab_direct_snapshot_invalid');
    }
    const old = row.counts;
    delete row.id;
    row.counts = { running, approval, partial, updatedAt: now };
    return !old || now - old.updatedAt >= 35_000 ||
      old.running !== running || old.approval !== approval || old.partial !== partial;
  }
}
