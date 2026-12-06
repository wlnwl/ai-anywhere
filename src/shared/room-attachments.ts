export const ROOM_ATTACHMENT_MAX_BYTES = 8 * 1024 * 1024;
export const ROOM_ATTACHMENT_MAX_PROJECT_BYTES = 64 * 1024 * 1024;
export const ROOM_ATTACHMENT_MAX_FILES = 64;
export const ROOM_ATTACHMENT_MAX_PER_MESSAGE = 8;

/** This metadata can travel with a room message. The grant and the file bytes stay out of it. */
export type RoomAttachment = {
  id: string;
  projectId: string;
  name: string;
  size: number;
  sha256: string;
  createdAt: number;
};

export type RoomAttachmentGrant = { url: string; token: string; expiresAt: number };
