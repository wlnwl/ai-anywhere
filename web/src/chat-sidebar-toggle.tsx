import { SidebarIcon } from './ui-components';
import { t } from './i18n';

type Props = { collapsed: boolean; openMobile(): void; toggleDesktop(): void };

export function ChatSidebarToggle({ collapsed, openMobile, toggleDesktop }: Props) {
  const expand = t('展开会话列表', 'Expand session list');
  const label = collapsed ? expand : t('收起会话列表', 'Collapse session list');
  return <>
    <button type="button" className="icon-button mobile-only dm-sidebar-toggle" onClick={openMobile}
      aria-label={expand} title={expand}><SidebarIcon name="panel-open" /></button>
    <button type="button" className="icon-button dm-desktop-only dm-sidebar-toggle" onClick={toggleDesktop}
      aria-label={label} title={label} aria-expanded={!collapsed}>
      <SidebarIcon name={collapsed ? 'panel-open' : 'panel-close'} />
    </button>
  </>;
}
