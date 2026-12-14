import { Fragment, useCallback, useEffect, useLayoutEffect, useRef, useState, type FormEvent, type MouseEvent, type ReactNode } from 'react';
import { DIRECT_TEXT_LIMIT, type DirectChannel, type DirectHistory, type DirectTurn } from '../../src/shared/direct-chat';
import { DOT_MAX_TEXT_LENGTH } from '../../src/shared/agent-providers';
import { directChannelSource, type DirectRequest } from './direct-channels';
import { botArkReplyError } from './botark-reply-error';
import { formatDate, makeId } from './app-utils';
import { MessageMarkdown } from './message-markdown';
import { ComposerBorderBeam } from './composer-border-beam';
import { useSendPlane } from './send-plane';
import { MessageReceipt } from './message-receipt';
import { appendMessageQuote, RoomMessageMenu, roomMenuTarget, type RoomMenuTarget } from './room-message-menu';
import { ChatOutline, ChatOutlineButton, jumpToChatEntry, useChatOutline } from './chat-outline';
import { SidebarIcon } from './ui-components';
import { t } from './i18n';
import { BotRoomHistory, type BotRoomHistoryProps } from './bot-room-history';

const errors: Record<string, string> = {
  account_login_required: t('请登录团队账号后使用私聊。', 'Sign in to your team account to use private chat.'),
  collab_bot_not_found: t('这个 Bot 已被移除。', 'This bot has been removed.'),
  collab_bot_route_unavailable: t('Bot 的执行节点不可用，请确认节点在线并已在项目中启用。', 'Check that the bot’s runtime is online and enabled in the project.'),
  collab_bot_model_unavailable: t('当前节点无法使用这个模型，请在 Bot 设置中重新选择。', 'Choose an available model in the bot settings.'),
  collab_bot_effort_unavailable: t('请在 Bot 设置中选择此模型支持的推理强度。', 'Choose a reasoning effort supported by this model in the bot settings.'),
  direct_queue_timeout: t('等待节点领取消息超时，请确认节点在线后重试。', 'The runtime did not pick up this message in time. Check its connection and retry.'),
  direct_channel_unavailable: t('这个助手已停用或已移出项目。', 'This assistant was disabled or removed from the project.'),
  direct_delivery_unknown: t('未能确认助手是否收到消息。请先核对助手的会话，再决定是否重发。', 'Delivery is uncertain. Check the assistant’s conversation before sending again.'),
  dot_unreachable: t('暂时无法连接 Dot 桥接服务。请先查看 Dot 会话，再决定是否重发。', 'The Dot bridge is temporarily unreachable. Check the Dot conversation before sending again.'),
  dot_bridge_redirect: t('Dot 桥接地址发生了跳转。请在频道设置中填写可直接访问的桥接 API 地址。', 'The Dot bridge redirected the request. Set the channel to the bridge API’s direct address.'),
  dot_no_subscription: t('等待这个 Dot 完成消息订阅。', 'This Dot needs a message subscription.'),
  dot_invalid_text: t('Dot 的消息长度上限为 8,000 字符。', 'Dot messages can contain up to 8,000 characters.'),
  dot_delivery_failed: t('桥接服务未能把消息交给这个 Dot。', 'The bridge could not deliver the message to this Dot.'),
  dot_reply_expired: t('等待 Dot 回复已超时。', 'Timed out waiting for the Dot’s reply.'),
  dot_reply_timeout_or_cancelled: t('等待 Dot 回复已中止，请先核对 Dot 的会话。', 'Stopped waiting for the Dot’s reply. Check its conversation before sending again.'),
  botark_native_busy: t('助手正在处理另一条消息，请稍后再试。', 'This assistant is busy with another message. Try again later.'),
  botark_native_login_required: t('请在助手所在设备上登录 BotArk 账号。', 'Sign in to the BotArk account on the assistant’s device.'),
  botark_cloud_unreachable: t('中继无法连接到助手所在设备。', 'The relay could not reach the assistant’s device.'),
  botark_native_turn_failed: t('助手未能完成本次回复。请在对应的 BotArk 会话查看状态。', 'The assistant could not finish its reply. Check its BotArk conversation.'),
};
function errorText(error: unknown) {
  const code = error instanceof Error ? error.message : String(error);
  return errors[code] ? errors[code] + ' (' + code + ')' : code;
}

