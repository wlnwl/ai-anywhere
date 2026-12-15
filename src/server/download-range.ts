import type { IncomingMessage, ServerResponse } from 'node:http';

// Room evidence and the public Android binary both support resuming a single range.
export function downloadRange(req: IncomingMessage, res: ServerResponse, size: number, tag: string) {
  res.setHeader('Accept-Ranges', 'bytes');
  res.setHeader('ETag', tag);
  const range = req.headers['if-range'] && req.headers['if-range'] !== tag ? undefined : req.headers.range;
  if (range === undefined) return { start: 0, end: size - 1, status: 200 };

  const parts = /^bytes=(\d*)-(\d*)$/.exec(range);
  if (parts) {
    const start = parts[1] ? Number(parts[1]) : Math.max(0, size - Number(parts[2]));
    const end = parts[1] && parts[2] ? Math.min(Number(parts[2]), size - 1) : size - 1;
    if (start <= end) {
      res.setHeader('Content-Range', 'bytes ' + start + '-' + end + '/' + size);
      return { start, end, status: 206 };
    }
  }
  res.setHeader('Content-Range', 'bytes */' + size);
}
