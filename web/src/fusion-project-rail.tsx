import { useEffect, useId, useRef, useState, type CSSProperties, type ReactNode } from 'react';
import type { CollabProject, CollabTask } from '../../src/shared/collaboration';
import { t } from './i18n';
import { PaneDivider, RunSidebar } from './run-navigation';
import './fusion-project-rail.css';
import { FusionActivityRail, WorkspaceSearch, type SearchItem } from './fusion-activity-rail';

export type FusionRailAgent = {
  id: string;
  name: string;
  group: 'bot' | 'assistant' | 'device' | 'api';
  online: boolean;
  availability?: string;
  workspace?: string;
};

type ProjectTool = 'tasks' | 'files' | 'settings' | 'native';
type RailProps = {
  project: CollabProject;
  engineering: boolean;
  changeMode(value: boolean): void;
  agents: FusionRailAgent[];
  currentRunId?: string;
  currentBotId?: string;
  currentWorktreeId?: string;
  creatingRun: boolean;
  busy: boolean;
  activeTool?: ProjectTool | 'room';
  openChat(): void;
  selectRun(id: string): void;
  createRun(): void;
  selectWorktree(task: CollabTask): void;
  selectAgent(id: string): void;
  currentWorkspaceId?: string;
  selectWorkspace?(id: string): void;
  createWorkspace?(): void;
  createBot?(): void;
  editBot?(id: string): void;
  selectTool(tool: ProjectTool): void;
  name(id: string): string;
  children: ReactNode;
};

const compactViewport = '(max-width: 760px), (pointer: coarse) and (orientation: landscape) and (max-width: 1024px) and (max-height: 500px)';
const narrow = () => typeof window !== 'undefined' && (window.matchMedia?.(compactViewport).matches ?? window.innerWidth <= 760);

