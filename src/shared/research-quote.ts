export const RESEARCH_READY = 'anywhere.research.ready';
export const RESEARCH_QUOTE = 'anywhere.research.quote';
export const RESEARCH_ACK = 'anywhere.research.ack';
export const RESEARCH_ERROR = 'anywhere.research.error';

export type ResearchQuote = { id: string; text: string; url: string };

export function parseResearchQuote(value: unknown): ResearchQuote | null {
  if (!value || typeof value !== 'object') return null;
  const { id, text, url } = value as Record<string, unknown>;
  if (typeof id !== 'string' || !/^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/i.test(id)
    || typeof text !== 'string' || !text.trim() || typeof url !== 'string') return null;
  try {
    const source = new URL(url);
    if (!['http:', 'https:'].includes(source.protocol) || source.username || source.password || /[\r\n\s]/u.test(url)) return null;
    return { id, text, url };
  } catch { return null; }
}