function historyUnavailable(reason: unknown) {
  return reason instanceof Error && ['direct_channel_unavailable', 'collab_bot_not_found', 'account_login_required'].includes(reason.message);
}

function mergeTurns(current: DirectTurn[], incoming: DirectTurn[]) {
  const turns = new Map(current.map(turn => [turn.clientMessageId, turn]));
  for (const turn of incoming) {
    const previous = turns.get(turn.clientMessageId);
    if (!previous || turn.updatedAt > previous.updatedAt || (turn.updatedAt === previous.updatedAt && previous.status === 'pending')) {
      turns.set(turn.clientMessageId, previous?.receivedAt && !turn.receivedAt ? { ...turn, receivedAt: previous.receivedAt } : turn);
    } else if (turn.receivedAt && !previous.receivedAt) {
      turns.set(turn.clientMessageId, { ...previous, receivedAt: turn.receivedAt });
    }
  }
  return [...turns.values()].sort((a, b) => a.createdAt - b.createdAt);
}

export type DirectDraft = { text: string; clientMessageId?: string };
type ProjectBotChannel = { provider: 'project-bot'; id: string; projectId: string; name: string; source: string };
type Props = { channel?: DirectChannel | ProjectBotChannel; channelsLoaded: boolean; directoryError?: string; online: boolean; revision: number;
  request: DirectRequest; onReloadDirectory?(): void; openSidebar?(): void; sidebarToggle?: ReactNode; headerActions?: ReactNode;
  savedDraft?: DirectDraft; roomHistory?: BotRoomHistoryProps };

