import { useRef, useState, type FormEvent } from 'react';
import type { CollabProject } from '../../src/shared/collaboration';
import { threeProvincesRoles } from '../../src/shared/three-provinces';
import { t } from './i18n';

type Route = { id: string; name: string; roomName?: string };

const [departmentHead, ...departmentWorkers] = threeProvincesRoles;

export function CreateProjectForm({ busy, allowCoordinator, allowThreeProvinces, routes, source, create }: {
  busy: boolean; allowCoordinator: boolean; allowThreeProvinces: boolean; routes: Route[]; source?: CollabProject;
  create(payload: Record<string, unknown>): Promise<void>;
}) {
  const [template, setTemplate] = useState('');
  const [lead, setLead] = useState('');
  const [workers, setWorkers] = useState(['']);
  const [departmentRoutes, setDepartmentRoutes] = useState(() => departmentWorkers.map(() => ''));
  const [paths, setPaths] = useState<Record<string, string>>({});
  const [name, setName] = useState('');
  const [context, setContext] = useState('');
  const pending = useRef({ signature: '', createId: '' });
  const threeProvinces = allowThreeProvinces && template === 'three-provinces';
  const teamRoom = threeProvinces || (allowCoordinator && template === 'coordinator');
  const coordinatorName = t('总指挥聊天室', 'Coordinator room');
  const courtName = t('三省六部', 'Three Departments and Six Ministries');
  const templateName = threeProvinces ? courtName : coordinatorName;
  const boundPath = (id: string) => source?.members.find(member => member.deviceId === id && member.enabled)?.workspace;
  const defaultLead = routes.find(route => boundPath(route.id) || route.id.startsWith('api:')) ?? routes[0];
  const leadId = lead || defaultLead?.id || '';
  const chosenWorkers = threeProvinces ? departmentRoutes : workers;
  const setChosenWorkers = threeProvinces ? setDepartmentRoutes : setWorkers;
  const workerIds = chosenWorkers.map(route => route || leadId);
  const selectedRoutes = [...new Set([leadId, ...workerIds])];
  const nativeRoutes = routes.filter(route => !route.id.startsWith('api:') && selectedRoutes.includes(route.id));
  const canCreate = !busy && (teamRoom ? selectedRoutes.every(id => routes.some(route => route.id === id)) &&
    nativeRoutes.every(route => boundPath(route.id) || paths[route.id]?.trim()) : !!name.trim());
  const routeOptions = routes.map(route => <option key={route.id} value={route.id}>{route.roomName || route.name}</option>);

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (!canCreate) return;
    const payload = { name: name.trim() || templateName, context: context.trim() };
    if (!teamRoom) { await create(payload); return; }
    const unbound = nativeRoutes.filter(route => !boundPath(route.id));
    const setup = { ...payload, roomTemplate: template, coordinatorRouteId: leadId, workerRouteIds: workerIds,
      ...(source && nativeRoutes.some(route => boundPath(route.id)) && { sourceProjectId: source.id }),
      ...(unbound.length > 0 && { workspacesByRoute: Object.fromEntries(unbound.map(route => [route.id, paths[route.id].trim()])) }) };
    const signature = JSON.stringify(setup);
    if (pending.current.signature !== signature) pending.current = { signature, createId: crypto.randomUUID() };
    await create({ ...setup, createId: pending.current.createId });
  }

  return <form className="collab-section collab-fields project-create-form" onSubmit={submit}>
    <h3>{t('新建共享项目', 'Create a shared project')}</h3>
    {(allowCoordinator || allowThreeProvinces) && <label>{t('项目模板', 'Project template')}
      <select name="roomTemplate" value={teamRoom ? template : ''} onChange={event => setTemplate(event.target.value)} disabled={busy}>
        <option value="">{t('空白项目', 'Blank project')}</option>
        {allowCoordinator && <option value="coordinator">{coordinatorName}</option>}
        {allowThreeProvinces && <option value="three-provinces">{courtName}</option>}
      </select></label>}
    <label>{t('项目名称', 'Project name')}<input name="name" maxLength={120} required={!teamRoom}
      placeholder={teamRoom ? templateName : undefined} pattern=".*\S.*" disabled={busy}
      value={name} onChange={event => setName(event.target.value)} /></label>
    {teamRoom && <>
      <p className="collab-help">{threeProvinces
        ? t('一次创建九个 Bot。中书省起草、门下省复核，审议通过后由尚书省派给六部并汇总。九个角色默认共用下方 Agent。', 'Create all nine bots together. The Secretariat drafts a plan and the Chancellery reviews it. Once approved, the coordinator assigns work to the ministries and collects their results. All nine use the selected agent by default.')
        : t('在群里说出目标，总指挥会给执行 Bot 分工，再把结果汇总到原消息下。', 'Describe your goal in chat. The coordinator delegates to worker bots and summarizes their results in the same thread.')}</p>
      {routes.length ? <>
        <label>{threeProvinces ? t(departmentHead.name + '（总指挥）使用的 Agent', 'Agent for ' + departmentHead.en.name + ' (coordinator)') : t('总指挥使用的 Agent', 'Agent for the coordinator')}
          <select name="coordinatorRouteId" value={leadId} disabled={busy} onChange={event => setLead(event.target.value)}>{routeOptions}</select></label>
        <details className="collab-fields"><summary>{threeProvinces ? t('按角色选择 Agent', 'Choose an agent for each role') : t('执行 Bot', 'Worker bots') + ' · ' + workers.length}</summary>
          {chosenWorkers.map((value, index) => <div key={threeProvinces ? departmentWorkers[index].id : index} className="project-worker-choice">
            <label>{threeProvinces ? t(departmentWorkers[index].name, departmentWorkers[index].en.name) : t('执行 Bot', 'Worker bot') + ' ' + (index + 1)}
              <select name={'worker-' + index} value={value} disabled={busy} onChange={event => {
                const id = event.target.value;
                setChosenWorkers(chosenWorkers.map((current, i) => i === index ? id : current));
              }}><option value="">{t('与总指挥使用同一 Agent', 'Use the same agent as the coordinator')}</option>{routeOptions}</select>
            </label>
            {!threeProvinces && workers.length > 1 && <button type="button" disabled={busy} aria-label={t('移除执行 Bot ', 'Remove worker bot ') + (index + 1)}
              onClick={() => setWorkers(workers.filter((_, i) => i !== index))}>{t('移除', 'Remove')}</button>}
          </div>)}
          {!threeProvinces && workers.length < 3 && <button type="button" disabled={busy} onClick={() => setWorkers([...workers, ''])}>{t('添加执行 Bot', 'Add worker bot')}</button>}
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
    <button className="collab-primary" disabled={!canCreate}>{teamRoom ? t('创建并进入聊天室', 'Create and open room') : t('创建项目', 'Create project')}</button>
  </form>;
}
