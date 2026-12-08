import assert from 'node:assert/strict';
import { mkdtemp, readFile, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { Client } from '@modelcontextprotocol/sdk/client/index.js';
import { InMemoryTransport } from '@modelcontextprotocol/sdk/inMemory.js';
import { createPhoneDiagnosticsServer } from '../scripts/phone-diagnostics-mcp.mjs';
import { startPhoneShellEndpoint } from '../src/connector/phone-shell-endpoint.ts';
import { PhoneShell } from '../src/connector/phone-shell.ts';

test('diagnostics use the selected phone and show denial, nonzero exits and truncation', async t => {
  const dir = await mkdtemp(join(tmpdir(), 'aianywhere-diagnostics-'));
  const path = join(dir, 'phone-shell.json');
  const peer = { deviceId: 'test-phone', channelId: 'local', clientId: 'android' };
  const requests = [];
  let simulatedResult = { status: 'rejected' };
  const shell = new PhoneShell(() => true, (target, event, request) => {
    if (event === 'phone.shell.request') {
      assert.equal(target.deviceId, peer.deviceId);
      requests.push(request);
      queueMicrotask(() => shell.dispatch('phone.shell.result', { requestId: request.requestId, ...simulatedResult }, peer));
    }
    return true;
  });
  const bridge = await startPhoneShellEndpoint(shell, path);
  const server = createPhoneDiagnosticsServer(async () => JSON.parse(await readFile(path, 'utf8')));
  const client = new Client({ name: 'diagnostics-test', version: '1' });
  const [left, right] = InMemoryTransport.createLinkedPair();
  t.after(async () => { await client.close(); await server.close(); await bridge.close(); await rm(dir, { recursive: true }); });
  await Promise.all([server.connect(left), client.connect(right)]);
  const call = (name, args = {}) => client.callTool({ name, arguments: args });
  const payload = result => JSON.parse(result.content[0].text);
  assert.deepEqual((await client.listTools()).tools.map(tool => tool.name).sort(), ['diagnose_phone', 'list_phones']);
  const diagnosticTool = (await client.listTools()).tools.find(tool => tool.name === 'diagnose_phone');
  assert.equal(diagnosticTool.inputSchema.properties.diagnosticNonce.pattern, '^[a-f0-9]{32}$');
  assert.deepEqual(payload(await call('list_phones')), { devices: [] });
  const waiting = call('list_phones', { waitSeconds: 2 });
  const enable = setTimeout(() => shell.dispatch('phone.shell.enable', { label: 'Fixture' }, peer), 100);
  t.after(() => clearTimeout(enable));
  const { devices: [device] } = payload(await waiting);
  assert.equal(device.deviceId, peer.deviceId);
  const check = (name, extra = {}) => call('diagnose_phone', { deviceId: device.deviceId, check: name, ...extra });
  assert.equal((await check('other')).isError, true);
  assert.equal((await check('mika', { command: 'unexpected' })).isError, true);
  assert.equal((await check('memory', { deviceId: 'offline' })).isError, true);
  assert.equal(requests.length, 0);
  const rejected = await check('battery');
  assert.equal(rejected.isError, true);
  assert.equal(payload(rejected).status, 'rejected');
  assert.equal(requests.length, 1);
  simulatedResult = { status: 'completed', exitCode: 1, output: 'no sample' };
  assert.equal((await check('thermal')).isError, true);
  simulatedResult = { status: 'completed', exitCode: 0, output: 'sample', truncated: true };
  for (const [name, root] of [['battery', true], ['thermal', true], ['memory', false], ['storage', false], ['mika', true]]) {
    const result = await check(name);
    assert.equal(result.isError, false);
    assert.equal(payload(result).truncated, true);
    assert.equal(payload(result).requestedPrivilege, root ? 'root' : 'app');
    assert.equal(requests.at(-1).root, root);
    assert.equal(requests.at(-1).diagnosticNonce, undefined);
  }
  const diagnosticNonce = '1234567890abcdef1234567890abcdef';
  const beforeRejected = requests.length;
  assert.equal((await check('mika', { diagnosticNonce })).isError, true);
  assert.equal((await check('memory', { diagnosticNonce: 'guess' })).isError, true);
  assert.equal(requests.length, beforeRejected);
  for (const [name, command] of [['memory', 'cat /proc/meminfo'], ['storage', 'df -k /data'], ['battery', 'dumpsys battery'], ['thermal', 'dumpsys thermalservice']]) {
    const result = await check(name, { diagnosticNonce });
    assert.equal(result.isError, false);
    assert.equal(requests.at(-1).diagnosticNonce, diagnosticNonce);
    assert.equal(requests.at(-1).command, command);
  }
  simulatedResult = { status: 'rejected', output: 'Diagnostic session expired. No command ran.' };
  assert.equal((await check('battery', { diagnosticNonce })).isError, true);
  assert.deepEqual(payload(await call('list_phones')), { devices: [{ deviceId: peer.deviceId, label: 'Fixture' }] });
});