export default function DirectChat({ channel, channelsLoaded, directoryError, onReloadDirectory, online, revision, request, openSidebar, sidebarToggle, headerActions, savedDraft, roomHistory }: Props) {
  const id = channel?.id;
  const projectId = channel?.provider === 'project-bot' ? channel.projectId : undefined;
  const sendPlane = useSendPlane(JSON.stringify([projectId, id]), projectId ? 'arrow-up' : 'plane');
  const teamHistory = projectId && roomHistory?.project.id === projectId && roomHistory.botId === id &&
    roomHistory.project.tasks.some(task => !!task.roomMessageId && task.roomBotId === id) ? roomHistory : undefined;
  const latestFlight = useRef<{ id: string; motion: ReturnType<typeof sendPlane.launch> } | null>(null);
  const showArrival = useCallback((node: HTMLDivElement | null) => {
    if (node) latestFlight.current?.motion.arrive(node);
  }, []);
  const chatRequest = useCallback(<T,>(action: 'history' | 'send', payload: Record<string, unknown> = {}) =>
    projectId ? request<T>('botDirect.' + action, { projectId, botId: id, ...payload })
      : request<T>('direct.' + action, { channelId: id, ...payload }), [request, projectId, id]);
  const outline = useChatOutline();
  const [history, setHistory] = useState<DirectHistory>();
  const [olderBusy, setOlderBusy] = useState(false);
  const [readError, setReadError] = useState('');
  const [sendError, setSendError] = useState('');
  const [refresh, setRefresh] = useState(0);
  const [draft, setDraft] = useState(savedDraft?.text ?? '');
  const [menu, setMenu] = useState<RoomMenuTarget | null>(null);
  const [menuNotice, setMenuNotice] = useState('');
  const closeMenu = useCallback(() => setMenu(null), []);
  const input = useRef<HTMLTextAreaElement>(null);
  const [sending, setSending] = useState(false);
  const outgoing = useRef(savedDraft?.clientMessageId ? { clientMessageId: savedDraft.clientMessageId, text: savedDraft.text } : null);
  function editDraft(text: string) {
    setDraft(text);
    outgoing.current = null;
    if (savedDraft) { savedDraft.text = text; delete savedDraft.clientMessageId; }
  }
  const acceptDraft = useCallback((accepted: { clientMessageId: string; text: string }, status: DirectTurn['status']) => {
    if (latestFlight.current?.id === accepted.clientMessageId) {
      if (status === 'failed') latestFlight.current.motion.fail();
      else latestFlight.current.motion.confirm();
    }
    if (savedDraft?.clientMessageId === accepted.clientMessageId) {
      savedDraft.text = ''; delete savedDraft.clientMessageId;
    }
    if (outgoing.current?.clientMessageId === accepted.clientMessageId) {
      outgoing.current = null;
      setDraft(value => value === accepted.text ? '' : value);
    }
  }, [savedDraft]);
  const log = useRef<HTMLDivElement>(null);
  const follow = useRef(true);
  const anchor = useRef<{ height: number; top: number } | null>(null);
  const pending = history?.turns.some(turn => turn.status === 'pending') ?? false;

  useEffect(() => {
    if (!id || !history) closeMenu();
  }, [id, history, closeMenu]);

  useEffect(() => {
    if (!id || !online) return;
    let live = true;
    let timer: ReturnType<typeof setTimeout>;
    const poll = () => { timer = setTimeout(() => setRefresh(value => value + 1), 6000); };
    chatRequest<DirectHistory>('history').then(page => {
      if (!live) return;
      setReadError('');
      if (page.turns.some(turn => turn.status === 'pending')) poll();
      setHistory(current => {
        // The newest page can move while another device is chatting. A gap is still reachable via “earlier”.
        if (!current || !page.turns.some(turn => current.turns.some(old => old.clientMessageId === turn.clientMessageId))) return page;
        return { turns: mergeTurns(current.turns, page.turns), hasMore: current.hasMore && page.hasMore };
      });
      const draft = outgoing.current;
      const received = draft && page.turns.find(turn => turn.clientMessageId === draft.clientMessageId);
      if (draft && received) {
        acceptDraft(draft, received.status);
        setSendError('');
      }
    }).catch(reason => {
      if (!live) return;
      if (historyUnavailable(reason)) setHistory(undefined);
      else poll();
      setReadError(errorText(reason));
    });
    return () => { live = false; clearTimeout(timer); };
  }, [id, online, revision, refresh, chatRequest, acceptDraft]);
  useLayoutEffect(() => {
    const element = log.current;
    if (!element) return;
    if (anchor.current) {
      element.scrollTop = anchor.current.top + element.scrollHeight - anchor.current.height;
      anchor.current = null;
    } else if (follow.current) element.scrollTop = element.scrollHeight;
  }, [history]);

  async function earlier() {
    const before = history?.turns[0]?.clientMessageId;
    if (!before || olderBusy || !online) return;
    setOlderBusy(true);
    try {
      const page = await chatRequest<DirectHistory>('history', { before });
      if (log.current) anchor.current = { height: log.current.scrollHeight, top: log.current.scrollTop };
      setHistory(current => current && ({ hasMore: page.hasMore, turns: mergeTurns(page.turns, current.turns) }));
      setReadError('');
    } catch (reason) {
      if (historyUnavailable(reason)) setHistory(undefined);
      setReadError(errorText(reason));
    } finally { setOlderBusy(false); }
  }

  async function send(event: FormEvent) {
    event.preventDefault();
    const text = draft;
    if (!id || !history || !online || !text.trim() || sending || pending) return;
    // If the acknowledgement was lost, an explicit retry of the same draft reuses its id.
    const submission = outgoing.current?.text === text ? outgoing.current : { text, clientMessageId: makeId() };
    outgoing.current = submission;
    if (savedDraft) Object.assign(savedDraft, submission);
    follow.current = true;
    const motion = sendPlane.launch(text);
    latestFlight.current = { id: submission.clientMessageId, motion };
    setSending(true); setSendError('');
    try {
      const { turn } = await chatRequest<{ turn: DirectTurn }>('send', submission);
      setHistory(current => current && ({ ...current, turns: mergeTurns(current.turns, [turn]) }));
      setRefresh(value => value + 1);
      if (turn.clientMessageId === submission.clientMessageId) acceptDraft(submission, turn.status);
    } catch (reason) {
      if (historyUnavailable(reason)) motion.fail();
      setSendError(errorText(reason)); setRefresh(value => value + 1);
    }
    finally { setSending(false); }
  }

  const name = channel?.name || t('助手直聊', 'Assistant chat');
  const userName = t('你', 'You');
  const textLimit = channel?.provider === 'dot' ? DOT_MAX_TEXT_LENGTH : DIRECT_TEXT_LIMIT;
  function openMenu(event: MouseEvent<HTMLElement>, turn: DirectTurn, author: string, content: string) {
    const context = userName + '\n' + turn.text + (turn.reply ? '\n\n' + name + '\n' + turn.reply : '');
    const target = roomMenuTarget(event, author, content, context);
    if (target) { setMenuNotice(''); setMenu(target); }
  }
  async function copy(value: string) {
    try { await navigator.clipboard.writeText(value); }
    catch { setMenuNotice(t('复制失败，请检查剪贴板权限。', 'Copy failed. Check clipboard access.')); }
  }
  function quote() {
    if (!menu || !channel || !history || sending) return;
    const next = appendMessageQuote(draft, menu);
    if (next.length > textLimit) {
      setMenuNotice(t('引用后会超过草稿字数上限，请缩短选文。', 'The excerpt exceeds the draft limit. Select a shorter passage.'));
      return;
    }
    editDraft(next);
    requestAnimationFrame(() => {
      input.current?.focus();
      input.current?.setSelectionRange(next.length, next.length);
    });
  }
  const destination = channel?.provider === 'project-bot'
    ? t('这里的消息只发给这个 Bot。', 'Messages here go only to this bot.')
    : channel?.provider === 'dot'
    ? t('消息会发到这个 Dot 的专用事件频道。', 'Messages go to this Dot’s event channel.')
    : channel?.provider === 'openai-compatible'
      ? t('消息会通过此助手的 API 通道发送。', 'Messages are sent through this assistant’s API channel.')
      : t('消息会发送到此助手的 BotArk 会话。', 'Messages are sent to this assistant’s BotArk conversation.');
  return <div className="dm-stage"><section className="conversation direct-chat">
    {menu && channel && history && <RoomMessageMenu target={menu} close={closeMenu} copy={copy} quote={quote} canQuote={!sending} />}
    <header className="topbar">
      {sidebarToggle ?? <button type="button" className="icon-button mobile-only" onClick={openSidebar} aria-label={t('展开会话列表', 'Expand session list')}><SidebarIcon name="panel-open" /></button>}
      <div className="conversation-heading"><div className="conversation-title"><strong>{name}</strong></div>
        {channel && <span className="direct-source">{t('一对一直聊', 'Direct chat')}</span>}
      </div>
      {headerActions}
      <ChatOutlineButton outline={outline} />
    </header>
    <div className="message-list" ref={log} onScroll={event => {
      const el = event.currentTarget;
      follow.current = el.scrollHeight - el.clientHeight - el.scrollTop < 64;
    }}>
      {!channel ? <p className="direct-note" role="status">{directoryError ? errorText(directoryError)
        : !online ? t('正在重新连接中继…', 'Reconnecting to the relay…') : channelsLoaded ? errors.direct_channel_unavailable : t('正在读取助手…', 'Loading assistants…')}
        {online && (directoryError || channelsLoaded) && <button onClick={onReloadDirectory}>{t('刷新助手', 'Refresh assistants')}</button>}</p> : <>
        {history?.hasMore && <button type="button" className="load-older" disabled={!online || olderBusy} onClick={() => void earlier()}>{t('查看更早的消息', 'Show earlier messages')}</button>}
        {readError && <p className="direct-note" role="alert">{readError} <button disabled={!online} onClick={() => setRefresh(v => v + 1)}>{t('重新读取', 'Reload history')}</button></p>}
        {!history && !readError && <p className="direct-note" role="status">{t('正在读取聊天记录…', 'Loading this conversation…')}</p>}
        {teamHistory && <BotRoomHistory {...teamHistory} />}
        {history?.turns.length === 0 && !teamHistory && <div className="empty-conversation direct-empty">
          <h2>{t(`与 ${name} 开始直聊`, `Start a chat with ${name}`)}</h2>
          <p>{destination}</p>
        </div>}
        {teamHistory && !!history?.turns.length && <h2 className="direct-private-heading">{t('直聊记录', 'Direct chat history')}</h2>}
        <div role="log" aria-label={t('直聊记录', 'Direct chat history')} aria-live="polite" className="direct-turns">
          {history?.turns.map(turn => <Fragment key={turn.clientMessageId}>
            <div className="direct-user" data-timeline-id={turn.clientMessageId}><span className="direct-meta">{userName} · {formatDate(turn.createdAt)}</span>
              <div className="message user" ref={latestFlight.current?.id === turn.clientMessageId ? showArrival : undefined}
                tabIndex={0} onContextMenu={event => openMenu(event, turn, userName, turn.text)}>{turn.text}
                <MessageReceipt received={!!turn.receivedAt} state={turn.status === 'completed' ? 'done' : turn.status === 'failed' ? 'attention' : turn.receivedAt ? 'working' : 'sent'} />
              </div></div>
            <div className="direct-reply"><span className="direct-meta">{name}</span>
              {turn.status === 'completed' ? <div className="message assistant" data-assistant-reply="" tabIndex={turn.reply ? 0 : undefined}
                onContextMenu={event => openMenu(event, turn, name, turn.reply || '')}><MessageMarkdown text={turn.reply || ''} /></div>
                : turn.status === 'pending' ? <span className="direct-pending">{turn.receivedAt
                  ? t('对方已收到，等待助手回复…', 'Received by the assistant. Waiting for a reply…')
                  : t('已送达中继，等待助手回复…', 'Received by relay. Waiting for a reply…')}</span>
                  : <div className="message error">{t('本次回复失败', 'Reply failed')} · {botArkReplyError(turn.error ?? '', channel.provider)
                    ?? errorText(turn.error || t('未返回错误原因', 'No reason supplied'))}
                    {turn.error && /^(?:agent|dot|botark|direct|collab)_[a-z0-9_]{1,96}$/.test(turn.error) &&
                      <details><summary>{t('错误详情', 'Details')}</summary><code>{turn.error}</code></details>}
                    <button type="button" className="load-older" disabled={!!draft || sending || pending} onClick={() => {
                      editDraft(turn.text); input.current?.focus();
                      setMenuNotice(t('已放回输入框。请核对原会话后再发送，避免重复执行。', 'Draft restored. Check the original conversation before resending.'));
                    }}>{t('放回输入框', 'Restore draft')}</button></div>}
            </div>
          </Fragment>)}
        </div>
      </>}
    </div>
    {channel && <footer className="composer-wrap">
      {menuNotice && <p role="status" className="direct-note">{menuNotice}</p>}
      {sending && <MessageReceipt state="sending" />}
      {sendError && <p role="alert" className="direct-note">{sendError}</p>}
      {!online && <p role="status" className="direct-note">{t('中继已断开，正在重连…', 'Relay disconnected. Reconnecting…')}</p>}
      <form className="composer has-border-beam" onSubmit={send}>
        <ComposerBorderBeam running={online && !!history?.turns.some(turn => turn.status === 'pending' && turn.receivedAt)} />
        <textarea ref={input} aria-label={t('直聊消息', 'Direct message')} placeholder={t('发消息给', 'Message ') + name + '…'}
          rows={1} value={draft} maxLength={textLimit}
          disabled={sending} onChange={e => { editDraft(e.currentTarget.value); setMenuNotice(''); }}
          onKeyDown={event => { if ((event.ctrlKey || event.metaKey) && event.key === 'Enter' && !event.nativeEvent.isComposing) {
            event.preventDefault(); event.currentTarget.form?.requestSubmit();
          } }} />
        <div className="dm-composer-toolbar">
          <span className="dm-direct-destination">{channel.provider === 'project-bot' ? channel.source : directChannelSource(channel)}</span>
          <button ref={sendPlane.ref} type="submit" className="send-button" disabled={!online || !history || !draft.trim() || sending || pending}
            aria-label={t('发送', 'Send')}>{sendPlane.icon}</button>
          {sendPlane.overlay}
        </div>
      </form>
    </footer>}
  </section><ChatOutline outline={outline} entries={!outline.open ? [] : (history?.turns ?? []).map(turn => ({ id: turn.clientMessageId, text: turn.text }))}
    onJump={id => {
      if (!jumpToChatEntry(log.current, id)) return false;
      follow.current = false;
      return true;
    }} /></div>;
}
