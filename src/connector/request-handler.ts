import { editIdentifier, editText } from './message-edit.js';
import type { TurnReceipts } from './turn-receipts.js';
import { publicError } from '../shared/protocol.js';
import type { PermissionMode } from '../shared/permission-mode.js';
import { measureOperation, operationMetrics } from './operation-metrics.js';
import type { DesktopControls } from './desktop-controls.js';
import type { FileUploadManager } from './file-uploads.js';
import type { BrowserSessionBroker } from '../browser-control/session-broker.js';
import type { AccountControls } from './account-controls.js';
import type { PhoneShell } from './phone-shell.js';
import type { PhoneModel } from './phone-model.js';
import type { DotBridge } from './dot-bridge.js';
import { SESSION_STATUS_MAX_AGE_MS, type SessionStatusSnapshot } from '../shared/session-status.js';
import {
  mergeDesktopSessionStatuses,
  type DesktopThreadStatus,
} from './codex-desktop.js';

type Payload = Record<string, any>;
type DesktopModelSelection = { model: string; reasoningEffort: string };
type BridgeRequest = {
  action: string;
  payload?: Payload;
  requestId?: string;
  clientId?: string;
  clientDeviceId?: string;
  clientChannelId?: string;
};
type CodexGateway = {
  child: unknown;
  activeTurns: ReadonlyMap<unknown, { threadId: string; turnId?: string; state?: string }>;
  getActiveTurn(threadId: string): { threadId: string; turnId?: string; state?: string } | null;
  listSessions(options: Payload): Promise<any[]>;
  listSessionPage?(options: { cwd?: string; cursor?: string }): Promise<{ sessions: any[]; nextCursor: string | null }>;
  readSession(threadId: string, options?: { itemsView?: 'summary' | 'full' }): Promise<any>;
  renameSession(threadId: string, name: unknown): Promise<any>;
  deleteSession(threadId: unknown): Promise<any>;
  prepareMessageEdit?(threadId: unknown, turnId: unknown): Promise<any>;
  listSessionTurns(threadId: string, options: Payload): Promise<any>;
  readTurnDiff(threadId: string, turnId: string): Promise<any>;
  readModelConfig(threadId: string): Promise<any>;
  readStoredModelConfig?(threadId: string, catalog: any[] | Promise<any[]>): Promise<any>;
  readStoredPermissionConfig?(threadId: string): Promise<any>;
  updateStoredPermissionConfig?(threadId: string, value: any): Promise<any>;
  listModels?(options?: { allowStale?: boolean }): Promise<any[]>;
  updateModelConfig(threadId: string, value: Payload): Promise<any>;
  readPermissionMode(threadId: string, options?: { fresh?: boolean }): Promise<any>;
  updatePermissionMode(threadId: string, mode: unknown): Promise<any>;
  startTurn(options: Payload): Promise<Record<string, any>>;
  startLegacyTurn?(options: Payload, checkDesktop: () => Promise<void>): Promise<Record<string, any>>;
  steerTurn(options: Payload): Promise<Record<string, any>>;
  stopTurn(threadId?: unknown): Promise<any>;
  listApprovals(threadId: unknown, clientId?: string): any;
  respondApproval(approvalId: unknown, approved: boolean, threadId?: unknown): Promise<any>;
  getDesktopTurnOverrides(threadId: string): Promise<Payload> | Payload;
  prepareDesktopTurn?(): Promise<void>;
  isLargeSession(threadId: string): Promise<boolean>;
  canOwnSession(threadId: string): boolean;
  ownsManagedSession?(threadId: string): boolean;
  needsDesktopPermissionRecovery(threadId: string): Promise<boolean>;
};
type DesktopGateway = {
  controls?: Pick<DesktopControls, 'read' | 'modelConfig' | 'updateModel' | 'stop' | 'respond'>
    & Partial<Pick<DesktopControls, 'permissions' | 'updatePermissions' | 'editMessage'>>;
  getCapabilities?(): Promise<{ available: boolean; tools: string[]; inputAvailable?: boolean; inputMissing?: boolean }>;
  nativeInputMissing?(): Promise<boolean>;
  assertLegacySessionIdle?(threadId: string): Promise<void>;
  listThreads(options: Payload): Promise<DesktopThreadStatus[]>;
  listProjects?(callerThreadId: string, allowedRoots: string[]): Promise<{ name: string; path: string }[]>;
  listThreadHistory?(options: { callerThreadId: string; cursor?: string; timeoutMs: number }): Promise<{
    threads: DesktopThreadStatus[]; nextCursor: string | null;
  }>;
  readThreadState(options: Payload): Promise<any>;
  sendMessage(options: Payload): Promise<any>;
  sendTextViaAppTool?(options: Payload): Promise<any>;
  renameThread(options: Payload): Promise<any>;
  openThread?(options: Payload): Promise<any>;
  archiveThread?(options: Payload): Promise<any>;
  restoreThread?(options: Payload): Promise<any>;
};
type Dependencies = {
  turnReceipts?: TurnReceipts;
  workspaceTools?(action: string, payload: Payload, clientId: string, clientDeviceId: string): Promise<unknown>;
  accounts?: Pick<AccountControls, 'dispatch'>;
  readAgentQuota?(): Promise<unknown>;
  phoneShell?: Pick<PhoneShell, 'dispatch'>;
  phoneModel?: Pick<PhoneModel, 'complete'>;
  dot?: Pick<DotBridge, 'send' | 'read'>;
  onSessionStatuses?(snapshot: SessionStatusSnapshot): void;
  watchDesktopNotifications?(target: { clientId: string; channelId: string }, payload: Payload): unknown;
  browser?: BrowserSessionBroker;
  codex: CodexGateway;
  desktop?: DesktopGateway | null;
  attachments: { save(payload: Payload): Promise<any>; read(payload: Payload): Promise<any>; nativeInput?(payload: Payload): Promise<string> };
  fileUploads?: Pick<FileUploadManager, 'begin' | 'chunk' | 'complete' | 'cancel'>;
  visualizations: { read(payload: Payload): Promise<any> };
  downloads: {
    open(payload: Payload, clientId?: string): Promise<any>;
    read(payload: Payload, clientId?: string): Promise<any>;
    readMarkdown(payload: Payload): Promise<any>;
    readText(payload: Payload): Promise<any>;
    close(payload: Payload, clientId?: string): Promise<any>;
  };
  deviceId: string;
  deviceLabel?: string;
  agent?: 'codex' | 'antigravity';
  allowedRoots?: string[];
  agentStatus?: () => Record<string, any> | undefined;
  mode?: 'desktop' | 'headless';
  networkAccess?: boolean;
  allowFullAccess?: boolean;
  defaultPermissionMode?: PermissionMode;
  collaborationPermissionMode?: PermissionMode;
};
type DispatchContext = Dependencies & Required<Pick<BridgeRequest, 'action'>> & {
  payload: Payload;
  requestId?: string;
  clientId?: string;
  clientDeviceId?: string;
  clientChannelId?: string;
  desktopModelSelections: Map<string, DesktopModelSelection>;
  getDesktopStatuses(): SessionStatusSnapshot | null;
  refreshDesktopThreads(callerThreadId: unknown): void;
};

