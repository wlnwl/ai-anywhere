import { useCallback, useRef, useState } from 'react';
import type { ImageAttachment, TimelineItem } from './history-utils';
import type { QuestionReply } from '../../src/shared/async-questions';

export type OutgoingTurn = {
  id: string; itemId: string; account: string; environment: string; threadId: string | null; shownThreadId?: string;
  generation?: string; state: 'checking' | 'unknown' | 'rejected'; submittedAt: number; verifyOnly?: boolean;
  acknowledged?: true;
  prompt: string; visible: string; turnText: string; projectCwd: string; hasAttachment: boolean;
  image?: { path: string }; attachment?: ImageAttachment; questions?: QuestionReply[];
};
const prefix = 'aia.turn-outbox.v1:';

export function canRecheckReceipt(row: OutgoingTurn, generation?: string) {
  return row.state === 'unknown' && !!generation && row.generation === generation;
}

export function readOutbox(): OutgoingTurn[] {
  const rows: OutgoingTurn[] = [];
  try {
    for (let i = 0; i < sessionStorage.length; i++) {
      const key = sessionStorage.key(i);
      if (!key?.startsWith(prefix)) continue;
      const row = JSON.parse(sessionStorage.getItem(key)!) as OutgoingTurn;
      if (row?.id && row.itemId && row.environment && typeof row.visible === 'string') rows.push(row);
    }
  } catch { /* Storage can be unavailable in private browsing. */ }
  return rows.sort((a, b) => a.submittedAt - b.submittedAt);
}

export function storeOutgoing(row: OutgoingTurn | null, id: string) {
  try {
    if (row) sessionStorage.setItem(prefix + id, JSON.stringify(row));
    else sessionStorage.removeItem(prefix + id);
  } catch { /* In-memory recovery remains available while the tab is open. */ }
}

export function useTurnOutbox() {
  const [rows, setRows] = useState(readOutbox);
  const current = useRef(rows);
  const update = useCallback((id: string, row: OutgoingTurn | null) => {
    storeOutgoing(row, id);
    current.current = current.current.filter(item => item.id !== id);
    if (row) current.current.push(row);
    setRows(current.current);
  }, []);
  return { rows, current, update };
}

export function withOutgoingRows(timeline: TimelineItem[], pending: OutgoingTurn[]): TimelineItem[] {
  if (!pending.length) return timeline;
  const result = [...timeline];
  for (const row of pending) {
    const index = result.findIndex(item => item.id === row.itemId && item.kind === 'user' && item.transient);
    if (index >= 0) {
      if (row.acknowledged && row.state !== 'rejected' && !result[index].deliveryState) {
        result[index] = { ...result[index], deliveryState: 'sent' };
      }
      continue;
    }
    // The canonical transcript may already include this send under a server-assigned item ID.
    // Without that ID, never attach a status by comparing text or render a second copy of the message.
    const receiptOnly = row.state !== 'rejected';
    const item: TimelineItem = { id: 'outbox:' + row.id, pendingSubmissionId: row.id, receiptOnly,
      kind: 'user', text: receiptOnly ? '' : row.visible, transient: true,
      attachment: receiptOnly ? undefined : row.attachment, questionReplies: receiptOnly ? undefined : row.questions,
      completedAt: row.submittedAt };
    const next = result.findIndex(other => typeof other.completedAt === 'number' && other.completedAt > row.submittedAt);
    result.splice(next < 0 ? result.length : next, 0, item);
  }
  return result;
}
