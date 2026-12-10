import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtemp, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { agyImageTurn } from '../src/connector/phone-model-agy.js';

const server = `const {createInterface} = require('node:readline');
const assert = require('node:assert/strict');
const scenario = process.argv[2];
const send = value => console.log(JSON.stringify({ jsonrpc: '2.0', ...value }));
createInterface({input:process.stdin}).on('line', line => {
  const {id,method,params} = JSON.parse(line);
  const reply = result => send({id,result});
  if (method === 'initialize') {
    assert.deepEqual(params.clientCapabilities,{fs:{readTextFile:false,writeTextFile:false},terminal:false});
    reply({agentCapabilities:{promptCapabilities:{image:scenario !== 'no-image'}}});
  } else if (method === 'session/new') {
    assert.deepEqual(params.mcpServers,[]); reply({sessionId:'s'});
  } else if (method === 'session/set_model') {
    assert.equal(params.modelId,'gemini-4-neon-low'); reply({});
  } else if (method === 'session/set_config_option') {
    assert.deepEqual(params,{sessionId:'s',configId:'mode',value:'plan'});
    reply({configOptions:[{id:'mode',currentValue:'plan'},{id:'model',currentValue: scenario === 'switched' ? 'other' : 'gemini-4-neon'},{id:'thought_level',currentValue:'low'}]});
  } else if (method === 'session/prompt') {
    assert.deepEqual(params.prompt,[{type:'text',text:'Read both markers.'},{type:'image',mimeType:'image/jpeg',data:'first'},{type:'image',mimeType:'image/jpeg',data:'second'}]);
    if (scenario === 'permission') { send({id:99,method:'session/request_permission',params:{sessionId:'s'}}); return; }
    const chunk = (sid,kind,text) => send({method:'session/update',params:{sessionId:sid,update:{sessionUpdate:kind,content:{type:'text',text}}}});
    chunk('unrelated','agent_message_chunk','wrong session');
    chunk('s','agent_thought_chunk','private event');
    chunk('s','agent_message_chunk','OK');
    reply({stopReason:'end_turn'});
  }
});
`;

test('agy inline visual inference enforces capabilities and the selected model', async t => {
  const cwd = await mkdtemp(join(tmpdir(), 'aia-agy-fixture-'));
  const fixture = join(cwd, 'acp.cjs');
  try {
    await writeFile(fixture, server);
    const turn = (scenario: string) => agyImageTurn(process.execPath, [fixture, scenario], cwd, 'gemini-4-neon-low',
      'Read both markers.', ['data:image/jpeg;base64,first', 'data:image/jpeg;base64,second']);
    await t.test('two JPEGs reach the prompt in order and only final text is collected', async () => {
      assert.equal(await turn('ok'), 'OK');
    });
    await t.test('no fallback to text when native images or requested model are unavailable', async () => {
      await assert.rejects(turn('no-image'), /phone_model_media_unsupported/);
      await assert.rejects(turn('switched'), /phone_model_unavailable/);
    });
    await t.test('an unexpected host permission request stops the sample', async () => {
      await assert.rejects(turn('permission'), /phone_model_no_final_text/);
    });
  } finally {
    await rm(cwd, {recursive:true,force:true,maxRetries:3});
  }
});
