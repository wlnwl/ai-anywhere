import { Fragment, useCallback, useEffect, useId, useLayoutEffect, useMemo, useRef, useState, useSyncExternalStore, type CSSProperties, type FormEvent, type MouseEvent } from 'react';
import { defaultRoomResponders, resolveRoomMentions, roomMentionDraft, type AgentMentionTarget } from '../../src/shared/agent-mentions';
import { COLLAB_ROOM_MAX_TARGETS, COLLAB_ROOM_MAX_TEXT, courtContinuation, type CollabProject, type ProjectWorkspace } from '../../src/shared/collaboration';
import type { RoomAttachment } from '../../src/shared/room-attachments';
import { roomReplyAuthorId, roomReplySlots } from '../../src/shared/room-reply-palette';
import { getAppearance, getAppearanceColors, getPalette, subscribeAppearance } from './appearance';
import { roomAssistantReplyColors } from './reply-colors';
import { MessageMarkdown } from './message-markdown';
import { ComposerBorderBeam } from './composer-border-beam';
import { useSendPlane } from './send-plane';
import { MessageReceipt } from './message-receipt';
import { roomReceiptPhase } from '../../src/shared/receipt-phase';
import { managedRole, managedVerdict, RoomReplyProgress, RoomThreadReceipt } from './room-reply-progress';
import { appendMessageQuote, RoomMessageMenu, roomMenuTarget, type RoomMenuTarget } from './room-message-menu';
import { botArkReplyError } from './botark-reply-error';
import { PromptChips, type PromptChip } from './prompt-chips';
import { PublicationCard, PublicationForm } from './room-publication';
import { AcceptanceChecklist, Handover, ManagedDelivery } from './managed-evidence';
import { legacyEmptyReply, managedFailure, managedRound } from './work-center';
import { RoomAttachmentHistory, RoomAttachmentList, RoomAttachmentPicker, useRoomAttachmentAccess, type RoomAttachmentRequest } from './room-attachments';
import { dateLocale, t } from './i18n';
import { effectiveCoordinatorRoom } from '../../src/shared/coordinator-room-template';
import { threeProvincesShortName } from '../../src/shared/three-provinces';
import { RESEARCH_ACK, RESEARCH_ERROR, RESEARCH_QUOTE, RESEARCH_READY, parseResearchQuote } from '../../src/shared/research-quote';
import { appendResearchQuote, isResearchProject, readResearchDraft, researchDraftChanged, writeResearchDraft, type ResearchPanel } from './research-room-draft';

export type RoomAgent = AgentMentionTarget & { runtime: string; availability: string; online: boolean; publicationRead?: boolean; bot?: { routeId: string } };

type RoomProps = {
  project: CollabProject;
  space?: ProjectWorkspace;
  agents: RoomAgent[];
  online?: boolean;
  busy: boolean;
  canApproveRoomTools?: boolean;
  canContinueCourt?: boolean;
  replyOptions?: Record<string, 'confirm' | 'ready'>;
  viewerId?: string;
  memberName?(id: string): string;
  loadPatch?(taskId: string): Promise<string>;
  commit(action: string, payload: Record<string, unknown>): Promise<CollabProject | undefined>;
  assign?(text: string, deviceId?: string): void;
  configure?(): void;
  connectPersonal?: () => void;
  openRun?(id: string, section?: 'execution'): void;
  useAttachment?(file: RoomAttachment): void;
  request?: RoomAttachmentRequest;
  requestedMention?: { id: string };
  requestedMessage?: { id: string };
  messageOpened?(): void;
  researchPanel?: ResearchPanel;
};

const timeFormat = new Intl.DateTimeFormat(dateLocale, { month: 'numeric', day: 'numeric', hour: '2-digit', minute: '2-digit' });

function matchesQuery(agent: RoomAgent, query: string) {
  const normalized = query.normalize('NFKC').toLowerCase();
  return [agent.name, agent.id, ...agent.aliases].some(label => label.normalize('NFKC').toLowerCase().includes(normalized));
}

const roomPageSize = 50;

function roomReplyError(code: string, runtime?: string) {
  if (code.startsWith('collab_managed_budget_reached')) return t('本轮已到时。先核对已交付的结果，再继续原帖。', 'Time limit reached. Check the results before continuing this post.');
  if (code.startsWith('collab_managed_invalid_handoff')) return t('接管条件已改变，未启动新的写入。请核对授权、基线和原补丁。', 'Handoff changed. Check the grant, baseline and original patch before writing.');
  if (code === 'collab_managed_unavailable') {
    return t('托管执行不可用。请确认工部已绑定电脑上的 Codex，且该连接器已获准在指定仓库写入。', 'Managed work is unavailable. Bind the Ministry of Works to a computer running Codex and check the connector’s repository write access.');
  }
  if (code === 'collab_room_tool_denied') {
    return t('工具请求被拒绝，Agent 未能继续回复。', 'The tool request was denied and the agent could not finish its reply.');
  }
  if (code === 'collab_room_no_final_reply' || code === legacyEmptyReply) {
    return t('Agent 结束了本轮，未返回回复正文。', 'The agent ended its turn without returning a reply.');
  }
  return managedFailure(code) ?? botArkReplyError(code, runtime) ?? code;
}

export function CollaborationRoom(props: RoomProps) {
  return <RoomConversation key={JSON.stringify([props.viewerId, props.project.id, props.space?.id])} {...props} />;
}

function ContinueCourt({ projectId, messageId, dispatchId, requireNote, managed, disabled, commit }: {
  projectId: string; messageId: string; dispatchId: string; requireNote: boolean; managed: boolean; disabled: boolean; commit: RoomProps['commit'];
}) {
  const [open, setOpen] = useState(false);
  const note = useRef<HTMLTextAreaElement>(null);
  const androidDiagnostics = useRef<HTMLInputElement>(null);
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (disabled) return;
    const text = note.current?.value.trim();
    const updated = await commit('collab.room.continueCourt', {
      projectId, messageId, expectedDispatchId: dispatchId,
      ...(text && { note: text }),
      ...(!managed && androidDiagnostics.current?.checked && { androidDiagnostics: true }),
    });
    if (updated) setOpen(false);
  }

  return <div className="room-court-continue">
    {open ? <form aria-label={t('继续原帖', 'Continue in original thread')} onSubmit={submit}>
      <label>{requireNote ? t('说明下一阶段的任务', 'Describe the next stage') : t('补充已确认的条件（可选）', 'Add confirmed details (optional)')}
        <textarea ref={note} required={requireNote} rows={3} maxLength={2000} autoFocus />
      </label>
      {managed ? <p className="collab-help">{t('本轮由总指挥托管，自动执行只读检查、派工、验收和返工。', 'The coordinator will manage read-only checks, assignments, acceptance and rework this round.')}</p> : <>
      <label className="collab-check"><input ref={androidDiagnostics} type="checkbox" />
        {t('允许只读检查 Android SDK、Java 和 ADB', 'Allow read-only Android SDK, Java, and ADB checks')}
      </label>
      <p className="collab-help">{t('授权仅限这一轮的固定只读检查。', 'This grants the predefined read-only checks for this round.')}</p></>}
      <div className="collab-approval-actions">
        <button className="collab-primary" type="submit" disabled={disabled}>{t('继续原帖', 'Continue in original thread')}</button>
        <button type="button" disabled={disabled} onClick={() => setOpen(false)}>{t('取消', 'Cancel')}</button>
      </div>
    </form> : <button type="button" disabled={disabled} onClick={() => setOpen(true)}>
      {t('继续原帖', 'Continue in original thread')}
    </button>}
  </div>;
}

