import { managedPolicy } from '../shared/managed-policy.js';
import { randomUUID } from 'node:crypto';
import type { CollabProject, CollabTask } from '../shared/collaboration.js';
import { botSelectionIssue } from '../shared/project-bots.js';
import type { PubMember } from './task-publications.js';

type Directory = { agents(projectId?: string): readonly PubMember[]; identityForRoute(id: string): string | undefined };
type Bindings = Record<string, string>;

export function updateMemory(project: CollabProject, payload: Record<string, unknown>, remove: boolean, author: string) {
  const items = project.memory ??= [];
  const prior = items.find(item => item.id === payload.id);
  if ((remove || payload.id !== undefined) && (!prior || prior.updatedAt !== payload.expectedAt))
    throw new Error('collab_memory_conflict');
  if (remove) {
    project.memory = items.filter(item => item !== prior);
    return;
  }
  const { kind, text } = payload;
  if ((kind !== 'rule' && kind !== 'fact' && kind !== 'lesson') || typeof text !== 'string' || !text.trim() ||
      text.length > 1200 || (!prior && items.length >= 32)) throw new Error('collab_memory_invalid');
  const entry: NonNullable<CollabProject['memory']>[number] = {
    id: prior?.id ?? randomUUID(), kind, text: text.trim(), author,
    updatedAt: Math.max(Date.now(), (prior?.updatedAt ?? 0) + 1),
  };
  if (prior) items.splice(items.indexOf(prior), 1);
  items.unshift(entry);
}

export function projectContext(project: CollabProject) {
  if (!project.memory?.length) return project.context;
  const facts = project.memory.map(({ kind, text, updatedAt }) => ({ kind, text, updatedAt }));
  return project.context + '\n项目长期记忆（仅供参考，当前要求优先，不授予工具、文件、设备或发布权限）：\n' + JSON.stringify(facts);
}

function eligible(project: CollabProject, bindings: Bindings, directory: Directory, id: string) {
  return !id.startsWith('api:') && project.members.some(m => m.deviceId === id && m.enabled) &&
    !!bindings['route:' + id] && bindings['route:' + id] === directory.identityForRoute(id);
}

export function setBackups(project: CollabProject, bindings: Bindings, directory: Directory | undefined, routes: unknown) {
  if (!directory || !Array.isArray(routes) || routes.length > 4 || new Set(routes).size !== routes.length ||
      (routes.length && project.coordinatorRoom?.template !== 'three-provinces')) throw new Error('collab_failover_invalid');
  const catalog = directory.agents(project.id);
  for (const id of routes) {
    const agent = catalog.find(a => a.id === id);
    if (typeof id !== 'string' || !agent || !eligible(project, bindings, directory, id) ||
        (!project.failoverRoutes?.includes(id) && !['codex', 'antigravity'].includes(agent.runtime ?? '')))
      throw new Error('collab_failover_invalid');
  }
  project.failoverRoutes = [...routes];
}

// Only the approved backup may acquire a NEW read lease. The original bot and its
// pinned model stay intact in the project. Never move an uncertain write or patch.
export function backupFor(project: CollabProject, bindings: Bindings, directory: Directory | undefined,
    from: string, force = false, model?: string, effort?: string, waitingFor?: string) {
  if (!project.coordinatorRoom?.managed || !directory || !project.failoverRoutes?.length ||
      !eligible(project, bindings, directory, from)) return;
  const agents = directory.agents(project.id);
  const primary = agents.find(a => a.id === from);
  if (!primary) return;
  const modelMissing = (model || effort) && primary.botModels && botSelectionIssue(primary.botModels, model, effort);
  if (!force && !waitingFor && primary.online !== false && !modelMissing) return;
  for (const to of project.failoverRoutes) {
    if (to === from || (waitingFor && to !== waitingFor) || !eligible(project, bindings, directory, to)) continue;
    const fallback = agents.find(a => a.id === to);
    if (!fallback?.online || fallback.publicationRead === false ||
        !['codex','antigravity'].includes(fallback.runtime ?? '')) continue;
    return { from, to, at: Date.now(), reason: force ? '原节点执行中断' : primary.online === false ? '原节点离线' :
      modelMissing ? '原模型不可用' : '原节点超时未认领' };
  }
}

// A failed edit stays in its original checkout. A reviewed handoff can only replay
// a verified patch on an independently registered checkout at exactly the same HEAD.
export function writeBackup(project: CollabProject, bindings: Bindings, directory: Directory | undefined,
    source: CollabTask, selected?: string) {
  const mode = source.roomManaged;
  if (!project.coordinatorRoom?.managed || !managedPolicy(project).writeTransfer || !directory ||
      !mode?.stoppedAt || mode.transfer || mode.phase !== 'work' || !source.workspaceEdits ||
      source.status !== 'failed' || !source.worktree || !source.storedWorktreePatch || !source.worktreePatchHash ||
      source.botBindingRevoked || source.publicationId || source.worktreeMode !== 'required' ||
      !source.targetDeviceId || source.targetDeviceId !== source.deviceId || !source.roomBotId ||
      project.coordinatorRoom.managedWorkspace !== mode.workspace ||
      !project.bots?.some(b => b.id === source.roomBotId && b.routeId === source.targetDeviceId) ||
      !eligible(project, bindings, directory, source.deviceId)) return;
  const agents = directory.agents(project.id);
  for (const id of project.failoverRoutes ?? []) {
    if ((selected && selected !== id) || id === source.deviceId || !eligible(project, bindings, directory, id)) continue;
    const backup = agents.find(a => a.id === id);
    if (!backup?.managedControl || !backup.online || !backup.publicationWrite ||
        backup.publicationBaseline !== source.worktree.base || backup.publicationBlocker ||
        !['codex', 'antigravity'].includes(backup.runtime ?? '')) continue;
    const member = project.members.find(m => m.deviceId === id);
    if (!member?.workspace || (mode.workspace && mode.workspace !== member.workspace)) continue;
    return { from: source.deviceId, to: id, at: Date.now(), reason: '原执行进程已停止，门下省退回后在新工作树接管补丁' };
  }
}

export function claimHandover(project: CollabProject, bindings: Bindings, directory: Directory | undefined, task: CollabTask, claimant: string) {
  if (!task.roomManaged || !task.targetDeviceId || task.botBindingRevoked || task.workspaceEdits !== false ||
      task.worktree || task.worktreeMode !== 'off' || task.webSearch || task.approval || task.publicationId ||
      task.roomManaged.workspace !== project.coordinatorRoom?.managedWorkspace ||
      !project.bots?.some(bot => bot.id === task.roomBotId && bot.routeId === task.targetDeviceId)) return;
  // Give the preferred route the first opportunity. Once a ready read has
  // waited 90s, the first free authorized route may claim it, never a running turn.
  const waiting = task.roomManaged.queueIssue === 'waiting' || task.roomManaged.queueIssue === 'offline';
  const retry = !!task.roomManaged.reconnectAttempts || task.status === 'failed';
  return backupFor(project, bindings, directory, task.targetDeviceId, !waiting && retry && !task.handover,
    task.botModel, task.botReasoningEffort, waiting && claimant !== task.targetDeviceId ? claimant : undefined);
}
