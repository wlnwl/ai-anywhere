import { useEffect, useRef, useState, type CSSProperties, type DragEvent, type ReactNode } from 'react';
import { t } from './i18n';
import {
  buildSplitNode, moveGroupLeafBeside, removeGroupLayoutLeaf, replaceLeaf, updateSplitRatio,
  type TabGroupLayoutNode,
} from './orca-vendor/tab-group-layout-tree';
import { getDraggedSplitRatio, MAX_SPLIT_RATIO, MIN_SPLIT_RATIO } from './orca-vendor/pane-split-drag-ratio';
import './orca-workspace-dock.css';

type Pane = 'runs' | 'room' | 'inspect';
type Side = 'left' | 'right' | 'up' | 'down';
type Rect = { x: number; y: number; width: number; height: number };
type Divider = { rect: Rect; path: string[]; horizontal: boolean; ratio: number };
type Layout = { tree: TabGroupLayoutNode; active: Pane };
type DockProps = { projectId: string; primary: 'runs' | 'room'; focusRequest?: number; run: ReactNode; room: ReactNode; inspect?: ReactNode };
const paneKind = 'application/x-ai-anywhere-workspace-pane';

function leaf(groupId: string): TabGroupLayoutNode {
  return { type: 'leaf', groupId };
}

function panesIn(node: TabGroupLayoutNode): string[] {
  return node.type === 'leaf' ? [node.groupId] : [...panesIn(node.first), ...panesIn(node.second)];
}

function readLayout(key: string, primary: Pane, available: readonly Pane[]): Layout {
  const used = new Set<Pane>();
  function parse(value: unknown): TabGroupLayoutNode | undefined {
    if (!value || typeof value !== 'object') return;
    const node = value as Record<string, unknown>;
    if (node.type === 'leaf') {
      const id = available.find(pane => pane === node.groupId);
      if (!id || used.has(id)) return;
      used.add(id);
      return leaf(id);
    }
    if (node.type !== 'split' || (node.direction !== 'horizontal' && node.direction !== 'vertical') ||
        typeof node.ratio !== 'number' || node.ratio < MIN_SPLIT_RATIO || node.ratio > MAX_SPLIT_RATIO) return;
    const first = parse(node.first);
    const second = parse(node.second);
    return first && second ? { type: 'split', direction: node.direction, ratio: node.ratio, first, second } : undefined;
  }
  try {
    const stored = JSON.parse(localStorage.getItem(key) ?? 'null');
    const saved = parse(stored?.tree);
    if (saved) {
      const active = available.find(pane => pane === stored.active && used.has(pane));
      return { tree: saved, active: active ?? available.find(pane => used.has(pane)) ?? primary };
    }
  } catch { /* The project can still be opened when layout storage is unavailable. */ }
  return {
    tree: updateSplitRatio(buildSplitNode(primary, primary === 'runs' ? 'room' : 'runs', 'horizontal', 'second'), [], .62),
    active: primary,
  };
}

function measureTree(tree: TabGroupLayoutNode) {
  const panels: Record<string, Rect> = {};
  const dividers: Divider[] = [];
  function visit(node: TabGroupLayoutNode, rect: Rect, path: string[]) {
    if (node.type === 'leaf') {
      panels[node.groupId] = rect;
      return;
    }
    const horizontal = node.direction === 'horizontal';
    const ratio = node.ratio ?? .5;
    dividers.push({ rect, path, horizontal, ratio });
    const width = horizontal ? rect.width * ratio : rect.width;
    const height = horizontal ? rect.height : rect.height * ratio;
    visit(node.first, { ...rect, width, height }, [...path, 'first']);
    visit(node.second, horizontal
      ? { ...rect, x: rect.x + width, width: rect.width - width }
      : { ...rect, y: rect.y + height, height: rect.height - height }, [...path, 'second']);
  }
  visit(tree, { x: 0, y: 0, width: 100, height: 100 }, []);
  return { panels, dividers };
}

function rectStyle(rect: Rect): CSSProperties {
  return { left: `${rect.x}%`, top: `${rect.y}%`, width: `${rect.width}%`, height: `${rect.height}%` };
}

function closestSide(event: DragEvent<HTMLElement>): Side {
  const bounds = event.currentTarget.getBoundingClientRect();
  const x = (event.clientX - bounds.left) / bounds.width;
  const y = (event.clientY - bounds.top) / bounds.height;
  const choices: [Side, number][] = [['left', x], ['right', 1 - x], ['up', y], ['down', 1 - y]];
  return choices.reduce((closest, next) => next[1] < closest[1] ? next : closest)[0];
}

