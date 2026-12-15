import './webview-compat';
import { createDeviceIdentity, createDeviceAuthProof } from '../../src/shared/device-auth';
import { definitelyNotSubmitted } from '../../src/shared/turn-delivery';
import {
  parseBrowserPairingCredential, browserPairingVerifier, createBrowserPairingProof,
  DEVICE_KEY_AUTH_CONTEXT,
} from '../../src/shared/pairing-auth';
import { BrowserSecureChannel } from '../../web/src/secure-channel-client';
import { BridgeRequestManager } from '../../web/src/bridge-request-manager';
import { WorkspaceHostConnection } from '../../web/src/workspace-host-connection';
import type { BridgeMessage } from '../../web/src/app-types';
import { buildImageMessage } from '../../web/src/image-utils';
import { buildFileMessage, uploadFileChunks } from '../../web/src/file-upload';
import { TaskInbox } from './task-inbox';
import { researchRecipients } from './research-recipients';

import { sendWebSocketFrame, type FrameSendOptions } from '../../web/src/websocket-send';

declare const Native: { emit: (s: string) => void; identity: () => string; saveIdentity: (s: string) => void; imageChunk: (id: string, offset: number) => string };
type Frame = Record<string, any>;
const emit = (type: string, data: Frame = {}) => Native.emit(JSON.stringify({ type, relayOrigin, ...data }));
const MAX_CHANNEL_ATTEMPTS = 3;
const CHANNEL_TIMEOUT_MS = 8_000;
const MAX_RELAY_ATTEMPTS = 5;
const TASK_WATCH_INTERVAL_MS = 15_000;
const TASK_WATCH_REQUEST_PREFIX = 'native-task-watch-';
const FILE_REQUEST_PREFIX = 'native-file-upload-';
const TRANSIENT_RELAY_CLOSE_CODES = new Set([1000, 1001, 1006, 1011, 1012, 1013, 1014, 4005]);
let socket: WebSocket | null = null;
let channel: BrowserSecureChannel | null = null;
const fileRequests = new BridgeRequestManager({
  isConnected: () => canConnectDevice() && !!channel?.isReady(),
  send: frame => !!channel?.sendFrame(frame),
});
let identity: ReturnType<typeof createDeviceIdentity>;
let route = '', relayOrigin = '', epoch = 0, channelEpoch = 0;
let authenticated = false, channelAttempts = 0;
let teamGate: 'team.bootstrap' | 'team.login' | null = null;
let teamAccount = '', teamAccountId = '', teamRequestId = '', teamSequence = 0;
let chatSequence = 0;
const chatResponses = new Map<string, (frame?: Frame) => void>();
let otherModelHosts: WorkspaceHostConnection | undefined;
const selectedModelRequests = new BridgeRequestManager({
  isConnected: () => channel?.isReady() === true,
  send: frame => channel?.sendFrame(frame) === true,
});
let devices: any[] = [], onlineDevices = new Set<string>(), inventoryComplete = false;
let retryTimer: ReturnType<typeof setTimeout> | null = null;
let handshakeTimer: ReturnType<typeof setTimeout> | null = null;
let foreground = false, relayRecoveryAllowed = false, relayRetryPending = false, relayAttempts = 0;
let relayTarget: URL | null = null;
let relayRetryTimer: ReturnType<typeof setTimeout> | null = null;
let taskWatchThread = '', taskWatchSequence = 0;
let watchAccount = '';
let taskWatchPeers: string[] = [], requestedWatchIds: string[] = [];
let watchRequestId = '';
let taskWatchTimer: ReturnType<typeof setTimeout> | null = null;
const inbox = new TaskInbox(
  (requestId, action, payload) => Boolean(canConnectDevice() && channel?.sendFrame({ type: 'request', requestId, action, payload })),
  (rows, status, reason, eligible) => {
    emit('taskInbox', { deviceId: route, teamAccountId, rows, status, reason });
    // A failed read makes counts unknown. It does not mean the watched tasks ended.
    if (reason === 'read_failed' && !eligible) return;
    if (status === 'synced' || status === 'unavailable') {
      const previous = watchIds();
      const peers = rows.map(row => row.threadId);
      taskWatchPeers = eligible
        ? [...new Set([...taskWatchPeers.filter(id => previous.includes(id) && eligible.has(id)), ...peers])]
        : peers;
      if (previous.join('\n') !== watchIds().join('\n')) renewTaskWatch();
    }
  },
);
try {
  const saved = JSON.parse(Native.identity());
  identity = createDeviceIdentity(saved.privateKey);
} catch {
  identity = createDeviceIdentity();
  Native.saveIdentity(JSON.stringify(identity));
}

