import { useEffect, useId, useRef, useState } from 'react';
import { useWorkspacePickerPosition } from './workspace-picker-position';
import { t } from './i18n';
import './workspace-host-picker.css';

export type WorkspaceHost = { id: string; label: string; kind: 'computer' | 'server' | 'api'; online: boolean; routeIds: string[] };
type HostRoute = { id: string; name: string; runtime?: string; online?: boolean; host?: string; workspace?: string };
export function workspaceHosts(routes: readonly HostRoute[]): WorkspaceHost[] {
  const groups = new Map<string, WorkspaceHost>();
  for (const route of routes) {
    const api = route.id.startsWith('api:');
    const machine = route.host?.trim();
    const id = machine ? 'host:' + machine.toLowerCase() : api ? 'api' : 'route:' + route.id;
    const prev = groups.get(id);
    if (prev) {
      prev.routeIds.push(route.id);
      prev.online ||= !!route.online;
      continue;
    }
    const windows = /^[A-Z]:[\\/]/i.test(route.workspace ?? '');
    groups.set(id, {
      id,
      label: machine || (api ? t('模型与助手服务', 'Model and assistant services') : route.name),
      kind: !machine && api ? 'api' : windows ? 'computer' : 'server',
      routeIds: [route.id],
      online: !!route.online,
    });
  }
  return [...groups.values()];
}

export function HostIcon({ kind }: { kind: WorkspaceHost['kind'] }) {
  return (
    <svg
      viewBox="0 0 24 24"
      width="16"
      height="16"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.6"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      {kind === 'computer' ? (
        <>
          <rect x="2.5" y="4" width="19" height="13" rx="2" />
          <path d="M12 17v3m-4 0h8" />
        </>
      ) : kind === 'server' ? (
        <>
          <rect x="3" y="3" width="18" height="7" rx="2" />
          <rect x="3" y="14" width="18" height="7" rx="2" />
          <path d="M6.5 6.5h1m-1 11h1" />
        </>
      ) : (
        <path d="M6.5 18.5a4.5 4.5 0 0 1-.8-8.9 6.5 6.5 0 0 1 12.5-1.5 5.3 5.3 0 0 1-.2 10.4Z" />
      )}
    </svg>
  );
}

export function WorkspaceHostPicker({
  hosts,
  value,
  onChange,
  disabled,
  onAdd,
  onManage,
  label = t('电脑', 'Computer'),
}: {
  hosts: WorkspaceHost[];
  value: string;
  onChange(id: string): void;
  disabled?: boolean;
  onAdd?(): void;
  onManage?(): void;
  label?: string;
}) {
  const [open, setOpen] = useState(false);
  const [query, setQuery] = useState('');
  const search = useRef<HTMLInputElement>(null);
  const root = useRef<HTMLDivElement>(null);
  const trigger = useRef<HTMLButtonElement>(null);
  const popup = useRef<HTMLDivElement>(null);
  useWorkspacePickerPosition(open, trigger, popup, 290, search);
  const list = useId();
  const selected = hosts.find((h) => h.id === value);
  const matching = hosts.filter((host) => host.label.toLocaleLowerCase().includes(query.trim().toLocaleLowerCase()));
  useEffect(() => {
    if (!open) {
      setQuery('');
      return;
    }
    const outside = (e: PointerEvent) => {
      if (!root.current?.contains(e.target as Node)) setOpen(false);
    };
    document.addEventListener('pointerdown', outside);
    return () => document.removeEventListener('pointerdown', outside);
  }, [open]);
  const close = () => {
    setOpen(false);
    trigger.current?.focus();
  };
  return (
    <div
      className="workspace-host-field"
      ref={root}
      onBlur={(e) => {
        if (e.relatedTarget && !e.currentTarget.contains(e.relatedTarget as Node)) setOpen(false);
      }}
    >
      <span className="workspace-field-caption">{label}</span>
      <button
        type="button"
        className="workspace-host-trigger"
        ref={trigger}
        disabled={disabled}
        aria-label={label}
        aria-haspopup="menu"
        aria-expanded={open}
        aria-controls={open ? list : undefined}
        onClick={() => setOpen(!open)}
        onKeyDown={(e) => {
          if (e.key === 'ArrowDown') {
            e.preventDefault();
            setOpen(true);
          }
        }}
      >
        <HostIcon kind={selected?.kind ?? 'server'} />
        <span>{selected?.label || t('选择主机', 'Choose a host')}</span>
        <span className="workspace-picker-chevron" aria-hidden="true" />
      </button>
      {open && (
        <div
          ref={popup}
          popover="manual"
          tabIndex={-1}
          id={list}
          className="workspace-host-menu"
          role="menu"
          aria-label={label}
          onKeyDown={(e) => {
            if (e.key === 'Escape') {
              e.preventDefault();
              e.stopPropagation();
              close();
              return;
            }
            if (
              !['ArrowDown', 'ArrowUp', 'Home', 'End'].includes(e.key) ||
              (e.target === search.current && (e.key === 'Home' || e.key === 'End'))
            )
              return;
            const buttons = Array.from(e.currentTarget.querySelectorAll<HTMLButtonElement>('button:not(:disabled)'));
            if (!buttons.length) return;
            e.preventDefault();
            const i = buttons.indexOf(document.activeElement as HTMLButtonElement);
            buttons[
              e.key === 'Home'
                ? 0
                : e.key === 'End'
                  ? buttons.length - 1
                  : (i + (e.key === 'ArrowDown' ? 1 : -1) + buttons.length) % buttons.length
            ].focus();
          }}
        >
          <input
            className="workspace-host-search"
            ref={search}
            value={query}
            placeholder={t('搜索主机', 'Search hosts')}
            aria-label={t('搜索主机', 'Search hosts')}
            onChange={(e) => setQuery(e.target.value)}
          />
          <div className="workspace-host-options">
            {matching.map((host) => (
              <button
                key={host.id}
                type="button"
                role="menuitemradio"
                aria-checked={value === host.id}
                onClick={() => {
                  close();
                  onChange(host.id);
                }}
              >
                <HostIcon kind={host.kind} />
                <span>{host.label}</span>
                <small>{host.online ? t('在线', 'Online') : t('离线', 'Offline')}</small>
              </button>
            ))}
            {!!hosts.length && !matching.length && <p>{t('没有匹配的主机', 'No matching hosts')}</p>}
            {!hosts.length && <p>{t('项目还没有执行主机', 'No worker hosts in this project')}</p>}
          </div>
          {(onAdd || onManage) && (
            <div className="workspace-host-actions">
              {onAdd && (
                <button
                  type="button"
                  role="menuitem"
                  onClick={() => {
                    close();
                    onAdd();
                  }}
                >
                  <span aria-hidden="true">＋</span>
                  {t('添加主机', 'Add host')}
                </button>
              )}
              {onManage && (
                <button
                  type="button"
                  role="menuitem"
                  onClick={() => {
                    close();
                    onManage();
                  }}
                >
                  <span aria-hidden="true">⚙</span>
                  {t('管理主机', 'Manage hosts')}
                </button>
              )}
            </div>
          )}
        </div>
      )}
    </div>
  );
}