const DESKTOP_STATUS_REFRESH_MS = 6_000;
const SIDEBAR_TEXT_LIMIT = 160;
const MEASURED_ACTIONS = new Set(['sessions.list', 'session.model-config.read', 'session.turns.list',
  'approval.pending', 'connector.status', 'session.permissions.read', 'turn.start']);

// Codex can use an entire first prompt as both title and preview. Only shorten
// the sidebar's wire copy. Keep the original for search, task inbox and other clients.
function sidebarSession(session: Payload) {
  const { title, preview, ...metadata } = session;
  const clip = (text: string) => text.slice(0, SIDEBAR_TEXT_LIMIT).replace(/[\uD800-\uDBFF]$/, '') + '…';
  const longTitle = title?.length > SIDEBAR_TEXT_LIMIT;
  const longPreview = preview?.length > SIDEBAR_TEXT_LIMIT;
  if (!longTitle && !longPreview) return session;
  return {
    ...metadata, title: longTitle ? clip(title) : title,
    ...(preview !== title && { preview: longPreview ? clip(preview) : preview }),
    sidebarTruncated: true,
  };
}

async function headerModelCatalog(codex: CodexGateway) {
  let timer: NodeJS.Timeout | undefined;
  try {
    return await Promise.race([
      measureOperation('model.catalog', () => codex.listModels!({ allowStale: true })),
      new Promise<any[]>(resolve => { timer = setTimeout(() => resolve([]), 1500); }),
    ]);
  } catch { return []; }
  finally { clearTimeout(timer); }
}

export function createRequestHandler({
  turnReceipts,
  codex, desktop, attachments, fileUploads, visualizations, downloads, deviceId, browser, accounts, readAgentQuota,
  phoneShell, phoneModel, dot, agent, allowedRoots, agentStatus, workspaceTools,
  deviceLabel = deviceId, mode = desktop ? 'desktop' : 'headless',
  networkAccess = false, allowFullAccess = false, defaultPermissionMode, collaborationPermissionMode, onSessionStatuses, watchDesktopNotifications,
}: Dependencies) {
  const desktopModelSelections = new Map<string, DesktopModelSelection>();
  let desktopStatusCache: (SessionStatusSnapshot & { updatedAt: number }) | null = null;
  let desktopStatusRefresh: Promise<void> | null = null;
  let lastRefreshStarted = -Infinity;
  let revision = 0;
  const getDesktopStatuses = () => (
    desktopStatusCache && Date.now() - desktopStatusCache.updatedAt <= SESSION_STATUS_MAX_AGE_MS
      ? { revision: desktopStatusCache.revision, threads: desktopStatusCache.threads } : null
  );
  const refreshDesktopThreads = (callerThreadId: unknown) => {
    const caller = String(callerThreadId || '').trim();
    if (mode !== 'desktop' || !desktop || !caller || desktopStatusRefresh
      || Date.now() - lastRefreshStarted < DESKTOP_STATUS_REFRESH_MS) return;
    lastRefreshStarted = Date.now();
    desktopStatusRefresh = desktop.listThreads({ callerThreadId: caller, limit: 50 })
      .then((threads) => {
        const rows = (Array.isArray(threads) ? threads : []).slice().sort((a, b) => a.id.localeCompare(b.id));
        const changed = !desktopStatusCache || Date.now() - desktopStatusCache.updatedAt > SESSION_STATUS_MAX_AGE_MS
          || JSON.stringify(rows) !== JSON.stringify(desktopStatusCache.threads);
        desktopStatusCache = { threads: rows, updatedAt: Date.now(), revision: ++revision };
        if (changed) onSessionStatuses?.({ revision, threads: rows });
      })
      .catch(() => { /* app-server status remains the fallback when Desktop is unavailable */ })
      .finally(() => { desktopStatusRefresh = null; });
  };
  return async function handleRequest(message: BridgeRequest) {
    const {
      action, payload = {}, requestId, clientId, clientDeviceId, clientChannelId,
    } = message;
    try {
      const run = () => dispatchAction({
        action, payload, requestId, clientId, clientDeviceId, clientChannelId, turnReceipts,
        codex, desktop, attachments, fileUploads, visualizations, downloads, deviceId, deviceLabel, mode, browser, accounts, phoneShell, dot,
        agent, allowedRoots, agentStatus, workspaceTools, readAgentQuota, phoneModel,
        networkAccess, allowFullAccess, defaultPermissionMode, collaborationPermissionMode, desktopModelSelections, getDesktopStatuses, refreshDesktopThreads, watchDesktopNotifications,
      });
      const dispatch = () => MEASURED_ACTIONS.has(action) ? measureOperation(action, run) : run();
      let data;
      if ((action === 'turn.start' || action === 'turn.steer') && payload.submissionId !== undefined) {
        if (!turnReceipts) throw new Error('turn_receipts_unavailable');
        data = await turnReceipts.submit(clientDeviceId, action, payload, dispatch);
      } else {
        data = await dispatch();
      }
      return { type: 'response', clientId, requestId, ok: true, data };
    } catch (error) {
      return { type: 'response', clientId, requestId, ok: false, error: publicError(error) };
    }
  };
}

