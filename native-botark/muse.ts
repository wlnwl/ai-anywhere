import { setTimeout as delay } from 'node:timers/promises';
import type { NativeBotAccount } from './accounts.js';

type MuseStatus = { signedIn: boolean; ready?: boolean; phase?: string; phaseDetail?: string; pendingApprovals?: number };

// Bound to the manager returned by BotArk v0.18.0's attachMuseSessionManager.
export interface NativeMuseManager {
  ensure(botId: string, accountId: string): Promise<MuseStatus | undefined>;
  getStatus(accountId: string): MuseStatus | undefined;
  rpc(accountId: string, method: 'chat.stream', params: { session_id?: string; items: { type: 'text'; text: string }[] },
    conversationId: string, sendId: string): Promise<unknown>;
  cancelChat(accountId: string, sessionId: undefined, sendId: string): Promise<{ ok: true }>;
}

export function museLoginRequired(status: MuseStatus) {
  return !status.signedIn || status.phase === 'signed-out' || /\bCVM\b|owner verification/i.test(status.phaseDetail ?? '');
}

// BotArk marks both an active conversation and a reconnecting gateway as busy.
// Wait for the latter only, before the first send. Read the original in-memory
// session and the renderer account independently so a rebind cannot receive it.
export async function waitForMuseReconnect(
  manager: Pick<NativeMuseManager, 'getStatus'>, bot: NativeBotAccount,
  selected: () => NativeBotAccount | undefined, signal: AbortSignal,
) {
  const original = manager.getStatus(bot.accountId);
  if (original?.phase !== 'connecting' || original.ready) throw new Error('botark_native_busy');
  const deadline = performance.now() + 20_000;
  for (;;) {
    signal.throwIfAborted();
    const account = selected();
    const state = manager.getStatus(bot.accountId);
    if (!account || account.sessionId !== bot.sessionId || state !== original) throw new Error('botark_native_account_changed');
    if (museLoginRequired(state)) throw new Error('botark_native_login_required');
    if (state.pendingApprovals || account.status === 'attention') throw new Error('botark_native_busy');
    if (account.status !== 'busy' && account.status !== 'online') throw new Error('botark_native_unavailable');
    const remaining = deadline - performance.now();
    if (remaining <= 0 || (state.phase !== 'connecting' && state.phase !== 'ready'))
      throw new Error(state.ready ? 'botark_native_busy' : 'botark_native_unavailable');
    if (state.ready && state.phase === 'ready' && account.status === 'online') return;
    await delay(Math.min(remaining, 250), undefined, { signal });
  }
}

export async function sendNativeMuse(
  manager: Pick<NativeMuseManager, 'rpc' | 'cancelChat'>,
  turn: { accountId: string; conversationId: string; sessionId?: string; text: string; requestId: string; signal: AbortSignal },
): Promise<string> {
  const { accountId, conversationId, text, requestId, signal } = turn;
  signal.throwIfAborted();
  const cancel = () => { void manager.cancelChat(accountId, undefined, requestId); };
  signal.addEventListener('abort', cancel, { once: true });
  try {
    const reply = await manager.rpc(accountId, 'chat.stream', {
      ...(turn.sessionId && { session_id: turn.sessionId }), items: [{ type: 'text', text }],
    }, conversationId, requestId);
    signal.throwIfAborted();
    if (!reply || typeof reply !== 'object' ||
        !('assistant_message_id' in reply) || typeof reply.assistant_message_id !== 'string' || !reply.assistant_message_id ||
        !('text' in reply) || typeof reply.text !== 'string' || !reply.text.trim()) {
      throw new Error('botark_muse_no_reply');
    }
    return reply.text;
  } finally {
    signal.removeEventListener('abort', cancel);
  }
}