export function OrcaWorkspaceDock(props: DockProps) {
  return <ProjectDock key={props.projectId} {...props} />;
}

function ProjectDock({ projectId, primary, focusRequest = 0, run, room, inspect }: DockProps) {
  const items: { id: Pane; title: string; content: ReactNode }[] = [
    { id: 'runs', title: t('作业', 'Runs'), content: run },
    { id: 'room', title: t('协作聊天', 'Team chat'), content: room },
  ];
  if (inspect !== undefined) items.push({ id: 'inspect', title: t('工作树', 'Worktrees'), content: inspect });
  const key = `bridge.orcaWorkspaceLayout.v1.${projectId}`;
  const [initial] = useState(() => readLayout(key, primary, items.map(item => item.id)));
  const [tree, setTree] = useState(initial.tree);
  const [active, setActive] = useState(initial.active);
  const lastFocusRequest = useRef({ primary, focusRequest });
  const viewport = useRef<HTMLDivElement>(null);
  const drag = useRef<{ path: string; pointer: number; startRatio: number; startPos: number; startContainerPos: number; startAvailablePx: number } | undefined>(undefined);
  const groups = panesIn(tree);
  const focused = groups.includes(active) ? active : items.find(item => groups.includes(item.id))?.id ?? primary;
  const next = items.find(item => !groups.includes(item.id));
  const geometry = measureTree(tree);

  useEffect(() => {
    if (lastFocusRequest.current.primary === primary && lastFocusRequest.current.focusRequest === focusRequest) return;
    lastFocusRequest.current = { primary, focusRequest };
    setActive(primary);
    setTree(previous => panesIn(previous).includes(primary) ? previous : replaceLeaf(previous, panesIn(previous)[0], leaf(primary)));
  }, [primary, focusRequest]);

  useEffect(() => {
    const timer = window.setTimeout(() => {
      try { localStorage.setItem(key, JSON.stringify({ tree, active: focused })); } catch { /* Layout remains usable in memory. */ }
    }, 160);
    return () => window.clearTimeout(timer);
  }, [focused, key, tree]);

  function focus(id: Pane) {
    if (!groups.includes(id)) setTree(previous => replaceLeaf(previous, focused, leaf(id)));
    setActive(id);
  }

  function split(direction: 'horizontal' | 'vertical') {
    if (!next) return;
    setTree(previous => replaceLeaf(previous, focused, buildSplitNode(focused, next.id, direction, 'second')));
    setActive(next.id);
  }

  function drop(event: DragEvent<HTMLElement>, beside: Pane) {
    if (!event.dataTransfer.types.includes(paneKind)) return;
    event.preventDefault();
    const source = items.find(item => item.id === event.dataTransfer.getData(paneKind));
    if (!source || source.id === beside) return;
    const side = closestSide(event);
    setTree(previous => {
      if (panesIn(previous).includes(source.id)) return moveGroupLeafBeside(previous, source.id, beside, side);
      return replaceLeaf(previous, beside, buildSplitNode(beside, source.id,
        side === 'left' || side === 'right' ? 'horizontal' : 'vertical',
        side === 'left' || side === 'up' ? 'first' : 'second'));
    });
    setActive(source.id);
  }

  function axis(divider: Divider) {
    const bounds = viewport.current!.getBoundingClientRect();
    const { x, y, width, height } = divider.rect;
    return divider.horizontal ? { offset: bounds.left + bounds.width * x / 100, length: bounds.width * width / 100 }
      : { offset: bounds.top + bounds.height * y / 100, length: bounds.height * height / 100 };
  }

  return <section className="orca-dock" aria-label={t('Orca 工作区', 'Orca workspace')}>
    <div className="orca-dock-tabs">
      <div className="orca-dock-panes" role="group" aria-label={t('工作区面板', 'Workspace panes')}>
        {items.map(({ id, title }) => <button key={id} type="button" draggable aria-pressed={focused === id}
          aria-controls={`orca-pane-${projectId}-${id}`} onClick={() => focus(id)}
          onDragStart={event => { event.dataTransfer.setData(paneKind, id); event.dataTransfer.effectAllowed = 'move'; }}>
          {title}
        </button>)}
      </div>
      <div className="orca-dock-tools">
        <button type="button" disabled={!next} onClick={() => split('horizontal')}
          aria-label={t('向右分屏', 'Split right')} title={next ? t(`右侧打开${next.title}`, `Open ${next.title} to the right`) : t('向右分屏', 'Split right')}>
          <svg viewBox="0 0 16 16" aria-hidden="true"><rect x="2" y="3" width="12" height="10" rx="1" /><path d="M8 3v10" /></svg>
        </button>
        <button type="button" disabled={!next} onClick={() => split('vertical')}
          aria-label={t('向下分屏', 'Split down')} title={next ? t(`下方打开${next.title}`, `Open ${next.title} below`) : t('向下分屏', 'Split down')}>
          <svg viewBox="0 0 16 16" aria-hidden="true"><rect x="2" y="3" width="12" height="10" rx="1" /><path d="M2 8h12" /></svg>
        </button>
        <button type="button" disabled={groups.length < 2} onClick={() => setTree(leaf(focused))}
          aria-label={t('只显示当前面板', 'Show only this pane')} title={t('只显示当前面板', 'Show only this pane')}>
          <svg viewBox="0 0 16 16" aria-hidden="true"><rect x="2" y="3" width="12" height="10" rx="1" /></svg>
        </button>
      </div>
    </div>
    <div ref={viewport} className="orca-dock-viewport">
      {items.map(({ id, title, content }) => <section key={id} id={`orca-pane-${projectId}-${id}`} className="orca-dock-pane"
        data-focused={focused === id} hidden={!geometry.panels[id]} style={geometry.panels[id] && rectStyle(geometry.panels[id])}
        aria-label={title} onFocusCapture={() => setActive(id)} onPointerDown={() => setActive(id)}
        onDragOver={event => { if (event.dataTransfer.types.includes(paneKind)) event.preventDefault(); }}
        onDrop={event => drop(event, id)}>
        <header className="orca-dock-pane-title"><span>{title}</span>
          {groups.length > 1 && <button type="button" aria-label={t(`关闭${title}面板`, `Close ${title} pane`)}
            onClick={() => setTree(previous => removeGroupLayoutLeaf(previous, id) ?? previous)}>×</button>}
        </header>
        <div className="orca-dock-pane-content">{content}</div>
      </section>)}
      {geometry.dividers.map(divider => {
        const path = divider.path.join('/') || '/';
        const { horizontal, rect, ratio } = divider;
        const style = horizontal
          ? { left: `${rect.x + rect.width * ratio}%`, top: `${rect.y}%`, height: `${rect.height}%` }
          : { left: `${rect.x}%`, top: `${rect.y + rect.height * ratio}%`, width: `${rect.width}%` };
        return <div className="orca-dock-divider" key={path} style={style} tabIndex={0} role="separator"
          aria-label={t('调整分栏大小', 'Resize split')} aria-orientation={horizontal ? 'vertical' : 'horizontal'}
          aria-valuenow={Math.round(ratio * 100)} aria-valuemin={15} aria-valuemax={85}
          onPointerDown={event => {
            if (event.button !== 0) return;
            const { offset, length } = axis(divider);
            event.currentTarget.setPointerCapture(event.pointerId);
            drag.current = { path, pointer: event.pointerId, startRatio: ratio, startPos: horizontal ? event.clientX : event.clientY,
              startContainerPos: offset, startAvailablePx: length };
          }}
          onPointerMove={event => {
            const current = drag.current;
            if (current?.path !== path || current.pointer !== event.pointerId) return;
            const { offset, length } = axis(divider);
            const value = getDraggedSplitRatio({ ...current, pos: horizontal ? event.clientX : event.clientY, containerPos: offset, availablePx: length });
            if (value !== null) setTree(previous => updateSplitRatio(previous, divider.path, value));
          }}
          onLostPointerCapture={() => { drag.current = undefined; }}
          onKeyDown={event => {
            const direction = event.key === (horizontal ? 'ArrowRight' : 'ArrowDown') ? 1
              : event.key === (horizontal ? 'ArrowLeft' : 'ArrowUp') ? -1 : 0;
            if (!direction) return;
            event.preventDefault();
            setTree(previous => updateSplitRatio(previous, divider.path, Math.min(MAX_SPLIT_RATIO, Math.max(MIN_SPLIT_RATIO, ratio + direction * .04))));
          }} />;
      })}
    </div>
  </section>;
}