function clearTimers() {
  if (retryTimer !== null) clearTimeout(retryTimer);
  if (handshakeTimer !== null) clearTimeout(handshakeTimer);
  retryTimer = handshakeTimer = null;
}

function clearChannel() {
  selectedModelRequests.rejectAll('phone_model_offline');
  fileRequests.rejectAll('file_upload_interrupted');
  ++channelEpoch;
  inbox.reset();
  taskWatchPeers = [];
  requestedWatchIds = [];
  watchRequestId = '';
  clearTimers();
  stopTaskWatchTimer();
  channel?.clear();
  channel = null;
}

function send(frame: Frame, options?: FrameSendOptions) {
  if (socket?.readyState !== WebSocket.OPEN) return false;
  try { return sendWebSocketFrame(socket, frame, options); } catch { return false; }
}

function isRelayReady() {
  return authenticated && socket?.readyState === WebSocket.OPEN;
}

type ChatArea = 'direct' | 'research' | 'phoneAgent';
const chatActions = {
  direct: ['direct.channels', 'direct.history', 'direct.send'],
  research: ['collab.list', 'collab.room.send', 'collab.room.received', 'collab.createProject', 'collab.configureMember', 'collab.decideApproval',
    'collab.room.continueCourt', 'collab.room.retry', 'agent.probe', 'collab.configureCoordinator', 'collab.roomAttachmentGrant', 'collab.taskPatch',
    'collab.saveMemory', 'collab.deleteMemory', 'collab.setFailover', 'collab.setManagedPolicy', 'collab.alertRegister', 'collab.alertDisable'],
  phoneAgent: ['phoneAgent.models', 'phoneAgent.complete'],
};

// These conversations are scoped to a relay account, independently of the selected computer.
function chatRequest(area: ChatArea, action: string, payload: Frame, requestId: string, accountId: string, origin: string) {
  const fields = { requestId, action, teamAccountId, channelId: payload?.channelId };
  const responseType = area + 'Response';
  if (!chatActions[area].includes(action)) {
    emit(responseType, { ...fields, ok: false, error: 'unsupported_relay_action' });
    return;
  }
  if (!isRelayReady() || teamRequestId || !teamAccountId || teamAccountId !== accountId || relayOrigin !== origin) {
    emit(responseType, { ...fields, ok: false, error: isRelayReady() ? 'account_login_required' : 'relay_disconnected' });
    return;
  }
  if (action === 'phoneAgent.complete' && typeof payload.channelId === 'string' && payload.channelId.startsWith('pc-model:')) {
    const target = payload.channelId.slice('pc-model:'.length);
    if (!socket || !onlineDevices.has(target)) {
      emit(responseType, { ...fields, ok: false, error: 'phone_model_offline' });
      return;
    }
    const generation = epoch;
    const options = { requestId: 'phone-inference-' + requestId, timeoutMs: 125_000 };
    const input = { model: payload.model, payload: payload.payload };
    const finish = (result: Frame) => {
      if (generation === epoch && accountId === teamAccountId && origin === relayOrigin) emit(responseType, { ...fields, ...result });
    };
    if (target === route && !channel?.isReady()) {
      finish({ ok: false, error: 'phone_model_connection_pending' });
      return;
    }
    // Share the active chat channel on its route. A second handshake for the
    // same phone and host would invalidate an in-flight desktop conversation.
    const result = target === route ? selectedModelRequests.request('phoneModel.complete', input, options)
      : (otherModelHosts ??= new WorkspaceHostConnection(socket, () => identity)).request(target, 'phoneModel.complete', input, options);
    void result.then(data => finish({ ok: true, data }), (failure: Error) => {
      const error = failure.message;
      finish({ ok: false, error: error === 'request_timeout' ? 'phone_model_timeout'
        : error.startsWith('workspace_host_') ? 'phone_model_offline' : error });
    });
    return;
  }
  const modelList = action === 'phoneAgent.models';
  if (modelList) payload = { ...payload, includeComputerModels: true };
  const wireId = 'native-chat-' + (++chatSequence);
  const request = { type: 'relay.request', requestId: wireId, action, payload };
  const expire = () => chatResponses.get(wireId)?.(modelList ? { ok: false, error: 'phone_model_list_timeout' } : undefined);
  const timer = setTimeout(expire, modelList ? 12_000 : action === 'phoneAgent.complete' ? 125_000 : 20_000);
  // Retry only the read-only catalogue. Keep the same ID so a slow original response
  // can still finish the request. The first response removes the only callback.
  const generation = epoch;
  const retry = modelList ? setTimeout(() => {
    if (foreground && generation === epoch && isRelayReady() && !teamRequestId
      && teamAccountId === accountId && relayOrigin === origin && chatResponses.has(wireId)) send(request);
  }, 4_000) : null;
  chatResponses.set(wireId, frame => {
    clearTimeout(timer);
    if (retry !== null) clearTimeout(retry);
    chatResponses.delete(wireId);
    // Refresh server state before retrying an operation whose acknowledgement was lost.
    const uncertain = action === 'direct.send' ? 'direct_delivery_unknown'
      : action === 'collab.room.send' || action === 'collab.room.continueCourt' || action === 'collab.room.retry' ? 'room_delivery_unknown'
      : action === 'collab.createProject' ? 'project_create_unknown' : 'relay_request_interrupted';
    const sameAccount = action === 'direct.channels' || action === 'phoneAgent.models' ? frame?.data?.accountId === accountId
      : action !== 'collab.list' || frame?.data?.viewerId === accountId;
    if (frame?.ok && sameAccount) {
      emit(responseType, { ...fields, ok: true, data: frame.data });
    } else {
      emit(responseType, { ...fields, ok: false,
        error: frame?.ok ? 'account_mismatch' : String(frame?.error || uncertain) });
    }
  });
  if (!send(request)) {
    chatResponses.get(wireId)?.({ ok: false, error: 'relay_disconnected' });
  }
}

