import { useState, type FormEvent } from 'react';
import { managedBounds, managedPolicy } from '../../src/shared/managed-policy';
import type { CollabProject } from '../../src/shared/collaboration';
import { dateLocale, t } from './i18n';

export type ProjectPolicy = {
  project: CollabProject;
  canManage: boolean;
  busy: boolean;
  commit: (action: string, payload: Record<string, unknown>, onError?: (message: string, code: string) => void) =>
    Promise<CollabProject | undefined>;
};
type Memory = NonNullable<CollabProject['memory']>[number];
const labels = { rule: t('用户要求', 'Rule'), fact: t('已验证事实', 'Verified fact'), lesson: t('经验与教训', 'Lesson') };

export function ProjectMemory({ project, canManage, busy, commit, suggestion }: ProjectPolicy & { suggestion?: string }) {
  const [draft, setDraft] = useState<Pick<Memory, 'kind' | 'text'> & Partial<Pick<Memory, 'id' | 'updatedAt'>>>();
  const [deleting, setDeleting] = useState<Memory>();
  const [notice, setNotice] = useState('');
  const [error, setError] = useState('');
  const entries = project.memory ?? [];
  function edit(entry?: Memory) {
    setDeleting(undefined);
    setDraft(entry ? { id: entry.id, updatedAt: entry.updatedAt, kind: entry.kind, text: entry.text } : { kind: suggestion ? 'lesson' : 'rule', text: suggestion || '' });
    setNotice('');
    setError('');
  }
  async function save(event: FormEvent) {
    event.preventDefault();
    if (!draft?.text.trim() || draft.text.length > 1200 || !canManage || busy || stale) return;
    setError('');
    const result = await commit('collab.saveMemory', { projectId: project.id, kind: draft.kind, text: draft.text.trim(),
      ...(draft.id && { id: draft.id, expectedAt: draft.updatedAt }) }, setError);
    if (result) {
      setDraft(undefined);
      setNotice(t('已保存，后续任务和项目聊天将使用更新后的记忆。', 'Saved for future tasks and project chat.'));
    }
  }
  async function remove(entry: Memory) {
    const result = await commit('collab.deleteMemory', { projectId: project.id, id: entry.id, expectedAt: entry.updatedAt }, setError);
    if (result) {
      setDeleting(undefined);
      setNotice(t('已移除这条记忆。', 'Memory removed.'));
    }
  }
  const stale = !!draft?.id && entries.find(row => row.id === draft.id)?.updatedAt !== draft.updatedAt;
  const editor = <>
    {canManage && draft && <form className="collab-fields" onSubmit={save}>
      <label>{t('类型', 'Category')}
        <select value={draft.kind} disabled={busy} onChange={e => setDraft({ ...draft, kind: e.currentTarget.value as Memory['kind'] })}>
          {Object.entries(labels).map(([id, name]) => <option key={id} value={id}>{name}</option>)}
        </select>
      </label>
      <label>{t('记忆内容', 'Memory')} · {draft.text.length}/1200
        <textarea autoFocus rows={4} required maxLength={Math.max(1200, draft.text.length)} value={draft.text} disabled={busy}
          placeholder={t('例如，Android 构建使用 JDK 21，最低支持 Android 13。', 'For example, build with JDK 21 and support Android 13 or later.')}
          onChange={e => setDraft({ ...draft, text: e.currentTarget.value })} />
      </label>
      {draft.text.length > 1200 && <p className="collab-error">{t('请精简到 1200 字以内。', 'Shorten to at most 1,200 characters.')}</p>}
      {stale && <p className="collab-error">{t('这条记忆已在其他设备上更新。请保留需要的文字，取消后重新编辑。',
        'Another device changed this memory. Copy any needed text and reopen the editor.')}</p>}
      <div className="collab-channel-actions">
        <button className="collab-primary" type="submit" disabled={busy || !draft.text.trim() || draft.text.length > 1200 || stale}>{t('保存记忆', 'Save memory')}</button>
        <button type="button" disabled={busy} onClick={() => { setDraft(undefined); setError(''); }}>{t('取消', 'Cancel')}</button>
      </div>
    </form>}
    {error && <p role="alert" className="collab-error">{error}</p>}
    {notice && <p role="status">{notice}</p>}
  </>;
  if (suggestion) return canManage ? <div className="project-memory-suggestion">
    {!draft && !notice && <button type="button" disabled={busy || entries.length >= 32} onClick={() => edit()}>
      {t('存入项目记忆', 'Save to project memory')}</button>}
    {draft && <p className="collab-help">{t('将共享给「' + project.name + '」。请先核对内容，移除密钥、密码和私人资料。',
      'Visible to ' + project.name + '. Review the draft and remove credentials and personal data before saving.')}</p>}
    {editor}
  </div> : null;
  return <details className="collab-section project-memory">
    <summary>{t('项目长期记忆', 'Project memory')} · {entries.length}/32</summary>
    <p className="collab-help">{t('项目成员共享。后续项目任务和协作聊天可使用这些记录，请勿填写密码、密钥和私人资料。',
      'Shared within this project and used in future tasks and project chats. Keep credentials and personal data out.')}</p>
    {!canManage && <p className="collab-meta">{t('仅团队管理员可维护项目记忆。', 'Only the owner can manage project memory.')}</p>}
    {canManage && !draft && <button type="button" disabled={busy || entries.length >= 32} onClick={() => edit()}>
      {t('添加记忆', 'Add memory')}</button>}
    {editor}
    {entries.map(entry => <article key={entry.id}>
      <span className="collab-meta">{labels[entry.kind]} · {entry.author} · {new Date(entry.updatedAt).toLocaleString(dateLocale)}</span>
      <p>{entry.text}</p>
      {canManage && !draft && <div className="collab-channel-actions">
        {deleting?.id === entry.id && deleting.updatedAt === entry.updatedAt ? <>
          <button type="button" disabled={busy} onClick={() => void remove(entry)}>{t('确认删除', 'Confirm deletion')}</button>
          <button type="button" disabled={busy} onClick={() => setDeleting(undefined)}>{t('取消', 'Cancel')}</button>
        </> : <>
          <button type="button" disabled={busy} onClick={() => edit(entry)}>{t('编辑', 'Edit')}</button>
          <button type="button" disabled={busy} onClick={() => { setNotice(''); setError(''); setDeleting(entry); }}>
            {t('删除', 'Delete')}</button>
        </>}
      </div>}
    </article>)}
  </details>;
}


