import { execFile } from 'node:child_process';
import { setTimeout as delay } from 'node:timers/promises';
import type { ManagedActivity } from './managed-activity.js';
import { stat } from 'node:fs/promises';
import { isAbsolute, resolve } from 'node:path';
import { promisify } from 'node:util';
import { isNamedNodeCheck, type CollabTask } from '../shared/collaboration.js';
import { gitCommit, publicationPath } from '../shared/publication-plan.js';
import { resolveAntigravityExecutable } from './antigravity-executable.js';
import { registeredGitBase } from './git-worktree.js';
import { ROOM_ATTACHMENT_MAX_WORKER_FILES } from '../shared/room-attachments.js';
import { boundedUtf8 } from './turn-diffs.js';
import { resolveAllowedWorkspace } from './workspace-policy.js';
import type { BotTurnModel } from './session-model-settings.js';

export type PublicationWorkspace = { projectId: string; workspace: string };
type Baseline = { head: string } | { blocker: 'workspace_unavailable' | 'git_baseline_missing' };

export class PublicationBaselines {
  private cache = new Map<string, { checked: number; result: Baseline }>();
  async report(requested: PublicationWorkspace[], roots: string[], collaborationRoots: string[], signal: AbortSignal) {
    const active = new Set(requested.map(entry => entry.workspace));
    for (const key of this.cache.keys()) if (!active.has(key)) this.cache.delete(key);
    const rows = [];
    for (const entry of requested) {
      let cached = this.cache.get(entry.workspace);
      if (!cached || Date.now() - cached.checked >= 30_000) {
        let result: Baseline = { blocker: 'workspace_unavailable' };
        try {
          if (!isAbsolute(entry.workspace)) throw new Error('absolute_path_required');
          const cwd = resolveAllowedWorkspace(roots, resolveAllowedWorkspace(collaborationRoots, entry.workspace));
          if ((await stat(cwd)).isDirectory()) {
            result = { blocker: 'git_baseline_missing' };
            const checkout = await registeredGitBase(cwd, signal);
            if (checkout && gitCommit.test(checkout.initial)) result = { head: checkout.initial };
          }
        } catch { signal.throwIfAborted(); }
        cached = { checked: Date.now(), result };
        this.cache.set(entry.workspace, cached);
      }
      rows.push({ ...entry, ...cached.result });
    }
    return rows;
  }
}

export function publicationAccess(task: CollabTask, canWrite: boolean) {
  if (!task.publicationId && !task.publicationRole) return undefined;
  if (!task.publicationId || !['work','review','planner','delivery'].includes(task.publicationRole ?? '') || task.roomMessageId ||
      task.reviewOfTaskId || task.resumeAfterReviewId || task.webSearch) throw new Error('collab_publication_invalid_assignment');
  if (task.workspaceEdits === false && task.worktreeMode === 'off') return 'read';
  if (!canWrite || (task.publicationRole !== 'work' && task.publicationRole !== 'delivery') || task.workspaceEdits !== true || task.worktreeMode !== 'required' ||
      !gitCommit.test(task.gitBaseline ?? '') || !task.allowedPaths?.length) throw new Error('collab_publication_invalid_assignment');
  for (const p of task.allowedPaths) if (publicationPath(p) !== p) throw new Error('collab_publication_invalid_path');
  return 'write';
}

function standaloneCommand(raw: unknown) {
  if (typeof raw !== 'string') return '';
  const wrapper = /^(?:(?:\/[\w/-]+\/)?(?:ba|z)?sh -lc|(?:"[^"\r\n]+[\\/](?:pwsh|powershell)\.exe"|(?:[\w:\\/-]+[\\/])?(?:pwsh|powershell)(?:\.exe)?)(?: -NoProfile)? -Command) (["'])([^"'\r\n]+)\1$/i;
  return (wrapper.exec(raw)?.[2] ?? raw).trim();
}

