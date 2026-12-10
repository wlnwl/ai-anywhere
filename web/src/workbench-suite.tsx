import { useCallback, useEffect, useId, useRef, useState, useSyncExternalStore, type ChangeEvent, type FormEvent } from 'react';
import type { ContextUsage } from '../../src/shared/context-compaction';
import type { TurnProgress } from '../../src/shared/turn-progress';
import type { CollabProject } from '../../src/shared/collaboration';
import { isAutoRoomResponder } from '../../src/shared/agent-mentions';
import { AccountQuota, type QuotaState, type RateLimits } from './account-quota';
import {
  getDensity,
  getImportedTheme,
  getPalette,
  GITHUB_THEME_PALETTES,
  removeImportedTheme,
  setDensity,
  setImportedTheme,
  setPalette,
  subscribeAppearance,
  THEME_PALETTES,
  type ThemePalette,
} from './appearance';
import type { ExecutionState } from './app-types';
import type { CodexItemsView } from './history-utils';
import { t } from './i18n';
import { contextRingTone, contextUsagePresentation } from './presence-indicator';
import { MAX_THEME_IMPORT_LENGTH, parseThemeImport } from './theme-import';

function formatCompactTokens(value: number) {
  if (value >= 1_000_000) return `${(value / 1_000_000).toFixed(value % 1_000_000 === 0 ? 0 : 1)}M`;
  if (value >= 1_000) return `${Math.round(value / 1_000)}K`;
  return String(value);
}

function ThemePaletteChip({ id, label, swatch, active }: { id: ThemePalette; label: string; swatch: string; active: boolean }) {
  return (
    <button
      type="button"
      className={`suite-palette-chip${active ? ' active' : ''}`}
      aria-pressed={active}
      onClick={() => setPalette(id)}
    >
      <i className="suite-palette-swatch" style={{ background: swatch }} aria-hidden="true" />
      <span>{label}</span>
    </button>
  );
}

