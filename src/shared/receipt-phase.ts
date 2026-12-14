import type { CollabTask } from './collaboration.js';

export type ReceiptPhase = 'sending' | 'sent' | 'received' | 'working' | 'done' | 'checking' | 'attention';

export function roomReceiptPhase(tasks: readonly CollabTask[], received: boolean): ReceiptPhase {
  const currentRound = tasks.reduce((last, row) => Math.max(last, row.roomCourtRun ?? 1), 1);
  const current = tasks.filter(row => (row.roomCourtRun ?? 1) === currentRound);
  const active = current.filter(row => row.status === 'running' || row.status === 'queued');
  if (active.some(row => row.approval?.decision === null)) return 'attention';
  if (active.some(row => row.roomManaged?.reconnectingAt)) return 'checking';
  const managed = current.some(row => row.roomManaged);
  if (!managed && current.some(row => row.status === 'failed' || row.status === 'cancelled')) return 'attention';
  if (active.some(row => row.status === 'running' && row.roomProgress?.events.some(e => e.kind === 'received'))) return 'working';
  if (!active.length && current.length) {
    if (managed) {
      const summary = current.filter(row => row.roomManaged?.phase === 'summary').pop();
      return summary?.status === 'completed' && summary.roomManaged?.verdict === 'passed' ? 'done' : 'attention';
    }
    if (current.every(row => row.status === 'completed' && row.result.trim())) return 'done';
  }
  return received ? 'received' : 'sent';
}
