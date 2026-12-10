import { randomUUID } from 'node:crypto';
import { existsSync, mkdirSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { ROOM_REPLY_MILESTONES, type BotModelOption, type CollabAssignment, type ProjectBot } from '../shared/collaboration.js';
import type { DirectTurn } from '../shared/direct-chat.js';
import { botSelectionIssue, projectBotTaskFields } from '../shared/project-bots.js';
import { MAX_FRAME_BYTES } from '../shared/protocol.js';
import { directHistoryPage, directInput } from './direct-chats.js';
import { replaceFileSync } from './replace-file.js';

type Target = { projectName: string; bot: ProjectBot; workspace: string; identity: string; online?: boolean; botModels?: BotModelOption[] };
type RecordRow = {
  id: string; accountId: string; projectId: string; bot: ProjectBot; identity: string; workspace: string;
  turn: DirectTurn; claimId?: string; milestones?: string[];
};
type Payload = Record<string, unknown>;

/** Private turns never enter CollaborationBoard. Only the bound executor receives an assignment. */
export class ProjectBotDirectChats {
  private readonly records = new Map<string, RecordRow>();
  private readonly pending = new Set<string>();

  constructor(private readonly directory: string | null,
    private readonly resolve: (projectId: string, botId: string) => Target | undefined,
    private readonly changed: (accountId: string, projectId: string, botId: string) => void) {
    if (!directory || !existsSync(directory)) return;
    for (const name of readdirSync(directory).filter(name => name.endsWith('.json'))) {
      const row: RecordRow = JSON.parse(readFileSync(join(directory, name), 'utf8'));
      if (row.id + '.json' !== name) throw new Error('direct_history_unavailable');
      if (!row.turn.receivedAt && (row.turn.status === 'completed' ||
          (!row.bot.routeId.startsWith('api:') && row.milestones?.length))) {
        row.turn.receivedAt = row.turn.updatedAt;
      }
      this.records.set(row.id, row);
      if (row.turn.status !== 'pending') continue;
      if (row.claimId) this.fail(row, 'direct_delivery_unknown', false);
      else this.pending.add(row.id);
    }
  }

  private save(row: RecordRow, notify = true) {
    if (this.directory) {
      mkdirSync(this.directory, { recursive: true, mode: 0o700 });
      const path = join(this.directory, row.id + '.json');
      writeFileSync(path + '.tmp', JSON.stringify(row), { mode: 0o600 });
      replaceFileSync(path + '.tmp', path);
    }
    this.records.set(row.id, row);
    if (row.turn.status === 'pending') this.pending.add(row.id);
    else this.pending.delete(row.id);
    if (notify) this.changed(row.accountId, row.projectId, row.bot.id);
  }

  private dialog(accountId: string, projectId: string, botId: string) {
    return [...this.records.values()].filter(r => r.accountId === accountId && r.projectId === projectId && r.bot.id === botId)
      .sort((a, b) => a.turn.createdAt - b.turn.createdAt);
  }

  private fail(row: RecordRow, error: string, notify = true) {
    this.save({ ...row, turn: { ...row.turn, status: 'failed', error, updatedAt: Date.now() } }, notify);
  }

  private queuedTarget(row: RecordRow) {
    const target = this.resolve(row.projectId, row.bot.id);
    if (!target || target.bot.routeId !== row.bot.routeId || target.identity !== row.identity || target.workspace !== row.workspace) {
      this.fail(row, 'collab_bot_route_unavailable');
      return;
    }
    if (Date.now() - row.turn.createdAt > 8 * 60_000) {
      this.fail(row, 'direct_queue_timeout');
      return;
    }
    return target;
  }

  history(accountId: string, projectId: string, botId: string, before?: unknown) {
    const rows = this.dialog(accountId, projectId, botId);
    for (const row of rows) if (row.turn.status === 'pending' && !row.claimId) this.queuedTarget(row);
    return directHistoryPage(rows.map(r => this.records.get(r.id)!.turn), before);
  }

  send(accountId: string, projectId: string, botId: string, rawId: unknown, rawText: unknown) {
    const { clientMessageId, text } = directInput(rawId, rawText);
    const rows = this.dialog(accountId, projectId, botId);
    const prior = rows.find(r => r.turn.clientMessageId === clientMessageId);
    if (prior) {
      if (prior.turn.text !== text) throw new Error('direct_message_id_conflict');
      return prior.turn;
    }
    const target = this.resolve(projectId, botId);
    if (!target || target.online === false) throw new Error('collab_bot_route_unavailable');
    const now = Math.max(Date.now(), (rows.at(-1)?.turn.createdAt ?? 0) + 1);
    const turn: DirectTurn = { clientMessageId, text, status: 'pending', createdAt: now, updatedAt: now };
    this.save({ id: randomUUID(), accountId, projectId, bot: { ...target.bot }, identity: target.identity, workspace: target.workspace, turn });
    return turn;
  }

  claim(routeId: string, identity: string, capabilities: { botModels?: BotModelOption[]; botModelsPending?: boolean } = {}): CollabAssignment | null {
    for (const id of this.pending) {
      const row = this.records.get(id)!;
      if (row.claimId || row.bot.routeId !== routeId) continue;
      const target = this.queuedTarget(row);
      if (!target || identity !== row.identity) continue;
      const rows = this.dialog(row.accountId, row.projectId, row.bot.id);
      // Keep context ordered when two clients send to the same bot together.
      if (rows.some(r => r.turn.createdAt < row.turn.createdAt && r.turn.status === 'pending' &&
        (r.claimId || this.queuedTarget(r)))) continue;
      const issue = botSelectionIssue(capabilities.botModels, row.bot.model, row.bot.reasoningEffort);
      if (issue) {
        if (!capabilities.botModelsPending) this.fail(row, issue);
        continue;
      }
      const claimId = randomUUID(), now = Date.now();
      const previousResults = rows.filter(r => r.turn.status === 'completed' && r.turn.createdAt < row.turn.createdAt).slice(-8)
        .map(r => JSON.stringify({ user: r.turn.text.slice(0, 4000), assistant: r.turn.reply?.slice(0, 4000) }));
      const instructions = ['This is a private one-to-one conversation. Handle this message yourself and reply directly to the user in their language.',
        'Act as ' + JSON.stringify(row.bot.name) + '.', row.bot.instructions, 'Message:', row.turn.text].filter(Boolean).join('\n');
      const assignment: CollabAssignment = {
        projectId: 'bot-dm:' + id, projectName: target.projectName, context: '', claimId, workspace: row.workspace, files: [], previousResults,
        task: { id, roomMessageId: id, ...projectBotTaskFields(row.bot), title: row.bot.name, instructions,
          roomProgress: { claimedAt: now, events: [] }, worktreeMode: 'off', workspaceEdits: false, status: 'running',
          deviceId: routeId, targetDeviceId: routeId, fileIds: [], result: '', createdAt: row.turn.createdAt, updatedAt: now },
      };
      this.save({ ...row, claimId, turn: { ...row.turn, updatedAt: now } });
      return assignment;
    }
    return null;
  }

  private receipt(routeId: string, identity: string, payload: Payload) {
    const row = typeof payload.taskId === 'string' && this.records.get(payload.taskId);
    if (!row || payload.projectId !== 'bot-dm:' + row.id || row.bot.routeId !== routeId || row.identity !== identity ||
      !row.claimId || row.claimId !== payload.claimId) throw new Error('collab_claim_mismatch');
    return row;
  }

  roomMilestone(routeId: string, identity: string, payload: Payload) {
    const row = this.receipt(routeId, identity, payload);
    const kind = ROOM_REPLY_MILESTONES.find(value => value === payload.kind);
    if (!kind) throw new Error('collab_invalid_progress');
    if (row.turn.status !== 'pending' || row.milestones?.includes(kind)) return false;
    const at = Date.now();
    this.save({ ...row, milestones: [...(row.milestones ?? []), kind], turn: { ...row.turn, receivedAt: row.turn.receivedAt ?? at, updatedAt: at } });
    return true;
  }

  finish(routeId: string, identity: string, payload: Payload) {
    let row = this.receipt(routeId, identity, payload);
    if (payload.status !== 'completed' && payload.status !== 'failed') throw new Error('collab_invalid_status');
    if (row.turn.status !== 'pending') return { ok: true };
    // A failed result from a bound connector still proves it received the
    // assignment. The relay-side API runner may fail before contacting its model.
    if (!row.turn.receivedAt && (!routeId.startsWith('api:') || payload.status === 'completed')) {
      row = { ...row, turn: { ...row.turn, receivedAt: Date.now() } };
    }
    const result = payload.result;
    if (typeof result !== 'string' || !result.trim()) this.fail(row, 'direct_reply_empty');
    else if (payload.status === 'failed') this.fail(row, result.slice(0, 2000));
    else {
      const turn: DirectTurn = { ...row.turn, status: 'completed', reply: result, updatedAt: Date.now() };
      if (Buffer.byteLength(JSON.stringify(turn)) > MAX_FRAME_BYTES - 8192) this.fail(row, 'direct_reply_too_large');
      else this.save({ ...row, turn });
    }
    return { ok: true };
  }

  disconnected(claimId: string) {
    for (const id of this.pending) {
      const row = this.records.get(id)!;
      if (row.claimId !== claimId) continue;
      this.fail(row, 'direct_delivery_unknown');
      return true;
    }
    return false;
  }

  runningInProject(projectId: unknown, botId?: unknown) {
    for (const id of this.pending) {
      const row = this.records.get(id)!;
      if (row.claimId && row.projectId === projectId && (botId === undefined || row.bot.id === botId)) return true;
    }
    return false;
  }

  removeProject(projectId: string, botId?: string) {
    for (const row of this.records.values()) {
      if (row.projectId !== projectId || (botId !== undefined && row.bot.id !== botId)) continue;
      if (this.directory) rmSync(join(this.directory, row.id + '.json'), { force: true });
      this.pending.delete(row.id);
      this.records.delete(row.id);
    }
  }
}
