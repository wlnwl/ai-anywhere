import type { CollabTask } from '../../src/shared/collaboration';
import { dateLocale, t } from './i18n';

type Check = NonNullable<NonNullable<CollabTask['roomManaged']>['checklist']>[number];

export function AcceptanceChecklist({ items }: { items: Check[] }) {
  const passed = items.filter(item => item.status === 'passed').length;
  return <details className="managed-checklist" open={passed < items.length}>
    <summary>{t('验收清单', 'Acceptance checks')} · {passed}/{items.length}</summary>
    <ul>{items.map(({ label, status, evidence }, i) => <li key={i}>
      <b data-result={status}>{status === 'passed' ? t('通过', 'Passed') :
        status === 'missing' ? t('缺失', 'Missing') : t('待验', 'Pending')}</b>
      <span>{label}{evidence && <small>{evidence}</small>}</span>
    </li>)}</ul>
  </details>;
}

export function Handover({ value, name }: { value: NonNullable<CollabTask['handover']>; name: (id: string) => string }) {
  return <p className="managed-handover">{t('自动接管', 'Handover')} · {name(value.from)} → {name(value.to)}
    {' · '}{new Date(value.at).toLocaleString(dateLocale)}{value.reason && ' · ' + value.reason}</p>;
}
