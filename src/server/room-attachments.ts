import { createHash, randomBytes, randomUUID } from 'node:crypto';
import { createReadStream, existsSync, mkdirSync, readFileSync, readdirSync, renameSync, rmSync, writeFileSync } from 'node:fs';
import { open } from 'node:fs/promises';
import type { IncomingMessage, ServerResponse } from 'node:http';
import { join } from 'node:path';
import { pipeline } from 'node:stream/promises';
import { WorkerFileProof } from './worker-file-proof.js';
import { safeUploadName } from '../shared/file-upload.js';
import type { CollabFile } from '../shared/collaboration.js';
import {
  WORKER_ARTIFACT_MAX_BYTES, WORKER_ARTIFACT_PROJECT_BYTES,
  ROOM_ATTACHMENT_MAX_BYTES, ROOM_ATTACHMENT_MAX_FILES, ROOM_ATTACHMENT_MAX_PER_MESSAGE, ROOM_ATTACHMENT_MAX_PROJECT_BYTES,
  ROOM_ATTACHMENT_MAX_TASK_BYTES, ROOM_ATTACHMENT_MAX_TASK_FILES, ROOM_ATTACHMENT_MAX_WORKER_FILES, isRoomTaskText,
  type RoomAttachment, type RoomAttachmentGrant, type WorkerAttachmentScope,
} from '../shared/room-attachments.js';

const prefix = '/api/room-attachments/';
const projectPattern = /^[A-Za-z0-9_-]{1,128}$/;
const idPattern = /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/;
type StoredFile = { metadata: RoomAttachment; bytes?: Buffer };
type Access = { projectId: string; expiresAt: number; authorized: () => boolean; worker?: WorkerAttachmentScope };

class HttpError extends Error {
  constructor(readonly status: number, message: string) { super(message); }
}

function writeJson(res: ServerResponse, status: number, value: unknown) {
  res.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8' });
  res.end(JSON.stringify(value));
}

export class RoomAttachments {
  private readonly grants = new Map<string, Access>();
  private readonly projects = new Map<string, Map<string, StoredFile>>();
  private uploads = 0;

  constructor(private readonly directory: string | null) {}

  grant(projectId: string, authorized: () => boolean, worker?: WorkerAttachmentScope): RoomAttachmentGrant {
    if (!projectPattern.test(projectId)) throw new Error('room_attachment_project_invalid');
    if (!authorized()) throw new Error('room_attachment_unauthorized');
    const now = Date.now();
    for (const [token, grant] of this.grants) if (grant.expiresAt <= now) this.grants.delete(token);
    if (this.grants.size >= 1024) throw new Error('room_attachment_grant_limit');
    const token = randomBytes(32).toString('base64url');
    const expiresAt = now + 5 * 60_000;
    this.grants.set(token, { projectId, expiresAt, authorized, worker });
    return { url: prefix + projectId, token, expiresAt };
  }

  private projectDir(projectId: string) {
    return this.directory && join(this.directory, createHash('sha256').update(projectId).digest('hex'));
  }

  private files(projectId: string) {
    if (!projectPattern.test(projectId)) throw new Error('room_attachment_project_invalid');
    let files = this.projects.get(projectId);
    if (files) return files;
    files = new Map<string, StoredFile>();
    const dir = this.projectDir(projectId);
    if (dir && existsSync(dir)) {
      for (const entry of readdirSync(dir, { withFileTypes: true })) {
        if (!entry.isDirectory()) continue;
        if (entry.name.startsWith('.pending-') && idPattern.test(entry.name.slice(9))) {
          rmSync(join(dir, entry.name), { recursive: true, force: true });
        } else if (idPattern.test(entry.name)) {
          const metadata: RoomAttachment = JSON.parse(readFileSync(join(dir, entry.name, 'meta.json'), 'utf8'));
          if (metadata.id !== entry.name || metadata.projectId !== projectId) throw new Error('room_attachment_store_invalid');
          files.set(entry.name, { metadata });
        }
      }
    }
    this.projects.set(projectId, files);
    return files;
  }

  list(projectId: string): RoomAttachment[] {
    return Array.from(this.files(projectId).values(), ({ metadata }) => ({ ...metadata }))
      .sort((a, b) => a.createdAt - b.createdAt || a.id.localeCompare(b.id));
  }

  resolve(projectId: string, ids: unknown): RoomAttachment[] {
    if (!Array.isArray(ids) || ids.length > ROOM_ATTACHMENT_MAX_PER_MESSAGE || new Set(ids).size !== ids.length) {
      throw new Error('room_attachment_selection_invalid');
    }
    const files = this.files(projectId);
    return ids.map(id => {
      if (typeof id !== 'string' || !idPattern.test(id)) throw new Error('room_attachment_selection_invalid');
      const file = files.get(id);
      if (!file) throw new Error('room_attachment_not_found');
      return { ...file.metadata };
    });
  }

