import type { CollabProject, CollabTask } from './collaboration.js';

export const managedDefaults = {
  maxReworks: 2, maxMinutes: 120, maxParallel: 4, maxRepeated: 2,
  diagnostics: true, writeTransfer: false,
};
export type ManagedPolicy = typeof managedDefaults;
export const managedBounds = {
  maxReworks: [0, 3], maxMinutes: [5, 480], maxParallel: [1, 6], maxRepeated: [2, 4],
} as const;
export const activityStages = ['model', 'tool', 'build', 'download', 'test', 'reply', 'approval', 'delivery'] as const;
export type ManagedStage = typeof activityStages[number];
export type ManagedActivity = {
  stage: ManagedStage;
  progressAt: number;
  heartbeatAt: number;
  sequence: number;
  warning?: 'stalled' | 'heartbeat' | 'deadline';
};

export function activityTimeout(stage: ManagedStage, writable: boolean) {
  if (stage === 'build' || stage === 'test') return 20 * 60_000;
  if (stage === 'download' || stage === 'delivery') return 12 * 60_000;
  return (writable ? 10 : 4) * 60_000;
}

export function managedPolicy(project: CollabProject) {
  return project.managedPolicy ?? managedDefaults;
}

export function sameRound(task: CollabTask, peer: CollabTask) {
  return !!peer.roomManaged && peer.roomMessageId === task.roomMessageId &&
    (peer.roomCourtRun ?? 1) === (task.roomCourtRun ?? 1);
}

// A transferred patch and its proof on the original writer can share the
// same attempt. Count the department once, using the new evidence.
export function managedWorkInRound(tasks: readonly CollabTask[]) {
  const work = tasks.filter(t => t.roomManaged?.phase === 'work');
  const attempt = Math.max(1, ...work.map(t => t.roomManaged!.attempt));
  const retained = [...tasks].reverse().find(t => t.roomManaged?.attempt === attempt &&
    t.roomManaged.retainedWorkIds)?.roomManaged?.retainedWorkIds ?? [];
  const replaced = new Set(work.map(t => t.roomManaged!.priorWorkId).filter(Boolean));
  const workers = work.filter(t => !replaced.has(t.id) &&
    (t.roomManaged!.attempt === attempt || retained.includes(t.id)));
  return { workers, retained };
}

// Only existing regular text files in a stopped worker's verified patch may be continued.
// A path is passed to Git, the filesystem and the backup CLI, so reject shell patterns and metadata.
export function transferPaths(content: string): string[] | undefined {
  if (!content.startsWith('diff --git ') || /^(?:old mode |new mode |new file |deleted file |rename |copy |GIT binary patch|Binary files |index .* (?:120000|160000))/m.test(content)) return;
  const paths: string[] = [];
  for (const file of content.split(/^diff --git /m).slice(1)) {
    const match = /^a\/([\w\u4e00-\u9fff][\w\u4e00-\u9fff./-]{0,199}) b\/\1\n(?:index [a-f0-9]+\.\.[a-f0-9]+(?: 100644)?\n)?--- a\/\1\n\+\+\+ b\/\1\n@@ /.exec(file);
    if (!match || match[1].split('/').some(segment => !segment || segment.startsWith('.') || segment.endsWith('.')) ||
        /(?:^|\/)(?:node_modules|secrets?|credentials|id_rsa|id_ed25519)(?:[./]|$)|\.(?:key|pem|p12|keystore|jks)$/i.test(match[1]) ||
        paths.length >= 32 || paths.includes(match[1])) return;
    paths.push(match[1]);
  }
  return paths.length ? paths : undefined;
}
