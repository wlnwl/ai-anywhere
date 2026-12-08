import { execFile } from 'node:child_process';
import { resolveAntigravityExecutable } from './antigravity-executable.js';

type QuotaWindow = { usedPercent: number; windowDurationMins: number | null; resetsAt: number | null };
type QuotaLimit = { limitId: string; limitName: string; primary: QuotaWindow | null; secondary: null; unavailableReason?: string };

function unavailable(reason: string) {
  return { provider: 'antigravity', rateLimits: null, rateLimitsByLimitId: {}, unavailableReason: reason };
}

/** Decode only public quota fields. Do not forward CLI response text or account metadata. */
export function parseAntigravityQuota(output: string) {
  let value: any;
  try { value = JSON.parse(output); } catch { return unavailable('invalid_response'); }
  if (value?.status !== 'SUCCESS' || value?.command?.name !== 'usage') return unavailable('read_failed');
  const groups = value.command.data?.groups;
  if (!Array.isArray(groups)) return unavailable('invalid_response');
  const limits: Record<string, QuotaLimit> = {};
  for (const [groupIndex, group] of groups.slice(0, 24).entries()) {
    if (!Array.isArray(group?.buckets)) continue;
    for (const [index, bucket] of group.buckets.slice(0, 8).entries()) {
      if (!bucket || typeof bucket !== 'object') continue;
      const id = typeof bucket.id === 'string' && /^[a-z0-9_-]{1,64}$/i.test(bucket.id)
        ? bucket.id : `group-${groupIndex}-window-${index}`;
      const name = typeof group.name === 'string' ? group.name.replace(/[\u0000-\u001f\u007f]/g, '').slice(0, 100) : 'Antigravity';
      const fraction = bucket.remaining_fraction;
      const valid = typeof fraction === 'number' && Number.isFinite(fraction) && fraction >= 0 && fraction <= 1;
      const reset = typeof bucket.reset_time === 'string' ? Date.parse(bucket.reset_time) / 1000 : NaN;
      limits[id] = {
        limitId: id, limitName: name, secondary: null,
        primary: valid ? {
          usedPercent: (1 - fraction) * 100,
          windowDurationMins: bucket.window === 'weekly' ? 10080 : bucket.window === '5h' ? 300 : null,
          resetsAt: Number.isSafeInteger(reset) && reset > 0 ? reset : null,
        } : null,
        ...(!valid ? { unavailableReason: 'missing_window' } : {}),
      };
    }
  }
  return { provider: 'antigravity', rateLimits: null, rateLimitsByLimitId: limits,
    ...(!Object.keys(limits).length ? { unavailableReason: 'no_windows' } : {}) };
}

/** agy usage is a read-only command; it neither creates a chat nor submits a model prompt. */
export async function readAntigravityQuota(options: {
  bin?: string; appDataDir?: string; execFileFn?: typeof execFile;
} = {}) {
  const executable = await resolveAntigravityExecutable(options.bin);
  return new Promise<ReturnType<typeof parseAntigravityQuota>>(resolve => {
    const args = ['usage', '--json', ...(options.appDataDir ? ['--app-data-dir', options.appDataDir] : [])];
    (options.execFileFn || execFile)(executable, args, { windowsHide: true, timeout: 20_000, maxBuffer: 1024 * 1024 }, (error, output, stderr) => {
      if (!error) { resolve(parseAntigravityQuota(String(output || ''))); return; }
      const detail = String(stderr || '');
      const reason = error.code === 'ENOENT' ? 'cli_unavailable' : error.killed ? 'timed_out'
        : /not logged in|not authenticated|login required|sign in required/i.test(detail) ? 'authentication_required'
        : /unknown (?:command|subcommand)|unrecognized (?:command|subcommand)/i.test(detail) ? 'unsupported'
        : 'read_failed';
      resolve(unavailable(reason));
    });
  });
}
