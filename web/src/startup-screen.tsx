import { useEffect, useState } from 'react';
import { t } from './i18n';

export function StartupScreen({ status, onRetry }: { status: string; onRetry?: () => void }) {
  const [slow, setSlow] = useState(false);
  const [attempt, setAttempt] = useState(0);
  const canRetry = Boolean(onRetry);
  useEffect(() => {
    if (!canRetry) return;
    const timer = setTimeout(() => setSlow(true), 3500);
    return () => clearTimeout(timer);
  }, [canRetry, attempt]);

  return (
    <main className="startup-shell" aria-label="AI Anywhere">
      <header className="startup-bar"><img src="/icons/ai-anywhere-32.png" width="20" height="20" alt="" />AI Anywhere</header>
      <div className="startup-content">
        <div className="startup-sidebar" aria-hidden="true"><i /><i /><i /></div>
        <div className="startup-stage">
          <span role="status">{status}</span>
          {slow && onRetry && <button type="button" onClick={() => {
            setSlow(false);
            setAttempt(value => value + 1);
            onRetry();
          }}>{t('重新连接', 'Reconnect')}</button>}
        </div>
      </div>
    </main>
  );
}
