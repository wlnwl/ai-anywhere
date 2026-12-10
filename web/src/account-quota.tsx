import { dateLocale, t } from './i18n';

type LimitWindow = {
  usedPercent: number;
  windowDurationMins: number | null;
  resetsAt: number | null;
};
type Limit = {
  limitId: string | null;
  limitName: string | null;
  primary: LimitWindow | null;
  secondary: LimitWindow | null;
};
export type RateLimits = {
  provider?: string;
  unavailableReason?: string;
  rateLimits: Limit | null;
  rateLimitsByLimitId: Record<string, Limit> | null;
};
export type QuotaState =
  | { status: 'loading' | 'unavailable' }
  | { status: 'ready'; limits: RateLimits };

const percentage = new Intl.NumberFormat(dateLocale, { style: 'percent', maximumFractionDigits: 1 });
const resetDate = new Intl.DateTimeFormat(dateLocale, {
  month: 'numeric', day: 'numeric', hour: '2-digit', minute: '2-digit',
});

function windowLabel(minutes: number | null, role: 'primary' | 'secondary') {
  if (minutes && minutes % 1440 === 0) {
    const days = minutes / 1440;
    return t(`${days} 天额度`, `${days}-day limit`);
  }
  if (minutes && minutes % 60 === 0) {
    const hours = minutes / 60;
    return t(`${hours} 小时额度`, `${hours}-hour limit`);
  }
  if (minutes) return t(`${minutes} 分钟额度`, `${minutes}-minute limit`);
  return role === 'primary' ? t('主要时段', 'Primary window') : t('次要时段', 'Secondary window');
}

function quotaGroups(limits: RateLimits) {
  const entries = new Map(Object.entries(limits?.rateLimitsByLimitId || {}));
  const legacy = limits?.rateLimits;
  const mainId = legacy?.limitId || 'codex';
  const main = entries.get(mainId) ?? legacy;
  entries.delete(mainId);
  const groups = main ? [[mainId, main] as const, ...entries] : [...entries];
  return groups.flatMap(([id, limit]) => {
    const windows = (['primary', 'secondary'] as const).flatMap(role => {
      const window = limit?.[role];
      return window && Number.isFinite(window.usedPercent) ? [{ role, window }] : [];
    });
    return windows.length ? [{ id, name: limit.limitName || id, windows }] : [];
  });
}

function AntigravityQuota({ state }: { state: QuotaState }) {
  const limits = state.status === 'ready' ? state.limits : null;
  const groups = new Map<string, { id: string; minutes: number | null; window: LimitWindow | null }[]>();
  for (const [id, limit] of Object.entries(limits?.rateLimitsByLimitId || {})) {
    const name = limit.limitName || id;
    const windows = groups.get(name) || [];
    const minutes = limit.primary?.windowDurationMins
      ?? (id.endsWith('-weekly') ? 10080 : id.endsWith('-5h') ? 300 : null);
    windows.push({ id, minutes, window: limit.primary });
    groups.set(name, windows);
  }
  if (!groups.size) {
    const notice = state.status === 'loading' ? t('正在读取额度…', 'Loading limits…')
      : limits?.unavailableReason === 'authentication_required' ? t('请在这台电脑上登录 agy 后刷新。', 'Sign into agy on this computer and refresh.')
      : t('暂未获取额度，请刷新后重试。', 'Quota unavailable. Refresh to try again.');
    return <p role="status">{notice}</p>;
  }
  return <div className="agy-quota-groups">
    {[...groups].map(([name, windows]) => <section className="agy-quota-group" key={name}>
      <h4>{name}</h4>
      <div className="agy-quota-windows">{windows.sort((a, b) => (a.minutes ?? Infinity) - (b.minutes ?? Infinity)).map(({ id, minutes, window }) => {
        const remaining = window && Number.isFinite(window.usedPercent) ? Math.max(0, Math.min(100, 100 - window.usedPercent)) : null;
        const label = minutes === 10080 ? t('每周', 'Weekly') : minutes === 300 ? t('5 小时', '5-hour') : minutes ? windowLabel(minutes, 'primary') : id;
        const formatted = remaining === null ? t('未获取', 'Unavailable') : percentage.format(remaining / 100);
        const reset = window?.resetsAt ? new Date(window.resetsAt * 1000) : null;
        return <div className="agy-quota-window" key={id}>
          <div className="agy-quota-reading">
            <svg viewBox="0 0 32 32" aria-hidden="true" focusable="false">
              <circle className="agy-quota-track" cx="16" cy="16" r="12" />
              {remaining !== null && remaining > 0 && <circle className="agy-quota-arc" cx="16" cy="16" r="12"
                pathLength="100" strokeDasharray={`${remaining} 100`} transform="rotate(-90 16 16)" />}
            </svg>
            <span>{label}<strong>{remaining === null ? formatted : t(`剩余 ${formatted}`, `${formatted} remaining`)}</strong></span>
          </div>
          {reset && Number.isFinite(reset.getTime()) && <small>{t('重置于', 'Resets')} <time dateTime={reset.toISOString()}>{resetDate.format(reset)}</time></small>}
        </div>;
      })}</div>
    </section>)}
  </div>;
}

export function AccountQuota({ state, provider }: { state: QuotaState; provider?: 'codex' | 'antigravity' }) {
  if (provider === 'antigravity' || (state.status === 'ready' && state.limits.provider === 'antigravity')) {
    return <AntigravityQuota state={state} />;
  }
  const groups = state.status === 'ready' ? quotaGroups(state.limits) : [];
  const notice = state.status === 'loading'
    ? t('正在读取额度…', 'Loading limits…')
    : state.status === 'unavailable'
      ? t('暂时无法读取额度，请刷新后重试。', 'Could not load limits. Refresh to try again.')
      : t('当前账号暂无可显示的额度。', 'No limits are available for this account.');
  return (
    <div className="account-dialog-quota">
      <h3>{t('Codex 额度', 'Codex limits')}</h3>
      {!groups.length && <p role="status">{notice}</p>}
      {groups.map(({ id, name, windows }) => (
        <div className="account-quota-group" key={id}>
          {(groups.length > 1 || id !== 'codex') && <h4>{id === 'codex' ? 'Codex' : name}</h4>}
          {windows.map(({ role, window }) => {
            const label = windowLabel(window.windowDurationMins, role);
            const remaining = Math.min(100, Math.max(0, 100 - window.usedPercent));
            const formatted = percentage.format(remaining / 100);
            const reset = window.resetsAt ? new Date(window.resetsAt * 1000) : null;
            return (
              <div className="account-quota-window" key={role}>
                <div>
                  <span>{label}</span>
                  <strong>{t(`剩余 ${formatted}`, `${formatted} remaining`)}</strong>
                </div>
                <meter min={0} max={100} value={remaining} aria-label={label} />
                {reset && Number.isFinite(reset.getTime()) && (
                  <p>{t('重置于', 'Resets')} <time dateTime={reset.toISOString()}>{resetDate.format(reset)}</time></p>
                )}
              </div>
            );
          })}
        </div>
      ))}
    </div>
  );
}
