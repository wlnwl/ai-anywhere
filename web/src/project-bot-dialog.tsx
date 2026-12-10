import { useEffect, useId, useRef, useState, type ReactNode } from 'react';
import type { CollabProject, ProjectBot } from '../../src/shared/collaboration';
import { t } from './i18n';
import { exportBotTemplate, readBotTemplate, type BotTemplate } from './project-bot-template';
import { OrcaBotPresetPicker } from './orca-bot-preset-picker';
import { BotAgentPicker, type BotRuntime } from './bot-agent-picker';
import { workspaceHosts, WorkspaceHostPicker } from './workspace-host-picker';
import './project-bot-dialog.css';

export type BotSource = 'server' | 'api' | 'assistant' | 'manage';
type BotChange = { projectId: string; id: string; desired: ProjectBot | null };
type Props = {
  project: CollabProject; bot?: ProjectBot; busy: boolean;
  routes: BotRuntime[];
  commit(action: string, payload: Record<string, unknown>, onError: (message: string, code: string) => void): Promise<CollabProject | undefined>;
  connect(source: BotSource, onError: (message: string) => void): ReactNode;
  refresh(): void;
  close(): void;
};

function changeApplied(project: CollabProject, change: BotChange) {
  if (project.id !== change.projectId) return false;
  const current = project.bots?.find(bot => bot.id === change.id);
  if (!change.desired) return !current;
  return current?.name === change.desired.name && current.routeId === change.desired.routeId && current.instructions === change.desired.instructions
    && current.model === change.desired.model && current.reasoningEffort === change.desired.reasoningEffort;
}