export function ThemePaletteControls({ compactLabel = false }: { compactLabel?: boolean }) {
  const palette = useSyncExternalStore(subscribeAppearance, getPalette, getPalette);
  const density = useSyncExternalStore(subscribeAppearance, getDensity, getDensity);
  const importedTheme = useSyncExternalStore(subscribeAppearance, getImportedTheme, getImportedTheme);
  const [themeInput, setThemeInput] = useState('');
  const [importError, setImportError] = useState('');
  const inputId = useId();
  const fileRef = useRef<HTMLInputElement>(null);
  const importSummaryRef = useRef<HTMLElement>(null);
  const compact = density === 'compact';
  const activeGitHubTheme = GITHUB_THEME_PALETTES.find(item => item.id === palette);

  function submitTheme(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const theme = parseThemeImport(themeInput);
    if (!theme) {
      setImportError(t('无法识别主题，请检查主题代码或 JSON 文件。', 'Could not read this theme. Check the theme code or JSON file.'));
      return;
    }
    setImportedTheme(theme);
    setThemeInput('');
    setImportError('');
  }

  async function readThemeFile(event: ChangeEvent<HTMLInputElement>) {
    const file = event.currentTarget.files?.[0];
    event.currentTarget.value = '';
    if (!file) return;
    if (file.size > MAX_THEME_IMPORT_LENGTH) {
      const maxKiB = MAX_THEME_IMPORT_LENGTH / 1024;
      setImportError(t(`主题文件不能超过 ${maxKiB} KB。`, `Theme files must be ${maxKiB} KB or smaller.`));
      return;
    }
    try {
      setThemeInput(await file.text());
      setImportError('');
    } catch {
      setImportError(t('无法读取所选文件。', 'Could not read the selected file.'));
    }
  }

  return (
    <div className="suite-section suite-theme-controls">
      <div className="suite-section-head">
        <strong>{t('光学主题与排版', 'Optical theme & layout')}</strong>
        <button
          type="button"
          className={`suite-density-toggle${compact ? ' active' : ''}`}
          aria-pressed={compact}
          onClick={() => setDensity(compact ? 'comfortable' : 'compact')}
        >
          {compactLabel ? (compact ? t('紧凑 ✓', 'Compact ✓') : t('紧凑', 'Compact')) : (compact ? t('紧凑排版：开', 'Compact: On') : t('紧凑排版：关', 'Compact: Off'))}
        </button>
      </div>
      <div className="suite-palette-grid" role="group" aria-label={t('选择光学主题', 'Choose optical theme')}>
        {THEME_PALETTES.map(item => (
          <ThemePaletteChip key={item.id} id={item.id} label={t(item.labelZh, item.labelEn)} swatch={item.swatch} active={palette === item.id} />
        ))}
      </div>
      <details className="suite-theme-details">
        <summary>
          <span>{t('GitHub 主题', 'GitHub themes')}</span>
          {activeGitHubTheme && <small>{t(`当前：${activeGitHubTheme.labelZh}`, `Current: ${activeGitHubTheme.labelEn}`)}</small>}
        </summary>
        <div className="suite-github-themes">
          <div className="suite-palette-grid" role="group" aria-label={t('选择 GitHub 主题', 'Choose a GitHub theme')}>
            {GITHUB_THEME_PALETTES.map(item => {
              const label = t(item.labelZh, item.labelEn);
              return (
                <div key={item.id}>
                  <ThemePaletteChip id={item.id} label={label} swatch={item.swatch} active={palette === item.id} />
                  <a href={item.source} target="_blank" rel="noopener noreferrer" aria-label={t(`查看 ${label} 的 GitHub 来源`, `View ${label} source on GitHub`)}>
                    {t('来源', 'Source')} <span aria-hidden="true">↗</span>
                  </a>
                </div>
              );
            })}
          </div>
          <a href="/licenses/github-themes.txt" target="_blank" rel="noopener">{t('主题授权', 'Theme licenses')}</a>
        </div>
      </details>
      <details className="suite-theme-details">
        <summary ref={importSummaryRef}>
          <span>{t('导入主题', 'Import theme')}</span>
          {palette === 'imported' && importedTheme && <small>{t(`当前：${importedTheme.name}`, `Current: ${importedTheme.name}`)}</small>}
        </summary>
        <div className="suite-theme-import">
          {importedTheme && (
            <div className="suite-imported-theme">
              <ThemePaletteChip id="imported" label={importedTheme.name} active={palette === 'imported'}
                swatch={`linear-gradient(140deg, ${importedTheme.colors.background} 30%, ${importedTheme.colors.accent})`} />
              <button type="button" className="suite-mini-btn" onClick={() => {
                removeImportedTheme();
                importSummaryRef.current?.focus();
              }}>{t('移除', 'Remove')}</button>
            </div>
          )}
          <form className="suite-theme-form" onSubmit={submitTheme}>
            <label htmlFor={inputId}>{t('粘贴主题代码或 JSON', 'Paste a theme code or JSON')}</label>
            <textarea
              id={inputId}
              value={themeInput}
              onChange={event => { setThemeInput(event.currentTarget.value); setImportError(''); }}
              placeholder="codex-theme-v1:…"
              autoComplete="off"
              spellCheck={false}
              rows={2}
              aria-invalid={!!importError}
              aria-describedby={importError ? `${inputId}-error` : undefined}
            />
            {importError && <p id={`${inputId}-error`} role="alert">{importError}</p>}
            <div className="suite-inline-actions">
              <input ref={fileRef} type="file" accept=".json,.txt,application/json,text/plain" hidden onChange={readThemeFile} />
              <button type="button" className="suite-mini-btn" onClick={() => fileRef.current?.click()}>{t('选择文件', 'Choose file')}</button>
              <button type="submit" className="suite-mini-btn" disabled={!themeInput.trim()}>{t('应用主题', 'Apply theme')}</button>
            </div>
          </form>
        </div>
      </details>
    </div>
  );
}

type TelemetryControlProps = {
  online: boolean;
  executionState: ExecutionState;
  contextUsage: ContextUsage | null;
  progress: TurnProgress;
  modelLabel?: string;
  effortLabel?: string;
  permissionLabel?: string;
  codexReplies?: { view: CodexItemsView; change: (view: CodexItemsView) => void };
  canLoadQuota?: boolean;
  quotaProvider?: 'codex' | 'antigravity';
  loadQuota?: (signal: AbortSignal) => Promise<RateLimits>;
  onOpenWorkspace?: () => void;
  onOpenAccounts?: () => void;
};

