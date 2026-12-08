import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react';
import type { CollabProject } from '../../src/shared/collaboration';
import { ContextMenu, type MenuAnchor, type MenuItem } from './context-menu';
import { QuoteToResearch } from './room-message-menu';
import { appendResearchQuote, findResearchProject, researchDraftChanged } from './research-room-draft';
import { t } from './i18n';

type Access = { accountId?: string; available: boolean; request<T>(action: string, payload: Record<string, unknown>): Promise<T> };
type PageTarget = MenuAnchor & { excerpt: string; link?: string };

function sourceUrl() {
  const url = new URL(window.location.href);
  const path = url.pathname === '/extension/sidepanel' ? (url.searchParams.get('view') === 'research' ? '/workspace' : '/') : url.pathname;
  const source = new URL(path, url.origin);
  // Keep navigation state; a pairing link or an extension handshake is never a citation.
  for (const key of ['project', 'workspace', 'section', 'run', 'run-view', 'layout', 'environment', 'thread', 'view']) {
    const value = url.searchParams.get(key);
    if (value && !(key === 'view' && value === 'research')) source.searchParams.set(key, value);
  }
  return source.href;
}

export function SiteContextMenu({ children, access }: { children: ReactNode; access: Access }) {
  const [target, setTarget] = useState<PageTarget | null>(null);
  const [notice, setNotice] = useState<{ text: string; room?: string } | null>(null);
  const close = useCallback(() => setTarget(null), []);
  const live = useRef(false);
  useEffect(() => {
    live.current = true;
    function open(event: MouseEvent) {
      if (event.defaultPrevented || event.shiftKey || !(event.target instanceof Element)) return;
      const element = event.target;
      if (element.closest('[role="menu"], input[type="password"], iframe')) return;
      let excerpt = '';
      if (element instanceof HTMLInputElement || element instanceof HTMLTextAreaElement) {
        if (element.selectionStart == null || element.selectionEnd == null) return;
        excerpt = element.value.slice(element.selectionStart, element.selectionEnd);
        if (!excerpt.trim()) return; // Keep native editing commands at the caret.
      } else {
        excerpt = window.getSelection()?.toString() || '';
        if (!excerpt.trim() && element.closest('[contenteditable="true"], select')) return;
      }
      const anchor = element.closest<HTMLAnchorElement>('a[href]');
      let link: string | undefined;
      if (anchor) {
        if (anchor.protocol === 'https:' || anchor.protocol === 'http:') link = anchor.href;
        else if (!excerpt) return;
      }
      const box = element.getBoundingClientRect();
      event.preventDefault();
      setNotice(null);
      setTarget({ element, x: event.clientX || box.left + 12, y: event.clientY || box.top + 12, excerpt, link });
    }
    // Specific message and tool menus get the first opportunity to handle the click.
    document.addEventListener('contextmenu', open);
    return () => { live.current = false; document.removeEventListener('contextmenu', open); };
  }, []);
  useEffect(() => {
    if (!notice) return;
    const id = window.setTimeout(() => setNotice(null), notice.room ? 10000 : 4000);
    return () => window.clearTimeout(id);
  }, [notice]);

  async function quote(excerpt: string) {
    const url = sourceUrl();
    try {
      const directory = await access.request<{ projects: CollabProject[]; viewerId?: string }>('collab.list', {});
      if (!live.current) return;
      if (!directory.viewerId || (access.accountId && access.accountId !== directory.viewerId)) throw Error('viewer_changed');
      const room = findResearchProject(directory.projects);
      if (!room) { setNotice({ text: t('未找到唯一的资料聊天室，请在工作台检查资料项目。', 'Check the research project in your workspace.') }); return; }
      const key = JSON.stringify(['aianywhere.room.draft', directory.viewerId, room.id, '']);
      appendResearchQuote(key, { id: crypto.randomUUID(), text: excerpt, url });
      window.dispatchEvent(new CustomEvent(researchDraftChanged, { detail: key }));
      setNotice({ text: t('已追加到资料聊天室草稿。', 'Added to the research room draft.'), room: '/workspace?section=room&project=' + encodeURIComponent(room.id) });
    } catch (error) {
      if (live.current) setNotice({ text: error instanceof Error && error.message === 'draft_too_long'
        ? t('引用后会超过草稿字数上限，请缩短选文。', 'Select a shorter passage to fit the draft.')
        : t('未能保存引用，请检查登录和连接后重试。', 'Could not save the quote. Check your connection and sign-in.') });
    }
  }
  async function copy(value: string) {
    try { await navigator.clipboard.writeText(value); setNotice({ text: t('已复制。', 'Copied.') }); }
    catch { setNotice({ text: t('复制失败，请检查剪贴板权限。', 'Could not copy. Check clipboard access.') }); }
  }
  const items: MenuItem[] = [];
  if (target?.excerpt.trim()) items.push(
    { icon: 'copy', label: t('复制选文', 'Copy selection'), run: () => void copy(target.excerpt) },
    { icon: 'reply', label: t('引用到资料聊天室', 'Quote in research room'), disabled: !access.available, run: () => void quote(target.excerpt) },
  );
  if (target?.link) {
    const link = target.link;
    items.push({ icon: 'link', label: t('在新标签页打开链接', 'Open link in new tab'), run: () => { window.open(link, '_blank', 'noopener'); } },
      { icon: 'copy', label: t('复制链接地址', 'Copy link address'), run: () => void copy(link) });
  }
  items.push({ icon: 'room', label: t('打开资料聊天室', 'Open research room'), divider: !!items.length,
    run: () => { window.open('/workspace?research=1&section=room', '_blank', 'noopener'); } },
    { icon: 'link', label: t('复制页面链接', 'Copy page link'), run: () => void copy(sourceUrl()) },
    { icon: 'refresh', label: t('刷新页面', 'Reload page'), run: () => window.location.reload() });
  return <QuoteToResearch.Provider value={access.available ? quote : null}>
    {children}
    {target && <ContextMenu label={t('页面操作', 'Page actions')} target={target} items={items} close={close} />}
    {notice && <div role="status" className="site-menu-notice">{notice.text}
      {notice.room && <a href={notice.room} target="_blank" rel="noopener">{t('查看草稿', 'View draft')}</a>}
    </div>}
  </QuoteToResearch.Provider>;
}
