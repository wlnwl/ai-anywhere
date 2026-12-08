import { useLayoutEffect, useRef, type MouseEvent } from 'react';
import { createPortal } from 'react-dom';
import { t } from './i18n';
import './room-message-menu.css';

export type RoomMenuTarget = {
  element: HTMLElement; x: number; y: number; text: string; excerpt: string;
  author: string; context: string; deviceId?: string;
};

export function roomMenuTarget(event: MouseEvent<HTMLElement>, author: string, text: string, context: string, deviceId?: string): RoomMenuTarget | null {
  if (!text || event.shiftKey && event.button === 2 ||
      (event.target instanceof Element && event.target.closest('a, button, input, textarea, [contenteditable="true"]'))) return null;
  const element = event.currentTarget;
  const selection = window.getSelection();
  const excerpt = selection && !selection.isCollapsed && element.contains(selection.anchorNode) && element.contains(selection.focusNode)
    ? selection.toString() : '';
  const rect = element.getBoundingClientRect();
  event.preventDefault();
  return { element, x: event.clientX || rect.left + 12, y: event.clientY || rect.top + 12,
    text, excerpt: excerpt || text, author, context, deviceId };
}

type MenuProps = {
  target: RoomMenuTarget; close(): void; quote(): void; assign?: () => void;
  copy(text: string): void; canQuote: boolean;
};

export function RoomMessageMenu({ target, close, quote, assign, copy, canQuote }: MenuProps) {
  const menu = useRef<HTMLDivElement>(null);
  useLayoutEffect(() => {
    const el = menu.current!;
    const rect = el.getBoundingClientRect();
    el.style.left = Math.max(4, Math.min(target.x, document.documentElement.clientWidth - rect.width - 4)) + 'px';
    el.style.top = Math.max(4, Math.min(target.y, document.documentElement.clientHeight - rect.height - 4)) + 'px';
    el.querySelector('button')?.focus({ preventScroll: true });
    function outside(event: Event) {
      if (event.target instanceof Node && !el.contains(event.target)) close();
    }
    document.addEventListener('pointerdown', outside, true);
    document.addEventListener('focusin', outside);
    document.addEventListener('scroll', outside, true);
    window.addEventListener('resize', close);
    return () => {
      document.removeEventListener('pointerdown', outside, true);
      document.removeEventListener('focusin', outside);
      document.removeEventListener('scroll', outside, true);
      window.removeEventListener('resize', close);
    };
  }, [target, close]);

  function act(action: () => void) {
    close();
    target.element.focus({ preventScroll: true });
    action();
  }
  return createPortal(<div ref={menu} className="room-message-menu" role="menu" aria-label={t('消息操作', 'Message actions')}
    onContextMenu={event => event.preventDefault()} onKeyDown={event => {
      if (event.key === 'Escape') { event.preventDefault(); act(() => {}); return; }
      if (event.key === 'Tab') { close(); return; }
      const entries = [...event.currentTarget.querySelectorAll<HTMLButtonElement>('button:enabled')];
      const i = entries.indexOf(document.activeElement as HTMLButtonElement);
      let index: number;
      switch (event.key) {
        case 'ArrowDown': index = (i + 1) % entries.length; break;
        case 'ArrowUp': index = (i + entries.length - 1) % entries.length; break;
        case 'Home': index = 0; break;
        case 'End': index = entries.length - 1; break;
        default: return;
      }
      event.preventDefault(); entries[index].focus();
    }}>
    <button role="menuitem" type="button" onClick={() => act(() => copy(target.excerpt))}>
      <svg viewBox="0 0 20 20" aria-hidden="true"><rect x="7" y="7" width="10" height="10" rx="2"/><path d="M13 4H5a2 2 0 0 0-2 2v7"/></svg>
      {target.excerpt === target.text ? t('复制消息', 'Copy message') : t('复制选文', 'Copy selection')}
    </button>
    <button role="menuitem" type="button" disabled={!canQuote} onClick={() => act(quote)}>
      <svg viewBox="0 0 20 20" aria-hidden="true"><path d="m7.5 4.5-5 5 5 5M3 9.5h7.5a5.5 5.5 0 0 1 5.5 5.5"/></svg>
      {t('引用到草稿', 'Quote in draft')}
    </button>
    <div className="room-menu-rule" role="separator"/>
    <button role="menuitem" type="button" onClick={() => act(() => copy(target.context))}>
      <svg viewBox="0 0 20 20" aria-hidden="true"><path d="M6 5H4v12h12v-3M8 3h7v6M15 3l-7 7M7 14h6"/></svg>
      {t('复制上下文', 'Copy discussion')}
    </button>
    {assign && <button role="menuitem" type="button" onClick={() => act(assign)}>
      <svg viewBox="0 0 20 20" aria-hidden="true"><path d="M4 3.5h12a1 1 0 0 1 1 1v9a1 1 0 0 1-1 1H8L4 18v-3.5H3V4.5a1 1 0 0 1 1-1Z"/><path d="M7 9h6m-3-3v6"/></svg>
      {t('分配为任务', 'Create task')}
    </button>}
  </div>, document.body);
}