export function ContextTelemetryControl({
  online,
  executionState,
  contextUsage,
  progress,
  modelLabel,
  effortLabel,
  permissionLabel,
  codexReplies,
  canLoadQuota,
  quotaProvider = 'codex',
  loadQuota,
  onOpenWorkspace,
  onOpenAccounts,
}: TelemetryControlProps) {
  const [open, setOpen] = useState(false);
  const [quota, setQuota] = useState<QuotaState>({ status: 'unavailable' });
  const rootRef = useRef<HTMLDivElement>(null);
  const quotaAbortRef = useRef<AbortController | null>(null);
  const { percent, detail } = contextUsagePresentation(contextUsage);
  const fillPercent = percent ?? 0;
  const tone = percent === null ? null : contextRingTone(percent);
  const windowLabel = contextUsage?.contextWindow ? formatCompactTokens(contextUsage.contextWindow) : '';
  const usedLabel = contextUsage?.tokens !== undefined ? formatCompactTokens(contextUsage.tokens) : '';
  const agyQuota = quotaProvider === 'antigravity';
  const quotaTitle = agyQuota ? t('agy 剩余额度', 'agy remaining quota') : t('账号配额', 'Quota limits');

  const refreshQuota = useCallback(async () => {
    if (!online || !canLoadQuota || !loadQuota) return;
    quotaAbortRef.current?.abort();
    const controller = new AbortController();
    quotaAbortRef.current = controller;
    setQuota({ status: 'loading' });
    try {
      const limits = await loadQuota(controller.signal);
      if (!controller.signal.aborted) setQuota({ status: 'ready', limits });
    } catch {
      if (!controller.signal.aborted) setQuota({ status: 'unavailable' });
    }
  }, [canLoadQuota, loadQuota, online]);

  useEffect(() => {
    if (!open) {
      quotaAbortRef.current?.abort();
      quotaAbortRef.current = null;
      return;
    }
    if (online && canLoadQuota && loadQuota) void refreshQuota();
    const closeOutside = (event: PointerEvent) => {
      if (rootRef.current && !rootRef.current.contains(event.target as Node)) setOpen(false);
    };
    const onKey = (event: KeyboardEvent) => {
      if (event.key === 'Escape') setOpen(false);
    };
    document.addEventListener('pointerdown', closeOutside);
    document.addEventListener('keydown', onKey);
    return () => {
      quotaAbortRef.current?.abort();
      document.removeEventListener('pointerdown', closeOutside);
      document.removeEventListener('keydown', onKey);
    };
  }, [canLoadQuota, loadQuota, online, open, refreshQuota]);

  return (
    <div ref={rootRef} className={`suite-control${open ? ' open' : ''}`}>
      <button
        type="button"
        className={`account-trigger suite-vial-trigger${executionState === 'running' ? ' running' : ''}`}
        aria-expanded={open}
        aria-haspopup="dialog"
        aria-label={agyQuota ? quotaTitle : detail ? t(`上下文与用量面板：${detail}`, `Context & usage panel: ${detail}`) : t('上下文、额度与主题面板', 'Context, quota & themes')}
        title={agyQuota ? quotaTitle : detail || t('上下文、额度与外观', 'Context, quota & themes')}
        onClick={() => setOpen(v => !v)}
      >
        <span className="suite-vial" aria-hidden="true">
          <i style={{ height: `${Math.max(percent === null ? 16 : 8, fillPercent)}%`, background: tone?.color || 'var(--appearance-accent, #0a84ff)' }} />
        </span>
        <span className="suite-vial-text">
          {agyQuota ? t('额度', 'Quota') : percent !== null ? `${percent}%` : usedLabel || t('面板', 'Suite')}
        </span>
      </button>

      {open && (
        <section className="suite-popover" role="dialog" aria-label={t('工作台遥测与外观面板', 'Telemetry & appearance')}>
          <header className="suite-popover-head">
            <div>
              <strong>{t('上下文与额度总览', 'Context & Usage')}</strong>
              <small>{[modelLabel, effortLabel, permissionLabel].filter(Boolean).join(' · ') || t('当前会话', 'Current session')}</small>
            </div>
            <button type="button" className="suite-close" aria-label={t('关闭面板', 'Close panel')} onClick={() => setOpen(false)}>×</button>
          </header>

          <div className="suite-section">
            <div className="suite-metric-row">
              <span>{t('上下文水瓶', 'Context window')}</span>
              <strong>
                {percent !== null ? `${percent}%` : usedLabel || t('暂无数据', 'No telemetry yet')}
                {usedLabel && windowLabel ? ` (${usedLabel} / ${windowLabel})` : ''}
              </strong>
            </div>
            <div className="suite-meter" aria-hidden="true">
              <i style={{ width: `${fillPercent}%`, background: tone?.color || 'var(--appearance-accent, #0a84ff)' }} />
            </div>
            {(progress.plan || progress.files) && (
              <div className="suite-stage-strip">
                {progress.plan && (
                  <span>{t(`执行步骤 ${progress.plan.current}/${progress.plan.total}`, `Step ${progress.plan.current}/${progress.plan.total}`)}</span>
                )}
                {progress.files && (
                  <span>
                    {t(`${progress.files.changed} 文件`, `${progress.files.changed} files`)}
                    {' '}
                    <b className="additions">+{progress.files.additions}</b>
                    {' '}
                    <b className="deletions">-{progress.files.deletions}</b>
                  </span>
                )}
              </div>
            )}
          </div>

          {(agyQuota || (canLoadQuota && online)) && (
            <div className="suite-section suite-quota-wrap">
              <div className="suite-section-head">
                <strong>{quotaTitle}</strong>
                <div className="suite-inline-actions">
                  <button type="button" className="suite-mini-btn" disabled={!online || !canLoadQuota || quota.status === 'loading'} onClick={() => void refreshQuota()}>{t('刷新', 'Refresh')}</button>
                  {onOpenAccounts && (
                    <button type="button" className="suite-mini-btn" onClick={() => { setOpen(false); onOpenAccounts(); }}>{t('账号', 'Accounts')}</button>
                  )}
                </div>
              </div>
              {!online ? <p role="status">{t('设备离线，连接后可读取额度。', 'Device offline. Reconnect to check quota.')}</p>
                : !canLoadQuota ? <p role="status">{t('此连接器尚未提供额度查询。', 'This connector does not support quota queries.')}</p>
                : <AccountQuota state={quota} provider={quotaProvider} />}
            </div>
          )}

          {codexReplies && (
            <div className="suite-section-head">
              <strong>{t('Codex 回复显示', 'Codex reply display')}</strong>
              <div className="suite-inline-actions" role="group" aria-label={t('Codex 回复显示', 'Codex reply display')}>
                {(['summary', 'full'] as const).map(view => (
                  <button key={view} type="button" className="suite-mini-btn"
                    title={view === 'summary' ? t('仅显示最终回复', 'Show final replies') : t('显示进度、公开摘要和最终回复', 'Show progress updates, public summaries and final replies')}
                    aria-pressed={codexReplies.view === view} onClick={() => codexReplies.change(view)}>
                    {view === 'summary' ? t('简洁 · Summary', 'Summary') : t('完整 · Full', 'Full')}
                  </button>
                ))}
              </div>
            </div>
          )}
          <ThemePaletteControls />

          {onOpenWorkspace && (
            <footer className="suite-footer">
              <button type="button" className="suite-action-link" onClick={() => { setOpen(false); onOpenWorkspace(); }}>
                {t('进入协作工作台 ↗', 'Open team workspace ↗')}
              </button>
            </footer>
          )}
        </section>
      )}
    </div>
  );
}

