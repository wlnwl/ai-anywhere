import type { PublicationDeliveryReceipt, PublicationGitHubTarget } from './publication-delivery.js';
import type { IssueReference } from './issue-reference.js';
import type { PublicationAnnotation } from './publication-review.js';
import type { RoomAttachment } from './room-attachments.js';

export type CollabFile = {
  id: string;
  name: string;
  text: string;
  sha256?: string;
};

export type CollabMember = {
  deviceId: string;
  workspace: string;
  enabled: boolean;
};

export type ProjectWorkspace = { id: string; name: string; routeId?: string; agentId?: string; createdAt: number };

export type BotModelOption = { id: string; label?: string; efforts: string[] };
export type ProjectBot = { id: string; name: string; routeId: string; instructions: string; model?: string; reasoningEffort?: string };

export const COLLAB_ROOM_MAX_TEXT = 4000;
export const COLLAB_ROOM_MAX_TARGETS = 4;
export const COLLAB_ROOM_MAX_MESSAGES = 120;
export const COLLAB_ROOM_MAX_TURNS = 8;
export const COLLAB_ROOM_MAX_CALL_DEPTH = 2;

export type CollabRoomMessage = {
  id: string;
  workspaceId?: string;
  authorId: string;
  authorName: string;
  text: string;
  targetDeviceIds: string[];
  /** All addressed agents confirmed delivery, or another member received an unaddressed discussion post. */
  receivedAt?: number;
  receivedTargetIds?: string[];
  explicitTargetDeviceIds?: string[];
  clientSentAt?: number;
  publicationId?: string;
  attachments?: RoomAttachment[];
  webSearch?: boolean;
  createdAt: number;
};

export type CollabStatus = 'queued' | 'running' | 'completed' | 'failed' | 'cancelled';
export type PublicationStep = {
  key: string; title: string; assigneeId: string; permission: 'read' | 'write'; paths: string[]; dependsOn: string[]; deliverable: string;
  attachmentIds?: string[];
  fileIds?: string[];
};
export type PublicationPlan = { steps: PublicationStep[]; reviewerId: string; baseline?: string; layout?: Record<string, { x: number; y: number }>;
  brief?: { constraints: string; acceptance: string } };
export type PublicationAgent = { managedControl?: boolean; runtime?: string; online?: boolean; publicationRead?: boolean; publicationWrite?: boolean; publicationDelivery?: boolean;
  publicationBaseline?: string; publicationBlocker?: string };
export type CollabPublication = {
  workspaceId?: string;
  startGateId?: string;
  issueLinks?: IssueReference[];
  id: string; authorId: string; authorName: string; goal: string; constraints: string; acceptance: string; revision: number;
  status: 'planning' | 'blocked' | 'proposed' | 'executing' | 'completed'; createdAt: number; confirmedAt?: number;
  coordinatorId?: string; manual?: boolean; mode?: 'compare'; selectedCandidateId?: string;
  plannerTaskId?: string; plan?: PublicationPlan; blocker?: string; canReplan?: boolean;
  previousPlan?: { revision: number; plan: PublicationPlan };
  round?: number;
  deliveryTaskId?: string;
  archivedAt?: number;
  candidateAnnotations?: PublicationAnnotation[];
};
export type CollabReviewEvidence = { deviceId: string | null; reason: string; worktree?: CollabTask['worktree'] };
export type PublicationWorkerEvent = {
  id: string; attempt: number; event: 'ask' | 'escalation'; message: string;
  createdAt: number; reply?: string; repliedAt?: number;
};

export const ROOM_REPLY_MILESTONES = ['received', 'started', 'tool', 'testing', 'reply'] as const;
export type RoomReplyMilestone = typeof ROOM_REPLY_MILESTONES[number];

