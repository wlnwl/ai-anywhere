import { useEffect, useRef, useState, useSyncExternalStore, type CSSProperties, type DragEvent, type ReactNode } from 'react';
import { t } from './i18n';
import {
  buildSplitNode, moveGroupLeafBeside, removeGroupLayoutLeaf, replaceLeaf, updateSplitRatio,
  type TabGroupLayoutNode,
} from './orca-vendor/tab-group-layout-tree';
import { getDraggedSplitRatio, MAX_SPLIT_RATIO, MIN_SPLIT_RATIO } from './orca-vendor/pane-split-drag-ratio';
import './orca-workspace-dock.css';

const paneIds = ['room', 'runs', 'inspect', 'native'] as const;
type Pane = typeof paneIds[number];
type Side = 'left' | 'right' | 'up' | 'down';
type Rect = { x: number; y: number; width: number; height: number };
type Divider = { rect: Rect; path: string[]; horizontal: boolean; ratio: number };
type Layout = { tree: TabGroupLayoutNode; active: Pane };
type DockProps = {
  projectId: string;
  primary: Pane;
  simple?: boolean;
  focusRequest?: number;
  openNative?: boolean;
  closeNativeRequest?: number;
  run: ReactNode;
  room: ReactNode;
  inspect?: ReactNode;
  native?: ReactNode;
  mobileNative?: boolean;
  nativeTitle?: string;
};
const paneKind = 'application/x-ai-anywhere-workspace-pane';
const narrowQuery = '(width < 760px)';

const paneGlyph: Record<Pane, string> = {
  room: 'M2.5 3.5h11v7.8H6.3l-3.8 2.2z',
  runs: 'M2.5 4h2m2.5 0h6.5m-11 4h2m2.5 0h6.5m-11 4h2m2.5 0h6.5',
  inspect: 'M4 2.8v8.6m.6-3.1c3.9-.2 6.5-.8 6.5-3.1M5.5 2.5a1.5 1.5 0 1 1-3 0 1.5 1.5 0 0 1 3 0Zm0 11a1.5 1.5 0 1 1-3 0 1.5 1.5 0 0 1 3 0Zm7-10a1.5 1.5 0 1 1-3 0 1.5 1.5 0 0 1 3 0Z',
  native: 'M1.5 2.5h13v11h-13zM4 5.5 6.5 8 4 10.5m4-1h3',
};

function PaneGlyph({ pane }: { pane: Pane }) {
  return <svg viewBox="0 0 16 16" aria-hidden="true" className="orca-pane-glyph"><path d={paneGlyph[pane]} /></svg>;
}

function VisitedToolPane({ visible, children }: { visible: boolean; children: ReactNode }) {
  const [visited, setVisited] = useState(visible);
  useEffect(() => { if (visible) setVisited(true); }, [visible]);
  return visible || visited ? children : null;
}

function subscribeViewport(change: () => void) {
  const media = window.matchMedia?.(narrowQuery);
  media?.addEventListener('change', change);
  return () => media?.removeEventListener('change', change);
}

function narrowViewport() {
  return window.matchMedia?.(narrowQuery).matches ?? window.innerWidth < 760;
}

function leaf(groupId: string): TabGroupLayoutNode {
  return { type: 'leaf', groupId };
}

function panesIn(node: TabGroupLayoutNode): string[] {
  return node.type === 'leaf' ? [node.groupId] : [...panesIn(node.first), ...panesIn(node.second)];
}

function conversationLayout(work: 'runs' | 'inspect'): TabGroupLayoutNode {
  return updateSplitRatio(buildSplitNode('room', work, 'horizontal', 'second'), [], .56);
}

function retainPanes(tree: TabGroupLayoutNode, hasInspect: boolean, hasNative: boolean): TabGroupLayoutNode | null {
  const withoutInspector = hasInspect ? tree : removeGroupLayoutLeaf(tree, 'inspect');
  return hasNative || !withoutInspector ? withoutInspector : removeGroupLayoutLeaf(withoutInspector, 'native');
}

function openPane(tree: TabGroupLayoutNode, id: Pane): TabGroupLayoutNode {
  const groups = panesIn(tree);
  if (groups.includes(id)) return tree;
  if (groups.length === 1 && (id === 'room' || id === 'runs')) return leaf(id);
  if (id === 'room') return { type: 'split', direction: 'horizontal', first: leaf('room'), second: tree, ratio: .56 };
  // Keep the local runtime and the task inspector on independent vertical splits.
  const anchor = id === 'native' ? 'room' : 'runs';
  const beside = groups.includes(anchor) ? anchor : groups.find(group => group !== 'native') ?? 'native';
  return replaceLeaf(tree, beside, buildSplitNode(beside, id, 'vertical', 'second'));
}