type WorkspaceSuiteProps = {
  project?: CollabProject | null;
  agents?: readonly { id: string; name: string; runtime?: string; online?: boolean }[];
  onSwitchTab?: (tab: 'room' | 'tasks' | 'settings') => void;
  onInsertPrompt?: (text: string) => void;
};

export function WorkspaceSuiteControl({ project, agents = [], onSwitchTab }: WorkspaceSuiteProps) {
  const [open, setOpen] = useState(false);
  const rootRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!open) return;
    const closeOutside = (event: PointerEvent) => {
      if (rootRef.current && !rootRef.current.contains(event.target as Node)) setOpen(false);
    };
    const onKey = (event: KeyboardEvent) => {
      if (event.key === 'Escape') setOpen(false);
    };
    document.addEventListener('pointerdown', closeOutside);
    document.addEventListener('keydown', onKey);
    return () => {
      document.removeEventListener('pointerdown', closeOutside);
      document.removeEventListener('keydown', onKey);
    };
  }, [open]);

  const tasks = project?.tasks ?? [];
  const counts = {
    completed: tasks.filter(item => item.status === 'completed').length,
    running: tasks.filter(item => item.status === 'running').length,
    queued: tasks.filter(item => item.status === 'queued').length,
    failed: tasks.filter(item => item.status === 'failed').length,
  };
  const directResponders = agents.filter(isAutoRoomResponder).length;
  const onlineWorkers = agents.filter(item => !item.id.startsWith('api:') && item.online).length;
  const apiChannels = agents.filter(item => item.id.startsWith('api:') && !isAutoRoomResponder(item)).length;

  return (
    <div ref={rootRef} className={`suite-control${open ? ' open' : ''}`}>
      <button
        type="button"
        className="account-trigger suite-workspace-trigger"
        aria-expanded={open}
        aria-haspopup="dialog"
        aria-label={t('工作台概览与主题', 'Workspace suite & themes')}
        onClick={() => setOpen(v => !v)}
      >
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.7" aria-hidden="true">
          <rect x="3" y="3" width="8" height="8" rx="2" /><rect x="13" y="3" width="8" height="5" rx="1.5" />
          <rect x="13" y="10" width="8" height="11" rx="2" /><rect x="3" y="13" width="8" height="8" rx="2" />
        </svg>
        <span>{t('工作台套件', 'Suite')}</span>
      </button>

      {open && (
        <section className="suite-popover" role="dialog" aria-label={t('协作工作台概览与外观', 'Workspace overview & themes')}>
          <header className="suite-popover-head">
            <div>
              <strong>{project?.name || t('协作工作台', 'Team workspace')}</strong>
              <small>{t(`${agents.length} 位已启用成员 · ${directResponders} 位直答助手`, `${agents.length} enabled · ${directResponders} direct`)}</small>
            </div>
            <button type="button" className="suite-close" aria-label={t('关闭面板', 'Close panel')} onClick={() => setOpen(false)}>×</button>
          </header>

          {project && (
            <div className="suite-section">
              <div className="suite-stat-grid">
                <div><span>{t('直答助手', 'Direct')}</span><strong>{directResponders}</strong></div>
                <div><span>{t('在线设备', 'Workers')}</span><strong>{onlineWorkers}</strong></div>
                <div><span>{t('模型 API', 'APIs')}</span><strong>{apiChannels}</strong></div>
                <div><span>{t('运行中', 'Running')}</span><strong>{counts.running}</strong></div>
                <div><span>{t('已完成', 'Done')}</span><strong>{counts.completed}</strong></div>
                <div><span>{t('失败/队列', 'Fail/Queue')}</span><strong>{counts.failed + counts.queued}</strong></div>
              </div>
              {onSwitchTab && (
                <div className="suite-tab-shortcuts">
                  <button type="button" className="suite-mini-btn" onClick={() => { setOpen(false); onSwitchTab('room'); }}>{t('聊天室', 'Room')}</button>
                  <button type="button" className="suite-mini-btn" onClick={() => { setOpen(false); onSwitchTab('tasks'); }}>{t('任务进度', 'Tasks')}</button>
                  <button type="button" className="suite-mini-btn" onClick={() => { setOpen(false); onSwitchTab('settings'); }}>{t('项目设置', 'Settings')}</button>
                </div>
              )}
            </div>
          )}

          <ThemePaletteControls />
        </section>
      )}
    </div>
  );
}