export function ManagedLimits({ project, busy, canManage, commit }: ProjectPolicy) {
  const initial = managedPolicy(project);
  const [values, setValues] = useState(initial);
  const [error, setError] = useState('');
  const labels = {
    maxMinutes: t('整轮时限（分钟）', 'Round limit (minutes)'),
    maxParallel: t('同时执行数', 'Parallel workers'),
    maxReworks: t('最多返工次数', 'Rework limit'),
    maxRepeated: t('相同错误停止次数', 'Stop after repeated errors'),
  };
  const changed = Object.keys(values).some(k => values[k as keyof typeof values] !== initial[k as keyof typeof values]);
  const eligible = !!project.coordinatorRoom?.managed && !!project.failoverRoutes?.length;
  return <details className="collab-section managed-limits">
    <summary>{t('托管 4.0 · 执行限额与权限', 'Managed 4.0 · Limits and permissions')}</summary>
    <p className="collab-help">{t('一轮从拟案到汇总共用时限。到期后停止新派工，已运行的步骤先核对结果。', 'One deadline covers drafting through summary. Stop new assignments at the limit and reconcile running work.')}</p>
    <div className="collab-fields">
      {(Object.keys(labels) as (keyof typeof labels)[]).map(key => {
        const [min, max] = managedBounds[key];
        return <label key={key}>{labels[key]} · {min}–{max}
          <input name={key} type="number" inputMode="numeric" min={min} max={max} step={1} disabled={!canManage || busy}
            value={Number.isNaN(values[key]) ? '' : values[key]}
            onChange={e => setValues({ ...values, [key]: e.currentTarget.value === '' ? NaN : Number(e.currentTarget.value) })} />
        </label>;
      })}
      <label><input name="diagnostics" type="checkbox" disabled={!canManage || busy} checked={values.diagnostics}
        onChange={e => setValues({ ...values, diagnostics: e.currentTarget.checked })} />
        {t('自动检查 Android SDK、Java 和 ADB（只读）', 'Allow read-only Android SDK, Java and ADB checks')}</label>
      <label><input name="writeTransfer" type="checkbox" disabled={!canManage || busy || !eligible} checked={values.writeTransfer}
        onChange={e => setValues({ ...values, writeTransfer: e.currentTarget.checked })} />
        {t('允许候补接管已停止的写入', 'Allow backups to resume a stopped write')}</label>
      <p className="collab-help">{eligible ? t('原进程已停止且门下省退回后，候补只在同一基线的新工作树接收可核对的文本补丁。结果不明时暂停。', 'After a confirmed stop and review, only a verified text patch may move to a fresh worktree on the same baseline. Uncertain runs stay paused.') :
        t('先开启托管并保存候补节点，再授权写入接管。', 'Enable managed mode and save backup workers before granting write transfer.')}</p>
      {error && <p role="alert" className="collab-error">{error}</p>}
      {canManage && <div className="collab-channel-actions">
        <button type="button" className="collab-primary" disabled={!changed || busy}
          onClick={() => {
            for (const key of Object.keys(labels) as (keyof typeof labels)[]) {
              const [min, max] = managedBounds[key];
              if (!Number.isInteger(values[key]) || values[key] < min || values[key] > max)
                return setError(labels[key] + t(' 请输入整数 ', ' must be an integer ') + min + '–' + max);
            }
            void commit('collab.setManagedPolicy', { projectId: project.id, policy: values }, setError);
          }}>{t('保存托管设置', 'Save managed settings')}</button>
        {changed && <button type="button" disabled={busy} onClick={() => { setValues(initial); setError(''); }}>{t('取消', 'Cancel')}</button>}
      </div>}
    </div>
  </details>;
}