  workerArtifacts(projectId: string, ids: unknown, worker: WorkerAttachmentScope): RoomAttachment[] {
    const files = this.resolve(projectId, ids);
    if (files.length > ROOM_ATTACHMENT_MAX_WORKER_FILES || files.some(file =>
      file.worker?.taskId !== worker.taskId || file.worker.attempt !== worker.attempt)) throw new Error('collab_worker_artifacts_invalid');
    return files;
  }

  taskText(projectId: string, ids: string[]): CollabFile[] {
    const entries = this.resolve(projectId, ids);
    if (entries.length > ROOM_ATTACHMENT_MAX_TASK_FILES || entries.some(item => !isRoomTaskText(item)) ||
        entries.reduce((size, item) => size + item.size, 0) > ROOM_ATTACHMENT_MAX_TASK_BYTES) {
      throw new Error('room_attachment_task_text_required');
    }
    const dir = this.projectDir(projectId);
    return entries.map(item => {
      const bytes = dir ? readFileSync(join(dir, item.id, 'content')) : this.files(projectId).get(item.id)!.bytes!;
      if (bytes.length !== item.size || createHash('sha256').update(bytes).digest('hex') !== item.sha256) {
        throw new Error('room_attachment_task_integrity');
      }
      try {
        const text = new TextDecoder('utf-8', { fatal: true }).decode(bytes);
        if (text.includes('\0')) throw new Error('binary');
        return { id: item.id, name: item.name, text, sha256: item.sha256 };
      } catch { throw new Error('room_attachment_task_text_required'); }
    });
  }

  removeProject(projectId: string) {
    if (!projectPattern.test(projectId)) throw new Error('room_attachment_project_invalid');
    for (const [token, grant] of this.grants) if (grant.projectId === projectId) this.grants.delete(token);
    this.projects.delete(projectId);
    const dir = this.projectDir(projectId);
    if (dir) rmSync(dir, { recursive: true, force: true });
  }

  private authorize(projectId: string, bearer?: string) {
    const token = bearer?.startsWith('Bearer ') ? bearer.slice(7) : '';
    const access = this.grants.get(token);
    if (!access || access.projectId !== projectId || access.expiresAt <= Date.now() || !access.authorized()) {
      throw new HttpError(401, 'room_attachment_unauthorized');
    }
    return access;
  }

  private async upload(req: IncomingMessage, projectId: string, worker?: WorkerAttachmentScope) {
    if (req.headers['content-type'] !== 'application/octet-stream') throw new HttpError(415, 'room_attachment_content_type');
    const encoded = req.headers['x-attachment-name'];
    let name: string;
    try { name = typeof encoded === 'string' ? decodeURIComponent(encoded).normalize('NFC') : ''; }
    catch { throw new HttpError(400, 'room_attachment_name_invalid'); }
    if (!name || safeUploadName(name) !== name) throw new HttpError(400, 'room_attachment_name_invalid');
    const requestedId = req.headers['x-attachment-id'];
    if (requestedId !== undefined && (typeof requestedId !== 'string' || !idPattern.test(requestedId))) {
      throw new HttpError(400, 'room_attachment_selection_invalid');
    }
    const limit = worker ? WORKER_ARTIFACT_MAX_BYTES : ROOM_ATTACHMENT_MAX_BYTES;
    if (Number(req.headers['content-length']) > limit) throw new HttpError(413, 'room_attachment_too_large');
    const files = this.files(projectId);
    const dir = this.projectDir(projectId);
    const pending = dir && join(dir, '.pending-' + randomUUID());
    const chunks: Buffer[] = [];
    const proof = worker ? new WorkerFileProof(name) : undefined;
    const hash = createHash('sha256');
    let size = 0;
    try {
      if (pending) mkdirSync(pending, { recursive: true, mode: 0o700 });
      const destination = pending ? await open(join(pending, 'content'), 'wx', 0o600) : undefined;
      try {
        for await (const chunk of req.iterator({ destroyOnReturn: false })) {
          size += chunk.length;
          if (size > limit) throw new HttpError(413, 'room_attachment_too_large');
          hash.update(chunk);
          proof?.update(chunk);
          if (destination) await destination.writeFile(chunk);
          else chunks.push(chunk);
        }
      } finally { await destination?.close(); }
      const metadata: RoomAttachment = { id: requestedId ?? randomUUID(), projectId, name, size,
        sha256: hash.digest('hex'), createdAt: Date.now(), ...(worker && { worker }) };
      const proofKind = proof?.kind();
      if (proofKind) metadata.proofKind = proofKind;
      // Another upload or a membership change may have completed while reading/writing the body.
      this.authorize(projectId, req.headers.authorization);
      const existing = files.get(metadata.id)?.metadata;
      if (existing) {
        if (existing.sha256 !== metadata.sha256 || existing.name !== metadata.name ||
            existing.worker?.taskId !== worker?.taskId || existing.worker?.attempt !== worker?.attempt) {
          throw new HttpError(409, 'room_attachment_id_conflict');
        }
        return existing;
      }
      if (worker && [...files.values()].filter(file => file.metadata.worker?.taskId === worker.taskId &&
          file.metadata.worker.attempt === worker.attempt).length >= ROOM_ATTACHMENT_MAX_WORKER_FILES) {
        throw new HttpError(409, 'collab_worker_artifacts_invalid');
      }
      const group = [...files.values()].filter(file => !!file.metadata.worker === !!worker);
      if (group.length >= ROOM_ATTACHMENT_MAX_FILES ||
          group.reduce((sum, file) => sum + file.metadata.size, size) > (worker ? WORKER_ARTIFACT_PROJECT_BYTES : ROOM_ATTACHMENT_MAX_PROJECT_BYTES)) {
        throw new HttpError(409, 'room_attachment_project_full');
      }
      if (dir && pending) {
        writeFileSync(join(pending, 'meta.json'), JSON.stringify(metadata), { mode: 0o600, flag: 'wx' });
        renameSync(pending, join(dir, metadata.id));
      }
      files.set(metadata.id, { metadata, ...(!dir && { bytes: Buffer.concat(chunks, size) }) });
      return metadata;
    } finally {
      if (pending) rmSync(pending, { recursive: true, force: true });
    }
  }

