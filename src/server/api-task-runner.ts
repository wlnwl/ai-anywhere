import { channelBotModels } from './channel-bot-models.js';
import { publicError } from '../shared/protocol.js';
import type { AgentChannels } from './agent-channels.js';
import { botArkTurnTimeout } from './botark-native.js';
import type { CollaborationBoard } from './collaboration-board.js';
import type { ProjectBotDirectChats } from './project-bot-direct-chats.js';

/** API workers use the same durable claims and dependency checks as signed connectors. */
export class ApiTaskRunner {
  private active = new Map<string, Promise<void>>();
  private shutdown = new AbortController();
  private scheduleTimer?: NodeJS.Timeout;

  constructor(private board: CollaborationBoard, private channels: AgentChannels, private changed: () => void,
    private channelOccupied?: (id: string) => boolean, private botDirect?: ProjectBotDirectChats | null) {}

  busy(id: string) { return this.active.has(id); }

  wake() {
    if (this.shutdown.signal.aborted) return;
    clearTimeout(this.scheduleTimer);
    const now = Date.now();
    let next = this.board.nextScheduledApiAt(now);
    const ready = this.channels.list().filter(channel => {
      if (!channel.enabled || this.active.has(channel.id) || this.channelOccupied?.(channel.id)) return false;
      const resume = this.channels.health.queuedUntil(channel.id);
      if (!resume) return true;
      next = Math.min(next, resume);
      return false;
    });
    if (Number.isFinite(next)) {
      this.scheduleTimer = setTimeout(() => this.wake(), Math.min(next - now, 2_147_483_647));
      this.scheduleTimer.unref();
    }
    for (const channel of ready) {
      if (this.active.size >= 4) break;
      let assignment;
      let owner: CollaborationBoard | ProjectBotDirectChats = this.board;
      try {
        const capabilities = { botModels: channelBotModels(channel), webSearch: channel.webSearch === true, publicationRead: true };
        const claim = this.board.claim(channel.id, channel.id, true, capabilities);
        assignment = claim.assignment;
        if (claim.changed && !assignment) this.changed();
        if (!assignment && this.botDirect) {
          assignment = this.botDirect.claim(channel.id, channel.id, capabilities);
          owner = this.botDirect;
        }
      }
      catch {
        console.error('Could not claim an API agent task. Check the relay state directory.');
        return;
      }
      if (!assignment) continue;
      const id = channel.id;
      if (owner === this.board) this.changed();
      const run = async () => {
        const signal = AbortSignal.any([this.shutdown.signal, AbortSignal.timeout(botArkTurnTimeout(channel, 5 * 60_000))]);
        let status = 'completed';
        let result: string;
        try {
          const received = assignment.task.roomProgress ? () => {
            const changed = owner.roomMilestone(id, id, {
              projectId: assignment.projectId, taskId: assignment.task.id, claimId: assignment.claimId, kind: 'received',
            });
            if (changed && owner === this.board) this.changed();
          } : undefined;
          result = await this.channels.run(id, assignment, signal, received);
        } catch (error) {
          status = 'failed';
          result = publicError(error);
        }
        owner.finish(id, id, { projectId: assignment.projectId, taskId: assignment.task.id,
          claimId: assignment.claimId, status, result });
        if (owner === this.board) this.changed();
      };
      this.active.set(id, run().catch(() => {
        // Leave a claim that could not be persisted available for restart recovery.
        console.error('Could not persist the API agent result. Check the relay state directory.');
      }).finally(() => { this.active.delete(id); this.wake(); }));
    }
  }

  async close() {
    clearTimeout(this.scheduleTimer);
    this.shutdown.abort();
    await Promise.all(this.active.values());
  }
}
