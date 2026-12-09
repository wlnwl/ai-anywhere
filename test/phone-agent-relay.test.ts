import assert from 'node:assert/strict';
import test from 'node:test';
import { AgentChannels } from '../src/server/agent-channels.js';

test('phoneAgentModels lists enabled structured LLM channels without secrets and maps protocols', () => {
  const store = new AgentChannels(null, { allowedOrigins: ['https://relay-models.example', 'http://127.0.0.1:18765'] });
  const openai = store.save({
    provider: 'openai-compatible',
    name: 'OpenAI Proxy',
    model: 'gpt-test',
    models: ['gpt-test', 'gpt-vision'],
    baseUrl: 'https://relay-models.example/v1',
    apiKey: 'secret-openai-key',
    enabled: true,
  });
  const amd = store.save({
    provider: 'amd',
    name: 'AMD Cloud',
    model: 'DeepSeek-V4.1-Flash',
    models: ['DeepSeek-V4.1-Flash', 'Qwen3.8-27B'],
    apiKey: 'secret-amd-key',
    enabled: true,
  });
  const claude = store.save({
    provider: 'anthropic',
    name: 'Claude',
    model: 'claude-test',
    apiKey: 'secret-claude-key',
    enabled: true,
  });
  store.save({
    provider: 'openai-compatible',
    name: 'Disabled',
    model: 'disabled-model',
    baseUrl: 'https://relay-models.example/v1',
    apiKey: 'secret-disabled',
    enabled: false,
  });
  store.save({
    provider: 'dot',
    name: 'Dot Bridge',
    model: 'dot-room',
    baseUrl: 'http://127.0.0.1:18765',
    apiKey: 'secret-dot-key',
    enabled: true,
  });

  const models = store.phoneAgentModels();
  assert.equal(models.length, 3);
  assert.deepEqual(models, [
    { id: openai.id, name: 'OpenAI Proxy', provider: 'openai-compatible', protocol: 'OPENAI_COMPATIBLE', model: 'gpt-test', models: ['gpt-test', 'gpt-vision'] },
    { id: amd.id, name: 'AMD Cloud', provider: 'amd', protocol: 'OPENAI_RESPONSES', model: 'DeepSeek-V4.1-Flash', models: ['DeepSeek-V4.1-Flash', 'Qwen3.8-27B'] },
    { id: claude.id, name: 'Claude', provider: 'anthropic', protocol: 'ANTHROPIC', model: 'claude-test', models: ['claude-test'] },
  ]);
  const serialized = JSON.stringify(models);
  assert.ok(!serialized.includes('secret-'));
});

test('completePhoneAgent proxies structured tool payloads with server credentials and enforces model allowlist', async () => {
  const seen: Array<{ url: string; headers: Record<string, string>; body: Record<string, unknown> }> = [];
  const fetcher: typeof fetch = async (input, init) => {
    const url = String(input);
    const headers = Object.fromEntries(new Headers(init?.headers).entries());
    const body = JSON.parse(String(init?.body || '{}')) as Record<string, unknown>;
    seen.push({ url, headers, body });
    if (url.endsWith('/responses')) {
      return new Response(JSON.stringify({ status: 'completed', output: [{ type: 'message', role: 'assistant', content: [{ type: 'output_text', text: 'ok-amd' }] }] }), {
        status: 200,
        headers: { 'content-type': 'application/json' },
      });
    }
    if (body.model === 'bad-ctx') {
      return new Response(JSON.stringify({ error: { code: 'context_length_exceeded', message: 'too long' } }), {
        status: 400,
        headers: { 'content-type': 'application/json' },
      });
    }
    return new Response(JSON.stringify({ choices: [{ finish_reason: 'stop', message: { role: 'assistant', content: 'ok-chat' } }] }), {
      status: 200,
      headers: { 'content-type': 'application/json' },
    });
  };

  const store = new AgentChannels(null, { allowedOrigins: ['https://relay-models.example'], fetch: fetcher });
  const openai = store.save({
    provider: 'openai-compatible',
    name: 'OpenAI Proxy',
    model: 'gpt-test',
    models: ['gpt-test', 'bad-ctx'],
    baseUrl: 'https://relay-models.example/v1',
    apiKey: 'secret-openai-key',
    enabled: true,
  });
  const amd = store.save({
    provider: 'amd',
    name: 'AMD Cloud',
    model: 'DeepSeek-V4.1-Flash',
    apiKey: 'secret-amd-key',
    enabled: true,
  });

  const chatResult = await store.completePhoneAgent(openai.id, 'gpt-test', {
    model: 'spoofed-model',
    stream: true,
    messages: [{ role: 'user', content: 'hi' }],
    tools: [{ type: 'function', function: { name: 'read_clock', parameters: { type: 'object' } } }],
  });
  assert.equal(chatResult.status, 200);
  assert.equal((chatResult.body as any).choices[0].message.content, 'ok-chat');
  assert.equal(seen[0].url, 'https://relay-models.example/v1/chat/completions');
  assert.equal(seen[0].headers.authorization, 'Bearer secret-openai-key');
  assert.equal(seen[0].body.model, 'gpt-test');
  assert.equal(seen[0].body.stream, false);

  const amdResult = await store.completePhoneAgent(amd.id, undefined, { input: [] });
  assert.equal(amdResult.status, 200);
  assert.equal(seen[1].url, 'https://developer.amd.com.cn/radeon/api/v1/responses');
  assert.equal(seen[1].headers.authorization, 'Bearer secret-amd-key');

  const errorResult = await store.completePhoneAgent(openai.id, 'bad-ctx', { messages: [] });
  assert.equal(errorResult.status, 400);
  assert.equal((errorResult.body as any).error.code, 'context_length_exceeded');

  await assert.rejects(
    store.completePhoneAgent(openai.id, 'unlisted-model', { messages: [] }),
    /agent_model_not_in_list/,
  );
});
