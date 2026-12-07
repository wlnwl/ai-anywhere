import { useEffect, useId, useLayoutEffect, useRef, useState } from 'react';
import type { BotModelOption } from '../../src/shared/collaboration';
import { t } from './i18n';
import { reasoningEffortLabel } from './model-reasoning';
import { useWorkspacePickerPosition } from './workspace-picker-position';

export type BotRuntime = { id: string; name: string; availability: string; host?: string; runtime?: string; online?: boolean; workspace?: string; botModels?: BotModelOption[] };
type Props = {
  routes: BotRuntime[]; current?: BotRuntime; model: string; effort: string; disabled: boolean;
  choose(route: string, model: string): void; setEffort(value: string): void; refresh(): void;
};

export function BotAgentPicker({ routes, current, model, effort, disabled, choose, setEffort, refresh }: Props) {
  const [open, setOpen] = useState(false);
  const [query, setQuery] = useState('');
  const trigger = useRef<HTMLButtonElement>(null);
  const popup = useRef<HTMLDivElement>(null);
  const search = useRef<HTMLInputElement>(null);
  const id = useId();
  const selection = current?.botModels?.find(item => item.id === model);
  const efforts = selection?.efforts ?? [];
  const effortText = effort ? reasoningEffortLabel(effort) : t('默认', 'Default');
  const term = query.trim().toLocaleLowerCase();
  const title = selection?.label || model || current?.name || t('选择智能体', 'Choose an agent');
  function close() { setOpen(false); trigger.current?.focus(); }
  useWorkspacePickerPosition(open, trigger, popup, 416);
  useLayoutEffect(() => {
    if (open) search.current?.focus({ preventScroll: true });
  }, [open]);
  useEffect(() => {
    if (!open) return;
    function outside(event: PointerEvent) {
      if (!trigger.current?.contains(event.target as Node) && !popup.current?.contains(event.target as Node)) setOpen(false);
    }
    document.addEventListener('pointerdown', outside);
    return () => document.removeEventListener('pointerdown', outside);
  }, [open]);

  const groups = routes.map(route => {
    const matchRoute = route.name.toLocaleLowerCase().includes(term) || (route.runtime ?? '').toLocaleLowerCase().includes(term);
    const choices = (route.botModels ?? []).filter(item => matchRoute || (item.id + ' ' + (item.label ?? '')).toLocaleLowerCase().includes(term));
    return { route, choices, showDefault: matchRoute && (route.id !== current?.id || !!term) };
  }).filter(group => group.choices.length || group.showDefault);
  return <div className="bot-agent-field" onBlur={event => {
    if (event.relatedTarget && !event.currentTarget.contains(event.relatedTarget as Node)) setOpen(false);
  }}>
    <span className="project-bot-field-label">{t('智能体', 'Agent')}</span>
    <button type="button" className="project-bot-agent-trigger" ref={trigger} aria-haspopup="dialog" aria-expanded={open} aria-controls={open ? id : undefined}
      aria-label={t('智能体与模型', 'Agent and model')} disabled={disabled || !routes.length}
      onClick={() => { setQuery(''); setOpen(!open); }} onKeyDown={event => {
        if (event.key === 'ArrowDown') { event.preventDefault(); setQuery(''); setOpen(true); }
      }}>
      <span className="bot-agent-dot" aria-hidden="true" /><span title={title}>{title}</span><i aria-hidden="true" />
    </button>
    {open && <div ref={popup} popover="manual" id={id} className="bot-agent-popup" role="dialog" aria-label={t('选择智能体与模型', 'Choose agent and model')}
      onKeyDown={event => {
        if (event.key === 'Escape') { event.preventDefault(); event.stopPropagation(); close(); return; }
        const target = event.target as HTMLElement;
        if (target !== search.current && target.getAttribute('role') !== 'option') return;
        const options = [...event.currentTarget.querySelectorAll<HTMLButtonElement>('.bot-agent-list [role=option]')];
        if (event.key === 'Enter' && target === search.current && !event.nativeEvent.isComposing) { event.preventDefault(); options[0]?.click(); return; }
        if (!options.length || (event.key !== 'ArrowDown' && event.key !== 'ArrowUp')) return;
        event.preventDefault();
        const index = options.indexOf(target as HTMLButtonElement);
        options[event.key === 'ArrowDown' ? (index + 1) % options.length : index <= 0 ? options.length - 1 : index - 1]?.focus();
      }}>
      {current && <button type="button" className="bot-agent-default" aria-pressed={!model}
        onClick={() => { choose(current.id, ''); setQuery(''); }}><span className="bot-agent-dot" aria-hidden="true" />
        {t('聊天默认', 'Chat default')}<small>{current.name}</small>{!model && <b aria-hidden="true">✓</b>}</button>}
      <div className="bot-agent-search"><span aria-hidden="true">⌕</span><input ref={search} type="search" aria-label={t('搜索智能体与模型', 'Search agents and models')}
        value={query} placeholder={t('搜索智能体与模型…', 'Search agents & models…')} onChange={event => setQuery(event.target.value)} />
        <button type="button" title={t('刷新模型目录', 'Refresh model catalog')} aria-label={t('刷新模型目录', 'Refresh model catalog')} onClick={refresh}>↻</button>
        <button type="button" title={t('收起选择器', 'Close picker')} aria-label={t('收起选择器', 'Close picker')} onClick={close}>×</button></div>
      <div className="bot-agent-list" role="listbox" aria-label={t('可用智能体与模型', 'Available agents and models')}>
        {groups.map(({ route, choices, showDefault }) => <div role="group" aria-label={route.name} key={route.id}>
          <div className="bot-agent-group">{route.name}</div>
          {showDefault && <button type="button" role="option" aria-selected={route.id === current?.id && !model}
            onClick={() => { choose(route.id, ''); setQuery(''); }}>{t('使用节点默认模型', 'Use runtime default')}</button>}
          {choices.map(item => <button type="button" role="option" key={item.id} title={item.id} data-model={item.id} data-route={route.id}
            aria-selected={route.id === current?.id && item.id === model}
            onClick={() => choose(route.id, item.id)}>{item.label || item.id}
            {route.id === current?.id && item.id === model && <b aria-hidden="true">✓</b>}</button>)}
        </div>)}
        {!groups.length && <p role="status">{term ? t('没有匹配的智能体或模型', 'No matching agents or models') : t('此节点使用默认模型', 'This runtime uses its default model')}</p>}
      </div>
      <div className="bot-agent-options">
        <label className="bot-effort"><span>{t('推理强度', 'Reasoning')}</span>
          <input name="reasoningEffort" type="range" min={0} max={efforts.length || 1} step={1}
            aria-label={t('推理强度', 'Reasoning effort')} aria-valuetext={effortText}
            value={Math.max(0, efforts.indexOf(effort) + 1)} disabled={!efforts.length}
            onChange={event => setEffort(efforts[Number(event.target.value) - 1] ?? '')} />
          <output>{effortText}</output></label>
        {effort && !efforts.includes(effort) && <button type="button" onClick={() => setEffort('')}>
          {t('原推理档位当前不可选，恢复默认', 'Saved effort unavailable. Use default')}</button>}
        <div className="bot-agent-permission"><span>{t('权限', 'Permissions')}</span><strong>
          {current?.id.startsWith('api:') ? t('调用所选通道', 'Selected channel only') : t('聊天室 · 隔离工作目录', 'Chat · Isolated workspace')}
        </strong></div>
      </div>
    </div>}
  </div>;
}
