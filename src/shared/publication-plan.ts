import type { AgentMentionTarget } from './agent-mentions.js';
import { COLLAB_PROJECT_MAX_FILES, type PublicationAgent, type PublicationPlan, type PublicationStep } from './collaboration.js';
import { ROOM_ATTACHMENT_MAX_TASK_FILES } from './room-attachments.js';

type Member = AgentMentionTarget & PublicationAgent;
export const gitCommit = /^(?:[a-f\d]{40}|[a-f\d]{64})$/i;

export function publicationPathsOverlap(a: readonly string[], b: readonly string[]) {
  return a.some((x) =>
    b.some((y) => {
      const left = x.normalize('NFC').toLowerCase(),
        right = y.normalize('NFC').toLowerCase();
      return left === right || left.startsWith(right + '/') || right.startsWith(left + '/');
    })
  );
}

function record(value: unknown, fields: string[]): Record<string, unknown> {
  if (
    !value ||
    typeof value !== 'object' ||
    Array.isArray(value) ||
    Object.keys(value).some((key) => !fields.includes(key))
  ) {
    throw new Error('collab_publication_invalid_plan');
  }
  return value as Record<string, unknown>;
}

function line(v: unknown, limit: number) {
  if (typeof v !== 'string' || !v.trim() || v.length > limit) throw new Error('collab_publication_invalid_plan');
  return v.trim();
}

function array(v: unknown, limit: number) {
  if (!Array.isArray(v) || v.length > limit) throw new Error('collab_publication_invalid_plan');
  return v;
}