function readLayout(key: string, primary: Pane): Layout {
  const used = new Set<Pane>();
  function parse(value: unknown): TabGroupLayoutNode | undefined {
    if (!value || typeof value !== 'object') return;
    const node = value as Record<string, unknown>;
    if (node.type === 'leaf') {
      const id = paneIds.find(pane => pane === node.groupId);
      if (!id || used.has(id)) return;
      used.add(id);
      return leaf(id);
    }
    if (node.type !== 'split' || (node.direction !== 'horizontal' && node.direction !== 'vertical') ||
        typeof node.ratio !== 'number' || !Number.isFinite(node.ratio) ||
        node.ratio < MIN_SPLIT_RATIO || node.ratio > MAX_SPLIT_RATIO) return;
    const first = parse(node.first);
    const second = parse(node.second);
    return first && second ? { type: 'split', direction: node.direction, ratio: node.ratio, first, second } : undefined;
  }
  try {
    const stored = JSON.parse(localStorage.getItem(key) ?? 'null');
    const saved = parse(stored?.tree);
    if (saved) {
      const active = paneIds.find(pane => pane === stored.active && used.has(pane));
      return { tree: saved, active: active ?? primary };
    }
  } catch { /* The project can still be opened when layout storage is unavailable. */ }
  const desktop = window.innerWidth >= 1080 || narrowViewport();
  return { tree: desktop ? openPane(conversationLayout('runs'), primary) : leaf(primary), active: primary };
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
  const gutter = 'var(--orca-pane-gutter, 0px)';
  return {
    left: `calc(${rect.x}% + ${gutter})`,
    top: `calc(${rect.y}% + ${gutter})`,
    width: `calc(${rect.width}% - 2 * ${gutter})`,
    height: `calc(${rect.height}% - 2 * ${gutter})`,
  };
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

function ProjectDock({ projectId, primary, simple = false, focusRequest = 0, openNative = false, closeNativeRequest = 0, run, room, inspect, native, mobileNative, nativeTitle }: DockProps) {
  const narrow = useSyncExternalStore(subscribeViewport, narrowViewport, () => false);
  const hasInspect = inspect !== undefined;
  const hasNative = native !== undefined;
  const items: { id: Pane; title: string; content: ReactNode }[] = [
    { id: 'room', title: t('协作聊天', 'Team chat'), content: room },
    { id: 'runs', title: t('作业', 'Runs'), content: run },
  ];
  if (hasInspect) items.push({ id: 'inspect', title: t('工作树', 'Worktrees'), content: inspect });
  if (hasNative && (!narrow || mobileNative)) items.push({ id: 'native', title: nativeTitle ?? t('本地终端与预览', 'Local terminal & preview'), content: native });
  const key = `bridge.orcaWorkspaceLayout.v1.${projectId}`;
  const [initial] = useState(() => readLayout(key, primary));
  const [tree, setTree] = useState(initial.tree);
  const [active, setActive] = useState(initial.active);
  const [mobileActive, setMobileActive] = useState<Pane>();
  const [menu, setMenu] = useState<{ pane: Pane; kind: 'open' | 'layout' }>();
  const menuHeader = useRef<HTMLElement>(null);
  const menuTrigger = useRef<HTMLButtonElement>(null);
  const lastFocusRequest = useRef({ primary, focusRequest });
  const lastCloseRequest = useRef(closeNativeRequest);
  const legacyOpened = useRef(false);
  const viewport = useRef<HTMLDivElement>(null);
  const drag = useRef<{ path: string; pointer: number; startRatio: number; startPos: number; startContainerPos: number; startAvailablePx: number } | undefined>(undefined);
  const usableTree = retainPanes(tree, hasInspect, hasNative) ?? leaf('room');
  const groups = panesIn(usableTree);
  const desktopFocus = groups.includes(active) ? active : items.find(item => groups.includes(item.id))?.id ?? 'room';
  const mobileFocus = items.find(item => item.id === (mobileActive ?? desktopFocus))?.id ?? 'room';
  const focused = simple ? primary : narrow ? mobileFocus : desktopFocus;
  const next = items.find(item => !groups.includes(item.id));
  const geometry = measureTree(simple || narrow ? leaf(focused) : usableTree);

  useEffect(() => {
    if (!menu) return;
    if (simple || narrow || !groups.includes(menu.pane)) { setMenu(undefined); return; }
    const dismissOutside = (event: PointerEvent) => {
      if (!menuHeader.current?.contains(event.target as Node)) setMenu(undefined);
    };
    const dismissEscape = (event: KeyboardEvent) => {
      if (event.key !== 'Escape') return;
      setMenu(undefined);
      menuTrigger.current?.focus();
    };
    document.addEventListener('pointerdown', dismissOutside);
    document.addEventListener('keydown', dismissEscape);
    return () => {
      document.removeEventListener('pointerdown', dismissOutside);
      document.removeEventListener('keydown', dismissEscape);
    };
  }, [menu, simple, narrow, tree, hasInspect, hasNative]);

  useEffect(() => {
    if (lastFocusRequest.current.primary === primary && lastFocusRequest.current.focusRequest === focusRequest) return;
    lastFocusRequest.current = { primary, focusRequest };
    if (simple) return;
    if ((primary === 'inspect' && !hasInspect) || (primary === 'native' && (!hasNative || (narrow && !mobileNative)))) return;
    if (narrow) { setMobileActive(primary); return; }
    setActive(primary);
    setTree(previous => openPane(retainPanes(previous, hasInspect, hasNative) ?? leaf('room'), primary));
  }, [primary, focusRequest, simple, narrow, hasInspect, hasNative, mobileNative]);

  useEffect(() => {
    if (!openNative || legacyOpened.current || (narrow && !mobileNative) || !hasNative) return;
    legacyOpened.current = true;
    if (narrow) { setMobileActive('native'); return; }
    setActive('native');
    setTree(previous => openPane(retainPanes(previous, hasInspect, hasNative) ?? leaf('room'), 'native'));
  }, [openNative, narrow, hasInspect, hasNative, mobileNative]);

  useEffect(() => {
    if (lastCloseRequest.current === closeNativeRequest) return;
    lastCloseRequest.current = closeNativeRequest;
    setTree(previous => removeGroupLayoutLeaf(previous, 'native') ?? leaf('room'));
  }, [closeNativeRequest]);

  useEffect(() => {
    const timer = window.setTimeout(() => {
      try { localStorage.setItem(key, JSON.stringify({ tree, active })); } catch { /* Layout remains usable in memory. */ }
    }, 160);
    return () => window.clearTimeout(timer);
  }, [active, key, tree]);

  function focus(id: Pane) {
    setMenu(undefined);
    if (narrow) { setMobileActive(id); return; }
    if (!groups.includes(id)) setTree(openPane(usableTree, id));
    setActive(id);
  }

  function preset(value: 'runs' | 'inspect' | 'engineering') {
    setMenu(undefined);
    const next = conversationLayout(value === 'inspect' ? 'inspect' : 'runs');
    setTree(value === 'engineering'
      ? replaceLeaf(updateSplitRatio(next, [], .4), 'runs', buildSplitNode('runs', 'inspect', 'horizontal', 'second'))
      : next);
    setActive('room');
  }

  function split(id: Pane, direction: 'horizontal' | 'vertical') {
    if (!next) return;
    setMenu(undefined);
    setTree(replaceLeaf(usableTree, id, buildSplitNode(id, next.id, direction, 'second')));
    setActive(next.id);
  }

  function drop(event: DragEvent<HTMLElement>, beside: Pane) {
    if (!event.dataTransfer.types.includes(paneKind)) return;
    event.preventDefault();
    const source = items.find(item => item.id === event.dataTransfer.getData(paneKind));
    if (!source || source.id === beside) return;
    const side = closestSide(event);
    setTree(groups.includes(source.id) ? moveGroupLeafBeside(usableTree, source.id, beside, side)
      : replaceLeaf(usableTree, beside, buildSplitNode(beside, source.id,
          side === 'left' || side === 'right' ? 'horizontal' : 'vertical',
          side === 'left' || side === 'up' ? 'first' : 'second')));
    setActive(source.id);
  }

  function axis(divider: Divider) {
    const bounds = viewport.current!.getBoundingClientRect();
    const { x, y, width, height } = divider.rect;
    return divider.horizontal ? { offset: bounds.left + bounds.width * x / 100, length: bounds.width * width / 100 }
      : { offset: bounds.top + bounds.height * y / 100, length: bounds.height * height / 100 };
  }

  return <section className="orca-dock" aria-label={t('Orca 工作区', 'Orca workspace')}>
    {!simple && narrow && <div className="orca-dock-tabs">
      <div className="orca-dock-panes" role="group" aria-label={t('工作区面板', 'Workspace panes')}>
        {items.map(({ id, title }) => <button key={id} type="button" aria-pressed={focused === id}
          aria-controls={`orca-pane-${projectId}-${id}`} onClick={() => focus(id)}>
          <PaneGlyph pane={id} />{title}
        </button>)}
      </div>
    </div>}
    <div ref={viewport} className="orca-dock-viewport">
      {items.map(({ id, title, content }) => <section key={id} id={`orca-pane-${projectId}-${id}`} className="orca-dock-pane"
        data-focused={focused === id} hidden={!geometry.panels[id]} style={geometry.panels[id] && rectStyle(geometry.panels[id])}
        aria-label={title} tabIndex={-1} onFocusCapture={() => !simple && (narrow ? setMobileActive(id) : setActive(id))}
        onPointerDown={() => !simple && (narrow ? setMobileActive(id) : setActive(id))}
        onDragOver={event => { if (event.dataTransfer.types.includes(paneKind)) event.preventDefault(); }}
        onDrop={event => drop(event, id)}>
        {!simple && !narrow && geometry.panels[id] && <header className="orca-dock-pane-title" ref={menu?.pane === id ? menuHeader : undefined}>
          <div className="orca-pane-tab" draggable onDragStart={event => {
            event.dataTransfer.setData(paneKind, id); event.dataTransfer.effectAllowed = 'move';
          }}>
            <PaneGlyph pane={id} /><span>{title}</span>
            {groups.length > 1 && <button type="button" className="orca-tab-close" aria-label={t(`关闭${title}面板`, `Close ${title} pane`)}
              onClick={() => setTree(removeGroupLayoutLeaf(usableTree, id) ?? usableTree)}>×</button>}
          </div>
          {(['open', 'layout'] as const).map(kind => {
            const label = kind === 'open' ? t('打开面板', 'Open pane') : t('窗格操作', 'Pane actions');
            const expanded = menu?.pane === id && menu.kind === kind;
            return <button type="button" className={`orca-pane-${kind}`} key={kind} aria-label={label} title={label}
              aria-expanded={expanded} onClick={event => {
                menuTrigger.current = event.currentTarget;
                setMenu(expanded ? undefined : { pane: id, kind });
              }}>{kind === 'open' ? '+' : '⋯'}</button>;
          })}
          {menu?.pane === id && (menu.kind === 'open' ?
            <div className="orca-pane-menu" role="group" aria-label={t('打开面板', 'Open pane')}>
              {items.map(item => <button key={item.id} type="button" onClick={() => {
                focus(item.id);
                window.requestAnimationFrame?.(() => document.getElementById(`orca-pane-${projectId}-${item.id}`)?.focus());
              }}><PaneGlyph pane={item.id} />{item.title}</button>)}
            </div> :
            <div className="orca-pane-menu orca-pane-layout-menu" role="group" aria-label={t('窗格操作', 'Pane actions')}>
              <button type="button" disabled={!next} onClick={() => split(id, 'horizontal')}>{t('向右分屏', 'Split right')}</button>
              <button type="button" disabled={!next} onClick={() => split(id, 'vertical')}>{t('向下分屏', 'Split down')}</button>
              <button type="button" disabled={groups.length < 2 || id === 'native'} onClick={() => {
                setMenu(undefined); setTree(leaf(id));
              }}>{t('只显示当前面板', 'Show only this pane')}</button>
              <hr />
              <button type="button" onClick={() => preset('runs')}>{t('对话 + 作业', 'Chat + Runs')}</button>
              {hasInspect && <>
                <button type="button" onClick={() => preset('inspect')}>{t('对话 + Diff', 'Chat + Diff')}</button>
                <button type="button" onClick={() => preset('engineering')}>{t('三栏工程', 'Three-column workspace')}</button>
              </>}
            </div>)}
        </header>}
        <div className="orca-dock-pane-content">
          {id === 'runs' || id === 'inspect' ? <VisitedToolPane visible={!!geometry.panels[id]}>{content}</VisitedToolPane>
            : (id !== 'native' || geometry.panels.native || (simple && groups.includes('native'))) && content}
        </div>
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
            if (value !== null) setTree(previous => updateSplitRatio(retainPanes(previous, hasInspect, hasNative) ?? leaf('room'), divider.path, value));
          }}
          onLostPointerCapture={() => { drag.current = undefined; }}
          onKeyDown={event => {
            const direction = event.key === (horizontal ? 'ArrowRight' : 'ArrowDown') ? 1
              : event.key === (horizontal ? 'ArrowLeft' : 'ArrowUp') ? -1 : 0;
            if (!direction) return;
            event.preventDefault();
            setTree(updateSplitRatio(usableTree, divider.path, Math.min(MAX_SPLIT_RATIO, Math.max(MIN_SPLIT_RATIO, ratio + direction * .04))));
          }} />;
      })}
    </div>
  </section>;
}
