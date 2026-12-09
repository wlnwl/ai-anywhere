import { createContext, useContext, type MouseEvent } from 'react';
import { ContextMenu, type MenuItem } from './context-menu';
import { t } from './i18n';

export const QuoteToResearch = createContext<((excerpt: string) => void) | null>(null);

export type RoomMenuTarget = {
  element: HTMLElement; x: number; y: number; text: string; excerpt: string;
  author: string; context: string; deviceId?: string;
};

export function appendMessageQuote(draft: string, target: Pick<RoomMenuTarget, 'author' | 'excerpt'>) {
  const block = [target.author, ...target.excerpt.split(/\r?\n/)].map(line => '> ' + line).join('\n');
  return draft ? draft + '\n\n' + block : block;
}

export function roomMenuTarget(event: MouseEvent<HTMLElement>, author: string, text: string, context: string, deviceId?: string, element = event.currentTarget): RoomMenuTarget | null {
  if (event.type === 'click' && element.tagName === 'BUTTON' && text) {
    const rect = element.getBoundingClientRect();
    return { element, x: rect.left, y: rect.bottom, text, excerpt: text, author, context, deviceId };
  }
  if (!text || event.shiftKey && event.button === 2 ||
      (event.target instanceof Element && event.target.closest('a, button, input, textarea, [contenteditable="true"]'))) return null;
  const selection = window.getSelection();
  if (selection && !selection.isCollapsed && selection.toString() &&
      !(element.contains(selection.anchorNode) && element.contains(selection.focusNode))) return null;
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
  const quoteToResearch = useContext(QuoteToResearch);
  const items: MenuItem[] = [
    { label: target.excerpt === target.text ? t('复制消息', 'Copy message') : t('复制选文', 'Copy selection'), icon: 'copy', run: () => copy(target.excerpt) },
    { label: t('引用到草稿', 'Quote in draft'), icon: 'reply', disabled: !canQuote, run: quote },
  ];
  if (quoteToResearch) items.push({ label: t('引用到资料聊天室', 'Quote in research room'), icon: 'room', run: () => quoteToResearch(target.excerpt) });
  items.push({ label: t('复制上下文', 'Copy discussion'), icon: 'context', divider: true, run: () => copy(target.context) });
  if (assign) items.push({ label: t('分配为任务', 'Create task'), icon: 'task', run: assign });
  return <ContextMenu target={target} label={t('消息操作', 'Message actions')} items={items} close={close} />;
}