function interruptChatRequests() {
  selectedModelRequests.rejectAll('phone_model_offline');
  otherModelHosts?.clear();
  otherModelHosts = undefined;
  for (const finish of chatResponses.values()) finish();
}

function canConnectDevice() {
  return isRelayReady() && Boolean(route) && onlineDevices.has(route);
}

function stopTaskWatchTimer() {
  if (taskWatchTimer !== null) clearTimeout(taskWatchTimer);
  taskWatchTimer = null;
}

function watchIds() {
  // The Desktop follower accepts at most four threads. Keep the open chat's
  // notification route first; the task list is not restricted to these slots.
  const peers = foreground || taskWatchThread ? taskWatchPeers : [];
  return [...new Set([taskWatchThread, ...peers].filter(Boolean))].slice(0, 4);
}

function sendTaskWatch(ids: string[]) {
  requestedWatchIds = ids;
  watchRequestId = TASK_WATCH_REQUEST_PREFIX + (++taskWatchSequence);
  return !!(canConnectDevice() && channel?.isReady() && channel.sendFrame({
    type: 'request', requestId: watchRequestId,
    action: 'task.notifications.watch', payload: ids.length === 1 ? { threadId: ids[0] } : { threadIds: ids },
  }));
}

function renewTaskWatch() {
  stopTaskWatchTimer();
  const ids = watchIds();
  if (!canConnectDevice() || !channel?.isReady() || (!ids.length && !requestedWatchIds.length)) return;
  const generation = channelEpoch;
  sendTaskWatch(ids);
  if (!ids.length) return;
  taskWatchTimer = setTimeout(() => {
    if (generation === channelEpoch) renewTaskWatch();
  }, TASK_WATCH_INTERVAL_MS);
}

function clearTaskWatch() {
  if (requestedWatchIds.length) sendTaskWatch([]);
  taskWatchThread = '';
  taskWatchPeers = [];
  stopTaskWatchTimer();
}

function emitInventory() {
  emit('devices', {
    devices,
    selectedDeviceId: route,
    selectedOnline: Boolean(route) && onlineDevices.has(route),
    channelReady: channel?.isReady() === true,
    relayAuthenticated: isRelayReady(),
    inventoryComplete,
  });
}

