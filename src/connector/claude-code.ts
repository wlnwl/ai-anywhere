import { execFile } from 'node:child_process';
import { constants } from 'node:fs';
import { access } from 'node:fs/promises';
import { delimiter, isAbsolute, join } from 'node:path';
import { tmpdir } from 'node:os';
import { boundedUtf8 } from './turn-diffs.js';
import type { BotModelOption } from '../shared/collaboration.js';
import type { BotTurnModel } from './session-model-settings.js';

const environmentKeys = new Set([
  'PATH','PATHEXT','HOME','USERPROFILE','SYSTEMROOT','SYSTEMDRIVE','COMSPEC','APPDATA','LOCALAPPDATA',
  'PROGRAMDATA','PROGRAMFILES','PROGRAMFILES(X86)','TEMP','TMP','TMPDIR','LANG','LC_ALL','LC_CTYPE',
  'XDG_CONFIG_HOME','XDG_CACHE_HOME','XDG_DATA_HOME','HTTPS_PROXY','HTTP_PROXY','ALL_PROXY','NO_PROXY',
  'SSL_CERT_FILE','NODE_EXTRA_CA_CERTS','CLAUDE_CONFIG_DIR','CLAUDE_CODE_GIT_BASH_PATH',
  'ANTHROPIC_API_KEY','ANTHROPIC_AUTH_TOKEN','ANTHROPIC_BASE_URL','CLAUDE_CODE_OAUTH_TOKEN',
]);

async function executable(bin: string) {
  const names = isAbsolute(bin) ? [bin] : (process.env.PATH || '').split(delimiter)
    .filter(dir => isAbsolute(dir) && !/[\\/]/.test(bin))
    .map(dir => join(dir, process.platform === 'win32' && !bin.toLowerCase().endsWith('.exe') ? bin + '.exe' : bin));
  for (const path of names) {
    try { await access(path, constants.X_OK); return path; } catch { /* try the next PATH entry */ }
  }
  throw new Error('claude_code_executable_not_found');
}

async function claudeCommand(bin: string) {
  const path = await executable(bin);
  const script = /\.(?:mjs|cjs|js)$/i.test(path);
  return {
    file: script ? process.execPath : path,
    args: [...(script ? [path] : []), '-p', '--restricted', '--strict-mcp-config', '--settings', '{"disableAllHooks":true}', '--no-session-persistence'],
    env: Object.fromEntries(Object.entries(process.env).filter(([name]) => environmentKeys.has(name.toUpperCase()))),
  };
}

export async function listClaudeBotModels(bin: string, signal: AbortSignal): Promise<BotModelOption[]> {
  const { file, args, env } = await claudeCommand(bin);
  const requestId = 'bot-model-catalog';
  const stdout = await new Promise<string>((resolve, reject) => {
    const child = execFile(file, [...args, '--tools', '', '--input-format', 'stream-json', '--output-format', 'stream-json', '--verbose'],
      { cwd: tmpdir(), env, timeout: 15_000, signal, windowsHide: true, maxBuffer: 1024 * 1024 },
      (err, output) => err ? reject(new Error('claude_code_catalog_unavailable')) : resolve(output));
    child.stdin?.on('error', () => {});
    child.stdin?.end(JSON.stringify({ type: 'control_request', request_id: requestId, request: { subtype: 'initialize', hooks: {} } }) + '\n');
  });
  for (const line of stdout.trim().split(/\r?\n/)) {
    if (!line) continue;
    const packet = JSON.parse(line);
    if (packet.type !== 'control_response' || packet.response?.request_id !== requestId || packet.response.subtype !== 'success') continue;
    const rows = packet.response.response?.models;
    if (!Array.isArray(rows)) return [];
    return rows.filter(m => typeof m?.value === 'string' && m.value).map(m => ({
      id: m.value, label: typeof m.displayName === 'string' ? m.displayName : m.value,
      efforts: m.supportsEffort !== false && Array.isArray(m.supportedEffortLevels) ? m.supportedEffortLevels.filter((s: unknown) => typeof s === 'string') : [],
    }));
  }
  return [];
}

export async function runClaudeCode(bin: string, cwd: string, prompt: string, edits: boolean, signal: AbortSignal, webSearch = false,
  allowedPaths?: string[], model?: BotTurnModel) {
  const command = await claudeCommand(bin);
  signal.throwIfAborted();
  const args = [...command.args, '--permission-mode', 'dontAsk', '--disallowedTools', 'mcp__*', '--output-format', 'json',
    ...(model ? ['--model', model.model] : []), ...(model?.reasoningEffort ? ['--effort', model.reasoningEffort] : []),
    '--tools', 'Read,Glob,Grep' + (edits ? ',Edit,Write' : '') + (webSearch ? ',WebSearch' : '')];
  const editRules = allowedPaths ? allowedPaths.flatMap(p => ['Edit(./' + p + ')', 'Edit(./' + p + '/**)']) : ['Edit(./**)'];
  const allowed = [...(edits ? editRules : []), ...(webSearch ? ['WebSearch'] : [])];
  if (allowed.length) args.push('--allowedTools', ...allowed); // Claude checks Write against Edit rules as well.
  return new Promise<string>((done, fail) => {
    let killTimer: NodeJS.Timeout | undefined;
    const child = execFile(command.file, args,
      { cwd, env: command.env, encoding: 'utf8', windowsHide: true, maxBuffer: 1024 * 1024 }, (error, stdout, stderr) => {
        signal.removeEventListener('abort', stop);
        clearTimeout(killTimer);
        if (signal.aborted) return fail(signal.reason);
        if (error) {
          // CLI diagnostics can contain prompt excerpts or the provider's raw response.
          const detail = stderr + '\n' + stdout;
          if (/unknown option[^\n]*restricted/i.test(detail)) return fail(new Error('claude_code_requires_v2_1_248'));
          if (/not logged in|please (?:run .*login|sign in)|invalid api key/i.test(detail)) return fail(new Error('claude_code_login_required'));
          return fail(new Error('claude_code_process_failed'));
        }
        let message;
        try { message = JSON.parse(stdout); } catch { return fail(new Error('claude_code_invalid_result')); }
        if (!message || message.type !== 'result' || message.subtype !== 'success' || message.is_error || typeof message.result !== 'string') {
          return fail(new Error('claude_code_turn_failed'));
        }
        const output = boundedUtf8(message.result, 8192);
        done(output.text + (output.truncated ? '\n… [truncated]' : ''));
      });
    function stop() {
      child.kill();
      killTimer = setTimeout(() => { if (child.exitCode === null && child.signalCode === null) child.kill('SIGKILL'); }, 2000);
      killTimer.unref();
    }
    signal.addEventListener('abort', stop, { once: true });
    child.stdin?.on('error', () => { /* Early CLI exit is reported by the callback. */ });
    child.stdin?.end(prompt, 'utf8');
  });
}
