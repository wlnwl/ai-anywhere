import { useState } from 'react';
import type { CollabProject, CollabTask } from '../../src/shared/collaboration';
import { dateLocale, t } from './i18n';
import { RoomAttachmentList, type AttachmentAccess } from './room-attachments';
import { reportText, type ManagedRound } from './work-center';
import './managed-progress.css';

export function downloadText(filename: string, text: string) {
  const url = URL.createObjectURL(new Blob([text], { type: 'text/plain;charset=utf-8' }));
  const link = document.createElement('a');
  link.href = url;
  link.download = filename;
  document.body.append(link);
  link.click();
  link.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

export function Patch({ task, load, preview }: { task: CollabTask; load?: (taskId: string) => Promise<string>; preview?: boolean }) {
  const [patch, setPatch] = useState<string>();
  const [loading, setLoading] = useState(false);
  const [failed, setFailed] = useState(false);
  const save = (content: string) => downloadText(task.id + '.patch', content);
  async function open() {
    if (!load) return;
    setLoading(true);
    setFailed(false);
    try {
      const content = await load(task.id);
      if (preview) setPatch(content);
      else save(content);
    } catch {
      setFailed(true);
    } finally {
      setLoading(false);
    }
  }
  return <div className={preview ? 'center-patch' : 'managed-patch'}>
    <code title={task.worktreePatchHash}>SHA-256 · {task.worktreePatchHash?.slice(0, 12)}</code>
    {patch == null
      ? <button type="button" disabled={loading || !load} onClick={() => void open()}>
          {loading ? t('读取中…', 'Loading…') : preview ? t('查看补丁', 'View patch') : t('下载补丁', 'Download patch')}</button>
      : <><button type="button" onClick={() => setPatch(undefined)}>{t('收起', 'Hide')}</button>
          <button type="button" onClick={() => save(patch)}>{t('下载补丁', 'Download patch')}</button>
          <pre dir="ltr">{patch || t('没有代码改动', 'No changes')}</pre></>}
    {failed && <span role="alert">{t('读取或校验补丁失败，请重试。', 'Could not read or verify this patch. Try again.')}</span>}
  </div>;
}

// A room export is the accepted handoff. The full center export retains the audit trail.
export function ManagedDelivery({ run, project, title, access, loadPatch }: {
  run: ManagedRound; project: CollabProject; title: string; access?: AttachmentAccess; loadPatch?: (taskId: string) => Promise<string>;
}) {
  const { summary, workers } = run;
  if (!run.accepted || !summary) return null;
  const files = workers.flatMap(task => task.publicationArtifacts ?? []);
  const tests = workers.flatMap(task => task.publicationTests ?? []);
  const exportReport = () => downloadText('AI-Anywhere-' + summary.id + '.txt', reportText({
    title, project, updated: summary.updatedAt, state: 'completed', tasks: [summary, ...workers], replaced: [],
  }));
  return <div className="managed-delivery">
    <div className="managed-actions">
      <strong>{t('本轮交付', 'Deliverables')}</strong>
      {!!tests.length && <span>{t('测试通过', 'Tests passed')} {tests.filter(test => test.exitCode === 0).length}/{tests.length}</span>}
      <button type="button" className="managed-export" onClick={exportReport}>{t('导出报告', 'Export report')}</button>
    </div>
    {!!files.length && <RoomAttachmentList files={files} access={access} />}
    {workers.map(task => task.worktreePatchHash && <Patch key={task.id} task={task} load={loadPatch} />)}
  </div>;
}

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
