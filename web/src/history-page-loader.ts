import type { HistoryPage } from './app-types';
import type { BridgeRequest } from './bridge-request-manager';
import { attachLatestAssistantFileChanges, historyItems, mergeHistorySnapshot, type TimelineItem } from './history-utils';

export async function loadHistoryPage(
  request: BridgeRequest, threadId: string, cursor: string | null, limit: number,
) {
  const conversation = request<HistoryPage>('session.turns.list', { threadId, cursor, limit, mode: 'conversation' });
  const live = cursor ? null : request<HistoryPage>(
    'session.turns.list', { threadId, limit: 2, mode: 'live' }, { timeoutMs: 5_000 },
  ).catch(() => null);
  const page = await conversation;
  const items = attachLatestAssistantFileChanges(historyItems(page.turns, page.source), page.turnProgress);
  return {
    page, items,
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
  const latest = attachLatestAssistantFileChanges(historyItems(snapshot.turns, snapshot.source), snapshot.turnProgress);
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
