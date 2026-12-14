import { TeamLogin } from './team-account';
import { ComposerBorderBeam } from './composer-border-beam';
import { useSendPlane } from './send-plane';
import type { MessageEditPlan } from './message-edit-dialog';
import {
  KeyboardEvent,
  type ReactNode,
  Suspense,
  lazy,
  useCallback,
  useEffect,
  useMemo,
  useRef,
  useState,
} from 'react';
import { SessionStatusOverlay, type SessionStatusSnapshot } from '../../src/shared/session-status';
import {
  attachLatestAssistantFileChanges,
  StreamedMessageText,
  appendUniqueTimelineError,
  attachmentRegistryKey,
  parseAssistantMessage,
  historyFingerprint,
  historyItems,
  visibleReplyItems,
  isDuplicateFinalProgress,
  latestTurnProgressItemId,
  loadKnownAttachments,
  mergeHistorySnapshot,
  acknowledgeOptimisticUser,
  prependHistoryPage,
  resolveTimelineAttachment,
  storeKnownAttachments,
  type ImageAttachment,
  type KnownAttachment,
  type TimelineItem,
  type TimelineKind,
  type CodexItemsView,
} from './history-utils';
import {
  buildImageMessage,
  fileToBase64,
  formatBytes,
  getClipboardImage,
  type UploadedImage,
} from './image-utils';
import { buildFileMessage, uploadFile } from './file-upload';
import { useAttachmentDraft } from './attachment-draft';
import { useFileTransfer } from './file-transfer';
import { useFilePreviews } from './file-preview-client';
import { restoreOwnedTurn } from './owned-turn';
import { t } from './i18n';
import { AppearanceToggle } from './appearance-toggle';
import { ChatOutline, ChatOutlineButton, jumpToChatEntry, useChatOutline } from './chat-outline';
import { ChatSidebarToggle } from './chat-sidebar-toggle';
import { BrandMark } from './brand-mark';
import { ContextTelemetryControl } from './workbench-suite';
import { PromptChips, type PromptChip } from './prompt-chips';
import type { RateLimits } from './account-quota';
import { adoptDeliveryThread, confirmedDelivery, useDeliveryNotice, visibleDelivery, type MessageDelivery } from './message-delivery';
import { canRecheckReceipt, useTurnOutbox, withOutgoingRows, type OutgoingTurn } from './turn-outbox';
import { definitelyNotSubmitted } from '../../src/shared/turn-delivery';
import {
  buildQuestionReply, normalizeAsyncQuestions, normalizeQuestionReplies, questionReplyText, type QuestionReply,
} from '../../src/shared/async-questions';
import {
  friendlyError,
  canSendToActiveDesktopTurn,
  canSteerOwnedTurn,
  canStopOwnedTurn,
  ownsPendingSubmission,
  initialBootstrapReady,
  isConnectionInterruption,
  isCurrentSessionRequest,
  isSessionRunning,
  isEventForSelectedThread,
  isTemporaryProjectPath,
  makeId,
  markSessionAttentionRead,
  projectLabel,
  reconcileSessionAttention,
  shouldAdoptStartedThread,
  shouldLoadOlderHistory,
  type SessionAttentionState,
} from './app-utils';
import {
  CustomSelect,
  DownloadIndicator,
  SidebarIcon,
} from './ui-components';
import { ConversationTimeline, preloadMessageBubble, type TimelineBubbleArrival } from './conversation-timeline';
import { useConversationScroll } from './use-conversation-scroll';
import { useTimelineImages } from './timeline-images';
import { loadHistoryPage, mergeReplyViewPage } from './history-page-loader';
import { useConversationExecution } from './conversation-execution';
import { SessionSidebar, type SidebarSession } from './session-sidebar';
import { AndroidDownloadLink } from './android-download-link';
import { useDirectChannels } from './direct-channels';
import { ApprovalNotice, ArchivedSessionNotice } from './session-notices';
import { createApprovalPoller, resolvedDesktopExecution } from './approval-poller';
import { startWorkspaceList } from './workspace-first-read';
import {
  epochMillis,
  liveEventActivity,
  LiveActivityStatus,
  RunDetailsSheet,
  safeActivityKind,
} from './live-activity';
import { ModelConfigControl } from './model-config-control';
import { StartupScreen } from './startup-screen';
import {
  permissionPreferenceKey,
  resolveNewSessionPermission,
  useSessionConfiguration,
} from './session-configuration';
import {
  BridgeRequestManager,
  type BridgeRequestOptions as RequestOptions,
} from './bridge-request-manager';
import { WorkspaceHostConnection, type HostRequest } from './workspace-host-connection';
import { BrowserSecureChannel } from './secure-channel-client';
import { sendWebSocketFrame } from './websocket-send';
import { ImageUploadProgress, type ImageUploadState } from './image-upload-progress';
import {
  DEFAULT_ENVIRONMENT_ID,
  environmentDisplayName,
  readEnvironmentInventory,
  type EnvironmentLabels,
  environmentOfflineLabel,
  environmentOnlineLabel,
  environmentShortName,
  loadEnvironmentValue,
  LAST_THREAD_KEY,
  missingHistorySelection,
  loadKnownEnvironmentIds,
  loadSelectedEnvironmentId,
  fallbackDirectEnvironment,
  mergeKnownEnvironmentIds,
  normalizeEnvironmentId,
  normalizeEnvironmentIds,
  storeEnvironmentValue,
  storeKnownEnvironmentIds,
  storeSelectedEnvironmentId,
} from './execution-environments';
import { normalizeToolPurpose } from '../../src/shared/message-content';
import {
  normalizeContextUsage,
  type ContextUsage,
} from '../../src/shared/context-compaction';
import type { TimelineNotice } from '../../src/shared/timeline-notice';
import { appendTimelineNotice } from './timeline-notice-events';
import { clearPendingCompactions, finishTimelineCompaction, startTimelineCompaction, syncTimelineCompaction } from './compaction-timeline';
import { PresenceIndicator } from './presence-indicator';
import { PermissionModeControl } from './permission-mode-control';
import { BrowserSessionStatus } from './browser-session-status';
import { useDeviceComposerDraft } from './device-composer-draft';
import { appendMessageQuote, type RoomMenuTarget } from './room-message-menu';
import { useSidePanelSession } from './sidepanel-session';
import { SiteContextMenu } from './site-context-menu';
import {
  normalizeTurnProgress,
  type TurnFileProgress,
  type TurnProgress,
} from '../../src/shared/turn-progress';
import { requireCurrentProtocol } from '../../src/shared/protocol-contract';
import {
  clearBrowserDeviceApproval,
  createBrowserDeviceProof,
  hasApprovedBrowserDevice,
  loadOrCreateBrowserDeviceIdentity,
  markBrowserDeviceApproved,
} from './device-identity';
import {
  DEVICE_KEY_AUTH_CONTEXT,
  browserPairingVerifier,
  createBrowserPairingProof,
  encodeBrowserPairingCredential,
  type BrowserPairingCredential,
} from '../../src/shared/pairing-auth';
import { PAIRING_TIMEOUT_MS, PENDING_PAIRING_KEY, pairingFailureMessage, takePairingInput } from './pairing-input';
import type {
  Approval,
  NativeDesktopState,
  AwaitingDesktopTurn,
  BridgeMessage,
  FollowState,
  HistoryPage,
  PendingApprovals,
  Session,
  TurnStartResult,
} from './app-types';

const HISTORY_PAGE_SIZE = 6;
const RECONNECT_MAX_DELAY_MS = 30_000;
const CLIENT_HEARTBEAT_MS = 20_000;
const CLIENT_STALE_AFTER_MS = 55_000;
const SESSION_STATUS_REFRESH_MS = 6_000;
const INITIAL_BOOTSTRAP_TIMEOUT_MS = 10_000;
const SESSION_ATTENTION_KEY = 'bridge.sessionAttention.v1';
const CODEX_REPLY_VIEW_KEY = 'bridge.codex.replyView';
const NEW_SESSION_CWD_KEY = 'bridge.newSessionCwd';
const NEW_TURN_KEY = '__new_turn__';
const PairingDialog = lazy(() => import('./pairing-dialog').then((module) => ({
  default: module.PairingDialog,
})));
const AccountDialog = lazy(() => import('./account-dialog').then(({ AccountDialog }) => ({ default: AccountDialog })));
const DotDialog = lazy(() => import('./dot-dialog').then(({ DotDialog }) => ({ default: DotDialog })));
const DirectChat = lazy(() => import('./direct-chat'));
const SessionRenameDialog = lazy(() => import('./session-rename-dialog').then(m => ({ default: m.SessionRenameDialog })));
const SessionArchiveDialog = lazy(() => import('./session-archive-dialog').then(m => ({ default: m.SessionArchiveDialog })));
const SessionDeleteDialog = lazy(() => import('./session-delete-dialog').then(m => ({ default: m.SessionDeleteDialog })));
const MessageEditDialog = lazy(() => import('./message-edit-dialog').then(m => ({ default: m.MessageEditDialog })));
export async function loadCollaborationBoard() {
  const [, board] = await Promise.all([import('./styles/_collaboration.scss'), import('./collaboration-board')]);
  return board;
}
const LazyCollaborationBoard = lazy(loadCollaborationBoard);
type BoardModule = Awaited<ReturnType<typeof loadCollaborationBoard>>;
const TeamSettings = lazy(() => import('./team-settings').then(({ TeamSettings }) => ({ default: TeamSettings })));

function loadSessionAttention(environmentId = DEFAULT_ENVIRONMENT_ID): SessionAttentionState {
  try {
    const stored = JSON.parse(
      loadEnvironmentValue(SESSION_ATTENTION_KEY, environmentId) || '{}',
    ) as Record<string, unknown>;
    return Object.fromEntries(Object.entries(stored)
      .filter(([id, state]) => id && (state === 'running' || state === 'unread'))
      .slice(-200)) as SessionAttentionState;
  } catch {
    return {};
  }
}

function storeSessionAttention(environmentId: string, value: SessionAttentionState) {
  storeEnvironmentValue(SESSION_ATTENTION_KEY, environmentId, JSON.stringify(value));
}


