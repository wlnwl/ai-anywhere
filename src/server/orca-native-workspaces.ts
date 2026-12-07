import { readFileSync } from 'node:fs';
import { posix, win32 } from 'node:path';
import { z } from 'zod';
import type { OrcaWorktreeTarget } from './orca-worktree-target.js';

export type NativeOrcaTarget = Pick<OrcaWorktreeTarget, 'platform' | 'deviceIdentity' | 'workspace'>
  & Partial<Pick<OrcaWorktreeTarget, 'worktree'>>;

const nativeWorkspace = z.object({
  deviceIdentity: z.string().trim().min(1).max(256),
  workspace: z.string().trim().min(1).max(4096),
  webUrl: z.string().url().max(8192),
});

function nativeWebUrl(raw: string) {
  const url = new URL(raw);
  const local = ['127.0.0.1', 'localhost', '[::1]'].includes(url.hostname);
  if ((!local || url.protocol !== 'http:') && url.protocol !== 'https:') throw new Error('orca_runtime_insecure_origin');
  if (url.username || url.password || url.search || !url.pathname.endsWith('/web-index.html')) {
    throw new Error('orca_runtime_invalid_web_url');
  }
  if (url.hash && !new URLSearchParams(url.hash.slice(1)).get('pairing')?.startsWith('orca://pair?')) {
    throw new Error('orca_runtime_invalid_pairing');
  }
  return url;
}

export function loadNativeOrcaWorkspaces(registryPath: string | null) {
  if (!registryPath) return [];
  let data: string;
  try {
    data = readFileSync(registryPath + '.orca-workspaces.json', 'utf8');
  } catch (error) {
    if ((error as NodeJS.ErrnoException).code === 'ENOENT') return [];
    throw error;
  }
  return decodeNativeOrcaWorkspaces(JSON.parse(data));
}

export function decodeNativeOrcaWorkspaces(raw: unknown) {
  return z.array(nativeWorkspace).max(50).parse(raw).map(row => ({ ...row, url: nativeWebUrl(row.webUrl) }));
}

export function matchNativeOrcaWorkspace(
  workspaces: ReturnType<typeof decodeNativeOrcaWorkspaces>,
  target: NativeOrcaTarget,
) {
  const paths = target.platform === 'win32' ? win32 : posix;
  return workspaces.find(row => row.deviceIdentity === target.deviceIdentity
    && paths.isAbsolute(row.workspace)
    && paths.relative(row.workspace, target.workspace) === '');
}

export function findNativeOrcaWorkspace(
  workspaces: ReturnType<typeof decodeNativeOrcaWorkspaces>,
  target: NativeOrcaTarget,
  relayOrigin: string,
) {
  const runtime = matchNativeOrcaWorkspace(workspaces, target);
  if (!runtime) throw new Error('orca_runtime_not_configured');
  // Orca's independent credentials and the AI Anywhere login must have separate browser origins.
  if (runtime.url.origin === new URL(relayOrigin).origin) throw new Error('orca_runtime_same_origin');
  return {
    webUrl: runtime.url.href,
    path: target.worktree?.path ?? target.workspace,
    ...(target.worktree && { branch: target.worktree.branch }),
  };
}