  async handle(req: IncomingMessage, res: ServerResponse): Promise<boolean> {
    const url = req.url ?? '';
    if (!url.startsWith(prefix)) return false;
    res.setHeader('Cache-Control', 'no-store');
    res.setHeader('X-Content-Type-Options', 'nosniff');
    res.setHeader('Content-Security-Policy', "default-src 'none'; sandbox");
    res.setHeader('Cross-Origin-Resource-Policy', 'same-origin');
    try {
      const parts = url.slice(prefix.length).split('/');
      const [projectId, id] = parts;
      if (!projectPattern.test(projectId) || (parts.length !== 1 && (parts.length !== 2 || !idPattern.test(id)))) {
        throw new HttpError(404, 'room_attachment_not_found');
      }
      const { worker } = this.authorize(projectId, req.headers.authorization);
      if (worker && (req.method !== 'POST' || id)) throw new HttpError(403, 'room_attachment_unauthorized');
      if (req.method === 'GET' && !id) writeJson(res, 200, { attachments: this.list(projectId) });
      else if (req.method === 'POST' && !id) {
        if (this.uploads >= 4) throw new HttpError(429, 'room_attachment_upload_busy');
        this.uploads++;
        try { writeJson(res, 201, { attachment: await this.upload(req, projectId, worker) }); }
        finally { this.uploads--; }
      } else if (req.method === 'GET' && id) {
        const file = this.files(projectId).get(id);
        if (!file) throw new HttpError(404, 'room_attachment_not_found');
        const encoded = encodeURIComponent(file.metadata.name).replace(/['()*]/g, c => '%' + c.charCodeAt(0).toString(16).toUpperCase());
        const { size, sha256 } = file.metadata;
        const tag = '"' + sha256 + '"';
        const range = req.headers['if-range'] && req.headers['if-range'] !== tag ? undefined : req.headers.range;
        let start = 0, end = size - 1;
        res.setHeader('Accept-Ranges', 'bytes');
        res.setHeader('ETag', tag);
        if (range !== undefined) {
          const parts = /^bytes=(\d*)-(\d*)$/.exec(range);
          if (parts) {
            start = parts[1] ? Number(parts[1]) : Math.max(0, size - Number(parts[2]));
            if (parts[1] && parts[2]) end = Math.min(Number(parts[2]), end);
          }
          if (!parts || start > end || start >= size) {
            res.setHeader('Content-Range', 'bytes */' + size);
            throw new HttpError(416, 'room_attachment_range_invalid');
          }
          res.setHeader('Content-Range', 'bytes ' + start + '-' + end + '/' + size);
        }
        res.writeHead(range === undefined ? 200 : 206, { 'Content-Type': 'application/octet-stream', 'Content-Length': end - start + 1,
          'Content-Disposition': "attachment; filename*=UTF-8''" + encoded });
        if (file.bytes) res.end(file.bytes.subarray(start, end + 1));
        else if (!size) res.end();
        else await pipeline(createReadStream(join(this.projectDir(projectId)!, id, 'content'), { start, end }), res);
      } else {
        res.setHeader('Allow', id ? 'GET' : 'GET, POST');
        throw new HttpError(405, 'room_attachment_method');
      }
    } catch (error) {
      if (!res.headersSent && !res.destroyed) {
        if (!req.complete) res.setHeader('Connection', 'close');
        writeJson(res, error instanceof HttpError ? error.status : 500,
          { error: error instanceof HttpError ? error.message : 'room_attachment_unavailable' });
      } else if (!res.writableEnded) res.destroy();
    }
    return true;
  }
}