async function dispatchAction({
  action, payload, requestId, clientId, clientDeviceId, clientChannelId, turnReceipts,
  codex, desktop, attachments, fileUploads, visualizations, downloads, deviceId, deviceLabel, mode, browser, accounts, phoneShell, dot,
  agent, allowedRoots, agentStatus, workspaceTools, readAgentQuota, phoneModel,
  networkAccess, allowFullAccess, defaultPermissionMode, collaborationPermissionMode, desktopModelSelections, getDesktopStatuses, refreshDesktopThreads, watchDesktopNotifications,
}: DispatchContext) {
  const managedSession = mode === 'desktop'
    && codex.ownsManagedSession?.(String(payload.threadId || '').trim()) === true;
  if (action === 'phoneModel.complete') {
    if (!clientId || !clientDeviceId || !clientChannelId) throw new Error('authentication_failed');
    if (!phoneModel) throw new Error('phone_model_runtime_unsupported');
    return phoneModel.complete(payload);
  }
  if (action === 'turn.delivery.status') {
    if (!turnReceipts) throw new Error('turn_receipts_unavailable');
    return turnReceipts.lookup(clientDeviceId, payload);
  }
  if (action.startsWith('workspace.')) {
    if (!workspaceTools) throw new Error('workspace_tools_unavailable');
    if (!clientId || !clientDeviceId || !clientChannelId) throw new Error('workspace_access_denied');
    return workspaceTools(action, payload, clientId, clientDeviceId);
  }
  if (action.startsWith('phone.shell.')) {
    if (!phoneShell) throw new Error('phone_shell_unavailable');
    if (!clientId || !clientDeviceId || !clientChannelId) throw new Error('phone_shell_denied');
    return phoneShell.dispatch(action, payload, { clientId, deviceId: clientDeviceId, channelId: clientChannelId });
  }
  if (action === 'task.notifications.watch') {
    if (!clientId || !clientChannelId) throw new Error('notification_authenticated_channel_required');
    return watchDesktopNotifications?.({ clientId, channelId: clientChannelId }, payload)
      ?? { watchedThreadIds: [], leaseMs: 0 };
  }
  if (action.startsWith('account.')) {
    if (!clientDeviceId) throw new Error('account_authenticated_device_required');
    if (action === 'account.rateLimits.read' && readAgentQuota) return readAgentQuota();
    if (!accounts) throw new Error('account_control_unavailable');
    return accounts.dispatch(action, payload, clientDeviceId);
  }
  if (action === 'desktop.projects.list') {
    if (mode !== 'desktop' || agent === 'antigravity' || !desktop?.listProjects) throw new Error('desktop_projects_unavailable');
    if (!clientId || !clientDeviceId || !clientChannelId) throw new Error('workspace_access_denied');
    const caller = codex.activeTurns.values().next().value?.threadId || (await codex.listSessions({}))[0]?.id;
    if (!caller) throw new Error('desktop_projects_caller_required');
    return { projects: await desktop.listProjects(caller, allowedRoots || []) };
  }
  if (action === 'connector.diagnostics') return { operations: operationMetrics() };
  if (action === 'dot.send' || action === 'dot.read') {
    if (!dot) throw new Error('dot_disabled');
    if (!clientDeviceId || !clientChannelId) throw new Error('dot_device_required');
    return action === 'dot.send'
      ? dot.send(clientDeviceId, payload.text, payload.clientRequestId)
      : dot.read(clientDeviceId, payload.requestId);
  }
  if (action.startsWith('browser.')) {
    if (!browser) throw new Error('browser_control_not_enabled_on_connector');
    if (!clientId || !clientDeviceId) throw new Error('browser_authenticated_device_required');
    const client = { clientId, clientDeviceId };
    if (action === 'browser.bind') {
      // Validate the existing Session. Never create, resume, or send a prompt here.
      return browser.validateAndBind(client, payload.threadId, payload.target, (threadId) => codex.readSession(threadId), {
        replaceExisting: payload.replaceExisting === true, recoverOnly: payload.recoverOnly === true,
      });
    }
    if (action === 'browser.status') return browser.status(payload.threadId);
    if (action === 'browser.adopt') return browser.adopt(client, payload.operationRequestId, payload.parentGrantId, payload.target);
    if (action === 'browser.restore') return browser.restore(client, payload.grantId, payload.target);
    if (action === 'browser.navigate') return browser.navigate(client, payload.grantId, payload.target);
    if (action === 'browser.heartbeat') return browser.heartbeat(client, payload.grantId);
    if (action === 'browser.revoke') return browser.revoke(client, payload.grantId);
    if (action === 'browser.result') return browser.result(client, payload);
    throw new Error('browser_unknown_action');
  }
  if (action === 'connector.status') {
    const desktopState = mode === 'desktop' ? await desktop?.getCapabilities?.() : undefined;
    const supports = (...tools: string[]) => desktopState?.available === true && tools.every(tool => desktopState.tools.includes(tool));
    const legacyInput = mode === 'desktop' && codex.startLegacyTurn && desktop?.nativeInputMissing && desktop.assertLegacySessionIdle
      && desktopState?.inputMissing === true && supports('read_thread');
    const nativeDesktopInput = mode === 'desktop' && desktop?.controls && desktopState?.inputAvailable;
    const agentDetails = agent === 'antigravity' ? agentStatus?.() : undefined;
    return {
      deviceId,
      deviceLabel,
      mode,
      ...(agent === 'antigravity' ? { agent: 'antigravity', agentLabel: 'Antigravity', ...(agentDetails ? { agentDetails } : {}) } : {}),
      ...(allowedRoots?.length ? { allowedRoots } : {}),
      platform: process.platform,
      codexOnline: Boolean(codex.child),
      ...(mode === 'desktop' ? { desktopOnline: desktopState?.available === true, desktopTools: desktopState?.tools || [], desktopInputOnline: desktopState?.inputAvailable === true } : {}),
      activeTurn: codex.activeTurns.size > 0,
      capabilities: { ...(workspaceTools && { workspaceTools: true }), sessionDelete: mode === 'headless', networkAccess, fullAccess: allowFullAccess,
        accountQuota: Boolean(accounts || readAgentQuota),
        ...(turnReceipts && clientDeviceId ? { turnReceiptGeneration: turnReceipts.generation } : {}),
        ...(defaultPermissionMode ? { defaultPermissionMode } : {}),
        ...(collaborationPermissionMode ? { collaborationPermissionMode } : {}),
        ...(agent === 'antigravity' ? { antigravity: true, accountControl: false, turnSteer: false } : {}),
        ...(attachments.nativeInput && mode === 'headless' ? { nativeImages: true } : {}),
        ...(attachments.nativeInput && mode === 'desktop' && codex.ownsManagedSession ? { managedNativeImages: true } : {}),
        ...(dot && clientDeviceId && clientChannelId ? { dot: true } : {}),
        ...(nativeDesktopInput ? { desktopNativeState: true } : {}),
        ...(nativeDesktopInput || legacyInput ? { desktopNativeImages: Boolean(attachments.nativeInput) } : {}),
        ...(legacyInput ? { legacySessionAppServer: true } : {}),
        ...(mode === 'desktop' && desktop?.archiveThread && supports('read_thread', 'set_thread_archived') ? { sessionArchive: true, sessionArchivePendingApproval: true } : {}),
        ...(mode === 'desktop' && desktop?.restoreThread && supports('set_thread_archived') ? { sessionRestore: true } : {}),
        ...(mode === 'desktop' && agent !== 'antigravity' && desktop?.listProjects && clientDeviceId && clientChannelId
          && supports('list_projects') ? { desktopProjects: true } : {}),
        ...(fileUploads ? { fileUpload: true } : {}), ...(browser ? { browserControl: true, browserGrantReplacement: true } : {}) },
    };
  }
  if (action === 'sessions.list') {
    const paginated = payload.paginated === true;
    const cursor = paginated && typeof payload.cursor === 'string' ? payload.cursor : '';
    const { sessions, nextCursor } = paginated && codex.listSessionPage
      ? await codex.listSessionPage({ cwd: payload.cwd, cursor })
      : { sessions: cursor ? [] : await codex.listSessions({ cwd: payload.cwd }), nextCursor: null };
    if (payload.sidebar === true && typeof payload.matchText === 'string' && payload.matchText.trim()) {
      const term = payload.matchText.trim().toLocaleLowerCase();
      const matches = sessions.filter(session => [session.title, session.preview]
        .some(value => value?.toLocaleLowerCase().includes(term)));
      return { matchedIds: matches.map(session => session.id) };
    }
    const desktopStatuses = getDesktopStatuses();
    refreshDesktopThreads(sessions[0]?.id);
    const ownedTurns = new Set([...codex.activeTurns.values()].map(turn => turn.threadId));
    const listed = mergeDesktopSessionStatuses(
      sessions.map(session => mode === 'desktop' && codex.ownsManagedSession?.(session?.id) === true
        ? { ...session, executionRoute: 'appServer' } : session),
      desktopStatuses?.threads || [],
      ownedTurns,
    );
    if (payload.sidebar === true && payload.includeApprovalState === true && ownedTurns.size) {
      // Only read the local queue once. Looking up a specific thread here can take over its event stream.
      const { approvals } = await codex.listApprovals(undefined);
      const waiting = new Set(approvals.map((item: Payload) => item.threadId));
      for (const row of listed) {
        if (ownedTurns.has(row.id) && codex.canOwnSession(row.id)) row.waitingOnApproval = waiting.has(row.id);
      }
    }
    return {
      sessions: payload.sidebar === true ? listed.map(sidebarSession) : listed,
      ...(paginated && { nextCursor }),
      desktopStatuses,
      ...(payload.includeTaskInbox === true && { taskInbox: await readTaskInbox(
        listed, codex, mode === 'desktop' ? desktop : null, desktopStatuses) }),
    };
  }
  if (action === 'session.read') {
    const session = await codex.readSession(String(payload.threadId || ''), { itemsView: payload.itemsView });
    return managedSession ? { ...session, executionRoute: 'appServer' } : session;
  }
  if (action === 'session.archive') {
    if (mode !== 'desktop' || !desktop?.archiveThread) throw new Error('session_archive_unsupported');
    if (payload.confirm !== true) throw new Error('session_archive_confirmation_required');
    const threadId = String(payload.threadId || '').trim();
    if (!threadId) throw new Error('thread_id_required');
    if (codex.getActiveTurn(threadId)) {
      throw new Error('session_archive_not_idle');
    }
    const result = await desktop.archiveThread({ threadId, cancelPendingApproval: payload.cancelPendingApproval === true });
    if (result.threadId !== threadId || result.archived !== true) throw new Error('session_delivery_mismatch');
    browser?.clearSession(threadId);
    return result;
  }
  if (action === 'session.restore') {
    if (mode !== 'desktop' || !desktop?.restoreThread) throw new Error('session_restore_unsupported');
    const threadId = String(payload.threadId || '').trim();
    if (!threadId) throw new Error('thread_id_required');
    const result = await desktop.restoreThread({ threadId });
    if (result.threadId !== threadId || result.archived !== false) throw new Error('session_delivery_mismatch');
    return result;
  }
  if (action === 'session.delete') {
    if (mode !== 'headless') throw new Error('session_delete_headless_only');
    if (payload.confirm !== true) throw new Error('session_delete_confirmation_required');
    const result = await codex.deleteSession(payload.threadId);
    browser?.clearSession(result.threadId);
    return result;
  }
  if (action === 'session.rename') {
    const threadId = String(payload.threadId || '');
    if (mode === 'desktop') {
      if (!desktop) throw new Error('desktop_app_unavailable');
      return desktop.renameThread({
        threadId,
        name: payload.name,
      });
    }
    return codex.renameSession(threadId, payload.name);
  }
  if (action === 'session.turns.list') {
    return codex.listSessionTurns(String(payload.threadId || ''), {
      cursor: payload.cursor,
      limit: payload.limit,
      mode: payload.mode,
      questionIds: payload.questionIds,
      itemsView: payload.itemsView,
    });
  }
  if (action === 'session.turn.diff.read') {
    return codex.readTurnDiff(String(payload.threadId || ''), String(payload.turnId || ''));
  }
  if (action === 'session.model-config.read') {
    if (mode === 'desktop' && !managedSession) {
      if (!desktop?.controls || !codex.listModels) throw new Error('desktop_input_unsupported');
      const threadId = String(payload.threadId || '');
      const catalog = headerModelCatalog(codex);
      if (desktop.sendTextViaAppTool && await desktop.nativeInputMissing?.()) {
        const models = await catalog;
        const remembered = desktopModelSelections.get(threadId);
        const saved = await codex.readStoredModelConfig?.(threadId, models).catch(() => null);
        const choice = remembered && models.some(model => model.model === remembered.model) ? remembered : saved;
        const model = models.find(option => option.model === choice?.model)
          || models.find(option => option.isDefault) || models[0];
        if (!model) {
          if (saved) return saved;
          throw new Error('desktop_model_unavailable');
        }
        const effort = choice?.model === model.model ? choice.reasoningEffort : model.defaultReasoningEffort;
        return { model: model.model, reasoningEffort: effort || model.defaultReasoningEffort,
          serviceTier: null, fastMode: false, source: 'desktop_tool', readOnly: false, models };
      }
      try { return await desktop.controls.modelConfig(threadId, catalog); }
      catch (error) {
        if (!codex.readStoredModelConfig) throw error;
        return measureOperation('model.persisted', () => codex.readStoredModelConfig!(threadId, catalog));
      }
    }
    return codex.readModelConfig(String(payload.threadId || ''));
  }
  if (action === 'session.model-config.update') {
    if (mode === 'desktop' && !managedSession) {
      if (!desktop?.controls || !codex.listModels) throw new Error('desktop_input_unsupported');
      const threadId = String(payload.threadId || '').trim();
      if (!threadId || threadId.length > 256) throw new Error('thread_id_required');
      const models = await codex.listModels();
      if (desktop.sendTextViaAppTool && await desktop.nativeInputMissing?.()) {
        if (payload.fastMode === true) throw new Error('fast_mode_not_available');
        const model = models.find(option => option.model === payload.model);
        if (!model) throw new Error('model_not_available');
        if (!model.supportedReasoningEfforts.some((option: Payload) => option.reasoningEffort === payload.reasoningEffort)) {
          throw new Error('reasoning_effort_not_available');
        }
        const selection = { model: model.model, reasoningEffort: payload.reasoningEffort };
        desktopModelSelections.delete(threadId);
        desktopModelSelections.set(threadId, selection);
        if (desktopModelSelections.size > 512) desktopModelSelections.delete(desktopModelSelections.keys().next().value!);
        return { ...selection, serviceTier: null, fastMode: false, source: 'desktop_tool', readOnly: false, models };
      }
      return desktop.controls.updateModel(threadId, payload, models);
    }
    return codex.updateModelConfig(String(payload.threadId || ''), payload);
  }
  if (action === 'session.permissions.read') {
    if (mode === 'desktop' && !managedSession && desktop?.controls?.permissions) {
      const threadId = String(payload.threadId || '');
      try {
        return await desktop.controls.permissions(threadId, { networkAccess: Boolean(networkAccess), allowFullAccess: Boolean(allowFullAccess) });
      } catch (error) {
        if ((error as Error).message !== 'desktop_input_not_ready' || !codex.readStoredPermissionConfig) throw error;
        return { ...await codex.readStoredPermissionConfig(threadId), allowFullAccess: Boolean(allowFullAccess) };
      }
    }
    const desktopState = mode === 'desktop' && !managedSession ? await desktop?.getCapabilities?.() : undefined;
    return {
      ...await codex.readPermissionMode(String(payload.threadId || ''), { fresh: mode === 'desktop' && !managedSession }),
      editable: mode === 'headless' || managedSession,
      networkAccess,
      allowFullAccess,
      ...(mode === 'desktop' && desktop?.openThread && desktopState?.available && desktopState.tools.includes('navigate_to_codex_page') ? { canOpenOnDesktop: true } : {}),
    };
  }
  if (action === 'session.desktop.open') {
    if (mode !== 'desktop' || !desktop?.openThread) throw new Error('desktop_app_unavailable');
    return desktop.openThread({ threadId: payload.threadId });
  }
  if (action === 'session.permissions.update') {
    if (mode === 'desktop' && !managedSession && desktop?.controls?.updatePermissions) {
      const threadId = String(payload.threadId || '').trim();
      try {
        return await desktop.controls.updatePermissions(threadId, payload,
          { networkAccess: Boolean(networkAccess), allowFullAccess: Boolean(allowFullAccess) });
      } catch (error) {
        // Only a pre-mutation owner lookup failure can use the cold path.
        if ((error as Error).message !== 'desktop_input_not_ready' || !codex.updateStoredPermissionConfig) throw error;
        return { ...await codex.updateStoredPermissionConfig(threadId, payload), allowFullAccess: Boolean(allowFullAccess) };
      }
    }
    if (mode !== 'headless' && !managedSession) throw new Error('desktop_permission_mode_managed_on_computer');
    return {
      ...await codex.updatePermissionMode(String(payload.threadId || ''), payload.mode),
      editable: true,
      networkAccess,
      allowFullAccess,
    };
  }
  if (action === 'attachment.upload') return attachments.save(payload);
  if (action.startsWith('file.upload.')) {
    if (!fileUploads) throw new Error('file_upload_unsupported');
    const owner = clientDeviceId || clientId || '';
    if (action === 'file.upload.begin') return fileUploads.begin(payload, owner);
    if (action === 'file.upload.chunk') return fileUploads.chunk(payload, owner);
    if (action === 'file.upload.complete') return fileUploads.complete(payload, owner);
    if (action === 'file.upload.cancel') return fileUploads.cancel(payload, owner);
    throw new Error('unsupported_action');
  }
  if (action === 'attachment.read') return attachments.read(payload);
  if (action === 'visualization.read') return visualizations.read(payload);
  const downloadOwner = clientDeviceId || clientId;
  if (action === 'file.download.open') return downloads.open(payload, downloadOwner);
  if (action === 'file.download.chunk') return downloads.read(payload, downloadOwner);
  if (action === 'file.download.close') return downloads.close(payload, downloadOwner);
  if (action === 'file.markdown.read') return downloads.readMarkdown(payload);
  if (action === 'file.text.read') return downloads.readText(payload);
  if (action === 'turn.edit.prepare' || action === 'turn.edit') {
    if (!codex.prepareMessageEdit) throw new Error('message_edit_unavailable');
    const threadId = editIdentifier(payload.threadId), turnId = editIdentifier(payload.turnId);
    if (codex.getActiveTurn(threadId)) throw new Error('message_edit_busy');
    if (action === 'turn.edit.prepare') {
      const { input: _input, ...plan } = await codex.prepareMessageEdit(threadId, turnId);
      return plan;
    }
    if (payload.confirm !== true || typeof payload.token !== 'string') throw new Error('message_edit_invalid');
    const text = editText(payload.text);
    if (mode === 'headless' || managedSession) return { ...await codex.startTurn({
      threadId, text, clientId, requestId, edit: { turnId, token: payload.token, confirm: true },
    }), delivery: 'appServer' };
    if (!desktop?.controls?.editMessage) throw new Error('message_edit_unavailable');
    const plan = await codex.prepareMessageEdit(threadId, turnId);
    if (plan.token !== payload.token) throw new Error('message_edit_changed');
    await codex.prepareDesktopTurn?.();
    try { return await desktop.controls.editMessage(threadId, turnId, text); }
    catch (error) {
      // Only missing ownership before the native mutation permits the cold
      // runtime. Core's writer lock protects a simultaneous Desktop takeover.
      if ((error as Error).message !== 'desktop_input_not_ready') throw error;
      return { ...await codex.startTurn({ threadId, text, clientId, requestId,
        edit: { turnId, token: payload.token, confirm: true } }), delivery: 'appServer' };
    }
  }
  if (action === 'turn.start') {
    const { edit: _edit, imagePath: _rawImagePath, ...input } = payload;
    if (!String(input.threadId || '').trim() && input.permissionMode === undefined && defaultPermissionMode) {
      input.permissionMode = defaultPermissionMode;
    }
    return startTurn({ codex, desktop, mode, agent, payload: input, clientId, requestId, browser, attachments, desktopModelSelections });
  }
  if (action === 'turn.steer') {
    const { imagePath: _rawImagePath, ...input } = payload;
    const imagePath = input.image && await attachments.nativeInput?.(input.image);
    if (input.image && !imagePath) throw new Error('desktop_image_unsupported');
    return {
      ...await sendWithBrowserContext(browser, String(input.threadId || '').trim(), input.text,
        (text) => codex.steerTurn({ ...input, text, clientId, requestId, ...(imagePath ? { imagePath } : {}) })),
      delivery: 'appServer',
    };
  }
  if (action === 'session.desktop.state') {
    if (mode !== 'desktop' || !desktop?.controls) throw new Error('desktop_input_unsupported');
    return desktop.controls.read(String(payload.threadId || ''));
  }
  if (action === 'turn.stop') {
    if (payload.source === 'desktop') {
      if (mode !== 'desktop' || !desktop?.controls) throw new Error('desktop_input_unsupported');
      return desktop.controls.stop(String(payload.threadId || ''), payload.expectedTurnId);
    }
    return codex.stopTurn(payload.threadId);
  }
  if (action === 'approval.pending') {
    const pending = await codex.listApprovals(payload.threadId, clientId);
    if (pending.approvals?.length || pending.activeTurn) return pending;
    const threadId = String(payload.threadId || '').trim();
    if (!threadId) return pending;
    if (mode !== 'desktop' || !desktop || managedSession) return pending;
    try {
      if (desktop.controls) {
        const state = await desktop.controls.read(threadId);
        return { ...pending, approvals: state.approvals, desktopState: state,
          ...(state.waitingOnApproval && !state.approvals.length ? { externalApproval: {
            approvalId: '', threadId, kind: 'desktop', source: 'desktop', actionable: false,
          } } : {}) };
      }
      const state = await desktop.readThreadState({
        threadId,
      });
      if (state.waitingOnApproval) {
        return {
          ...pending,
          desktopState: state,
          externalApproval: {
            approvalId: '',
            threadId,
            kind: 'desktop',
            summary: 'This approval is owned by Codex Desktop.',
            actionable: false,
          },
        };
      }
      return { ...pending, desktopState: state };
    } catch {
      // Unknown is not approval resolution. Keep the last state and retry.
      return { ...pending, desktopStatusUnavailable: true };
    }
  }
  if (action === 'approval.respond') {
    if (String(payload.approvalId || '').startsWith('desktop:')) {
      if (mode !== 'desktop' || !desktop?.controls) throw new Error('desktop_input_unsupported');
      if (typeof payload.approved !== 'boolean') throw new Error('approval_decision_required');
      return desktop.controls.respond(String(payload.threadId || ''), payload.approvalId, payload.approved);
    }
    return codex.respondApproval(payload.approvalId, payload.approved === true, payload.threadId);
  }
  throw new Error('unsupported_action');
}