function RetryReply({ project, agents, reply, name, targets, commit, disabled, check }: Pick<RoomProps, 'project' | 'agents' | 'commit'> & {
  reply: CollabProject['tasks'][number]; name: string; targets: string[]; disabled: boolean; check: boolean;
}) {
  const [chosen, select] = useState('');
  const [verified, verify] = useState(false);
  const [switched, confirm] = useState(false);
  const alternatives = agents.filter(agent => agent.online && !targets.includes(agent.id) && (!reply.webSearch || agent.webSearch));
  const current = agents.find(agent => agent.id === (reply.roomBotId ?? reply.targetDeviceId));
  const target = chosen ? alternatives.find(a => a.id === chosen) : current;
  return <div className="room-retry">
    {check && <label><input type="checkbox" checked={verified} onChange={e => verify(e.target.checked)} />
      {t('已核对原会话，确认可以重试', 'I checked the conversation and can retry safely')}</label>}
    {alternatives.length > 0 && <select aria-label={t('切换回复成员', 'Switch responder')} value={chosen}
      onChange={e => { select(e.target.value); confirm(false); }}>
      <option value="">{name} · {t('原成员', 'Original')}</option>
      {alternatives.map(a => {
        const label = a.roomName || a.name;
        const duplicate = name === label || alternatives.some(b => b.id !== a.id && (b.roomName || b.name) === label);
        return <option key={a.id} value={a.id}>{duplicate ? label + ' · ' + a.id : label}</option>;
      })}
    </select>}
    {chosen && <label><input type="checkbox" checked={switched} onChange={e => confirm(e.target.checked)} />
      {t('允许把原帖及其附件交给所选成员', 'Share the original request and attachments with the selected agent')}</label>}
    <button type="button" disabled={disabled || !target?.online || (check && !verified) || (!!chosen && !switched)}
      onClick={() => void commit('collab.room.retry', { projectId: project.id, messageId: reply.roomMessageId, taskId: reply.id,
        expectedAt: reply.updatedAt, ...(check && { confirmDelivery: verified }), ...(chosen && { targetId: chosen, confirmSwitch: switched }) })}>
      {chosen ? t('切换并重试', 'Switch and retry') : t('只重试这条回复', 'Retry this reply')}</button>
    {!target?.online && <p>{t('请先检查通道或选择在线成员。', 'Check this channel or choose an online agent.')}</p>}
  </div>;
}