export function ProjectBotDialog({ project, bot: initialBot, routes, busy, commit, connect, refresh, close }: Props) {
  const dialog = useRef<HTMLDialogElement>(null);
  const heading = useId();
  const submitHintId = useId();
  const [source, setSource] = useState<BotSource>();
  const importFile = useRef<HTMLInputElement>(null);
  const [showPresets, setShowPresets] = useState(false);
  const [templateNeedsHost, setTemplateNeedsHost] = useState(false);
  const pendingTemplate = useRef<BotTemplate | undefined>(undefined);
  const previousRoutes = useRef(new Set<string>());
  const [bot] = useState(initialBot);
  const [id] = useState(() => initialBot?.id ?? 'bot:' + crypto.randomUUID());
  const [unconfirmed, setUnconfirmed] = useState<BotChange>();
  const [name, setName] = useState(bot?.name ?? '');
  const [instructions, setInstructions] = useState(bot?.instructions ?? '');
  const [selectedRoute, setRoute] = useState(bot?.routeId ?? routes[0]?.id ?? '');
  const routeId = selectedRoute || routes[0]?.id || '';
  const [model, setModel] = useState(bot?.model ?? '');
  const [effort, setEffort] = useState(bot?.reasoningEffort ?? '');
  const current = routes.find(route => route.id === routeId);
  const hosts = workspaceHosts(routes);
  const host = hosts.find(item => item.routeIds.includes(routeId));
  const hostRoutes = routes.filter(route => host?.routeIds.includes(route.id));
  const routeChanged = !!bot && routeId !== bot.routeId;
  const models = current?.botModels ?? [];
  const selectedModel = models.find(item => item.id === model);
  const efforts = selectedModel?.efforts ?? [];
  const unavailableModel = !!model && !selectedModel;
  const unavailableEffort = !!effort && !efforts.includes(effort);
  const invalidSelection = (unavailableModel && (routeChanged || model !== bot?.model))
    || (unavailableEffort && (routeChanged || model !== bot?.model || effort !== bot?.reasoningEffort));
  const missingName = !name.trim();
  const canSave = !busy && !templateNeedsHost && !missingName && !!current && !invalidSelection;
  const submitHint = missingName
    ? (bot ? t('填写名称后即可保存。', 'Enter a name to save.') : t('填写名称后即可创建 Bot。', 'Enter a name to create the bot.'))
    : !current ? t('请在「电脑」里选择或接入一个项目节点。', 'Select or connect a project runtime under Computer.') : '';
  const [error, setError] = useState('');
  const [removing, setRemoving] = useState(false);
  const sources = { server: t('服务器或电脑', 'Server or computer'), api: t('模型 API', 'Model API'), assistant: t('个人助手', 'Personal assistant'), manage: t('管理主机', 'Manage hosts') };
  const title = bot ? t('编辑 Bot', 'Edit bot') : t('新建 Bot', 'New bot');
  useEffect(() => {
    const element = dialog.current!;
    element.showModal();
    return () => element.close();
  }, []);

  useEffect(() => {
    if (unconfirmed && changeApplied(project, unconfirmed)) close();
  }, [project, unconfirmed, close]);

  function applyTemplate(template: BotTemplate) {
    pendingTemplate.current = template;
    const compatible = models.find(option => option.id === template.model);
    setName(template.name); setInstructions(template.instructions);
    setModel(compatible?.id ?? '');
    setEffort(compatible && template.reasoningEffort && compatible.efforts?.includes(template.reasoningEffort) ? template.reasoningEffort : '');
    setTemplateNeedsHost(true); setUnconfirmed(undefined); setError('');
  }

  function exportTemplate() {
    const blob = new Blob([exportBotTemplate({ name, instructions, model, reasoningEffort: effort })], { type: 'application/json' });
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url; link.download = 'bot-template.json'; link.click();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  }

  function switchRoute(nextId: string) {
    const template = templateNeedsHost ? pendingTemplate.current : undefined;
    setTemplateNeedsHost(false);
    if (nextId === routeId) return;
    const compatible = routes.find(route => route.id === nextId)?.botModels?.find(option => option.id === template?.model);
    setRoute(nextId);
    setModel(compatible?.id ?? '');
    setEffort(template?.reasoningEffort && compatible?.efforts.includes(template.reasoningEffort) ? template.reasoningEffort : '');
    setUnconfirmed(undefined);
    setError('');
  }

  function connectSource(next: BotSource) {
    previousRoutes.current = new Set(routes.map(route => route.id));
    setError('');
    setSource(next);
  }

  async function submitChange(remove: boolean) {
    if (!remove && !canSave) return;
    const desired = remove ? null : { id, name: name.trim(), routeId, instructions: instructions.trim(),
      ...(model && { model }), ...(effort && { reasoningEffort: effort }) };
    const expected = { projectId: project.id, id, desired };
    setUnconfirmed(undefined); setError('');
    const payload = desired ? { projectId: project.id, ...(bot ? { id, expectedRouteId: bot.routeId } : { createId: id }), name: desired.name, routeId, instructions: desired.instructions,
      ...((routeChanged || desired.model !== bot?.model) && { model: desired.model ?? null }),
      ...((routeChanged || desired.reasoningEffort !== bot?.reasoningEffort) && { reasoningEffort: desired.reasoningEffort ?? null }) }
      : { projectId: project.id, id };
    let message = '', code = '';
    const updated = await commit(remove ? 'collab.removeBot' : 'collab.saveBot', payload, (label, reason) => { message = label; code = reason; });
    if (updated) { close(); return; }
    if (code === 'request_timeout' || (remove && unconfirmed?.desired === null && code === 'collab_bot_not_found')) {
      setUnconfirmed(expected);
      setError(t('尚未收到操作回执，正在核对项目。若仍未确认，可重试。', 'No receipt yet. Checking the project. You can retry if the change stays unconfirmed.'));
      refresh();
    } else if (routeChanged && code === 'collab_workspace_agent_unavailable') {
      setError(t('工作区已将这个 Bot 绑定到指定主机。请选择该工作区支持的执行节点。', 'A workspace pins this bot to a specific host. Choose a runtime compatible with that workspace.'));
    } else setError(message);
  }

  return <dialog ref={dialog} className="project-bot-dialog" aria-labelledby={heading} onCancel={event => {
    event.preventDefault();
    if (showPresets) setShowPresets(false);
    else if (!busy) close();
  }}>
    <header><h2 id={heading}>{showPresets ? t('Bot 预设', 'Bot presets') : source === 'manage' ? sources.manage : source ? t('接入', 'Connect') + ' · ' + sources[source] : title}</h2>
      <button type="button" className="project-bot-close" disabled={busy} aria-label={t('关闭', 'Close')} onClick={close}>×</button></header>
    {showPresets ? <OrcaBotPresetPicker back={() => setShowPresets(false)} choose={preset => {
      setName(preset.name);
      setInstructions(preset.instructions);
      pendingTemplate.current = undefined;
      setTemplateNeedsHost(false);
      setUnconfirmed(undefined);
      setError('');
      setShowPresets(false);
    }} /> : source ? <div className="project-bot-source"><button type="button" onClick={() => {
      const added = routes.find(route => !previousRoutes.current.has(route.id));
      if (added) switchRoute(added.id);
      setSource(undefined); setError('');
    }}>← {title}</button>
      <nav className="project-bot-connect" aria-label={t('接入方式', 'Connection type')}>{(Object.keys(sources) as BotSource[]).map(key =>
        <button type="button" key={key} aria-pressed={source === key} onClick={() => setSource(key)}>{sources[key]}</button>)}</nav>
      {connect(source, setError)}{error && <p className="collab-error" role="alert">{error}</p>}</div> : <form className="project-bot-form" onSubmit={event => {
        event.preventDefault();
        if (!removing) void submitChange(false);
      }} onChange={() => { if (unconfirmed) { setUnconfirmed(undefined); setError(''); } }}>
      <div className="project-bot-fields">
        {!bot && <button type="button" className="project-bot-open-presets" disabled={busy} onClick={() => setShowPresets(true)}>
          <span>{t('从预设创建', 'Choose a bot preset')}</span><span aria-hidden="true">›</span>
        </button>}
        <div className="project-bot-identity"><span className="project-bot-avatar" aria-hidden="true">🐳</span>
          <label className="project-bot-name">{t('Bot 名称（必填）', 'Bot name (required)')}
            <input autoFocus required name="name" maxLength={64} value={name} aria-describedby={missingName && !removing ? submitHintId : undefined}
              disabled={busy} placeholder={t('例如：代码评审助手', 'e.g. Code reviewer')} onChange={event => setName(event.target.value)} />
          </label></div>
        <textarea name="instructions" rows={4} maxLength={2000} aria-label={t('职责说明（可选）', 'Role instructions (optional)')}
          value={instructions} disabled={busy} onChange={event => setInstructions(event.target.value)} placeholder={t('它是谁，负责做什么', 'Who are they and what should they do?')} />
        <details className="project-bot-templates"><summary>{t('Bot 模板', 'Bot templates')}</summary>
          <div>
            {!bot && <><button type="button" disabled={busy} onClick={() => applyTemplate({
              name: t('代码评审', 'Code reviewer'), instructions: t('检查修改与验收条件，列出可复现的问题、影响和相关文件。', 'Review changes against the acceptance criteria. Report reproducible problems, their impact and files involved.'),
            })}>{t('套用代码评审', 'Use code reviewer')}</button>
            <button type="button" disabled={busy} onClick={() => applyTemplate({
              name: t('回归测试', 'Regression tester'), instructions: t('根据修改点识别回归风险，补充针对性用例并报告实际测试结果。', 'Identify regression risks, add focused coverage, and report the observed test results.'),
            })}>{t('套用回归测试', 'Use regression tester')}</button>
            <button type="button" disabled={busy} onClick={() => importFile.current?.click()}>{t('导入模板', 'Import template')}</button>
            <input hidden ref={importFile} type="file" accept=".json,application/json" onChange={async event => {
              const file = event.currentTarget.files?.[0]; event.currentTarget.value = '';
              if (!file) return;
              try {
                if (file.size > 16384) throw new Error('invalid_bot_template');
                applyTemplate(readBotTemplate(await file.text()));
              } catch { setError(t('请选择有效的 AI Anywhere Bot 模板 JSON 文件。', 'Choose a valid AI Anywhere bot template JSON file.')); }
            }} /></>}
            <button type="button" disabled={busy || missingName} onClick={exportTemplate}>{t('导出模板', 'Export template')}</button>
          </div>
        </details>
        {templateNeedsHost && <div className="project-bot-template-host"><span>{t('请选择模板在本项目运行的节点。', 'Choose a runtime in this project.')}</span>
          {current && <button type="button" onClick={() => setTemplateNeedsHost(false)}>{t('使用 ', 'Use ') + current.name}</button>}</div>}
        <div className="project-bot-selectors">
          <WorkspaceHostPicker hosts={hosts} value={host?.id ?? ''} disabled={busy}
              onChange={hostId => { const route = hosts.find(item => item.id === hostId)?.routeIds[0]; if (route) switchRoute(route); }}
              onAdd={!bot ? () => connectSource('server') : undefined} onManage={!bot ? () => connectSource('manage') : undefined} />
          <BotAgentPicker current={current} routes={hostRoutes} model={model} effort={effort} disabled={busy}
            setEffort={next => { setEffort(next); setUnconfirmed(undefined); setError(''); }} refresh={refresh}
            choose={(nextRoute, nextModel) => {
              pendingTemplate.current = undefined;
              setRoute(nextRoute); setModel(nextModel);
              if (nextRoute !== routeId || !models.find(item => item.id === nextModel)?.efforts.includes(effort)) setEffort('');
              setUnconfirmed(undefined); setError('');
            }} />
        </div>
        {routeChanged && current && <p className="collab-help">{t('保存后，新分配的任务将使用 ' + current.name + '。', 'New assignments will use ' + current.name + ' after you save.')}</p>}
        {invalidSelection && <p className="collab-help" role="status">{t('节点的模型目录已更新，请重新选择模型或推理强度。', 'The runtime’s catalog changed. Choose an available model or reasoning effort.')}</p>}
        {error && <p className="collab-error" role="alert">{error}</p>}
      </div>
      {removing ? <div className="project-bot-actions"><span>{t('移除这个 Bot？', 'Remove this bot?')}</span>
        <button type="button" disabled={busy} onClick={() => setRemoving(false)}>{t('取消', 'Cancel')}</button>
        <button type="button" disabled={busy} onClick={() => void submitChange(true)}>{t('确认移除', 'Confirm removal')}</button></div>
      : <div className="project-bot-actions">{submitHint && <span id={submitHintId} className="project-bot-submit-hint" role="status">{submitHint}</span>}
        {bot && <button type="button" className="project-bot-remove" disabled={busy} onClick={() => setRemoving(true)}>{t('移除 Bot', 'Remove bot')}</button>}
        <button type="button" disabled={busy} onClick={close}>{t('取消', 'Cancel')}</button>
        <button type="submit" className="collab-primary" disabled={!canSave} aria-describedby={submitHint ? submitHintId : undefined}>
          {bot ? t('保存', 'Save') : t('创建 Bot', 'Create bot')}</button></div>}
    </form>}
  </dialog>;
}