function channelFailed(expected: BrowserSecureChannel, message: string) {
  if (channel !== expected) return;
  clearChannel();
  emit('disconnected', { scope: 'device', selectedDeviceId: route, message });
  if (!canConnectDevice() || channelAttempts >= MAX_CHANNEL_ATTEMPTS) {
    emit('error', {
      scope: 'device', selectedDeviceId: route,
      message: canConnectDevice() ? '安全连接未恢复，请重新选择电脑；未确认的消息不会自动重发' : message,
    });
    return;
  }
  const connection = epoch, selected = route;
  emit('status', { scope: 'device', message: '正在恢复电脑的安全连接…' });
  retryTimer = setTimeout(() => {
    retryTimer = null;
    if (connection === epoch && selected === route && canConnectDevice()) startChannel();
  }, channelAttempts * 500);
}

function startChannel() {
  if (!canConnectDevice() || channel || channelAttempts >= MAX_CHANNEL_ATTEMPTS) return;
  clearTimers();
  const connection = epoch, selected = route, generation = ++channelEpoch;
  ++channelAttempts;
  const current = () => connection === epoch && generation === channelEpoch && selected === route && channel === next;
  const next = new BrowserSecureChannel({
    identity, routeDeviceId: selected,
    send: (frame, options) => current() && send(frame, options),
    onFrame: frame => {
      if (!current()) return;
      if (String(frame.requestId || '').startsWith(FILE_REQUEST_PREFIX)) {
        fileRequests.handle(frame as BridgeMessage);
        return;
      }
      if ((frame.type === 'response' || frame.type === 'ack')
        && String(frame.requestId || '').startsWith(TASK_WATCH_REQUEST_PREFIX)) {
        if (frame.type === 'response' && frame.requestId === watchRequestId && !frame.ok &&
          requestedWatchIds.length > 1 && taskWatchThread) sendTaskWatch([taskWatchThread]);
        return;
      }
      if (frame.type === 'event' && frame.event === 'task.notification'
        && !requestedWatchIds.includes(frame.payload?.threadId)) return;
      if (String(frame.requestId ?? '').startsWith('phone-inference-') && selectedModelRequests.handle(frame as BridgeMessage)) return;
      if (inbox.accept(frame)) return;
      if (frame.type === 'response' && !frame.ok) {
        frame.definitelyNotSent = definitelyNotSubmitted(String(frame.error ?? ''));
      }
      emit('frame', { frame, deviceId: selected });
    },
    onReady: () => {
      if (!current()) return;
      if (handshakeTimer !== null) clearTimeout(handshakeTimer);
      handshakeTimer = null;
      channelAttempts = 0;
      emit('ready', { deviceId: selected });
      if (current()) renewTaskWatch();
    },
    onError: () => {
      if (current()) channelFailed(next, '电脑的安全连接已失效，正在重新验证');
    },
  });
  channel = next;
  emit('status', { scope: 'device', message: '正在建立电脑的安全连接…' });
  try {
    if (!next.start()) {
      if (current()) channelFailed(next, '无法发送安全连接请求');
      return;
    }
  } catch {
    if (current()) channelFailed(next, '安全连接初始化失败');
    return;
  }
  if (current() && !next.isReady()) {
    handshakeTimer = setTimeout(() => {
      handshakeTimer = null;
      if (current()) channelFailed(next, '电脑的安全连接超时');
    }, CHANNEL_TIMEOUT_MS);
  }
}

function updatePresence(message: Frame) {
  const previousOnline = Boolean(route) && onlineDevices.has(route);
  inventoryComplete = Array.isArray(message.environments);
  devices = inventoryComplete ? message.environments : (Array.isArray(message.devices) ? message.devices : []);
  // The relay's devices array contains ONLINE routes; environments also includes offline entries.
  onlineDevices = new Set(Array.isArray(message.devices)
    ? message.devices.filter((id: unknown): id is string => typeof id === 'string')
    : devices.filter(item => typeof item === 'string' || item?.online === true)
      .map(item => typeof item === 'string' ? item : item.id));
  const online = Boolean(route) && onlineDevices.has(route);
  otherModelHosts?.updatePresence([...onlineDevices]);
  if (route && !online) {
    const hadChannel = channel !== null || retryTimer !== null;
    clearChannel();
    channelAttempts = 0;
    if (hadChannel || previousOnline) emit('disconnected', {
      scope: 'device', selectedDeviceId: route,
      message: '电脑暂时离线，等待重新连接；未确认的消息不会自动重发',
    });
  } else if (route && online && !previousOnline) {
    // A connector restart loses its channel keys. Always negotiate fresh keys after reappearance.
    clearChannel();
    channelAttempts = 0;
  }
  emitInventory();
  if (online && !channel && retryTimer === null) startChannel();
}

