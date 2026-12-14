export type SessionStatusSnapshot = {
  revision: number;
  threads: { id: string; status: string; waitingOnApproval?: boolean }[];
};

export const SESSION_STATUS_MAX_AGE_MS = 15_000;

type ThreadStatus = { id: string; status?: string; waitingOnApproval?: boolean };

function approvalFlag(row: ThreadStatus) {
  if (row.waitingOnApproval !== undefined) return row.waitingOnApproval;
  if (row.status === 'waitingOnApproval') return true;
  if (['idle', 'completed', 'failed', 'error', 'notLoaded'].includes(row.status || '')) return false;
}

// Scoped to one secure channel. A delayed list response must not undo a newer
// pushed status. Unchanged revisions do not extend the lifetime of cached data.
export class SessionStatusOverlay {
  private snapshot: SessionStatusSnapshot | null = null;
  private receivedAt = 0;
  private approvalEvents = new Map<string, { waiting: boolean; revision: number }>();
  approvalRevision = 0;

  accept(snapshot: SessionStatusSnapshot | null | undefined, now = Date.now(), started = this.approvalRevision) {
    if (!snapshot || !Number.isSafeInteger(snapshot.revision)
      || snapshot.revision <= (this.snapshot?.revision ?? -1) || !Array.isArray(snapshot.threads)) return false;
    this.snapshot = snapshot;
    this.receivedAt = now;
    this.acceptList(snapshot.threads, started);
    return true;
  }

  acceptList(rows: ThreadStatus[], started = this.approvalRevision) {
    // A running-only list (e.g. Antigravity) cannot disprove a pending approval.
    for (const row of rows) {
      const event = this.approvalEvents.get(row.id);
      if (event && event.revision <= started && approvalFlag(row) !== undefined) this.approvalEvents.delete(row.id);
    }
  }

  restoreApprovals(approvals: { threadId: string }[]) {
    // Events received on this connection supersede its initial overview.
    for (const { threadId } of approvals) {
      if (!this.approvalEvents.has(threadId)) this.observeApproval('approval.requested', { threadId });
    }
  }

  observeApproval(event: string, payload: Record<string, unknown>) {
    const id = String(payload.threadId || '');
    if (!id) return false;
    let waiting: boolean | undefined;
    if (event === 'approval.requested') waiting = true;
    else if (event === 'approval.resolved' || event === 'turn.ended' || event === 'turn.error') waiting = false;
    else if (event === 'desktop.state' && payload.status !== 'unknown' && typeof payload.waitingOnApproval === 'boolean') {
      waiting = payload.waitingOnApproval;
    }
    if (waiting === undefined || this.approvalEvents.get(id)?.waiting === waiting) return false;
    this.approvalEvents.set(id, { waiting, revision: ++this.approvalRevision });
    return true;
  }

  apply<T extends ThreadStatus>(sessions: T[], ownedThreadId = '', now = Date.now()): T[] {
    const statuses = new Map(this.snapshot && now - this.receivedAt <= SESSION_STATUS_MAX_AGE_MS
      ? this.snapshot.threads.map(row => [row.id, row]) : []);
    let changed = false;
    const next = sessions.map(session => {
      const desktop = statuses.get(session.id);
      const rawStatus = desktop?.status || session.status;
      const status = session.id === ownedThreadId || rawStatus === 'waitingOnApproval' ? 'active' : rawStatus;
      const waitingOnApproval = this.approvalEvents.get(session.id)?.waiting ?? (desktop && approvalFlag(desktop))
        ?? session.waitingOnApproval ?? (rawStatus === 'waitingOnApproval');
      if (status === session.status && waitingOnApproval === !!session.waitingOnApproval) return session;
      changed = true;
      return { ...session, status, waitingOnApproval };
    });
    return changed ? next : sessions;
  }
}

// The relay only needs aggregate counts. Never forward titles, thread IDs or approval text.
export function directTaskCounts(inbox: { rows: { state: string }[]; complete: boolean }, hasMore: boolean) {
  let running = 0, approval = 0;
  for (const row of inbox.rows) {
    if (row.state === 'approval') approval++;
    else if (row.state === 'running') running++;
  }
  return { running, approval, partial: hasMore || !inbox.complete };
}