export function publicationPath(v: unknown) {
  const path = line(v, 256);
  if (
    path !== v ||
    path
      .split('/')
      .some(
        (segment) =>
          !segment ||
          segment === '.' ||
          segment === '..' ||
          /^(?:\.git(?:~\d+)?|git~\d+|con|prn|aux|nul|com[1-9]|lpt[1-9])(?:\.|$)/i.test(segment) ||
          /[ .]$|[\\:*?"<>|\x00-\x1f\x7f\[\]{}]/.test(segment)
      )
  )
    throw new Error('collab_publication_invalid_path');
  return path;
}

export function publicationMemberIssue(agent: Member | undefined, write: boolean) {
  if (!agent || agent.online === false) return 'collab_publication_member_offline';
  if (agent.publicationBlocker === 'workspace_unavailable') return agent.publicationBlocker;
  if (!agent.publicationRead || (write && (!agent.publicationWrite || agent.id.startsWith('api:')))) {
    return agent.publicationBlocker || 'collab_publication_capability_required';
  }
  if (write && agent.publicationBlocker) return agent.publicationBlocker;
  if (write && !gitCommit.test(agent.publicationBaseline ?? '')) return 'collab_publication_baseline_required';
}

function publicationResponse(text: string) {
  const fenced = /^```(?:json)?\s*\n([\s\S]*?)\n```$/i.exec(text.trim());
  try {
    return JSON.parse(fenced?.[1] ?? text);
  } catch {
    return undefined;
  }
}

export function publicationPlannerBlocker(text: string): string | undefined {
  const blocker = publicationResponse(text)?.blocker;
  return typeof blocker === 'string' && blocker.trim() ? blocker.trim() : undefined;
}

export function parsePublicationPlan(text: string, members: readonly Member[], mode?: 'compare'): PublicationPlan {
  return validatePublicationPlan(publicationResponse(text), members, mode);
}

export function validatePublicationPlan(input: unknown, members: readonly Member[], mode?: 'compare', allowAttachments = false): PublicationPlan {
  const plan = record(input, ['steps', 'reviewerId', 'baseline', 'layout', 'brief']);
  let brief: PublicationPlan['brief'];
  if (plan.brief !== undefined) {
    const values = record(plan.brief, ['constraints', 'acceptance']);
    const constraints = values.constraints === undefined || values.constraints === '' ? '' : line(values.constraints, 2000);
    const acceptance = values.acceptance === undefined || values.acceptance === '' ? '' : line(values.acceptance, 2000);
    brief = { constraints, acceptance };
  }
  const reviewerId = line(plan.reviewerId, 128);
  const reviewerIssue = publicationMemberIssue(
    members.find((a) => a.id === reviewerId),
    false
  );
  if (reviewerIssue) throw new Error(reviewerIssue);
  let baseline: string | undefined;
  const steps = array(plan.steps, 8).map((input): PublicationStep => {
    const fields = ['key', 'title', 'assigneeId', 'permission', 'paths', 'dependsOn', 'deliverable'];
    if (allowAttachments) fields.push('attachmentIds', 'fileIds');
    const step = record(input, fields);
    const key = line(step.key, 32),
      assigneeId = line(step.assigneeId, 128);
    if (!/^[A-Za-z0-9_-]+$/.test(key) || (step.permission !== 'read' && step.permission !== 'write'))
      throw new Error('collab_publication_invalid_plan');
    if (assigneeId === reviewerId) throw new Error('collab_publication_independent_reviewer_required');
    const member = members.find((a) => a.id === assigneeId);
    const issue = publicationMemberIssue(member, step.permission === 'write');
    if (issue) throw new Error(issue);
    const paths = [...new Set(array(step.paths, 24).map(publicationPath))];
    if (step.permission === 'write') {
      if (!paths.length) throw new Error('collab_publication_invalid_path');
      const base = member!.publicationBaseline!.toLowerCase();
      if (baseline && base !== baseline) throw new Error('collab_publication_baseline_mismatch');
      baseline = base;
    }
    const attachmentIds = step.attachmentIds === undefined ? [] : [...new Set(array(step.attachmentIds, ROOM_ATTACHMENT_MAX_TASK_FILES).map(id => line(id, 36)))];
    const fileIds = step.fileIds === undefined ? [] : [...new Set(array(step.fileIds, COLLAB_PROJECT_MAX_FILES).map(id => line(id, 36)))];
    return {
      key,
      assigneeId,
      permission: step.permission,
      title: line(step.title, 160),
      deliverable: line(step.deliverable, 2000),
      paths,
      dependsOn: [...new Set(array(step.dependsOn, 8).map((v) => line(v, 32)))],
      ...(attachmentIds.length > 0 && { attachmentIds }),
      ...(fileIds.length > 0 && { fileIds })
    };
  });
  if (!steps.length || new Set(steps.map((s) => s.key)).size !== steps.length)
    throw new Error('collab_publication_invalid_plan');
  if (plan.baseline !== undefined && plan.baseline !== baseline) throw new Error('collab_publication_baseline_mismatch');
  let layout: PublicationPlan['layout'];
  if (plan.layout !== undefined) {
    const positions = record(plan.layout, steps.map(step => step.key));
    layout = Object.fromEntries(Object.entries(positions).map(([key, position]) => {
      const { x, y } = record(position, ['x', 'y']);
      if (typeof x !== 'number' || !Number.isFinite(x) || typeof y !== 'number' || !Number.isFinite(y)) {
        throw new Error('collab_publication_invalid_layout');
      }
      return [key, { x, y }];
    }));
  }
  if (mode === 'compare') {
    const scope = [...steps[0].paths].sort();
    if (steps.length < 2 || new Set(steps.map(step => step.assigneeId)).size !== steps.length ||
        steps.some(step => step.permission !== 'write' || step.dependsOn.length ||
          step.paths.length !== scope.length || [...step.paths].sort().some((path, i) => path !== scope[i]))) {
      throw new Error('collab_publication_invalid_candidates');
    }
    return { steps, reviewerId, baseline, ...(layout && { layout }), ...(brief && { brief }) };
  }
  const ordered: PublicationStep[] = [];
  while (ordered.length < steps.length) {
    const next = steps.find(
      (s) => !ordered.includes(s) && s.dependsOn.every((key) => ordered.some((prev) => prev.key === key))
    );
    if (!next) throw new Error('collab_publication_invalid_dependencies');
    for (const earlier of ordered) {
      if (
        (next.permission === 'write' || earlier.permission === 'write') &&
        !next.dependsOn.includes(earlier.key) &&
        publicationPathsOverlap(next.paths, earlier.paths)
      )
        next.dependsOn.push(earlier.key);
    }
    ordered.push(next);
  }
  return { steps: ordered, reviewerId, ...(baseline && { baseline }), ...(layout && { layout }), ...(brief && { brief }) };
}

export function parsePublicationReview(raw: string): { decision: 'pass' | 'changes_requested'; evidence: string } | undefined {
  const result = publicationResponse(raw);
  if ((result?.decision === 'pass' || result?.decision === 'changes_requested') && typeof result.evidence === 'string' && result.evidence.trim()) {
    return { decision: result.decision, evidence: result.evidence.trim() };
  }
}