async function readTaskInbox(sessions: Payload[], codex: CodexGateway, desktop: DesktopGateway | null | undefined, snapshot: SessionStatusSnapshot | null) {
  // A thread-specific approval lookup can transfer event delivery to its caller.
  // Listing across threads without a client id leaves the executing client in control.
  const pending = await codex.listApprovals(undefined);
  const approvals = new Set<string>(pending.approvals.map((approval: Payload) => approval.threadId));
  const running = new Set([...codex.activeTurns.values()].map(turn => turn.threadId));
  const activeStatus = (status: string) => ['active', 'running', 'inProgress', 'waiting'].includes(status);
  const byId = new Map<string, Payload>(sessions.map(session => [session.id, session]));
  const desktopIds = new Set(snapshot?.threads.map(thread => thread.id));
  for (const entry of snapshot?.threads ?? []) {
    if (!byId.has(entry.id) && codex.canOwnSession(entry.id)) byId.set(entry.id, entry);
  }
  for (const id of [...approvals, ...running]) {
    if (id && !byId.has(id) && codex.canOwnSession(id)) byId.set(id, { id, title: id });
  }
  if (snapshot && desktop?.listThreadHistory) {
    const missing = new Set([...byId.values()].filter(session => session.executionRoute !== 'appServer'
      && (!session.status || ['unknown', 'notLoaded'].includes(session.status)) && !desktopIds.has(session.id)
      && !approvals.has(session.id) && !running.has(session.id) && codex.canOwnSession(session.id)).map(session => String(session.id)));
    const [callerThreadId] = missing;
    let cursor: string | undefined;
    // The phone directory covers up to 100 entries. Allow one extra page for differences in ordering.
    const deadline = Date.now() + 3_000;
    for (let page = 0; missing.size > 0 && page < 3; page++) {
      const timeoutMs = deadline - Date.now();
      if (timeoutMs < 250) break;
      try {
        const result = await desktop.listThreadHistory({ callerThreadId, cursor, timeoutMs });
        for (const entry of result.threads) {
          if (!missing.has(entry.id) || !(entry.waitingOnApproval || entry.status === 'waitingOnApproval'
              || activeStatus(entry.status) || ['idle', 'completed', 'failed', 'error', 'notLoaded'].includes(entry.status))) continue;
          byId.set(entry.id, { ...byId.get(entry.id), ...entry });
          desktopIds.add(entry.id);
          missing.delete(entry.id);
        }
        if (!result.nextCursor || result.nextCursor === cursor) break;
        cursor = result.nextCursor;
      } catch { break; } // Unsupported history or timeout leaves unverified entries partial.
    }
  }
  let complete = !desktop || !!snapshot || sessions.length === 0;
  const rows: { threadId: string; title: string; state: 'running' | 'approval' }[] = [];
  const desktopCandidates: Payload[] = [];
  for (const session of byId.values()) {
    if (!codex.canOwnSession(session.id)) continue;
    const base = { threadId: session.id as string, title: String(session.title || session.id) };
    if (approvals.has(session.id) || session.waitingOnApproval === true || session.status === 'waitingOnApproval') {
      rows.push({ ...base, state: 'approval' });
    } else if (running.has(session.id)) {
      rows.push({ ...base, state: 'running' });
    } else if (activeStatus(session.status)) {
      if (desktop && session.executionRoute !== 'appServer' && session.waitingOnApproval !== false) desktopCandidates.push(session);
      else rows.push({ ...base, state: 'running' });
    } else if (desktop && session.executionRoute !== 'appServer' && (!session.status || session.status === 'unknown'
      || (session.status === 'notLoaded' && !desktopIds.has(session.id)))) {
      // The native Desktop recent list is shorter than the app-server directory.
      // An unobserved older Desktop session has no authoritative idle status.
      complete = false;
    }
  }
  // Read only currently active Desktop threads. Never open a conversation or
  // acquire a native follower slot merely because a phone is viewing the list.
  // Stay within the phone's 20s snapshot timeout even when several native
  // reads stall. The list can still show those active rows as partly verified.
  const batchSize = 4;
  const timeoutMs = Math.min(3_000, Math.floor(10_000 / Math.max(1, Math.ceil(desktopCandidates.length / batchSize))));
  for (let offset = 0; offset < desktopCandidates.length; offset += batchSize) {
    const verified = await Promise.all(desktopCandidates.slice(offset, offset + batchSize).map(async session => {
      const base = { threadId: String(session.id), title: String(session.title || session.id) };
      try {
        const state = await desktop!.readThreadState({ threadId: session.id, timeoutMs });
        if (state.waitingOnApproval === true) return { ...base, state: 'approval' as const };
        if (['idle', 'completed', 'failed', 'error', 'notLoaded'].includes(state.status)) return null;
        if (!activeStatus(state.status)) complete = false;
      } catch { complete = false; }
      return { ...base, state: 'running' as const };
    }));
    for (const row of verified) if (row) rows.push(row);
  }
  return { rows, complete };
}

