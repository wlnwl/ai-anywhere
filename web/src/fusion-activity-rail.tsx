import { useEffect, useRef, useState } from 'react';
import { t } from './i18n';
import './fusion-activity-rail.css';

export type WorkspaceAction = 'native' | 'search' | 'room' | 'tasks' | 'files' | 'settings';
const paths = {
  native: 'M3 4h18v16H3zM6 8l3 3-3 3m5 0h5',
  search: 'M15.5 15.5 21 21 M18 10.5a7.5 7.5 0 1 1-15 0 7.5 7.5 0 0 1 15 0Z',
  room: 'M3 4.5h18v12H9l-6 4Z',
  tasks: 'm3 6 1.5 1.5L7 4.5 M10 6h11 M3 12h4m3 0h11 M3 18h4m3 0h11',
  files: 'M2.5 6h7l2 2h10v11h-19Z',
  settings: 'm9.5 4 .8-2h3.5l.8 2 2 .9 2.2-.4 1.7 3-1.4 1.7.2 2.8 1.4 1.7-1.8 3-2.2-.4-2 .9-.8 2h-3.5l-.8-2-2-.9-2.2.4-1.8-3L5 12.5v-2.3L3.6 8.5l1.7-3 2.2.4Z M15 11.4a3 3 0 1 1-6 0 3 3 0 0 1 6 0Z',
};
function Icon({ name }: { name: WorkspaceAction }) {
  return <svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.55" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><path d={paths[name]} /></svg>;
}
export const searchLabel = () => t('搜索 Bot、作业和工作树', 'Search bots, runs and worktrees');

export function FusionActivityRail({ active, engineering, onSelect }: { active?: WorkspaceAction; engineering: boolean; onSelect(action: WorkspaceAction): void }) {
  const entries = [
    ['search', searchLabel(), t('搜索', 'Search')], ['room', t('协作聊天室', 'Team chat'), t('聊天', 'Chat')],
    ['tasks', t('任务队列', 'Task queue'), t('任务', 'Tasks')],
    ['native', t('开发工具', 'Developer tools'), t('工具', 'Tools')], ['files', t('共享文件', 'Shared files'), t('文件', 'Files')],
    ['settings', t('项目设置', 'Project settings'), t('设置', 'Settings')],
  ] as const;
  return <nav className="fusion-activity" aria-label={t('工作区工具栏', 'Workspace toolbar')}>
    {entries.filter(([action]) => engineering || action !== 'native').map(([action, label, compact]) => <button key={action} type="button" aria-label={label} title={label}
      className={action === 'settings' ? 'fusion-activity-settings' : undefined}
      aria-current={active === action ? 'page' : undefined} onClick={() => onSelect(action)}><Icon name={action} />
      <span className="activity-label">{action === 'search' ? compact : label}</span><span className="activity-compact-label">{compact}</span>
    </button>)}
  </nav>;
}

export type SearchItem = { id: string; label: string; detail: string; run(): void };
export function WorkspaceSearch({ items, close }: { items: SearchItem[]; close(): void }) {
  const dialog = useRef<HTMLDialogElement>(null);
  const [query, setQuery] = useState('');
  const results = items.filter(item => (item.label + ' ' + item.detail).toLocaleLowerCase().includes(query.trim().toLocaleLowerCase()));
  useEffect(() => { dialog.current?.showModal(); }, []);
  function pick(item: SearchItem) { close(); item.run(); }
  return <dialog ref={dialog} className="fusion-search-dialog" aria-label={searchLabel()} onCancel={close}
    onClick={e => { if (e.target === e.currentTarget) close(); }}
    onKeyDown={e => {
      if (e.key !== 'ArrowDown' && e.key !== 'ArrowUp') return;
      const buttons = Array.from(dialog.current?.querySelectorAll<HTMLButtonElement>('.fusion-search-result') ?? []);
      if (!buttons.length) return;
      e.preventDefault();
      const index = buttons.indexOf(document.activeElement as HTMLButtonElement);
      const next = e.key === 'ArrowDown' ? (index + 1) % buttons.length : (index < 1 ? buttons.length - 1 : index - 1);
      buttons[next].focus();
    }}>
    <div className="fusion-search-input"><Icon name="search" />
      <input autoFocus aria-label={searchLabel()} value={query} placeholder={searchLabel()} onChange={e => setQuery(e.target.value)}
        onKeyDown={e => { if (e.key === 'Enter' && !e.nativeEvent.isComposing && results[0]) { e.preventDefault(); pick(results[0]); } }} />
      <button type="button" aria-label={t('关闭搜索', 'Close search')} onClick={close}>Esc</button>
    </div>
    <div className="fusion-search-results">
      {results.map(item => <button type="button" key={item.id} className="fusion-search-result" onClick={() => pick(item)}>
        <span>{item.label}</span><small>{item.detail}</small></button>)}
      {!results.length && <p role="status">{t('没有匹配项', 'No matches')}</p>}
    </div>
  </dialog>;
}