export type CollabTask = {
  handover?: { from: string; to: string; at: number; reason: string };
  id: string;
  decisionGate?: { createdBy: string; releasedBy?: string; releasedName?: string; releasedAt?: number };
  schedule?: { at: number; createdBy: string; startedAt?: number; cancelledBy?: string; cancelledAt?: number };
  issueLinks?: IssueReference[];
  title: string;
  instructions: string;
  targetDeviceId: string | null;
  dependsOnTaskId?: string | null;
  prerequisiteIds?: string[];
  workflowId?: string;
  scope?: string;
  expectedOutput?: string;
  workspaceEdits?: boolean;
  webSearch?: boolean;
  roomMessageId?: string;
  roomRetries?: Array<{ at: number; name: string; outcome: string }>;
  roomProgress?: { claimedAt: number; events: Array<{ kind: RoomReplyMilestone; at: number }> };
  roomAgentName?: string;
  roomBotId?: string;
  botBindingRevoked?: true;
  roomWorkerBotIds?: string[];
  roomCourtStage?: 'draft' | 'review' | 'dispatch';
  roomCourtRevision?: true;
  roomCourtRun?: number;
  roomManaged?: {
    phase: 'office' | 'work' | 'acceptance' | 'summary';
    attempt: number;
    workspace?: string;
    verdict?: 'passed' | 'rework' | 'blocked';
    reason?: string;
    reconnectingAt?: number;
    reconnectAttempts?: number;
    activity?: import('./managed-policy.js').ManagedActivity;
    startedAt?: number;
    deadline?: number;
    reworkLimit?: number;
    repeated?: number;
    stoppedAt?: number;
    transfer?: { hash: string; sourceId: string; routeId: string; paths: string[]; base: string };
    queueIssue?: 'offline' | 'waiting' | 'capacity';
    priorWorkId?: string;
    summaryRetry?: true;
    systemSummaryCause?: 'collab_agy_publication_invalid_response' | 'collab_agy_publication_network_error' |
      'collab_room_no_final_reply' | 'collab_managed_read_stalled';
    dispatchRetry?: true;
    failureKind?: 'evidence' | 'tests' | 'implementation' | 'execution' | 'review' | 'external' | 'stalled';
    recovery?: 'verify' | 'repair' | 'retry' | 'manual';
    retainedWorkIds?: string[];
    checklist?: Array<{
      kind: 'patch' | 'tests' | 'file' | 'screenshot' | 'device' | 'review';
      label: string;
      status: 'pending' | 'passed' | 'missing';
      evidence?: string;
    }>;
    deviceTarget?: string;
    deviceTestMatched?: true;
  };
  roomCourtPreviousDispatchId?: string;
  roomAndroidDiagnostics?: true;
  roomSummaryTaskIds?: string[];
  roomDispatchIssue?: 'collab_room_busy' | 'collab_room_worker_unavailable' | 'collab_room_invalid_assignment' | 'collab_room_revision_unavailable';
  botModel?: string;
  botReasoningEffort?: string;
  roomParentTaskId?: string;
  roomReturnForTaskId?: string;
  roomCallerName?: string;
  roomCallDepth?: number;
  publicationId?: string;
  publicationRole?: 'planner' | 'work' | 'review' | 'delivery';
  publicationStepKey?: string;
  publicationRound?: number;
  reworkOfCandidateId?: string;
  allowedPaths?: string[];
  gitBaseline?: string;
  publicationTests?: { command: string; exitCode: number }[];
  publicationAttachmentIds?: string[];
  publicationAttachmentHashes?: Record<string, string>;
  publicationArtifacts?: RoomAttachment[];
  artifactIssue?: string;
  workerAttempt?: number;
  workerEvents?: PublicationWorkerEvent[];
  workerHistory?: {
    attempt: number; deviceId: string | null; worktree?: CollabTask['worktree']; result: string; completedAt: number;
    artifacts?: RoomAttachment[];
  }[];
  deliveryTarget?: PublicationGitHubTarget;
  deliveryReceipt?: PublicationDeliveryReceipt;
  reviewOfTaskId?: string;
  reviewEvidence?: CollabReviewEvidence;
  reviewDecision?: 'retry' | 'blocked';
  resumeAfterReviewId?: string;
  reviewResumeError?: string;
  worktreeMode?: 'auto' | 'required' | 'off';
  worktree?: { path: string; branch: string; base: string };
  integration?: true;
  worktreePatchScope?: 'integrated';
  worktreePatchHash?: string;
  storedWorktreePatch?: boolean;
  approval?: { id: string; summary: string; decision: 'allow' | 'deny' | null };
  fileIds: string[];
  status: CollabStatus;
  deviceId: string | null;
  result: string;
  createdAt: number;
  updatedAt: number;
};

