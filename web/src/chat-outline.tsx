import { useCallback, useEffect, useId, useRef, useState } from 'react';
import { t } from './i18n';

export type ChatOutlineEntry = { id: string; text: string };

const narrowScreen = '(max-width: 1040px)';

export function useChatOutline() {
  const [open, setOpen] = useState(false);
  const panelId = useId();
  const buttonRef = useRef<HTMLButtonElement>(null);
  const toggle = useCallback(() => setOpen(value => !value), []);
  const close = useCallback((restoreFocus = true) => {
    setOpen(false);
    if (restoreFocus) buttonRef.current?.focus({ preventScroll: true });
  }, []);
  return { open, toggle, close, panelId, buttonRef };
}

type ChatOutlineState = ReturnType<typeof useChatOutline>;

export function ChatOutlineButton({ outline }: { outline: ChatOutlineState }) {
  const label = t('会话大纲', 'Conversation outline');
  return <button ref={outline.buttonRef} type="button" className="icon-button chat-outline-toggle"
    aria-label={label} aria-expanded={outline.open} aria-controls={outline.open ? outline.panelId : undefined}
    title={label} onClick={outline.toggle} onKeyDown={event => {
      if (event.key === 'Escape' && outline.open) { event.preventDefault(); event.stopPropagation(); outline.close(); }
    }}>
    <svg viewBox="0 0 24 24" aria-hidden="true"><rect x="3.5" y="5" width="17" height="14" rx="2" /><path d="M14.5 5v14m3-9h1.5m-1.5 4h1.5" /></svg>
  </button>;
}

export function ChatOutline({ outline, entries, onJump }: {
  outline: ChatOutlineState; entries: readonly ChatOutlineEntry[]; onJump(id: string): void | boolean;
}) {
  const { open, close, panelId } = outline;
  const [active, setActive] = useState<string>();
  const closeButton = useRef<HTMLButtonElement>(null);
  const panel = useRef<HTMLElement>(null);
  const titleId = useId();
  useEffect(() => {
    if (!open) return;
    closeButton.current?.focus({ preventScroll: true });
    const media = window.matchMedia?.(narrowScreen);
    const resize = (event: MediaQueryListEvent) => {
      if (event.matches) close(panel.current?.contains(document.activeElement));
    };
    media?.addEventListener('change', resize);
    return () => media?.removeEventListener('change', resize);
  }, [open, close]);

  if (!open) return null;
  return <aside id={panelId} ref={panel} className="chat-outline" aria-labelledby={titleId} onKeyDown={event => {
    if (event.key === 'Escape') { event.preventDefault(); event.stopPropagation(); close(); }
  }}>
    <header className="chat-outline-header">
      <h2 id={titleId}>{t('会话大纲', 'Conversation outline')}</h2>
      <button ref={closeButton} type="button" className="chat-outline-close" aria-label={t('关闭会话大纲', 'Close conversation outline')} onClick={() => close()}>
        <svg viewBox="0 0 24 24" aria-hidden="true"><path d="m6 6 12 12M18 6 6 18" /></svg>
      </button>
    </header>
    {entries.length ? <ol className="chat-outline-list">{entries.map(({ id, text }, index) => {
      const message = text.trim().replace(/\s+/gu, ' ') || t('消息没有文字', 'Message without text');
      const preview = message.length > 160 ? message.slice(0, 160) + '…' : message;
      return <li key={id}><button type="button" aria-current={active === id ? 'location' : undefined} onClick={() => {
        if (onJump(id) === false) return;
        setActive(id);
        if (window.matchMedia?.(narrowScreen)?.matches) close();
      }}><span className="chat-outline-number" aria-hidden="true">{index + 1}</span><span className="chat-outline-preview">{preview}</span></button></li>;
    })}</ol> : <p className="chat-outline-empty">{t('暂无已加载的消息。', 'No loaded messages yet.')}</p>}
  </aside>;
}

export function jumpToChatEntry(container: HTMLElement | null, id: string) {
  if (!container) return false;
  const entry = Array.from(container.querySelectorAll<HTMLElement>('[data-timeline-id]')).find(node => node.dataset.timelineId === id);
  if (!entry) return false;
  container.scrollTop = Math.max(0, container.scrollTop + entry.getBoundingClientRect().top - container.getBoundingClientRect().top - 12);
  return true;
}
