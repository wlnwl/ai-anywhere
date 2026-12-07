import type { AgentChannel } from './agent-channels.js';
import { agentProviders, isBotArkProvider } from '../shared/agent-providers.js';
import type { BotModelOption } from '../shared/collaboration.js';

// Only publish provider defaults for known model IDs on the corresponding official endpoint.
function officialEfforts(provider: AgentChannel['provider'], id: string): string[] {
  if (provider === 'longcat' && (id === 'LongCat-2.0' || id === 'LongCat-2.5')) return ['off', 'on'];
  if (provider === 'deepseek' && ['deepseek-v4-pro', 'deepseek-flash'].includes(id)) return ['none', 'low', 'high', 'max'];
  if (provider === 'anthropic') {
    if (/^claude-(?:opus-4-6|sonnet-4-6)$/.test(id)) return ['low', 'medium', 'high', 'max'];
    if (/^claude-(?:opus-4-[78]|(?:opus|sonnet)-5(?:-5)?|haiku-5-5)$/.test(id)) return ['low', 'medium', 'high', 'xhigh', 'max'];
  }
  if (provider === 'openai-compatible') {
    if (['o3', 'o3-mini', 'o4-mini'].includes(id)) return ['low', 'medium', 'high'];
    if (['gpt-5', 'gpt-5-mini', 'gpt-5-nano'].includes(id)) return ['minimal', 'low', 'medium', 'high'];
    if (['gpt-5.2', 'gpt-5.4'].includes(id)) return ['none', 'low', 'medium', 'high', 'xhigh'];
    if (id === 'gpt-5.5') return ['low', 'medium', 'high', 'xhigh'];
    if (['gpt-6.2-astra', 'gpt-6.2-sol', 'gpt-6.1-terra', 'gpt-6-luna'].includes(id)) return ['low', 'medium', 'high', 'xhigh', 'max'];
  }
  return [];
}

export function channelBotModels(channel: AgentChannel): BotModelOption[] {
  if (channel.provider === 'dot' || isBotArkProvider(channel.provider)) return [];
  return (channel.models ?? [channel.model]).map(id => {
    const declared = channel.modelEfforts && Object.hasOwn(channel.modelEfforts, id) ? channel.modelEfforts[id] : undefined;
    const efforts = declared ?? (channel.baseUrl === agentProviders[channel.provider].baseUrl ? officialEfforts(channel.provider, id) : []);
    return { id, efforts };
  });
}