export function ProjectFailover({ project, canManage, busy, commit, agents, name }: ProjectPolicy & {
  agents: { id: string; runtime: string; name: string; availability: string }[];
  name: (id: string) => string;
}) {
  const initial = project.failoverRoutes ?? [];
  const [routes, setRoutes] = useState(initial);
  const [error, setError] = useState('');
  const available = agents.filter(agent => !agent.id.startsWith('api:') &&
    (agent.runtime === 'codex' || agent.runtime === 'antigravity'));
  const modified = JSON.stringify(initial) !== JSON.stringify(routes);
  const invalid = routes.some(id => !available.some(agent => agent.id === id));
  function promote(i: number) {
    const next = [...routes];
    [next[i - 1], next[i]] = [next[i], next[i - 1]];
    setRoutes(next);
  }
  return <details className="collab-section project-failover">
    <summary>{t('Agent 故障接管', 'Agent failover')} · {initial.length ?
      t(initial.length + ' 个候补', initial.length + ' backups') : t('已关闭', 'Off')}</summary>
    <p className="collab-help">{t('三省六部托管中的只读步骤遇到节点或模型故障时，按顺序尝试其他已启用的电脑。自动跳过原节点。写入接管须在托管设置另行授权。',
      'When a managed read-only step loses its worker or model, try other enabled computers in order. Skip the original worker. Write transfer requires a separate grant.')}</p>
    {routes.map((id, index) => {
      const agent = available.find(row => row.id === id);
      return <div className="collab-channel-actions" key={id}>
        <span>{index + 1}. {agent?.name || name(id)} · {agent?.availability || t('已停用', 'Unavailable')}</span>
        {canManage && <>
          {index > 0 && <button type="button" disabled={busy} onClick={() => promote(index)}>{t('上移', 'Move up')}</button>}
          <button type="button" disabled={busy} onClick={() => setRoutes(routes.filter(item => item !== id))}>{t('移除', 'Remove')}</button>
        </>}
      </div>;
    })}
    {canManage && <div className="collab-fields">
      <label>{t('添加候补节点', 'Add a backup worker')} · {routes.length}/4
        <select value="" disabled={busy || routes.length >= 4 || !available.length}
          onChange={event => { if (event.currentTarget.value) setRoutes([...routes, event.currentTarget.value]); }}>
          <option value="">{available.length ? t('选择 Codex 或 agy', 'Select Codex or agy') :
            t('请先启用电脑上的 Codex 或 agy', 'Enable a Codex or agy worker first')}</option>
          {available.filter(agent => !routes.includes(agent.id)).map(agent =>
            <option key={agent.id} value={agent.id}>{agent.name} · {agent.availability}</option>)}
        </select>
      </label>
      {invalid && <p className="collab-help">{t('请移除已停用的节点后保存。', 'Remove disabled workers before saving.')}</p>}
      {error && <p role="alert" className="collab-error">{error}</p>}
      <div className="collab-channel-actions">
        <button type="button" className="collab-primary" disabled={busy || invalid || !modified}
          onClick={() => void commit('collab.setFailover', {projectId: project.id, routes}, setError)}>
          {routes.length || !initial.length ? t('保存接管顺序', 'Save backup order') : t('关闭故障接管', 'Disable failover')}
        </button>
        {modified && <button type="button" disabled={busy} onClick={() => { setRoutes(initial); setError(''); }}>{t('取消', 'Cancel')}</button>}
      </div>
    </div>}
  </details>;
}
