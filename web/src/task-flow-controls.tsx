import { useRef, useState, type FormEvent } from 'react';
import type { CollabProject, CollabTask } from '../../src/shared/collaboration';
import { issueReference, type IssueReference } from '../../src/shared/issue-reference';
import { dateLocale, t } from './i18n';

type Commit = (action: string, payload: Record<string, unknown>) => Promise<CollabProject | undefined>;
type Common = { projectId: string; busy: boolean; commit: Commit };
const timestamp = new Intl.DateTimeFormat(dateLocale, { dateStyle: 'short', timeStyle: 'medium' });

export function IssueLinks({ projectId, links = [], taskId, runId, busy, commit, editable }: Common & {
  links?: IssueReference[]; taskId?: string; runId?: string; editable: boolean;
}) {
  const [url, setUrl] = useState('');
  const [invalid, setInvalid] = useState(false);
  const address = taskId ? { taskId } : { runId };
  if (!editable && !links.length) return null;
  async function add(event: FormEvent) {
    event.preventDefault();
    try { issueReference(url); } catch { setInvalid(true); return; }
    const updated = await commit('collab.linkIssue', { projectId, ...address, url, operation: 'add' });
    if (updated) setUrl('');
  }
  return <details className="collab-flow-issues"><summary>{t('关联工单', 'Issue links')} · {links.length}</summary>
    {links.map(link => <div key={link.url} className="collab-flow-row"><a href={link.url} target="_blank" rel="noopener noreferrer">
      {link.provider} · {link.label}</a>
      {editable && <button type="button" disabled={busy} aria-label={t('解除关联 ', 'Unlink ') + link.label}
        onClick={() => void commit('collab.linkIssue', { projectId, ...address, url: link.url, operation: 'remove' })}>{t('解除关联', 'Unlink')}</button>}
    </div>)}
    {editable && links.length < 8 && <form onSubmit={add} className="collab-fields">
      <label>{t('工单链接', 'Issue URL')}<input type="url" value={url} maxLength={2048} required placeholder="https://…" disabled={busy}
        onChange={e => { setUrl(e.currentTarget.value); setInvalid(false); }} /></label>
      {invalid && <p className="collab-error" role="alert">{t('请输入 GitHub、GitLab、Jira 或 Linear 的 HTTPS 工单链接。', 'Enter an HTTPS issue URL for GitHub, GitLab, Jira or Linear.')}</p>}
      <button type="submit" disabled={busy || !url.trim()}>{t('关联工单', 'Link issue')}</button>
    </form>}
  </details>;
}

export function RunStartGate({ projectId, runId, gateId, tasks, locked, owner, busy, commit }: Common & {
  runId: string; gateId?: string; tasks: CollabTask[]; locked: boolean; owner: boolean;
}) {
  const gates = tasks.filter(task => task.decisionGate);
  const selected = gates.find(task => task.id === gateId);
  if (!gates.length || (!selected && (locked || !owner))) return null;
  return <div className="collab-flow-row">
    {owner && !locked ? <label>{t('开工决策门', 'Start gate')}
      <select value={gateId ?? ''} disabled={busy} onChange={e => void commit('collab.setRunGate',
        { projectId, runId, gateId: e.currentTarget.value || null })}>
        <option value="">{t('确认方案后可开工', 'Start after plan confirmation')}</option>
        {gates.map(gate => <option key={gate.id} value={gate.id}>{gate.title}</option>)}
      </select></label> : selected && <strong>{selected.title}</strong>}
    {selected && <span>{selected.decisionGate?.releasedAt
      ? t('已放行', 'Released') + ' · ' + selected.decisionGate.releasedName
      : t('放行前 Worker 等待', 'Workers wait for release')}</span>}
    {owner && selected && !selected.decisionGate?.releasedAt && <button type="button" disabled={busy ||
      selected.prerequisiteIds?.some(id => !tasks.some(task => task.id === id && task.status === 'completed'))}
      onClick={() => void commit('collab.releaseDecisionGate', { projectId, taskId: selected.id })}>{t('放行', 'Release')}</button>}
  </div>;
}