export function FusionProjectRail({ project, engineering, changeMode, agents, currentRunId, currentBotId, currentWorktreeId, creatingRun, busy, activeTool,
  openChat, selectRun, createRun, selectWorktree, selectAgent, currentWorkspaceId, selectWorkspace, createWorkspace, createBot, editBot, selectTool, name, children }: RailProps) {
  const [expanded, setExpanded] = useState(() => !narrow());
  useEffect(() => {
    const viewport = window.matchMedia?.(compactViewport);
    const adapt = (event: MediaQueryListEvent) => setExpanded(!event.matches);
    viewport?.addEventListener('change', adapt);
    return () => viewport?.removeEventListener('change', adapt);
  }, []);
  const [width, setWidth] = useState(240);
  const [searchOpen, setSearchOpen] = useState(false);
  useEffect(() => {
    const shortcut = (event: KeyboardEvent) => {
      if (!(event.ctrlKey || event.metaKey) || event.altKey || event.shiftKey || event.key.toLowerCase() !== 'k') return;
      if (document.querySelector('dialog[open]')) return;
      event.preventDefault();
      setSearchOpen(true);
    };
    window.addEventListener('keydown', shortcut);
    return () => window.removeEventListener('keydown', shortcut);
  }, []);
  const railId = useId();
  const toggle = useRef<HTMLButtonElement>(null);
  const runs = [...(project.publications ?? [])].sort((a, b) => b.createdAt - a.createdAt);
  const agentGroups = [
    ['assistant', t('直答助手', 'Direct assistants')],
    ['device', t('执行设备', 'Worker devices')],
    ['api', t('模型 API', 'Model APIs')],
  ] as const;
  const tools = [
    ['native', t('开发工具', 'Developer tools')],
    ['tasks', t('任务队列', 'Task queue')],
    ['files', t('共享文件', 'Shared files')],
    ['settings', t('项目设置', 'Project settings')],
  ] as const;

  function navigate(action: () => void) {
    if (narrow() && expanded) {
      setExpanded(false);
      toggle.current?.focus({ preventScroll: true });
    }
    action();
  }

  const searchItems: SearchItem[] = searchOpen ? [
    ...tools.map(([tool,label]) => ({id:'command-' + tool, label, detail:t('命令', 'Command'), run:()=>navigate(()=>selectTool(tool))})),
    ...(project.workspaces ?? []).map(space => ({ id: space.id, label: space.name, detail: t('工作区', 'Workspace'), run: () => navigate(() => selectWorkspace?.(space.id)) })),
    ...agents.map(agent => ({ id: 'agent-' + agent.id, label: agent.name, detail: agent.group === 'api' ? 'API' : agent.group === 'device' ? t('设备', 'Device') : 'Bot', run: () => navigate(() => selectAgent(agent.id)) })),
    ...runs.map(run => ({ id: 'run-' + run.id, label: run.goal, detail: t('作业', 'Run'), run: () => navigate(() => selectRun(run.id)) })),
    ...project.tasks.filter(task => task.worktree).map(task => ({ id: 'tree-' + task.id, label: task.worktree!.branch, detail: t('工作树', 'Worktree'), run: () => navigate(() => selectWorktree(task)) })),
  ] : [];

  return <div className="fusion-project-grid" data-expanded={expanded} data-engineering={engineering} style={{ '--fusion-rail-width': width + 'px' } as CSSProperties}>
    <aside className="fusion-project-rail" aria-label={t('项目导航', 'Project navigation')}
      onKeyDown={event => {
        if (event.key !== 'Escape' || !expanded || !narrow() || (event.target as Element).closest('dialog')) return;
        event.preventDefault();
        setExpanded(false);
        toggle.current?.focus();
      }}>
      <FusionActivityRail active={activeTool} engineering={engineering} onSelect={action => {
        if (action === 'search') navigate(() => setSearchOpen(true));
        else navigate(action === 'room' ? openChat : () => selectTool(action));
      }} />
      <header>
        <button type="button" ref={toggle} aria-expanded={expanded} aria-controls={railId}
          aria-label={expanded ? t('收起项目导航', 'Collapse project navigation') : t('展开项目导航', 'Expand project navigation')}
          title={expanded ? t('收起导航', 'Collapse navigation') : t('展开导航', 'Expand navigation')}
          onClick={() => setExpanded(value => !value)}>
          <span className="fusion-rail-toggle" aria-hidden="true" />
        </button>
        <div className="workspace-mode" role="group" aria-label={t('工作台模式', 'Workspace mode')}>
          {([false, true] as const).map(value => <button type="button" key={String(value)} aria-pressed={engineering === value}
            onClick={() => changeMode(value)}>{value ? t('工程', 'Engineering') : t('极简', 'Simple')}</button>)}
        </div>
      </header>
      <div id={railId} className="fusion-rail-scroll" hidden={!expanded}>
        {currentWorkspaceId && selectWorkspace && <button type="button" className="fusion-rail-chat"
          onClick={() => navigate(() => selectWorkspace(''))}>{t('返回项目聊天室', 'Back to project chat')}</button>}
        <nav className="fusion-rail-agents" aria-label="Bots">
          <div className="fusion-bots-heading"><h3>Bots</h3>
            {createBot && <button type="button" className="fusion-bots-create" disabled={busy} onClick={() => navigate(createBot)}
              title={t('新建 Bot', 'New bot')}><span aria-hidden="true">＋</span> {t('新建 Bot', 'New bot')}</button>}
          </div>
          <ul>{agents.filter(agent => agent.group === 'bot').map(bot => <li key={bot.id} className="fusion-bot-row">
            <button type="button" title={[t('打开 Bot 直聊', 'Open bot chat'), bot.availability].filter(Boolean).join(' · ')}
              aria-current={currentBotId === bot.id ? 'page' : undefined} onClick={() => navigate(() => selectAgent(bot.id))}>
              <span className="fusion-member-avatar" data-online={bot.online} aria-hidden="true">{bot.name.slice(0, 1)}</span><strong>{bot.name}</strong>
            </button>
            {editBot && <button type="button" className="fusion-bot-edit" aria-label={t('编辑 ', 'Edit ') + bot.name}
              title={t('编辑 Bot', 'Edit bot')} onClick={() => navigate(() => editBot(bot.id))}>···</button>}
          </li>)}</ul>
          {agentGroups.filter(([group]) => engineering || group === 'assistant').map(([group, label]) => {
            const members = agents.filter(agent => agent.group === group);
            if (!members.length) return null;
            return <details key={group} open={group === 'assistant'}>
              <summary>{label}<span>{members.length}</span></summary>
              <ul>{members.map(agent => <li key={agent.id}>
                <button type="button" title={[agent.name, agent.availability, agent.workspace].filter(Boolean).join(' · ')}
                  onClick={() => navigate(() => selectAgent(agent.id))}>
                  <span className="fusion-member-avatar" data-group={group} data-online={agent.online} aria-hidden="true">{agent.name.slice(0, 1)}</span>
                  <span className="fusion-agent-label">
                    <strong>{agent.name}</strong>
                    <small>{agent.availability ?? (agent.online ? t('在线', 'Online') : t('离线', 'Offline'))}</small>
                  </span>
                </button>
              </li>)}</ul>
            </details>;
          })}
        </nav>
        {engineering && createWorkspace && <nav className="fusion-rail-agents fusion-rail-workspaces" aria-label={t('工作区', 'Workspaces')}>
          <div className="fusion-bots-heading"><h3>{t('工作区', 'Workspaces')}</h3>
            <button className="fusion-bots-create" type="button" disabled={busy} onClick={() => navigate(createWorkspace)}>
              <span aria-hidden="true">＋</span> {t('创建工作区', 'Create workspace')}</button></div>
          <ul>{(project.workspaces ?? []).map(space => <li key={space.id}><button type="button"
            aria-current={currentWorkspaceId === space.id ? 'page' : undefined} title={space.name}
            onClick={() => navigate(() => currentWorkspaceId === space.id ? openChat() : selectWorkspace?.(space.id))}>
            <span className="fusion-space-icon" aria-hidden="true">▱</span><strong>{space.name}</strong>
          </button></li>)}</ul>
        </nav>}
        {engineering && <RunSidebar project={project} runs={runs} currentId={currentRunId} currentWorktreeId={currentWorktreeId}
          creating={creatingRun} busy={busy} name={name}
          onCreate={() => navigate(createRun)} select={id => navigate(() => selectRun(id))}
          selectWorktree={task => navigate(() => selectWorktree(task))} />}
      </div>
      {searchOpen && <WorkspaceSearch items={searchItems} close={() => setSearchOpen(false)} />}
    </aside>
    {expanded && <button type="button" className="fusion-rail-scrim" aria-label={t('关闭项目导航', 'Close project navigation')}
      onClick={() => { setExpanded(false); toggle.current?.focus({ preventScroll: true }); }} />}
    {expanded && <PaneDivider railId={railId} width={width} resize={setWidth} />}
    <div className="fusion-project-content">{children}</div>
  </div>;
}
