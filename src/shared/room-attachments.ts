export const ROOM_ATTACHMENT_MAX_BYTES = 8 * 1024 * 1024;
export const ROOM_ATTACHMENT_MAX_PROJECT_BYTES = 64 * 1024 * 1024;
export const ROOM_ATTACHMENT_MAX_FILES = 64;
export const ROOM_ATTACHMENT_MAX_PER_MESSAGE = 8;
export const ROOM_ATTACHMENT_MAX_TASK_FILES = 4;
export const ROOM_ATTACHMENT_MAX_WORKER_FILES = 4;
// Signed worker grants have separate storage so a build cannot exhaust the normal chat quota.
export const WORKER_ARTIFACT_MAX_BYTES = 128 * 1024 * 1024;
export const WORKER_ARTIFACT_PROJECT_BYTES = 512 * 1024 * 1024;
export const ROOM_ATTACHMENT_MAX_TASK_BYTES = 64 * 1024;
export const WORKER_EVIDENCE_DIR = '.aianywhere-evidence';

export function isRoomTaskText(attachment: Pick<RoomAttachment, 'name' | 'size'>) {
  return attachment.size <= 32 * 1024 && /\.(?:txt|md|log|csv|json|ya?ml)$/i.test(attachment.name);
}

/** This metadata can travel with a room message. The grant and the file bytes stay out of it. */
export type RoomAttachment = {
  id: string;
  projectId: string;
  name: string;
  size: number;
  sha256: string;
  createdAt: number;
  worker?: WorkerAttachmentScope;
  // Derived by the relay while receiving a worker file. Never supplied by a model.
  proofKind?: 'apk' | 'image' | 'archive' | 'pdf' | 'exe';
};

export type WorkerAttachmentScope = { taskId: string; attempt: number };
export type RoomAttachmentGrant = { url: string; token: string; expiresAt: number };