export type CollabProject = {
  memory?: Array<{ id: string; kind: 'rule' | 'fact' | 'lesson'; text: string; updatedAt: number; author: string }>;
  failoverRoutes?: string[];
  managedPolicy?: import('./managed-policy.js').ManagedPolicy;
  id: string;
  name: string;
  context: string;
  members: CollabMember[];
  workspaces?: ProjectWorkspace[];
  bots?: ProjectBot[];
  coordinatorRoom?: {
    leadBotId: string;
    workerBotIds: string[];
    template?: 'three-provinces';
    managed?: boolean;
    managedWorkspace?: string;
    draftBotId?: string;
    reviewBotId?: string;
  };
  roomResponderIds?: string[];
  roomMessages?: CollabRoomMessage[];
  publications?: CollabPublication[];
  reviewDeviceId?: string;
  coordinatorId?: string;
  tasks: CollabTask[];
  createdAt: number;
};

export type CollabAssignment = {
  projectId: string;
  projectName: string;
  context: string;
  workspace: string;
  task: CollabTask;
  claimId: string;
  roomToolApprovals?: true;
  roomAndroidDiagnostics?: true;
  largePatchesSupported?: boolean;
  allowConflictResolution?: true;
  workerReplies?: true;
  workerArtifacts?: true;
  previousResults: string[];
  requestedChecks?: string[];
  requestedArtifacts?: { debugApk?: true; testReport?: true };
  managedControl?: { remainingMs: number; preserveWork: boolean };
  review?: CollabReviewEvidence & { taskId: string; title: string; instructions: string; scope?: string; expectedOutput?: string; workflowId?: string };
  resumeWorktree?: CollabTask['worktree'];
  patches?: Array<{ taskId: string; base: string; content: string }>;
  files: CollabFile[];
};

export const COLLAB_PATCH_MAX_BYTES = 256 * 1024;
export const COLLAB_FILE_MAX_BYTES = 32 * 1024;
export const COLLAB_PROJECT_MAX_FILE_BYTES = 256 * 1024;
export const COLLAB_TASK_MAX_FILE_BYTES = 64 * 1024;
export const COLLAB_PROJECT_MAX_FILES = 32;

export function taskPrerequisites(task: CollabTask) {
  return task.prerequisiteIds ?? (task.dependsOnTaskId ? [task.dependsOnTaskId] : []);
}

export function courtContinuation(thread: readonly CollabTask[], dispatch: CollabTask | undefined) {
  if (!dispatch || (dispatch.status !== 'completed' && dispatch.status !== 'failed') ||
      thread.some(task => task.status === 'queued' || task.status === 'running')) return;

  const summary = thread.find(task => task.roomReturnForTaskId === dispatch.id && !task.roomParentTaskId);
  const failedManagedSummary = summary?.roomManaged?.phase === 'summary' && summary.status === 'failed';
  if (thread.some(task => task.roomParentTaskId === dispatch.id) && summary?.status !== 'completed' && !failedManagedSummary) return;
  return { dispatch, summary };
}

export function isNamedNodeCheck(command: string) {
  return command.length <= 512 && /^node --test (?:\.\/)?(?:[\w-]+\/)*[\w.-]+\.(?:test|spec)\.[cm]?[jt]s$/.test(command);
}
