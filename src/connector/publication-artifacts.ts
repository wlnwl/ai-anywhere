import { createHash } from 'node:crypto';
import { constants } from 'node:fs';
import { lstat, open, realpath } from 'node:fs/promises';
import { basename, relative, resolve } from 'node:path';
import { safeUploadName } from '../shared/file-upload.js';
import { normalizeBridgeUrl } from '../shared/protocol.js';
import { publicationPath } from '../shared/publication-plan.js';
import { WorkerFileProof } from '../shared/worker-file-proof.js';
import type { ArtifactSource } from './managed-artifacts.js';
import {
  WORKER_ARTIFACT_MAX_BYTES, ROOM_ATTACHMENT_MAX_WORKER_FILES, type RoomAttachment, type RoomAttachmentGrant,
} from '../shared/room-attachments.js';
import { fileSnapshot, readBoundedFile, sameFileSnapshot } from './bounded-file.js';

type ArtifactScope = { projectId: string; claimId: string };

async function artifactBytes(root: string, path: string, source: ArtifactSource) {
  if (typeof source !== 'string' && 'report' in source) return Buffer.from(source.report);
  const absolutePath = resolve(root, path);
  const original = await lstat(absolutePath);
  if (!original.isFile() || original.nlink !== 1 || relative(absolutePath, await realpath(absolutePath)) ||
      (typeof source !== 'string' && !sameFileSnapshot(source.expected, fileSnapshot(original)))) {
    throw new Error('collab_publication_artifact_path_invalid');
  }
  const handle = await open(absolutePath, constants.O_RDONLY | (constants.O_NOFOLLOW ?? 0) | (constants.O_NONBLOCK ?? 0));
  try {
    const opened = await handle.stat();
    if (!sameFileSnapshot(fileSnapshot(original), fileSnapshot(opened))) throw new Error('collab_publication_artifact_file_changed');
    const bytes = await readBoundedFile(handle, WORKER_ARTIFACT_MAX_BYTES, 'collab_publication_artifact', opened);
    if (typeof source !== 'string') {
      const proof = new WorkerFileProof(path);
      proof.update(bytes);
      if (proof.kind() !== 'apk') throw new Error('collab_publication_artifact_apk_invalid');
    }
    return bytes;
  } finally { await handle.close(); }
}

export async function uploadPublicationArtifacts(relayUrl: string, worktree: string, sources: readonly ArtifactSource[],
  grant: RoomAttachmentGrant, signal: AbortSignal, scope: ArtifactScope): Promise<RoomAttachment[]> {
  const paths = sources.map(source => typeof source === 'string' ? source : source.path);
  if (paths.length > ROOM_ATTACHMENT_MAX_WORKER_FILES || new Set(paths).size !== paths.length) {
    throw new Error('collab_publication_artifact_selection_invalid');
  }
  const requested = paths.map(publicationPath);
  if (!requested.length) return [];
  signal.throwIfAborted();

  const route = '/api/room-attachments/' + scope.projectId;
  if (!/^[A-Za-z0-9_-]{1,128}$/.test(scope.projectId) || grant.url !== route || !/^[A-Za-z0-9_-]{43}$/.test(grant.token)) {
    throw new Error('collab_publication_artifact_grant_invalid');
  }
  const endpoint = new URL(route, normalizeBridgeUrl(relayUrl));
  endpoint.protocol = endpoint.protocol === 'wss:' ? 'https:' : 'http:';
  const root = await realpath(worktree);
  const attachments: RoomAttachment[] = [];
  for (const [index, path] of requested.entries()) {
    signal.throwIfAborted();
    const bytes = await artifactBytes(root, path, sources[index]);

    const name = safeUploadName(basename(path));
    const sha256 = createHash('sha256').update(bytes).digest('hex');
    // A retry of the same file during the same claim reuses the relay upload ID.
    const digest = createHash('sha256').update(JSON.stringify([scope.projectId, scope.claimId, path, sha256])).digest('hex');
    const id = `${digest.slice(0, 8)}-${digest.slice(8, 12)}-8${digest.slice(13, 16)}-8${digest.slice(17, 20)}-${digest.slice(20, 32)}`;
    const response = await fetch(endpoint, {
      method: 'POST', redirect: 'error', signal, body: bytes,
      headers: { Authorization: 'Bearer ' + grant.token, 'Content-Type': 'application/octet-stream',
        'X-Attachment-Name': encodeURIComponent(name), 'X-Attachment-Id': id },
    }).catch(() => {
      signal.throwIfAborted();
      throw new Error('collab_publication_artifact_upload_failed');
    });
    if (!response.ok) {
      await response.body?.cancel();
      if (response.status === 413) throw new Error('collab_publication_artifact_too_large');
      if (response.status === 409) throw new Error('collab_publication_artifact_storage_full');
      throw new Error('collab_publication_artifact_upload_failed');
    }
    const payload = await response.json().catch(() => null) as { attachment?: Partial<RoomAttachment> } | null;
    signal.throwIfAborted();
    const uploaded = payload?.attachment;
    if (!uploaded || uploaded.id !== id || uploaded.projectId !== scope.projectId || uploaded.name !== name ||
        uploaded.size !== bytes.length || uploaded.sha256 !== sha256 || typeof uploaded.createdAt !== 'number' ||
        !Number.isSafeInteger(uploaded.createdAt) || uploaded.createdAt <= 0) {
      throw new Error('collab_publication_artifact_receipt_invalid');
    }
    attachments.push({ id, projectId: scope.projectId, name, size: bytes.length, sha256, createdAt: uploaded.createdAt });
  }
  return attachments;
}
