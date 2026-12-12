import type { HistoryPage } from './app-types';
import type { BridgeRequest } from './bridge-request-manager';
import { attachLatestAssistantFileChanges, historyItems, mergeHistorySnapshot, type CodexItemsView, type TimelineItem } from './history-utils';

const MAX_RECENT_BACKFILL_PAGES = 16;

function pageItems(page: HistoryPage) {
  return attachLatestAssistantFileChanges(historyItems(page.turns, page.source), page.turnProgress);
}

export async function loadHistoryPage(
  request: BridgeRequest, threadId: string, cursor: string | null, limit: number, itemsView?: CodexItemsView,
) {
  const view = itemsView ? { itemsView } : {};
  const readConversation = (cursor: string | null) =>
    request<HistoryPage>('session.turns.list', { threadId, cursor, limit, mode: 'conversation', ...view });
  const conversation = readConversation(cursor);
  const live = cursor ? null : request<HistoryPage>(
    'session.turns.list', { threadId, limit: 2, mode: 'live', ...view }, { timeoutMs: 5_000 },
  ).catch(() => null);
  const page = await conversation;
  const items = pageItems(page);
  return {
    page, items,
    // Show the live tail immediately. Long tool runs can leave the first few
    // rollout pages with only progress, or empty after summary filtering.
    async fillRecent(isCurrent: () => boolean, prepend: (page: HistoryPage, items: TimelineItem[]) => void) {
      if (cursor || page.source !== 'rolloutPage') return;
      const seen = new Set<string>();
      let next = page.nextCursor;
      let batch = items;
      while (next && seen.size < MAX_RECENT_BACKFILL_PAGES && !seen.has(next)
        && !batch.some(item => item.kind === 'user' || item.kind === 'assistant') && isCurrent()) {
        seen.add(next);
        const older = await readConversation(next);
        if (!isCurrent()) return;
        batch = pageItems(older);
        prepend(older, batch);
        next = older.nextCursor;
      }
    },
    async hydrateLive(isCurrent: () => boolean, apply: (state: HistoryPage, merge: (items: TimelineItem[]) => TimelineItem[]) => void) {
      const snapshot = await live;
      if (!snapshot?.turns.length || !isCurrent()) return;
      // The reads can straddle completion, or the summary can include a newer turn.
      const newest = page.turns[0];
      const liveId = snapshot.activityId || snapshot.turns[0].id;
      const completed = newest?.id === liveId && /^(completed|failed)$/.test(newest?.status || '')
        && snapshot.turns[0].status === 'inProgress';
      const summaryHasNewerTurn = newest?.id !== liveId && page.turns.some(turn => turn.id === liveId);
      const state = summaryHasNewerTurn ? page
        : completed ? { ...snapshot, compactionStartedAt: null, turns: [{ ...snapshot.turns[0], status: newest.status }] } : snapshot;
      apply(state, current => mergeLiveItems(current, snapshot));
    },
  };
}

function mergeLiveItems(current: TimelineItem[], snapshot: HistoryPage) {
  const latest = pageItems(snapshot);
  const turnIds = new Set(latest.map((item) => item.historyTurnId).filter((id): id is string => Boolean(id)));
  // A bounded live tail can omit the user's input or a final answer that the
  // summary already has. Retain those messages when adding process details.
  const missing = current.filter((item) => turnIds.has(item.historyTurnId || '')
    && (item.kind === 'user' || item.kind === 'assistant')
    && !latest.some((other) => other.historyTurnId === item.historyTurnId && other.kind === item.kind
      && other.text === item.text && other.attachment?.path === item.attachment?.path));
  const combined: typeof latest = [];
  for (let index = 0; index < latest.length; index++) {
    const item = latest[index];
    if (latest[index - 1]?.historyTurnId !== item.historyTurnId) {
      combined.push(...missing.filter((saved) => saved.historyTurnId === item.historyTurnId && saved.kind === 'user'));
    }
    combined.push(item);
    if (latest[index + 1]?.historyTurnId !== item.historyTurnId) {
      combined.push(...missing.filter((saved) => saved.historyTurnId === item.historyTurnId && saved.kind === 'assistant'));
    }
  }
  return mergeHistorySnapshot(current, combined, turnIds, { partial: true });
}

// View changes reread older turns too. Keep live replies that arrived after the read
// started, including the row currently receiving deltas.
export function mergeReplyViewPage(current: TimelineItem[], items: TimelineItem[], streamId?: string) {
  const stream = streamId ? current.find(row => row.id === streamId) : undefined;
  const saved = stream ? items.filter(row => row.kind !== stream.kind || row.historyTurnId !== stream.historyTurnId
    || !stream.text.startsWith(row.text)) : items;
  const turnIds = new Set(saved.flatMap(row => row.historyTurnId ? [row.historyTurnId] : []));
  const merged = mergeHistorySnapshot(stream ? current.filter(row => row !== stream) : current, saved, turnIds, {
    partial: true, preserveLiveReplies: true,
  });
  return stream ? [...merged, stream] : merged;
}
