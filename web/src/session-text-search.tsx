import { useEffect, useRef, useState } from 'react';
import { historyItems, type CodexItemsView } from './history-utils';
import type { HistoryPage, Session } from './app-types';
import type { BridgeRequest } from './bridge-request-manager';
import { t } from './i18n';

export async function findInChat(request: BridgeRequest, id: string, query: string, signal: AbortSignal, itemsView?: CodexItemsView) {
  signal.throwIfAborted();
  let cursor: string | null = null;
  const seen = new Set<string>();
  do {
    const page: HistoryPage = await request<HistoryPage>(
      'session.turns.list',
      { threadId: id, mode: 'conversation', cursor, limit: 24, ...(itemsView && { itemsView }) },
      { signal, timeoutMs: 20000 },
    );
    signal.throwIfAborted();
    for (const item of historyItems(page.turns, page.source)) {
      if (item.kind !== 'user' && item.kind !== 'assistant' && !(itemsView === 'full' && item.kind === 'progress')) continue;
      const at = item.text.toLocaleLowerCase().indexOf(query);
      if (at >= 0) return item.text.slice(Math.max(0, at - 20), at + query.length + 54);
    }
    cursor = page.nextCursor;
    if (cursor && seen.has(cursor)) throw new Error('history_cursor_repeated');
    if (cursor) seen.add(cursor);
  } while (cursor && !signal.aborted);
  return null;
}

export function SessionTextSearch({
  request,
  sessions,
  query,
  itemsView,
  select,
}: {
  request: BridgeRequest;
  sessions: Session[];
  query: string;
  itemsView?: CodexItemsView;
  select(session: Session): void;
}) {
  const [hits, setHits] = useState<{ session: Session; excerpt: string }[]>([]);
  const [progress, setProgress] = useState<{ done: number; total: number; missing: number }>();
  const [running, setRunning] = useState(false);
  const active = useRef<AbortController | null>(null);
  useEffect(
    () => () => {
      active.current?.abort();
      active.current = null;
    },
    [],
  );
  async function search() {
    const term = query.trim().toLocaleLowerCase();
    if (!term) return;
    const controller = new AbortController();
    active.current = controller;
    setHits([]);
    setRunning(true);
    const info = { done: 0, total: sessions.length, missing: 0 };
    setProgress({ ...info });
    try {
      for (const session of sessions) {
        if (controller.signal.aborted) break;
        try {
          const excerpt = await findInChat(request, session.id, term, controller.signal, itemsView);
          if (excerpt && !controller.signal.aborted) setHits((items) => [...items, { session, excerpt }]);
        } catch {
          if (!controller.signal.aborted) info.missing++;
        }
        if (!controller.signal.aborted) {
          info.done++;
          setProgress({ ...info });
        }
      }
    } finally {
      if (active.current === controller) {
        active.current = null;
        setRunning(false);
      }
    }
  }
  return (
    <section className="session-text-search" aria-label={t('跨会话正文搜索', 'Search conversation history')}>
      <button
        type="button"
        disabled={!query.trim()}
        onClick={() => (running ? active.current?.abort() : void search())}
      >
        {running ? t('停止搜索', 'Stop search') : t('搜索此主机的聊天正文', 'Search messages on this host')}
      </button>
      {progress && (
        <small role="status">
          {progress.done}/{progress.total} · {hits.length}
          {t(' 个匹配', ' matches')}
          {progress.missing > 0 && ' · ' + progress.missing + t(' 个会话未读到', ' unavailable')}
        </small>
      )}
      {hits.map(({ session, excerpt }) => (
        <button key={session.id} type="button" onClick={() => select(session)}>
          <strong>{session.title || session.id}</strong>
          <span>{excerpt}</span>
        </button>
      ))}
    </section>
  );
}
