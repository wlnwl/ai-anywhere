import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import type { CollabProject } from '../../src/shared/collaboration';
import { LocalAgentPanel, WorkerForm } from './local-agent-panel';
import { WorkspaceHostPicker, workspaceHosts } from './workspace-host-picker';
import { t } from './i18n';
import './create-workspace-dialog.css';

type Route = { id: string; name: string; runtime?: string; host?: string; online?: boolean };
type Request = <T>(action: string, payload: Record<string, unknown>) => Promise<T>;
type Props = {
  projects: CollabProject[];
  initialProjectId: string;
  catalog: Route[];
  busy: boolean;
  owner: boolean;
  request: Request;
  commit(
    action: string,
    payload: Record<string, unknown>,
    onError?: (message: string, code: string) => void
  ): Promise<CollabProject | undefined>;
  applyProject(project: CollabProject): void;
  open(projectId: string, workspaceId: string): void;
  close(): void;
};

export function CreateWorkspaceDialog({
  projects,
  initialProjectId,
  catalog,
  busy,
  owner,
  request,
  commit,
  applyProject,
  open,
  close,
}: Props) {
  const ref = useRef<HTMLDialogElement>(null),
    heading = useId();
  const [projectId, setProject] = useState(initialProjectId);
  const project = projects.find((p) => p.id === projectId);
  const [hostId, setHost] = useState('');
  const [agentId, setAgent] = useState('');
  const [name, setName] = useState('');
  const [more, setMore] = useState(false);
  const [source, setSource] = useState<'add' | 'manage'>();
  const [selectedWorker, setWorker] = useState('');
  const [version, setVersion] = useState(0);
  const [directory, setDirectory] = useState<{ id: string; routes: Route[] }>();
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const submission = useRef({ signature: '', id: '', name: '' });
  useEffect(() => {
    const el = ref.current!;
    el.showModal();
    return () => el.close();
  }, []);
  useEffect(() => {
    if (projectId === initialProjectId && !version) return;
    let current = true;
    request<{ agentCatalog?: Route[] }>('collab.list', { projectId })
      .then((res) => {
        if (current) setDirectory({ id: projectId, routes: res.agentCatalog ?? [] });
      })
      .catch((e) => {
        if (current) setError(String(e instanceof Error ? e.message : e));
      });
    return () => {
      current = false;
    };
  }, [initialProjectId, projectId, version, request]);
  const routes = (directory?.id === projectId ? directory.routes : projectId === initialProjectId ? catalog : []).filter(
    (r) => !r.id.startsWith('api:')
  );
  const members = routes.flatMap((r) => {
    const m = project?.members.find((m) => m.enabled && m.deviceId === r.id);
    return m ? [{ ...r, workspace: m.workspace }] : [];
  });
  const hosts = workspaceHosts(members);
  const host = hosts.find((h) => h.id === hostId) ?? (!hostId ? (hosts.find((h) => h.online) ?? hosts[0]) : undefined);
  const options = members.filter((m) => host?.routeIds.includes(m.id));
  const bots = project?.bots?.filter((b) => host?.routeIds.includes(b.routeId)) ?? [];
  const routeId = options.find((r) => r.id === agentId)?.id ?? bots.find((b) => b.id === agentId)?.routeId ?? options[0]?.id;
  const member = members.find((m) => m.id === routeId);

  async function create(event: FormEvent) {
    event.preventDefault();
    if (!project || !host || !routeId || busy) return;
    setError('');
    setNotice('');
    const names = new Set(project.workspaces?.map((s) => s.name));
    let generatedName = host.label;
    for (let n = 2; names.has(generatedName); n++) generatedName = host.label + ' ' + n;
    const signature = JSON.stringify([project.id, name.trim(), routeId, agentId]);
    if (submission.current.signature !== signature) {
      submission.current = { signature, id: 'workspace:' + crypto.randomUUID(), name: name.trim() || generatedName };
    }
    const { id: createId, name: savedName } = submission.current;
    const payload = { projectId: project.id, name: savedName, routeId, ...(agentId && { agentId }) };
    let failure = '';
    let updated = await commit('collab.createWorkspace', { ...payload, createId }, (message, code) => {
      failure = code;
      setError(message);
    });
    if (!updated && failure === 'request_timeout') {
      try {
        updated = (await request<{ projects: CollabProject[] }>('collab.list', { projectId })).projects.find((p) => p.id === projectId);
      } catch {
        /* Keep the same ID for retry. */
      }
    }
    const saved = updated?.workspaces?.find((s) => s.id === createId);
    if (!updated || !saved || saved.name !== savedName || saved.routeId !== routeId || (saved.agentId ?? '') !== agentId) return;
    if (failure === 'request_timeout') applyProject(updated);
    submission.current = { signature: '', id: '', name: '' };
    setError('');
    if (more) {
      setNotice(t('已创建 ', 'Created ') + saved.name);
      setName('');
    } else open(project.id, saved.id);
  }
  const closeSource = () => {
    setSource(undefined);
    setVersion((v) => v + 1);
    setError('');
  };
  return (
    <dialog
      ref={ref}
      className="workspace-create-dialog"
      aria-labelledby={heading}
      onCancel={(e) => {
        e.preventDefault();
        if (!busy) {
          if (source) closeSource();
          else close();
        }
      }}
    >
      <header>
        <h2 id={heading}>
          {source === 'add'
            ? t('添加主机', 'Add host')
            : source === 'manage'
              ? t('管理主机', 'Manage hosts')
              : t('创建工作区', 'Create workspace')}
        </h2>
        <button type="button" disabled={busy} aria-label={t('关闭', 'Close')} onClick={close}>
          ×
        </button>
      </header>
      {source && project ? (
        <section className="workspace-host-setup">
          <button onClick={closeSource} type="button">
            ← {t('创建工作区', 'Create workspace')}
          </button>
          {source === 'add' && (
            <LocalAgentPanel
              request={request}
              isOwner={owner}
              online={!busy}
              onApproved={(id) => {
                setWorker(id);
                setVersion((v) => v + 1);
              }}
            />
          )}
          <WorkerForm
            project={project}
            deviceIds={routes.map((r) => r.id)}
            onlineIds={routes.filter((r) => r.online).map((r) => r.id)}
            labels={Object.fromEntries(routes.map((r) => [r.id, r.name]))}
            selected={selectedWorker}
            onSelect={setWorker}
            busy={busy}
            commit={(action, payload) => commit(action, payload, (msg) => setError(msg))}
          />
        </section>
      ) : (
        <form className="workspace-create-form" onSubmit={create}>
          <div className="workspace-create-columns">
            <label>
              {t('项目', 'Project')}
              <select
                name="project"
                value={projectId}
                onChange={(e) => {
                  setProject(e.target.value);
                  setAgent('');
                  setHost('');
                  setWorker('');
                  setError('');
                  setNotice('');
                }}
              >
                {projects.map((p) => (
                  <option key={p.id} value={p.id}>
                    {p.name}
                  </option>
                ))}
              </select>
            </label>
            <WorkspaceHostPicker
              hosts={hosts}
              value={host?.id ?? ''}
              onChange={(id) => {
                setHost(id);
                setAgent('');
              }}
              label={t('运行于', 'Run on')}
              disabled={busy}
              onAdd={owner ? () => setSource('add') : undefined}
              onManage={() => setSource('manage')}
            />
          </div>
          <label>
            {t('工作区名称（可选）', 'Workspace name (optional)')}
            <input
              name="workspaceName"
              placeholder={t('工作区名称', 'Workspace name')}
              maxLength={120}
              value={name}
              onChange={(e) => setName(e.target.value)}
            />
          </label>
          <label>
            {t('代理（可选）', 'Agent (optional)')}
            <select name="agent" disabled={!host || busy} value={agentId} onChange={(e) => setAgent(e.target.value)}>
              <option value="">{t('使用项目默认', 'Use project default')}</option>
              {options.map((o) => (
                <option key={o.id} value={o.id}>
                  {o.name}
                </option>
              ))}
              {bots.map((b) => (
                <option key={b.id} value={b.id}>
                  {b.name}
                </option>
              ))}
            </select>
          </label>
          <details>
            <summary>{t('高级', 'Advanced')}</summary>
            <span className="workspace-field-caption">{t('主机上的项目目录', 'Project directory on the host')}</span>
            <code>{member?.workspace || t('先选择执行主机', 'Select a worker host')}</code>
          </details>
          {!host && (
            <p role="status">
              {t('从「运行于」添加主机，并将执行节点加入这个项目。', 'Use Run on to add a host and link its worker to this project.')}
            </p>
          )}
          {notice && <p role="status">{notice}</p>}
          <footer>
            <label className="workspace-create-more">
              <input type="checkbox" checked={more} onChange={(e) => setMore(e.target.checked)} />
              {t('创建更多', 'Create more')}
            </label>
            <button type="submit" className="collab-primary" disabled={busy || !member}>
              {t('创建工作区', 'Create workspace')}
            </button>
          </footer>
        </form>
      )}
      {error && (
        <p className="collab-error" role="alert">
          {error}
        </p>
      )}
    </dialog>
  );
}
