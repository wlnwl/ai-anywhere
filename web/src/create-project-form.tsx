import { useRef, useState, type FormEvent } from 'react';
import type { CollabProject } from '../../src/shared/collaboration';
import { t } from './i18n';

type Route = { id: string; name: string; roomName?: string };

export function CreateProjectForm({ busy, allowCoordinator, routes, source, create }: {
  busy: boolean; allowCoordinator: boolean; routes: Route[]; source?: CollabProject;
  create(payload: Record<string, unknown>): Promise<void>;
}) {
  const [template, setTemplate] = useState('');
  const [lead, setLead] = useState('');
  const [workers, setWorkers] = useState(['']);
  const [paths, setPaths] = useState<Record<string, string>>({});
  const [name, setName] = useState('');
  const [context, setContext] = useState('');
  const pending = useRef({ signature: '', createId: '' });
  const coordinator = allowCoordinator && template === 'coordinator';
  const templateName = t('总指挥聊天室', 'Coordinator room');
  const boundPath = (id: string) => source?.members.find(member => member.deviceId === id && member.enabled)?.workspace;
  const defaultLead = routes.find(route => boundPath(route.id) || route.id.startsWith('api:')) ?? routes[0];
  const leadId = lead || defaultLead?.id || '';
  const workerIds = workers.map(route => route || leadId);
  const selectedRoutes = [...new Set([leadId, ...workerIds])];
  const nativeRoutes = routes.filter(route => !route.id.startsWith('api:') && selectedRoutes.includes(route.id));
  const canCreate = !busy && (coordinator ? selectedRoutes.every(id => routes.some(route => route.id === id)) &&
    nativeRoutes.every(route => boundPath(route.id) || paths[route.id]?.trim()) : !!name.trim());
  const routeOptions = routes.map(route => <option key={route.id} value={route.id}>{route.roomName || route.name}</option>);

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (!canCreate) return;
    const payload = { name: name.trim() || templateName, context: context.trim() };
    if (!coordinator) { await create(payload); return; }
    const unbound = nativeRoutes.filter(route => !boundPath(route.id));
    const setup = { ...payload, roomTemplate: 'coordinator', coordinatorRouteId: leadId, workerRouteIds: workerIds,
      ...(source && nativeRoutes.some(route => boundPath(route.id)) && { sourceProjectId: source.id }),
      ...(unbound.length > 0 && { workspacesByRoute: Object.fromEntries(unbound.map(route => [route.id, paths[route.id].trim()])) }) };
    const signature = JSON.stringify(setup);
    if (pending.current.signature !== signature) pending.current = { signature, createId: crypto.randomUUID() };
    await create({ ...setup, createId: pending.current.createId });
  }

  return <form className="collab-section collab-fields project-create-form" onSubmit={submit}>
    <h3>{t('新建共享项目', 'Create a shared project')}</h3>
    {allowCoordinator && <label>{t('项目模板', 'Project template')}
      <select name="roomTemplate" value={template} onChange={event => setTemplate(event.target.value)} disabled={busy}>
        <option value="">{t('空白项目', 'Blank project')}</option>
        <option value="coordinator">{templateName}</option>
      </select></label>}
    <label>{t('项目名称', 'Project name')}<input name="name" maxLength={120} required={!coordinator}
      placeholder={coordinator ? templateName : undefined} pattern=".*\S.*" disabled={busy}
      value={name} onChange={event => setName(event.target.value)} /></label>
    {coordinator && <>
      <p className="collab-help">{t('在群里说出目标，总指挥会给执行 Bot 分工，再把结果汇总到原消息下。', 'Describe your goal in chat. The coordinator delegates to worker bots and summarizes their results in the same thread.')}</p>
      {routes.length ? <>
        <label>{t('总指挥使用的 Agent', 'Agent for the coordinator')}
          <select name="coordinatorRouteId" value={leadId} disabled={busy} onChange={event => setLead(event.target.value)}>{routeOptions}</select></label>
        <details className="collab-fields"><summary>{t('执行 Bot', 'Worker bots')} · {workers.length}</summary>
          {workers.map((value, index) => <div key={index} className="project-worker-choice">
            <label>{t('执行 Bot', 'Worker bot')} {index + 1}
              <select name={'worker-' + index} value={value} disabled={busy} onChange={event => {
                const id = event.target.value;
                setWorkers(workers.map((current, i) => i === index ? id : current));
              }}><option value="">{t('与总指挥使用同一 Agent', 'Use the same agent as the coordinator')}</option>{routeOptions}</select>
            </label>
            {workers.length > 1 && <button type="button" disabled={busy} aria-label={t('移除执行 Bot ', 'Remove worker bot ') + (index + 1)}
              onClick={() => setWorkers(workers.filter((_, i) => i !== index))}>{t('移除', 'Remove')}</button>}
          </div>)}
          {workers.length < 3 && <button type="button" disabled={busy} onClick={() => setWorkers([...workers, ''])}>{t('添加执行 Bot', 'Add worker bot')}</button>}
        </details>
        {nativeRoutes.map(route => boundPath(route.id)
          ? <small className="collab-meta" key={route.id}>{route.name} · {boundPath(route.id)}</small>
          : <label key={route.id}>{t('工作目录', 'Working directory')} · {route.name}
            <input required value={paths[route.id] ?? ''} disabled={busy} name={'workspace-' + route.id}
              placeholder={t('填写该设备上的绝对路径', 'Enter an absolute path on this device')}
              onChange={event => setPaths({ ...paths, [route.id]: event.target.value })} /></label>)}
      </> : <p role="status">{t('请先连接一个在线 Agent 或启用一个 API 通道。', 'Connect an online agent or enable an API channel first.')}</p>}
    </>}
    <label>{t('项目上下文（可选）', 'Project context (optional)')}<textarea name="context" rows={3} maxLength={16000} disabled={busy}
      placeholder={t('目标、仓库地址、分支或开发约定', 'Goals, repository URL, branch, or project conventions')}
      value={context} onChange={event => setContext(event.target.value)} /></label>
    <button className="collab-primary" disabled={!canCreate}>{coordinator ? t('创建并进入聊天室', 'Create and open room') : t('创建项目', 'Create project')}</button>
  </form>;
}
