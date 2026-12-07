import { useId, useRef, useState, type CSSProperties, type ReactNode } from 'react';
import type { CollabProject, CollabTask } from '../../src/shared/collaboration';
import { t } from './i18n';
import { PaneDivider, RunSidebar } from './publication-workbench';
import './fusion-project-rail.css';

export type FusionRailAgent = {
  id: string;
  name: string;
  group: 'assistant' | 'device' | 'api';
  online: boolean;
  availability?: string;
  workspace?: string;
};

type ProjectTool = 'tasks' | 'files' | 'settings';
type RailProps = {
  project: CollabProject;
  agents: FusionRailAgent[];
  currentRunId?: string;
  currentWorktreeId?: string;
  creatingRun: boolean;
  busy: boolean;
  activeTool?: ProjectTool | 'room';
  openChat(): void;
  selectRun(id: string): void;
  createRun(): void;
  selectWorktree(task: CollabTask): void;
  selectAgent(id: string): void;
  selectTool(tool: ProjectTool): void;
  name(id: string): string;
  children: ReactNode;
};

const narrow = () => typeof window !== 'undefined' && window.innerWidth <= 760;

export function FusionProjectRail({ project, agents, currentRunId, currentWorktreeId, creatingRun, busy, activeTool,
  openChat, selectRun, createRun, selectWorktree, selectAgent, selectTool, name, children }: RailProps) {
  const [expanded, setExpanded] = useState(() => !narrow());
  const [width, setWidth] = useState(240);
  const railId = useId();
  const toggle = useRef<HTMLButtonElement>(null);
  const runs = [...(project.publications ?? [])].sort((a, b) => b.createdAt - a.createdAt);
  const agentGroups = [
    ['assistant', t('直答助手', 'Direct assistants')],
    ['device', t('执行设备', 'Worker devices')],
    ['api', t('模型 API', 'Model APIs')],
  ] as const;
  const tools = [
    ['tasks', t('任务队列', 'Task queue')],
    ['files', t('共享文件', 'Shared files')],
    ['settings', t('项目设置', 'Project settings')],
  ] as const;

  function navigate(action: () => void) {
    action();
    if (narrow()) setExpanded(false);
  }

  return <div className="fusion-project-grid" data-expanded={expanded} style={{ '--fusion-rail-width': width + 'px' } as CSSProperties}>
    <aside className="fusion-project-rail" aria-label={t('项目导航', 'Project navigation')}
      onKeyDown={event => {
        if (event.key !== 'Escape' || !expanded || !narrow()) return;
        event.preventDefault();
        setExpanded(false);
        toggle.current?.focus();
      }}>
      <header>
        <button type="button" ref={toggle} aria-expanded={expanded} aria-controls={railId}
          aria-label={expanded ? t('收起项目导航', 'Collapse project navigation') : t('展开项目导航', 'Expand project navigation')}
          title={expanded ? t('收起导航', 'Collapse navigation') : t('展开导航', 'Expand navigation')}
          onClick={() => setExpanded(value => !value)}>
          <span className="fusion-rail-toggle" aria-hidden="true" />
        </button>
        <span className="fusion-rail-heading">{t('项目导航', 'Project navigation')}</span>
      </header>
      <div id={railId} className="fusion-rail-scroll" hidden={!expanded}>
        <button type="button" className="fusion-rail-chat" aria-current={activeTool === 'room' ? 'page' : undefined}
          onClick={() => navigate(openChat)}>{t('协作聊天室', 'Team chat')}</button>
        <RunSidebar project={project} runs={runs} currentId={currentRunId} currentWorktreeId={currentWorktreeId}
          creating={creatingRun} busy={busy} name={name}
          onCreate={() => navigate(createRun)} select={id => navigate(() => selectRun(id))}
          selectWorktree={task => navigate(() => selectWorktree(task))} />

        {agents.length > 0 && <nav className="fusion-rail-agents" aria-label={t('AI 协作团队', 'AI team')}>
          <h3>{t('AI 协作团队', 'AI team')}</h3>
          {agentGroups.map(([group, label]) => {
            const members = agents.filter(agent => agent.group === group);
            if (!members.length) return null;
            return <details key={group} open>
              <summary>{label}<span>{members.length}</span></summary>
              <ul>{members.map(agent => <li key={agent.id}>
                <button type="button" title={[agent.name, agent.availability, agent.workspace].filter(Boolean).join(' · ')}
                  onClick={() => navigate(() => selectAgent(agent.id))}>
                  <span data-online={agent.online} className="fusion-agent-status" aria-hidden="true" />
                  <span className="fusion-agent-label">
                    <strong>{agent.name}</strong>
                    <small>{agent.availability ?? (agent.online ? t('在线', 'Online') : t('离线', 'Offline'))}</small>
                  </span>
                </button>
              </li>)}</ul>
            </details>;
          })}
        </nav>}

        <nav className="fusion-rail-tools" aria-label={t('项目工具', 'Project tools')}>
          {tools.map(([tool, label]) => <button type="button" key={tool}
            aria-current={activeTool === tool ? 'page' : undefined} onClick={() => navigate(() => selectTool(tool))}>{label}</button>)}
        </nav>
      </div>
    </aside>
    {expanded && <PaneDivider railId={railId} width={width} resize={setWidth} />}
    <div className="fusion-project-content">{children}</div>
  </div>;
}
