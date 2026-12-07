import { useEffect, useId, useRef, useState, type ReactNode } from 'react';
import type { CollabProject, ProjectBot } from '../../src/shared/collaboration';
import { t } from './i18n';
import './project-bot-dialog.css';

export type BotSource = 'server' | 'api' | 'assistant';
type BotChange = { projectId: string; id: string; desired: ProjectBot | null };
type Props = {
  project: CollabProject; bot?: ProjectBot; busy: boolean;
  routes: { id: string; name: string; availability: string }[];
  commit(action: string, payload: Record<string, unknown>, onError: (message: string, code: string) => void): Promise<CollabProject | undefined>;
  connect(source: BotSource, onError: (message: string) => void): ReactNode;
  refresh(): void;
  close(): void;
};

function changeApplied(project: CollabProject, change: BotChange) {
  if (project.id !== change.projectId) return false;
  const current = project.bots?.find(bot => bot.id === change.id);
  if (!change.desired) return !current;
  return current?.name === change.desired.name && current.routeId === change.desired.routeId && current.instructions === change.desired.instructions;
}

export function ProjectBotDialog({ project, bot: initialBot, routes, busy, commit, connect, refresh, close }: Props) {
  const dialog = useRef<HTMLDialogElement>(null);
  const heading = useId();
  const [source, setSource] = useState<BotSource>();
  const previousRoutes = useRef(new Set<string>());
  const [bot] = useState(initialBot);
  const [id] = useState(() => initialBot?.id ?? 'bot:' + crypto.randomUUID());
  const [unconfirmed, setUnconfirmed] = useState<BotChange>();
  const [name, setName] = useState(bot?.name ?? '');
  const [instructions, setInstructions] = useState(bot?.instructions ?? '');
  const [selectedRoute, setRoute] = useState(bot?.routeId ?? '');
  const routeId = selectedRoute || routes[0]?.id || '';
  const [error, setError] = useState('');
  const [removing, setRemoving] = useState(false);
  const sources = { server: t('服务器或电脑', 'Server or computer'), api: t('模型 API', 'Model API'), assistant: t('个人助手', 'Personal assistant') };
  const title = bot ? t('编辑 Bot', 'Edit bot') : t('新建 Bot', 'New bot');
  useEffect(() => {
    const element = dialog.current!;
    element.showModal();
    return () => element.close();
  }, []);

  useEffect(() => {
    if (unconfirmed && changeApplied(project, unconfirmed)) close();
  }, [project, unconfirmed, close]);

  async function submitChange(remove: boolean) {
    const desired = remove ? null : { id, name: name.trim(), routeId, instructions: instructions.trim() };
    const expected = { projectId: project.id, id, desired };
    setUnconfirmed(undefined); setError('');
    const payload = desired ? { projectId: project.id, ...(bot ? { id } : { createId: id }), name: desired.name, routeId, instructions: desired.instructions }
      : { projectId: project.id, id };
    let message = '', code = '';
    const updated = await commit(remove ? 'collab.removeBot' : 'collab.saveBot', payload, (label, reason) => { message = label; code = reason; });
    if (updated) { close(); return; }
    if (code === 'request_timeout' || (remove && unconfirmed?.desired === null && code === 'collab_bot_not_found')) {
      setUnconfirmed(expected);
      setError(t('尚未收到操作回执，正在核对项目。若仍未确认，可重试。', 'No receipt yet. Checking the project. You can retry if the change stays unconfirmed.'));
      refresh();
    } else setError(message);
  }

  return <dialog ref={dialog} className="project-bot-dialog" aria-labelledby={heading} onCancel={event => {
    event.preventDefault();
    if (!busy) close();
  }}>
    <header><h2 id={heading}>{source ? t('接入', 'Connect') + ' · ' + sources[source] : title}</h2>
      <button type="button" className="project-bot-close" disabled={busy} aria-label={t('关闭', 'Close')} onClick={close}>×</button></header>
    {source ? <div className="project-bot-source"><button type="button" onClick={() => {
      const added = routes.find(route => !previousRoutes.current.has(route.id));
      if (added) setRoute(added.id);
      setSource(undefined); setError('');
    }}>← {title}</button>{connect(source, setError)}{error && <p className="collab-error" role="alert">{error}</p>}</div> : <form className="project-bot-form" onSubmit={event => {
        event.preventDefault();
        if (!removing) void submitChange(false);
      }} onChange={() => { if (unconfirmed) { setUnconfirmed(undefined); setError(''); } }}>
      <label>{t('Bot 名称', 'Bot name')}<input autoFocus required name="name" maxLength={64} value={name}
        disabled={busy} placeholder={t('例如：代码审查员', 'e.g. Code reviewer')} onChange={event => setName(event.target.value)} /></label>
      <label>{t('运行节点', 'Run on')}<select name="route" required disabled={busy || !!bot || !routes.length} value={routeId} onChange={event => setRoute(event.target.value)}>
        {!routes.length && <option value="">{t('先接入一个节点', 'Connect a runtime first')}</option>}
        {bot && !routes.some(route => route.id === bot.routeId) && <option value={bot.routeId}>{bot.routeId}</option>}
        {routes.map(route => <option key={route.id} value={route.id}>{route.name} · {route.availability}</option>)}
      </select></label>
      {!bot && <div className="project-bot-connect"><span>{t('接入新节点', 'Connect a runtime')}</span>
        {(Object.keys(sources) as BotSource[]).map(key => <button type="button" key={key} onClick={() => {
          previousRoutes.current = new Set(routes.map(route => route.id)); setSource(key); setError('');
        }}>{sources[key]}</button>)}</div>}
      <label>{t('职责说明（可选）', 'Role instructions (optional)')}<textarea name="instructions" rows={3} maxLength={2000}
        value={instructions} disabled={busy} onChange={event => setInstructions(event.target.value)}
        placeholder={t('例如：检查改动中的回归风险，指出相关文件与测试。', 'e.g. Review changes for regressions and cite the relevant files and tests.')} /></label>
      {error && <p className="collab-error" role="alert">{error}</p>}
      {removing ? <div className="project-bot-actions"><span>{t('移除这个 Bot？', 'Remove this bot?')}</span>
        <button type="button" disabled={busy} onClick={() => setRemoving(false)}>{t('取消', 'Cancel')}</button>
        <button type="button" disabled={busy} onClick={() => void submitChange(true)}>{t('确认移除', 'Confirm removal')}</button></div>
      : <div className="project-bot-actions">{bot && <button type="button" className="project-bot-remove" disabled={busy} onClick={() => setRemoving(true)}>{t('移除 Bot', 'Remove bot')}</button>}
        <button type="button" disabled={busy} onClick={close}>{t('取消', 'Cancel')}</button>
        <button type="submit" className="collab-primary" disabled={busy || !name.trim() || !routes.some(route => route.id === routeId)}>
          {bot ? t('保存', 'Save') : t('创建 Bot', 'Create bot')}</button></div>}
    </form>}
  </dialog>;
}
