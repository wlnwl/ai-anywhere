// Older public messages may omit phase. A private or unknown phase must stay distinct.
export function publicMessagePhase(phase: unknown, channel: unknown, recipient: unknown) {
  if ((recipient && recipient !== 'all') || (channel && !['commentary', 'final', 'final_answer'].includes(String(channel)))) return null;
  const value = phase || (channel === 'final' ? 'final_answer' : channel);
  if (!value) return '';
  if (value === 'partial_answer' || value === 'commentary') return 'commentary';
  return value === 'final_answer' ? 'final_answer' : null;
}

/** Codex exposes displayable summaries separately from a reasoning item's other fields. */
export function publicReasoningSummaryParts(item: Record<string, unknown>): string[] {
  const parts = item.summary ?? item.summary_text;
  if (typeof parts === 'string') return [parts];
  if (!Array.isArray(parts)) return [];
  return parts.map(part => {
    if (typeof part === 'string') return part;
    return part?.type === 'summary_text' && typeof part.text === 'string' ? part.text : '';
  });
}
