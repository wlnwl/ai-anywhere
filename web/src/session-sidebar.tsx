import { memo, useEffect, useId, useMemo, useState } from 'react';
import {
  formatDate,
  isSessionRunning,
  sessionProjectName,
  sessionUpdatedAt,
  type SessionAttentionState,
} from './app-utils';
import type { ExecutionState, Session } from './app-types';
import { dateLocale, t } from './i18n';
import { SidebarIcon } from './ui-components';
import { EnvironmentSwitcher } from './environment-switcher';
import { environmentDisplayName, type EnvironmentLabels } from './execution-environments';
import type { DirectChannel } from '../../src/shared/direct-chat';
import { ThemePaletteControls } from './workbench-suite';
import { AppearanceToggle } from './appearance-toggle';
import type { BridgeRequest } from './bridge-request-manager';
import { SessionTextSearch } from './session-text-search';
import type { CodexItemsView } from './history-utils';
import { BrandMark } from './brand-mark';
import { AndroidDownloadLink } from './android-download-link';

export type SidebarSession = Session & { waitingOnApproval?: boolean };

type SessionSidebarProps = {
  historyRequest?: BridgeRequest;
  itemsView?: CodexItemsView;
  open: boolean;
  environmentId: string;
  environmentIds: string[];
  environmentLabels?: EnvironmentLabels;
  onEnvironmentRename?: (id: string, label: string) => Promise<void>;
  onlineEnvironmentIds: string[];
  sessions: SidebarSession[];
  selectedThreadId: string | null;
  executionState: ExecutionState;
  attention: SessionAttentionState;
  searchOpen: boolean;
  search: string;
  onSearchOpenChange: (open: boolean) => void;
  onSearchChange: (search: string) => void;
  onEnvironmentChange: (environmentId: string) => void;
  directChannels?: DirectChannel[];
  directChannelId?: string;
  onDirectChange?: (id: string) => void;
  onNewSession: () => void;
  supportsCollaboration?: boolean;
  onOpenTeam?: () => void;
  onClose: () => void;
  onSelect: (session: Session) => void;
};

const clock = new Intl.DateTimeFormat(dateLocale, { hour: '2-digit', minute: '2-digit' });
const calendar = new Intl.DateTimeFormat(dateLocale, { month: 'numeric', day: 'numeric' });
const icons = {
  compose: 'M14 4H6a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-7 M10 14l.7-3.1L18 3.6a1.6 1.6 0 0 1 2.3 2.3L13 13.2z',
  folder: 'M3 7a2 2 0 0 1 2-2h5l2 2h7a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z',
  workspace: 'M3.5 4.5h7v7h-7zM13.5 13.5h7v7h-7zM7 12v3a2 2 0 0 0 2 2h4m-1-10h3a2 2 0 0 1 2 2v4',
  agents: 'M4 5h16v12H4zM8 21h8m-4-4v4',
  account: 'M15.5 8a3.5 3.5 0 1 1-7 0 3.5 3.5 0 1 1 7 0M4.5 20v-1.4a7.5 7.5 0 1 1 15 0V20',
  settings: 'M4 7h8m4 0h4M4 17h3m4 0h9M16 7a2 2 0 1 1-4 0 2 2 0 1 1 4 0M11 17a2 2 0 1 1-4 0 2 2 0 1 1 4 0',
};

function NavIcon({ name }: { name: keyof typeof icons }) {
  return <svg className="chat-nav-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.65"
    strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><path d={icons[name]} /></svg>;
}

