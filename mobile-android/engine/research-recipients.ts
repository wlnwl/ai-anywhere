import { defaultRoomResponders, normalizeLabel, resolveRoomMentions, roomMentionDraft, type AgentMentionTarget } from '../../src/shared/agent-mentions.js';
import { COLLAB_ROOM_MAX_TARGETS, type ProjectBot } from '../../src/shared/collaboration.js';
import { projectRoomBots } from '../../src/shared/project-bots.js';

type RoomRoute = AgentMentionTarget & { online?: boolean };

function botCompletion(text: string, caret: number | undefined, bots: RoomRoute[], agents: RoomRoute[]) {
  if (caret === undefined || caret < 0 || caret > text.length) return null;
  const draft = roomMentionDraft(text, caret);
  if (!draft) return null;
  const query = normalizeLabel(draft.query);
  const choices = bots.filter(bot => [bot.name, ...bot.aliases].some(name => normalizeLabel(name).includes(query)))
    .map(bot => {
      let label = bot.id;
      if (!/[\]\r\n]/.test(bot.name)) {
        try {
          if (resolveRoomMentions(`@[${bot.name}]`, agents)[0] === bot.id) label = bot.name;
        } catch { /* Duplicate display names need the exact Bot ID. */ }
      }
      return { id: bot.id, name: bot.name, online: !!bot.online, mention: `@[${label}]` };
    });
  return choices.length ? { start: draft.start, end: draft.end, choices } : null;
}

export function researchRecipients(text: string, selected: string[], routes: RoomRoute[], bots: ProjectBot[], defaults?: string[], caret?: number) {
  const projectBots = projectRoomBots(bots, routes);
  const agents = [...routes, ...projectBots];
  const extra = caret === undefined ? {} : { completion: botCompletion(text, caret, projectBots, agents) };
  let ids: string[];
  try {
    ids = [...new Set([...selected, ...resolveRoomMentions(text, agents)])];
  } catch {
    return { ...extra, error: caret === undefined ? '请从 @ 渠道选择要邀请的成员，或检查正文中的提及。' : '请从候选中选择 Bot，或检查正文中的点名。' };
  }
  if (ids.length > COLLAB_ROOM_MAX_TARGETS) return { ...extra, error: '一次最多邀请 4 位成员。' };
  const recipients = ids.length ? agents.filter(agent => ids.includes(agent.id))
    : defaultRoomResponders(agents, COLLAB_ROOM_MAX_TARGETS, defaults);
  const searchable = ids.length > 0 && recipients.length === ids.length && recipients.every(agent => agent.webSearch);
  const api = recipients.some(agent => {
    const route = routes.find(item => item.id === (bots.find(bot => bot.id === agent.id)?.routeId ?? agent.id));
    return route?.id.startsWith('api:') && !route.runtime?.startsWith('botark-');
  });
  return { ...extra, ...(caret !== undefined && { targetIds: ids }), names: recipients.map(agent => agent.roomName || agent.name), searchable, api, explicit: ids.length > 0 };
}
