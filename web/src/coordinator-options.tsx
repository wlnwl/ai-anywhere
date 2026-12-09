import type { ProjectBot, PublicationAgent } from '../../src/shared/collaboration';
import { t } from './i18n';

export type CoordinatorRoute = PublicationAgent & { id: string; name: string };

export function CoordinatorOptions({ bots = [], routes }: {
  bots?: readonly ProjectBot[]; routes: readonly CoordinatorRoute[];
}) {
  function option(id: string, label: string, route?: CoordinatorRoute) {
    let reason = '';
    if (!route) reason = t('节点未启用', 'Runtime disabled');
    else if (route.online === false) reason = t('离线', 'Offline');
    else if (route.publicationBlocker === 'workspace_unavailable') reason = t('工作目录不可用', 'Workspace unavailable');
    else if (!route.publicationRead) reason = t('不支持规划', 'Planning unavailable');
    return <option key={id} value={id} disabled={!!reason}>{label}{reason && ' · ' + reason}</option>;
  }
  return <>
    {bots.length > 0 && <optgroup label={t('项目 Bot', 'Project bots')}>
      {bots.map(bot => {
        const route = routes.find(agent => agent.id === bot.routeId);
        return option(bot.id, route ? bot.name + ' · ' + route.name : bot.name, route);
      })}
    </optgroup>}
    {routes.length > 0 && <optgroup label="Agent">
      {routes.map(route => option(route.id, route.name, route))}
    </optgroup>}
  </>;
}
