import { defaultRoomResponders, resolveRoomMentions, type AgentMentionTarget } from '../../src/shared/agent-mentions.js';
import { COLLAB_ROOM_MAX_TARGETS, type ProjectBot } from '../../src/shared/collaboration.js';
import { projectRoomBots } from '../../src/shared/project-bots.js';

export function researchRecipients(text: string, selected: string[], routes: AgentMentionTarget[], bots: ProjectBot[], defaults?: string[]) {
  const agents = [...routes, ...projectRoomBots(bots, routes)];
  let ids: string[];
  try {
    ids = [...new Set([...selected, ...resolveRoomMentions(text, agents)])];
  } catch {
    return { error: '请从 @ 渠道选择要邀请的成员，或检查正文中的提及。' };
  }
  if (ids.length > COLLAB_ROOM_MAX_TARGETS) return { error: '一次最多邀请 4 位成员。' };
  const recipients = ids.length ? agents.filter(agent => ids.includes(agent.id))
    : defaultRoomResponders(agents, COLLAB_ROOM_MAX_TARGETS, defaults);
  const searchable = ids.length > 0 && recipients.length === ids.length && recipients.every(agent => agent.webSearch);
  const api = recipients.some(agent => {
    const route = routes.find(item => item.id === (bots.find(bot => bot.id === agent.id)?.routeId ?? agent.id));
    return route?.id.startsWith('api:') && !route.runtime?.startsWith('botark-');
  });
  return { names: recipients.map(agent => agent.roomName || agent.name), searchable, api, explicit: ids.length > 0 };
}
