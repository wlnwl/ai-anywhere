import type { ResearchQuote } from '../../src/shared/research-quote.js';

export const QUOTE_MENU = 'quote-to-research-room';
export const roomViewKey = (windowId: number) => `research:${windowId}:view`;
export const viewerKey = (windowId: number, origin: string) => `research:${windowId}:viewer:${origin}`;
export const quotePrefix = (windowId: number) => `research:${windowId}:quote:`;
export type PendingQuote = ResearchQuote & { origin: string; accountId: string; createdAt: number };

// Individual keys preserve simultaneous clicks without a read/modify/write queue.
export async function captureQuote(windowId: number, text: string, url: string) {
  const { panelOrigin, origin } = await chrome.storage.local.get(['panelOrigin', 'origin']);
  const destination = typeof panelOrigin === 'string' ? panelOrigin : typeof origin === 'string' ? origin : '';
  const viewer = viewerKey(windowId, destination);
  const savedViewer = (await chrome.storage.session.get(viewer))[viewer];
  const accountId = typeof savedViewer === 'string' ? savedViewer : '';
  const id = crypto.randomUUID();
  await chrome.storage.session.set({
    [quotePrefix(windowId) + id]: { id, text, url, origin: destination, accountId, createdAt: Date.now() } satisfies PendingQuote,
    [roomViewKey(windowId)]: true,
  });
}
