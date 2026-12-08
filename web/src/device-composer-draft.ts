import { useCallback, useState, type SetStateAction } from 'react';

export function useDeviceComposerDraft(account: string, environment: string, thread: string | null) {
  const [drafts, setDrafts] = useState<Record<string, string>>({});
  const setPrompt = useCallback((update: SetStateAction<string>, targetThread = thread) => {
    const key = JSON.stringify([account, environment, targetThread]);
    setDrafts(current => {
      const previous = current[key] || '';
      const value = typeof update === 'function' ? update(previous) : update;
      if (value === previous) return current;
      const next = { ...current };
      if (value) next[key] = value;
      else delete next[key];
      return next;
    });
  }, [account, environment, thread]);
  const adoptNewThreadDraft = useCallback((assignedId: string) => {
    const pending = JSON.stringify([account, environment, null]);
    const assigned = JSON.stringify([account, environment, assignedId]);
    setDrafts(current => {
      if (!current[pending]) return current;
      const next = { ...current, [assigned]: [current[assigned], current[pending]].filter(Boolean).join('\n\n') };
      delete next[pending];
      return next;
    });
  }, [account, environment]);
  return [drafts[JSON.stringify([account, environment, thread])] || '', setPrompt, adoptNewThreadDraft] as const;
}
