import assert from 'node:assert/strict';
import { once } from 'node:events';
import { createServer } from 'node:http';
import test from 'node:test';
import { DotBridge, loadDotBridge } from '../src/connector/dot-bridge.js';

const apiKey = 'fake-dot-key';
const callerId = 'client-request-1234';
const upstreamId = 'req_example';

test('Dot bridge repeats the same idempotency key and returns replies only to the submitting device', async (context) => {
  const requests: Array<{ path: string; auth?: string; body: string }> = [];
  let complete = false;
  let acceptMessages = true;
  const server = createServer(async (request, response) => {
    const chunks: Buffer[] = [];
    for await (const chunk of request) chunks.push(chunk);
    const path = request.url || '';
    requests.push({ path, auth: request.headers.authorization, body: Buffer.concat(chunks).toString() });
    response.setHeader('Content-Type', 'application/json');
    if (path === '/bridge/api/messages') {
      response.statusCode = acceptMessages ? 202 : 409;
      response.end(JSON.stringify(acceptMessages ? { request_id: upstreamId } : { code: 'no_subscription',
        message: 'private upstream detail' }));
    } else if (path === `/bridge/api/messages/${upstreamId}`) {
      response.end(JSON.stringify({ request_id: upstreamId, delivery_status: 'accepted',
        reply_status: complete ? 'replied' : 'pending', reply: complete ? 'Verified reply' : null }));
    } else if (path === `/bridge/api/messages/${upstreamId}/responses?limit=100`) {
      const progress = { request_id: upstreamId, id: 'msg_progress', kind: 'progress', text: 'Working',
        metadata: { private: true } };
      response.end(JSON.stringify({ messages: [progress] }));
    } else {
      response.statusCode = 404;
      response.end('{}');
    }
  });
  server.listen(0, '127.0.0.1');
  await once(server, 'listening');
  context.after(() => { server.close(); });
  const port = (server.address() as { port: number }).port;
  const environment = { DOTS_BRIDGE_URL: `http://127.0.0.1:${port}/bridge`, DOTS_BRIDGE_API_KEY: apiKey,
    DOTS_BRIDGE_CHANNEL: 'phone' };
  const dot = loadDotBridge(environment)!;
  await assert.rejects(dot.send('device-a', '  ', callerId), { message: 'dot_invalid_text' });
  await assert.rejects(dot.send('device-a', 'Hello', 'short'), { message: 'dot_invalid_client_request_id' });
  assert.equal(requests.length, 0);

  const { requestId } = await dot.send('device-a', ' Hello ', callerId);
  const restarted = loadDotBridge(environment)!;
  assert.deepEqual(await restarted.send('device-a', 'Hello', callerId), { requestId });
  assert.equal(requests[0].auth, `Bearer ${apiKey}`);
  const body = JSON.parse(requests[0].body);
  assert.equal(body.text, 'Hello');
  assert.equal(body.channel, 'phone');
  assert.match(body.idempotency_key, /^[A-Za-z0-9_-]{43}$/);
  assert.equal(requests[0].body, requests[1].body);
  await dot.send('device-b', 'Hello', callerId);
  assert.notEqual(JSON.parse(requests[2].body).idempotency_key, body.idempotency_key);

  await assert.rejects(restarted.read('device-b', requestId), { message: 'dot_request_not_found' });
  await assert.rejects(restarted.read('device-a', requestId + 'x'), { message: 'dot_request_not_found' });
  assert.equal(requests.length, 3);
  let observed = 0;
  assert.deepEqual(await restarted.read('device-a', requestId, undefined, () => observed++), {
    state: 'pending', messages: [{ id: 'msg_progress', kind: 'progress', text: 'Working' }],
  });
  assert.equal(observed, 1, 'signed upstream receipt precedes the final reply');
  complete = true;
  assert.deepEqual(await restarted.read('device-a', requestId), {
    state: 'completed', messages: [{ id: 'msg_progress', kind: 'progress', text: 'Working' },
      { id: 'final', kind: 'reply', text: 'Verified reply' }],
  });
  acceptMessages = false;
  await assert.rejects(dot.send('device-a', 'Hello', callerId), { message: 'dot_no_subscription' });
});

test('Dot stays opt-in and refuses to send a bridge key over non-loopback HTTP', () => {
  assert.equal(loadDotBridge({}), undefined);
  for (const url of ['http://example.org', 'https://other:key@example.org', 'https://example.org?key=value']) {
    assert.throws(() => loadDotBridge({ DOTS_BRIDGE_URL: url, DOTS_BRIDGE_API_KEY: apiKey }),
      { message: 'dot_configuration_invalid' });
  }
  assert.ok(loadDotBridge({ DOTS_BRIDGE_URL: 'https://example.org/dot/', DOTS_BRIDGE_API_KEY: apiKey }));
});

test('a lost Dot submission response and an interrupted poll recover without another delivery', async () => {
  const delivered = new Map<string, string>();
  const submissionBodies: string[] = [];
  let polls = 0;
  const bridge = new DotBridge(new URL('https://example.org/bridge/'), apiKey, 'phone', async (url, init) => {
    assert.equal(new URL(String(url)).origin, 'https://example.org');
    if (init?.method === 'POST') {
      const body = String(init.body);
      submissionBodies.push(body);
      const key: string = JSON.parse(body).idempotency_key;
      if (!delivered.has(key)) {
        delivered.set(key, upstreamId);
        throw new TypeError('connection dropped after the bridge accepted the message');
      }
      return Response.json({ request_id: delivered.get(key) });
    }
    if (String(url).includes('/responses')) return Response.json({ messages: [] });
    if (++polls === 1) throw new TypeError('connection reset while polling');
    return Response.json({ request_id: upstreamId, reply_status: 'replied', reply: 'Recovered reply' });
  });

  assert.equal(await bridge.waitForReply('device-a', 'Hello', callerId, new AbortController().signal), 'Recovered reply');
  assert.equal(submissionBodies.length, 2);
  assert.equal(submissionBodies[0], submissionBodies[1]);
  assert.equal(delivered.size, 1);
  assert.equal(polls, 2);
});

test('Dot rejects redirects without following them and does not retry authorization errors or cancellation', async () => {
  const base = new URL('https://example.org/bridge/');
  const cancelled = new AbortController();
  const failures: Array<[() => Response, string]> = [
    [() => Response.redirect('https://other.example/api/messages', 307), 'dot_bridge_redirect'],
    [() => new Response(null, { status: 401 }), 'dot_not_authorized'],
    [() => { cancelled.abort(); throw new TypeError('aborted'); }, 'dot_unreachable'],
  ];
  for (const [response, error] of failures) {
    let attempts = 0;
    const bridge = new DotBridge(base, apiKey, 'phone', async (_, init) => {
      attempts++;
      assert.equal(init?.redirect, 'manual');
      return response();
    });
    await assert.rejects(bridge.send('device-a', 'Hello', callerId, cancelled.signal), { message: error });
    assert.equal(attempts, 1);
  }
});
