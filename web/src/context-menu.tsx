import { Fragment, useLayoutEffect, useRef } from 'react';
import { createPortal } from 'react-dom';

const icons = {
  copy: <><rect x="7" y="7" width="10" height="10" rx="2"/><path d="M13 4H5a2 2 0 0 0-2 2v7"/></>,
  reply: <path d="m7.5 4.5-5 5 5 5M3 9.5h7.5a5.5 5.5 0 0 1 5.5 5.5"/>,
  context: <path d="M6 5H4v12h12v-3M8 3h7v6M15 3l-7 7M7 14h6"/>,
  task: <path d="M4 3.5h12a1 1 0 0 1 1 1v9a1 1 0 0 1-1 1H8L4 18v-3.5H3V4.5a1 1 0 0 1 1-1ZM7 9h6m-3-3v6"/>,
  room: <path d="M3 3.5h14v10H9l-5 4v-4H3zM6 7h8M6 10h5"/>,
  link: <path d="m8 12 4-4m-5 1L5 11a3 3 0 0 0 4 4l2-2m-2-6 2-2a3 3 0 0 1 4 4l-2 2"/>,
  refresh: <path d="M16.5 8a6.5 6.5 0 1 0 .1 4M17 3v5h-5"/>,
};

export type MenuAnchor = { element: Element; x: number; y: number };
export type MenuItem = { label: string; icon: keyof typeof icons; run(): void; disabled?: boolean; divider?: boolean };

export function ContextMenu({ target, label, items, close }: {
  target: MenuAnchor; label: string; items: MenuItem[]; close(): void;
}) {
  const menu = useRef<HTMLDivElement>(null);
  useLayoutEffect(() => {
    const el = menu.current!;
    const rect = el.getBoundingClientRect();
    el.style.left = Math.max(4, Math.min(target.x, document.documentElement.clientWidth - rect.width - 4)) + 'px';
    el.style.top = Math.max(4, Math.min(target.y, document.documentElement.clientHeight - rect.height - 4)) + 'px';
    el.querySelector<HTMLButtonElement>('button:enabled')?.focus({ preventScroll: true });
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

  function dismiss() {
    close();
    (target.element as HTMLElement).focus?.({ preventScroll: true });
  }
  return createPortal(<div ref={menu} className="room-message-menu" role="menu" aria-label={label}
    onContextMenu={event => event.preventDefault()} onKeyDown={event => {
      if (event.key === 'Escape') { event.preventDefault(); dismiss(); return; }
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
      event.preventDefault(); entries[index]?.focus();
    }}>
    {items.map(item => <Fragment key={item.label}>
      {item.divider && <div className="room-menu-rule" role="separator"/>}
      <button role="menuitem" type="button" disabled={item.disabled} onClick={() => { dismiss(); item.run(); }}>
        <svg viewBox="0 0 20 20" aria-hidden="true">{icons[item.icon]}</svg>{item.label}
      </button>
    </Fragment>)}
  </div>, target.element.closest('dialog[open]') ?? document.body);
}