// A build can supply a package, never a test receipt.
export function observedDebugBuild(raw: unknown) {
  return /^(?:\.[\\/])?gradlew(?:\.bat)? (?:--(?:offline|no-daemon|max-workers=\d+|console=plain) )*(?::?app:)?assembleDebug(?: --(?:offline|no-daemon|max-workers=\d+|console=plain))*$/.test(standaloneCommand(raw));
}

// Report only a recognized command name and the runtime's integer exit status. Arguments may contain private values.
export function observedCheckCommand(raw: unknown, requestedChecks?: readonly string[]) {
  const command = standaloneCommand(raw);
  // A managed owner can name a test file on its own line. Only echo an exact match
  // already visible in the room, never arbitrary CLI arguments, paths or flags.
  if (requestedChecks?.includes(command) && isNamedNodeCheck(command)) return command;
  const gradle = /^(?:\.[\\/])?gradlew(?:\.bat)? (?:--(?:offline|no-daemon|max-workers=\d+|console=plain) )*(?:(?::[\w-]+)*:)?(test(?:[A-Z][A-Za-z0-9]*UnitTest)?|connected(?:[A-Z][A-Za-z0-9]*)?AndroidTest)(?: --tests [\w.$]+)?$/.exec(command);
  if (gradle) return 'gradlew ' + gradle[1];
  const safe = /^(npm(?:\.cmd)? (?:test|run (?:test|typecheck|check)(?::(?:unit|integration|e2e|web|node|extension|test|docs))?)|(?:pnpm|yarn) (?:test|typecheck|check)|node --test|pytest|python(?:3)? -m pytest|go test|cargo test|dotnet test)(?: --)?(?: [\w./][\w./@:-]*)*$/i.exec(command);
  return safe?.[1].toLowerCase().replace('npm.cmd', 'npm');
}

export function observedPublicationTest(raw: unknown, exitCode: unknown, requestedChecks?: readonly string[]) {
  if (typeof exitCode !== 'number' || !Number.isSafeInteger(exitCode) || Math.abs(exitCode) > 2147483648) return;
  const command = observedCheckCommand(raw, requestedChecks);
  if (command) return { command, exitCode };
}

const run = promisify(execFile);
export function publicationEnvironment() {
  return Object.fromEntries(Object.entries(process.env).filter(([key]) => !key.toUpperCase().startsWith('BRIDGE_')));
}

export const workerReplyPrompt = [
  'If you need a decision before continuing, your entire final reply must be a single JSON object: {"event":"ask","message":"your specific question"}.',
  'If access, permissions, scope or another dependency blocks the task, your entire final reply must be {"event":"escalation","message":"what is blocked and the decision needed"}. Do not add any text before or after an ask or escalation object.',
  'When finished, provide your normal handoff or {"event":"worker_done","message":"your changes and verification"}.',
].join('\n');

export function workerReport(result: string): { event: 'ask' | 'escalation' | 'worker_done'; message: string; artifacts?: string[] } | undefined {
  const text = result.trim();
  const fenced = /^```(?:json)?\s*\n([\s\S]*?)\n```$/i.exec(text);
  const raw = fenced?.[1] ?? text;
  if (!raw.startsWith('{')) return;
  try {
    const { event, message, artifacts } = JSON.parse(raw) ?? {};
    if ((event === 'ask' || event === 'escalation' || event === 'worker_done') && typeof message === 'string' && message.trim()) {
      return { event, message: message.trim().slice(0, event === 'worker_done' ? 6000 : 1200),
        ...(event === 'worker_done' && Array.isArray(artifacts) && artifacts.length <= ROOM_ATTACHMENT_MAX_WORKER_FILES &&
          artifacts.every(path => typeof path === 'string' && path.trim() && path.length <= 256) && { artifacts }) };
    }
  } catch { return undefined; }
}

