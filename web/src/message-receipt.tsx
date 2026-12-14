import { useLayoutEffect, useRef } from 'react';
import { t } from './i18n';

import type { ReceiptPhase } from '../../src/shared/receipt-phase';
export type ReceiptState = ReceiptPhase;

const labels = {
  sent: t('已发出', 'Sent'), received: t('对方已收到', 'Received by recipient'), done: t('已完成', 'Completed'),
  sending: t('正在发送', 'Sending'), working: t('执行中', 'Working'), checking: t('正在核对', 'Checking delivery'),
  attention: t('需要处理', 'Needs attention'),
};
const symbols = { sending: '◷', working: '◉', checking: '↻', attention: '⚠' };

/** The second stroke appears only when the destination confirms this message. */
export function MessageReceipt({ state, received, stored = true }: { state: ReceiptState; received?: boolean; stored?: boolean }) {
  const delivered = state === 'done' || (received ?? (state === 'received' || state === 'working'));
  const mark = state === 'sending' || !stored ? undefined : delivered ? 'received' : 'sent';
  const previous = useRef(mark);
  const second = useRef<SVGPathElement>(null);
  useLayoutEffect(() => {
    const newlyReceived = previous.current === 'sent' && mark === 'received';
    previous.current = mark;
    if (!newlyReceived || window.matchMedia?.('(prefers-reduced-motion: reduce)').matches) return;
    const animation = second.current?.animate?.([
      { strokeDashoffset: '16' }, { strokeDashoffset: '0' },
    ], { duration: 340, easing: 'cubic-bezier(0,0,0.58,1)' });
    return () => animation?.cancel();
  }, [mark]);
  const label = mark && state !== mark ? labels[mark] + ' · ' + labels[state] : labels[state];
  return <span className="message-receipt" data-receipt={mark} data-phase={state} role="img" aria-label={label} title={label}>
    {state !== 'sent' && state !== 'received' && state !== 'done' && <span aria-hidden="true">{symbols[state]} {labels[state]}</span>}
    {mark && <svg width="17" height="11" viewBox="0 0 16 10" fill="none" stroke="currentColor" strokeWidth="1.45"
      strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <path d="M1 5.1 4.25 8.5 9.85 1.4" />
      {delivered && <path ref={second} d="m6 6.55 2.4 1.95 5.6-7.1" strokeDasharray="16 18" />}
    </svg>}
  </span>;
}
