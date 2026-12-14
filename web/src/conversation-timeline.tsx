import {
  Fragment, lazy, memo, Suspense, useCallback, useEffect, useMemo, useRef, useState, type RefObject, type UIEventHandler,
} from 'react';
import {
  progressCards,
  resolveTimelineAttachment,
  type KnownAttachment,
  type TimelineItem,
} from './history-utils';
import { t } from './i18n';
import type { TextPreviewDocument, TurnDiffDocument } from './app-types';
import type { QuestionReply } from '../../src/shared/async-questions';
import { AsyncQuestionCard } from './async-question-card';
import { BrandMark } from './brand-mark';
import { canRecheckReceipt, type OutgoingTurn } from './turn-outbox';
import { RoomMessageMenu, roomMenuTarget, type RoomMenuTarget } from './room-message-menu';
import { MessageReceipt } from './message-receipt';

const MessageBubble = lazy(() => import('./message-bubble').then((module) => ({
  default: module.MessageBubble,
})));

export function preloadMessageBubble() {
  // A failed speculative load must not block connecting or fetching history.
  void import('./message-bubble').catch(() => undefined);
}

export type TimelineBubbleArrival = { itemId: string; onMount: (node: HTMLDivElement | null) => void };

type ConversationTimelineProps = {
  bubbleArrival?: TimelineBubbleArrival | null;
  agentLabel?: string;
  onQuoteMessage?: (target: RoomMenuTarget) => void;
  onNewSession?(): void;
  onEditMessage?: (item: TimelineItem) => void;
  editDisabled?: boolean;
  questionReplyDisabled?: boolean;
  resolvedQuestionAnswers?: Record<string, string>;
  onQuestionReply?: (replies: QuestionReply[]) => Promise<boolean>;
  messageListRef: RefObject<HTMLDivElement | null>;
  messageContentRef: RefObject<HTMLDivElement | null>;
  threadId: string | null;
  environmentId: string;
  creatingNewSession: boolean;
  initialHistoryLoaded: boolean;
  nextCursor: string | null;
  historyLoading: boolean;
  olderHistoryError: boolean;
  olderHistoryAutoLoadEnabled: boolean;
  timeline: TimelineItem[];
  outgoing?: OutgoingTurn[];
  onRetryOutgoing?: (row: OutgoingTurn) => void;
  onDismissOutgoing?: (row: OutgoingTurn) => void;
  recheckGeneration?: string;
  onRecheckOutgoing?: (row: OutgoingTurn) => void;
  knownAttachments: Record<string, KnownAttachment>;
  attachmentUrls: Record<string, string>;
  onRetryImages?: () => void;
  executionActive: boolean;
  progressAnimationReady: boolean;
  liveProgressItemId: string | null;
  onScroll: UIEventHandler<HTMLDivElement>;
  onLoadOlder: () => void;
  onDownloadFile: (path: string) => void;
  onReadTextFile: (path: string) => Promise<TextPreviewDocument>;
  onReadTurnDiff: (turnId: string) => Promise<TurnDiffDocument>;
  onReadVisualization: (path: string) => Promise<string>;
  onReadPreviewImage: (path: string) => Promise<string>;
};

