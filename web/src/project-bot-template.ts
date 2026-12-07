export type BotTemplate = { name: string; instructions: string; model?: string; reasoningEffort?: string };
const format = 'ai-anywhere.bot-template.v1';

export function exportBotTemplate({ name, instructions, model, reasoningEffort }: BotTemplate) {
  return JSON.stringify({ format, name: name.trim(), instructions, ...(model && { model }), ...(reasoningEffort && { reasoningEffort }) }, null, 2);
}

export function readBotTemplate(content: string): BotTemplate {
  const value: unknown = JSON.parse(content);
  if (!value || typeof value !== 'object') throw new Error('invalid_bot_template');
  const row = value as Record<string, unknown>;
  const keys = new Set(['format', 'name', 'instructions', 'model', 'reasoningEffort']);
  const text = (s: unknown, limit: number): s is string => typeof s === 'string' && s.length <= limit && !s.includes('\0');
  if (Object.keys(row).some(key => !keys.has(key)) || row.format !== format ||
      !text(row.name, 64) || !row.name.trim() || !text(row.instructions, 2000) ||
      (row.model !== undefined && !text(row.model, 200)) ||
      (row.reasoningEffort !== undefined && !text(row.reasoningEffort, 48))) throw new Error('invalid_bot_template');
  return { name: row.name.trim(), instructions: row.instructions,
    ...(typeof row.model === 'string' && { model: row.model }), ...(typeof row.reasoningEffort === 'string' && { reasoningEffort: row.reasoningEffort }) };
}
