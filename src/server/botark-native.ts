import { readFile } from 'node:fs/promises';
import { request as httpRequest } from 'node:http';
import { request as httpsRequest } from 'node:https';
import { json } from 'node:stream/consumers';
import { setTimeout as delay } from 'node:timers/promises';
import { isBotArkPlatform } from '../shared/agent-providers.js';
import type { BotArkBot } from './botark-pairing.js';

export type BotArkMode = 'cloud' | 'desktop';
export type BotArkNode = 'cloud' | 'windows';
const nativeDotTurnMs = 8 * 60_000 + 30_000;
type NativeTurn = { botId: string; accountId: string; platform: BotArkBot['platform']; text: string; requestId: string };

export function botArkTurnTimeout(channel: { provider: string; botArkMode?: BotArkMode }, fallbackMs: number) {
  return channel.provider === 'botark-dot' && channel.botArkMode === 'cloud' ? nativeDotTurnMs : fallbackMs;
}

export function botArkNodes(): Partial<Record<BotArkNode, string>> {
  const nodes: Partial<Record<BotArkNode, string>> = {};
  if (process.env.BRIDGE_BOTARK_NATIVE_URL || process.env.BRIDGE_BOTARK_NATIVE_TOKEN_FILE) {
    nodes.cloud = process.env.BRIDGE_BOTARK_CLOUD_NAME?.trim() || 'Cloud BotArk';
  }
  if (process.env.BRIDGE_BOTARK_WINDOWS_NATIVE_URL || process.env.BRIDGE_BOTARK_WINDOWS_NATIVE_TOKEN_FILE) {
    nodes.windows = process.env.BRIDGE_BOTARK_WINDOWS_NAME?.trim() || 'Windows';
  }
  return nodes;
}

export function botArkMode(): BotArkMode {
  return Object.keys(botArkNodes()).length ? 'cloud' : 'desktop';
}

export function requestedBotArkNode(value: unknown = 'cloud'): BotArkNode {
  if (value !== 'cloud' && value !== 'windows') throw new Error('botark_unknown_node');
  if (!botArkNodes()[value]) throw new Error('botark_node_unavailable');
  return value;
}

type NativeResponse = Pick<Response, 'status' | 'ok' | 'json'>;

// Native turns reply only when finished. Use the caller's deadline for the whole POST,
// including response headers, and never retry a message whose delivery is uncertain.
function postNativeTurn(url: URL, headers: Record<string, string>, body: string, signal: AbortSignal) {
  const request = url.protocol === 'https:' ? httpsRequest : httpRequest;
  return new Promise<NativeResponse>((resolve, reject) => {
    const req = request(url, { method: 'POST', headers, signal, agent: false }, response => {
      const status = response.statusCode ?? 0;
      if ([301, 302, 303, 307, 308].includes(status)) {
        response.destroy();
        reject(new Error('botark_cloud_unreachable'));
        return;
      }
      resolve({ status, ok: status >= 200 && status < 300, json: () => json(response) });
    });
    req.on('error', reject);
    req.end(body);
  });
}