async function startTurn({
  codex, desktop, mode, payload, clientId, requestId, browser, attachments, desktopModelSelections,
}: Pick<DispatchContext, 'codex' | 'desktop' | 'mode' | 'agent' | 'payload' | 'clientId' | 'requestId' | 'browser' | 'attachments' | 'desktopModelSelections'>) {
  const threadId = String(payload.threadId || '').trim();
  const managedSession = Boolean(threadId && codex.ownsManagedSession?.(threadId));
  const selection = desktopModelSelections.get(threadId);
  const overrides = selection ? { model: selection.model, thinking: selection.reasoningEffort } : {};
  if (payload.delivery === 'desktop_tool') {
    if (mode !== 'desktop' || !threadId || managedSession || !desktop?.sendTextViaAppTool) {
      throw new Error('desktop_text_delivery_unavailable');
    }
    if (payload.image || payload.attachment) throw new Error('desktop_text_delivery_text_only');
    if (typeof payload.text !== 'string' || !payload.text.trim()) throw new Error('message_required');
    const deliver = desktop.sendTextViaAppTool.bind(desktop);
    await codex.prepareDesktopTurn?.();
    return sendWithBrowserContext(browser, threadId, payload.text,
      (text) => deliver({ threadId, text, ...overrides }));
  }
  const imagePath = payload.image && await attachments.nativeInput?.(payload.image);
  if (payload.image && !imagePath) throw new Error('desktop_image_unsupported');
  if (!threadId || mode === 'headless' || managedSession) {
    // A reloaded/reconnected browser may have missed turn.started. Resolve
    // delivery from the connector's ownership, never from browser hints.
    const active = threadId ? codex.getActiveTurn(threadId) : null;
    const steer = threadId && active?.threadId === threadId
      && active.state === 'running' && active.turnId;
    const result = await sendWithBrowserContext(browser, threadId, payload.text,
      (text) => steer
        ? codex.steerTurn({ ...payload, text, clientId, requestId, ...(imagePath ? { imagePath } : {}) })
        : codex.startTurn({ ...payload, text, clientId, requestId, ...(imagePath ? { imagePath } : {}) }));
    return { ...result, delivery: 'appServer',
      ...(mode === 'desktop' && typeof result.threadId === 'string' && codex.ownsManagedSession?.(result.threadId)
        ? { executionRoute: 'appServer' } : {}) };
  }
  // Old sessions can move only when the native transport is confirmed missing
  // before any send. The app-server verifies the existing target and writer.
  const startLegacy = codex.startLegacyTurn?.bind(codex);
  const checkLegacyIdle = desktop?.assertLegacySessionIdle?.bind(desktop);
  const allowTextFallback = payload.allowDesktopTextFallback === true && !payload.image && !payload.attachment;
  if (!allowTextFallback && startLegacy && checkLegacyIdle && await desktop?.nativeInputMissing?.()) {
    const result = await sendWithBrowserContext(browser, threadId, payload.text, text => startLegacy(
      { threadId, text, clientId, requestId, ...(imagePath ? { imagePath } : {}) }, () => checkLegacyIdle(threadId),
    ));
    return { ...result, delivery: 'appServer', executionRoute: 'appServer' };
  }
  // Only a missing native endpoint before dispatch permits the app-tool fallback.
  if (!desktop) throw new Error('desktop_app_unavailable');
  await codex.prepareDesktopTurn?.();
  return sendWithBrowserContext(browser, threadId, payload.text, async (text) => {
    try {
      return await desktop.sendMessage({ threadId, text, requestId, ...(imagePath ? { imagePath } : {}) });
    } catch (error) {
      if (!allowTextFallback || (error as Error).message !== 'desktop_input_pipe_missing' || !desktop.sendTextViaAppTool) throw error;
      return desktop.sendTextViaAppTool({ threadId, text, ...overrides });
    }
  });
}

function sendWithBrowserContext<T>(browser: BrowserSessionBroker | undefined, threadId: string, text: unknown, deliver: (text: unknown) => Promise<T>) {
  return browser ? browser.withContext(threadId, text, deliver) : deliver(text);
}
