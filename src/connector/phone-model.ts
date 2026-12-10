import { randomUUID } from 'node:crypto';
import { mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { sampleAgy } from './phone-model-agy.js';
import { PHONE_MODEL_ROLE as assistantRole } from './phone-model-role.js';
import { sampleCodex } from './phone-model-codex.js';
export { verifyPhoneModelIsolation } from './phone-model-agy.js';

type JsonObject = Record<string, unknown>;
const object = (value: unknown): value is JsonObject => !!value && typeof value === 'object' && !Array.isArray(value);
const toolName = /^[a-zA-Z0-9_-]{1,64}$/;
const maxTextBytes = 1024 * 1024;
const maxImageBytes = 2 * 1024 * 1024;
const maxImages = 8;
const jpegPrefix = 'data:image/jpeg;base64,';

function phonePrompt(payload: unknown) {
  if (!object(payload) || !Array.isArray(payload.messages) || !payload.messages.length ||
      payload.messages.length > 256 || payload.stream === true || Buffer.byteLength(JSON.stringify(payload)) > maxTextBytes + Math.ceil(maxImageBytes / 3) * 4 + 1024) {
    throw new Error('phone_model_invalid_request');
  }
  const images: string[] = [];
  let imageBytes = 0;
  const messages = payload.messages.map(message => {
    if (!object(message) || !['system', 'user', 'assistant', 'tool'].includes(String(message.role))) throw new Error('phone_model_invalid_request');
    let content = message.content ?? '';
    if (Array.isArray(content)) {
      content = content.map(part => {
        if (object(part) && part.type === 'text' && typeof part.text === 'string') return part.text;
        if (message.role !== 'user' || !object(part) || part.type !== 'image_url' || !object(part.image_url))
          throw new Error('phone_model_media_unsupported');
        const url = part.image_url.url;
        if (typeof url !== 'string' || !url.startsWith(jpegPrefix)) throw new Error('phone_model_media_unsupported');
        const data = url.slice(jpegPrefix.length);
        if (images.length >= maxImages || data.length > 4 * Math.ceil((maxImageBytes - imageBytes) / 3))
          throw new Error('phone_model_attachment_limit');
        const bytes = Buffer.from(data, 'base64');
        if (bytes.length < 4 || bytes[0] !== 0xff || bytes[1] !== 0xd8 || bytes[2] !== 0xff ||
            bytes[bytes.length - 2] !== 0xff || bytes[bytes.length - 1] !== 0xd9 || bytes.toString('base64') !== data)
          throw new Error('phone_model_media_unsupported');
        imageBytes += bytes.length;
        if (imageBytes > maxImageBytes) throw new Error('phone_model_attachment_limit');
        images.push(url);
        return '[Attached image ' + images.length + ']';
      }).join('\n');
    }
    if (typeof content !== 'string') throw new Error('phone_model_invalid_request');
    return { role: message.role, content, ...(message.role === 'tool' && { tool_call_id: message.tool_call_id }),
      ...(message.role === 'assistant' && Array.isArray(message.tool_calls) && { tool_calls: message.tool_calls }) };
  });
  const tools = payload.tools ?? [];
  if (!Array.isArray(tools) || tools.some(t => !object(t) || t.type !== 'function' || !object(t.function) ||
      typeof t.function.name !== 'string' || !toolName.test(t.function.name))) throw new Error('phone_model_invalid_tools');
  const functions = payload.tool_choice === 'none' ? [] : tools.map(t => t.function);
  const body = JSON.stringify({ messages, functions, max_output_tokens: payload.max_tokens });
  if (Buffer.byteLength(body) > maxTextBytes) throw new Error('phone_model_invalid_request');
  return { prompt: assistantRole + '\n' + body, images,
    schemas: new Map<string, unknown>(functions.map(f => [f.name, f.parameters])) };
}

function matchesPhoneArguments(args: JsonObject, schema: unknown) {
  if (!object(schema) || schema.type !== 'object' || !object(schema.properties)) return false;
  const properties = schema.properties;
  if (Array.isArray(schema.required) && schema.required.some(key => typeof key !== 'string' || !Object.hasOwn(args, key))) return false;
  return Object.entries(args).every(([key, value]) => {
    const property = Object.hasOwn(properties, key) && properties[key];
    if (!object(property)) return false;
    const type = Array.isArray(value) ? 'array' : value === null ? 'null' : typeof value;
    return (property.type === type || (property.type === 'integer' && Number.isInteger(value))) &&
      (!Array.isArray(property.enum) || property.enum.includes(value));
  });
}

function completion(model: string, text: string, schemas: ReadonlyMap<string, unknown>) {
  let answer: unknown;
  try { answer = JSON.parse(text.trim().replace(/^```(?:json)?\s*\n([\s\S]*?)\n```$/i, '$1')); } catch { /* Return a protocol error below. */ }
  if (!object(answer)) throw new Error('phone_model_invalid_output');
  let message;
  if (typeof answer.text === 'string' && answer.text.trim() && !('tool' in answer)) {
    message = { role: 'assistant', content: answer.text };
  } else if (typeof answer.tool === 'string' && object(answer.arguments) && !('text' in answer) &&
      matchesPhoneArguments(answer.arguments, schemas.get(answer.tool))) {
    message = { role: 'assistant', content: null, tool_calls: [{ id: 'call_' + randomUUID(), type: 'function',
      function: { name: answer.tool, arguments: JSON.stringify(answer.arguments) } }] };
  } else throw new Error('phone_model_invalid_output');
  return { status: 200, body: { model, choices: [{ index: 0, message, finish_reason: 'tool_calls' in message ? 'tool_calls' : 'stop' }] } };
}

type ModelRuntime = (bin: string, model: string, prompt: string, cwd: string, appDataDir?: string, images?: readonly string[]) => Promise<string>;
export class PhoneModel {
  private busy = false;
  constructor(runtime: 'codex' | 'antigravity', private readonly bin: string,
    private readonly models: () => Promise<{ id: string; label: string }[]>,
    private readonly sample: ModelRuntime = runtime === 'codex' ? sampleCodex : sampleAgy,
    private readonly appDataDir?: string) {}

  async complete(request: Record<string, unknown>) {
    if (this.busy) throw new Error('phone_model_busy');
    const { model, payload } = request;
    if (typeof model !== 'string' || !model || model.length > 200 || !object(payload) || (payload.model && payload.model !== model)) {
      throw new Error('phone_model_invalid_request');
    }
    const { prompt, schemas, images } = phonePrompt(payload);
    this.busy = true;
    let cwd: string | undefined;
    try {
      if (!(await this.models()).some(option => option.id === model)) throw new Error('phone_model_unavailable');
      cwd = await mkdtemp(join(tmpdir(), 'aia-phone-model-'));
      return completion(model, await this.sample(this.bin, model, prompt, cwd, this.appDataDir, images), schemas);
    } catch (error) {
      const reason = error instanceof Error ? error.message : '';
      if (/^phone_model_[a-z_]+$/.test(reason)) throw error;
      if (/method not found|unsupported method|unknown variant.*sample/i.test(reason)) throw new Error('phone_model_runtime_unsupported');
      if (/timeout|timed out/i.test(reason)) throw new Error('phone_model_timeout');
      throw new Error('phone_model_runtime_failed');
    } finally {
      this.busy = false;
      if (cwd) await rm(cwd, { recursive: true, force: true, maxRetries: 4, retryDelay: 250 }).catch(() => {});
    }
  }
}
