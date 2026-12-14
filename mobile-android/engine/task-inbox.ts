type Data = Record<string, any>;
export type InboxRow = { threadId: string; title: string; state: 'running' | 'approval' };
type Status = 'synced' | 'syncing' | 'unavailable' | 'offline';
type Reason = 'legacy' | 'partial' | 'read_failed';
const PREFIX = 'native-task-inbox-';
const POLL_MS = 15_000;

// One snapshot at a time on the selected computer's secure channel. Only metadata
// crosses the native UI bridge. Opening a row uses the normal per-chat approval flow.
export class TaskInbox {
  private enabled = false;
  private foreground = false;
  private timer?: ReturnType<typeof setTimeout>;
  private pending = '';
  private sequence = 0;
  private dirty = false;
  private sessions?: Data[];
  private legacy = false;
  private approvalHints = new Map<string, number>();

  constructor(private send: (id: string, action: string, payload: Data) => boolean,
    private publish: (rows: InboxRow[], status: Status, reason?: Reason, eligible?: ReadonlySet<string>) => void) {}

  private cancel() {
    clearTimeout(this.timer);
    this.pending = '';
    this.sessions = undefined;
    this.dirty = false;
  }

  reset() {
    this.cancel();
    this.approvalHints.clear();
    this.legacy = false;
    if (this.enabled) this.publish([], 'offline');
    this.enabled = false;
  }

  setForeground(active: boolean) {
    if (this.foreground === active) return;
    this.foreground = active;
    this.cancel();
    this.approvalHints.clear();
    if (active && this.enabled) {
      this.publish([], 'syncing');
      this.refresh();
    }
  }

  refresh() {
    if (!this.enabled) {
      this.enabled = true;
      this.publish([], 'syncing');
    }
    if (!this.foreground || this.pending) return;
    this.read('sessions.list', { includeTaskInbox: true });
  }

  private read(action: string, payload: Data) {
    clearTimeout(this.timer);
    this.pending = PREFIX + (++this.sequence);
    this.timer = setTimeout(() => this.failed(), 20_000);
    if (!this.send(this.pending, action, payload)) this.failed();
  }

  private finish(rows: InboxRow[], reason?: Reason) {
    const delay = this.dirty ? 400 : POLL_MS;
    // On legacy connectors the list may succeed even when the separate approval read times out.
    const eligible = reason === 'read_failed' && this.sessions
      ? new Set<string>(this.sessions.filter(s => s?.id && s.canStartNewSession !== false).map(s => s.id)) : undefined;
    this.cancel();
    this.publish(rows, reason ? 'unavailable' : 'synced', reason, eligible);
    this.timer = setTimeout(() => this.refresh(), delay);
  }

  private failed() {
    this.finish(this.sessions ? this.legacyRows([]) : [], 'read_failed');
  }

  private legacyRows(approvals: Data[]) {
    const pending = new Set(approvals.map(a => a?.threadId));
    const rows: InboxRow[] = [];
    for (const session of this.sessions ?? []) {
      if (!session?.id || session.canStartNewSession === false) continue;
      const status = String(session.status);
      const active = /^(active|running|inProgress|waiting)$/i.test(status);
      const waiting = /^waitingOnApproval$/i.test(status) || pending.has(session.id) || (this.approvalHints.get(session.id) ?? 0) > Date.now();
      if (active || waiting) rows.push({ threadId: session.id, title: session.title || session.id, state: waiting ? 'approval' : 'running' });
    }
    return rows;
  }

  accept(frame: Data) {
    if (frame.type === 'event') {
      if (!this.enabled || !this.foreground) return false;
      const { event, payload } = frame;
      if (!['approval.requested', 'approval.resolved', 'turn.started', 'turn.ended', 'sessions.status', 'desktop.state', 'task.notification'].includes(event)) return false;
      if (this.legacy && payload?.threadId) {
        if ((event === 'desktop.state' && payload.waitingOnApproval) || (event === 'task.notification' && payload.kind === 'approval')) {
          this.approvalHints.set(payload.threadId, Date.now() + 55_000);
        } else if (event === 'desktop.state' || event === 'turn.ended' || event === 'approval.resolved' ||
          (event === 'task.notification' && (payload.kind === 'completed' || payload.kind === 'failed'))) {
          this.approvalHints.delete(payload.threadId);
        }
      }
      // A burst of updates needs a single trailing read, including when it
      // arrives between the start and the reply of the current snapshot.
      if (!this.dirty) {
        this.dirty = true;
        if (!this.pending) {
          clearTimeout(this.timer);
          this.timer = setTimeout(() => { this.dirty = false; this.refresh(); }, 400);
        }
      }
      return false;
    }
    if ((frame.type !== 'response' && frame.type !== 'ack') || !String(frame.requestId ?? '').startsWith(PREFIX)) return false;
    if (frame.type !== 'response' || frame.requestId !== this.pending) return true;
    if (!frame.ok) { this.failed(); return true; }
    if (this.sessions) {
      if (!Array.isArray(frame.data?.approvals)) this.failed();
      else this.finish(this.legacyRows(frame.data.approvals), 'legacy');
    } else if (!Array.isArray(frame.data?.sessions)) {
      this.failed();
    } else if (Array.isArray(frame.data.taskInbox?.rows)) {
      this.legacy = false;
      const rows = frame.data.taskInbox.rows.filter((r: Data) => typeof r?.threadId === 'string' && (r.state === 'running' || r.state === 'approval'))
        .map((r: Data) => ({ threadId: r.threadId, title: String(r.title || r.threadId), state: r.state }));
      this.finish(rows, frame.data.taskInbox.complete === true ? undefined : 'partial');
    } else {
      this.legacy = true;
      this.sessions = frame.data.sessions;
      // Without a thread ID this existing read does not claim any turn's
      // event route. Targeting each active conversation would steal its stream.
      this.read('approval.pending', {});
    }
    return true;
  }
}
