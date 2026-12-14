import { setTimeout as delay } from 'node:timers/promises'
import type { NativeBotAccount } from './accounts'
import { museLoginRequired, type NativeMuseManager } from './muse.js'

type Result = { ok: true; data: unknown } | { ok: false; status: number }
type Checks = {
  session: NativeMuseManager['ensure']
  resumeDot?: (accepts: (workspace: unknown, owner: unknown) => boolean) => Promise<void>
  dot: (req: { accountId: string; op: 'authStatus' } | { accountId: string; op: 'listDots'; ensureDefault: false }) => Promise<Result>
  cue: (req: { accountId: string; op: 'listAgents' }) => Promise<Result>
}

function object(value: unknown): Record<string, unknown> {
  return value !== null && typeof value === 'object' ? value as Record<string, unknown> : {}
}

export function nativeFailure(error: unknown): [number, string] {
  const message = error instanceof Error ? error.message : ''
  const status = Number(/^dot_(?:auth|init|send)_failed_(\d+)$/.exec(message)?.[1] ?? object(error).status)
  if (status === 401 || status === 403 || message === 'dot_login_required' || message === 'botark_native_login_required')
    return [409, 'botark_native_login_required']
  if (message === 'botark_native_busy') return [409, message]
  if (status === 402 || message === 'botark_native_quota') return [402, 'botark_native_quota']
  if (status === 429 || message === 'botark_native_limited') return [429, 'botark_native_limited']
  if (status >= 500 || status === 0 || message === 'botark_native_unavailable') return [503, 'botark_native_unavailable']
  if (message === 'dot_room_changed' || message === 'botark_native_account_changed') return [409, 'botark_native_account_changed']
  if (message === 'botark_native_turn_aborted') return [504, message]
  if (message === 'botark_muse_no_reply' || message === 'botark_cue_no_reply' ||
      message === 'dot_no_confirmed_reply' || message === 'dot_send_unconfirmed') return [502, 'botark_native_unconfirmed']
  return [502, 'botark_native_turn_failed']
}

// BotArk catches gateway failures while refreshing a session. Keep only a
// normalized cause for the current status object, outside renderer IPC.
const museIssues = new WeakMap<object, { cause: string; code: string; status: number }>()

export function recordMuseConnection(session: object, error?: unknown) {
  if (!error) {
    museIssues.delete(session)
    return
  }
  const { code, status } = object(error)
  const safeCode = typeof code === 'string' && ['cvm_required', 'signed_out', 'handshake_failed', 'timeout', 'closed', 'reset', 'http'].includes(code)
    ? code : 'unknown'
  const http = typeof status === 'number' && Number.isInteger(status) && status >= 400 && status <= 599 ? status : 0
  const cause = safeCode === 'cvm_required' || safeCode === 'signed_out' ? 'botark_native_login_required'
    : nativeFailure({ status: http })[1]
  museIssues.set(session, { cause: cause === 'botark_native_turn_failed' ? 'botark_native_unavailable' : cause, code: safeCode, status: http })
}

function read(result: Result) {
  if (!result.ok) throw Object.assign(new Error('probe'), { status: result.status })
  return result.data
}

// A valid SDK read alone does not clear an old renderer error. The same
// account must be accepted by the turn endpoint before we report it healthy.
export async function confirmAdmission(bot: NativeBotAccount, selected: () => NativeBotAccount | undefined,
  restoreDot: (id: string) => void, signal: AbortSignal) {
  const current = () => {
    signal.throwIfAborted()
    const row = selected()
    if (!row || row.sessionId !== bot.sessionId || row.cueAgentId !== bot.cueAgentId)
      throw new Error('botark_native_account_changed')
    if (row.status === 'busy' || row.status === 'attention') throw new Error('botark_native_busy')
    return row.status
  }
  let status = current()
  if (bot.platform === 'dot' && bot.status === 'error' && status === 'error') {
    restoreDot(bot.accountId)
    for (let i = 0; i < 20 && status === 'error'; i++) {
      await delay(100, undefined, { signal })
      status = current()
    }
  }
  if (status !== 'online') throw new Error('botark_native_unavailable')
}

// Use only the operator-selected account's own SDK. No chat turn, new room, cookies or interactive window.
export async function probeNative(bot: NativeBotAccount, checks: Checks) {
  const { accountId } = bot
  if (bot.platform === 'meta-muse') {
    // Match BotArk's Sync conversation action. ensure can initialize a missing
    // session after restart, whereas refreshSession alone would never find it.
    const value = await checks.session('muse', accountId)
    if (!value) throw new Error('botark_native_unavailable')
    if (museLoginRequired(value))
      throw new Error('botark_native_login_required')
    if (!value.ready || (value.phase && value.phase !== 'ready')) {
      const issue = museIssues.get(value)
      console.warn('[anywhere-native] Muse not ready', issue?.code ?? 'waiting', issue?.status ?? 0)
      throw new Error(issue?.cause ?? 'botark_native_unavailable')
    }
    museIssues.delete(value)
    if (value.pendingApprovals) throw new Error('botark_native_busy')
    return { ok: true }
  }
  if (bot.platform === 'cue') {
    const agents = read(await checks.cue({ accountId, op: 'listAgents' }))
    const selected = Array.isArray(agents) && bot.cueAgentId && agents.filter(a => object(a).id === bot.cueAgentId)
    if (!selected || selected.length !== 1 || (bot.sessionId && (selected[0].sessionId ?? selected[0].taskId) !== bot.sessionId))
      throw new Error('botark_native_account_changed')
    return { ok: true }
  }
  const auth = async () => {
    const value = object(read(await checks.dot({ accountId, op: 'authStatus' })))
    if (!value.signedIn || value.accountId !== accountId) throw new Error('dot_login_required')
    return value
  }
  const before = await auth()
  // A web-only login has no OAuth renewal. Ask the local SDK to resume its
  // existing signed-in profile, never a different user or workspace.
  const workspace = before.chatgptAccountId
  const owner = before.handle
  if (checks.resumeDot && before.hasRefreshToken === false &&
      typeof before.expiresAtMs === 'number' && before.expiresAtMs < Date.now() + 5 * 60_000 &&
      typeof workspace === 'string' && workspace && typeof owner === 'string' && owner.includes('@') &&
      before.activeDotId && before.roomId && (!bot.sessionId || before.roomId === bot.sessionId)) {
    await checks.resumeDot((org, address) => org === workspace && typeof address === 'string' &&
      address.trim().toLowerCase() === owner.trim().toLowerCase())
  }
  // BotArk's authenticated read handles supported OAuth refreshes, including within five minutes of expiry.
  const list = object(read(await checks.dot({ accountId, op: 'listDots', ensureDefault: false })))
  const selected = object(list.activeDot)
  if (!selected.id || (before.activeDotId && before.activeDotId !== selected.id) ||
      (bot.sessionId && bot.sessionId !== selected.messagingRoomId)) throw new Error('dot_room_changed')
  const after = await auth()
  if (before.chatgptAccountId !== after.chatgptAccountId || before.activeDotId !== after.activeDotId)
    throw new Error('dot_room_changed')
  const expiresAt = typeof after.expiresAtMs === 'number' ? after.expiresAtMs : undefined
  if (expiresAt && expiresAt <= Date.now()) throw new Error('dot_login_required')
  return { ok: true, expiresAt }
}