function clearRelayRetryTimer() {
  if (relayRetryTimer !== null) clearTimeout(relayRetryTimer);
  relayRetryTimer = null;
}

function scheduleRelayRetry() {
  if (!foreground || !relayRetryPending || relayRetryTimer !== null || !relayTarget) return;
  const target = relayTarget, connection = epoch;
  const delay = 500 * 2 ** relayAttempts;
  relayRetryTimer = setTimeout(() => {
    relayRetryTimer = null;
    if (!foreground || !relayRetryPending || connection !== epoch || relayTarget !== target) return;
    relayRetryPending = false;
    ++relayAttempts;
    openRelay(target, null, true);
  }, delay);
}

function openRelay(target: URL, pairing: ReturnType<typeof parseBrowserPairingCredential> | null, retrying: boolean) {
  interruptChatRequests();
  if (target.origin !== relayOrigin) clearTaskWatch();
  const connection = ++epoch;
  clearChannel();
  const previous = socket;
  socket = null;
  previous?.close();
  authenticated = false;
  teamGate = null; teamAccount = ''; teamAccountId = ''; teamRequestId = '';
  channelAttempts = 0;
  onlineDevices.clear();
  devices = [];
  inventoryComplete = false;
  if (target.origin !== relayOrigin) route = '';
  relayOrigin = target.origin;
  const currentSocket = new WebSocket('wss://' + target.host + '/ws');
  socket = currentSocket;
  let directLogin = false;
  emit('status', { scope: 'relay', message: retrying ? '正在重新连接服务器…' : '连接中' });
  emitInventory();
  currentSocket.onmessage = event => {
    if (connection !== epoch || socket !== currentSocket) return;
    try {
      const message = JSON.parse(event.data);
      if (message.type === 'auth.challenge') {
        directLogin = message.teamAuth?.directLogin === true;
        let proof = DEVICE_KEY_AUTH_CONTEXT;
        if (pairing) proof = createBrowserPairingProof({
          verifier: browserPairingVerifier(pairing.secret), challenge: message.challenge,
          pairingId: pairing.id, deviceId: identity.id, publicKey: identity.publicKey,
        });
        send({
          type: pairing ? 'auth.enroll' : 'auth.device', role: 'client',
          ...(pairing ? { pairingId: pairing.id, proof } : {}),
          device: createDeviceAuthProof(identity, { challenge: message.challenge, role: 'client', authProof: proof }, 'Android Native'),
          protocol: message.protocol,
        });
      } else if (message.type === 'auth.ok') {
        interruptChatRequests();
        teamAccountId = '';
        pairing = null;
        relayRecoveryAllowed = true;
        relayAttempts = 0;
        if (message.teamAuth?.required && !message.teamAuth.account) {
          clearTaskWatch();
          inbox.reset();
          watchAccount = '';
          authenticated = false;
          directLogin = directLogin || message.teamAuth.directLogin === true;
          const canBootstrap = message.teamAuth.canBootstrap === true ||
            (!directLogin && message.teamAuth.canBootstrap === undefined);
          teamGate = message.teamAuth.configured ? 'team.login' : canBootstrap ? 'team.bootstrap' : null;
          emit('teamRequired', { setup: teamGate === 'team.bootstrap', setupPending: teamGate === null, connection });
          return;
        }
        authenticated = true;
        teamAccount = String(message.teamAuth?.account?.username || '');
        teamAccountId = String(message.teamAuth?.account?.id || '');
        const principal = teamAccountId || teamAccount;
        if (watchAccount !== principal) {
          clearTaskWatch();
          inbox.reset();
          watchAccount = principal;
        }
        emit('authenticated', { teamAccount, teamAccountId });
        updatePresence(message);
      } else if (message.type === 'relay.response' && teamRequestId && message.requestId === teamRequestId) {
        teamRequestId = '';
        if (!message.ok) emit('teamError', { message: String(message.error || 'team_request_failed') });
        else if (relayTarget) openRelay(relayTarget, null, true);
      } else if (message.type === 'presence' && authenticated) {
        updatePresence(message);
      } else if (message.type === 'relay.response') {
        chatResponses.get(message.requestId)?.(message);
      } else if (authenticated && teamAccountId && !teamRequestId && message.type === 'direct.changed') {
        if (typeof message.channelId === 'string' && message.channelId) emit('directChanged', { teamAccountId, channelId: message.channelId });
      } else if (authenticated && teamAccountId && !teamRequestId && message.type === 'collab.changed') {
        emit('researchChanged', { teamAccountId });
        emit('directChanged', { teamAccountId, channelId: '' });
      } else if (authenticated && !otherModelHosts?.handle(message as any)) {
        channel?.handle(message);
      }
    } catch {
      emit('error', { message: '协议处理失败' });
    }
  };
  currentSocket.onclose = event => {
    if (connection !== epoch || socket !== currentSocket) return;
    interruptChatRequests();
    socket = null;
    clearChannel();
    const loginAfterRevocation = event.code === 4403 && directLogin && authenticated;
    authenticated = false;
    onlineDevices.clear();
    devices = [];
    inventoryComplete = false;
    relayRetryPending = relayRecoveryAllowed && relayAttempts < MAX_RELAY_ATTEMPTS &&
      (TRANSIENT_RELAY_CLOSE_CODES.has(event.code) || loginAfterRevocation);
    if (!relayRetryPending) relayRecoveryAllowed = false;
    emit('disconnected', {
      scope: 'relay', selectedDeviceId: route, code: event.code,
      directLogin,
      retrying: relayRetryPending && foreground,
      message: relayRetryPending
        ? (foreground ? '服务器连接已断开，正在重新连接…' : '服务器连接已断开，返回应用后将重新连接')
        : '服务器连接已断开，请重新连接；未确认的消息不会自动重发',
    });
    emitInventory();
    scheduleRelayRetry();
  };
  currentSocket.onerror = () => {
    // A failed WebSocket also emits close. Let close drive recovery and preserve the close code.
  };
}