export const ConversationTimeline = memo(function ConversationTimeline({
  agentLabel = 'Codex', onQuoteMessage,
  onNewSession, onEditMessage, editDisabled,
  questionReplyDisabled = true,
  resolvedQuestionAnswers,
  onQuestionReply,
  messageListRef,
  messageContentRef,
  threadId,
  environmentId,
  creatingNewSession,
  initialHistoryLoaded,
  nextCursor,
  historyLoading,
  olderHistoryError,
  olderHistoryAutoLoadEnabled,
  timeline, bubbleArrival,
  outgoing, onRetryOutgoing, onDismissOutgoing,
  recheckGeneration, onRecheckOutgoing,
  knownAttachments,
  attachmentUrls,
  onRetryImages,
  executionActive,
  progressAnimationReady,
  liveProgressItemId,
  onScroll,
  onLoadOlder,
  onDownloadFile,
  onReadTextFile,
  onReadTurnDiff,
  onReadVisualization,
  onReadPreviewImage,
}: ConversationTimelineProps) {
  const olderHistorySentinelRef = useRef<HTMLButtonElement | null>(null);
  const [menu, setMenu] = useState<RoomMenuTarget | null>(null);
  const [copyFailed, setCopyFailed] = useState(false);
  const closeMenu = useCallback(() => setMenu(null), []);
  const questionAnswers = useMemo(() => new Map([...timeline.flatMap((item) => (
    item.kind === 'user' && (!item.transient || item.completedAt)
      ? (item.questionReplies || []).map((reply) => [reply.questionItemId, reply.answer] as const) : []
  )), ...Object.entries(resolvedQuestionAnswers || {})]), [timeline, resolvedQuestionAnswers]);
  const resolvedItems = useMemo(() => timeline.flatMap(progressCards).map((item) => {
    const attachment = resolveTimelineAttachment(item, threadId, knownAttachments, environmentId);
    return {
      attachment,
      item: attachment && !item.attachment ? { ...item, attachment } : item,
    };
  }), [environmentId, knownAttachments, threadId, timeline]);
  const awaitingVisibleHistory = Boolean(
    threadId && !timeline.length && historyLoading,
  );
  useEffect(() => {
    const root = messageListRef.current;
    const sentinel = olderHistorySentinelRef.current;
    if (!root || !sentinel || !threadId || !initialHistoryLoaded || !nextCursor
      || !olderHistoryAutoLoadEnabled
      || historyLoading || olderHistoryError || typeof IntersectionObserver === 'undefined') return undefined;
    let requested = false;
    const observer = new IntersectionObserver((entries) => {
      if (!requested && entries.some((entry) => entry.isIntersecting)) {
        requested = true;
        onLoadOlder();
      }
    }, { root, rootMargin: '160px 0px 0px', threshold: 0 });
    observer.observe(sentinel);
    return () => observer.disconnect();
  }, [
    historyLoading, initialHistoryLoaded, messageListRef, nextCursor, olderHistoryAutoLoadEnabled,
    olderHistoryError, onLoadOlder, threadId,
  ]);

  return (
    <div className="message-list" ref={messageListRef} onScroll={onScroll}>
      <div className="message-list-content" ref={messageContentRef} onContextMenu={event => {
        if (!(event.target instanceof Element)) return;
        const bubble = event.target.closest<HTMLElement>('.message-block.copyable[data-timeline-id]');
        if (!bubble) return;
        const index = timeline.findIndex(row => row.id === bubble.dataset.timelineId);
        const item = timeline[index];
        if (!item) return;
        const author = (row: TimelineItem) => row.kind === 'user' ? t('你', 'You') : agentLabel;
        const target = roomMenuTarget(event, author(item), item.text, '', undefined, bubble);
        if (!target) return;
        let first = index;
        let last = index + 1;
        while (first > 0 && timeline[first].kind !== 'user') first--;
        while (last < timeline.length && timeline[last].kind !== 'user') last++;
        const turn = item.historyTurnId ? timeline.filter(row => row.historyTurnId === item.historyTurnId) : timeline.slice(first, last);
        target.context = turn.filter(row => (row.kind === 'user' || row.kind === 'assistant') && !row.receiptOnly && row.text)
          .map(row => `${author(row)}: ${row.text}`).join('\n\n');
        setCopyFailed(false);
        setMenu(target);
      }}>
        {threadId && initialHistoryLoaded && nextCursor && (
          <button
            ref={olderHistorySentinelRef}
            className={`load-older${historyLoading ? ' loading' : ''}${olderHistoryError ? ' failed' : ''}`}
            disabled={historyLoading}
            aria-busy={historyLoading}
            aria-live="polite"
            onClick={onLoadOlder}
          >
            {historyLoading && <span className="load-older-spinner" aria-hidden="true" />}
            <span>{historyLoading
              ? t('正在加载更早记录…', 'Loading older messages…')
              : olderHistoryError
                ? t('加载失败，点击重试', 'Loading failed. Tap to retry')
                : t('加载更早记录', 'Load older messages')}</span>
          </button>
        )}
        {awaitingVisibleHistory && (
          <div className="history-skeleton">{t('正在加载最近记录…', 'Loading recent messages…')}</div>
        )}
        {!timeline.length && !awaitingVisibleHistory && (
          <div className="empty-conversation">
            <BrandMark className="brand-mark small" size={40} />
            <h2>{threadId
              ? t('这个分页暂无消息', 'No messages on this page')
              : creatingNewSession
                ? t('创建一个新会话', 'Create a new session')
                : t('想从哪里开始？', 'What would you like to work on?')}</h2>
            <p>{threadId
              ? nextCursor
                ? t('这段记录没有可展示的消息，可点击上方按钮继续加载更早记录。', 'This range has no displayable messages. Use the button above to load earlier records.')
                : t('当前会话尚无可展示的消息。', 'This session has no displayable messages yet.')
              : creatingNewSession
                ? t('选择本机项目目录后，第一条消息将在该目录中运行。', 'Choose a local project directory; the first message will run there.')
                : t('选择已有聊天，或在项目里开始新的对话。', 'Choose a chat or start a new one in your project.')}</p>
              {!threadId && !creatingNewSession && onNewSession && <button type="button" className="dm-start-chat" onClick={onNewSession}>{t('新聊天', 'New chat')}</button>}
          </div>
        )}
        <Suspense fallback={<div className="conversation-render-placeholder" aria-hidden="true" />}>
          {resolvedItems.map(({ item, attachment }) => item.questions ? (
            <AsyncQuestionCard
              key={`${environmentId}:${threadId}:${item.questions.map((question) => question.id).join(':')}`}
              timelineId={item.id} questions={item.questions} answers={questionAnswers}
              disabled={questionReplyDisabled} onReply={onQuestionReply}
            />
          ) : (
            <Fragment key={item.id}>
            {!item.receiptOnly && <MessageBubble
              key={item.id}
              item={item}
              bubbleRef={item.kind === 'user' && item.id === bubbleArrival?.itemId ? bubbleArrival.onMount : undefined}
              onEditMessage={onEditMessage} editDisabled={editDisabled}
              active={executionActive && (item.kind === 'progress'
                ? progressAnimationReady && item.id === liveProgressItemId
                : Boolean(item.transient))}
              imageSource={attachment ? attachmentUrls[attachment.path] : undefined}
              onRetryImage={onRetryImages}
              onDownloadFile={onDownloadFile}
              onReadTextFile={onReadTextFile}
              onReadTurnDiff={onReadTurnDiff}
              onReadVisualization={onReadVisualization}
              onReadPreviewImage={onReadPreviewImage}
            />}
            {outgoing?.filter(row => item.pendingSubmissionId === row.id || (item.transient && row.itemId === item.id)).map(row =>
              <TurnDeliveryNote key={row.id} row={row} receiptOnly={!!item.receiptOnly}
                retry={onRetryOutgoing} dismiss={onDismissOutgoing}
                recheck={canRecheckReceipt(row, recheckGeneration) ? onRecheckOutgoing : undefined} />)}
            </Fragment>
          ))}
        </Suspense>
      </div>
      {copyFailed && <div role="status">{t('复制失败，请检查浏览器剪贴板权限。', 'Copy failed. Check browser clipboard permissions.')}</div>}
      {menu && <RoomMessageMenu target={menu} close={closeMenu} canQuote={Boolean(onQuoteMessage)}
        quote={() => onQuoteMessage?.(menu)} copy={async value => {
          try { await navigator.clipboard.writeText(value); } catch { setCopyFailed(true); }
        }} />}
    </div>
  );
});

