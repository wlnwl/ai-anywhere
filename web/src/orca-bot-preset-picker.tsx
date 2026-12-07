import { useState } from 'react';
import { t } from './i18n';
import { orcaBotPresets, orcaBotPresetGroups } from './orca-bot-presets';
import type { BotTemplate } from './project-bot-template';

export function OrcaBotPresetPicker({ choose, back }: { choose(preset: BotTemplate): void; back(): void }) {
  const [query, setQuery] = useState('');
  const [category, setCategory] = useState('');
  const term = query.trim().toLowerCase().replace(/-/g, ' ');
  const groups = orcaBotPresetGroups.filter(group => !category || group.id === category).map(group => ({
    ...group,
    presets: orcaBotPresets.filter(preset => preset.group === group.id &&
      [preset.name, preset.description, preset.id.replace(/-/g, ' '), group.label].some(text => text.toLowerCase().includes(term))),
  })).filter(group => group.presets.length > 0);

  return <div className="project-bot-preset-picker">
    <div className="project-bot-preset-filters"><input className="project-bot-preset-search" type="search" autoFocus value={query}
      aria-label={t('搜索 Orca 预设', 'Search Orca presets')} placeholder={t('搜索名称或用途', 'Search by name or purpose')}
      onChange={event => setQuery(event.target.value)} />
      <select aria-label={t('预设分类', 'Preset category')} value={category} onChange={event => setCategory(event.target.value)}>
        <option value="">{t('全部分类', 'All categories')}</option>
        {orcaBotPresetGroups.map(group => <option key={group.id} value={group.id}>{group.label}</option>)}
      </select>
    </div>
    <div className="project-bot-preset-list">
      {groups.length === 0 && <p role="status">{t('没有找到匹配的预设。', 'No matching presets.')}</p>}
      {groups.map(group => <section key={group.id} aria-label={group.label}>
        <h3>{group.label}</h3>
        {group.presets.map(preset =>
          <button type="button" key={preset.id} data-orca-preset={preset.id} onClick={() => choose(preset)}>
            <strong>{preset.name}</strong><span>{preset.description}</span>
          </button>)}
      </section>)}
    </div>
    <footer><button type="button" className="project-bot-preset-back" onClick={back}>{t('返回编辑', 'Back to editor')}</button></footer>
  </div>;
}