export function publicationAgyArgs(cwd: string, paths: string[], model?: BotTurnModel) {
  const settings = { toolPermission: 'request-review', allowNonWorkspaceAccess: false, permissions: {
    allow: paths.map(path => 'write_file(' + resolve(cwd, path) + ')'),
    ask: [], deny: ['command(*)', 'unsandboxed(*)', 'read_url(*)', 'download_url(*)', 'execute_url(*)', 'mcp(*)',
      ...(!paths.length ? ['write_file(*)'] : [])],
  } };
  const schema = { type: 'object', properties: { text: { type: 'string' } }, required: ['text'], additionalProperties: false };
  return ['--sandbox', '--disable-slash-commands', ...(paths.length ? ['--mode', 'accept-edits'] : []),
    ...(model ? ['--model', model.model] : []), ...(model?.reasoningEffort ? ['--effort', model.reasoningEffort] : []),
    '--settings', JSON.stringify(settings), '--input-format', 'stream-json', '--output-format', 'stream-json', '--json-schema', JSON.stringify(schema)];
}

export function agyPublicationFailure(detail: unknown) {
  if (typeof detail === 'string') {
    const lines = detail.trim().split(/\r?\n/).slice(-8);
    if (lines.some(line => /^(?:error:\s*)?(?:unauthenticated|authentication required|not logged in|HTTP 401(?: Unauthorized)?)[.!]?$/i.test(line.trim()))) {
      return 'collab_agy_publication_login_required';
    }
    if (lines.some(line => /^(?:error:\s*)?(?:unexpected EOF|EOF|ECONNRESET|ETIMEDOUT)[.!]?$/i.test(line.trim()) ||
        /(?:transport|connection|upstream|request|rpc|Post "https?:\/\/)[^\n]{0,500}(?:unexpected EOF|: EOF|connection reset by peer|i\/o timeout)\s*$/i.test(line))) {
      return 'collab_agy_publication_network_error';
    }
  }
  return 'collab_agy_publication_process_failed';
}

export async function runPublicationAgy(bin: string, cwd: string, prompt: string, paths: string[], signal: AbortSignal, model?: BotTurnModel, activity?: ManagedActivity) {
  // The AGY stream does not have a separate tool clock. Once it has produced
  // output, only the regular task deadline may interrupt it.
  if (activity && !paths.length) signal = activity.watchRead(signal, true);
  const command = run(await resolveAntigravityExecutable(bin), publicationAgyArgs(cwd, paths, model),
    { cwd, signal, env: publicationEnvironment(), encoding: 'utf8', windowsHide: true, maxBuffer: 4 * 1024 * 1024 });
  if (activity) command.child.stdout?.on('data', () => activity.mark('reply'));
  const closed = activity && !paths.length && new Promise<boolean>(resolve => command.child.once('close', () => resolve(true)));
  command.child.stdin?.on('error', () => {});
  command.child.stdin?.end(JSON.stringify({ event: 'user', message: { content: prompt +
    '\nPut your complete response in the text field. When the task requests JSON, put that JSON document in text.' } }) + '\n');
  const { stdout } = await command.catch(async error => {
    // execFile can reject on AbortSignal before exit and stdio closure.
    if (closed && activity.stalledRead) activity.stopped = await Promise.race([closed, delay(5000, false, { ref: false })]);
    signal.throwIfAborted();
    throw new Error(agyPublicationFailure(error.stderr));
  });
  let answer;
  try { answer = stdout.trim().split(/\r?\n/).map(line => JSON.parse(line)).find(event => event.event === 'result')?.result; }
  catch { throw new Error('collab_agy_publication_invalid_response'); }
  if (answer?.status && answer.status !== 'SUCCESS') throw new Error(agyPublicationFailure(answer.error?.message ?? answer.error));
  if (answer?.status !== 'SUCCESS' || typeof answer.structured_output?.text !== 'string') throw new Error('collab_agy_publication_invalid_response');
  const bounded = boundedUtf8(answer.structured_output.text, 8192);
  return bounded.text + (bounded.truncated ? '\n… [truncated]' : '');
}