function TurnDeliveryNote({ row, receiptOnly, retry, dismiss, recheck }: { row: OutgoingTurn; receiptOnly: boolean;
  retry?: (row: OutgoingTurn) => void; dismiss?: (row: OutgoingTurn) => void; recheck?: (row: OutgoingTurn) => void }) {
  const [expanded, setExpanded] = useState(false);
  return <div className="turn-delivery-note">
    <span role="status">{row.state === 'checking' ? t('正在核实送达…', 'Checking delivery…')
      : row.state === 'unknown' ? t('送达结果未知，请在电脑上核对。', 'Delivery is unknown. Check this conversation on the host.')
      : t('已确认未发送', 'Confirmed not sent')}</span>
    {recheck && <button type="button" onClick={() => recheck(row)}>{t('重新核实', 'Check again')}</button>}
    {receiptOnly && <button type="button" aria-expanded={expanded} onClick={() => setExpanded(!expanded)}>
      {expanded ? t('隐藏原文', 'Hide submitted text') : t('查看原文', 'View submitted text')}</button>}
    {row.state === 'rejected' && <button type="button" disabled={!retry}
      onClick={() => retry?.(row)}>{t('重新发送', 'Resend')}</button>}
    {row.state !== 'checking' && <button type="button" onClick={() => dismiss?.(row)}>
      {t('收起记录', 'Dismiss receipt')}</button>}
    {receiptOnly && expanded && <div className="turn-delivery-original">{row.visible}</div>}
    {receiptOnly && <MessageReceipt stored={!!row.acknowledged && row.state !== 'rejected'} state={row.state === 'checking' ? (row.acknowledged ? 'checking' : 'sending') : 'attention'} />}
  </div>;
}
