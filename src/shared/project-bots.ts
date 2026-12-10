import { normalizeLabel, type AgentMentionTarget } from './agent-mentions.js';
import type { BotModelOption, ProjectBot } from './collaboration.js';
import { threeProvincesShortName } from './three-provinces.js';

// Only routes already enabled and authorized for this project may supply a bot.
export function projectRoomBots<T extends AgentMentionTarget>(bots: readonly ProjectBot[] | undefined, routes: readonly T[]) {
  const occupied = new Set([
    ...routes.flatMap(route => [route.id, route.name, route.roomName ?? route.name, ...route.aliases]),
    ...(bots ?? []).map(bot => bot.name),
  ].map(normalizeLabel));
  return (bots ?? []).flatMap(bot => {
    const route = routes.find(agent => agent.id === bot.routeId);
    const shortName = threeProvincesShortName(bot.name);
    const aliases = shortName && !occupied.has(normalizeLabel(shortName)) ? [shortName] : [];
    return route ? [{ ...route, id: bot.id, name: bot.name, roomName: bot.name, aliases, bot,
      runtime: 'project-bot', publicationRead: false, publicationWrite: false, publicationDelivery: false }] : [];
  });
}

export function projectBotTaskFields(bot: ProjectBot) {
  return { roomBotId: bot.id, roomAgentName: bot.name, scope: bot.instructions,
    ...(bot.model && { botModel: bot.model }), ...(bot.reasoningEffort && { botReasoningEffort: bot.reasoningEffort }) };
}

export function botSelectionIssue(models: readonly BotModelOption[] | undefined, model: string | undefined, effort: string | undefined) {
  const option = models?.find(item => item.id === model);
  if (model && !option) return 'collab_bot_model_unavailable';
  if (effort && !option?.efforts.includes(effort)) return 'collab_bot_effort_unavailable';
  return undefined;
}
