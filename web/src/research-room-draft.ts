import type { CollabProject } from '../../src/shared/collaboration';
import { COLLAB_ROOM_MAX_TEXT } from '../../src/shared/collaboration';
import type { ResearchQuote } from '../../src/shared/research-quote';

export type ResearchPanel = { origin: string; channel: string; accountId: string };
export const researchDraftChanged = 'aianywhere:research-draft-changed';

const researchName = '资料聊天室';
const researchContext = '团队共同查资料、核对来源并整理结论。引用资料时请附可打开的来源链接。';
const canonicalId = '84e9256c-7ec3-560c-8025-a14fcca6f6e2';

export function isResearchProject(project: Pick<CollabProject, 'name' | 'context'>) {
  return project.name === researchName && project.context === researchContext;
}

export function findResearchProject(projects: CollabProject[]) {
  const matches = projects.filter(isResearchProject);
  return matches.find(project => project.id === canonicalId) ?? (matches.length === 1 ? matches[0] : undefined);
}

type StoredDraft = { text: string; applied: string[] };

// Text and receipts share a single storage write. Closing the panel after that
// write but before its acknowledgment cannot append the same capture twice.
export function readResearchDraft(key: string): StoredDraft {
  const raw = window.localStorage.getItem(key);
  if (raw === null) return { text: window.sessionStorage.getItem(key) ?? '', applied: [] };
  const saved = JSON.parse(raw) as StoredDraft;
  if (typeof saved.text !== 'string' || !Array.isArray(saved.applied)) throw new Error('invalid_research_draft');
  return saved;
}

export function writeResearchDraft(key: string, text: string) {
  const saved = readResearchDraft(key);
  window.localStorage.setItem(key, JSON.stringify({ ...saved, text }));
  window.sessionStorage.removeItem(key);
}

export function appendResearchQuote(key: string, quote: ResearchQuote) {
  const saved = readResearchDraft(key);
  if (saved.applied.includes(quote.id)) return saved.text;
  const block = quote.text.replace(/\r\n?/g, '\n').split('\n').map(line => '> ' + line).join('\n') + '\n' + quote.url;
  const text = saved.text ? saved.text + '\n\n' + block : block;
  if (text.length > COLLAB_ROOM_MAX_TEXT) throw new Error('draft_too_long');
  window.localStorage.setItem(key, JSON.stringify({ text, applied: [...saved.applied, quote.id] }));
  return text;
}