(globalThis as any).connect = (url: string, credential: string) => {
  let target: URL, pairing: ReturnType<typeof parseBrowserPairingCredential> | null = null;
  try {
    target = new URL(url);
    if (target.protocol !== 'https:' || target.username || target.password) throw new Error();
    if (credential) pairing = parseBrowserPairingCredential(credential);
  } catch {
    emit('error', { message: '服务器地址或配对链接无效' }); return;
  }
  clearRelayRetryTimer();
  relayTarget = target;
  relayRecoveryAllowed = relayRetryPending = false;
  relayAttempts = 0;
  openRelay(target, pairing, false);
};

(globalThis as any).teamSignIn = (connection: number, username: string, password: string) => {
  if (connection !== epoch || !teamGate || teamRequestId || socket?.readyState !== WebSocket.OPEN) {
    emit('teamError', { message: 'connection_expired' });
    return;
  }
  teamRequestId = 'native-account-' + (++teamSequence);
  if (!send({ type: 'relay.request', requestId: teamRequestId, action: teamGate, payload: {username,password} })) {
    teamRequestId = '';
    emit('teamError', { message: 'connection_expired' });
  }
};

(globalThis as any).teamSignOut = () => {
  if (!isRelayReady() || !teamAccount || teamRequestId) return;
  teamRequestId = 'native-account-' + (++teamSequence);
  if (!send({ type:'relay.request', requestId:teamRequestId, action:'team.logout', payload:{} })) {
    teamRequestId = '';
    emit('teamError', { message: 'connection_expired' });
  } else {
    interruptChatRequests();
    clearTaskWatch();
    inbox.reset();
  }
};

(globalThis as any).directRequest = chatRequest.bind(null, 'direct');
(globalThis as any).researchRequest = chatRequest.bind(null, 'research');
(globalThis as any).phoneAgentRequest = chatRequest.bind(null, 'phoneAgent');
(globalThis as any).researchRecipients = researchRecipients;

(globalThis as any).setForeground = (active: boolean) => {
  const previous = watchIds();
  foreground = active === true;
  inbox.setForeground(foreground);
  if (previous.join('\n') !== watchIds().join('\n')) renewTaskWatch();
  if (foreground) scheduleRelayRetry();
  else clearRelayRetryTimer();
};

(globalThis as any).refreshTaskInbox = () => {
  if (canConnectDevice() && channel?.isReady() && !teamRequestId) inbox.refresh();
};