export default function App({ initialPairingInput = null, workspacePage = false, initialBoard, researchPanel }: {
  initialPairingInput?: string | null; workspacePage?: boolean; initialBoard?: Promise<BoardModule | null>;
  researchPanel?: { origin: string; channel: string } | null
} = {}) {
  const [boardModule, setBoardModule] = useState<BoardModule | null>();
  useEffect(() => { if (initialBoard) void initialBoard.then(setBoardModule); }, [initialBoard]);
  const [pairingCredential, setPairingCredential] = useState<BrowserPairingCredential | null>(null);
  const [pairingInput, setPairingInput] = useState(initialPairingInput || '');
  const [pairingError, setPairingError] = useState('');
  const [pairingDialogOpen, setPairingDialogOpen] = useState(initialPairingInput !== null);
  const [relayUsesPairing, setRelayUsesPairing] = useState(false);
  const initialEnvironmentIdRef = useRef(loadSelectedEnvironmentId());
  const [environmentId, setEnvironmentId] = useState(initialEnvironmentIdRef.current);
  const [environmentIds, setEnvironmentIds] = useState(() => mergeKnownEnvironmentIds(
    loadKnownEnvironmentIds(), [], initialEnvironmentIdRef.current,
  ));
  const [onlineEnvironmentIds, setOnlineEnvironmentIds] = useState<string[]>([]);
  const [environmentLabels, setEnvironmentLabels] = useState<EnvironmentLabels>({});
  const [hasEnvironmentInventory, setHasEnvironmentInventory] = useState(false);
  const environmentLabelsRef = useRef(environmentLabels);
  environmentLabelsRef.current = environmentLabels;
  const [newSessionCwd, setNewSessionCwd] = useState(() => {
    const stored = loadEnvironmentValue(NEW_SESSION_CWD_KEY, initialEnvironmentIdRef.current) || '';
    return isTemporaryProjectPath(stored) ? '' : stored;
  });
  const [authenticated, setAuthenticated] = useState(false);
  const [initialBootstrapPending, setInitialBootstrapPending] = useState(initialPairingInput === null);
  const [sessionsInitialized, setSessionsInitialized] = useState(false);
  const [connecting, setConnecting] = useState(false);
  const [online, setOnline] = useState(false);
  const [statusText, setStatusText] = useState(t('正在连接服务器…', 'Connecting to the server…'));
  const [sessions, setSessions] = useState<SidebarSession[]>([]);
  const [sessionAttention, setSessionAttention] = useState<SessionAttentionState>(() => (
    loadSessionAttention(initialEnvironmentIdRef.current)
  ));
  const [sessionSearch, setSessionSearch] = useState('');
  const [searchOpen, setSearchOpen] = useState(false);
  const [threadId, setThreadId] = useState<string | null>(null);
  const [codexItemsView, setCodexItemsView] = useState<CodexItemsView>(() => {
    try { return localStorage.getItem(CODEX_REPLY_VIEW_KEY) === 'summary' ? 'summary' : 'full'; }
    catch { return 'full'; }
  });
  const historyViewVersion = useRef(0);
  const activeSession = useMemo(
    () => sessions.find((session) => session.id === threadId) || null,
    [sessions, threadId],
  );
  const isManagedSession = activeSession?.executionRoute === 'appServer';
  const managedThreadIdRef = useRef<string | null>(null);
  managedThreadIdRef.current = isManagedSession ? activeSession.id : null;
  const [contextUsage, setContextUsage] = useState<ContextUsage | null>(null);
  const [editTarget, setEditTarget] = useState<{ item: TimelineItem; threadId: string; environment: string; selection: number } | null>(null);
  const [editingMessage, setEditingMessage] = useState(false);
  const [timeline, setTimeline] = useState<TimelineItem[]>([]);
  const [resolvedQuestionAnswers, setResolvedQuestionAnswers] = useState<Record<string, string>>({});
  const visibleQuestionIdsRef = useRef<string[]>([]);
  visibleQuestionIdsRef.current = [...new Set(timeline.flatMap((item) => item.questions?.map((question) => question.id) || []))]
    .filter((id) => !Object.prototype.hasOwnProperty.call(resolvedQuestionAnswers, id)).slice(-512);
  const rememberQuestionReplies = useCallback((replies: QuestionReply[] = []) => {
    // Each reply is validated independently; a history page may cover many
    // separate question batches (the per-call maximum is not a page maximum).
    const valid = replies.flatMap((reply) => normalizeQuestionReplies([reply]) || []);
    if (!valid.length) return;
    setResolvedQuestionAnswers((current) => valid.every((reply) => current[reply.questionItemId] === reply.answer)
      ? current : { ...current, ...Object.fromEntries(valid.map((reply) => [reply.questionItemId, reply.answer])) });
  }, []);
  const [nextCursor, setNextCursor] = useState<string | null>(null);
  const [historyLoading, setHistoryLoading] = useState(false);
  const [olderHistoryError, setOlderHistoryError] = useState(false);
  const [olderHistoryAutoLoadEnabled, setOlderHistoryAutoLoadEnabled] = useState(false);
  const [initialHistoryLoaded, setInitialHistoryLoaded] = useState(false);
  const [missingHistory, setMissingHistory] = useState<'restored' | 'selected' | null>(null);
  const restoredHistoryVersion = useRef<number | null>(null);
  const [drawerOpen, setDrawerOpen] = useState(false);
  const [sidebarCollapsed, setSidebarCollapsed] = useState(false);
  const chatOutline = useChatOutline();
  const shortcutsRef = useRef<HTMLDetailsElement>(null);
  const composerField = useRef<HTMLTextAreaElement>(null);
  const { attachment: pendingAttachment, setAttachment: setPendingAttachment, choose: prepareMessageAttachment, invalidate: invalidateMessageAttachment } = useAttachmentDraft();
  const [knownAttachments, setKnownAttachments] = useState<Record<string, KnownAttachment>>(loadKnownAttachments);
  const [uploading, setUploading] = useState(false);
  const [uploadProgress, setUploadProgress] = useState<ImageUploadState | null>(null);
  const [messageDelivery, setMessageDelivery] = useState<MessageDelivery | null>(null);
  const { rows: outgoing, current: outgoingRef, update: updateOutgoing } = useTurnOutbox();
  const activeSubmissions = useRef(new Set<string>());
  const [approval, setApproval] = useState<Approval | null>(null);
  const [nativeState, setNativeState] = useState<{ environmentId: string; value: NativeDesktopState } | null>(null);
  const desktopState = online && !isManagedSession
    && nativeState?.environmentId === environmentId && nativeState.value.threadId === threadId ? nativeState.value : null;
  const approvalRef = useRef(approval);
  approvalRef.current = approval;
  const approvalPollRef = useRef<ReturnType<typeof createApprovalPoller> | null>(null);
  const [approvalStatusError, setApprovalStatusError] = useState('');
  const [refreshingApproval, setRefreshingApproval] = useState(false);
  const [followState, setFollowState] = useState<FollowState>('idle');
  const {
    execution: {
      running,
      ownedTurnThreadId,
      state: executionState,
      purpose: toolPurpose,
      detail: activityDetail,
      activity: liveActivity,
      startedAt: activityStartedAt,
      compactionStartedAt,
      progress: turnProgress,
    },
    resetExecution,
    resetExecutionPresentation,
    updateExecution,
    setState: setExecutionState,
    setDetail: setActivityDetail,
    setActivity: setLiveActivity,
    setProgress: setTurnProgress,
  } = useConversationExecution();
  const [creatingNewSession, setCreatingNewSession] = useState(false);
  const [newSessionDialogOpen, setNewSessionDialogOpen] = useState(false);
  const [renameDialogOpen, setRenameDialogOpen] = useState(false);
  const [accountEnvironmentId, setAccountEnvironmentId] = useState<string | null>(null);
  const [dotEnvironmentId, setDotEnvironmentId] = useState<string | null>(null);
  const [dotOpen, setDotOpen] = useState(false);
  const [collaborationView, setCollaborationView] = useState<'board' | 'local' | 'api' | 'botark'>(() => {
    const tab = workspacePage && new URLSearchParams(window.location.search).get('view');
    return tab === 'local' || tab === 'api' || tab === 'botark' ? tab : 'board';
  });
  const [supportsCollaboration, setSupportsCollaboration] = useState(false);
  const [teamAuth, setTeamAuth] = useState<BridgeMessage['teamAuth']>();
  const [prompt, setPrompt, adoptNewThreadDraft] = useDeviceComposerDraft(teamAuth?.account?.id || '', environmentId, threadId);
  const quoteDeviceMessage = useCallback((target: RoomMenuTarget) => {
    setPrompt(current => appendMessageQuote(current, target));
    composerField.current?.focus();
    requestAnimationFrame(() => {
      const field = composerField.current;
      if (field && field === document.activeElement) field.setSelectionRange(field.value.length, field.value.length);
    });
  }, [setPrompt]);
  const teamAuthRef = useRef<BridgeMessage['teamAuth']>(undefined);
  const [teamSettingsOpen, setTeamSettingsOpen] = useState(false);
  const [relayOnline, setRelayOnline] = useState(false);
  const [collaborationRevision, setCollaborationRevision] = useState(0);
  const [directRevisions, setDirectRevisions] = useState<Record<string, number>>({});
  useEffect(() => {
    if (!authenticated) {
      setDotEnvironmentId(null);
      setDotOpen(false);
    }
  }, [authenticated]);
  const [archiveTarget, setArchiveTarget] = useState<{ id: string; title: string; environment: string; cancelPendingApproval?: boolean } | null>(null);
  const [lastArchived, setLastArchived] = useState<{ id: string; title: string; environment: string } | null>(null);
  const [restoringSession, setRestoringSession] = useState(false);
  const [restoreError, setRestoreError] = useState('');
  const [deleteTarget, setDeleteTarget] = useState<{ session: Session; environmentId: string } | null>(null);
  const deletedSessionsRef = useRef(new Map<string, Set<string>>());
  const [newSessionPrompt, setNewSessionPrompt] = useState('');
  const [newSessionPermissionOverride, setNewSessionPermissionOverride] = useState<string | null>(null);
  const { attachment: newSessionAttachment, setAttachment: setNewSessionAttachment, choose: prepareNewSessionAttachment } = useAttachmentDraft();
  const closeNewSessionDialog = useCallback(() => {
    setNewSessionDialogOpen(false);
    setNewSessionAttachment(null);
  }, [setNewSessionAttachment]);
  const [newSessionError, setNewSessionError] = useState('');
  const [connectionEpoch, setConnectionEpoch] = useState(0);
  const [resumeEpoch, setResumeEpoch] = useState(0);
  const [runDetailsOpen, setRunDetailsOpen] = useState(false);
  const [stopping, setStopping] = useState(false);

  const socketRef = useRef<WebSocket | null>(null);
  const pairingCredentialRef = useRef(pairingCredential);
  const approvedDeviceRef = useRef(hasApprovedBrowserDevice() && initialPairingInput === null);
  const authAttemptModeRef = useRef<'device' | 'pairing'>('device');
  const pairingTimeoutRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const reconnectTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const reconnectAttemptRef = useRef(0);
  const reconnectWantedRef = useRef(false);
  const socketAuthenticatedRef = useRef(false);
  const environmentIdRef = useRef(environmentId);
  const onlineEnvironmentIdsRef = useRef<string[]>([]);
  const connectorOnlineRef = useRef(false);
  const secureChannelRef = useRef<BrowserSecureChannel | null>(null);
  const sessionStatusesRef = useRef(new SessionStatusOverlay());
  const messageHandlerRef = useRef<(message: BridgeMessage) => void>(() => {});
  const lastServerActivityRef = useRef(0);
  const scheduleReconnectRef = useRef<(immediate?: boolean) => void>(() => {});
  const threadIdRef = useRef<string | null>(null);
  const selectedRequestRef = useRef(0);
  const messageListRef = useRef<HTMLDivElement | null>(null);
  const messageContentRef = useRef<HTMLDivElement | null>(null);
  const streamItemRef = useRef<{ id: string; kind: TimelineKind; parts: StreamedMessageText } | null>(null);
  const activeTurnIdRef = useRef('');
  const executionVersionRef = useRef(0);
  const turnProgressRef = useRef<TurnProgress>({});
  const followFingerprintRef = useRef('');
  const latestActivityIdRef = useRef('');
  const awaitingDesktopTurnRef = useRef<AwaitingDesktopTurn | null>(null);
  const attachmentInputRef = useRef<HTMLInputElement | null>(null);
  const newSessionAttachmentInputRef = useRef<HTMLInputElement | null>(null);
  const newSessionAutoSendRef = useRef(false);
  const pendingNewRequestRef = useRef<string | null>(null);
  const sendingRef = useRef(new Set<string>());
  const sessionRefreshInFlightRef = useRef<{ environment: string; channel: BrowserSecureChannel | null } | null>(null);
  const olderHistoryLoadingRef = useRef<number | null>(null);
  const initialHistoryAttemptRef = useRef('');
  const initialHistoryReadRef = useRef<{ pendingLive: boolean; receivedActivity: boolean } | null>(null);
  const liveHistoryHydratedThreadRef = useRef<string | null>(null);
  const runningRef = useRef(running);
  const ownedTurnThreadIdRef = useRef(ownedTurnThreadId);
  const sessionAttentionRef = useRef(sessionAttention);
  const requestManagerRef = useRef<BridgeRequestManager | null>(null);
  const workspaceHosts = useRef<WorkspaceHostConnection | null>(null);
  const requestWorkspaceHost = useCallback<HostRequest>(async (route, action, payload) => {
    const socket = socketRef.current;
    if (!socket || !socketAuthenticatedRef.current || !onlineEnvironmentIdsRef.current.includes(route)) throw new Error('workspace_host_disconnected');
    if (workspaceHosts.current?.socket !== socket) {
      workspaceHosts.current?.clear();
      workspaceHosts.current = new WorkspaceHostConnection(socket);
    }
    return workspaceHosts.current.request(route, action, payload);
  }, []);
  const relayRequestsRef = useRef<BridgeRequestManager | null>(null);
  const requestCollaboration = useCallback(<T,>(action: string, payload: Record<string, unknown>) =>
    relayRequestsRef.current!.request<T>(action, payload, { timeoutMs: 30_000 }), []);
  const firstWorkspaceList = useRef<ReturnType<typeof startWorkspaceList> | null>(null);
  const requestWorkspace = useCallback(<T,>(action: string, payload: Record<string, unknown>) => {
    const first = firstWorkspaceList.current;
    if (action === 'collab.list' && first) {
      // Share the initial effect replay in Strict Mode, then use fresh reads.
      queueMicrotask(() => { if (firstWorkspaceList.current === first) firstWorkspaceList.current = null; });
      if (!!payload.includeDirectDevices === first.includeDirectDevices && payload.projectId === first.projectId && (payload.workspaceId ?? '') === first.workspaceId) return first.result as Promise<T>;
    }
    return requestCollaboration<T>(action, payload);
  }, [requestCollaboration]);
  const directAccount = !workspacePage && authenticated ? teamAuth?.account?.id || '' : '';
  const direct = useDirectChannels(directAccount, relayOnline, collaborationRevision, requestCollaboration);
  const directId = direct.error === 'unsupported_relay_action' ? '' : direct.id;
  const viewport = useConversationScroll(messageListRef, messageContentRef, `${environmentId}:${threadId}`, !authenticated || initialBootstrapPending || !!directId);
  if (!relayRequestsRef.current) relayRequestsRef.current = new BridgeRequestManager({
    isConnected: () => Boolean(socketAuthenticatedRef.current && socketRef.current?.readyState === WebSocket.OPEN),
    send: frame => {
      if (socketRef.current?.readyState !== WebSocket.OPEN) return false;
      socketRef.current.send(JSON.stringify({ ...frame, type: 'relay.request' }));
      return true;
    },
  });
  if (!requestManagerRef.current) {
    requestManagerRef.current = new BridgeRequestManager({
      isConnected: () => socketRef.current?.readyState === WebSocket.OPEN,
      send: (frame, options) => secureChannelRef.current?.sendFrame(frame, options) === true,
    });
  }

  useEffect(() => { threadIdRef.current = threadId; }, [threadId]);
  useEffect(() => { environmentIdRef.current = environmentId; }, [environmentId]);
  useEffect(() => { runningRef.current = running; }, [running]);
  useEffect(() => { ownedTurnThreadIdRef.current = ownedTurnThreadId; }, [ownedTurnThreadId]);
  useEffect(() => {
    if (executionState !== 'running' && executionState !== 'waiting') {
      setRunDetailsOpen(false);
      setStopping(false);
    }
  }, [executionState]);
  useEffect(() => { setRunDetailsOpen(false); }, [environmentId, threadId]);

  const finishInitialBootstrap = useCallback(() => {
    setInitialBootstrapPending(false);
  }, []);

  const updateSessionAttention = useCallback((
    update: (current: SessionAttentionState) => SessionAttentionState,
  ) => {
    setSessionAttention((current) => {
      const next = update(current);
      sessionAttentionRef.current = next;
      if (next !== current) storeSessionAttention(environmentIdRef.current, next);
      return next;
    });
  }, []);

  useEffect(() => {
    if (!threadId) return;
    if (executionState === 'running' || executionState === 'waiting') {
      updateSessionAttention((current) => current[threadId] === 'running'
        ? current : { ...current, [threadId]: 'running' });
    } else if (executionState === 'completed' || executionState === 'failed') {
      updateSessionAttention((current) => {
        if (!current[threadId]) return current;
        const next = { ...current };
        delete next[threadId];
        return next;
      });
    }
  }, [executionState, threadId, updateSessionAttention]);
  useEffect(() => {
    if (!newSessionDialogOpen) return undefined;
    const closeOnEscape = (event: globalThis.KeyboardEvent) => {
      if (event.key === 'Escape') closeNewSessionDialog();
    };
    window.addEventListener('keydown', closeOnEscape);
    return () => window.removeEventListener('keydown', closeOnEscape);
  }, [newSessionDialogOpen, closeNewSessionDialog]);


  useEffect(() => {
    if (executionState !== 'completed') return;
    const timer = setTimeout(() => setExecutionState('idle'), 3_000);
    return () => clearTimeout(timer);
  }, [executionState]);

  const addTimeline = useCallback((
    kind: TimelineKind,
    text: string,
    scroll = true,
    transient = false,
    attachment?: ImageAttachment,
  ) => {
    const item = { id: makeId(), kind, text, transient, attachment };
    if (scroll) {
      viewport.following = true;
      viewport.forceBottom = true;
    }
    setTimeline((current) => kind === 'error'
      ? appendUniqueTimelineError(current, item)
      : [...current, item]);
    return item.id;
  }, []);

  const addTimelineNotice = useCallback((notice: TimelineNotice, turnId?: string) => {
    const item: TimelineItem = {
      id: makeId(),
      kind: 'system',
      text: '',
      notice,
      transient: true,
      historyTurnId: turnId || activeTurnIdRef.current || undefined,
      completedAt: Date.now(),
    };
    if (viewport.following) viewport.forceBottom = true;
    setTimeline((current) => appendTimelineNotice(current, item));
    return item.id;
  }, []);

  const reportTimelineError = useCallback((error: unknown) => {
    if (isConnectionInterruption(error)) return;
    addTimeline('error', friendlyError(error));
  }, [addTimeline]);

  const rememberAttachment = useCallback((targetThreadId: string, text: string, attachment: ImageAttachment) => {
    if (!targetThreadId || !text.trim()) return;
    setKnownAttachments((current) => {
      const next = {
        ...current,
        [attachmentRegistryKey(targetThreadId, text, environmentIdRef.current)]: {
          ...attachment, savedAt: Date.now(),
        },
      };
      const limited = Object.fromEntries(Object.entries(next)
        .sort((left, right) => left[1].savedAt - right[1].savedAt)
        .slice(-40));
      try { storeKnownAttachments(limited); } catch { /* keep in memory */ }
      return limited;
    });
  }, []);

  const appendStream = useCallback((kind: TimelineKind, text: string, sourceItemId: string, snapshot: boolean) => {
    if (!text) return;
    if (viewport.following) viewport.forceBottom = true;
    const current = streamItemRef.current;
    const stream = current?.kind === kind ? current : { id: makeId(), kind, parts: new StreamedMessageText() };
    streamItemRef.current = stream;
    const value = stream.parts.update(sourceItemId, text, snapshot);
    const historyTurnId = activeTurnIdRef.current || undefined;
    setTimeline((items) => items.some(item => item.id === stream.id)
      ? items.map(item => item.id === stream.id ? { ...item, text: value } : item)
      : [...items, { id: stream.id, kind, text: value, transient: true, historyTurnId }]);
  }, []);

  const finishAssistant = useCallback((text: string, fileChanges?: TurnFileProgress) => {
    const content = parseAssistantMessage(text);
    const visibleText = content.text;
    if (!visibleText) return;
    if (viewport.following) viewport.forceBottom = true;
    const current = streamItemRef.current;
    const completedAt = Date.now();
    streamItemRef.current = null;
    setTimeline((items) => {
      const nextItems = current?.kind === 'progress'
        && items.some((item) => item.id === current.id && isDuplicateFinalProgress(item.text, visibleText))
        ? items.filter((item) => item.id !== current.id)
        : items;
      if (current?.kind === 'assistant' && nextItems.some((item) => item.id === current.id)) {
        return nextItems.map((item) => item.id === current.id
          ? {
            ...item,
            text: visibleText,
            contexts: content.contexts,
            completedAt,
            ...(fileChanges ? { fileChanges } : {}),
          }
          : item);
      }
      return [...nextItems, {
        id: makeId(), kind: 'assistant', text: visibleText, contexts: content.contexts, transient: true,
        ...(activeTurnIdRef.current ? { historyTurnId: activeTurnIdRef.current } : {}),
        ...(fileChanges ? { fileChanges } : {}),
        completedAt,
      }];
    });
  }, []);

  const request = useCallback(<T,>(
    action: string,
    payload: Record<string, unknown>,
    options: RequestOptions = {},
  ): Promise<T> => requestManagerRef.current!.request<T>(action, payload, options), []);
  const loadAccountQuota = useCallback((signal: AbortSignal) =>
    request<RateLimits>('account.rateLimits.read', {}, { signal, timeoutMs: 25_000 }), [request]);
  const openAccounts = useCallback(() => {
    if (secureChannelRef.current?.isReady()) setAccountEnvironmentId(environmentIdRef.current);
  }, []);
  const closeAccounts = useCallback(() => setAccountEnvironmentId(null), []);
  const requestAccount = useCallback(<T,>(
    action: string,
    payload: Record<string, unknown>,
    options?: RequestOptions,
  ): Promise<T> => {
    if (!accountEnvironmentId || accountEnvironmentId !== environmentIdRef.current
      || !secureChannelRef.current?.isReady()) {
      return Promise.reject(new Error('secure_channel_not_ready'));
    }
    return request<T>(action, payload, options);
  }, [accountEnvironmentId, request]);
  const requestDot = useCallback(<T,>(
    action: string,
    payload: Record<string, unknown>,
    options?: RequestOptions,
  ): Promise<T> => {
    if (!dotEnvironmentId || dotEnvironmentId !== environmentIdRef.current
      || !secureChannelRef.current?.isReady()) {
      return Promise.reject(new Error('secure_channel_not_ready'));
    }
    return request<T>(action, payload, options);
  }, [dotEnvironmentId, request]);

  const { fileDownload, downloadLocalFile, cancelFileDownload } = useFileTransfer({
    online, request, reportTimelineError, environmentIdRef, selectedRequestRef, connectorOnlineRef, secureChannelRef,
  });
  const { readVisualization, readTextFile, readTurnDiff, readPreviewImage } = useFilePreviews(request, threadId);

  const {
    connectorStatus,
    modelConfig,
    modelConfigLoading,
    refreshModelConfig,
    permissionConfig,
    permissionConfigLoading,
    saveModelConfig,
    savePermissionMode,
    refreshPermissionConfig,
    openPermissionSettingsOnDesktop,
  } = useSessionConfiguration({ environmentId, online, threadId, request, desktopState,
    recoveryKey: `${connectionEpoch}:${resumeEpoch}:${isManagedSession ? 'appServer' : ''}` });
  const agentLabel = connectorStatus?.agentLabel || (connectorStatus?.agent === 'antigravity' ? 'Antigravity' : 'Codex');
  const isCodex = connectorStatus?.agent !== 'antigravity';
  const itemsView = isCodex ? codexItemsView : undefined;
  const itemsViewRef = useRef(itemsView);
  itemsViewRef.current = itemsView;
  const preferenceKey = permissionPreferenceKey(connectorStatus?.capabilities);
  const savedNewSessionMode = newSessionDialogOpen && connectorStatus ? loadEnvironmentValue(preferenceKey, environmentId) : null;
  const newSessionPermissionMode = resolveNewSessionPermission(newSessionPermissionOverride ?? savedNewSessionMode, connectorStatus?.capabilities);
  const accountControlAvailable = connectorStatus?.capabilities.accountControl !== false;
  const steerSupported = connectorStatus?.capabilities.turnSteer !== false;
  const legacyAppServerAvailable = Boolean(threadId && !isManagedSession && connectorStatus?.capabilities.legacySessionAppServer);
  const legacyAppServerBusy = legacyAppServerAvailable && !running
    && (executionState === 'running' || executionState === 'waiting');
  const desktopTextFallbackAvailable = Boolean(threadId && !isManagedSession && connectorStatus?.mode === 'desktop');
  const legacyComposerBusy = legacyAppServerBusy && (!desktopTextFallbackAvailable || Boolean(pendingAttachment));

  const replayPendingRequests = useCallback(() => {
    if (!secureChannelRef.current?.isReady()) return 0;
    return requestManagerRef.current!.replay();
  }, []);

  const timelineAttachments = useMemo(() => {
    const attachments = new Map<string, ImageAttachment>();
    for (const item of timeline) {
      const attachment = resolveTimelineAttachment(item, threadId, knownAttachments, environmentId);
      if (attachment) attachments.set(attachment.path, attachment);
    }
    return [...attachments.values()];
  }, [environmentId, knownAttachments, threadId, timeline]);

  const { attachmentUrls, rememberImage, retryImages } = useTimelineImages(
    `${environmentId}:${threadId}:${selectedRequestRef.current}`, timelineAttachments, online, connectionEpoch, request,
  );

  const refreshSessions = useCallback(async (recoverApprovals = false) => {
    const refresh = { environment: environmentIdRef.current, channel: secureChannelRef.current };
    if (sessionRefreshInFlightRef.current?.environment === refresh.environment
      && sessionRefreshInFlightRef.current?.channel === refresh.channel) return [];
    sessionRefreshInFlightRef.current = refresh;
    const overlay = sessionStatusesRef.current;
    const started = overlay.approvalRevision;
    try {
      const data = await request<{ sessions: SidebarSession[]; desktopStatuses?: SessionStatusSnapshot | null }>('sessions.list', { sidebar: true, includeApprovalState: true });
      if (sessionRefreshInFlightRef.current !== refresh || environmentIdRef.current !== refresh.environment
        || secureChannelRef.current !== refresh.channel) return [];
      overlay.acceptList(data.sessions || [], started);
      overlay.accept(data.desktopStatuses, Date.now(), started);
      const nextSessions = overlay.apply((data.sessions || []).filter(session => !deletedSessionsRef.current.get(refresh.environment)?.has(session.id)),
        runningRef.current ? ownedTurnThreadIdRef.current || '' : '');
      setSessions(nextSessions);
      setSessionsInitialized(true);
      if (recoverApprovals && nextSessions.some(row => row.id !== threadIdRef.current
        && isSessionRunning(row.status) && row.waitingOnApproval === undefined)) {
        // An unscoped read recovers missed app-server approvals without taking over another chat's events.
        const { approvals } = await request<PendingApprovals>('approval.pending', {}, { timeoutMs: 4_000 });
        if (approvals.length && secureChannelRef.current === refresh.channel && environmentIdRef.current === refresh.environment) {
          overlay.restoreApprovals(approvals);
          setSessions(current => overlay.apply(current, runningRef.current ? ownedTurnThreadIdRef.current || '' : ''));
        }
      }
      return nextSessions;
    } catch {
      // Session refreshes are background synchronization. Connection status and
      // the next retry communicate failures without polluting the conversation.
      return [];
    } finally {
      if (sessionRefreshInFlightRef.current === refresh) sessionRefreshInFlightRef.current = null;
    }
  }, [request]);

  useEffect(() => {
    if (!sessionsInitialized) return;
    updateSessionAttention(current => reconcileSessionAttention(current, sessions, threadIdRef.current,
      runningRef.current ? ownedTurnThreadIdRef.current : null));
  }, [sessions, sessionsInitialized, updateSessionAttention]);

  const beginSecureChannel = useCallback((routeDeviceId = environmentIdRef.current) => {
    const socket = socketRef.current;
    if (!socket || socket.readyState !== WebSocket.OPEN) return false;
    secureChannelRef.current?.clear();
    sessionStatusesRef.current = new SessionStatusOverlay();
    const channel = new BrowserSecureChannel({
      identity: loadOrCreateBrowserDeviceIdentity(),
      routeDeviceId,
      send: (frame, options) => {
        if (socketRef.current !== socket || socket.readyState !== WebSocket.OPEN) return false;
        return sendWebSocketFrame(socket, frame, options);
      },
      onFrame: (frame) => messageHandlerRef.current(frame as BridgeMessage),
      onReady: () => {
        if (secureChannelRef.current !== channel || environmentIdRef.current !== routeDeviceId) return;
        connectorOnlineRef.current = true;
        setConnectionEpoch((current) => current + 1);
        setOnline(true);
        setStatusText(environmentOnlineLabel(routeDeviceId, environmentLabelsRef.current));
        replayPendingRequests();
        void refreshSessions(true);
      },
      onError: () => {
        if (secureChannelRef.current !== channel || environmentIdRef.current !== routeDeviceId) return;
        connectorOnlineRef.current = false;
        setOnline(false);
        setStatusText(t('安全通道中断，正在重连…', 'Secure channel interrupted. Reconnecting…'));
        if (socketRef.current === socket) socket.close(4410, 'secure channel failed');
      },
    });
    secureChannelRef.current = channel;
    return channel.start();
  }, [refreshSessions, replayPendingRequests]);

  const updateSidebarApproval = useCallback((event: string, payload: Record<string, unknown>) => {
    const overlay = sessionStatusesRef.current;
    if (overlay.observeApproval(event, payload)) {
      setSessions(current => overlay.apply(current, runningRef.current ? ownedTurnThreadIdRef.current || '' : ''));
    }
  }, []);

  const handleBridgeMessage = useCallback((message: BridgeMessage) => {
    if (message.type === 'direct.changed' && message.channelId) {
      const id = message.channelId;
      setDirectRevisions(previous => ({ ...previous, [id]: (previous[id] || 0) + 1 }));
      return;
    }
    if (message.type === 'collab.changed') {
      firstWorkspaceList.current = null;
      setCollaborationRevision(revision => revision + 1);
      return;
    }
    if (message.type === 'auth.pairing') {
      setStatusText(t('当前设备等待批准', 'This device is waiting for approval'));
      return;
    }
    if (message.type === 'auth.ok') {
      firstWorkspaceList.current = null;
      setRelayOnline(true);
      setSupportsCollaboration(message.collaboration === true);
      setCollaborationRevision(revision => revision + 1);
      if (!message.teamAuth?.directLogin || message.teamAuth.account || message.teamAuth.canBootstrap) {
        approvedDeviceRef.current = true;
        markBrowserDeviceApproved();
      }
      pairingCredentialRef.current = null;
      setPairingCredential(null);
      if (pairingTimeoutRef.current) clearTimeout(pairingTimeoutRef.current);
      pairingTimeoutRef.current = null;
      authAttemptModeRef.current = 'device';
      setPairingInput('');
      setPairingError('');
      setPairingDialogOpen(false);
      try {
        sessionStorage.removeItem(PENDING_PAIRING_KEY);
      } catch { /* blocked store */ }
      socketAuthenticatedRef.current = true;
      reconnectAttemptRef.current = 0;
      setConnecting(false);
      const nextTeam = message.teamAuth;
      if (teamAuthRef.current?.account && teamAuthRef.current.account.id !== nextTeam?.account?.id) {
        // Discard drafts, cached history and pending requests before switching principals.
        window.location.reload();
        return;
      }
      teamAuthRef.current = nextTeam;
      setTeamAuth(nextTeam);
      if (nextTeam?.required && !nextTeam.account) {
        setAuthenticated(false);
        finishInitialBootstrap();
        return;
      }
      setAuthenticated(true);
      const devices = normalizeEnvironmentIds(message.devices);
      onlineEnvironmentIdsRef.current = devices;
      setOnlineEnvironmentIds(devices);
      const inventory = readEnvironmentInventory(message.environments);
      setHasEnvironmentInventory(Boolean(inventory));
      environmentLabelsRef.current = inventory?.labels || {};
      setEnvironmentLabels(environmentLabelsRef.current);
      setEnvironmentIds((current) => {
        const next = inventory?.ids ?? mergeKnownEnvironmentIds(current, devices, environmentIdRef.current);
        storeKnownEnvironmentIds(next);
        return next;
      });
      if (workspacePage) {
        if (message.collaboration === true) firstWorkspaceList.current = startWorkspaceList(requestCollaboration, location.search, !!researchPanel);
        finishInitialBootstrap();
        return;
      }
      const routeDeviceId = environmentIdRef.current;
      const connected = devices.includes(routeDeviceId);
      if (connected) {
        connectorOnlineRef.current = false;
        setOnline(false);
        setStatusText(t('正在建立安全通道…', 'Establishing secure channel…'));
        beginSecureChannel(routeDeviceId);
      } else {
        secureChannelRef.current?.clear();
        secureChannelRef.current = null;
        connectorOnlineRef.current = false;
        setOnline(false);
        setStatusText(environmentOfflineLabel(routeDeviceId, environmentLabelsRef.current));
        finishInitialBootstrap();
      }
      return;
    }
    if (message.type === 'relay.response') {
      relayRequestsRef.current!.handle({ ...message, type: 'response' });
      return;
    }
    if (teamAuthRef.current?.required && !teamAuthRef.current.account) return;
    if (message.type === 'pong') return;
    if (requestManagerRef.current!.handle(message)) return;
    if (message.type === 'presence') {
      const devices = normalizeEnvironmentIds(message.devices);
      workspaceHosts.current?.updatePresence(devices);
      onlineEnvironmentIdsRef.current = devices;
      setOnlineEnvironmentIds(devices);
      const inventory = readEnvironmentInventory(message.environments);
      setHasEnvironmentInventory(Boolean(inventory));
      environmentLabelsRef.current = inventory?.labels || {};
      setEnvironmentLabels(environmentLabelsRef.current);
      setEnvironmentIds((current) => {
        const next = inventory?.ids ?? mergeKnownEnvironmentIds(current, devices, environmentIdRef.current);
        storeKnownEnvironmentIds(next);
        return next;
      });
      if (workspacePage) { finishInitialBootstrap(); return; }
      const routeDeviceId = environmentIdRef.current;
      const connected = devices.includes(routeDeviceId);
      if (!connected) {
        secureChannelRef.current?.clear();
        secureChannelRef.current = null;
        requestManagerRef.current!.interrupt();
        connectorOnlineRef.current = false;
        setOnline(false);
        setStatusText(environmentOfflineLabel(routeDeviceId, environmentLabelsRef.current));
        finishInitialBootstrap();
      } else {
        if (!secureChannelRef.current?.isReady()) {
          connectorOnlineRef.current = false;
          setOnline(false);
          setStatusText(t('正在建立安全通道…', 'Establishing secure channel…'));
          if (!secureChannelRef.current) beginSecureChannel(routeDeviceId);
        }
      }
      return;
    }
    if (message.type !== 'event') return;
    if (['turn.started', 'turn.ended', 'turn.error', 'approval.requested', 'approval.resolved'].includes(message.event || '')) {
      executionVersionRef.current += 1;
    }
    const payload = message.payload || {};
    if (message.event === 'sessions.status') {
      if (sessionStatusesRef.current.accept(payload as SessionStatusSnapshot)) {
        setSessions(current => sessionStatusesRef.current.apply(current,
          runningRef.current ? ownedTurnThreadIdRef.current || '' : ''));
      }
      return;
    }
    const eventThreadId = String(payload.threadId || '');
    // Mark the owning row before filtering events for the open conversation.
    updateSidebarApproval(message.event || '', payload);
    if (message.event === 'desktop.state') {
      if (eventThreadId === threadIdRef.current && eventThreadId !== managedThreadIdRef.current) {
        const state = payload as NativeDesktopState;
        setNativeState({ environmentId: environmentIdRef.current, value: state });
        approvalPollRef.current?.push({ approvals: state.approvals || [], desktopState: { ...state, waitingOnApproval: Boolean(state.waitingOnApproval) },
          ...(state.waitingOnApproval && !state.approvals?.length ? { externalApproval: {
            approvalId: '', threadId: eventThreadId, kind: 'desktop', source: 'desktop', actionable: false,
          } } : {}) });
      }
      return;
    }
    if (
      message.event !== 'turn.started'
      && !isEventForSelectedThread(eventThreadId, threadIdRef.current, ownedTurnThreadIdRef.current)
    ) {
      const ended = message.event === 'turn.error' || message.event === 'turn.ended';
      if (eventThreadId) updateSessionAttention((current) => ({
        ...current, [eventThreadId]: ended ? 'unread' : 'running',
      }));
      if (ended) {
        void refreshSessions();
      }
      return;
    }
    if (initialHistoryReadRef.current && eventThreadId === threadIdRef.current
      && /^(turn|tool|approval)\./.test(message.event || '')) {
      initialHistoryReadRef.current.receivedActivity = true;
    }
    if (message.event === 'turn.started') {
      const selectedThreadId = threadIdRef.current;
      const previousOwnedThreadId = ownedTurnThreadIdRef.current;
      const nextThreadId = String(payload.threadId || '');
      const adoptStartedThread = shouldAdoptStartedThread(
        nextThreadId, selectedThreadId, previousOwnedThreadId === NEW_TURN_KEY
          && Boolean(message.requestId) && message.requestId === pendingNewRequestRef.current,
      );
      if (nextThreadId && !adoptStartedThread) {
        updateSessionAttention((current) => ({ ...current, [nextThreadId]: 'running' }));
        return;
      }
      activeTurnIdRef.current = String(payload.turnId || '');
      runningRef.current = true;
      ownedTurnThreadIdRef.current = nextThreadId || selectedThreadId || NEW_TURN_KEY;
      turnProgressRef.current = {};
      updateExecution({
        running: true,
        ownedTurnThreadId: ownedTurnThreadIdRef.current,
        purpose: '',
        detail: '',
        progress: {},
        activity: 'starting',
        compactionStartedAt: null,
        startedAt: Date.now(),
        ...(nextThreadId ? { state: 'running' as const } : {}),
      });
      if (nextThreadId) {
        const deliveryEnvironment = environmentIdRef.current;
        const deliverySelection = selectedRequestRef.current;
        setMessageDelivery((current) => adoptDeliveryThread(current, deliveryEnvironment, deliverySelection, nextThreadId));
        const submitted = message.requestId && outgoingRef.current.find(item => item.id === message.requestId);
        if (submitted && !submitted.threadId) updateOutgoing(submitted.id, { ...submitted, shownThreadId: nextThreadId });
        if (!selectedThreadId) adoptNewThreadDraft(nextThreadId);
        setThreadId(nextThreadId);
        threadIdRef.current = nextThreadId;
        storeEnvironmentValue(LAST_THREAD_KEY, environmentIdRef.current, nextThreadId);
        setCreatingNewSession(false);
      }
    } else if (message.event === 'turn.compaction') {
      if (String(payload.turnId || '') !== activeTurnIdRef.current) return;
      const startedAt = epochMillis(payload.startedAt);
      updateExecution({ compactionStartedAt: startedAt });
      setTimeline(current => startedAt
        ? startTimelineCompaction(current, String(payload.turnId), startedAt)
        : finishTimelineCompaction(current, String(payload.turnId), Date.now()));
      if (viewport.following) viewport.forceBottom = true;
    } else if (message.event === 'turn.delta') {
      setLiveActivity('responding');
      appendStream(
        payload.phase === 'final_answer' ? 'assistant' : 'progress',
        String(payload.delta || ''),
        payload.itemId ? 'message:' + payload.itemId : '', payload.snapshot === true,
      );
    } else if (message.event === 'turn.reasoning') {
      setLiveActivity('planning');
      if (payload.publicSummary === true && typeof payload.text === 'string') {
        appendStream('progress', payload.text, 'summary:' + JSON.stringify([payload.itemId, payload.summaryIndex]), payload.snapshot === true);
      }
    } else if (message.event === 'turn.progress') {
      const progress = normalizeTurnProgress(payload);
      turnProgressRef.current = { ...turnProgressRef.current, ...progress };
      setTurnProgress(turnProgressRef.current);
    } else if (message.event === 'tool.started') {
      setLiveActivity(liveEventActivity(payload));
      const detail = normalizeToolPurpose(payload.detail);
      if (detail) setActivityDetail(detail);
    } else if (message.event === 'tool.completed') {
      setLiveActivity('checking');
      const detail = normalizeToolPurpose(payload.detail);
      if (detail) setActivityDetail(`✓ ${detail}`);
    } else if (message.event === 'turn.questions') {
      const questions = normalizeAsyncQuestions(payload.questions);
      if (!questions) return;
      streamItemRef.current = null;
      if (viewport.following) viewport.forceBottom = true;
      setTimeline((current) => current.some((item) => item.questions?.[0]?.id === questions[0].id)
        ? current : [...current, {
          id: `questions:${questions[0].id}`, kind: 'assistant', questions,
          text: questions.map((question) => question.title).join('\n\n'),
          historyTurnId: String(payload.turnId || activeTurnIdRef.current || ''),
          completedAt: Date.now(), transient: true,
        }]);
    } else if (message.event === 'turn.final') {
      setLiveActivity('responding');
      const text = String(payload.text || '');
      finishAssistant(text, turnProgressRef.current.files);
    } else if (message.event === 'approval.requested') {
      const nextApproval = {
        approvalId: String(payload.approvalId || ''),
        threadId: String(payload.threadId || threadIdRef.current || ''),
        kind: String(payload.kind || 'action'),
        summary: String(payload.summary || ''),
        actionable: true,
      };
      if (!nextApproval.threadId || nextApproval.threadId === threadIdRef.current) {
        setApproval(nextApproval);
        runningRef.current = true;
        ownedTurnThreadIdRef.current = nextApproval.threadId || threadIdRef.current || NEW_TURN_KEY;
        updateExecution((current) => ({
          running: true,
          ownedTurnThreadId: ownedTurnThreadIdRef.current,
          state: 'waiting',
          activity: 'waiting',
          startedAt: current.startedAt || Date.now(),
        }));
        if (viewport.following) viewport.forceBottom = true;
      }
    } else if (message.event === 'approval.resolved') {
      // A sibling approval may still be open in this thread.
      if (!payload.approvalId || approvalRef.current?.approvalId === payload.approvalId) setApproval(null);
      void approvalPollRef.current?.refresh();
      addTimelineNotice({
        kind: 'approval',
        decision: payload.approved === true ? 'approved' : 'rejected',
        approvalKind: String(payload.kind || 'action'),
        summary: String(payload.summary || ''),
      });
    } else if (message.event === 'turn.error') {
      setTimeline(clearPendingCompactions);
      const error = String(payload.error || t(`${agentLabel} 运行错误`, `${agentLabel} execution error`));
      addTimelineNotice({ kind: 'turnStatus', status: 'error', detail: error }, String(payload.turnId || ''));
      streamItemRef.current = null;
      activeTurnIdRef.current = '';
      setApproval(null);
      turnProgressRef.current = {};
      runningRef.current = false;
      ownedTurnThreadIdRef.current = null;
      resetExecution('failed');
    } else if (message.event === 'turn.ended') {
      setTimeline(clearPendingCompactions);
      if (payload.reason === 'cancelled') {
        addTimelineNotice({ kind: 'turnStatus', status: 'aborted', detail: 'cancelled' }, String(payload.turnId || ''));
      } else if (payload.reason === 'failed') {
        addTimelineNotice({ kind: 'turnStatus', status: 'failed', detail: String(payload.error || '') }, String(payload.turnId || ''));
      }
      streamItemRef.current = null;
      activeTurnIdRef.current = '';
      setApproval(null);
      turnProgressRef.current = {};
      runningRef.current = false;
      ownedTurnThreadIdRef.current = null;
      updateExecution((current) => ({
        running: false,
        ownedTurnThreadId: null,
        purpose: '',
        detail: '',
        activity: 'working',
        startedAt: null,
        compactionStartedAt: null,
        progress: {},
        state: payload.reason === 'failed' || current.state === 'failed' ? 'failed' : 'completed',
      }));
      void refreshSessions();
    }
  }, [
    addTimelineNotice, adoptNewThreadDraft, appendStream, beginSecureChannel, finishAssistant, finishInitialBootstrap,
    refreshSessions, resetExecution, updateExecution, updateSessionAttention, updateSidebarApproval, workspacePage, requestCollaboration, researchPanel,
  ]);

  useEffect(() => { messageHandlerRef.current = handleBridgeMessage; }, [handleBridgeMessage]);

  const rejectPendingRequests = useCallback((message: string) => {
    requestManagerRef.current!.rejectAll(message);
    relayRequestsRef.current!.rejectAll(message);
  }, []);

  const clearReconnectTimer = useCallback(() => {
    if (!reconnectTimerRef.current) return;
    clearTimeout(reconnectTimerRef.current);
    reconnectTimerRef.current = null;
  }, []);

  const clearPendingPairing = useCallback(() => {
    pairingCredentialRef.current = null;
    setPairingCredential(null);
    if (pairingTimeoutRef.current) clearTimeout(pairingTimeoutRef.current);
    pairingTimeoutRef.current = null;
    try { sessionStorage.removeItem(PENDING_PAIRING_KEY); } catch { /* blocked store */ }
  }, []);

  const stopPairing = useCallback((error = '', keepDialogOpen = true) => {
    reconnectWantedRef.current = false;
    clearReconnectTimer();
    clearPendingPairing();
    const socket = socketRef.current;
    // Detach before closing: a late challenge/auth.ok/close from this attempt
    // must not affect cancellation or a newly entered pairing code.
    socketRef.current = null;
    socketAuthenticatedRef.current = false;
    socket?.close(1000, 'pairing stopped');
    secureChannelRef.current?.clear();
    secureChannelRef.current = null;
    connectorOnlineRef.current = false;
    setConnecting(false);
    setOnline(false);
    setAuthenticated(false);
    finishInitialBootstrap();
    rejectPendingRequests(t('配对已结束', 'Pairing ended'));
    setPairingError(error);
    setPairingDialogOpen(keepDialogOpen);
    setStatusText(error || t('已取消配对，可以重新输入', 'Pairing cancelled. You can enter another code.'));
    // Closing an unsubmitted link must not discard an existing device approval.
    if (!keepDialogOpen) {
      approvedDeviceRef.current = hasApprovedBrowserDevice();
      reconnectWantedRef.current = true;
      scheduleReconnectRef.current(true);
    }
  }, [clearPendingPairing, clearReconnectTimer, finishInitialBootstrap, rejectPendingRequests]);

  const openSocket = useCallback((replaceExisting = false) => {
    if (!reconnectWantedRef.current) return;
    if (navigator.onLine === false) {
      setConnecting(false);
      setOnline(false);
      setStatusText(t('等待网络恢复', 'Waiting for network'));
      return;
    }
    const existing = socketRef.current;
    if (existing && !replaceExisting && (
      existing.readyState === WebSocket.OPEN || existing.readyState === WebSocket.CONNECTING
    )) return;
    if (existing) {
      socketRef.current = null;
      existing.close(1000, 'connection replaced');
      requestManagerRef.current!.interrupt();
    }
    // The detached socket's close callback cannot clean up a replacement.
    // Invalidate its channel and reads before exposing the new connection.
    if (teamAuthRef.current?.required) {
      setAuthenticated(false);
      setRelayOnline(false);
    }
    secureChannelRef.current?.clear();
    secureChannelRef.current = null;
    connectorOnlineRef.current = false;
    setOnline(false);
    runningRef.current = false;
    ownedTurnThreadIdRef.current = null;
    updateExecution({ running: false, ownedTurnThreadId: null });
    clearReconnectTimer();
    setConnecting(true);
    setStatusText(reconnectAttemptRef.current ? t('正在重新连接…', 'Reconnecting…') : t('正在连接服务器…', 'Connecting to the server…'));
    const scheme = location.protocol === 'https:' ? 'wss:' : 'ws:';
    const socket = new WebSocket(`${scheme}//${location.host}/ws`);
    socketRef.current = socket;
    lastServerActivityRef.current = Date.now();
    socketAuthenticatedRef.current = false;
    socket.addEventListener('message', (incoming) => {
      if (socketRef.current !== socket) return;
      lastServerActivityRef.current = Date.now();
      try {
        const message = JSON.parse(String(incoming.data)) as BridgeMessage;
        if (message.type === 'auth.challenge') {
          const protocol = requireCurrentProtocol(message.protocol);
          setRelayUsesPairing(!message.teamAuth?.directLogin);
          setStatusText(t('正在验证设备身份…', 'Verifying device identity…'));
          const challenge = String(message.challenge || '');
          const pairing = pairingCredentialRef.current;
          if (pairing) {
            authAttemptModeRef.current = 'pairing';
            const identity = loadOrCreateBrowserDeviceIdentity();
            const proof = createBrowserPairingProof({
              verifier: browserPairingVerifier(pairing.secret),
              challenge,
              pairingId: pairing.id,
              deviceId: identity.id,
              publicKey: identity.publicKey,
            });
            const device = createBrowserDeviceProof({ challenge, role: 'client', authProof: proof });
            sendWebSocketFrame(socket, {
              type: 'auth.enroll', role: 'client', pairingId: pairing.id, proof, device, protocol,
            });
          } else if (approvedDeviceRef.current || message.teamAuth?.directLogin) {
            authAttemptModeRef.current = 'device';
            const device = createBrowserDeviceProof({
              challenge, role: 'client', authProof: DEVICE_KEY_AUTH_CONTEXT,
            });
            sendWebSocketFrame(socket, { type: 'auth.device', role: 'client', device, protocol });
          } else {
            socket.close(4401, 'pairing required');
          }
          return;
        }
        if (workspacePage && workspaceHosts.current?.socket === socket && workspaceHosts.current.handle(message)) return;
        if (secureChannelRef.current?.handle(message as Record<string, any>)) return;
        messageHandlerRef.current(message);
      } catch {
        if (!socketAuthenticatedRef.current) socket.close(4003, 'invalid authentication challenge');
      }
    });
    socket.addEventListener('close', (event) => {
      if (socketRef.current !== socket) return;
      if (!socketAuthenticatedRef.current && authAttemptModeRef.current === 'pairing') {
        stopPairing(pairingFailureMessage(event.code));
        return;
      }
      const replayPending = reconnectWantedRef.current
        && ![4003, 4403, 4406, 4407, 4429].includes(event.code);
      socketRef.current = null;
      socketAuthenticatedRef.current = false;
      setRelayOnline(false);
      if (teamAuthRef.current?.required) setAuthenticated(false);
      if (teamAuthRef.current?.account && (event.code === 4403 || event.reason === 'account session expired')) {
        if (event.code === 4403) clearBrowserDeviceApproval();
        window.location.reload();
        return;
      }
      if (event.code === 4403) {
        teamAuthRef.current = undefined;
        setTeamAuth(undefined);
      }
      relayRequestsRef.current!.rejectAll(t('中继连接中断，请重连后核对操作结果。', 'Disconnected from relay. Check your changes after reconnecting.'));
      onlineEnvironmentIdsRef.current = [];
      setOnlineEnvironmentIds([]);
      connectorOnlineRef.current = false;
      secureChannelRef.current?.clear();
      secureChannelRef.current = null;
      requestManagerRef.current!.interrupt();
      setConnecting(false);
      setOnline(false);
      executionVersionRef.current += 1;
      runningRef.current = false;
      ownedTurnThreadIdRef.current = null;
      updateExecution({ running: false, ownedTurnThreadId: null });
      if (!replayPending) rejectPendingRequests(t('连接已断开', 'Connection closed'));
      if (event.code === 4401) {
        reconnectWantedRef.current = false;
        finishInitialBootstrap();
        setStatusText(t('等待配对', 'Awaiting pairing'));
        return;
      }
      if (event.code === 4003) {
        reconnectWantedRef.current = false;
        finishInitialBootstrap();
        setAuthenticated(false);
        setStatusText(t('配对凭据无效或已过期', 'Pairing credential is invalid or expired'));
        return;
      }
      if (event.code === 4403) {
        setAuthenticated(false);
        finishInitialBootstrap();
        approvedDeviceRef.current = false;
        clearBrowserDeviceApproval();
        reconnectWantedRef.current = false;
        setStatusText(t('这台设备的授权已失效，请重新配对', 'This device is no longer approved. Pair it again.'));
        return;
      }
      if (event.code === 4407) {
        reconnectWantedRef.current = false;
        setAuthenticated(false);
        finishInitialBootstrap();
        setStatusText(t('设备身份验证失败', 'Device identity verification failed'));
        return;
      }
      if (event.code === 4406) {
        reconnectWantedRef.current = false;
        setAuthenticated(false);
        finishInitialBootstrap();
        setStatusText(t('连接协议已更新，请刷新页面', 'Connection protocol updated. Refresh the page.'));
        return;
      }
      if (event.code === 4429) {
        reconnectWantedRef.current = false;
        setAuthenticated(false);
        finishInitialBootstrap();
        setStatusText(t('登录尝试过多，请 15 分钟后重试', 'Too many login attempts. Try again in 15 minutes.'));
        return;
      }
      setStatusText(navigator.onLine === false
        ? t('等待网络恢复', 'Waiting for network')
        : t('连接中断，准备重连…', 'Connection lost. Reconnecting…'));
      scheduleReconnectRef.current();
    });
    socket.addEventListener('error', () => {
      if (socketRef.current === socket) setStatusText(t('连接失败', 'Connection failed'));
    });
  }, [
    clearReconnectTimer, finishInitialBootstrap,
    rejectPendingRequests, stopPairing, updateExecution,
  ]);

  const scheduleReconnect = useCallback((immediate = false) => {
    if (!reconnectWantedRef.current) return;
    clearReconnectTimer();
    if (navigator.onLine === false) {
      setConnecting(false);
      setStatusText(t('等待网络恢复', 'Waiting for network'));
      return;
    }
    const attempt = reconnectAttemptRef.current;
    const delay = immediate
      ? 0
      : Math.min(RECONNECT_MAX_DELAY_MS, 1_000 * (2 ** attempt)) + Math.floor(Math.random() * 500);
    reconnectAttemptRef.current = immediate ? attempt : attempt + 1;
    setConnecting(true);
    const seconds = Math.max(1, Math.ceil(delay / 1_000));
    setStatusText(delay
      ? t(`将在 ${seconds} 秒后重连…`, `Reconnecting in ${seconds}s…`)
      : t('正在连接服务器…', 'Connecting to the server…'));
    reconnectTimerRef.current = setTimeout(() => {
      reconnectTimerRef.current = null;
      openSocket(true);
    }, delay);
  }, [clearReconnectTimer, openSocket]);

  useEffect(() => { scheduleReconnectRef.current = scheduleReconnect; }, [scheduleReconnect]);

  const pairBrowser = useCallback((credential: BrowserPairingCredential) => {
    const serialized = encodeBrowserPairingCredential(credential);
    clearPendingPairing();
    pairingCredentialRef.current = credential;
    setPairingCredential(credential);
    setPairingInput(serialized);
    setPairingError('');
    approvedDeviceRef.current = false;
    clearBrowserDeviceApproval();
    authAttemptModeRef.current = 'pairing';
    reconnectWantedRef.current = true;
    reconnectAttemptRef.current = 0;
    setInitialBootstrapPending(false);
    setSessionsInitialized(false);
    setPairingDialogOpen(true);
    setStatusText(t('正在安全配对…', 'Pairing securely…'));
    pairingTimeoutRef.current = setTimeout(() => stopPairing(pairingFailureMessage(4001)), PAIRING_TIMEOUT_MS);
    try { openSocket(true); } catch { stopPairing(pairingFailureMessage(1006)); }
  }, [clearPendingPairing, openSocket, stopPairing]);

  useEffect(() => {
    const receivePairingLink = () => {
      let storage: Storage | undefined;
      try { storage = sessionStorage; } catch { /* blocked store */ }
      const input = takePairingInput(location, history, storage);
      if (input === null) return;
      stopPairing();
      approvedDeviceRef.current = false;
      setPairingInput(input);
      setStatusText(t('已读取配对链接，请确认配对', 'Pairing link loaded. Confirm to pair.'));
    };
    window.addEventListener('hashchange', receivePairingLink);
    return () => window.removeEventListener('hashchange', receivePairingLink);
  }, [stopPairing]);

  useEffect(() => {
    reconnectWantedRef.current = initialPairingInput === null;
    if (reconnectWantedRef.current) scheduleReconnect(true);

    const reconnectNow = () => {
      if (!reconnectWantedRef.current) return;
      const socket = socketRef.current;
      if (socket?.readyState === WebSocket.OPEN && socketAuthenticatedRef.current) {
        if (lastServerActivityRef.current && Date.now() - lastServerActivityRef.current > CLIENT_STALE_AFTER_MS) {
          scheduleReconnectRef.current(true);
          return;
        }
        sendWebSocketFrame(socket, { type: 'ping', at: Date.now() });
        return;
      }
      reconnectAttemptRef.current = 0;
      scheduleReconnect(true);
    };
    const handleOnline = () => {
      if (!reconnectWantedRef.current) return;
      reconnectAttemptRef.current = 0;
      scheduleReconnect(true);
    };
    const handleOffline = () => {
      if (teamAuthRef.current?.required) {
        setAuthenticated(false);
        setRelayOnline(false);
      }
      setOnline(false);
      setConnecting(false);
      setStatusText(t('等待网络恢复', 'Waiting for network'));
    };
    const handleVisibility = () => {
      if (document.visibilityState === 'visible') {
        setResumeEpoch((current) => current + 1);
        reconnectNow();
      }
    };
    window.addEventListener('online', handleOnline);
    window.addEventListener('offline', handleOffline);
    document.addEventListener('visibilitychange', handleVisibility);
    window.addEventListener('pageshow', handleVisibility);
    return () => {
      reconnectWantedRef.current = false;
      clearReconnectTimer();
      if (pairingTimeoutRef.current) clearTimeout(pairingTimeoutRef.current);
      pairingTimeoutRef.current = null;
      window.removeEventListener('online', handleOnline);
      window.removeEventListener('offline', handleOffline);
      document.removeEventListener('visibilitychange', handleVisibility);
      window.removeEventListener('pageshow', handleVisibility);
      const socket = socketRef.current;
      socketRef.current = null;
      secureChannelRef.current?.clear();
      secureChannelRef.current = null;
      socket?.close(1000, 'page closed');
      rejectPendingRequests(t('页面已关闭', 'Page closed'));
    };
  }, [clearReconnectTimer, initialPairingInput, rejectPendingRequests, scheduleReconnect]);

  useEffect(() => {
    const heartbeat = setInterval(() => {
      const socket = socketRef.current;
      if (!socket || socket.readyState !== WebSocket.OPEN || !socketAuthenticatedRef.current) return;
      if (document.visibilityState === 'hidden') return;
      if (lastServerActivityRef.current && Date.now() - lastServerActivityRef.current > CLIENT_STALE_AFTER_MS) {
        scheduleReconnectRef.current(true);
        return;
      }
      sendWebSocketFrame(socket, { type: 'ping', at: Date.now() });
    }, CLIENT_HEARTBEAT_MS);
    return () => clearInterval(heartbeat);
  }, []);

  useEffect(() => {
    if (!authenticated || !online) return;
    const refreshVisibleSessions = () => {
      if (document.visibilityState === 'visible') void refreshSessions();
    };
    const timer = setInterval(refreshVisibleSessions, SESSION_STATUS_REFRESH_MS);
    document.addEventListener('visibilitychange', refreshVisibleSessions);
    return () => {
      clearInterval(timer);
      document.removeEventListener('visibilitychange', refreshVisibleSessions);
    };
  }, [authenticated, online, refreshSessions]);

  const loadHistory = useCallback(async (targetThreadId: string, cursor: string | null, requestVersion: number, changedView?: CodexItemsView) => {
    const viewVersion = historyViewVersion.current;
    const requestChannel = secureChannelRef.current;
    const requestEnvironment = environmentIdRef.current;
    const read = cursor ? null : { pendingLive: true, receivedActivity: false };
    if (read) initialHistoryReadRef.current = read;
    const executionAtRead = executionVersionRef.current;
    const current = () => selectedRequestRef.current === requestVersion && threadIdRef.current === targetThreadId
      && secureChannelRef.current === requestChannel && environmentIdRef.current === requestEnvironment
      && historyViewVersion.current === viewVersion && (!read || initialHistoryReadRef.current === read);
    const activityCurrent = () => current() && !read?.receivedActivity
      && executionVersionRef.current === executionAtRead && !runningRef.current;
    if (!cursor) initialHistoryAttemptRef.current = `${requestVersion}:${connectionEpoch}:${resumeEpoch}`;
    setHistoryLoading(true);
    setOlderHistoryError(false);
    let loadingOlder = !!cursor;
    try {
      const { page, items, hydrateLive, fillRecent } = await loadHistoryPage(request, targetThreadId, cursor, HISTORY_PAGE_SIZE, itemsViewRef.current);
      if (!current()) {
        if (read) read.pendingLive = false;
        return;
      }
      const prepend = (earlier: TimelineItem[]) => {
        const reading = !viewport.following;
        if (messageListRef.current && reading) viewport.capture(messageListRef.current);
        setTimeline((current) => prependHistoryPage(earlier, current, { preserveProgressCards: reading }));
      };
      if (cursor) prepend(items);
      else if (read) {
        if (!changedView) {
          viewport.following = true;
          viewport.forceBottom = true;
        }
        const applyActivity = (state: HistoryPage) => {
          if (changedView) return;
          setContextUsage(normalizeContextUsage(state.contextUsage) || normalizeContextUsage(page.contextUsage) || null);
          followFingerprintRef.current = historyFingerprint(state.turns, state.turnProgress);
          latestActivityIdRef.current = state.activityId || '';
          const latestStatus = state.turns[0]?.status;
          const active = latestStatus === 'inProgress';
          updateExecution({
            state: active ? 'running' : latestStatus === 'failed' ? 'failed' : 'idle',
            compactionStartedAt: active ? epochMillis(state.compactionStartedAt) : null,
            purpose: active ? normalizeToolPurpose(state.toolPurpose) : '',
            detail: active ? normalizeToolPurpose(state.activityDetail) : '',
            activity: active
              ? safeActivityKind(state.activityKind || (state.toolPurpose ? 'planning' : 'working'))
              : 'working',
            startedAt: active ? epochMillis(state.activityStartedAt || state.turns[0]?.startedAt) || Date.now() : null,
            progress: active ? normalizeTurnProgress(state.turnProgress) : {},
          });
        };
        if (changedView) {
          const streamId = streamItemRef.current?.id;
          setTimeline(existing => mergeReplyViewPage(existing, items, streamId));
        } else if (activityCurrent()) {
          applyActivity(page);
          setTimeline(startTimelineCompaction(items, page.activityId || '', epochMillis(page.compactionStartedAt)));
        } else {
          // A send or stream event won the race. Add the saved history behind it.
          setTimeline(existing => prependHistoryPage(items, existing));
        }
        void hydrateLive(activityCurrent, (state, merge) => {
          applyActivity(state);
          liveHistoryHydratedThreadRef.current = targetThreadId;
          rememberQuestionReplies(state.questionReplies);
          if (viewport.following) viewport.forceBottom = true;
          setTimeline(existing => changedView ? merge(existing)
            : syncTimelineCompaction(merge(existing), state.activityId || '', epochMillis(state.compactionStartedAt)));
        }).finally(() => { read.pendingLive = false; });
      }
      rememberQuestionReplies(page.questionReplies);
      setNextCursor(page.nextCursor || null);
      restoredHistoryVersion.current = null;
      setMissingHistory(null);
      setInitialHistoryLoaded(true);
      loadingOlder = true;
      await fillRecent(current, (older, batch) => {
        prepend(batch);
        rememberQuestionReplies(older.questionReplies);
        setNextCursor(older.nextCursor || null);
      });
    } catch (error) {
      if (read) read.pendingLive = false;
      if (current()) {
        if (loadingOlder) setOlderHistoryError(true);
        else {
          const missing = missingHistorySelection(error, restoredHistoryVersion.current === requestVersion, requestEnvironment, targetThreadId);
          if (missing) {
            restoredHistoryVersion.current = null;
            setMissingHistory(missing);
            setInitialHistoryLoaded(false);
            finishInitialBootstrap();
          } else reportTimelineError(error);
        }
      }
    } finally {
      if (historyViewVersion.current === viewVersion && selectedRequestRef.current === requestVersion
        && (!read || initialHistoryReadRef.current === read)) setHistoryLoading(false);
    }
  }, [connectionEpoch, resumeEpoch, finishInitialBootstrap, rememberQuestionReplies, reportTimelineError, request, updateExecution]);

  const changeCodexItemsView = (next: CodexItemsView) => {
    if (next === itemsView) return;
    historyViewVersion.current++;
    itemsViewRef.current = next;
    setCodexItemsView(next);
    try { localStorage.setItem(CODEX_REPLY_VIEW_KEY, next); } catch { /* usable until this tab closes */ }
    followFingerprintRef.current = '';
    if (threadIdRef.current && online) void loadHistory(threadIdRef.current, null, selectedRequestRef.current, next);
    else if (threadIdRef.current) {
      initialHistoryAttemptRef.current = '';
      setHistoryLoading(false);
      setInitialHistoryLoaded(false);
    }
  };

  useEffect(() => {
    // An initial read can time out while mobile timers are suspended. Re-enter
    // the selected conversation after recovery instead of leaving it stuck.
    const key = `${selectedRequestRef.current}:${connectionEpoch}:${resumeEpoch}`;
    if (online && threadId && !initialHistoryLoaded && !historyLoading && initialHistoryAttemptRef.current !== key) {
      void loadHistory(threadId, null, selectedRequestRef.current);
    }
    // Retry on an actual recovery, not continuously after a permanent failure.
  }, [connectionEpoch, resumeEpoch, online, threadId, initialHistoryLoaded, historyLoading, loadHistory]);

  useEffect(() => {
    if (!threadId) {
      followFingerprintRef.current = '';
      setFollowState('idle');
      return;
    }
    if (!initialHistoryLoaded || running || !online) return;
    let disposed = false;
    const controller = new AbortController();
    let timer: ReturnType<typeof setTimeout> | undefined;

    const schedule = (delay: number) => {
      if (!disposed) timer = setTimeout(pollLatest, delay);
    };
    const pollLatest = async () => {
      if (disposed) return;
      const read = initialHistoryReadRef.current;
      if (read?.pendingLive) {
        schedule(800);
        return;
      }
      if (document.visibilityState === 'hidden') {
        schedule(8_000);
        return;
      }
      try {
        const requestChannel = secureChannelRef.current;
        const viewVersion = historyViewVersion.current;
        const page = await request<HistoryPage>('session.turns.list', {
          threadId,
          limit: 2,
          mode: 'live',
          ...(itemsView && { itemsView }),
          questionIds: visibleQuestionIdsRef.current,
        }, { signal: controller.signal });
        if (disposed || historyViewVersion.current !== viewVersion || threadIdRef.current !== threadId || secureChannelRef.current !== requestChannel) return;
        if (read !== initialHistoryReadRef.current) { schedule(800); return; }
        rememberQuestionReplies(page.questionReplies);
        const nextContextUsage = normalizeContextUsage(page.contextUsage);
        if (nextContextUsage) setContextUsage(nextContextUsage);
        const fingerprint = historyFingerprint(page.turns, page.turnProgress);
        const previousFingerprint = followFingerprintRef.current;
        const changed = Boolean(previousFingerprint && previousFingerprint !== fingerprint);
        const latestStatus = page.turns[0]?.status;
        const inProgress = latestStatus === 'inProgress';
        const failed = latestStatus === 'failed';
        updateExecution((current) => ({
          compactionStartedAt: inProgress ? epochMillis(page.compactionStartedAt) : null,
          purpose: inProgress ? normalizeToolPurpose(page.toolPurpose) || current.purpose : '',
          detail: inProgress ? normalizeToolPurpose(page.activityDetail) : '',
          activity: inProgress
            ? safeActivityKind(page.activityKind || (page.toolPurpose ? 'planning' : 'working'))
            : 'working',
          startedAt: inProgress
            ? epochMillis(page.activityStartedAt || page.turns[0]?.startedAt) || current.startedAt || Date.now()
            : null,
          progress: inProgress ? normalizeTurnProgress(page.turnProgress) : {},
        }));
        const latestItems = attachLatestAssistantFileChanges(historyItems(page.turns, page.source), page.turnProgress);
        if (liveHistoryHydratedThreadRef.current !== threadId) {
          liveHistoryHydratedThreadRef.current = threadId;
        }
        const awaitingDesktopTurn = awaitingDesktopTurnRef.current;
        const awaitedMessageSeen = Boolean(awaitingDesktopTurn
          && latestItems.some((item) => item.kind === 'user' && item.text.trim() === awaitingDesktopTurn.text));
        const newActivitySeen = Boolean(awaitingDesktopTurn
          && awaitingDesktopTurn.previousActivityId
          && page.activityId
          && page.activityId !== awaitingDesktopTurn.previousActivityId);
        if (awaitingDesktopTurn && (awaitedMessageSeen || newActivitySeen)) {
          awaitingDesktopTurn.seen = true;
          if (page.activityId) awaitingDesktopTurn.activityId = page.activityId;
        }
        followFingerprintRef.current = fingerprint;
        latestActivityIdRef.current = page.activityId || latestActivityIdRef.current;
        setFollowState(inProgress || changed ? 'following' : 'synced');

        if (inProgress) setExecutionState('running');
        else if (failed) {
          awaitingDesktopTurnRef.current = null;
          setExecutionState('failed');
        } else if (
          awaitingDesktopTurn?.seen
          && latestStatus === 'completed'
          && (!awaitingDesktopTurn.activityId || !page.activityId || awaitingDesktopTurn.activityId === page.activityId)
        ) {
          awaitingDesktopTurnRef.current = null;
          setExecutionState('completed');
        } else if (!awaitingDesktopTurn && latestStatus === 'completed') {
          setExecutionState((current) => current === 'running' || current === 'waiting' ? 'completed' : current);
        }

        const historyChanged = !previousFingerprint || previousFingerprint !== fingerprint;
        if (viewport.following && (historyChanged || page.compactionStartedAt)) viewport.forceBottom = true;
        const latestTurnIds = new Set(latestItems
          .map((item) => item.historyTurnId)
          .filter((turnId): turnId is string => Boolean(turnId)));
        setTimeline((current) => {
          const merged = historyChanged ? mergeHistorySnapshot(current, latestItems, latestTurnIds, { partial: true }) : current;
          return inProgress
            ? syncTimelineCompaction(merged, page.activityId || '', epochMillis(page.compactionStartedAt))
            : clearPendingCompactions(merged);
        });
        schedule(inProgress || changed ? 1_500 : 6_000);
      } catch {
        if (disposed) return;
        setFollowState('error');
        schedule(8_000);
      }
    };

    setFollowState('checking');
    schedule(liveHistoryHydratedThreadRef.current === threadId ? 1_500 : 800);
    return () => {
      disposed = true;
      controller.abort();
      if (timer) clearTimeout(timer);
    };
  }, [connectionEpoch, resumeEpoch, initialHistoryLoaded, itemsView, online, rememberQuestionReplies, request, running, threadId, updateExecution]);

  useEffect(() => {
    if (authenticated && online) preloadMessageBubble();
  }, [authenticated, online]);

  const selectSession = useCallback((session: Session | null, { closeDrawer = true, restoring = false }: { closeDrawer?: boolean; restoring?: boolean } = {}) => {
    const nextThreadId = session?.id || null;
    if (nextThreadId) {
      updateSessionAttention((current) => markSessionAttentionRead(current, nextThreadId));
    }
    if (nextThreadId && nextThreadId === threadIdRef.current) {
      if (!restoring) restoredHistoryVersion.current = null;
      if (initialHistoryLoaded || historyLoading) {
        if (closeDrawer) setDrawerOpen(false);
        return;
      }
    } else {
      setMissingHistory(null);
    }
    cancelFileDownload();
    invalidateMessageAttachment();
    selectedRequestRef.current += 1;
    const requestVersion = selectedRequestRef.current;
    restoredHistoryVersion.current = restoring ? requestVersion : null;
    setThreadId(nextThreadId);
    threadIdRef.current = nextThreadId;
    setCreatingNewSession(false);
    if (nextThreadId) storeEnvironmentValue(LAST_THREAD_KEY, environmentIdRef.current, nextThreadId);
    setTimeline([]);
    setResolvedQuestionAnswers({});
    setContextUsage(null);
    viewport.reset();
    olderHistoryLoadingRef.current = null;
    setNextCursor(null);
    setOlderHistoryError(false);
    setOlderHistoryAutoLoadEnabled(false);
    setInitialHistoryLoaded(!nextThreadId);
    setHistoryLoading(false);
    liveHistoryHydratedThreadRef.current = null;
    followFingerprintRef.current = '';
    latestActivityIdRef.current = '';
    awaitingDesktopTurnRef.current = null;
    setFollowState(nextThreadId ? 'checking' : 'idle');
    pendingNewRequestRef.current = null;
    executionVersionRef.current += 1;
    runningRef.current = false;
    ownedTurnThreadIdRef.current = null;
    resetExecutionPresentation();
    setApproval(null);
    viewport.following = true;
    streamItemRef.current = null;
    activeTurnIdRef.current = '';
    if (closeDrawer) setDrawerOpen(false);
    if (nextThreadId) {
      preloadMessageBubble();
      void loadHistory(nextThreadId, null, requestVersion);
    }
  }, [cancelFileDownload, historyLoading, initialHistoryLoaded, invalidateMessageAttachment, loadHistory, resetExecutionPresentation, updateSessionAttention]);

  const selectEnvironment = useCallback((value: string) => {
    const nextEnvironmentId = normalizeEnvironmentId(value);
    if (!nextEnvironmentId || nextEnvironmentId === environmentIdRef.current) {
      return;
    }

    selectedRequestRef.current += 1;
    cancelFileDownload();
    // The relay and its project requests survive a change of direct connector.
    requestManagerRef.current!.rejectAll(t('已切换执行环境', 'Execution environment changed'));
    secureChannelRef.current?.clear();
    secureChannelRef.current = null;
    connectorOnlineRef.current = false;
    runningRef.current = false;
    ownedTurnThreadIdRef.current = null;
    setOnline(false);
    setPendingAttachment(null);
    setEnvironmentId(nextEnvironmentId);
    environmentIdRef.current = nextEnvironmentId;
    storeSelectedEnvironmentId(nextEnvironmentId);
    setEnvironmentIds((current) => {
      const next = mergeKnownEnvironmentIds(current, onlineEnvironmentIdsRef.current, nextEnvironmentId);
      storeKnownEnvironmentIds(next);
      return next;
    });
    const nextAttention = loadSessionAttention(nextEnvironmentId);
    setSessionAttention(nextAttention);
    sessionAttentionRef.current = nextAttention;
    setSessions([]);
    setSessionsInitialized(false);
    setSessionSearch('');
    setSearchOpen(false);
    closeNewSessionDialog();
    setRenameDialogOpen(false);
    setAccountEnvironmentId(null);
    setDotEnvironmentId(null);
    setDotOpen(false);
    setNewSessionCwd(() => {
      const stored = loadEnvironmentValue(NEW_SESSION_CWD_KEY, nextEnvironmentId) || '';
      return isTemporaryProjectPath(stored) ? '' : stored;
    });
    selectSession(null, { closeDrawer: false });
    resetExecution();

    const connectorAvailable = onlineEnvironmentIdsRef.current.includes(nextEnvironmentId);
    if (socketAuthenticatedRef.current && connectorAvailable) {
      setStatusText(t('正在建立安全通道…', 'Establishing secure channel…'));
      beginSecureChannel(nextEnvironmentId);
    } else {
      setStatusText(environmentOfflineLabel(nextEnvironmentId, environmentLabelsRef.current));
    }
  }, [beginSecureChannel, cancelFileDownload, closeNewSessionDialog, resetExecution, selectSession, setPendingAttachment]);

  useEffect(() => {
    if (!authenticated || !hasEnvironmentInventory) return;
    const next = fallbackDirectEnvironment(workspacePage, environmentId, environmentIds, onlineEnvironmentIds);
    if (next) selectEnvironment(next);
  }, [authenticated, hasEnvironmentInventory, workspacePage, environmentIds, environmentId, onlineEnvironmentIds, selectEnvironment]);
  const renameEnvironment = useCallback(async (deviceId: string, label: string) => {
    await relayRequestsRef.current!.request('device.rename', { deviceId, label }, { timeoutMs: 15000 });
  }, []);

  const beginNewSession = useCallback(() => {
    setNewSessionPermissionOverride(null);
    if (!newSessionCwd.trim() && connectorStatus?.allowedRoots?.[0]) {
      setNewSessionCwd(connectorStatus.allowedRoots[0]);
    }
    setNewSessionPrompt('');
    setNewSessionAttachment(null);
    setNewSessionError('');
    setSearchOpen(false);
    setSessionSearch('');
    setDrawerOpen(false);
    setNewSessionDialogOpen(true);
  }, [connectorStatus?.allowedRoots, newSessionCwd]);
  const closeDrawer = useCallback(() => setDrawerOpen(false), []);
  const openDirect = (id: string) => { direct.select(id); closeDrawer(); };

  const archiveSession = useCallback(async () => {
    const target = archiveTarget;
    if (!target || environmentIdRef.current !== target.environment) throw new Error('session_archive_environment_changed');
    const result = await request<{ threadId: string; archived: boolean }>('session.archive', {
      threadId: target.id, confirm: true, cancelPendingApproval: target.cancelPendingApproval === true,
    });
    if (result.threadId !== target.id || result.archived !== true) throw new Error('session_delivery_mismatch');
    if (loadEnvironmentValue(LAST_THREAD_KEY, target.environment) === target.id) {
      storeEnvironmentValue(LAST_THREAD_KEY, target.environment, '');
    }
    if (environmentIdRef.current !== target.environment) return;
    setLastArchived(target); setRestoreError('');
    // Ignore a list read started before the archive completed; the next poll is authoritative.
    sessionRefreshInFlightRef.current = null;
    setSessions((current) => current.filter((session) => session.id !== target.id));
    updateSessionAttention((current) => { const next = { ...current }; delete next[target.id]; return next; });
    if (threadIdRef.current === target.id) {
      setPrompt(''); setPendingAttachment(null); setRenameDialogOpen(false);
      selectSession(null);
    }
  }, [archiveTarget, request, selectSession, setPrompt, updateSessionAttention]);

  const restoreArchivedSession = useCallback(async () => {
    const target = lastArchived;
    if (!target || restoringSession || environmentIdRef.current !== target.environment) return;
    setRestoringSession(true); setRestoreError('');
    try {
      const result = await request<{ threadId: string; archived: boolean }>('session.restore', { threadId: target.id });
      if (result.threadId !== target.id || result.archived !== false) throw new Error('session_delivery_mismatch');
      if (environmentIdRef.current !== target.environment) return;
      setLastArchived(null);
      selectSession({ id: target.id, title: target.title });
      void refreshSessions();
    } catch (error) {
      if (environmentIdRef.current === target.environment) setRestoreError(friendlyError(error));
    } finally { setRestoringSession(false); }
  }, [lastArchived, restoringSession, request, selectSession, refreshSessions]);

  const renameSession = useCallback(async (name: string) => {
    const targetThreadId = threadIdRef.current;
    const requestVersion = selectedRequestRef.current;
    if (!targetThreadId) throw new Error('thread_id_required');
    const renamed = await request<{ threadId: string; title: string }>('session.rename', {
      threadId: targetThreadId,
      name,
    });
    if (!isCurrentSessionRequest(
      targetThreadId, threadIdRef.current, requestVersion, selectedRequestRef.current,
    )) return;
    setSessions((current) => current.map((session) => session.id === targetThreadId
      ? { ...session, title: renamed.title }
      : session));
  }, [request]);

  const beginDeleteSession = useCallback((session: Session) => {
    setDeleteTarget({ session, environmentId: environmentIdRef.current });
  }, []);

  const deleteSession = useCallback(async () => {
    const target = deleteTarget;
    if (!target || target.environmentId !== environmentIdRef.current) return;
    const id = target.session.id;
    const result = await request<{ threadId: string; deleted: boolean }>('session.delete', { threadId: id, confirm: true });
    if (result.threadId !== id || !result.deleted) throw new Error('session_delivery_mismatch');
    const deleted = deletedSessionsRef.current.get(target.environmentId) || new Set<string>();
    deleted.add(id);
    deletedSessionsRef.current.set(target.environmentId, deleted);
    if (loadEnvironmentValue(LAST_THREAD_KEY, target.environmentId) === id) {
      storeEnvironmentValue(LAST_THREAD_KEY, target.environmentId, '');
    }
    if (environmentIdRef.current !== target.environmentId) return;
    setSessions(current => current.filter(session => session.id !== id));
    updateSessionAttention(current => {
      const next = { ...current };
      delete next[id];
      return next;
    });
    if (threadIdRef.current === id) {
      setPrompt('');
      setPendingAttachment(null);
      setRenameDialogOpen(false);
      selectSession(null);
    }
    setDeleteTarget(current => current === target ? null : current);
  }, [deleteTarget, request, selectSession, setPrompt, updateSessionAttention]);

  useEffect(() => {
    if (!authenticated || !online || !connectionEpoch || creatingNewSession || threadId || threadIdRef.current) return;
    const previousThreadId = loadEnvironmentValue(LAST_THREAD_KEY, environmentIdRef.current);
    if (!previousThreadId) return;
    selectSession({ id: previousThreadId, title: '' }, { closeDrawer: false, restoring: true });
  }, [authenticated, connectionEpoch, creatingNewSession, online, selectSession, threadId]);

  useEffect(() => {
    // The restore effect above can select synchronously before React commits
    // threadId. Do not overwrite that selection with the first list entry.
    if (!authenticated || creatingNewSession || threadId || threadIdRef.current || !sessions.length) return;
    const previousThreadId = loadEnvironmentValue(LAST_THREAD_KEY, environmentIdRef.current);
    if (!previousThreadId) selectSession(sessions[0], { closeDrawer: false });
  }, [authenticated, creatingNewSession, selectSession, sessions, threadId]);

  useEffect(() => {
    if (initialBootstrapPending && initialBootstrapReady(
      authenticated,
      sessionsInitialized,
      sessions.length,
      threadId,
      initialHistoryLoaded,
    )) finishInitialBootstrap();
  }, [
    authenticated, finishInitialBootstrap, initialBootstrapPending, initialHistoryLoaded,
    sessions.length, sessionsInitialized, threadId,
  ]);

  useEffect(() => {
    if (!authenticated || !initialBootstrapPending) return undefined;
    const timer = setTimeout(finishInitialBootstrap, INITIAL_BOOTSTRAP_TIMEOUT_MS);
    return () => clearTimeout(timer);
  }, [authenticated, finishInitialBootstrap, initialBootstrapPending]);

  const loadOlder = useCallback(() => {
    if (!threadId || !nextCursor || olderHistoryLoadingRef.current !== null) return;
    const version = selectedRequestRef.current;
    olderHistoryLoadingRef.current = version;
    if (messageListRef.current) viewport.pause(messageListRef.current);
    void loadHistory(threadId, nextCursor, version)
      .finally(() => { if (olderHistoryLoadingRef.current === version) olderHistoryLoadingRef.current = null; });
  }, [loadHistory, nextCursor, threadId]);

  const handleMessageScroll = useCallback(() => {
    const element = messageListRef.current;
    if (!element) return;
    if (!viewport.onScroll(element)) return;
    const browsingOlder = element.scrollHeight - element.scrollTop - element.clientHeight > 2;
    if (browsingOlder) setOlderHistoryAutoLoadEnabled(true);
    if (browsingOlder && shouldLoadOlderHistory(
      element, nextCursor, initialHistoryLoaded, historyLoading,
    )) loadOlder();
  }, [historyLoading, initialHistoryLoaded, loadOlder, nextCursor]);

  const chooseAttachment = useCallback((file?: File) => {
    const selectionVersion = selectedRequestRef.current;
    return prepareMessageAttachment(file, reportTimelineError,
      () => selectionVersion === selectedRequestRef.current);
  }, [prepareMessageAttachment, reportTimelineError]);

  const chooseNewSessionAttachment = useCallback(async (file?: File) => {
    setNewSessionError('');
    const environment = environmentIdRef.current;
    await prepareNewSessionAttachment(file, error => setNewSessionError(friendlyError(error)),
      () => environment === environmentIdRef.current);
  }, [prepareNewSessionAttachment]);

  const submitNewSession = useCallback(() => {
    if (!online || uploading) return;
    if (newSessionPermissionMode === 'full' && !connectorStatus?.capabilities.fullAccess) {
      setNewSessionError(t('此执行节点未开放完全访问权限，请选择其他权限。', 'Full access is disabled on this connector. Choose another permission mode.'));
      return;
    }
    const projectCwd = newSessionCwd.trim();
    const text = newSessionPrompt.trim();
    if (!projectCwd) {
      setNewSessionError(t('请选择或填写项目目录。', 'Choose or enter a project directory.'));
      return;
    }
    if (!text && !newSessionAttachment) {
      setNewSessionError(t('请输入第一条消息或添加附件。', 'Enter the first message or add an attachment.'));
      return;
    }
    const transferredAttachment = newSessionAttachment ? {
      kind: newSessionAttachment.kind,
      file: newSessionAttachment.file,
      transferPreview: newSessionAttachment.transferPreview,
      previewUrl: newSessionAttachment.kind === 'image' ? URL.createObjectURL(newSessionAttachment.file) : '',
    } : null;
    if (newSessionPermissionOverride !== null) {
      storeEnvironmentValue(preferenceKey, environmentIdRef.current, newSessionPermissionMode);
    }
    selectSession(null);
    setCreatingNewSession(true);
    setPrompt(text, null);
    setPendingAttachment(transferredAttachment);
    setNewSessionPrompt('');
    setNewSessionError('');
    closeNewSessionDialog();
    newSessionAutoSendRef.current = true;
  }, [closeNewSessionDialog, newSessionCwd, newSessionAttachment, newSessionPrompt, newSessionPermissionMode, newSessionPermissionOverride, preferenceKey, online, uploading, connectorStatus?.capabilities.fullAccess, selectSession, setNewSessionAttachment, setPendingAttachment, setPrompt]);

  const outboxAccount = teamAuth?.account?.id || '';
  const sendPlane = useSendPlane(JSON.stringify([outboxAccount, environmentId, selectedRequestRef.current]));
  const launchPlane = sendPlane.launch;
  const composerFlight = useRef<{ id: string; motion: ReturnType<typeof launchPlane> } | null>(null);
  const [bubbleArrival, setBubbleArrival] = useState<TimelineBubbleArrival | null>(null);
  useEffect(() => {
    const receipt = visibleDelivery(messageDelivery, environmentId, threadId, selectedRequestRef.current);
    if (receipt?.status === 'confirmed' && composerFlight.current?.id === receipt.id) {
      composerFlight.current.motion.confirm();
    }
  }, [messageDelivery, environmentId, threadId]);
  const scopedOutgoing = useMemo(() => outgoing.filter(row => row.account === outboxAccount && row.environment === environmentId),
    [outgoing, environmentId, outboxAccount]);
  const visibleOutgoing = useMemo(() => scopedOutgoing.filter(row => (row.shownThreadId ?? row.threadId) === threadId),
    [scopedOutgoing, threadId]);
  const displayTimeline = useMemo(() => withOutgoingRows(visibleReplyItems(timeline, itemsView), visibleOutgoing), [timeline, itemsView, visibleOutgoing]);
  const receiptNotes = useMemo(() => visibleOutgoing.filter(row => !activeSubmissions.current.has(row.id)
    || displayTimeline.some(item => item.pendingSubmissionId === row.id)), [visibleOutgoing, displayTimeline]);
  useEffect(() => {
    if (!online || !authenticated || !connectorStatus) return;
    const checking = scopedOutgoing.filter(row => row.state === 'checking' && !activeSubmissions.current.has(row.id));
    if (!checking.length) return;
    let cancelled = false;
    let timer: ReturnType<typeof setTimeout>;
    async function reconcile() {
      let pending = false;
      for (const row of checking) {
        if (cancelled) return;
        if (!row.generation || row.generation !== connectorStatus?.capabilities.turnReceiptGeneration) {
          updateOutgoing(row.id, { ...row, state: 'unknown' });
          continue;
        }
        try {
          const receipt = await request<{ state: string; result?: TurnStartResult }>('turn.delivery.status', {
            submissionId: row.id, receiptGeneration: row.generation, threadId: row.threadId,
            ...(row.verifyOnly ? { verifyOnly: true } : {}),
          }, { timeoutMs: 5_000 });
          if (cancelled || environmentIdRef.current !== row.environment || (teamAuthRef.current?.account?.id || '') !== row.account) return;
          if (receipt.state === 'confirmed' && receipt.result?.threadId
              && (!row.threadId || receipt.result.threadId === row.threadId)) {
            const id = receipt.result.threadId;
            updateOutgoing(row.id, null);
            if (threadIdRef.current === id || (!threadIdRef.current && !row.threadId)) {
              if (!threadIdRef.current) {
                adoptNewThreadDraft(id);
                threadIdRef.current = id;
                setThreadId(id);
                storeEnvironmentValue(LAST_THREAD_KEY, row.environment, id);
                setCreatingNewSession(false);
              }
              setMessageDelivery({ id: row.id, environmentId: row.environment, threadId: id,
                selectionVersion: selectedRequestRef.current, status: 'confirmed' });
              setTimeline(current => acknowledgeOptimisticUser(current, row.itemId, Date.now()));
              void loadHistory(id, null, selectedRequestRef.current);
            }
            void refreshSessions();
          } else if (receipt.state === 'pending') pending = true;
          else updateOutgoing(row.id, { ...row, state: receipt.state === 'rejected' ? 'rejected' : 'unknown' });
        } catch (error) {
          if (cancelled) return;
          const code = error instanceof Error ? error.message : '';
          if (['turn_receipt_store_changed', 'turn_receipts_unavailable', 'unsupported_action',
            'turn_delivery_target_mismatch', 'turn_delivery_invalid'].includes(code)) {
            updateOutgoing(row.id, { ...row, generation: undefined, state: 'unknown' });
          } else pending = true;
        }
      }
      if (pending && !cancelled) timer = setTimeout(() => void reconcile(), 3_000);
    }
    void reconcile();
    return () => { cancelled = true; clearTimeout(timer); };
  }, [authenticated, online, connectorStatus, scopedOutgoing, request, loadHistory, refreshSessions, updateOutgoing, adoptNewThreadDraft]);

  const sendTurn = useCallback(async (questionReplies?: QuestionReply[], retry?: OutgoingTurn) => {
    if (!online || missingHistory) return;
    // A question response is independent of the message/attachment draft.
    if (questionReplies && (!threadId || threadId !== threadIdRef.current)) return;
    if (retry && (retry.state !== 'rejected' || retry.environment !== environmentIdRef.current
      || retry.account !== outboxAccount || (retry.shownThreadId ?? retry.threadId) !== threadIdRef.current)) return;
    const text = retry ? retry.prompt : questionReplies ? buildQuestionReply(questionReplies) : prompt.trim();
    const attachment = retry || questionReplies ? null : pendingAttachment;
    const hasAttachment = !!attachment || retry?.hasAttachment === true;
    const targetThreadId = threadIdRef.current;
    const legacyAppServerForTarget = targetThreadId === threadId && legacyAppServerAvailable;
    const executionRoute = activeSession && activeSession.id === targetThreadId ? activeSession.executionRoute : undefined;
    const sendKey = JSON.stringify([environmentIdRef.current, targetThreadId || NEW_TURN_KEY]);
    const selectionVersion = selectedRequestRef.current;
    const steering = steerSupported && canSteerOwnedTurn(
      running, executionState, ownedTurnThreadId, targetThreadId,
    );
    const allowDesktopTextFallback = desktopTextFallbackAvailable && targetThreadId === threadId
      && !steering && !questionReplies && !hasAttachment;
    const directDesktopDelivery = executionRoute !== 'appServer' && (!legacyAppServerForTarget || allowDesktopTextFallback) && canSendToActiveDesktopTurn(
      running, executionState, ownedTurnThreadId, targetThreadId,
    );
    if (
      (!text && !hasAttachment)
      || uploading
      || sendingRef.current.has(sendKey)
      || (running && !steering)
      || (targetThreadId === threadId && legacyAppServerBusy && !allowDesktopTextFallback)
      || (steering && hasAttachment)
    ) return;
    const isExistingSession = Boolean(targetThreadId);
    const preference = !isExistingSession && connectorStatus ? loadEnvironmentValue(preferenceKey, environmentIdRef.current) : null;
    const selectedPermissionMode = isExistingSession
      ? permissionConfig?.mode
      : preference === null ? undefined : resolveNewSessionPermission(preference, connectorStatus?.capabilities);
    const projectCwd = retry?.projectCwd ?? newSessionCwd.trim();
    if (!isExistingSession && !projectCwd) {
      addTimeline('error', t('请先填写新会话的项目目录。', 'Enter a project directory for the new session.'));
      return;
    }
    if (!isExistingSession) {
      storeEnvironmentValue(NEW_SESSION_CWD_KEY, environmentIdRef.current, projectCwd);
    }
    sendingRef.current.add(sendKey);
    executionVersionRef.current += 1;
    const delivery: MessageDelivery = {
      id: makeId(), environmentId: environmentIdRef.current, selectionVersion, threadId: targetThreadId, status: 'sending',
    };
    if (!questionReplies && !retry) {
      composerFlight.current = { id: delivery.id, motion: launchPlane(text) };
      setBubbleArrival(null);
    }
    setMessageDelivery(delivery);
    let turnText = retry?.turnText ?? text;
    let visibleText = retry?.visible ?? (questionReplies ? questionReplyText(questionReplies) : text);
    let timelineAttachment: ImageAttachment | undefined = retry?.attachment;
    let nativeImage: { path: string } | undefined = retry?.image;
    let outgoingRow: OutgoingTurn | undefined;
    let uploadedPreviewUrl = '';
    let optimisticItemId = '';
    let composerCleared = false;
    if (attachment) {
      setUploading(true);
      setUploadProgress({ phase: 'preparing', percent: 0 });
    }
    try {
      if (attachment?.kind === 'file') {
        const uploaded = await uploadFile(attachment.file, request, setUploadProgress, () => isCurrentSessionRequest(
          targetThreadId, threadIdRef.current, selectionVersion, selectedRequestRef.current,
        ));
        const message = buildFileMessage(text, uploaded);
        turnText = message.turnText;
        visibleText = message.visibleText;
      } else if (attachment) {
        const encoded = await fileToBase64(attachment.file);
        const previewEncoded = attachment.transferPreview ? await fileToBase64(attachment.transferPreview) : '';
        if (!isCurrentSessionRequest(
          targetThreadId, threadIdRef.current, selectionVersion, selectedRequestRef.current,
        )) {
          setUploading(false);
          return;
        }
        setUploadProgress({ phase: 'sending', percent: 0 });
        const uploaded = await request<UploadedImage>('attachment.upload', {
          name: attachment.file.name,
          mimeType: attachment.file.type,
          size: attachment.file.size,
          data: encoded,
          preview: attachment.transferPreview ? {
            mimeType: attachment.transferPreview.type,
            size: attachment.transferPreview.size,
            data: previewEncoded,
          } : undefined,
        }, { onUploadProgress: ({ sentBytes, totalBytes }) => {
          if (!isCurrentSessionRequest(targetThreadId, threadIdRef.current, selectionVersion, selectedRequestRef.current)) return;
          const percent = Math.min(100, Math.floor(sentBytes / totalBytes * 100));
          setUploadProgress({ phase: sentBytes === totalBytes ? 'confirming' : 'sending', percent });
        } });
        const imageMessage = buildImageMessage(text, uploaded);
        turnText = imageMessage.turnText;
        visibleText = imageMessage.visibleText;
        if ((isExistingSession && executionRoute !== 'appServer' && !legacyAppServerForTarget
          && !steering && connectorStatus?.capabilities.desktopNativeImages)
          || (!steering && connectorStatus?.capabilities.nativeImages)) {
          nativeImage = { path: uploaded.path };
          turnText = text || t('请查看这张图片。', 'Please inspect this image.');
          visibleText = turnText;
        }
        timelineAttachment = { path: uploaded.path, name: uploaded.name };
        uploadedPreviewUrl = attachment.transferPreview
          ? `data:${attachment.transferPreview.type};base64,${previewEncoded}`
          : `data:${uploaded.mimeType};base64,${encoded}`;
      }
      if (!isCurrentSessionRequest(
        targetThreadId, threadIdRef.current, selectionVersion, selectedRequestRef.current,
      )) {
        setUploading(false);
        return;
      }
      if (attachment && timelineAttachment) {
        if (targetThreadId) rememberAttachment(targetThreadId, visibleText, timelineAttachment);
        rememberImage(timelineAttachment.path, uploadedPreviewUrl);
      }
      setUploading(false);
      if (!questionReplies && !retry) {
        setPrompt('');
        setPendingAttachment(null);
        composerCleared = true;
      }
      optimisticItemId = addTimeline('user', visibleText, true, true, timelineAttachment);
      const flight = composerFlight.current;
      if (flight?.id === delivery.id) {
        setBubbleArrival({ itemId: optimisticItemId, onMount: node => { if (node) flight.motion.arrive(node); } });
      }
      if (questionReplies) setTimeline((current) => current.map((item) => item.id === optimisticItemId
        ? { ...item, questionReplies } : item));
      streamItemRef.current = null;
      if (!steering) activeTurnIdRef.current = '';
      if (!steering) {
        // Desktop delivery must never temporarily claim app-server ownership:
        // stop is enabled only after native state identifies the actual turn.
        const owned = ownsPendingSubmission(isExistingSession, connectorStatus?.mode, executionRoute);
        runningRef.current = owned;
        ownedTurnThreadIdRef.current = owned ? targetThreadId || NEW_TURN_KEY : null;
        updateExecution({
          running: owned,
          ownedTurnThreadId: ownedTurnThreadIdRef.current,
          state: 'running',
          activity: 'starting',
          startedAt: Date.now(),
          progress: {},
        });
      }
      const action = steering ? 'turn.steer' : 'turn.start';
      const generation = connectorStatus?.capabilities.turnReceiptGeneration;
      outgoingRow = { id: delivery.id, itemId: optimisticItemId, account: outboxAccount,
        environment: delivery.environmentId, threadId: targetThreadId, generation, state: 'checking', submittedAt: Date.now(),
        projectCwd, prompt: text, visible: visibleText, turnText, image: nativeImage, hasAttachment,
        attachment: timelineAttachment, questions: questionReplies };
      activeSubmissions.current.add(delivery.id);
      updateOutgoing(delivery.id, outgoingRow);
      if (retry) {
        updateOutgoing(retry.id, null);
        setTimeline(current => current.filter(item => item.id !== retry.itemId || !item.transient));
      }
      const data = await request<TurnStartResult>(action, {
        ...(generation ? { submissionId: delivery.id, receiptGeneration: generation } : {}),
        text: turnText,
        ...(nativeImage ? { image: nativeImage } : {}),
        threadId: targetThreadId,
        ...(allowDesktopTextFallback ? { allowDesktopTextFallback: true } : {}),
        ...(steering ? {} : {
          cwd: isExistingSession ? '' : projectCwd,
          ...(selectedPermissionMode && selectedPermissionMode !== 'custom' && !legacyAppServerForTarget
            ? { permissionMode: selectedPermissionMode } : {}),
          ...(directDesktopDelivery ? { preferDesktop: true } : {}),
        }),
      }, { requestId: delivery.id, reconcileOnDisconnect: true, onRequestId: requestId => {
        if (!isExistingSession) pendingNewRequestRef.current = requestId;
      }, onAcknowledged: () => {
        const row = outgoingRef.current.find(item => item.id === delivery.id);
        if (row) updateOutgoing(row.id, { ...row, acknowledged: true });
      } });
      const sentAt = Date.now();
      const receipt = confirmedDelivery(delivery, data.threadId);
      updateOutgoing(delivery.id, null);
      if (environmentIdRef.current !== delivery.environmentId) return;
      if (optimisticItemId) {
        setTimeline((current) => acknowledgeOptimisticUser(current, optimisticItemId, sentAt));
      }
      const selectionStillCurrent = isCurrentSessionRequest(
        targetThreadId, threadIdRef.current, selectionVersion, selectedRequestRef.current,
      ) || Boolean(visibleDelivery(receipt, environmentIdRef.current, threadIdRef.current, selectedRequestRef.current));
      if (selectionStillCurrent) setMessageDelivery(receipt);
      if (data.threadId) {
        if (!isExistingSession) {
          const createdSession = {
            id: data.threadId,
            title: visibleText.split(/\r?\n/, 1)[0]?.slice(0, 80) || t('新会话', 'New session'),
            cwd: projectCwd,
            updatedAt: Date.now(),
            status: 'inProgress',
            ...(data.executionRoute === 'appServer' ? { executionRoute: data.executionRoute } : {}),
          } satisfies Session;
          setSessions((current) => [
            createdSession,
            ...current.filter((session) => session.id !== data.threadId),
          ]);
          if (selectionStillCurrent) {
            ownedTurnThreadIdRef.current = data.delivery === 'desktop' ? null : data.threadId;
            updateExecution({ ownedTurnThreadId: ownedTurnThreadIdRef.current });
            if (!threadIdRef.current) adoptNewThreadDraft(data.threadId);
            setThreadId(data.threadId);
            threadIdRef.current = data.threadId;
            storeEnvironmentValue(LAST_THREAD_KEY, environmentIdRef.current, data.threadId);
            setCreatingNewSession(false);
          } else {
            updateSessionAttention((current) => ({ ...current, [data.threadId]: 'running' }));
          }
        } else if (selectionStillCurrent) {
          ownedTurnThreadIdRef.current = data.delivery === 'desktop' ? null : data.threadId;
          updateExecution({ ownedTurnThreadId: ownedTurnThreadIdRef.current });
        }
        if (isExistingSession && executionRoute !== 'appServer' && data.executionRoute === 'appServer') {
          setSessions((current) => current.map((session) => session.id === data.threadId
            ? { ...session, executionRoute: 'appServer' } : session));
          // An older list response may not know this session has changed routes.
          sessionRefreshInFlightRef.current = null;
          void refreshSessions();
        }
        if (timelineAttachment) rememberAttachment(data.threadId, visibleText, timelineAttachment);
      }
      if (data.delivery === 'desktop') {
        if (!selectionStillCurrent) {
          if (targetThreadId) {
            updateSessionAttention((current) => ({ ...current, [targetThreadId]: 'running' }));
          }
          void refreshSessions();
          return;
        }
        runningRef.current = false;
        ownedTurnThreadIdRef.current = null;
        updateExecution({ running: false, ownedTurnThreadId: null });
        awaitingDesktopTurnRef.current = {
          text: visibleText,
          previousActivityId: latestActivityIdRef.current,
          activityId: '',
          seen: false,
        };
        setExecutionState('running');
        setFollowState('following');
      }
      return true;
    } catch (error) {
      const errorCode = error instanceof Error ? error.message : '';
      const rejectedBeforeSend = definitelyNotSubmitted(errorCode) || (error as { notDispatched?: boolean })?.notDispatched === true;
      if ((!outgoingRow || rejectedBeforeSend) && composerFlight.current?.id === delivery.id) {
        composerFlight.current.motion.fail();
        composerFlight.current = null;
        setBubbleArrival(null);
      }
      if (outgoingRow) {
        const saved = outgoingRef.current.find(item => item.id === delivery.id) || outgoingRow;
        updateOutgoing(delivery.id, { ...saved, state: rejectedBeforeSend ? 'rejected' : saved.generation ? 'checking' : 'unknown' });
      }
      setMessageDelivery((current) => current?.id !== delivery.id ? current
        : outgoingRow || rejectedBeforeSend ? null : { ...current, status: 'unconfirmed' });
      setUploading(false);
      const selectionStillCurrent = isCurrentSessionRequest(
        targetThreadId, threadIdRef.current, selectionVersion, selectedRequestRef.current,
      );
      if (!selectionStillCurrent) {
        void refreshSessions();
        return;
      }
      if (!steering) {
        runningRef.current = false;
        ownedTurnThreadIdRef.current = null;
        resetExecution();
      }
      if (optimisticItemId && !outgoingRow) {
        setTimeline((current) => current.filter((item) => item.id !== optimisticItemId));
      }
      if (composerCleared && !outgoingRow) {
        setPrompt((current) => current.trim() ? current : text);
        if (attachment) setPendingAttachment((current) => current || {
          kind: attachment.kind,
          file: attachment.file,
          transferPreview: attachment.transferPreview,
          previewUrl: attachment.kind === 'image' ? URL.createObjectURL(attachment.file) : '',
        });
      }
      if (error instanceof Error && error.message === 'turn_cancelled') {
        return;
      }
      if (!outgoingRow || rejectedBeforeSend) reportTimelineError(error);
    } finally {
      activeSubmissions.current.delete(delivery.id);
      sendingRef.current.delete(sendKey);
      if (attachment) setUploadProgress(null);
    }
  }, [
    activeSession, addTimeline, connectorStatus, desktopTextFallbackAvailable, executionState, legacyAppServerAvailable, legacyAppServerBusy,
    outboxAccount, outgoingRef, updateOutgoing, online, launchPlane,
    newSessionCwd, ownedTurnThreadId,
    missingHistory, pendingAttachment, permissionConfig, preferenceKey, prompt, setPrompt, adoptNewThreadDraft, threadId,
    loadHistory, refreshSessions, rememberAttachment, rememberImage, reportTimelineError, request, resetExecution, running,
    updateExecution, updateSessionAttention, uploading,
  ]);

  const retryOutgoing = useCallback((row: OutgoingTurn) => { void sendTurn(row.questions, row); }, [sendTurn]);
  const recheckGeneration = online ? connectorStatus?.capabilities.turnReceiptGeneration : undefined;
  const recheckOutgoing = useCallback((row: OutgoingTurn) => {
    const saved = outgoingRef.current.find(item => item.id === row.id);
    if (saved && saved.account === outboxAccount && saved.environment === environmentIdRef.current
      && canRecheckReceipt(saved, recheckGeneration)) {
      updateOutgoing(saved.id, { ...saved, state: 'checking', verifyOnly: true });
    }
  }, [outgoingRef, updateOutgoing, outboxAccount, recheckGeneration]);
  const dismissOutgoing = useCallback((row: OutgoingTurn) => {
    updateOutgoing(row.id, null);
    setTimeline(current => current.filter(item => item.id !== row.itemId || !item.transient));
  }, [updateOutgoing]);

  const openMessageEditor = useCallback((item: TimelineItem) => {
    const id = threadIdRef.current;
    if (id && item.historyTurnId) setEditTarget({ item, threadId: id, environment: environmentIdRef.current,
      selection: selectedRequestRef.current });
  }, []);
  const closeMessageEditor = useCallback(() => setEditTarget(null), []);
  const prepareMessageEdit = useCallback(async () => {
    if (!editTarget) throw new Error('message_edit_unavailable');
    return request<MessageEditPlan>('turn.edit.prepare', { threadId: editTarget.threadId, turnId: editTarget.item.historyTurnId });
  }, [editTarget, request]);
  const submitMessageEdit = useCallback(async (plan: MessageEditPlan, text: string) => {
    const target = editTarget;
    const current = () => Boolean(target && environmentIdRef.current === target.environment
      && threadIdRef.current === target.threadId && selectedRequestRef.current === target.selection);
    if (!target || !current()) throw new Error('message_edit_changed');
    const key = JSON.stringify([target.environment, target.threadId]);
    if (sendingRef.current.has(key)) throw new Error('message_edit_busy');
    sendingRef.current.add(key);
    setEditingMessage(true);
    executionVersionRef.current += 1;
    try {
      await request('turn.edit', { threadId: target.threadId, turnId: plan.turnId, token: plan.token, text, confirm: true });
      if (current()) setEditTarget(null);
    } finally {
      sendingRef.current.delete(key);
      if (current()) {
        streamItemRef.current = null;
        setTimeline([]);
        await loadHistory(target.threadId, null, target.selection);
        void refreshSessions();
      }
      setEditingMessage(false);
    }
  }, [editTarget, request, loadHistory, refreshSessions]);

  const answerQuestions = useCallback(async (replies: QuestionReply[]) => (
    Boolean(await sendTurn(replies))
  ), [sendTurn]);

  useEffect(() => {
    if (!creatingNewSession || !newSessionAutoSendRef.current || running || uploading) return;
    newSessionAutoSendRef.current = false;
    void sendTurn();
  }, [creatingNewSession, pendingAttachment, prompt, running, sendTurn, uploading]);

  const stopTurn = useCallback(async () => {
    executionVersionRef.current += 1;
    const selectionVersion = selectedRequestRef.current;
    const targetThreadId = ownedTurnThreadIdRef.current || threadIdRef.current;
    setStopping(true);
    try {
      const native = !ownedTurnThreadIdRef.current && desktopState?.threadId === targetThreadId ? desktopState : null;
      if (!ownedTurnThreadIdRef.current && !native?.canStop) throw new Error('desktop_turn_changed');
      const result = await request<{ stopped: boolean }>('turn.stop', targetThreadId ? { threadId: targetThreadId,
        ...(native ? { source: 'desktop', expectedTurnId: native.turnId } : {}) } : {});
      if (!result.stopped) throw new Error('desktop_turn_changed');
    } catch (error) {
      if (selectionVersion === selectedRequestRef.current) reportTimelineError(error);
      setStopping(false);
      return;
    }
    setStopping(false);
    executionVersionRef.current += 1;
    if (selectionVersion !== selectedRequestRef.current) return;
    runningRef.current = false;
    ownedTurnThreadIdRef.current = null;
    awaitingDesktopTurnRef.current = null;
    setApproval(null);
    setRunDetailsOpen(false);
    resetExecution();
  }, [desktopState, reportTimelineError, request, resetExecution]);

  useEffect(() => {
    setNativeState(null);
  }, [online, environmentId, threadId]);

  useEffect(() => {
    if (!desktopState || ownedTurnThreadIdRef.current) return;
    if (desktopState.status === 'unknown') {
      setApproval(current => current?.source === 'desktop' ? { ...current, actionable: false } : current);
      return;
    }
    const pending = desktopState.approvals?.[0];
    if (pending) setApproval(pending);
    else if (desktopState.waitingOnApproval) setApproval({ approvalId: '', threadId: desktopState.threadId,
      kind: 'desktop', source: 'desktop', actionable: false });
    else if (approvalRef.current?.source === 'desktop') setApproval(null);
    const state = desktopState.waitingOnApproval ? 'waiting' : desktopState.status === 'active' ? 'running'
      : desktopState.status === 'idle' ? 'completed' : null;
    if (state) updateExecution({ running: false, ownedTurnThreadId: null, state });
  }, [desktopState, updateExecution]);

  const answerApproval = useCallback(async (approved: boolean) => {
    if (!approval || approval.actionable === false) return;
    const current = approval;
    const overlay = sessionStatusesRef.current;
    const selectionVersion = selectedRequestRef.current;
    setApproval(null);
    try {
      await request('approval.respond', {
        approvalId: current.approvalId,
        threadId: current.threadId,
        approved,
      });
      if (overlay === sessionStatusesRef.current) updateSidebarApproval('approval.resolved', current);
    } catch (error) {
      if (selectionVersion === selectedRequestRef.current) {
        setApproval(current);
        reportTimelineError(error);
      }
    }
  }, [approval, reportTimelineError, request, updateSidebarApproval]);

  useEffect(() => {
    setApprovalStatusError('');
    if (!authenticated || !online || !threadId) {
      setApproval(null);
      return;
    }
    const targetEnvironment = environmentIdRef.current;
    const isCurrent = () => threadIdRef.current === threadId && environmentIdRef.current === targetEnvironment;
    let snapshotVersion = executionVersionRef.current;
    const poller = createApprovalPoller({
      read: () => { snapshotVersion = executionVersionRef.current; return request<PendingApprovals>('approval.pending', { threadId }); },
      onError: () => { if (isCurrent()) setApprovalStatusError(t('状态查询失败，正在自动重试。', 'Status check failed; retrying automatically.')); },
      apply: (result) => {
        if (!isCurrent() || snapshotVersion !== executionVersionRef.current
          || sendingRef.current.has(JSON.stringify([environmentIdRef.current, threadId]))) return;
        if (result.desktopStatusUnavailable) {
          setNativeState(null);
          setApprovalStatusError(t('暂时无法确认电脑端状态，正在重试。', 'Desktop status is temporarily unavailable; retrying.'));
          return;
        }
        setApprovalStatusError('');
        if (result.desktopState?.threadId) setNativeState({ environmentId: targetEnvironment, value: result.desktopState as NativeDesktopState });
        const previous = approvalRef.current;
        const pending = result.approvals?.[0] || result.externalApproval || null;
        if (pending || result.desktopState?.status !== 'unknown') {
          updateSidebarApproval(pending ? 'approval.requested' : 'approval.resolved', { threadId });
        }
        if (pending) {
          setApproval(pending);
          const webOwned = pending.actionable !== false && pending.source !== 'desktop';
          runningRef.current = webOwned;
          ownedTurnThreadIdRef.current = webOwned ? (pending.threadId || threadId) : null;
          updateExecution((current) => ({
            running: webOwned,
            ownedTurnThreadId: ownedTurnThreadIdRef.current,
            state: 'waiting', activity: 'waiting', startedAt: current.startedAt || Date.now(),
          }));
          if (!previous && viewport.following) viewport.forceBottom = true;
        } else if (result.activeTurn !== undefined && (result.activeTurn !== null || ownedTurnThreadIdRef.current === threadId)) {
          setApproval(null);
          const restored = restoreOwnedTurn(result.activeTurn, threadId,
            ownedTurnThreadIdRef.current, snapshotVersion, executionVersionRef.current);
          if (restored) {
            runningRef.current = restored.running!;
            ownedTurnThreadIdRef.current = restored.ownedTurnThreadId!;
            activeTurnIdRef.current = result.activeTurn?.turnId || '';
            updateExecution(restored);
          }
        } else if (previous?.actionable === false || previous?.source === 'desktop') {
          const state = resolvedDesktopExecution(result);
          if (!state) return;
          setApproval(null);
          runningRef.current = false;
          ownedTurnThreadIdRef.current = null;
          updateExecution({ running: false, ownedTurnThreadId: null,
            state, activity: 'working' });
        }
      },
    });
    approvalPollRef.current = poller;
    void poller.refresh();
    return () => {
      poller.stop();
      if (approvalPollRef.current === poller) approvalPollRef.current = null;
    };
  }, [authenticated, connectionEpoch, environmentId, isManagedSession, online, request, threadId, updateExecution, updateSidebarApproval]);

  const refreshApprovalStatus = useCallback(async () => {
    setRefreshingApproval(true);
    try { await approvalPollRef.current?.refresh(); }
    finally { setRefreshingApproval(false); }
  }, []);

  const existingProjects = useMemo(() => {
    const seen = new Set<string>();
    const projects: string[] = [];
    for (const root of connectorStatus?.allowedRoots || []) {
      const cwd = String(root || '').trim();
      const key = cwd.toLocaleLowerCase();
      if (!cwd || seen.has(key)) continue;
      seen.add(key);
      projects.push(cwd);
    }
    for (const session of sessions) {
      const cwd = String(session.cwd || '').trim();
      const key = cwd.toLocaleLowerCase();
      if (!cwd || session.canStartNewSession === false || isTemporaryProjectPath(cwd) || seen.has(key)) continue;
      seen.add(key);
      projects.push(cwd);
    }
    return projects;
  }, [connectorStatus?.allowedRoots, sessions]);
  const selectedExistingProject = existingProjects.find((project) => (
    project.toLocaleLowerCase() === newSessionCwd.trim().toLocaleLowerCase()
  )) || '';
  const steeringAvailable = steerSupported && canSteerOwnedTurn(
    running, executionState, ownedTurnThreadId, threadId,
  );
  const directDesktopDeliveryAvailable = !isManagedSession && !legacyComposerBusy && canSendToActiveDesktopTurn(
    running, executionState, ownedTurnThreadId, threadId,
  );
  const stopAvailable = canStopOwnedTurn(
    running, ownedTurnThreadId, threadId || (creatingNewSession ? NEW_TURN_KEY : null),
  ) || Boolean(desktopState?.canStop);
  const executionActive = executionState === 'running' || executionState === 'waiting';
  const deliveryReceipt = useDeliveryNotice(
    visibleDelivery(messageDelivery, environmentId, threadId, selectedRequestRef.current),
    JSON.stringify([executionState, liveActivity, toolPurpose, activityDetail, turnProgress]),
  );
  const liveProgressItemId = useMemo(
    () => executionActive ? latestTurnProgressItemId(timeline) : null,
    [executionActive, timeline],
  );

  const sharedDeviceSession = authenticated && !directId;
  useSidePanelSession({ environmentId: sharedDeviceSession ? environmentId : '', threadId: sharedDeviceSession ? threadId : null,
    title: sharedDeviceSession ? String(sessions.find((session) => session.id === threadId)?.title || '').slice(0, 160) : '',
    online: sharedDeviceSession && online }, authenticated && !workspacePage);

  const withPageMenu = (page: ReactNode) => <SiteContextMenu
    key={teamAuth?.account?.id || (authenticated ? 'paired' : 'guest')}
    access={{ accountId: teamAuth?.account?.id, available: authenticated && relayOnline && supportsCollaboration, request: requestCollaboration }}>
    {page}
  </SiteContextMenu>;

  if (!authenticated && !pairingDialogOpen && (
    (!teamAuth && (reconnectWantedRef.current || !relayUsesPairing)) || teamAuth?.account
  )) {
    return withPageMenu(<StartupScreen status={statusText} onRetry={
      reconnectWantedRef.current && navigator.onLine !== false ? () => scheduleReconnect(true) : undefined
    } />);
  }

  if (teamAuth?.required && !authenticated && !pairingDialogOpen) {
    return withPageMenu(<TeamLogin configured={teamAuth.configured} canBootstrap={teamAuth.canBootstrap ?? !teamAuth.directLogin}
        request={requestCollaboration} online={relayOnline} onSignedIn={() => openSocket(true)} showDownload={!researchPanel} />);
  }

  if (!authenticated) {
    return withPageMenu(
      <main className="login-shell">
        <div className="login-appearance"><AppearanceToggle /></div>
        <section className="login-card">
          <BrandMark />
          <p className="eyebrow">PRIVATE BRIDGE</p>
          <h1>{t('连接 AI Anywhere', 'Connect to AI Anywhere')}</h1>
          <p className="login-copy">{t('使用管理员生成的十分钟单次配对链接连接这台设备。', 'Connect this device with a ten-minute, single-use pairing link from the administrator.')}</p>
          <button type="button" className="pair-device-button" onClick={() => setPairingDialogOpen(true)}>
            {connecting ? t('连接中…', 'Connecting…') : t('输入配对链接', 'Enter pairing link')}
          </button>
          <div className="login-status">{statusText}</div>
          {!researchPanel && <AndroidDownloadLink />}
        </section>
        {pairingDialogOpen && (
          <Suspense fallback={null}>
            <PairingDialog
              open
              value={pairingInput}
              onValueChange={(value) => { setPairingInput(value); setPairingError(''); }}
              pairing={Boolean(pairingCredential)}
              status={statusText}
              error={pairingError}
              onCancel={() => stopPairing()}
              onClose={() => stopPairing('', false)}
              onPair={pairBrowser}
            />
          </Suspense>
        )}
      </main>
    );
  }

  if (workspacePage) {
    if (!supportsCollaboration) return withPageMenu(<main className="login-shell"><section className="login-card">
      <h1>{t('当前中继未启用协作工作台', 'Team workspace is unavailable on this relay')}</h1>
      <a href="/">{t('返回直聊', 'Back to chats')}</a>
    </section></main>);
    const opening = <StartupScreen status={t('正在打开协作工作台…', 'Opening team workspace…')} />;
    if (initialBoard && boardModule === undefined) return withPageMenu(opening);
    if (boardModule === null) return withPageMenu(<StartupScreen
      status={t('工作台加载失败，请重新连接。', 'Workspace failed to load. Reconnect to try again.')} onRetry={() => window.location.reload()} />);
    const CollaborationBoard = boardModule?.default ?? LazyCollaborationBoard;
    return withPageMenu(<Suspense fallback={opening}>
      <CollaborationBoard hostRequest={requestWorkspaceHost} request={requestWorkspace}
        revision={collaborationRevision} directRevisions={directRevisions} relayOnline={relayOnline}
        researchPanel={researchPanel ? { ...researchPanel, accountId: teamAuth?.account?.id ?? '' } : undefined}
        view={collaborationView} setView={view => {
          const url = new URL(window.location.href);
          if (view === 'board') url.searchParams.delete('view');
          else url.searchParams.set('view', view);
          window.history.replaceState(window.history.state, '', url);
          setCollaborationView(view);
        }} isOwner={teamAuth?.account?.role === 'owner'}
        deviceIds={environmentIds} onlineIds={onlineEnvironmentIds} labels={environmentLabels}
        onClose={() => window.location.assign('/')} />
    </Suspense>);
  }

  const showNativeComposer = !missingHistory && Boolean(threadId || creatingNewSession);
  const waitingForChatList = !threadId && !creatingNewSession && !missingHistory
    && (initialBootstrapPending || (!sessionsInitialized && onlineEnvironmentIds.includes(environmentId)));
  const sessionControls = <>
    <ModelConfigControl
      config={modelConfig}
      hasSession={Boolean(threadId)}
      onRefresh={refreshModelConfig}
      loading={modelConfigLoading}
      disabled={!online || (executionActive && modelConfig?.source !== 'desktop_tool')}
      onSave={saveModelConfig}
    />
    <PermissionModeControl
      key={`permission:${environmentId}:${threadId}`}
      config={permissionConfig}
      loading={permissionConfigLoading}
      disabled={!online || executionActive}
      agentLabel={agentLabel}
      onChange={savePermissionMode}
      antigravity={connectorStatus?.agent === 'antigravity'}
      onRefresh={refreshPermissionConfig}
      onOpenDesktop={openPermissionSettingsOnDesktop}
    />
  </>;
  const sidebarToggle = <ChatSidebarToggle collapsed={sidebarCollapsed} openMobile={() => setDrawerOpen(true)}
    toggleDesktop={() => setSidebarCollapsed(value => !value)} />;

  return withPageMenu(
    <main className="app-shell codex-chat-shell" data-sidebar-collapsed={sidebarCollapsed}>
      {drawerOpen && <button className="drawer-backdrop" aria-label={t('关闭会话列表', 'Close session list')} onClick={closeDrawer} />}
      <SessionSidebar historyRequest={online ? request : undefined} itemsView={itemsView}
        open={drawerOpen}
        environmentId={environmentId}
        environmentIds={environmentIds}
        environmentLabels={environmentLabels}
        onEnvironmentRename={hasEnvironmentInventory ? renameEnvironment : undefined}
        onlineEnvironmentIds={onlineEnvironmentIds}
        sessions={sessions}
        selectedThreadId={threadId}
        executionState={executionState}
        attention={sessionAttention}
        searchOpen={searchOpen}
        search={sessionSearch}
        onSearchOpenChange={setSearchOpen}
        onSearchChange={setSessionSearch}
        onEnvironmentChange={id => {
          if (directId) { direct.select(''); closeDrawer(); }
          selectEnvironment(id);
        }}
        directChannels={direct.channels} directChannelId={directId} onDirectChange={openDirect}
        onNewSession={beginNewSession}
        supportsCollaboration={supportsCollaboration}
        onOpenTeam={teamAuth?.account ? () => { setTeamSettingsOpen(true); setDrawerOpen(false); } : undefined}
        onClose={closeDrawer}
        onSelect={selectSession}
      />

      {teamSettingsOpen && teamAuth?.account && <Suspense fallback={null}>
        <TeamSettings account={teamAuth.account} request={requestCollaboration}
          currentDevice={loadOrCreateBrowserDeviceIdentity().id} onClose={() => setTeamSettingsOpen(false)} />
      </Suspense>}

      {accountEnvironmentId === environmentId && (
        <Suspense fallback={null}>
          <AccountDialog deviceLabel={environmentDisplayName(environmentId, environmentLabels)}
            request={requestAccount} onClose={closeAccounts} />
        </Suspense>
      )}
      {dotEnvironmentId === environmentId && (
        <Suspense fallback={null}>
          <DotDialog key={environmentId} open={dotOpen} online={online}
            request={requestDot} onClose={() => setDotOpen(false)} />
        </Suspense>
      )}

      {newSessionDialogOpen && (
        <div
          className="new-session-overlay"
          role="presentation"
          onMouseDown={(event) => {
            if (event.target === event.currentTarget) closeNewSessionDialog();
          }}
        >
          <section className="new-session-dialog" role="dialog" aria-modal="true" aria-labelledby="new-session-title">
            <header className="new-session-dialog-head">
              <h2 id="new-session-title">{t('新建会话', 'New session')}</h2>
              <span>{t('选择项目目录，写下第一条消息。', 'Choose a project folder and write your first message.')}</span>
            </header>
            <div className="new-session-dialog-body">
              {existingProjects.length > 0 && (
                <div className="new-session-field">
                  <span>{t('已有项目', 'Existing project')}</span>
                  <CustomSelect
                    value={selectedExistingProject}
                    ariaLabel={t('选择已有项目', 'Select an existing project')}
                    options={[
                      { value: '', label: t('手动输入其他目录', 'Enter another directory') },
                      ...existingProjects.map((project) => ({
                        value: project,
                        label: projectLabel(project),
                        description: project,
                      })),
                    ]}
                    onChange={setNewSessionCwd}
                  />
                </div>
              )}
              <label className="new-session-field" htmlFor="new-session-cwd">
                <span>{t('项目目录', 'Project directory')}</span>
                <input
                  id="new-session-cwd"
                  value={newSessionCwd}
                  onChange={(event) => {
                    setNewSessionCwd(event.target.value);
                    setNewSessionError('');
                  }}
                  placeholder={t('例如 C:\\workspace\\my-app', 'For example, C:\\workspace\\my-app')}
                  autoComplete="off"
                />
              </label>
              <label className="new-session-field" htmlFor="new-session-prompt">
                <span>{t('第一条消息', 'First message')}</span>
                <textarea
                  id="new-session-prompt"
                  autoFocus
                  rows={4}
                  value={newSessionPrompt}
                  onPaste={(event) => {
                    const file = getClipboardImage(event.clipboardData);
                    if (!file) return;
                    event.preventDefault();
                    void chooseNewSessionAttachment(file);
                  }}
                  onChange={(event) => {
                    setNewSessionPrompt(event.target.value);
                    setNewSessionError('');
                  }}
                  onKeyDown={(event) => {
                    if ((event.ctrlKey || event.metaKey) && event.key === 'Enter') submitNewSession();
                  }}
                  placeholder={t(`告诉 ${agentLabel} 要做什么…`, `Tell ${agentLabel} what to do…`)}
                />
              </label>
              <div className="new-session-field new-session-permissions">
                <span>{t('访问权限', 'Access permissions')}</span>
                <PermissionModeControl
                  newSession
                  agentLabel={agentLabel}
                  antigravity={connectorStatus?.agent === 'antigravity'}
                  config={{
                    mode: newSessionPermissionMode, editable: true,
                    networkAccess: connectorStatus?.capabilities.networkAccess === true,
                    allowFullAccess: connectorStatus?.capabilities.fullAccess === true,
                  }}
                  loading={online && !connectorStatus}
                  disabled={!online || !connectorStatus}
                  onChange={async (mode) => { setNewSessionPermissionOverride(mode); setNewSessionError(''); }}
                />
              </div>
              {newSessionAttachment && (
                <div className="new-session-image-preview">
                  <>{newSessionAttachment.kind === 'image' ? <img src={newSessionAttachment.previewUrl} alt="" /> : <span className="attachment-file-icon" aria-hidden="true">▤</span>}</>
                  <span title={newSessionAttachment.file.name}>{newSessionAttachment.file.name}</span>
                  <button type="button" onClick={() => setNewSessionAttachment(null)} aria-label={t('移除附件', 'Remove attachment')}>×</button>
                </div>
              )}
              <input
                ref={newSessionAttachmentInputRef}
                className="image-input"
                type="file"
                aria-label={t('选择附件', 'Choose attachment')}
                onChange={(event) => {
                  void chooseNewSessionAttachment(event.target.files?.[0]);
                  event.target.value = '';
                }}
              />
              <button className="new-session-attach" type="button" onClick={() => newSessionAttachmentInputRef.current?.click()}>
                <span aria-hidden="true">＋</span>{t('添加附件', 'Add attachment')}
              </button>
              {newSessionError && <p className="new-session-error" role="alert">{newSessionError}</p>}
            </div>
            <footer className="new-session-dialog-actions">
              <button type="button" onClick={() => closeNewSessionDialog()}>{t('取消', 'Cancel')}</button>
              <button
                className="primary-action"
                type="button"
                disabled={!online || uploading || !newSessionCwd.trim() || (!newSessionPrompt.trim() && !newSessionAttachment)}
                onClick={submitNewSession}
              >
                {t('创建并发送', 'Create and send')}
              </button>
            </footer>
          </section>
        </div>
      )}

      <Suspense fallback={null}>
      {renameDialogOpen && <SessionRenameDialog
        open
        initialName={activeSession?.title || ''}
        onClose={() => setRenameDialogOpen(false)}
        onRename={renameSession}
      />}

      {archiveTarget && <SessionArchiveDialog
        key={`${archiveTarget.environment}:${archiveTarget.id}`}
        title={archiveTarget.title}
        cancelPendingApproval={archiveTarget.cancelPendingApproval}
        onClose={() => setArchiveTarget(null)}
        onArchive={archiveSession}
      />}
      {deleteTarget && (
        <SessionDeleteDialog key={`${deleteTarget.environmentId}:${deleteTarget.session.id}`}
          title={deleteTarget.session.title || deleteTarget.session.id}
          onClose={() => setDeleteTarget(null)} onDelete={deleteSession} />
      )}
      </Suspense>

      <RunDetailsSheet
        open={runDetailsOpen && executionActive}
        state={executionState}
        kind={compactionStartedAt ? 'compacting' : liveActivity}
        purpose={compactionStartedAt ? '' : toolPurpose}
        detail={compactionStartedAt ? '' : activityDetail}
        progress={turnProgress}
        startedAt={activityStartedAt}
        environment={environmentDisplayName(environmentId, environmentLabels)}
        canStop={stopAvailable}
        stopping={stopping}
        onClose={() => setRunDetailsOpen(false)}
        onStop={() => void stopTurn()}
      />

      {directId ? <Suspense fallback={<section className="conversation" aria-busy="true" />}>
        <DirectChat key={JSON.stringify([directAccount, directId])} channel={direct.channels?.find(channel => channel.id === directId)}
          channelsLoaded={!!direct.channels} directoryError={direct.error} onReloadDirectory={direct.retry}
          online={relayOnline} revision={directRevisions[directId] || 0} request={requestCollaboration}
          openSidebar={() => setDrawerOpen(true)} sidebarToggle={sidebarToggle} />
      </Suspense> : <div className="dm-stage"><section className="conversation">
        <header className="topbar">
          {sidebarToggle}
          <div className="conversation-heading">
            <div className="conversation-title">
              <strong>{activeSession?.title || (threadId ? t(`${agentLabel} 会话`, `${agentLabel} session`) : creatingNewSession ? t('新会话', 'New session') : t('最近会话', 'Recent session'))}</strong>
              {threadId && (
                <button
                  className="session-rename-button"
                  type="button"
                  disabled={!online}
                  onClick={() => setRenameDialogOpen(true)}
                  aria-label={t('修改会话名称', 'Rename session')}
                  title={t('修改会话名称', 'Rename session')}
                >
                  <SidebarIcon name="edit" />
                </button>
              )}
              <span>{environmentShortName(environmentId, environmentLabels)}</span>
              {threadId && connectorStatus?.capabilities.sessionArchive && (
                <button type="button" className="session-rename-button" disabled={!online || (executionActive && !(approval?.actionable === false && connectorStatus.capabilities.sessionArchivePendingApproval))}
                  aria-label={t('归档会话', 'Archive session')} title={t('归档会话', 'Archive session')}
                  onClick={() => setArchiveTarget({ id: threadId, title: activeSession?.title || threadId, environment: environmentId,
                    cancelPendingApproval: approval?.actionable === false })}>
                  <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" aria-hidden="true">
                    <path d="M4 8v12h16V8M3 4h18v4H3zM9 12h6" />
                  </svg>
                </button>
              )}
              {threadId && activeSession && connectorStatus?.mode === 'headless'
                && connectorStatus.capabilities.sessionDelete && !connectorStatus.capabilities.sessionArchive && (
                <button type="button" className="session-rename-button"
                  disabled={!online || executionActive || isSessionRunning(activeSession.status) || sessionAttention[threadId] === 'running'}
                  aria-label={t('删除会话', 'Delete session')} title={t('删除会话', 'Delete session')}
                  onClick={() => beginDeleteSession(activeSession)}>
                  <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" aria-hidden="true">
                    <path d="M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13M10 10v7M14 10v7" />
                  </svg>
                </button>
              )}
            </div>
            <div className="conversation-controls">
              {!showNativeComposer && sessionControls}
              <BrowserSessionStatus key={`${environmentId}:${threadId}`} environmentId={environmentId} threadId={threadId} online={online} request={request} />
            </div>
          </div>
          <div className="topbar-actions">
            <ChatOutlineButton outline={chatOutline} />
            <ContextTelemetryControl
              key={environmentId}
              online={online}
              executionState={executionState}
              contextUsage={contextUsage}
              progress={turnProgress}
              modelLabel={modelConfig?.model}
              effortLabel={modelConfig?.reasoningEffort}
              permissionLabel={permissionConfig?.mode}
              codexReplies={isCodex ? { view: codexItemsView, change: changeCodexItemsView } : undefined}
              quotaProvider={isCodex ? 'codex' : 'antigravity'}
              canLoadQuota={connectorStatus?.capabilities.accountQuota ?? (isCodex && accountControlAvailable)}
              loadQuota={loadAccountQuota}
              onOpenWorkspace={supportsCollaboration ? () => window.open('/workspace', '_blank', 'noopener') : undefined}
              onOpenAccounts={accountControlAvailable ? openAccounts : undefined}
            />
            {(connectorStatus?.capabilities.dot === true || dotEnvironmentId === environmentId) && (
              <button type="button" className="account-trigger dm-account" aria-haspopup="dialog" aria-label={t('打开 Dot', 'Open Dot')}
                title={t('打开 Dot', 'Open Dot')}
                onClick={() => { setDotEnvironmentId(environmentId); setDotOpen(true); }}>
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.7" aria-hidden="true">
                  <circle cx="12" cy="12" r="8" /><circle cx="12" cy="12" r="2.3" fill="currentColor" stroke="none" />
                </svg>
                <span>Dot</span>
              </button>
            )}
            {accountControlAvailable && <button
              type="button"
              className="account-trigger dm-account"
              aria-label={t('管理 Codex 账号', 'Manage Codex accounts')}
              aria-haspopup="dialog"
              disabled={!online}
              title={online
                ? t('管理所选电脑的 Codex 账号', 'Manage Codex accounts on the selected computer')
                : t('连接电脑后可管理账号', 'Connect to the computer to manage accounts')}
              onClick={openAccounts}
            >
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.7" aria-hidden="true">
                <circle cx="12" cy="8" r="3.5" />
                <path d="M5 20v-1a5 5 0 0 1 5-5h4a5 5 0 0 1 5 5v1" strokeLinecap="round" />
              </svg>
              <span>{t('账号', 'Account')}</span>
            </button>}
            <PresenceIndicator
              online={online}
              executionState={executionState}
              statusText={statusText}
              contextUsage={contextUsage}
            />
          </div>
        </header>

        {editTarget && editTarget.environment === environmentId && editTarget.threadId === threadId
          && editTarget.selection === selectedRequestRef.current && <Suspense fallback={null}><MessageEditDialog
          originalText={editTarget.item.text} onPrepare={prepareMessageEdit} onSubmit={submitMessageEdit} onClose={closeMessageEditor} /></Suspense>}
        {waitingForChatList ? <div className="message-list">
          <div className="history-skeleton" role="status">
            {online ? t('正在读取会话列表…', 'Loading chats…') : statusText}
          </div>
        </div> : missingHistory ? <div className="message-list">
          <section className="session-notice" role="status">
            <div className="session-notice-copy"><strong>{missingHistory === 'restored'
              ? t('当前设备找不到上次打开的会话。请选择要继续的会话。', 'The last chat is unavailable on this device. Choose a chat to continue.')
              : t('当前设备没有这段会话记录。', 'This chat history is unavailable on the selected device.')}</strong></div>
            <div className="session-notice-actions">
              <button type="button" onClick={() => setDrawerOpen(true)}>{t('选择会话', 'Choose a chat')}</button>
              {threadId && <button type="button" disabled={!online || historyLoading}
                onClick={() => selectSession({ id: threadId, title: '' })}>{t('重新读取', 'Retry loading')}</button>}
            </div>
          </section>
        </div> : <ConversationTimeline
          key={JSON.stringify([environmentId, threadId])}
          agentLabel={agentLabel}
          onQuoteMessage={showNativeComposer && online && !uploading ? quoteDeviceMessage : undefined}
          onNewSession={beginNewSession}
          onEditMessage={openMessageEditor}
          editDisabled={!online || executionActive || uploading || editingMessage}
          messageListRef={messageListRef}
          messageContentRef={messageContentRef}
          threadId={threadId}
          environmentId={environmentId}
          creatingNewSession={creatingNewSession}
          initialHistoryLoaded={initialHistoryLoaded}
          nextCursor={nextCursor}
          historyLoading={historyLoading}
          olderHistoryError={olderHistoryError}
          olderHistoryAutoLoadEnabled={olderHistoryAutoLoadEnabled}
          timeline={displayTimeline}
          bubbleArrival={bubbleArrival}
          outgoing={receiptNotes.length ? receiptNotes : undefined}
          onRetryOutgoing={online && receiptNotes.some(row => row.state === 'rejected') ? retryOutgoing : undefined}
          onDismissOutgoing={dismissOutgoing}
          recheckGeneration={recheckGeneration} onRecheckOutgoing={recheckOutgoing}
          questionReplyDisabled={!online || uploading || legacyAppServerBusy || (running && !steeringAvailable)}
          onQuestionReply={answerQuestions}
          resolvedQuestionAnswers={resolvedQuestionAnswers}
          knownAttachments={knownAttachments}
          attachmentUrls={attachmentUrls}
          onRetryImages={retryImages}
          executionActive={executionActive}
          progressAnimationReady={followState !== 'checking'}
          liveProgressItemId={liveProgressItemId}
          onScroll={handleMessageScroll}
          onLoadOlder={loadOlder}
          onDownloadFile={downloadLocalFile}
          onReadTextFile={readTextFile}
          onReadTurnDiff={readTurnDiff}
          onReadVisualization={readVisualization}
          onReadPreviewImage={readPreviewImage}
        />}
        <div className="execution-strip">
          {(deliveryReceipt || (!compactionStartedAt && executionActive)) && (
            <LiveActivityStatus
              active={!compactionStartedAt && executionActive}
              kind={liveActivity}
              purpose={toolPurpose}
              detail={activityDetail}
              progress={turnProgress}
              startedAt={activityStartedAt}
              onOpenDetails={!compactionStartedAt && executionActive ? () => setRunDetailsOpen(true) : undefined}
              notice={deliveryReceipt && <div className={`message-delivery ${deliveryReceipt.status}`} role="status" aria-live="polite" aria-atomic="true">
                {deliveryReceipt.status === 'confirmed'
                  ? t(`✓ 上一条消息已送达${environmentDisplayName(deliveryReceipt.environmentId, environmentLabels)}`,
                    `✓ Last message delivered to ${environmentDisplayName(deliveryReceipt.environmentId, environmentLabels)}`)
                  : deliveryReceipt.status === 'sending'
                    ? t('正在投递消息…', 'Delivering your message…')
                    : t('未确认送达，请检查会话后再重试。', 'Delivery not confirmed. Check the conversation before retrying.')}
              </div>}
            />
          )}
          <DownloadIndicator download={fileDownload} onCancel={cancelFileDownload} />
        </div>

        {lastArchived?.environment === environmentId && (
          <ArchivedSessionNotice title={lastArchived.title} online={online} restoring={restoringSession} error={restoreError}
            onDismiss={() => setLastArchived(null)}
            onRestore={connectorStatus?.capabilities.sessionRestore ? () => void restoreArchivedSession() : undefined} />
        )}

        {approval && (
          <ApprovalNotice approval={approval} online={online} refreshing={refreshingApproval} error={approvalStatusError}
            onAnswer={(approved) => void answerApproval(approved)}
            onRefresh={() => void refreshApprovalStatus()}
            onOpen={() => {
              const selected = selectedRequestRef.current;
              void openPermissionSettingsOnDesktop().catch((error) => {
                if (selected === selectedRequestRef.current) setApprovalStatusError(friendlyError(error));
              });
            }}
            onArchive={threadId && connectorStatus?.capabilities.sessionArchivePendingApproval
              ? () => setArchiveTarget({ id: threadId, title: activeSession?.title || threadId,
                environment: environmentId, cancelPendingApproval: true }) : undefined} />
        )}

        {showNativeComposer && <footer className="composer-wrap">
          {pendingAttachment && (
            <div className="image-preview">
              {pendingAttachment.kind === 'image' ? <img src={pendingAttachment.previewUrl} alt={t('待发送图片预览', 'Image ready to send')} /> : <span className="attachment-file-icon" aria-hidden="true">▤</span>}
              <div className="image-preview-details">
                <strong>{pendingAttachment.file.name}</strong><small>{formatBytes(pendingAttachment.file.size)}</small>
                {uploading && uploadProgress && <ImageUploadProgress state={uploadProgress} kind={pendingAttachment.kind} />}
              </div>
              <button
                type="button"
                onClick={() => setPendingAttachment(null)}
                disabled={uploading || running}
                aria-label={t('移除附件', 'Remove attachment')}
              >×</button>
            </div>
          )}
          <div className="composer has-border-beam">
            <ComposerBorderBeam running={online && executionState === 'running' && (!ownedTurnThreadId || ownedTurnThreadId === (threadId || NEW_TURN_KEY))
              && (messageDelivery?.status !== 'sending' || !!activeTurnIdRef.current)} />
            <input
              ref={attachmentInputRef}
              className="image-input"
              type="file"
              aria-label={t('选择附件', 'Choose attachment')}
              onChange={(event) => {
                const file = event.target.files?.[0];
                event.target.value = '';
                void chooseAttachment(file);
              }}
              disabled={!online || running || uploading}
            />
            <textarea
              rows={1}
              aria-label={t('聊天消息', 'Chat message')}
              ref={composerField}
              value={prompt}
              onPaste={(event) => {
                if (!online || running || uploading) return;
                const file = getClipboardImage(event.clipboardData);
                if (!file) return;
                event.preventDefault();
                void chooseAttachment(file);
              }}
              onChange={(event) => setPrompt(event.target.value)}
              onKeyDown={(event: KeyboardEvent<HTMLTextAreaElement>) => {
                if ((event.ctrlKey || event.metaKey) && event.key === 'Enter' && !event.nativeEvent.isComposing) {
                  event.preventDefault();
                  void sendTurn();
                }
              }}
              placeholder={uploading
                ? t('正在上传附件…', 'Uploading attachment…')
                : steeringAvailable
                  ? t('向当前任务追加指令…', 'Steer the current run…')
                  : directDesktopDeliveryAvailable
                    ? t('直接发送到当前任务…', 'Send to the current run…')
                  : online ? t(`发送给当前 ${agentLabel}…`, `Send to the current ${agentLabel}…`) : t('当前执行环境离线', 'Current environment is offline')}
              disabled={!online || uploading}
            />
            <div className="dm-composer-toolbar">
              <button
                className="attach-button"
                type="button"
                onClick={() => attachmentInputRef.current?.click()}
                disabled={!online || running || uploading}
                aria-label={t('添加附件', 'Add attachment')}
                title={t('添加附件（单个文件最大 100 MB）', 'Add attachment (up to 100 MB per file)')}
              >＋</button>
              <div className="dm-composer-settings">{sessionControls}</div>
              <details className="dm-shortcuts" ref={shortcutsRef}>
                <summary aria-label={t('快捷指令', 'Quick prompts')} title={t('快捷指令', 'Quick prompts')}>/</summary>
                <PromptChips
                  disabled={!online || uploading || (running && !steeringAvailable)}
                  chips={[
                    { id: 'analyze', label: t('先查因再改', 'Diagnose first'), prompt: t('请先定位根本原因再修改代码，并说明影响范围：', 'Diagnose the root cause before editing, and list impact scope: ') },
                    { id: 'verify', label: t('运行测试验证', 'Run checks'), prompt: t('请运行相关测试与构建，并汇报真实通过情况。', 'Run the relevant tests and build checks and report the exact results.') },
                    { id: 'summary', label: t('汇总改动清单', 'Change summary'), prompt: t('请按文件总结本次修改点、潜在风险与未验证项。', 'Summarize the changed files, edge cases, and anything unverified.') },
                    { id: 'diagram', label: t('架构流程图', 'Mermaid diagram'), prompt: t('请用 Mermaid 流程图梳理当前模块的调用链路。', 'Draw a Mermaid diagram illustrating the current call flow.') },
                  ] satisfies PromptChip[]}
                  onPick={snippet => {
                    if (shortcutsRef.current) shortcutsRef.current.open = false;
                    setPrompt(current => current.trim() ? `${current.trimEnd()}\n${snippet}` : snippet);
                  }}
                />
              </details>
              <div className="composer-actions">
                <button
                  ref={sendPlane.ref}
                  className={`send-button${uploading ? ' uploading' : ''}`}
                  disabled={
                    !online
                    || uploading
                    || legacyComposerBusy
                    || (running && !steeringAvailable)
                    || (!prompt.trim() && !pendingAttachment)
                    || (!threadId && !newSessionCwd.trim())
                  }
                  onClick={() => void sendTurn()}
                  aria-label={uploading
                    ? t('正在发送附件', 'Sending attachment')
                    : steeringAvailable
                      ? t('追加指令', 'Steer')
                      : t('发送', 'Send')}
                >
                  {sendPlane.icon}
                </button>
                {sendPlane.overlay}
              </div>
            </div>
          </div>
          <small>{steeringAvailable
            ? t('运行中可继续追加文字指令', 'You can steer this run with another text instruction')
            : legacyComposerBusy ? t('请等电脑上的任务结束后再发送。', 'Wait for the task on your computer to finish before sending.')
              : t('Ctrl/⌘+V 粘贴图片 · Ctrl/⌘+Enter 发送', 'Ctrl/⌘+V to paste an image · Ctrl/⌘+Enter to send')}</small>
        </footer>}
      </section>
      <ChatOutline outline={chatOutline} entries={!chatOutline.open || missingHistory ? [] : timeline.filter(item => item.kind === 'user').map(item => ({
        id: item.id, text: item.text || item.attachment?.name || t('附件', 'Attachment'),
      }))} onJump={id => {
        const element = messageListRef.current;
        if (!element || !jumpToChatEntry(element, id)) return false;
        viewport.pause(element);
        return true;
      }} /></div>}
    </main>
  );
}
