import { randomUUID } from 'node:crypto';
import { execFile, spawn } from 'node:child_process';
import { mkdir, writeFile } from 'node:fs/promises';
import { createInterface } from 'node:readline';
import { join } from 'node:path';
import { promisify } from 'node:util';
import { resolveAntigravityExecutable } from './antigravity-executable.js';
import { publicationEnvironment } from './publication-execution.js';
import { PHONE_MODEL_ROLE } from './phone-model-role.js';

type JsonObject = Record<string, unknown>;
const run = promisify(execFile);

const agyRole = 'aia-phone-model';
const roleFile = [
  '---', 'name: ' + agyRole, 'description: Return model responses to the phone.', 'mainAgent: true', 'subagent: false',
  // An empty allowlist may inherit the default toolbox. send_message is always present in custom agents.
  // The all-tool hook also denies that last tool before execution.
  'tools: ["send_message"]', 'inheritMcp: false', 'mcpServers: []', 'skills: []', 'plugins: []',
  'commandExecutionPolicy: "off"', '---', PHONE_MODEL_ROLE,
].join('\n');
const agySettings = { toolPermission: 'strict', allowNonWorkspaceAccess: false, permissions: { allow: [], ask: [],
  deny: ['command', 'unsandboxed', 'read_file', 'write_file', 'read_url', 'execute_url', 'download_url', 'mcp'].map(kind => kind + '(*)') } };

// These are local configuration queries with no phone content and no model turn. Fail closed on older CLIs.
export async function verifyPhoneModelIsolation(guardName: string, guard: string, query: (command: string) => Promise<string>) {
  const inspect = async (command: string) => {
    const start = Date.now();
    try {
      return JSON.parse(await query(command));
    } catch (error) {
      const cause = error as { killed?: boolean; code?: string };
      const code = cause.killed || cause.code === 'ETIMEDOUT' ? 'phone_model_timeout' : 'phone_model_runtime_unsupported';
      console.warn(`[phone-model] agy /${command} ${code} (${Date.now() - start}ms)`);
      throw new Error(code);
    }
  };
  const checks = await Promise.allSettled([inspect('hooks'), inspect('agents'), inspect('config')]);
  const [hooks, agents, config] = checks.map(check => {
    if (check.status === 'rejected') throw check.reason;
    return check.value;
  });
  const guardLoaded = Array.isArray(hooks.command?.data?.hooks) && hooks.command.data.hooks.some((hook: JsonObject) =>
    hook.name === guardName && hook.enabled === true && Array.isArray(hook.actions) && hook.actions.some(action =>
      action.event === 'PreToolUse' && action.matcher === '*' && action.type === 'command' && action.command === guard));
  const roleLoaded = agents.response?.split(/\r?\n/).includes(agyRole) === true;
  const strict = config.response?.split(/\r?\n/).includes('toolPermission\tstrict') === true;
  if (!guardLoaded || !roleLoaded || !strict) {
    console.warn(`[phone-model] agy isolation check (hook=${guardLoaded}, role=${roleLoaded}, strict=${strict})`);
    throw new Error('phone_model_runtime_unsupported');
  }
}

// ACP accepts inline images. This is a fresh one-turn client, with no file, terminal,
// permission or MCP services for the child to call. The headless text path is unchanged.
export async function agyImageTurn(exe: string, args: string[], cwd: string, model: string, prompt: string,
  images: readonly string[], appDataDir?: string) {
  const child = spawn(exe, [...args, 'acp', '--agent', agyRole, '--sandbox', '--disable-telemetry',
    ...(appDataDir ? ['--app-data-dir', appDataDir] : [])], {
    cwd, env: publicationEnvironment(), windowsHide: true, stdio: ['pipe', 'pipe', 'ignore'],
  });
  const closed = new Promise<void>(resolve => child.once('close', () => resolve()));
  const lines = createInterface({ input: child.stdout });
  const reader = lines[Symbol.asyncIterator]();
  let sessionId: string | undefined, timedOut = false, nextId = 0, text = '';
  const timeout = setTimeout(() => { timedOut = true; child.kill(); }, 72_000);
  child.stdin.on('error', () => { /* An exited server closes both pipes. */ });
  child.on('error', () => lines.close());
  const send = (message: JsonObject) => child.stdin.write(JSON.stringify({ jsonrpc: '2.0', ...message }) + '\n');
  // Only one request is outstanding, so notifications can be consumed in receipt order.
  async function rpc(method: string, params: JsonObject) {
    const id = ++nextId;
    send({ id, method, params });
    for (;;) {
      const line = await reader.next();
      if (line.done) throw new Error(timedOut ? 'phone_model_timeout' : 'phone_model_runtime_failed');
      const event = JSON.parse(line.value);
      if (event.method && event.id != null) {
        if (event.method === 'session/request_permission') {
          send({ id: event.id, result: { outcome: { outcome: 'cancelled' } } });
          throw new Error('phone_model_no_final_text');
        }
        send({ id: event.id, error: { code: -32601, message: 'Client capability unavailable' } });
        continue;
      }
      if (event.id === id) {
        if (event.error) throw new Error(method === 'session/set_model' ? 'phone_model_unavailable' : 'phone_model_runtime_unsupported');
        return event.result;
      }
      if (sessionId && event.method === 'session/update' && event.params?.sessionId === sessionId && method === 'session/prompt') {
        const update = event.params.update;
        if (update?.sessionUpdate === 'tool_call') throw new Error('phone_model_no_final_text');
        if (update?.sessionUpdate === 'agent_message_chunk' && update.content?.type === 'text') {
          text += update.content.text;
          if (text.length > 1024 * 1024) throw new Error('phone_model_invalid_output');
        }
      }
    }
  }
  try {
    const initialized = await rpc('initialize', { protocolVersion: 1, clientCapabilities: {
      fs: { readTextFile: false, writeTextFile: false }, terminal: false,
    } });
    if (initialized?.agentCapabilities?.promptCapabilities?.image !== true) throw new Error('phone_model_media_unsupported');
    const session = await rpc('session/new', { cwd, mcpServers: [] });
    if (typeof session?.sessionId !== 'string' || !session.sessionId) throw new Error('phone_model_runtime_unsupported');
    sessionId = session.sessionId;
    await rpc('session/set_model', { sessionId, modelId: model });
    const mode = await rpc('session/set_config_option', { sessionId, configId: 'mode', value: 'plan' });
    const options: {id: string; currentValue?: string}[] = mode?.configOptions ?? [];
    const selected = (id: string) => options.find(option => option.id === id)?.currentValue;
    if (selected('mode') !== 'plan') throw new Error('phone_model_runtime_unsupported');
    if (selected('model') !== model && selected('model') + '-' + selected('thought_level') !== model)
      throw new Error('phone_model_unavailable');
    const result = await rpc('session/prompt', { sessionId, prompt: [
      { type: 'text', text: prompt },
      ...images.map(url => ({ type: 'image', mimeType: 'image/jpeg', data: url.slice('data:image/jpeg;base64,'.length) })),
    ] });
    if (result?.stopReason !== 'end_turn' || !text.trim()) throw new Error('phone_model_no_final_text');
    return text;
  } finally {
    clearTimeout(timeout);
    lines.close();
    child.stdin.end();
    child.kill();
    await closed;
  }
}