export function TaskFlowControls({ projectId, tasks, busy, owner, viewerId, commit }: Common & {
  tasks: CollabTask[]; owner: boolean; viewerId?: string;
}) {
  const [title, setTitle] = useState('');
  const [prerequisites, setPrerequisites] = useState<string[]>([]);
  const [selectedId, setSelectedId] = useState('');
  const pending = useRef({ signature: '', id: '' });
  const selected = tasks.find(task => task.id === selectedId) ?? tasks[0];
  const gates = tasks.filter(task => task.decisionGate);
  const schedules = tasks.filter(task => task.schedule);
  async function create(event: FormEvent) {
    event.preventDefault();
    const signature = JSON.stringify([projectId, title.trim(), prerequisites]);
    if (pending.current.signature !== signature) pending.current = { signature, id: crypto.randomUUID() };
    const result = await commit('collab.addDecisionGate', { projectId, gateId: pending.current.id, title: title.trim(), prerequisiteIds: prerequisites });
    if (result) { pending.current.signature = ''; setTitle(''); setPrerequisites([]); }
  }
  if (!owner && !tasks.length) return null;
  return <section className="collab-section collab-flow">
    {owner && <details><summary>{t('创建决策门', 'Create decision gate')}</summary>
      <form onSubmit={create} className="collab-fields"><label>{t('需要确认的事项', 'Decision to approve')}
        <input value={title} required maxLength={160} disabled={busy} onChange={e => setTitle(e.currentTarget.value)} /></label>
        {!!tasks.length && <label>{t('所需前置任务（可多选）', 'Required tasks (select multiple)')}
          <select multiple value={prerequisites} disabled={busy} onChange={event => setPrerequisites(Array.from(event.currentTarget.selectedOptions, option => option.value))}>
            {tasks.filter(task => task.status !== 'cancelled').map(task => <option value={task.id} key={task.id}>{task.title}</option>)}</select>
        </label>}
        <p className="collab-help">{t('创建后，在后续任务的「等待任务」中选择这个决策门。', 'Choose this gate as the prerequisite for downstream tasks.')}</p>
        <button type="submit" disabled={busy || !title.trim()}>{t('创建决策门', 'Create decision gate')}</button>
      </form></details>}
    {!!gates.length && <section><h3>{t('人工决策', 'Decision gates')}</h3>{gates.map(task => {
      const gate = task.decisionGate!;
      const blocked = task.prerequisiteIds?.some(id => !tasks.some(row => row.id === id && row.status === 'completed'));
      return <div key={task.id} className="collab-flow-row"><strong>{task.title}</strong>
        {gate.releasedAt ? <span>{t('已放行', 'Released')} · {gate.releasedName ?? gate.releasedBy} · {timestamp.format(gate.releasedAt)}</span>
          : <><span>{blocked ? t('等待前置任务', 'Waiting on prerequisites') : t('待人工放行', 'Awaiting release')}</span>
            {owner && <button type="button" disabled={busy || blocked} onClick={() => void commit('collab.releaseDecisionGate', { projectId, taskId: task.id })}>
              {t('放行', 'Release')}</button>}</>}
      </div>;
    })}</section>}
    {!!schedules.length && <section><h3>{t('定时任务记录', 'Scheduled task history')}</h3>{schedules.map(task => {
      const schedule = task.schedule!;
      return <div className="collab-flow-row" key={task.id}><strong>{task.title}</strong><time dateTime={new Date(schedule.at).toISOString()}>{timestamp.format(schedule.at)}</time>
        <span>{schedule.cancelledAt ? t('已取消', 'Cancelled') + ' · ' + timestamp.format(schedule.cancelledAt)
          : schedule.startedAt ? t('已启动', 'Started') + ' · ' + timestamp.format(schedule.startedAt)
          : t('到时等待符合条件的节点认领', 'At the scheduled time an eligible worker can claim it')}</span>
        {task.status === 'queued' && !schedule.startedAt && (owner || viewerId === schedule.createdBy) && <button type="button" disabled={busy}
          onClick={() => void commit('collab.cancelScheduled', { projectId, taskId: task.id })}>{t('取消定时', 'Cancel schedule')}</button>}
      </div>;
    })}</section>}
    {selected && <details><summary>{t('任务工单', 'Task issue links')}</summary>
      <label>{t('任务', 'Task')}<select value={selected.id} onChange={e => setSelectedId(e.currentTarget.value)}>
        {tasks.map(task => <option key={task.id} value={task.id}>{task.title}</option>)}</select></label>
      <IssueLinks key={selected.id} taskId={selected.id} projectId={projectId} links={selected.issueLinks}
        editable={owner || (!!viewerId && selected.schedule?.createdBy === viewerId)} busy={busy} commit={commit} />
    </details>}
  </section>;
}