/** Isolate the session list from prompt typing and live message updates in App. */
export const SessionSidebar = memo(function SessionSidebar({
  open, environmentId, environmentIds, environmentLabels, onEnvironmentRename, onlineEnvironmentIds,
  sessions, selectedThreadId, executionState, attention, searchOpen, search, onSearchOpenChange, onSearchChange,
  onEnvironmentChange, directChannels, directChannelId, onDirectChange, onNewSession, supportsCollaboration,
  onOpenTeam, onClose, onSelect, historyRequest, itemsView,
}: SessionSidebarProps) {
  const [appearanceOpen, setAppearanceOpen] = useState(false);
  const appearanceId = useId();
  const query = search.trim().toLocaleLowerCase();
  const [matches, setMatches] = useState<{ environmentId: string; query: string; ids: Set<string> | null }>();
  const needsLookup = searchOpen && !!query && !directChannelId && sessions.some(s => s.sidebarTruncated);
  useEffect(() => {
    if (!needsLookup || !historyRequest) {
      setMatches(undefined);
      return;
    }
    const controller = new AbortController();
    const { signal } = controller;
    const timer = setTimeout(async () => {
      try {
        const { matchedIds } = await historyRequest<{ matchedIds: string[] }>(
          'sessions.list', { sidebar: true, matchText: query }, { signal },
        );
        if (!signal.aborted) setMatches({ environmentId, query, ids: new Set(matchedIds) });
      } catch {
        if (!signal.aborted) setMatches({ environmentId, query, ids: null });
      }
    }, 200);
    return () => { clearTimeout(timer); controller.abort(); };
  }, [environmentId, historyRequest, needsLookup, query, sessions]);
  const fullMatches = needsLookup && matches?.environmentId === environmentId && matches.query === query
    ? matches.ids : undefined;
  const partialSearch = needsLookup && (!historyRequest || fullMatches === null);
  const searching = needsLookup && !partialSearch && !fullMatches;
  const { projects, ungrouped } = useMemo(() => {
    const ordered = (query ? sessions.filter(session => fullMatches?.has(session.id) || [session.title, session.cwd, session.preview]
      .some(value => value?.toLocaleLowerCase().includes(query))) : [...sessions])
      .sort((a, b) => sessionUpdatedAt(b.updatedAt) - sessionUpdatedAt(a.updatedAt));
    const projects = new Map<string, SidebarSession[]>();
    const ungrouped: SidebarSession[] = [];
    for (const session of ordered) {
      const path = session.cwd?.trim().replace(/[\\/]+$/, '');
      if (!path || !sessionProjectName(path)) { ungrouped.push(session); continue; }
      const group = projects.get(path);
      if (group) group.push(session);
      else projects.set(path, [session]);
    }
    return { projects, ungrouped };
  }, [query, sessions, fullMatches]);

  const runtimeLabel = directChannels?.find(channel => channel.id === directChannelId)?.name
    || environmentDisplayName(environmentId, environmentLabels);
  const today = new Date().toDateString();
  function chatRow(session: SidebarSession) {
    const active = selectedThreadId === session.id;
    const waiting = session.waitingOnApproval ?? session.status === 'waitingOnApproval';
    const running = !waiting && (isSessionRunning(session.status) || attention[session.id] === 'running'
      || (active && (executionState === 'running' || executionState === 'waiting')));
    const unread = !waiting && !running && attention[session.id] === 'unread';
    const updated = sessionUpdatedAt(session.updatedAt);
    return <button type="button" key={session.id}
      className={`session-card ${active ? 'active' : ''} ${running ? 'running' : ''} ${unread ? 'completed-unread' : ''}`}
      aria-current={active ? 'page' : undefined} onClick={() => onSelect(session)}>
      <span className="session-title" title={session.title || session.id}>{session.title || session.id}</span>
      <span className="session-meta">
        {waiting && <span className="session-approval">{t('待审批', 'Needs approval')}</span>}
        {running && <span className="session-running-dot" aria-label={t('运行中', 'Running')} title={t('运行中', 'Running')} />}
        {unread && <span className="session-unread-dot" aria-label={t('已完成，未读', 'Completed, unread')} title={t('已完成，未读', 'Completed, unread')} />}
        {!waiting && !!updated && <time title={formatDate(session.updatedAt)} dateTime={new Date(updated).toISOString()}>
          {(new Date(updated).toDateString() === today ? clock : calendar).format(updated)}</time>}
      </span>
    </button>;
  }

  return <aside className={`sidebar chat-sidebar ${open ? 'open' : ''}`} aria-label={t('会话列表', 'Session list')}>
    <nav className="chat-nav-rail" aria-label={t('聊天导航', 'Chat navigation')}>
      {!directChannelId && <>
        <button type="button" onClick={onNewSession} aria-label={t('新聊天', 'New chat')} title={t('新聊天', 'New chat')}><NavIcon name="compose" /></button>
        <button type="button" aria-expanded={searchOpen} aria-label={t('搜索聊天', 'Search chats')} title={t('搜索聊天', 'Search chats')} onClick={() => {
          if (searchOpen) onSearchChange('');
          onSearchOpenChange(!searchOpen);
        }}><SidebarIcon name="search" /></button>
      </>}
      {supportsCollaboration && <a href="/workspace" target="_blank" rel="noopener" aria-label={t('协作工作台', 'Team workspace')}
        title={t('协作工作台', 'Team workspace')}><NavIcon name="workspace" /></a>}
      {supportsCollaboration && <a href="/workspace?center=tasks" target="_blank" rel="noopener" aria-label={t('全局任务指挥中心', 'Task center')}
        title={t('全局任务指挥中心', 'Task center')}><svg viewBox="0 0 24 24" width="18" height="18" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" fill="none" aria-hidden="true"><path d="m3 6 2 2 4-5m-6 11 2 2 4-5M13 6h8m-8 8h8M3 21h18" /></svg></a>}
      <div className="chat-nav-rail-bottom">
        {onOpenTeam && <button type="button" aria-haspopup="dialog" onClick={onOpenTeam} aria-label={t('团队账号与设备', 'Team account and devices')}
          title={t('团队账号与设备', 'Team account and devices')}><NavIcon name="account" /></button>}
        <button type="button" aria-expanded={appearanceOpen} aria-controls={appearanceOpen ? appearanceId : undefined}
          aria-label={t('外观设置', 'Appearance')} title={t('外观设置', 'Appearance')} onClick={() => setAppearanceOpen(value => !value)}>
          <NavIcon name="settings" /></button>
      </div>
    </nav>
    <div className="chat-nav-panel">
      <header className="chat-nav-header"><span className="chat-nav-brand"><BrandMark size={20} />AI Anywhere</span>
        <button className="sidebar-tool mobile-only" onClick={onClose} aria-label={t('收起会话列表', 'Collapse session list')}>
          <SidebarIcon name="panel-close" /></button>
      </header>
      <div className="chat-nav-scroll">
        {!directChannelId && searchOpen && <label className="compact-search session-search-panel">
          <span className="compact-search-icon"><SidebarIcon name="search" /></span>
          <input autoFocus value={search} aria-label={t('搜索聊天', 'Search chats')}
            onChange={event => onSearchChange(event.target.value)}
            onKeyDown={event => { if (event.key === 'Escape') { onSearchChange(''); onSearchOpenChange(false); } }}
            placeholder={t('搜索标题、目录或内容', 'Search titles, folders or content')} />
        </label>}
        {searchOpen && query && !directChannelId && historyRequest && <SessionTextSearch key={JSON.stringify([environmentId, query, itemsView])}
          request={historyRequest} sessions={sessions} query={query} itemsView={itemsView} select={onSelect} />}
        <details className="chat-nav-runtimes" open={!!directChannelId || (!sessions.length && !query)}>
          <summary className="chat-nav-row"><NavIcon name="agents" /><span>{t('智能体', 'Agents')}</span>
            <small title={runtimeLabel}>{runtimeLabel}</small><i className="chat-nav-chevron" aria-hidden="true" /></summary>
          <div className="chat-nav-runtime-body">
            <EnvironmentSwitcher value={environmentId} environmentIds={environmentIds} labels={environmentLabels} onRename={onEnvironmentRename}
              directChannels={directChannels} directChannelId={directChannelId} onDirectChange={onDirectChange}
              onlineEnvironmentIds={onlineEnvironmentIds} onChange={onEnvironmentChange} />
            {supportsCollaboration && <a className="chat-nav-connect" href="/workspace?view=local" target="_blank" rel="noopener">
              <SidebarIcon name="plus" />{t('连接其他 Agent', 'Connect another agent')}</a>}
          </div>
        </details>
        {!directChannelId && <nav className="session-list" aria-label={t('聊天记录', 'Chat history')}>
          {projects.size > 0 && <h2>{t('项目', 'Projects')}</h2>}
          {Array.from(projects, ([path, group]) => <details key={path + (query ? ':search' : '')} open className="chat-nav-project">
            <summary title={path} className="chat-nav-row"><NavIcon name="folder" /><span>{sessionProjectName(path)}</span>
              <i className="chat-nav-chevron" aria-hidden="true" /></summary>
            <div className="chat-nav-project-chats">{group.map(chatRow)}</div>
          </details>)}
          {(ungrouped.length > 0 || !projects.size) && <h2>{t('聊天', 'Chats')}</h2>}
          {ungrouped.map(chatRow)}
          {partialSearch && <p className="empty-list" role="status">{t('暂时只能搜索已显示的摘要', 'Only loaded summaries are searchable right now')}</p>}
          {!projects.size && !ungrouped.length && !partialSearch && <p className="empty-list" role="status">{searching
            ? t('正在搜索完整标题和预览…', 'Searching full titles and previews…')
            : query ? t('没有匹配的聊天', 'No matching chats') : t('暂无聊天记录', 'No chats yet')}</p>}
        </nav>}
      </div>
      <AndroidDownloadLink />
      {appearanceOpen && <section id={appearanceId} className="chat-nav-theme-controls" aria-label={t('外观设置', 'Appearance')}>
        <AppearanceToggle /><ThemePaletteControls compactLabel />
      </section>}
    </div>
  </aside>;
});
