import type { CSSProperties } from 'react';
import { t } from './i18n';
import { reasoningEffortLabel } from './model-reasoning';

type ReasoningSliderProps = {
  levels: string[];
  value: string;
  onChange(value: string): void;
  name?: string;
  disabled?: boolean;
};

export function ReasoningSlider({ levels, value, onChange, name, disabled }: ReasoningSliderProps) {
  const index = Math.max(0, levels.indexOf(value));
  const last = levels.length - 1;
  const progress = last > 0 ? index / last : 0;
  return <div className="reasoning-slider" data-effort={levels[index] ?? ''}
    style={{ '--reasoning-progress': `${progress * 100}%` } as CSSProperties}>
    <span className="reasoning-slider-track" aria-hidden="true">
      <span className="reasoning-slider-fill" />
      <span className="reasoning-slider-ticks">{levels.map((level, i) =>
        <i key={level} data-active={i <= index} data-current={i === index} />)}</span>
    </span>
    <input type="range" name={name} min={0} max={Math.max(1, last)} step={1} value={index}
      aria-label={t('推理强度', 'Reasoning effort')} aria-valuetext={value ? reasoningEffortLabel(value) : t('默认', 'Default')}
      onPointerDown={event => { delete event.currentTarget.dataset.dragging; }}
      onPointerMove={event => {
        if (event.buttons === 1 && !event.currentTarget.hasAttribute('data-dragging')) event.currentTarget.dataset.dragging = '';
      }}
      disabled={disabled || last < 1} onChange={event => onChange(levels[Number(event.currentTarget.value)])} />
  </div>;
}
