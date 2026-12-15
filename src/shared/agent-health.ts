import type { CollabTask } from './collaboration.js';

export type AgentCondition = 'unknown' | 'connected' | 'healthy' | 'expiring' | 'login' | 'limited' | 'quota' |
  'unavailable' | 'uncertain' | 'offline' | 'busy' | 'disabled' | 'binding';
export interface AgentHealth {
  id: string;
  state: AgentCondition;
  checkedAt?: number;
  lastSuccess?: number;
  latencyMs?: number;
  expiresAt?: number;
  blockedUntil?: number;
  nextProbeAt?: number;
  failures: number;
  probe?: boolean;
}

// Map only documented protocol codes. Never relay upstream error bodies or account identifiers.
export function failureCondition(code: string): AgentCondition | undefined {
  if (/^(?:agent_login_required|botark_native_login_required|agent_api_http_401|agent_api_http_403|dot_no_subscription)$/.test(code)) return 'login';
  if (/^(?:botark_native_limited|agent_api_http_429)$/.test(code)) return 'limited';
  if (/^(?:botark_native_quota|agent_api_http_402|agent_api_quota)$/.test(code)) return 'quota';
  if (/^(?:botark_native_account_changed|botark_binding_changed|botark_native_unauthorized|botark_source_mismatch|botark_cloud_config_invalid)$/.test(code)) return 'binding';
  if (/^(?:botark_native_busy|agent_channel_busy)$/.test(code)) return 'busy';
  if (/^(?:botark_native_unavailable|botark_native_not_ready|botark_cloud_unreachable|botark_cloud_http_5\d\d|agent_api_unavailable|agent_api_http_5\d\d|dot_unreachable|agent_cooling_down)$/.test(code)) return 'unavailable';
  if (/^(?:botark_native_turn_failed|botark_native_turn_aborted|botark_(?:dot_)?reply_timeout|botark_native_unconfirmed|botark_cloud_invalid_response|botark_muse_no_reply|botark_cue_no_reply|dot_reply_timeout_or_cancelled|dot_reply_expired|direct_delivery_unknown|agent_api_timeout|agent_api_cancelled|agent_api_empty_response|agent_api_invalid_response|collab_room_no_final_reply)$/.test(code)) return 'uncertain';
}

export function singleRoomReply(t: CollabTask) {
  return !!t.roomMessageId && t.status === 'failed' && t.workspaceEdits === false && t.worktreeMode === 'off' &&
    !t.roomManaged && !t.roomCourtStage && !t.roomWorkerBotIds && !t.roomSummaryTaskIds && !t.roomParentTaskId &&
    !t.roomReturnForTaskId && !t.publicationId && !t.worktree && !t.approval && !t.botBindingRevoked;
}

export function needsDeliveryCheck(t: CollabTask) {
  // A timeout or failure after acceptance is not proof that a turn never started.
  if (t.roomProgress?.events.some(event => event.kind === 'received')) return true;
  const state = failureCondition(t.result);
  return state !== 'login' && state !== 'limited' && state !== 'quota' && state !== 'busy' &&
    state !== 'binding' && t.result !== 'agent_channel_disabled' && t.result !== 'direct_queue_timeout';
}