async function callNative(node: BotArkNode, path: string, fetcher: typeof fetch | undefined, signal: AbortSignal, turn?: NativeTurn | Pick<NativeTurn, 'platform' | 'botId' | 'accountId'>) {
  const prefix = node === 'windows' ? 'BRIDGE_BOTARK_WINDOWS_NATIVE_' : 'BRIDGE_BOTARK_NATIVE_';
  let url: URL;
  try { url = new URL(process.env[prefix + 'URL'] || ''); }
  catch { throw new Error('botark_cloud_config_invalid'); }
  if (!['http:', 'https:'].includes(url.protocol) || !['127.0.0.1', '[::1]', 'localhost'].includes(url.hostname) ||
      url.username || url.password || url.pathname !== '/' || url.search || url.hash) throw new Error('botark_cloud_config_invalid');
  if (url.hostname === 'localhost') url.hostname = '127.0.0.1';
  let token: string;
  try { token = (await readFile(process.env[prefix + 'TOKEN_FILE'] || '', 'utf8')).trim(); }
  catch { throw new Error('botark_cloud_config_invalid'); }
  if (token.length < 32 || /[^!-~]/.test(token)) throw new Error('botark_cloud_config_invalid');
  const endpoint = new URL(path, url);
  const headers = { authorization: 'Bearer ' + token, ...(turn && { 'content-type': 'application/json' }) };
  const body = turn && JSON.stringify(turn);
  // The native host can start listening before its renderer publishes accounts.
  // Retry only before TCP connected or when that host explicitly rejected admission.
  const warmup = path === '/v1/turns' ? [500, 1500, 4000] : [];
  let response: NativeResponse;
  let packet: Record<string, unknown> | null;
  try {
    for (let attempt = 0; ; attempt++) {
      signal.throwIfAborted();
      const wait = warmup[attempt];
      try {
        response = body && !fetcher
          ? await postNativeTurn(endpoint, headers, body, signal)
          : await (fetcher ?? fetch)(endpoint.href, {
            method: body ? 'POST' : 'GET', headers, body, signal, redirect: 'error',
          });
      } catch (error) {
        const connection = error as NodeJS.ErrnoException;
        if (!wait || fetcher || connection?.syscall !== 'connect' || connection.code !== 'ECONNREFUSED') throw error;
        await delay(wait, undefined, { signal });
        continue;
      }
      const raw: unknown = await response.json().catch(() => null);
      signal.throwIfAborted();
      packet = raw && typeof raw === 'object' ? raw as Record<string, unknown> : null;
      if (!wait || response.status !== 503 || packet?.error !== 'botark_native_not_ready') break;
      await delay(wait, undefined, { signal });
    }
  } catch (error) {
    if (turn && path === '/v1/turns') {
      const reason = signal.aborted ? signal.reason : error;
      if (reason instanceof Error && reason.name === 'TimeoutError') {
        throw new Error(turn.platform === 'dot' ? 'botark_dot_reply_timeout' : 'botark_reply_timeout');
      }
      if (signal.aborted || (reason instanceof Error && reason.name === 'AbortError')) throw new Error('botark_native_turn_aborted');
    }
    signal.throwIfAborted();
    throw new Error('botark_cloud_unreachable');
  }
  if (!response.ok) {
    const code = packet?.error;
    throw new Error(typeof code === 'string' && /^botark_[a-z0-9_]{1,96}$/.test(code) ? code : 'botark_cloud_http_' + response.status);
  }
  if (!packet) throw new Error('botark_cloud_invalid_response');
  return packet;
}

export async function nativeBotArkAssistants(node: BotArkNode, fetcher?: typeof fetch) {
  const packet = await callNative(node, '/v1/assistants', fetcher, AbortSignal.timeout(15_000));
  if (typeof packet.ready !== 'boolean' || !Array.isArray(packet.bots)) throw new Error('botark_cloud_invalid_response');
  const bots: BotArkBot[] = packet.bots.map((row: Record<string, unknown> | null) => {
    if (!row || !isBotArkPlatform(row.platform) ||
        typeof row.botId !== 'string' || !row.botId || typeof row.accountId !== 'string' || !row.accountId ||
        typeof row.name !== 'string' || typeof row.accountName !== 'string' || typeof row.status !== 'string') {
      throw new Error('botark_cloud_invalid_response');
    }
    return { id: row.botId, accountId: row.accountId, platform: row.platform, name: row.name, accountName: row.accountName, status: row.status };
  });
  return { ready: packet.ready, bots };
}

export async function probeNativeBotArkAgent(node: BotArkNode, selection: Pick<NativeTurn, 'botId' | 'accountId' | 'platform'>, signal: AbortSignal, fetcher?: typeof fetch) {
  const result = await callNative(node, '/v1/health', fetcher, signal, selection);
  if (result.ok !== true) throw new Error('botark_cloud_invalid_response');
  return typeof result.expiresAt === 'number' && Number.isSafeInteger(result.expiresAt) ? result.expiresAt : undefined;
}

export async function runNativeBotArkAgent(node: BotArkNode, turn: NativeTurn,
  signal: AbortSignal, fetcher?: typeof fetch): Promise<string> {
  const packet = await callNative(node, '/v1/turns', fetcher, signal, turn);
  if (typeof packet.text !== 'string' || !packet.text.trim()) throw new Error('botark_cloud_invalid_response');
  return packet.text;
}