(globalThis as any).selectDevice = (id: string) => {
  const selected = String(id || '').trim();
  if (!selected) return;
  otherModelHosts?.release(selected);
  if (selected !== route) clearTaskWatch();
  route = selected;
  clearChannel();
  channelAttempts = 0;
  emitInventory();
  if (!isRelayReady()) emit('disconnected', {
    scope: 'relay', selectedDeviceId: route, retrying: foreground && (relayRetryPending || relayAttempts > 0 && socket !== null),
    message: socket !== null || relayRetryPending ? '正在等待服务器连接，稍后将恢复电脑连接' : '服务器尚未连接，请先重新连接服务器',
  });
  else if (canConnectDevice()) startChannel();
  else emit('disconnected', { scope: 'device', selectedDeviceId: route, message: '电脑尚未在线，请检查连接器' });
};

(globalThis as any).watchTaskNotifications = (threadId: string, refresh = false) => {
  const next = typeof threadId === 'string' && threadId.length <= 128 ? threadId.trim() : '';
  if (next === taskWatchThread) {
    if (next && refresh === true) renewTaskWatch();
    return;
  }
  if (route) {
    taskWatchThread = next;
    renewTaskWatch();
  }
};

(globalThis as any).request = (requestId: string, action: string, payload: any) => {
  if (action === 'attachment.file.upload') {
    const connection = channelEpoch;
    // The connector retains receipts across WebView restarts. Scope every step to the native upload UUID.
    let step = 0;
    const sameConnection = () => connection === channelEpoch && canConnectDevice();
    void uploadFileChunks(payload, async (start, end) => {
      const data = Native.imageChunk(requestId, start);
      if (data.length !== Math.ceil((end - start) / 3) * 4) throw new Error('file_upload_cancelled');
      return data;
    }, (op, body) => sameConnection()
      ? fileRequests.request(op, body, { requestId: FILE_REQUEST_PREFIX + requestId + '-' + (++step) })
      : Promise.reject(new Error('file_upload_interrupted')),
    state => emit('imageUploadProgress', {requestId, percent: state.percent}), sameConnection).then(file => {
      const message = buildFileMessage(String(payload.caption || ''), file);
      emit('frame', {frame: {type: 'response', requestId, ok: true, data: {...file, ...message}}, deviceId: route});
    }).catch(error => emit('requestFailed', {requestId, message: error instanceof Error ? error.message : 'file_upload_failed'}));
    return;
  }
  if (action === 'turn.start' && payload.imageReference) {
    // Older desktop connectors accept an uploaded local image as a reference in the Codex prompt.
    const { imageReference, ...turn } = payload;
    payload = { ...turn, text: buildImageMessage(turn.text, imageReference).turnText };
  }
  // Requests are sent once only. Recovery must never replay commands with an uncertain result.
  let options: FrameSendOptions | undefined;
  if (action === 'attachment.upload') {
    const parts: string[] = [];
    const size = Number(payload.size);
    if (!Number.isSafeInteger(size) || size <= 0 || size > 4 * 1024 * 1024) {
      emit('requestFailed', { requestId, message: '图片大小无效' }); return;
    }
    for (let offset = 0; offset < size; offset += 48 * 1024) {
      const part = Native.imageChunk(requestId, offset);
      if (!part || part.length !== Math.ceil(Math.min(size - offset, 48 * 1024) / 3) * 4) {
        emit('requestFailed', { requestId, message: '图片已移除或无法读取' }); return;
      }
      parts.push(part);
    }
    payload = { ...payload, data: parts.join('') };
    options = { signal: new AbortController().signal, onProgress: ({sentBytes, totalBytes}) =>
      emit('imageUploadProgress', {requestId, percent: Math.floor(100 * sentBytes / totalBytes)}) };
  }
  if (!canConnectDevice() || !channel?.sendFrame({ type: 'request', requestId, action, payload }, options)) {
    emit('requestFailed', { requestId, message: '设备尚未连接，指令未发送' });
  }
};

(globalThis as any).cancelConnection = () => {
  interruptChatRequests();
  clearTaskWatch();
  ++epoch;
  clearChannel();
  clearRelayRetryTimer();
  relayTarget = null;
  relayRecoveryAllowed = relayRetryPending = false;
  relayAttempts = 0;
  authenticated = false;
  onlineDevices.clear();
  devices = [];
  inventoryComplete = false;
  const previous = socket;
  socket = null;
  previous?.close(1000, 'connection cancelled');
  emitInventory();
};
