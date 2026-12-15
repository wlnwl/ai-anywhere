import { createHash } from 'node:crypto';
import { constants } from 'node:fs';
import { open, readFile, type FileHandle } from 'node:fs/promises';
import type { IncomingMessage, ServerResponse } from 'node:http';
import { join } from 'node:path';
import { pipeline } from 'node:stream/promises';
import { downloadRange } from './download-range.js';

const versionPattern = /^(?:0|[1-9]\d{0,8})(?:\.(?:0|[1-9]\d{0,8})){2}$/;
const base = '/downloads/android/';
const filename = 'AIAnywhere.apk';

// Only the operator's verified GitHub release is public. Never search a build,
// attachment, project or account directory, or fetch a user-provided URL.
export function androidReleaseHandler(registry: string | null) {
  const directory = registry && registry + '.android-releases';
  let verified = '';
  return async (request: IncomingMessage, response: ServerResponse, pathname: string) => {
    response.setHeader('Cache-Control', 'no-store');
    const missing = () => { response.writeHead(404); response.end(); };
    const metadata = pathname === base + 'latest.json';
    if (!directory || (!metadata && !pathname.endsWith('/' + filename))) return missing();

    let file: FileHandle | undefined;
    try {
      const { version, sha256, size } = JSON.parse(await readFile(join(directory, 'release.json'), 'utf8'));
      if (typeof version !== 'string' || !versionPattern.test(version) ||
          typeof sha256 !== 'string' || !/^[a-f0-9]{64}$/.test(sha256) ||
          !Number.isSafeInteger(size) || size < 1 || size > 256 * 1024 * 1024) return missing();
      const tag = 'android-v' + version;
      if (!metadata && pathname !== base + tag + '/' + filename) return missing();
      file = await open(join(directory, tag + '.apk'), constants.O_RDONLY | (constants.O_NOFOLLOW ?? 0));
      const stat = await file.stat();
      if (!stat.isFile() || stat.size !== size) return missing();
      const key = [sha256, stat.ino, stat.size, stat.ctimeMs, stat.mtimeMs].join(':');
      if (verified !== key) {
        const hash = createHash('sha256');
        for await (const part of file.createReadStream({ start: 0, autoClose: false })) hash.update(part);
        if (hash.digest('hex') !== sha256) return missing();
        verified = key;
      }

      if (metadata) {
        const body = JSON.stringify({ tag_name: tag, draft: false, prerelease: false, assets: [{
          name: filename, size, digest: 'sha256:' + sha256,
          browser_download_url: 'https://github.com/wlnwl/ai-anywhere/releases/download/' + tag + '/' + filename,
        }] });
        response.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8', 'Content-Length': Buffer.byteLength(body) });
        response.end(request.method === 'HEAD' ? undefined : body);
        return;
      }

      const range = downloadRange(request, response, size, '"' + sha256 + '"');
      if (!range) { response.writeHead(416); response.end(); return; }
      const { start, end, status } = range;
      response.writeHead(status, { 'Content-Type': 'application/vnd.android.package-archive',
        'Content-Disposition': 'attachment; filename="AIAnywhere.apk"', 'Content-Length': end - start + 1,
        'Cache-Control': 'public, max-age=86400, immutable' });
      if (request.method === 'HEAD') response.end();
      else await pipeline(file.createReadStream({ start, end }), response);
    } catch {
      if (!response.headersSent && !response.destroyed) missing();
      else if (!response.writableEnded) response.destroy();
    } finally {
      await file?.close();
    }
  };
}
