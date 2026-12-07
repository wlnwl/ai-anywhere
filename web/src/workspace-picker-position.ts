import { useLayoutEffect, type RefObject } from 'react';

export function useWorkspacePickerPosition(
  open: boolean,
  trigger: RefObject<HTMLElement | null>,
  popup: RefObject<HTMLElement | null>,
  preferredWidth: number,
  search: RefObject<HTMLInputElement | null>
) {
  useLayoutEffect(() => {
    const anchor = trigger.current;
    const panel = popup.current;
    if (!open || !anchor || !panel) return;
    panel.showPopover?.();
    const viewport = window.visualViewport;
    function position() {
      const rect = anchor!.getBoundingClientRect();
      const x = viewport?.offsetLeft ?? 0,
        y = viewport?.offsetTop ?? 0;
      const w = viewport?.width ?? window.innerWidth,
        h = viewport?.height ?? window.innerHeight;
      const width = Math.min(preferredWidth, w - 16);
      const below = y + h - rect.bottom - 12,
        above = rect.top - y - 12;
      const overlay = Math.max(above, below) < 245;
      const up = !overlay && below < 275 && above > below;
      Object.assign(panel!.style, {
        width: width + 'px',
        maxHeight: Math.min(430, overlay ? h - 16 : up ? above : below) + 'px',
        left: Math.max(x + 8, Math.min(rect.left, x + w - width - 8)) + 'px',
        top: (overlay ? y + 8 : up ? rect.top - 4 : rect.bottom + 4) + 'px',
        transform: up ? 'translateY(-100%)' : '',
      });
    }
    position();
    // Keep touch browsing above the keyboard until the user taps Search.
    const touch = window.matchMedia?.('(pointer: coarse)').matches && !anchor.matches(':focus-visible');
    (touch ? panel : search.current)?.focus({ preventScroll: true });
    window.addEventListener('resize', position);
    viewport?.addEventListener('resize', position);
    viewport?.addEventListener('scroll', position);
    document.addEventListener('scroll', position, true);
    return () => {
      window.removeEventListener('resize', position);
      viewport?.removeEventListener('resize', position);
      viewport?.removeEventListener('scroll', position);
      document.removeEventListener('scroll', position, true);
    };
  }, [open, preferredWidth, trigger, popup, search]);
}
