import type { AgentMentionTarget } from './agent-mentions.js';
import type { ProjectBot } from './collaboration.js';

// Only routes already enabled and authorized for this project may supply a bot.
export function projectRoomBots<T extends AgentMentionTarget>(bots: readonly ProjectBot[] | undefined, routes: readonly T[]) {
  return (bots ?? []).flatMap(bot => {
    const route = routes.find(agent => agent.id === bot.routeId);
    return route ? [{ ...route, id: bot.id, name: bot.name, roomName: bot.name, aliases: [], bot,
      runtime: 'project-bot', publicationRead: false, publicationWrite: false, publicationDelivery: false }] : [];
  });
}
