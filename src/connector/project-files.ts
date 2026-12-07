import { createHash, randomUUID } from 'node:crypto';
import { constants } from 'node:fs';
import { access, lstat, open, opendir, readdir, realpath, rename, unlink } from 'node:fs/promises';
import lockfile from 'proper-lockfile';
import { dirname, join, relative } from 'node:path';
import { PROJECT_FILE_LIMIT, type ProjectFileEntry } from '../shared/project-editor.js';
import { isPathWithinRoot } from './path-policy.js';
import { decodePreviewText, fileSnapshot, readBoundedFile, sameFileSnapshot } from './bounded-file.js';

const digest = (bytes: Buffer) => createHash('sha256').update(bytes).digest('hex');
const internalPrefix = '.aianywhere-editor-';

function allowedName(name: string) {
  return !!name && !/[\\/\x00-\x1f\x7f]/u.test(name) && name !== '.' && name !== '..' &&
    name.toLowerCase() !== '.git' && !name.toLowerCase().startsWith(internalPrefix) &&
    (process.platform !== 'win32' || (!/[:*?"<>|]|[. ]$/u.test(name) &&
      !/^(con|prn|aux|nul|com[1-9¹²³]|lpt[1-9¹²³])(?:\.|$)/iu.test(name)));
}

async function located(root: string, input: unknown, directory: boolean) {
  if (typeof input !== 'string' || input.length > 4096 || (!input && !directory)) throw new Error('workspace_path_invalid');
  const parts = input ? input.split('/') : [];
  if (parts.some(part => !allowedName(part))) throw new Error('workspace_path_invalid');
  const path = join(root, ...parts);
  if (relative(path, await realpath(path)) !== '') throw new Error('workspace_link_unsupported');
  const info = await lstat(path);
  if (directory ? !info.isDirectory() : !info.isFile() || info.nlink !== 1) throw new Error('workspace_file_unsupported');
  return { path, info };
}

async function readCurrent(root: string, path: unknown) {
  const target = await located(root, path, false);
  const handle = await open(target.path, constants.O_RDONLY | (constants.O_NOFOLLOW ?? 0) | (constants.O_NONBLOCK ?? 0));
  try {
    const info = await handle.stat();
    if (!sameFileSnapshot(fileSnapshot(target.info), fileSnapshot(info))) throw new Error('workspace_file_changed');
    const bytes = await readBoundedFile(handle, PROJECT_FILE_LIMIT, 'workspace', info);
    const raw = decodePreviewText(bytes, 'workspace');
    if (/[\x01-\x08\x0b\x0e-\x1f]/u.test(raw)) throw new Error('workspace_content_invalid');
    return { ...target, raw, revision: digest(bytes) };
  } finally { await handle.close(); }
}

export async function handleProjectFiles(action: string, payload: Record<string, unknown>, root: string, protectedPaths: readonly string[] = []) {
  const protectedPath = (path: string) => protectedPaths.some(privateRoot => isPathWithinRoot(path, privateRoot));
  try {
    if (protectedPath(root) || (typeof payload.path === 'string' && protectedPath(join(root, payload.path)))) {
      throw new Error('workspace_access_denied');
    }
    if (action === 'workspace.files.find') {
      if (typeof payload.query !== 'string' || !payload.query.trim() || payload.query.length > 250) throw new Error('workspace_query_invalid');
      const query = payload.query.trim().toLowerCase();
      const pending = [''];
      let scanned = 0;
      const files: string[] = [];
      while (pending.length) {
        const folder = pending.pop()!;
        let directory;
        try {
          const target = await located(root, folder, true);
          directory = await opendir(target.path);
        } catch (error) {
          if (folder && ['EACCES','ENOENT','ENOTDIR','EPERM'].includes((error as NodeJS.ErrnoException).code ?? '')) continue;
          throw error;
        }
        for await (const entry of directory) {
          if (++scanned > 20_000) return { files, truncated: true };
          if (!allowedName(entry.name)) continue;
          const child = folder ? folder + '/' + entry.name : entry.name;
          if (protectedPath(join(root, child))) continue;
          if (entry.isDirectory()) pending.push(child);
          else if (entry.isFile() && entry.name.toLowerCase().includes(query)) {
            files.push(child);
            if (files.length === 100) return { files, truncated: true };
          }
        }
      }
      return { files, truncated: false };
    }
    if (action === 'workspace.files.list') {
      const target = await located(root, payload.path ?? '', true);
      const entries: ProjectFileEntry[] = [];
      for (const entry of await readdir(target.path, { withFileTypes: true })) {
        if (protectedPath(join(target.path, entry.name))) continue;
        if (allowedName(entry.name) && (entry.isDirectory() || entry.isFile())) {
          entries.push({ name: entry.name, kind: entry.isDirectory() ? 'directory' : 'file' });
        }
      }
      const key = (entry: ProjectFileEntry) => (entry.kind === 'directory' ? '0' : '1') + entry.name;
      const cursor = payload.after;
      if (cursor !== undefined && (typeof cursor !== 'string' || cursor.length > 512)) throw new Error('workspace_cursor_invalid');
      const sorted = entries.filter(entry => cursor === undefined || key(entry) > cursor)
        .sort((a, b) => a.kind !== b.kind ? (a.kind === 'directory' ? -1 : 1) : a.name < b.name ? -1 : a.name > b.name ? 1 : 0);
      const page = sorted.slice(0, 200);
      return { entries: page, ...(sorted.length > page.length && { next: key(page[page.length - 1]) }) };
    }
    if (action !== 'workspace.files.read' && action !== 'workspace.files.save') throw new Error('unsupported_action');
    const current = await readCurrent(root, payload.path);
    const text = current.raw.replace(/^\uFEFF/u, '').replace(/\r\n?/gu, '\n');
    if (action === 'workspace.files.read') return { text, revision: current.revision };

    if (typeof payload.text !== 'string' || /[\x00-\x08\x0b\x0e-\x1f]/u.test(payload.text) ||
        Buffer.byteLength(payload.text) > PROJECT_FILE_LIMIT || typeof payload.revision !== 'string' ||
        !/^[0-9a-f]{64}$/.test(payload.revision)) throw new Error('workspace_edit_invalid');
    if (current.revision !== payload.revision) throw new Error('workspace_file_changed');
    if (payload.text === text) return { revision: current.revision };
    // Keep existing line endings, including mixed-EOL files. New lines inherit the local style.
    const endings = current.raw.match(/\r\n?|\n/gu) ?? [];
    const before = text.split('\n');
    const after = payload.text.replace(/\r\n?/gu, '\n').split('\n');
    let suffix = 0;
    while (suffix < before.length && suffix < after.length && before[before.length - 1 - suffix] === after[after.length - 1 - suffix]) suffix++;
    const body = after.map((line, i) => {
      if (i === after.length - 1) return line;
      const aligned = i >= after.length - suffix ? i + before.length - after.length : i;
      return line + (endings[aligned] ?? endings.at(-1) ?? '\n');
    }).join('');
    const bytes = Buffer.from((current.raw.startsWith('\uFEFF') ? '\uFEFF' : '') + body);
    if (bytes.length > PROJECT_FILE_LIMIT) throw new Error('workspace_too_large');
    await access(current.path, constants.W_OK);
    // All connectors editing this checkout contend for the same short-lived lock.
    const directory = dirname(current.path);
    const lockKey = process.platform === 'win32' ? current.path.toLowerCase() : current.path;
    const lockPath = join(directory, internalPrefix + digest(Buffer.from(lockKey)) + '.lock');
    let compromised = false;
    const release = await lockfile.lock(current.path, { lockfilePath: lockPath, realpath: false,
      stale: 30_000, retries: 0, onCompromised: () => { compromised = true; } }).catch(error => {
      if (error.code === 'ELOCKED') throw new Error('workspace_file_busy');
      throw error;
    });
    const temporary = join(directory, internalPrefix + randomUUID());
    let created = false;
    try {
      const output = await open(temporary, 'wx', current.info.mode);
      created = true;
      try {
        await output.writeFile(bytes);
        await output.chmod(current.info.mode & 0o777);
        await output.sync();
      } finally { await output.close(); }
      const latest = await located(root, payload.path, false);
      if (!sameFileSnapshot(fileSnapshot(current.info), fileSnapshot(latest.info))) throw new Error('workspace_file_changed');
      if (compromised) throw new Error('workspace_file_busy');
      await rename(temporary, current.path);
      created = false;
      return { revision: digest(bytes) };
    } finally {
      try { if (created) await unlink(temporary); }
      finally { if (!compromised) await release(); }
    }
  } catch (error) {
    const code = (error as NodeJS.ErrnoException).code;
    if (code === 'ENOENT' || code === 'ENOTDIR') throw new Error('workspace_file_missing');
    if (code === 'EACCES' || code === 'EPERM' || code === 'EROFS') throw new Error('workspace_file_denied');
    if (code) throw new Error('workspace_file_io_error');
    throw error;
  }
}
