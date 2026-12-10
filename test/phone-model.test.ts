import assert from 'node:assert/strict';
import test from 'node:test';
import { PhoneModel, verifyPhoneModelIsolation } from '../src/connector/phone-model.js';

const models = async () => [{ id: 'local-model', label: 'Local model' }];
const clock = { type: 'function', function: { name: 'read_clock', parameters: {
  type: 'object', properties: { format: { type: 'string', enum: ['iso'] } }, required: ['format'], additionalProperties: false,
} } };
const payload = { model: 'local-model', stream: false, messages: [{ role: 'user', content: 'What time is it?' }], tools: [clock] };
const request = { model: 'local-model', payload };

test('model inference round-trips a phone tool as data and exposes only the final public fields', async () => {
  let calls = 0;
  const channel = new PhoneModel('codex', 'unused', models, async (_bin, _model, prompt) => {
    if (++calls === 1) return JSON.stringify({ tool: 'read_clock', arguments: { format: 'iso' }, internal: 'omit' });
    assert.ok(prompt.includes('TIME-FROM-PHONE'));
    return JSON.stringify({ text: 'TIME-FROM-PHONE', internal: 'omit' });
  });
  const first = (await channel.complete(request)).body.choices[0];
  assert.equal(first.finish_reason, 'tool_calls');
  const call = first.message.tool_calls![0];
  assert.match(call.id, /^call_/);
  assert.deepEqual(call.function, { name: 'read_clock', arguments: '{"format":"iso"}' });
  const next = await channel.complete({ ...request, payload: { ...payload, messages: [
    ...payload.messages, first.message, { role: 'tool', tool_call_id: call.id, content: 'TIME-FROM-PHONE' },
  ] } });
  assert.deepEqual(next.body.choices[0].message, { role: 'assistant', content: 'TIME-FROM-PHONE' });
  assert.equal(calls, 2);
});

test('only tools and arguments declared by the phone can leave the model adapter', async () => {
  for (const result of [
    { tool: 'shell', arguments: {} }, { tool: 'read_clock', arguments: {} },
    { tool: 'read_clock', arguments: { format: 'other' } }, { tool: 'read_clock', arguments: { format: 'iso', more: 'x' } },
    { reasoning: 'hidden' },
  ]) {
    const channel = new PhoneModel('codex', 'unused', models, async () => JSON.stringify(result));
    await assert.rejects(channel.complete(request), /phone_model_invalid_output/);
  }
});

test('unlisted models and unsupported image messages never reach the runtime', async () => {
  const channel = new PhoneModel('antigravity', 'unused', models, async () => assert.fail('runtime invoked'));
  await assert.rejects(channel.complete({ model: 'other', payload: { ...payload, model: 'other' } }), /phone_model_unavailable/);
  await assert.rejects(channel.complete({ ...request, payload: { ...payload, messages: [
    { role: 'user', content: [{ type: 'image_url', image_url: { url: 'data:image/png;base64,AA==' } }] },
  ] } }), /phone_model_media_unsupported/);
});

test('phone JPEGs are passed to the selected runtime in page order and never copied into the prompt', async () => {
  const image = (page: number, size = 12) => {
    const bytes = Buffer.alloc(size, page);
    bytes.set([0xff, 0xd8, 0xff]); bytes.set([0xff, 0xd9], size - 2);
    return 'data:image/jpeg;base64,' + bytes.toString('base64');
  };
  const part = (url: string) => ({ type: 'image_url', image_url: { url } });
  const pages = [image(1, 810_000), image(2, 620_000)];
  const content = [{ type: 'text', text: 'Read both pages.' }, ...pages.map(part)];
  const send = (channel: PhoneModel, role: string, parts: object[]) => channel.complete({
    ...request, payload: { ...payload, messages: [{ role, content: parts }] },
  });
  let calls = 0;
  const channel = new PhoneModel('codex', 'unused', models, async (_bin, _model, prompt, _cwd, _dir, images) => {
    calls++;
    assert.deepEqual(images, pages);
    assert.match(prompt, /Read both pages/);
    assert.match(prompt, /Attached image 1.*Attached image 2/s);
    assert.ok(!prompt.includes('base64'));
    return JSON.stringify({ text: 'Both read.' });
  });
  assert.equal((await send(channel, 'user', content)).body.choices[0].message.content, 'Both read.');
  await assert.rejects(send(channel, 'tool', content), /phone_model_media_unsupported/);
  for (const url of ['https://host/image.jpg', 'file:///private/image.jpg', 'data:image/jpeg;base64,YWJj']) {
    await assert.rejects(send(channel, 'user', [part(url)]), /phone_model_media_unsupported/);
  }
  await assert.rejects(send(channel, 'user', Array(9).fill(part(image(1)))), /phone_model_attachment_limit/);
  await assert.rejects(send(channel, 'user', [part(image(1, 2 * 1024 * 1024 + 1))]), /phone_model_attachment_limit/);
  assert.equal(calls, 1);
});

test('an unavailable agy cannot silently fall back to a desktop agent', async () => {
  const channel = new PhoneModel('antigravity', 'aia-missing-agy-' + process.pid, models);
  await assert.rejects(channel.complete(request), /phone_model_runtime_unsupported/);
});

test('agy distinguishes a timed-out inspection from missing safeguards and drains all inspectors', async () => {
  const rows: Record<string, unknown> = {
    hooks: { command: { data: { hooks: [{ name: 'test-guard', enabled: true, actions: [
      { event: 'PreToolUse', matcher: '*', type: 'command', command: 'test-command' },
    ] }] } } },
    agents: { response: 'aia-phone-model' }, config: { response: 'toolPermission\tstrict' },
  };
  const verify = (read: (command: string) => Promise<string>) => verifyPhoneModelIsolation('test-guard', 'test-command', read);
  await verify(async name => JSON.stringify(rows[name]));
  let finished = false;
  await assert.rejects(verify(async name => {
    if (name === 'hooks') throw Object.assign(new Error('test timeout'), { killed: true });
    if (name === 'config') { await new Promise(resolve => setTimeout(resolve, 5)); finished = true; }
    return JSON.stringify(rows[name]);
  }), /phone_model_timeout/);
  assert.equal(finished, true);
  rows.config = { response: 'toolPermission\talways-proceed' };
  await assert.rejects(verify(async name => JSON.stringify(rows[name])), /phone_model_runtime_unsupported/);
});