function RoomConversation({ replyOptions, project, space, agents, online = true, busy, canApproveRoomTools = false, canContinueCourt = false, viewerId, memberName, loadPatch, commit, assign, configure, connectPersonal, openRun, useAttachment, request, requestedMention, requestedMessage, messageOpened, researchPanel }: RoomProps) {
  const draftKey = viewerId ? JSON.stringify(['aianywhere.room.draft', viewerId, project.id, space?.id ?? '']) : '';
  const persistentDraft = !!draftKey && !space && isResearchProject(project);
  const [text, setDraftText] = useState(() => {
    if (persistentDraft) { try { return readResearchDraft(draftKey).text; } catch { /* Try the existing session draft. */ } }
    try { return (draftKey && window.sessionStorage?.getItem(draftKey)) || ''; } catch { return ''; }
  });
  function setText(next: string) {
    setDraftText(next);
    if (!draftKey) return;
    try {
      if (persistentDraft) writeResearchDraft(draftKey, next);
      else if (next) window.sessionStorage?.setItem(draftKey, next);
      else window.sessionStorage?.removeItem(draftKey);
    } catch { /* Storage may be unavailable in private browsing. */ }
  }
  useEffect(() => {
    if (!persistentDraft) return;
    const sync = () => {
      try {
        const saved = readResearchDraft(draftKey);
        if (window.localStorage.getItem(draftKey) === null && saved.text) writeResearchDraft(draftKey, saved.text);
        setDraftText(saved.text);
      } catch { /* Keep the current editor if storage is unavailable. */ }
    };
    const changed = (event: StorageEvent) => { if (event.key === draftKey || event.key === null) sync(); };
    const localChange = (event: Event) => { if ((event as CustomEvent<string>).detail === draftKey) sync(); };
    sync();
    window.addEventListener('storage', changed);
    window.addEventListener(researchDraftChanged, localChange);
    return () => {
      window.removeEventListener('storage', changed);
      window.removeEventListener(researchDraftChanged, localChange);
    };
  }, [draftKey, persistentDraft]);
  const [attachments, setAttachments] = useState<RoomAttachment[]>([]);
  const [uploading, setUploading] = useState(false);
  const attachmentAccess = useRoomAttachmentAccess(project.id, request);
  const [browsingFiles, setBrowsingFiles] = useState(false);
  const historyButton = useRef<HTMLButtonElement>(null);
  const historyId = useId();
  const [selected, setSelected] = useState<string[]>([]);
  const [webSearch, setWebSearch] = useState(false);
  const [showPeople, setShowPeople] = useState(false);
  const peopleId = useId();
  const peoplePanel = useRef<HTMLElement>(null);
  const [showShortcuts, setShowShortcuts] = useState(false);
  const shortcutButton = useRef<HTMLButtonElement>(null);
  const shortcutsId = useId();
  const [publishing, setPublishing] = useState(false);
  const publishButton = useRef<HTMLButtonElement>(null);
  const [sending, setSending] = useState(false);
  const [draft, setDraft] = useState<ReturnType<typeof roomMentionDraft>>(null);
  const [activeChoice, setActiveChoice] = useState(0);
  const sent = useRef({ signature: '', id: '', at: 0 });
  const sendPlane = useSendPlane();
  const latestFlight = useRef<{ id: string; motion: ReturnType<typeof sendPlane.launch> } | null>(null);
  const showArrival = useCallback((node: HTMLDivElement | null) => {
    if (node) latestFlight.current?.motion.arrive(node);
  }, []);
  const input = useRef<HTMLTextAreaElement>(null);
  useEffect(() => {
    if (!researchPanel || !persistentDraft || busy || sending || viewerId !== researchPanel.accountId) return;
    const { origin, channel, accountId } = researchPanel;
    const post = (type: string, fields: Record<string, string> = {}) =>
      window.parent.postMessage({ type, channel, accountId, ...fields }, origin);
    const receive = (event: MessageEvent) => {
      if (event.source !== window.parent || event.origin !== origin || event.data?.type !== RESEARCH_QUOTE ||
        event.data.channel !== channel || event.data.accountId !== accountId) return;
      const quote = parseResearchQuote(event.data.quote);
      if (!quote) return;
      try {
        setDraftText(appendResearchQuote(draftKey, quote));
        setBrowsingFiles(false); setPublishing(false); setShowShortcuts(false); setDraft(null);
        requestAnimationFrame(() => { input.current?.focus(); input.current?.setSelectionRange(input.current.value.length, input.current.value.length); });
        post(RESEARCH_ACK, { id: quote.id });
      } catch (error) {
        post(RESEARCH_ERROR, { id: quote.id, message: error instanceof Error && error.message === 'draft_too_long'
          ? t(`草稿连同引用最多 ${COLLAB_ROOM_MAX_TEXT} 字，请缩短草稿或选文。`, `Draft and quote must fit within ${COLLAB_ROOM_MAX_TEXT} characters.`)
          : t('无法保存引用，请检查浏览器存储后重试。', 'Could not save the quote. Check browser storage and retry.') });
      }
    };
    window.addEventListener('message', receive);
    const ready = () => post(RESEARCH_READY);
    ready();
    const timer = window.setInterval(ready, 2000);
    return () => { window.removeEventListener('message', receive); window.clearInterval(timer); };
  }, [draftKey, researchPanel?.channel, researchPanel?.origin, researchPanel?.accountId, persistentDraft, viewerId, busy, sending]);
  const handledMention = useRef<RoomProps['requestedMention']>(undefined);
  const timeline = useRef<HTMLDivElement>(null);
  const pinned = useRef(true);
  const previousScrollTop = useRef(0);
  const prependAnchor = useRef<{ element: HTMLElement; top: number } | null>(null);
  const [jumpTarget, setJumpTarget] = useState<string>();
  const [firstThreadId, setFirstThreadId] = useState<string>();
  const composing = useRef(false);
  const hintId = useId();
  const listId = useId();
  const choices = draft ? agents.filter(agent => matchesQuery(agent, draft.query)) : [];
  const activeOption = choices[activeChoice] ?? choices[0];
  const messages = useMemo(() => (project.roomMessages ?? []).filter(message => message.workspaceId === space?.id), [project.roomMessages, space?.id]);
  const receiptBatch = useRef('');
  useEffect(() => {
    if (!online) { receiptBatch.current = ''; return; }
    if (!request || !viewerId) return;
    const ids = messages.filter(message => message.authorId !== viewerId && !message.targetDeviceIds.length &&
      !message.publicationId && !message.receivedAt).map(message => message.id);
    if (!ids.length) { receiptBatch.current = ''; return; }
    const batch = ids.join(',');
    if (receiptBatch.current === batch) return;
    receiptBatch.current = batch;
    void request('collab.room.received', { projectId: project.id, workspaceId: space?.id, messageIds: ids })
      .catch(() => { if (receiptBatch.current === batch) receiptBatch.current = ''; });
  }, [messages, online, project.id, request, space?.id, viewerId]);
  const recentStart = Math.max(0, messages.length - roomPageSize);
  // The relay trims its oldest messages. Keep the remaining history visible if the anchor expires.
  const start = firstThreadId
    ? Math.max(0, Math.min(recentStart, messages.findIndex(message => message.id === firstThreadId)))
    : recentStart;
  const { replies, paletteSlots } = useMemo(() => {
    const messageIds = new Set(messages.map(message => message.id));
    const byThread = new Map<string, CollabProject['tasks']>();
    const replyIds = new Set<string>();
    const botNames = new Map(project.bots?.map(bot => [bot.id, bot.name]));
    for (const task of project.tasks) {
      if (!task.roomMessageId || !messageIds.has(task.roomMessageId)) continue;
      const thread = byThread.get(task.roomMessageId);
      // Add duties to old reply headers only for the same Bot and its original office name.
      const name = task.roomBotId && botNames.get(task.roomBotId);
      let reply = name && task.roomAgentName && task.roomAgentName === threeProvincesShortName(name)
        ? { ...task, roomAgentName: name } : task;
      if (reply.status === 'completed' && reply.result === legacyEmptyReply) reply = { ...reply, status: 'failed' };
      if (thread) thread.push(reply);
      else byThread.set(task.roomMessageId, [reply]);
      replyIds.add(roomReplyAuthorId(task));
    }
    const memberIds = project.members.map(member => member.deviceId).concat(project.bots?.map(bot => bot.id) ?? []);
    return { replies: byThread, paletteSlots: roomReplySlots(memberIds, replyIds) };
  }, [messages, project.tasks, project.members, project.bots]);
  const appearance = useSyncExternalStore(subscribeAppearance, getAppearance, getAppearance);
  const palette = useSyncExternalStore(subscribeAppearance, getPalette, getPalette);
  const theme = useSyncExternalStore(subscribeAppearance, getAppearanceColors, getAppearanceColors);
  const replyStyles = useMemo(() => new Map([...paletteSlots].map(([id, slot]) => {
    const colors = roomAssistantReplyColors(slot, appearance, palette, theme);
    const style = Object.fromEntries(Object.entries(colors).map(([role, value]) => ['--reply-' + role, value]));
    return [id, style as CSSProperties];
  })), [paletteSlots, appearance, palette, theme]);
  const coordinatorId = project.coordinatorId;
  const coordinatorRoom = !space && !researchPanel && effectiveCoordinatorRoom(project);
  const courtWorkflow = coordinatorRoom && project.coordinatorRoom?.template === 'three-provinces' &&
    coordinatorRoom.leadId === project.coordinatorRoom.leadBotId;
  const managed = !!courtWorkflow && project.coordinatorRoom?.managed === true;
  const roomTitle = space?.name ?? (project.coordinatorRoom?.template === 'three-provinces' || isResearchProject(project)
    ? project.name : coordinatorRoom ? t('总指挥聊天室', 'Coordinator room') : t('共同聊天室', 'Shared chat'));
  let mentions: string[] = [];
  let problem = '';
  try {
    mentions = resolveRoomMentions(text, agents);
  } catch (error) {
    const reason = error instanceof Error ? error.message : '';
    problem = reason === 'collab_mention_ambiguous'
      ? t('有多个成员符合这个名称。请用提及菜单选择具体成员。', 'Several members match this name. Choose one from the mention menu.')
      : reason === 'collab_mention_unknown'
        ? t('没有找到被提及的项目成员。请检查名称或从提及菜单中选择。', 'A mentioned member was not found. Check the name or use the mention menu.')
        : t('成员名称格式有误。请用 @[成员名] 或从提及菜单中选择。', 'Use @[member name] or choose from the mention menu.');
  }
  const invited = [...new Set([...selected, ...mentions])];
  const targets = agents.filter(agent => invited.includes(agent.id));
  const filesOnly = attachments.length > 0 && !text.trim();
  const defaults = space?.agentId ? agents.filter(agent => agent.id === space.agentId) : defaultRoomResponders(agents, COLLAB_ROOM_MAX_TARGETS, project.roomResponderIds);
  if (coordinatorRoom && !defaults.length && !invited.length && !filesOnly && !problem) {
    problem = t('总指挥的运行节点不可用，请检查项目成员配置。', 'The coordinator’s runtime is unavailable. Check the project members.');
  }
  const autoTargets = invited.length || filesOnly || problem ? [] : defaults;
  const recipients = invited.length ? targets : autoTargets;
  const autoNames = autoTargets.map(agent => agent.name).join(t('、', ', '));
  const modelApiRoutes = new Set(agents.filter(agent => agent.id.startsWith('api:') && !agent.runtime.startsWith('botark-')).map(agent => agent.id));
  const usesApi = recipients.some(agent => modelApiRoutes.has(agent.bot?.routeId ?? agent.id));
  const mayDelegateToApi = coordinatorRoom && autoTargets.length > 0 && agents.some(agent =>
    coordinatorRoom.workerBotIds.includes(agent.id) && agent.bot && modelApiRoutes.has(agent.bot.routeId));
  const devices = agents.filter(agent => !agent.bot && !agent.id.startsWith('api:'));
  const channels = agents.filter(agent => agent.id.startsWith('api:'));
  const rosterGroups = [
    { id: 'bots', label: 'Bots', agents: agents.filter(agent => agent.bot) },
    { id: 'devices', label: t('设备', 'Devices'), agents: devices },
    { id: 'channels', label: t('API 与 BotArk', 'API and BotArk'), agents: channels },
  ];
  const shortcutWorker = devices.find(agent => agent.online);
  const shortcuts: PromptChip[] = [
    { id: 'compare', label: t('对比方案', 'Compare options'), prompt: t('请各位从不同视角分析利弊并给出推荐方案：', 'Compare pros and cons from different angles and suggest a recommendation: ') },
    { id: 'plan', label: t('分工计划', 'Action plan'), prompt: t('请整理当前进展、关键风险与下一步行动计划：', 'Summarize progress, key risks, and next concrete action items: ') },
  ];
  if (shortcutWorker) shortcuts.push({
    id: 'worker', label: t(`@${shortcutWorker.name} 检查`, `Ask @${shortcutWorker.name}`),
    prompt: `@[${shortcutWorker.id}] ` + t('请检查仓库实现并验证：', 'Please inspect the codebase and verify: '),
  });
  if (invited.length > COLLAB_ROOM_MAX_TARGETS) problem = t(`一条消息最多邀请 ${COLLAB_ROOM_MAX_TARGETS} 个成员。`, `Invite up to ${COLLAB_ROOM_MAX_TARGETS} members per message.`);
  // The relay requires an explicit search recipient; workspace-bound agents also qualify.
  const searchRecipients = invited.length ? targets : space?.agentId && text.trim() ? autoTargets : [];
  const searchAvailable = !problem && targets.length === invited.length && searchRecipients.length > 0 && searchRecipients.every(agent => agent.webSearch);
  const hasSearchAgent = agents.some(agent => agent.webSearch);
  const searchHintId = useId();
  const unsupported = recipients.filter(agent => !agent.webSearch);
  const searchHint = !hasSearchAgent ? t('当前项目没有可联网的 Agent', 'No search-capable agent in this project')
    : problem || targets.length !== invited.length ? t('请先检查提及的成员', 'Check the mentioned agents first')
    : unsupported.length === 1 ? t(`${unsupported[0].name} 不支持联网`, `${unsupported[0].name} cannot search the web`)
    : unsupported.length ? t(`${unsupported.length} 位接收者不支持联网`, `${unsupported.length} recipients cannot search the web`)
    : t('请指定支持联网的 Agent', 'Choose a search-capable agent');
  function openSearchRoster() {
    setShowPeople(true);
    requestAnimationFrame(() => {
      const panel = peoplePanel.current;
      const choice = panel?.querySelector<HTMLButtonElement>('[data-search-agent]:not(:disabled)');
      if (choice) {
        const group = choice.closest('details');
        if (group) group.open = true;
      }
      (choice ?? panel?.querySelector('h3'))?.focus();
    });
  }
  const canSend = !busy && !sending && !uploading && (!!text.trim() || filesOnly) && !problem && targets.length === invited.length;
  useLayoutEffect(() => {
    const pane = timeline.current;
    if (!pane || browsingFiles) return;
    if (jumpTarget) {
      const original = document.getElementById(historyId + '-message-' + jumpTarget);
      if (original) {
        requestAnimationFrame(() => {
          original.focus({ preventScroll: true });
          original.scrollIntoView?.({ block: 'center' });
        });
      }
      setJumpTarget(undefined);
    } else if (prependAnchor.current) {
      const { element, top } = prependAnchor.current;
      pane.scrollTop += element.getBoundingClientRect().top - top;
      prependAnchor.current = null;
    } else if (pinned.current) pane.scrollTop = pane.scrollHeight;
    previousScrollTop.current = pane.scrollTop;
  }, [jumpTarget, start, project.roomMessages, project.tasks, project.publications, browsingFiles, historyId]);

  function loadOlder() {
    const first = timeline.current?.querySelector<HTMLElement>('.room-thread');
    if (!start || !first || prependAnchor.current) return;
    prependAnchor.current = { element: first, top: first.getBoundingClientRect().top };
    pinned.current = false;
    setFirstThreadId(messages[Math.max(0, start - roomPageSize)].id);
  }

  async function send(event: FormEvent) {
    event.preventDefault();
    if (!canSend) return;
    const payload = { projectId: project.id, text, targetDeviceIds: invited, ...(webSearch && searchAvailable && { webSearch: true }),
      ...(attachments.length > 0 && { attachmentIds: attachments.map(file => file.id) }) };
    const signature = JSON.stringify(payload);
    if (sent.current.signature !== signature) sent.current = { signature, id: crypto.randomUUID(), at: Date.now() };
    const flight = sendPlane.launch(text);
    latestFlight.current = { id: sent.current.id, motion: flight };
    setSending(true);
    const result = await commit('collab.room.send', { ...payload, messageId: sent.current.id, clientSentAt: sent.current.at });
    setSending(false);
    if (result) {
      flight.confirm();
      setText(''); setAttachments([]); setSelected([]); setWebSearch(false); setDraft(null); setShowShortcuts(false); sent.current.signature = ''; pinned.current = true;
      setFirstThreadId(undefined);
      if (timeline.current) timeline.current.scrollTop = timeline.current.scrollHeight;
      input.current?.focus();
    } else flight.fail();
  }

  function toggleAgent(id: string) {
    setWebSearch(false);
    setSelected(values => values.includes(id) ? values.filter(value => value !== id) : [...values, id]);
  }

  function closeHistory(messageId?: string) {
    setBrowsingFiles(false);
    if (messageId) {
      pinned.current = false;
      const index = messages.findIndex(message => message.id === messageId);
      if (index >= 0) setFirstThreadId(messages[Math.min(index, start)].id);
      setJumpTarget(messageId);
    } else requestAnimationFrame(() => historyButton.current?.focus());
  }

  useEffect(() => {
    if (requestedMessage) {
      closeHistory(requestedMessage.id);
      messageOpened?.();
    }
  }, [requestedMessage]);

  function mentionAtCaret(field: HTMLTextAreaElement) {
    const start = field.selectionStart ?? field.value.length;
    const range = start === (field.selectionEnd ?? start) ? roomMentionDraft(field.value, start) : null;
    // Once prose follows a finished name, an explicit picker opens at the caret.
    if (range && /\s/u.test(range.query) && !agents.some(agent => matchesQuery(agent, range.query))) return null;
    return range;
  }

  function updateDraft(field: HTMLTextAreaElement) {
    setDraft(mentionAtCaret(field));
    setActiveChoice(0);
  }

  function openPicker() {
    const field = input.current;
    if (!field) return;
    const start = field.selectionStart ?? text.length;
    const end = field.selectionEnd ?? start;
    const partial = mentionAtCaret(field);
    setShowShortcuts(false);
    field.focus();
    setDraft({ start: partial?.start ?? start, end, query: '' });
    setActiveChoice(0);
  }

  function insertMention(agent: RoomAgent, range = draft) {
    const field = input.current;
    if (!field || !range) return;
    const id = agent.id;
    let label = id;
    if (!/[\]\r\n]/.test(agent.name) && !agent.name.endsWith(' · ' + id.replace(/^api:/, '').slice(0, 8))) {
      try {
        if (resolveRoomMentions(`@[${agent.name}]`, agents)[0] === id) label = agent.name;
      } catch { /* Duplicate names require an exact route ID. */ }
    }
    const { start, end } = range;
    const prefix = start && !/\s/.test(text[start - 1]) ? ' ' : '';
    const insertion = prefix + `@[${label}] `;
    const next = text.slice(0, start) + insertion + text.slice(end);
    if (next.length > COLLAB_ROOM_MAX_TEXT) return;
    setText(next); setDraft(null);
    field.focus();
    requestAnimationFrame(() => field.setSelectionRange(start + insertion.length, start + insertion.length));
  }

  useEffect(() => {
    const field = input.current;
    if (!field || sending || !requestedMention || handledMention.current === requestedMention) return;
    const agent = agents.find(item => item.id === requestedMention.id);
    if (!agent) return;
    handledMention.current = requestedMention;
    const end = field.value.length;
    insertMention(agent, { start: end, end, query: '' });
  }, [requestedMention, agents, sending, browsingFiles, publishing]);

  function insertDiagram() {
    const field = input.current;
    if (!field) return;
    const sample = '\n```mermaid\nflowchart LR\n  A[' + t('分配任务', 'Assign') + '] --> B[' + t('实现', 'Implement') + '] --> C[' + t('复查', 'Review') + ']\n```\n';
    const start = field.selectionStart, end = field.selectionEnd;
    const next = text.slice(0, start) + sample + text.slice(end);
    if (next.length > COLLAB_ROOM_MAX_TEXT) return;
    setText(next); setShowShortcuts(false); field.focus();
    requestAnimationFrame(() => field.setSelectionRange(start + sample.length, start + sample.length));
  }

  const [messageMenu, setMessageMenu] = useState<RoomMenuTarget | null>(null);
  const [menuStatus, setMenuStatus] = useState('');
  const closeMessageMenu = useCallback(() => setMessageMenu(null), []);
  useEffect(() => {
    if (!menuStatus) return;
    const timer = window.setTimeout(() => setMenuStatus(''), 4000);
    return () => window.clearTimeout(timer);
  }, [menuStatus]);
  function openMessageMenu(event: MouseEvent<HTMLElement>, message: typeof messages[number], author: string, content: string, deviceId?: string) {
    const discussion = [message.authorName + '\n' + message.text];
    for (const reply of replies.get(message.id) ?? []) {
      const result = managedVerdict(reply) ?? reply.result;
      if (result) discussion.push((reply.roomAgentName || memberName?.(reply.targetDeviceId || '') || 'Agent') + '\n' + result);
    }
    const target = roomMenuTarget(event, author, content, discussion.join('\n\n'), deviceId);
    if (target) { setMenuStatus(''); setMessageMenu(target); }
  }
  async function copyRoomText(value: string) {
    try { await navigator.clipboard.writeText(value); setMenuStatus(t('已复制。', 'Copied.')); }
    catch { setMenuStatus(t('复制失败，请检查浏览器的剪贴板权限。', 'Copy failed. Check clipboard access.')); }
  }
  function quoteRoomText() {
    if (!messageMenu) return;
    const next = appendMessageQuote(text, messageMenu);
    if (next.length > COLLAB_ROOM_MAX_TEXT) {
      setMenuStatus(t('引用后会超过草稿字数上限，请缩短选文。', 'The excerpt exceeds the draft limit. Select a shorter passage.'));
      return;
    }
    setText(next);
    requestAnimationFrame(() => { input.current?.focus(); input.current?.setSelectionRange(next.length, next.length); });
  }
  return <section className="project-room" aria-label={t('项目聊天室', 'Project chat room')}>
    {messageMenu && <RoomMessageMenu target={messageMenu} close={closeMessageMenu} copy={copyRoomText} quote={quoteRoomText}
      canQuote={!sending && !publishing && !browsingFiles}
      assign={assign ? () => assign(messageMenu.excerpt, messageMenu.deviceId) : undefined} />}
    <div className={'room-conversation' + (browsingFiles ? ' room-browsing-files' : '')}>
      <header className="room-heading"><div><span className="room-hash" aria-hidden="true">#</span>
        <h3>{roomTitle}</h3></div>
        <div className="room-header-actions">{!coordinatorRoom && <button type="button" ref={publishButton} disabled={publishing || busy || sending || uploading}
          aria-expanded={publishing && !browsingFiles} onClick={() => { setBrowsingFiles(false); setPublishing(true); }}>{t('发布任务', 'Publish task')}</button>}
          <button type="button" ref={historyButton} aria-expanded={browsingFiles} aria-controls={browsingFiles ? historyId : undefined}
            onClick={() => browsingFiles ? closeHistory() : setBrowsingFiles(true)}>{t('附件历史', 'Attachment history')}</button>
          <button type="button" className="room-show-people" aria-expanded={showPeople} aria-controls={peopleId} onClick={() => setShowPeople(!showPeople)}>
            {t('参与 Agent', 'Agents')} · {agents.length}</button></div>
      </header>
      {menuStatus && <p role="status" className="room-menu-status">{menuStatus}</p>}
      {browsingFiles && <RoomAttachmentHistory id={historyId} messages={messages} access={attachmentAccess}
        jump={closeHistory} close={() => closeHistory()} useInTask={useAttachment} />}
      <div ref={timeline} className="room-history" role="log" aria-label={t('讨论记录', 'Conversation history')} aria-live="polite"
        onScroll={event => {
          const el = event.currentTarget;
          const scrollingUp = el.scrollTop < previousScrollTop.current;
          previousScrollTop.current = el.scrollTop;
          const atBottom = el.scrollHeight - el.clientHeight - el.scrollTop < 54;
          if (pinned.current && !atBottom) setFirstThreadId(messages[start]?.id);
          if (!pinned.current && atBottom) setFirstThreadId(undefined);
          pinned.current = atBottom;
          if (scrollingUp && !atBottom && el.scrollTop < 64) loadOlder();
        }}>
        {start > 0 && <button className="room-load-older" type="button" onClick={loadOlder}>
          {t('加载较早消息', 'Load earlier messages')}</button>}
        {!messages.length && <div className="room-empty"><span aria-hidden="true">#</span>
          <h4>{courtWorkflow ? t('交给三省六部的第一项任务', 'Give the team its first task') : coordinatorRoom ? t('把第一项任务交给总指挥', 'Give the coordinator your first task') : t('开始项目讨论', 'Start the discussion')}</h4>
          <p>{courtWorkflow ? t('写下目标，中书省起草，门下省复核。尚书省跟进修订、派工与汇总。只想找一个角色时，直接 @ 它。', 'Describe your goal. The Secretariat drafts a plan and the Chancellery reviews it. The coordinator follows up on revisions, assignments, and results. Use @ to ask one role directly.')
            : coordinatorRoom ? t('写下目标和要求，执行 Bot 的回报和总指挥的汇总都会出现在这条消息下。', 'Describe your goal and requirements. Worker replies and the coordinator’s summary appear under your message.')
            : t('发条消息给项目成员，或选择 Agent 邀请它们一起回答。', 'Message the team or invite an agent to reply.')}</p>
          {!coordinatorRoom && !!agents.length && <div className="room-empty-overview">
            {!!devices.length && <span>{t('在线设备', 'Devices online')} {devices.filter(agent => agent.online).length}/{devices.length}</span>}
            {!!channels.length && <span>{t('连接通道', 'Connected channels')} {channels.length}</span>}
          </div>}
          {!coordinatorRoom && !publishing && <button type="button" className="room-empty-shortcuts" disabled={sending} onClick={() => {
            setShowShortcuts(true);
            requestAnimationFrame(() => shortcutButton.current?.focus());
          }}>{t('打开快捷指令', 'Open shortcuts')}</button>}
        </div>}
        {messages.slice(start).map(message => {
          const publication = message.publicationId && project.publications?.find(item => item.id === message.publicationId);
          if (publication) return <article key={message.id} id={historyId + '-message-' + message.id} tabIndex={-1} className="room-thread"><PublicationCard projectId={project.id} publication={publication}
            tasks={project.tasks.filter(task => task.publicationId === publication.id)} viewerId={viewerId}
            name={memberName ?? (id => agents.find(agent => agent.id === id)?.name || id)} busy={busy} commit={commit} loadPatch={loadPatch}
            attachmentAccess={attachmentAccess} openRun={openRun ? section => openRun(publication.id, section) : undefined} /></article>;
          const ownMessage = !!viewerId && message.authorId === viewerId;
          const thread = replies.get(message.id) ?? [];
          const receipt = managedRound(thread);
          const dispatch = canContinueCourt && courtWorkflow ? thread.filter(task => task.roomCourtStage === 'dispatch').at(-1) : undefined;
          const continuation = courtContinuation(thread, dispatch);
          const content = <>{message.text.trim() && <div className="progress-markdown"><MessageMarkdown text={message.text} highlightCode /></div>}
            {!!message.attachments?.length && <RoomAttachmentList files={message.attachments} access={attachmentAccess} useInTask={useAttachment} />}</>;
          return <article className="room-thread" key={message.id} id={historyId + '-message-' + message.id} tabIndex={-1}>
          <div className={ownMessage ? 'room-post room-post-outgoing' : 'room-post'} ref={latestFlight.current?.id === message.id ? showArrival : undefined} tabIndex={message.text ? 0 : undefined}
            onContextMenu={event => openMessageMenu(event, message, message.authorName, message.text)}>
            <span className="room-avatar human" aria-hidden="true">{[...message.authorName][0]}</span>
            <div className="room-post-body"><div className="room-byline"><strong>{message.authorName}</strong>
              <time dateTime={new Date(message.createdAt).toISOString()}>{timeFormat.format(message.createdAt)}</time>
              {assign && message.text.trim() && <button type="button" className="room-assign" onClick={() => assign(message.text)}>{t('分配为任务', 'Create task')}</button>}</div>
              {ownMessage ? <div className="room-outgoing-content">{content}
                <MessageReceipt received={!!message.receivedAt} state={roomReceiptPhase(thread, !!message.receivedAt)} />
              </div> : content}
            </div>
          </div>
          <RoomThreadReceipt targets={message.targetDeviceIds ?? []} replies={thread} managed={receipt}>
            {receipt?.accepted && <ManagedDelivery run={receipt} project={project} title={message.text}
              access={online ? attachmentAccess : undefined} loadPatch={online ? loadPatch : undefined} />}
          </RoomThreadReceipt>
          {thread.map((reply, index) => {
            const waitingForInputs = reply.status === 'queued' && reply.roomSummaryTaskIds?.some(id =>
              thread.some(task => task.id === id && (task.status === 'queued' || task.status === 'running')));
            const agent = agents.find(item => item.id === (reply.roomBotId ?? reply.targetDeviceId));
            const name = reply.roomManaged?.systemSummaryCause ? t('系统', 'System')
              : (reply.roomBotId && reply.roomAgentName) || agent?.name || reply.roomAgentName || reply.targetDeviceId || 'Agent';
            const parentName = reply.roomParentTaskId && thread.find(task => task.id === reply.roomParentTaskId)?.roomAgentName;
            const caller = parentName && reply.roomCallerName && threeProvincesShortName(parentName) === reply.roomCallerName
              ? parentName : reply.roomCallerName || 'Agent';
            const approval = reply.status === 'running' && reply.approval?.decision === null ? reply.approval : undefined;
            const round = reply.roomCourtRun ?? 1;
            const role = managedRole(reply) ?? (reply.roomSummaryTaskIds && t('汇总', 'Summary'));
            const verdict = managedVerdict(reply);
            const result = verdict ?? reply.result;
            const retry = reply.roomRetries?.at(-1);
            return <Fragment key={reply.id}>
            {round > 1 && round !== (thread[index - 1]?.roomCourtRun ?? 1) && <p className="room-court-round">
              {t(`继续原帖 · 第 ${round} 轮`, `Original thread · Round ${round}`)}
            </p>}
            <div className="room-post room-response" data-assistant-reply="" style={replyStyles.get(roomReplyAuthorId(reply))}
              tabIndex={result ? 0 : undefined}
              onContextMenu={event => openMessageMenu(event, message, name, result, reply.targetDeviceId ?? undefined)}>
              <span className="room-avatar agent" aria-hidden="true">{[...name][0]}</span>
              <div className="room-post-body"><div className="room-byline"><strong>{name}</strong>
                {reply.roomCourtStage ? <span className="room-role">{{ draft: reply.roomCourtRevision ? t('修订', 'Revision') : t('起草', 'Draft'),
                  review: reply.roomCourtRevision ? t('复审', 'Re-review') : t('复核', 'Review'),
                  dispatch: t('调度', 'Dispatch') }[reply.roomCourtStage]}</span>
                  : role && <span className="room-role">{role}</span>}
                <time dateTime={new Date(reply.updatedAt).toISOString()}>{timeFormat.format(reply.updatedAt)}</time>
                {result && <button type="button" className="room-reply-more" aria-label={t(`${name} 的消息操作`, `Actions for ${name}'s reply`)}
                  aria-haspopup="menu" aria-expanded={messageMenu?.element.dataset.replyMenu === reply.id}
                  data-reply-menu={reply.id} onClick={event => openMessageMenu(event, message, name, result, reply.targetDeviceId ?? undefined)}>⋯</button>}</div>
                {reply.roomParentTaskId && !reply.roomManaged && <div className="room-invitation"><strong>{reply.roomReturnForTaskId
                  ? t(`${caller} 回传给 ${name}`, `${caller} returned this to ${name}`)
                  : t(`由 ${caller} 邀请`, `Invited by ${caller}`)}</strong>
                  <span>{reply.instructions}</span></div>}
                {verdict ? <p className={reply.roomManaged?.verdict === 'blocked' ? 'collab-error' : 'collab-meta'}>{verdict}</p>
                  : reply.status === 'completed' ? <div className="progress-markdown"><MessageMarkdown text={reply.result} highlightCode /></div>
                  : reply.status === 'failed' ? <p className="collab-error">{t('回复失败', 'Reply failed')} · {roomReplyError(reply.result, agent?.runtime)}</p>
                  : null}
                {replyOptions?.[reply.id] &&
                  <RetryReply key={reply.updatedAt} check={replyOptions[reply.id] === 'confirm'} project={project} agents={agents} reply={reply} name={name}
                    targets={message.targetDeviceIds} commit={commit} disabled={busy || !online} />}
                {retry && <div className="collab-meta">{t('原帖重试', 'Retried in thread')} · {retry.name === name
                  ? name : retry.name + ' → ' + name}</div>}
                {reply.handover && <Handover value={reply.handover} name={id => memberName?.(id) || id} />}
                {reply.roomManaged?.phase === 'summary' && !!reply.roomManaged.checklist?.length &&
                  <AcceptanceChecklist items={reply.roomManaged.checklist} />}
                {!!reply.publicationArtifacts?.length && (reply.roomManaged?.phase === 'work' && !receipt?.workers.includes(reply)
                  ? <details className="managed-previous"><summary>{t('历史交付', 'Earlier files')}</summary>
                      <RoomAttachmentList files={reply.publicationArtifacts} access={attachmentAccess} />
                    </details>
                  : !(receipt?.accepted && receipt.workers.includes(reply)) &&
                    <RoomAttachmentList files={reply.publicationArtifacts} access={attachmentAccess} />)}
                {reply.artifactIssue && <p className="collab-error">{t('成果文件未完整送达', 'Incomplete delivery')} · {reply.artifactIssue}</p>}
                {reply.roomManaged?.phase === 'office' && reply.roomManaged.verdict === 'blocked' && !reply.roomDispatchIssue &&
                  <p className="collab-error">{t('托管受阻', 'Blocked')} · {reply.roomManaged.reason}</p>}
                {reply.roomDispatchIssue && <p className="collab-error">{{
                  collab_room_busy: t('当前分工队列已满，请稍后重新发送任务。', 'The room queue is full. Send your task again in a moment.'),
                  collab_room_worker_unavailable: t('指定的执行 Bot 当前不可用，任务尚未派出。', 'An assigned worker is unavailable. The task has not been dispatched.'),
                  collab_room_revision_unavailable: t('自动修订未启动，原执行节点当前不可用。', 'The original worker is unavailable. Automatic revision did not start.'),
                  collab_room_invalid_assignment: t('总指挥的派单格式有误，本轮任务尚未派出。可以请总指挥重新分配。', 'The coordinator’s assignment was invalid. Ask it to assign the work again.'),
                }[reply.roomDispatchIssue]}</p>}
                {waitingForInputs ? <p className="collab-meta">{reply.roomCourtStage === 'review' ? (reply.roomCourtRevision
                  ? t('等待中书省修订稿', 'Waiting for the revised draft') : t('等待中书省草案', 'Waiting for the draft'))
                  : reply.roomCourtStage === 'dispatch' ? t('等待门下省审议', 'Waiting for the review')
                  : reply.roomManaged?.phase === 'summary' ? t('等待验收结果', 'Waiting for acceptance')
                  : t('等待执行 Bot 回报', 'Waiting for worker results')}</p>
                  : <RoomReplyProgress task={reply} sentAt={message.createdAt} clientSentAt={message.clientSentAt} canApproveRoomTools={canApproveRoomTools} />}
                {approval && canApproveRoomTools && <div className="collab-result room-tool-approval">
                  <h4>{t('工具请求', 'Tool request')}</h4>
                  <pre>{approval.summary}</pre>
                  <div className="collab-approval-actions">{(['allow', 'deny'] as const).map(decision =>
                    <button type="button" key={decision} disabled={busy || !online} onClick={() => void commit('collab.decideApproval', {
                      projectId: project.id, taskId: reply.id, approvalId: approval.id, decision,
                    })}>{decision === 'allow' ? t('允许一次', 'Allow once') : t('拒绝', 'Deny')}</button>)}</div>
                </div>}
              </div>
            </div></Fragment>;
          })}
          {receipt && <button type="button" className="managed-jump" onClick={event => {
            const panel = event.currentTarget.closest('.room-thread')?.querySelector<HTMLElement>('.managed-progress');
            pinned.current = false;
            panel?.focus({ preventScroll: true });
            panel?.scrollIntoView?.({ block: 'center' });
          }}>↑ {receipt.accepted ? t('查看本轮交付', 'View deliverables') : t('查看托管进度', 'View managed progress')}</button>}
          {continuation && <ContinueCourt key={continuation.dispatch.id} projectId={project.id} messageId={message.id}
            dispatchId={continuation.dispatch.id} requireNote={!!continuation.summary} managed={managed} disabled={busy || !online} commit={commit} />}
        </article>;
        })}
      </div>
      {courtWorkflow && !browsingFiles && !publishing && <div className="court-work-modes" role="group" aria-label={t('工作方式', 'Work mode')}>
        {canContinueCourt && <button type="button" aria-pressed={managed && !invited.length && !problem && !filesOnly}
          disabled={busy || sending || (managed && (!!mentions.length || !!problem))}
          title={managed ? t('直接发言即可托管，请先移除文中的 @ 点名。', 'Send without mentions to delegate automatically.') : t('在项目设置中开启总指挥托管', 'Enable managed mode in project settings')}
          onClick={() => {
            if (!managed) { configure?.(); return; }
            setSelected([]); setDraft(null); setShowShortcuts(false); input.current?.focus();
          }}>{t('自主托管', 'Autonomous')}{!managed && ' ↗'}</button>}
        <button type="button" ref={publishButton} disabled={busy || sending || uploading || !!attachments.length}
          title={attachments.length ? t('请先处理草稿附件', 'Resolve draft attachments first') : t('发布任务，确认方案后执行', 'Publish and confirm the plan before running')}
          onClick={() => setPublishing(true)}>{t('协作确认', 'Review plan')}</button>
        <button type="button" aria-pressed={!!invited.length} disabled={busy || sending || !agents.length} onClick={openPicker}>
          {t('@ 人工点名', '@ Choose agents')}
        </button>
      </div>}
      {publishing ? <PublicationForm projectId={project.id} busy={busy} commit={commit} initialGoal={courtWorkflow ? text : undefined}
        runOptions={coordinatorId || agents.some(agent => agent.publicationRead) ? { coordinatorId, agents: agents.filter(agent => !agent.bot), bots: project.bots,
          ...(coordinatorId && { coordinatorName: memberName?.(coordinatorId) || agents.find(agent => agent.id === coordinatorId)?.name || coordinatorId }) } : undefined}
        close={(published, id) => {
        setPublishing(false);
        if (published && id && openRun && (coordinatorId || agents.some(agent => agent.publicationRead))) { openRun(id); return; }
        if (published) { pinned.current = true; setFirstThreadId(undefined); }
        requestAnimationFrame(() => {
          if (published && timeline.current) timeline.current.scrollTop = timeline.current.scrollHeight;
          publishButton.current?.focus({ preventScroll: true });
        });
      }} /> : <form className="room-composer has-border-beam" onSubmit={send}>
        <ComposerBorderBeam running={online && [...replies.values()].some(thread => thread.some(task => task.status === 'running'))} />
        <div className="room-mention-field"><textarea ref={input} aria-label={t('群消息', 'Group message')} aria-invalid={!!problem} aria-describedby={problem ? hintId : undefined}
          aria-autocomplete="list" aria-controls={draft ? listId : undefined} aria-activedescendant={activeOption ? listId + '-' + activeOption.id : undefined}
          placeholder={coordinatorRoom ? t('把任务要求告诉总指挥…', 'Give the coordinator your task…')
            : t('发消息，输入 @成员名 邀请成员回复…', 'Message the project. Use @name to invite a member…')} rows={1}
          value={text} maxLength={COLLAB_ROOM_MAX_TEXT} readOnly={sending} onChange={event => {
            setText(event.currentTarget.value);
            if (!composing.current) updateDraft(event.currentTarget);
          }}
          onCompositionStart={() => { composing.current = true; setDraft(null); }}
          onCompositionEnd={event => { composing.current = false; updateDraft(event.currentTarget); }}
          onClick={event => updateDraft(event.currentTarget)} onBlur={() => setDraft(null)}
          onKeyUp={event => { if (!composing.current && ['ArrowLeft','ArrowRight','Home','End'].includes(event.key)) updateDraft(event.currentTarget); }}
          onKeyDown={event => {
            if (composing.current || event.nativeEvent.isComposing || event.nativeEvent.keyCode === 229) return;
            if ((event.ctrlKey || event.metaKey) && event.key === 'Enter') {
              event.preventDefault(); event.currentTarget.form?.requestSubmit(); return;
            }
            if (!draft) return;
            if (event.key === 'Escape') { event.preventDefault(); setDraft(null); return; }
            if (!activeOption) return;
            if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
              event.preventDefault();
              const next = (choices.indexOf(activeOption) + (event.key === 'ArrowDown' ? 1 : -1) + choices.length) % choices.length;
              setActiveChoice(next);
              document.getElementById(listId + '-' + choices[next].id)?.scrollIntoView?.({ block: 'nearest' });
            } else if (event.key === 'Enter' && !event.shiftKey && !event.altKey) {
              event.preventDefault(); insertMention(activeOption);
            }
          }} />
          {draft && <div className="room-mention-list" id={listId} role="listbox" aria-label={t('可提及的项目成员', 'Project member suggestions')}>
            {choices.map(agent => <button key={agent.id} id={listId + '-' + agent.id} type="button" role="option" tabIndex={-1}
              aria-selected={agent.id === activeOption?.id} onMouseDown={event => event.preventDefault()} onClick={() => insertMention(agent)}>
              {agents.some(other => other.id !== agent.id && other.name === agent.name) ? agent.name + ' · ' + agent.id : agent.name}</button>)}
            {!choices.length && <span role="presentation">{t('没有匹配的成员', 'No matching members')}</span>}
          </div>}
        </div>
        {problem && <p className="collab-error" id={hintId} role="status">{problem}</p>}
        <div className="room-actions">
          <div className="room-compose-tools">
          {attachmentAccess && <RoomAttachmentPicker access={attachmentAccess} files={attachments} busy={busy || sending}
            uploading={uploading} setUploading={setUploading} add={file => setAttachments(current => [...current, file])}
            remove={id => setAttachments(current => current.filter(file => file.id !== id))} />}
          <button className="room-mention" type="button" aria-haspopup="listbox" aria-expanded={!!draft} aria-controls={draft ? listId : undefined}
            aria-label={t('提及成员', 'Mention member')} title={t('提及成员', 'Mention member')}
            disabled={sending || !agents.length} onMouseDown={event => event.preventDefault()} onClick={openPicker}>@</button>
          <div className="room-shortcuts" onBlur={event => {
            if (!event.currentTarget.contains(event.relatedTarget)) setShowShortcuts(false);
          }} onKeyDown={event => {
            if (event.key === 'Escape' && showShortcuts) {
              event.preventDefault(); setShowShortcuts(false); shortcutButton.current?.focus();
            }
          }}>
            <button type="button" ref={shortcutButton} disabled={sending} aria-expanded={showShortcuts}
              aria-controls={showShortcuts ? shortcutsId : undefined} onClick={() => {
                setDraft(null); setShowShortcuts(value => !value);
              }}>{t('快捷指令', 'Shortcuts')}</button>
            {showShortcuts && <div id={shortcutsId} className="room-shortcuts-panel">
              <PromptChips chips={shortcuts} disabled={sending} onPick={snippet => {
                const next = text.trim() ? `${text.trimEnd()}\n${snippet}` : snippet;
                if (next.length > COLLAB_ROOM_MAX_TEXT) return;
                setText(next); setShowShortcuts(false);
                requestAnimationFrame(() => input.current?.focus());
              }} />
              <button type="button" disabled={sending} onClick={insertDiagram} title={t('插入可编辑的 Mermaid 流程图', 'Insert an editable Mermaid diagram')}>{t('插入图表', 'Insert diagram')}</button>
            </div>}
          </div>
          <label className="room-search">
            <input type="checkbox" checked={searchAvailable && webSearch} disabled={!searchAvailable || sending}
              aria-describedby={searchAvailable ? undefined : searchHintId} onChange={e => setWebSearch(e.target.checked)} />{t('联网搜索', 'Web search')}</label>
          </div>
        <div className="room-composer-recipients">
          {invited.length ? <div className="room-targets" aria-label={t('本条消息邀请的成员', 'Members invited to this message')}>
            <span className="room-targets-label">{t('发给', 'To')}</span>{invited.map(id => {
            const name = agents.find(agent => agent.id === id)?.name || id;
            return selected.includes(id) ? <button type="button" key={id} disabled={sending} onClick={() => toggleAgent(id)}
              aria-label={t('取消侧栏邀请 ', 'Remove roster invitation for ') + name} title={name}>@{name} ×</button>
              : <span key={id} title={name}>@{name}</span>;
          })}</div> : <div className="room-targets room-targets-auto" aria-label={t('默认直接回答的助手', 'Assistants replying without @')}>
            <span className="room-targets-label">{managed && autoNames ? (canContinueCourt ? t('总指挥托管', 'Managed') : t('仅聊天', 'Chat only'))
              : autoNames ? t('发给', 'To') : t('发到', 'To')}</span>
            <span className="room-auto-names" title={autoNames || undefined}>{autoNames || space?.name || project.name}</span>
          </div>}
          {usesApi && <span className="room-api-notice" title={t('本条消息和近期讨论将发给选中的模型 API。', 'This message and recent discussion will be sent to the selected model API.')}>
            {t('附带近期讨论发送到模型 API', 'Send recent discussion to model API')}
          </span>}
          {!usesApi && mayDelegateToApi && <span className="room-api-notice">{t('分工时可能向模型 API 发送近期讨论', 'Delegated work may send recent discussion to a model API')}</span>}
        </div>
          <button ref={sendPlane.ref} className="collab-primary room-send" disabled={!canSend}>{sending ? t('发送中…', 'Sending…') : t('发送', 'Send')} {sendPlane.icon}</button>
          {sendPlane.overlay}
        </div>
        {!searchAvailable && <div className="room-search-hint" id={searchHintId}>
          <span>{searchHint}</span>
          {hasSearchAgent && <button type="button" disabled={sending} aria-controls={peopleId} onClick={openSearchRoster}>{t('选择联网 Agent', 'Choose search agent')}</button>}
          {!hasSearchAgent && configure && <button type="button" disabled={sending} onClick={configure}>{t('配置 Agent', 'Configure agents')}</button>}
        </div>}
      </form>}
    </div>
    <aside ref={peoplePanel} id={peopleId} className={'room-people' + (showPeople ? ' open' : '')} aria-label={t('参与 Agent', 'Room agents')}>
      <div className="room-people-title"><h3 tabIndex={-1}>{t('邀请 Agent', 'Invite agents')}</h3><span>{agents.length}</span></div>
      <p>{defaults.length ? t('标记「无需 @」的成员会自动回复。在此点选或输入 @ 可单独邀请成员。', 'Members marked “Direct” reply automatically. Select or @ a member to invite them instead.') : t('选中的 Agent 会收到近期讨论，并在这里回复。', 'Selected agents receive the recent discussion and reply here.')}</p>
      <div className="room-roster">{rosterGroups.filter(group => group.agents.length).map(group => <details key={group.id} open className="room-roster-group">
        <summary>{group.label}<span className="room-roster-count">{group.agents.length}</span></summary>
        {group.agents.map(agent => <button type="button" key={agent.id} aria-pressed={selected.includes(agent.id)} title={agent.name}
          data-search-agent={agent.webSearch || undefined} style={replyStyles.get(agent.id)}
          disabled={sending || (!invited.includes(agent.id) && invited.length >= COLLAB_ROOM_MAX_TARGETS)} onClick={() => toggleAgent(agent.id)}>
          <span className="room-avatar agent" aria-hidden="true">{[...agent.name][0]}</span>
          <span className="room-person"><strong>{agent.name}</strong><small><i className={agent.online ? 'online' : ''} aria-hidden="true" />
            <span className="room-person-availability">{agent.availability}</span>
            {defaults.some(item => item.id === agent.id) && <span>{t('无需 @', 'Direct')}</span>}
            {agent.webSearch && <span>{t('可搜索', 'Search')}</span>}</small></span>
          <span className="room-select-marker" aria-hidden="true">{selected.includes(agent.id) ? '✓' : '+'}</span>
        </button>)}
      </details>)}</div>
      {!agents.length && configure && <button type="button" onClick={configure}>{t('配置项目 Agent', 'Configure project agents')}</button>}
      {connectPersonal && <button type="button" onClick={connectPersonal}>{t('连接 BotArk 助手', 'Connect a BotArk assistant')}</button>}
    </aside>
  </section>;
}
