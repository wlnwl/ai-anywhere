import { createHash } from 'node:crypto';
import { isDeepStrictEqual } from 'node:util';
import type { CollabAssignment } from '../shared/collaboration.js';
import { activityTimeout, transferPaths, type ManagedStage } from '../shared/managed-policy.js';
import { normalizeTurnProgress, type TurnProgress } from '../shared/turn-progress.js';

export function commandStage(command: unknown, test: boolean): ManagedStage {
  if (test) return 'test';
  if (typeof command !== 'string') return 'tool';
  if (/\b(?:assemble\w*|bundle\w*|build|compile\w*|make|ninja|cmake|javac|tsc|msbuild)\b/i.test(command)) return 'build';
  if (/\b(?:curl|wget|fetch|download|sdkmanager|restore|install|npm ci)\b/i.test(command)) return 'download';
  return 'tool';
}

// Stage and a monotonic counter are the entire heartbeat. No prompts, commands or tool output.
export class ManagedActivity {
  private stage: ManagedStage = 'model';
  private sequence = 0;
  private progress: TurnProgress = {};
  private summaryHash?: string;
  private sending = false;
  private readonly timer: NodeJS.Timeout;
  private tools = 0;
  private safe = true;
  private read?: { controller: AbortController; lastProgress: number; firstResponseOnly: boolean };
  ended = false;
  stopped = false;

  constructor(private readonly publish: (stage: ManagedStage, sequence: number) => Promise<unknown>) {
    this.timer = setInterval(() => this.send(), 15_000);
    this.timer.unref();
  }
  private send() {
    const read = this.read;
    // Leave the first warning window for slow models. The connector, not the
    // relay, can distinguish a silent read from a live command or approval.
    if (read && this.safe && !this.ended && this.tools === 0 &&
        (this.stage === 'model' || (this.stage === 'reply' && !read.firstResponseOnly)) &&
        Date.now() - read.lastProgress >= 2 * activityTimeout(this.stage, false)) {
      read.controller.abort(new Error('collab_managed_stop_unconfirmed'));
      return;
    }
    if (this.sending) return;
    this.sending = true;
    void this.publish(this.stage, this.sequence).catch(() => {}).finally(() => { this.sending = false; });
  }
  watchRead(signal: AbortSignal, firstResponseOnly = false) {
    this.read = { controller: new AbortController(), lastProgress: Date.now(), firstResponseOnly };
    return AbortSignal.any([signal, this.read.controller.signal]);
  }
  get stalledRead() { return this.read?.controller.signal.aborted === true; }
  mark(stage: ManagedStage = this.stage) {
    if (this.read) this.read.lastProgress = Date.now();
    ++this.sequence;
    const changed = this.stage !== stage;
    this.stage = stage;
    if (changed) this.send();
  }
  updateProgress(payload: unknown) {
    // Plan and file counts arrive independently. Replaying either snapshot is a heartbeat only.
    const next = { ...this.progress, ...normalizeTurnProgress(payload) };
    if (isDeepStrictEqual(next, this.progress)) return;
    this.progress = next;
    this.mark();
  }
  publicSummary(text: string) {
    const content = text.trim();
    if (!content) return;
    const hash = createHash('sha256').update(content).digest('hex');
    if (hash === this.summaryHash) return;
    this.summaryHash = hash;
    this.mark();
  }
  tool(stage: ManagedStage) { this.tools++; this.mark(stage); }
  toolDone() {
    if (!this.tools) this.safe = false;
    else this.tools--;
    this.mark(this.tools ? this.stage : 'model');
  }
  deny() { this.safe = false; this.mark('approval'); }
  fail() { this.ended = true; }
  get canPreserve() { return this.safe && this.ended && this.tools === 0; }
  close() { clearInterval(this.timer); }
}

export function checkedTransfer(assignment: CollabAssignment) {
  const transfer = assignment.task.roomManaged?.transfer;
  if (!transfer) return;
  const patch = assignment.patches?.[0];
  const paths = patch && transferPaths(patch.content);
  if (!assignment.managedControl || !assignment.task.workspaceEdits ||
      assignment.task.handover?.to !== assignment.task.deviceId || assignment.task.handover.to !== transfer.routeId ||
      assignment.task.handover.from !== assignment.task.targetDeviceId || transfer.routeId === assignment.task.targetDeviceId ||
      !patch || assignment.patches?.length !== 1 || patch.taskId !== transfer.sourceId ||
      assignment.task.roomManaged?.priorWorkId !== transfer.sourceId || assignment.task.gitBaseline !== transfer.base ||
      patch.base !== transfer.base || !paths || JSON.stringify(paths) !== JSON.stringify(transfer.paths) ||
      createHash('sha256').update(patch.content).digest('hex') !== transfer.hash)
    throw new Error('collab_managed_invalid_handoff');
  return paths;
}
