import { useLayoutEffect, useRef } from 'react';
import { t } from './i18n';

export type ReceiptState = 'sent' | 'received';

/** The second stroke appears only when the destination confirms this message. */
export function MessageReceipt({ state }: { state: ReceiptState }) {
  const previous = useRef(state);
  const second = useRef<SVGPathElement>(null);
  useLayoutEffect(() => {
    const newlyReceived = previous.current === 'sent' && state === 'received';
    previous.current = state;
    if (!newlyReceived || window.matchMedia?.('(prefers-reduced-motion: reduce)').matches) return;
    const animation = second.current?.animate?.([
      { strokeDashoffset: '16' }, { strokeDashoffset: '0' },
    ], { duration: 340, easing: 'cubic-bezier(0,0,0.58,1)' });
    return () => animation?.cancel();
  }, [state]);
  const label = state === 'received' ? t('对方已收到', 'Received by recipient') : t('已发出', 'Sent');
  return <span className="message-receipt" data-receipt={state} role="img" aria-label={label} title={label}>
    <svg width="17" height="11" viewBox="0 0 16 10" fill="none" stroke="currentColor" strokeWidth="1.45"
      strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <path d="M1 5.1 4.25 8.5 9.85 1.4" />
      {state === 'received' && <path ref={second} d="m6 6.55 2.4 1.95 5.6-7.1" strokeDasharray="16 18" />}
    </svg>
  </span>;
}