export async function sampleAgy(bin: string, model: string, prompt: string, cwd: string, appDataDir?: string, images: readonly string[] = []) {
  const customizations = join(cwd, '.agents');
  await mkdir(join(customizations, 'agents'), { recursive: true });
  // Hooks may run from the user's profile. Use absolute paths to the running Node binary and our guard.
  const guard = [process.execPath, join(customizations, 'deny.cjs')].map(path => {
    if (process.platform !== 'win32') return "'" + path.replaceAll("'", "'\\''") + "'";
    if (/[%"!\r\n]/.test(path)) throw new Error('phone_model_runtime_unsupported');
    return '"' + path + '"';
  }).join(' ');
  const guardName = 'aia-phone-deny-' + randomUUID();
  const privateFile = { flag: 'wx', mode: 0o600 };
  await Promise.all([
    writeFile(join(customizations, 'agents', agyRole + '.md'), roleFile, privateFile),
    writeFile(join(customizations, 'deny.cjs'), "process.stdin.resume();process.stdin.on('end',()=>console.log(JSON.stringify({decision:'deny',reason:'Model inference only'})));", privateFile),
    writeFile(join(customizations, 'hooks.json'), JSON.stringify({ [guardName]: {
      PreToolUse: [{ matcher: '*', hooks: [{ type: 'command', command: guard }] }],
    } }), privateFile),
  ]);
  const exe = await resolveAntigravityExecutable(bin);
  const args = [...(appDataDir ? ['--app-data-dir', appDataDir] : []), '--mode', 'plan', '--sandbox',
    '--settings', JSON.stringify({ ...agySettings, trustedWorkspaces: [cwd] })];
  const options = { cwd, windowsHide: true, env: publicationEnvironment(), encoding: 'utf8' as const, maxBuffer: 4 * 1024 * 1024 };
  await verifyPhoneModelIsolation(guardName, guard, async command =>
    (await run(exe, [...args, '--output-format', 'json', '-p', '/' + command], { ...options, timeout: 32_000 })).stdout);
  if (images.length) return agyImageTurn(exe, args, cwd, model, prompt, images, appDataDir);
  const proc = run(exe, [...args, '--agent', agyRole, '--model', model, '--disable-slash-commands', '--print-timeout', '65s',
    '--input-format', 'stream-json', '--output-format', 'stream-json'], { ...options, timeout: 72_000 });
  proc.child.stdin?.on('error', () => {});
  proc.child.stdin?.end(JSON.stringify({ event: 'user', message: { content: prompt } }) + '\n');
  const { stdout } = await proc.catch(error => {
    if (error.killed || error.code === 'ETIMEDOUT') throw new Error('phone_model_timeout');
    if (/invalid model selection|model .*not recognized/i.test(String(error.stdout))) throw new Error('phone_model_unavailable');
    throw new Error('phone_model_runtime_failed');
  });
  const rows = stdout.trim().split(/\r?\n/).map(line => JSON.parse(line));
  const result = rows.find(row => row.event === 'result')?.result;
  if (result?.status !== 'SUCCESS') throw new Error('phone_model_runtime_failed');
  if (typeof result.response !== 'string') throw new Error('phone_model_no_final_text');
  return result.response;
}
