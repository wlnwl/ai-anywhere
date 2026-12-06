import { t } from './i18n';

export type PromptChip = { id: string; label: string; prompt: string };

export function PromptChips({ chips, disabled, onPick }: {
  chips: readonly PromptChip[];
  disabled?: boolean;
  onPick(prompt: string): void;
}) {
  if (!chips.length) return null;
  return (
    <div className="prompt-chips" role="group" aria-label={t('快捷意图指令', 'Quick prompt suggestions')}>
      {chips.map(chip => (
        <button key={chip.id} type="button" disabled={disabled} onClick={() => onPick(chip.prompt)}>
          {chip.label}
        </button>
      ))}
    </div>
  );
}
