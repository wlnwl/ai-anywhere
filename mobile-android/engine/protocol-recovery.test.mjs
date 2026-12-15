import assert from 'node:assert/strict';
import { test } from 'node:test';
import vm from 'node:vm';
import { build } from 'esbuild';
import { fileURLToPath } from 'node:url';

const entry = fileURLToPath(new URL('./protocol.ts', import.meta.url));
const compiled = await build({
  entryPoints: [entry], bundle: true, write: false, format: 'iife', target: 'es2020',
  plugins: [{
    name: 'recovery-test-boundaries',
    setup(builder) {
      builder.onResolve({ filter: /(?:device-auth|pairing-auth|secure-channel-client)$/ }, args => ({ path: args.path, namespace: 'recovery-stub' }));
      builder.onLoad({ filter: /.*/, namespace: 'recovery-stub' }, args => {
        if (args.path.endsWith('secure-channel-client')) return { contents: 'export const BrowserSecureChannel=globalThis.MockChannel;' };
        if (args.path.endsWith('device-auth')) return { contents: `
          export const createDeviceIdentity=()=>({id:'test-client',publicKey:'test-public',privateKey:'test-private'});
          export const createDeviceAuthProof=()=>({id:'test-client',publicKey:'test-public',signature:'test-signature'});
        ` };
        return { contents: `
          export const DEVICE_KEY_AUTH_CONTEXT='test-context';
          export const parseBrowserPairingCredential=()=>({id:'test-pairing',secret:'test-secret'});
          export const browserPairingVerifier=()=>'';
          export const createBrowserPairingProof=()=>'';
        ` };
      });
    },
  }],
});
const bundle = compiled.outputFiles[0].text;

function harness({ autoSelect = false } = {}) {
  const events = [], sockets = [], channels = [], timers = new Map();
  let time = 0, nextTimer = 1, context;
  class Socket {
    static OPEN = 1;
    readyState = 1;
    frames = [];
    constructor(url) { this.url = url; sockets.push(this); }
    send(raw) { this.frames.push(JSON.parse(raw)); }
    addEventListener(type, listener) {
      if (type === 'close') this.closeListener = listener;
    }
    close(code = 1000) { this.readyState = 3; this.onclose?.({ code }); }
    server(frame) { this.onmessage?.({ data: JSON.stringify(frame) }); }
  }
  class Channel {
    frames = [];
    cleared = false;
    ready = false;
    constructor(options) { this.options = options; channels.push(this); }
    start() { this.started = true; return this.options.send({type:'channel.offer', deviceId:this.options.routeDeviceId}); }
    clear() { this.cleared = true; this.ready = false; }
    isReady() { return this.ready; }
    handle(frame) { if(frame.type==='channel.error')this.fail(); }
    sendFrame(frame) { if(!this.ready || this.cleared)return false;this.frames.push(frame);return true; }
    becomeReady() { this.ready = true; this.options.onReady(); }
    fail() { this.ready = false; this.options.onError(); }
    incoming(frame) { this.options.onFrame(frame); }
  }
  context = vm.createContext({
    URL, TextEncoder, AbortController, WebSocket:Socket, MockChannel:Channel,
    setTimeout(fn, delay) { const id=nextTimer++;timers.set(id,{fn,due:time+delay});return id; },
    clearTimeout(id) { timers.delete(id); },
    Native: {
      identity: () => '', saveIdentity() {},
      emit(raw) {
        const event = JSON.parse(raw);events.push(event);
        if(autoSelect && event.type==='devices' && !event.selectedDeviceId && event.devices.length) {
          const first=event.devices[0];context.selectDevice(typeof first==='string'?first:first.id);
        }
      },
    },
  });
  vm.runInContext(bundle, context);
  context.setForeground(true);
  const devices = (ids=['pc'], offline=[]) => ({
    devices:ids,
    environments:[...ids.map(id=>({id,label:id,online:true})),...offline.map(id=>({id,label:id,online:false}))],
  });
  const connect = (origin='https://relay.test/') => {
    context.connect(origin,'');const ws=sockets.at(-1);
    ws.server({type:'auth.ok',...devices()});return ws;
  };
  const advance = ms => {
    const end=time+ms;let iterations=0;
    while(true) {
      const next=[...timers].filter(([,value])=>value.due<=end).sort((a,b)=>a[1].due-b[1].due)[0];
      if(!next)break;if(++iterations>100)throw new Error('unbounded timer loop');
      timers.delete(next[0]);time=next[1].due;next[1].fn();
    }
    time=end;
  };
  return { context,events,sockets,channels,timers,devices,connect,advance };
}

test('screenshot transfer reads bounded chunks into one attachment frame and rejects stale or incomplete drafts',()=>{
  const h=harness();h.connect();h.context.selectDevice('pc');h.channels[0].becomeReady();
  const bytes=Buffer.alloc(100000,173), offsets=[];
  h.context.Native.imageChunk=(id,offset)=>{
    offsets.push(offset);return id==='photo' ? bytes.subarray(offset,offset+48*1024).toString('base64') : '';
  };
  h.context.request('photo','attachment.upload',{name:'shot.png',size:bytes.length,mimeType:'image/png'});
  assert.deepEqual(offsets,[0,49152,98304]);
  assert.deepEqual(Buffer.from(h.channels[0].frames.at(-1).payload.data,'base64'),bytes);
  const count=h.channels[0].frames.length;
  h.context.request('removed','attachment.upload',{name:'shot.png',size:17,mimeType:'image/png'});
  assert.equal(h.channels[0].frames.length,count);
  assert.ok(h.events.some(e=>e.type==='requestFailed'&&e.requestId==='removed'));
});

test('direct chat uses the uploaded image path on legacy connectors and keeps native vision on capable ones', () => {
  const h = harness();
  h.connect();
  h.context.selectDevice('pc');
  const channel = h.channels[0];
  channel.becomeReady();
  const path = 'C:/qa/files/diagram&notes.png';
  const text = 'What does the diagram show?';

  h.context.request('legacy-image', 'turn.start', { threadId: 'existing', text, imageReference: { path, name: 'diagram.png' } });
  const legacy = channel.frames.at(-1).payload;
  assert.deepEqual(Object.keys(legacy).sort(), ['text', 'threadId']);
  assert.equal(legacy.threadId, 'existing');
  assert.ok(legacy.text.includes('## diagram.png: ' + path));
  assert.ok(legacy.text.includes('## My request:\n' + text));
  assert.ok(legacy.text.includes('path="C:/qa/files/diagram&amp;notes.png"'));

  h.context.request('native-image', 'turn.start', { threadId: 'existing', text, image: { path } });
  const native = channel.frames.at(-1).payload;
  assert.equal(native.text, text);
  assert.deepEqual(native.image, { path });
  assert.equal(native.allowDesktopTextFallback, undefined);
});

test('direct chat transfers document bytes in bounded chunks and references only the host receipt', async () => {
  const h = harness();
  h.connect();
  h.context.selectDevice('pc');
  const channel = h.channels[0];
  channel.becomeReady();
  const bytes = Buffer.alloc(300000, 0xab);
  const chunkSize = 256 * 1024;
  h.context.Native.imageChunk = (id, offset) => {
    assert.equal(id, 'doc');
    return bytes.subarray(offset, offset + chunkSize).toString('base64');
  };
  const next = async (action, respond) => {
    await new Promise(resolve => setImmediate(resolve));
    const frame = channel.frames.at(-1);
    assert.equal(frame.action, action);
    const data = respond(frame.payload);
    channel.incoming({ type: 'response', requestId: frame.requestId, ok: true, data });
  };
  h.context.request('doc', 'attachment.file.upload', { name: 'review.pdf', size: bytes.length, caption: 'Read this' });
  await next('connector.status', () => ({ capabilities: { fileUpload: true } }));
  await next('file.upload.begin', payload => {
    assert.equal(payload.name, 'review.pdf');
    assert.equal(payload.size, bytes.length);
    assert.equal(payload.path, undefined);
    return { uploadId: 'issued-id', chunkBytes: chunkSize };
  });
  for (let offset = 0; offset < bytes.length; offset += chunkSize) {
    await next('file.upload.chunk', payload => {
      assert.equal(payload.uploadId, 'issued-id');
      assert.equal(payload.offset, offset);
      const slice = bytes.subarray(offset, offset + chunkSize);
      assert.deepEqual(Buffer.from(payload.data, 'base64'), slice);
      return { nextOffset: offset + slice.length };
    });
  }
  const receipt = { name: 'review.pdf', path: '/tmp/host/random-review.pdf', size: bytes.length, sha256: 'a'.repeat(64) };
  await next('file.upload.complete', payload => {
    assert.equal(payload.uploadId, 'issued-id');
    return receipt;
  });
  await new Promise(resolve => setImmediate(resolve));
  const result = h.events.find(event => event.frame?.requestId === 'doc');
  assert.equal(result.deviceId, 'pc');
  assert.ok(result.frame.ok);
  assert.ok(result.frame.data.turnText.includes('## review.pdf: ' + receipt.path));
  assert.ok(result.frame.data.visibleText.includes('Read this'));
});

test('restarting a WebView on the same phone uses fresh connector receipt IDs for uploads and model calls', async () => {
  const requests = async (id) => {
    const h = harness();
    const ws = loginForChats(h);
    ws.server({ type: 'presence', ...h.devices(['pc']) });
    h.context.selectDevice('pc');
    const channel = h.channels.at(-1);
    channel.becomeReady();
    h.context.request(id, 'attachment.file.upload', { name: id + '.pdf', size: 21 });
    const status = channel.frames.at(-1);
    channel.incoming({ type: 'response', requestId: status.requestId, ok: true, data: { capabilities: {fileUpload: true} } });
    await new Promise(resolve => setImmediate(resolve));
    const begin = channel.frames.at(-1);
    assert.equal(begin.action, 'file.upload.begin');
    assert.notEqual(begin.requestId, status.requestId);
    h.context.phoneAgentRequest('phoneAgent.complete',
      {channelId:'pc-model:pc', model:'test', payload:{messages:[]}}, 'pa-call-' + id, 'member-a', chatRelay);
    const model = channel.frames.at(-1);
    assert.equal(model.action, 'phoneModel.complete');
    return [begin.requestId, model.requestId];
  };
  const first = await requests('first-native-id');
  const second = await requests('second-native-id');
  assert.notEqual(first[0], second[0]);
  assert.notEqual(first[1], second[1]);
});

test('switching computers during an Android document upload never forwards file bytes to the new computer', async () => {
  const h = harness();
  const ws = h.connect();
  ws.server({ type: 'presence', ...h.devices(['pc','other']) });
  h.context.selectDevice('pc');
  const source = h.channels.at(-1);
  source.becomeReady();
  h.context.request('doc', 'attachment.file.upload', { name: 'report.txt', size: 30, caption: 'Read' });
  const first = source.frames.at(-1);
  assert.equal(first.action, 'connector.status');
  h.context.selectDevice('other');
  const other = h.channels.at(-1);
  other.becomeReady();
  source.incoming({ type: 'response', requestId: first.requestId, ok: true, data: { capabilities: {fileUpload: true} } });
  await new Promise(resolve => setImmediate(resolve));
  assert.ok(h.events.some(event => event.type === 'requestFailed' && event.requestId === 'doc'));
  assert.ok(other.frames.every(frame => !frame.action.startsWith('file.upload.')));
});

const chatRelay = 'https://chat.test';
function loginForChats(h, id = 'member-a', origin = chatRelay) {
  h.context.connect(origin, '');
  const socket = h.sockets.at(-1);
  socket.server({ type: 'auth.ok', teamAuth: { required: true, account: { id, username: 'user' } }, ...h.devices([]) });
  return socket;
}

test('phone model list retries once and still accepts the original response after four seconds', () => {
  const h = harness();
  const ws = loginForChats(h);
  h.context.phoneAgentRequest('phoneAgent.models', {}, 'list', 'member-a', chatRelay);
  const requests = () => ws.frames.filter(frame => frame.action === 'phoneAgent.models');
  const replies = () => h.events.filter(event => event.type === 'phoneAgentResponse');
  h.advance(3999);
  assert.equal(requests().length, 1);
  h.advance(1);
  const [first, retry] = requests();
  assert.equal(requests().length, 2);
  assert.equal(first.requestId, retry.requestId);
  assert.equal(retry.payload.includeComputerModels, true);
  const answer = (request, name) => ws.server({
    type: 'relay.response', requestId: request.requestId, ok: true, data: { accountId: 'member-a', channels: [name] },
  });
  h.advance(1000);
  answer(first, 'original');
  assert.equal(replies().length, 1);
  answer(retry, 'duplicate');
  h.advance(30000);
  assert.deepEqual(replies().map(event => [event.requestId, event.ok, event.data.channels]), [['list', true, ['original']]]);
  assert.equal(requests().length, 2);
});

test('only the model list may retry on timeout, never a completion or an explicit error', () => {
  const h = harness();
  const ws = loginForChats(h);
  const call = (action, id) => h.context.phoneAgentRequest(action, {}, id, 'member-a', chatRelay);
  call('phoneAgent.models', 'denied');
  ws.server({ type: 'relay.response', requestId: ws.frames.at(-1).requestId, ok: false, error: 'account_login_required' });
  call('phoneAgent.models', 'missing');
  call('phoneAgent.complete', 'send');
  h.advance(12000);
  const replies = () => h.events.filter(event => event.type === 'phoneAgentResponse');
  assert.deepEqual(replies().map(event => [event.requestId, event.error]),
    [['denied', 'account_login_required'], ['missing', 'phone_model_list_timeout']]);
  h.advance(130000);
  assert.equal(ws.frames.filter(frame => frame.action === 'phoneAgent.models').length, 3);
  assert.equal(ws.frames.filter(frame => frame.action === 'phoneAgent.complete').length, 1);
  assert.equal(replies().length, 3);
});

test('leaving the app, account, or relay stops the model list retry', () => {
  for (const leave of ['background', 'account', 'relay', 'closed']) {
    const h = harness();
    const ws = loginForChats(h);
    h.context.phoneAgentRequest('phoneAgent.models', {}, 'list', 'member-a', chatRelay);
    if (leave === 'background') h.context.setForeground(false);
    if (leave === 'account') loginForChats(h, 'member-b');
    if (leave === 'relay') loginForChats(h, 'member-a', 'https://another.test');
    if (leave === 'closed') ws.close(1006);
    h.advance(30000);
    assert.equal(h.sockets.flatMap(s => s.frames).filter(f => f.action === 'phoneAgent.models').length, 1, leave);
    assert.equal(h.events.filter(e => e.type === 'phoneAgentResponse' && e.requestId === 'list').length, 1, leave);
  }
});

test('phone model requests reuse the selected secure channel and use another host without changing chats', async () => {
  const h = harness();
  const ws = loginForChats(h);
  ws.server({ type:'presence', ...h.devices(['codex','agy']) });
  h.context.selectDevice('codex');
  const main = h.channels.at(-1);
  main.becomeReady();
  const call = (id, route) => h.context.phoneAgentRequest('phoneAgent.complete',
    {channelId:'pc-model:'+route,model:'test',payload:{messages:[{role:'user',content:'test'}]}}, id, 'member-a', chatRelay);
  const latest = (id) => h.events.find(event=>event.type==='phoneAgentResponse' && event.requestId===id);
  for (const id of ['codex','agy']) {
    call(id, id);
    const target = h.channels.at(-1);
    if(id==='agy') target.becomeReady();
    await new Promise(resolve=>setImmediate(resolve));
    const frame=target.frames.at(-1);
    assert.equal(frame.action,'phoneModel.complete');
    assert.equal(target.options.routeDeviceId,id);
    assert.equal(frame.payload.model,'test');
    assert.equal(target.options.identity.id,'test-client');
    target.incoming({type:'response',requestId:frame.requestId,ok:true,data:{body:{id}}});
    await new Promise(resolve=>setImmediate(resolve));
    assert.equal(latest(id)?.data.body.id,id);
  }
  assert.equal(h.channels.length,2);
  assert.ok(main.isReady());
  assert.ok(ws.frames.every(frame=>frame.action!=='phoneAgent.complete'));
  call('wrong','absent');
  assert.equal(latest('wrong').error,'phone_model_offline');
  call('pending','codex');
  h.context.selectDevice('agy');
  await new Promise(resolve=>setImmediate(resolve));
  assert.equal(latest('pending').error,'phone_model_offline');
});

function inboxSession() {
  const h = harness();
  const ws = h.connect();
  ws.server({ type: 'auth.ok', teamAuth: { account: { id: 'alice' } }, ...h.devices(['pc', 'other']) });
  h.context.selectDevice('pc');
  const pc = h.channels.at(-1);
  pc.becomeReady();
  h.context.refreshTaskInbox();
  const request = (channel = pc) => channel.frames.filter(f => f.requestId?.startsWith('native-task-inbox-')).at(-1);
  const reply = (channel, id, data) => channel.incoming({ type: 'response', requestId: id, ok: true, data });
  const latest = () => h.events.filter(e => e.type === 'taskInbox').at(-1);
  return { h, ws, pc, request, reply, latest };
}

test('Android task inbox restores all active chats across foreground and reconnect, rejecting old device replies', () => {
  const { h, ws, pc, request, reply, latest } = inboxSession();
  const result = rows => ({ sessions: [], taskInbox: { complete: true, rows } });
  const a = { threadId: 'a', title: 'Build', state: 'running' };
  const b = { threadId: 'b', title: 'Review', state: 'approval' };
  assert.equal(latest().status, 'syncing');
  assert.equal(request().action, 'sessions.list');
  assert.ok(request().payload.includeTaskInbox);
  reply(pc, request().requestId, result([a,b]));
  assert.deepEqual(latest().rows,[a,b]);
  assert.equal(latest().teamAccountId,'alice');
  h.context.watchTaskNotifications('b');
  assert.deepEqual([...pc.frames.at(-1).payload.threadIds], ['b','a']);
  h.context.setForeground(false);
  const last = request();
  h.advance(90_000);
  assert.equal(request(), last);
  h.context.setForeground(true);
  assert.deepEqual(latest().rows, []);
  assert.notEqual(request().requestId, last.requestId);
  reply(pc, request().requestId, result([{...a,state:'approval'}]));
  assert.equal(latest().rows[0].state,'approval');
  pc.incoming({type:'event',event:'approval.resolved',payload:{threadId:'a'}});
  h.advance(401);
  const stale = request().requestId;
  ws.close(1006);
  assert.equal(latest().status,'offline');
  h.advance(500);
  h.sockets.at(-1).server({type:'auth.ok',teamAuth:{account:{id:'alice'}},...h.devices(['pc','other'])});
  let current = h.channels.at(-1);
  current.becomeReady();h.context.refreshTaskInbox();
  reply(pc, stale, result([b]));
  assert.equal(latest().status, 'syncing');
  reply(current,request(current).requestId,result([]));
  assert.deepEqual(latest().rows, []);
  h.context.selectDevice('other');
  current = h.channels.at(-1);
  current.becomeReady();h.context.refreshTaskInbox();
  reply(current,request(current).requestId,result([b]));
  assert.equal(latest().deviceId,'other');
  assert.deepEqual(latest().rows,[b]);
});

test('legacy task inbox combines listed activity and global pending approvals without claiming turns, and bounds watch leases', () => {
  const { h, pc, request, reply, latest } = inboxSession();
  const sessions = Array.from({length:6}, (_,i) => ({id:'id'+i,title:'Task '+i,status:i===0?'idle':'active'}));
  sessions.push({id:'restricted',title:'Other workspace',status:'waitingOnApproval',canStartNewSession:false},
    {id:'listed-approval',title:'Paused',status:'waitingOnApproval'});
  h.context.watchTaskNotifications('id5');
  reply(pc, request().requestId, {sessions});
  const pending = request();
  assert.equal(pending.action, 'approval.pending');
  assert.deepEqual(Object.keys(pending.payload), []);
  reply(pc, pending.requestId, { approvals:[{threadId:'id0',summary:'private details'},{threadId:'other-device'}] });
  assert.equal(latest().status,'unavailable');
  assert.equal(latest().reason,'legacy');
  assert.equal(latest().rows.length,7);
  assert.equal(latest().rows[0].state,'approval');
  assert.equal(latest().rows.find(r=>r.threadId==='listed-approval').state,'approval');
  assert.equal(latest().rows.some(r=>r.threadId==='restricted'),false);
  assert.ok(!JSON.stringify(latest()).includes('private details'));
  let lease=pc.frames.at(-1);
  assert.deepEqual([...lease.payload.threadIds],['id5','id0','id1','id2']);
  pc.incoming({type:'response',requestId:lease.requestId,ok:false,error:'notification_watch_limit'});
  assert.equal(pc.frames.at(-1).payload.threadId,'id5');
  pc.incoming({type:'event',event:'desktop.state',payload:{threadId:'id2',status:'active',waitingOnApproval:true}});
  h.advance(400);reply(pc,request().requestId,{sessions});reply(pc,request().requestId,{approvals:[]});
  assert.equal(latest().rows.find(x=>x.threadId==='id2').state,'approval');
  pc.incoming({type:'event',event:'desktop.state',payload:{threadId:'id2',status:'active',waitingOnApproval:false}});
  h.advance(400);reply(pc,request().requestId,{sessions});reply(pc,request().requestId,{approvals:[]});
  assert.equal(latest().rows.find(x=>x.threadId==='id2').state,'running');
});

test('unavailable or interrupted inbox reads cannot show a stale approval as current', () => {
  const { h, pc, request, reply, latest } = inboxSession();
  const b={threadId:'b',title:'Review',state:'approval'};
  reply(pc,request().requestId,{sessions:[],taskInbox:{complete:false,rows:[b]}});
  assert.equal(latest().reason,'partial');
  assert.deepEqual(latest().rows,[b]);
  h.context.refreshTaskInbox();
  const id=request().requestId;
  h.advance(20_000);
  assert.equal(latest().reason,'read_failed');
  assert.deepEqual(latest().rows,[]);
  reply(pc,id,{sessions:[],taskInbox:{complete:true,rows:[b]}});
  assert.deepEqual(latest().rows,[]);
});

test('a failed legacy approval read keeps allowed watches and drops removed or restricted sessions', () => {
  const { h, pc, request, reply, latest } = inboxSession();
  const sessions = [{id:'a',status:'idle'}, {id:'b',status:'active'}, {id:'c',status:'idle'}, {id:'d',status:'idle'}];
  const watch = () => pc.frames.filter(frame => frame.action === 'task.notifications.watch').at(-1).payload;
  h.context.watchTaskNotifications('b');
  reply(pc, request().requestId, {sessions});
  reply(pc, request().requestId, {approvals:[{threadId:'a'}, {threadId:'c'}, {threadId:'d'}]});
  assert.deepEqual([...watch().threadIds], ['b','a','c','d']);
  h.context.refreshTaskInbox();
  reply(pc, request().requestId, {sessions:[sessions[0], sessions[1], {...sessions[2],canStartNewSession:false}, {id:'e',status:'active'}]});
  h.advance(20_000);
  assert.equal(latest().reason,'read_failed');
  assert.deepEqual(latest().rows.map(r=>r.threadId), ['b','e']);
  assert.deepEqual([...(watch().threadIds ?? [])], ['b','a','e']);
  const notice = {type:'event', event:'task.notification',payload:{threadId:'a',kind:'completed',eventId:'done-a'}};
  pc.incoming(notice);
  assert.deepEqual(h.events.at(-1).frame,notice);
  h.context.refreshTaskInbox();
  reply(pc, request().requestId, {sessions:[sessions[0], sessions[1]]});
  reply(pc, request().requestId, {approvals:[]});
  assert.equal(watch().threadId,'b');
});

test('an inbox timeout hides stale counts without dropping other chats from the notification watch', () => {
  const { h, pc, request, reply, latest } = inboxSession();
  const snapshot = rows => ({ sessions: [], taskInbox: { complete: true, rows } });
  const watch = () => pc.frames.filter(frame => frame.action === 'task.notifications.watch').at(-1);
  const notice = { type: 'event', event: 'task.notification',
    payload: { threadId: 'a', kind: 'completed', eventId: 'turn:1' } };
  h.context.watchTaskNotifications('b');
  reply(pc, request().requestId, snapshot([{ threadId: 'a', state: 'running' }]));
  assert.deepEqual([...watch().payload.threadIds], ['b', 'a']);

  h.context.refreshTaskInbox();
  h.advance(20_000);
  assert.equal(latest().status, 'unavailable');
  assert.equal(latest().reason, 'read_failed');
  assert.deepEqual(latest().rows, []);
  h.context.setForeground(false);
  h.advance(15_000);
  assert.deepEqual(Array.from(watch().payload.threadIds ?? []), ['b', 'a']);
  pc.incoming(notice);
  assert.deepEqual(h.events.at(-1).frame, notice);

  h.context.setForeground(true);
  reply(pc, request().requestId, snapshot([]));
  assert.equal(latest().status, 'synced');
  assert.equal(watch().payload.threadId, 'b');
  const before = h.events.length;
  pc.incoming(notice);
  assert.equal(h.events.length, before);
});

test('the foreground inbox keeps live approvals with system notifications off and unsubscribes in the background', () => {
  for (const initiallyEnabled of [false, true]) {
    const { h, pc, request, reply, latest } = inboxSession();
    const watch = () => pc.frames.filter(frame => frame.action === 'task.notifications.watch').at(-1);
    const snapshot = rows => ({ sessions: [], taskInbox: { complete: true, rows } });
    const notice = threadId => ({ type: 'event', event: 'task.notification',
      payload: { threadId, kind: 'approval', eventId: 'approval:1' } });
    if (initiallyEnabled) h.context.watchTaskNotifications('b');
    reply(pc, request().requestId, snapshot([{ threadId: 'a', state: 'running' }]));
    h.context.watchTaskNotifications('');
    assert.equal(watch().payload.threadId, 'a');
    const before = h.events.length;
    pc.incoming(notice('b'));
    assert.equal(h.events.length, before);
    pc.incoming(notice('a'));
    assert.deepEqual(h.events.at(-1).frame, notice('a'));
    const previous = request().requestId;
    h.advance(400);
    assert.notEqual(request().requestId, previous);
    reply(pc, request().requestId, snapshot([{ threadId: 'a', state: 'approval' }, { threadId: 'c', state: 'running' }]));
    assert.equal(latest().rows[0].state, 'approval');
    assert.deepEqual([...watch().payload.threadIds], ['a', 'c']);

    h.context.setForeground(false);
    assert.deepEqual([...watch().payload.threadIds], []);
    const last = watch();
    const paused = h.events.length;
    pc.incoming(notice('c'));
    h.advance(60_000);
    assert.equal(h.events.length, paused);
    assert.equal(watch(), last);
  }
});

test('failed inbox reads cannot extend a watch across background opt-out, channel loss, account or device changes', () => {
  for (const change of ['opt-out', 'disconnect', 'account', 'device']) {
    const { h, ws, pc, request, reply } = inboxSession();
    h.context.watchTaskNotifications('b');
    reply(pc, request().requestId, { sessions: [], taskInbox: { complete: true, rows: [{ threadId: 'a', state: 'approval' }] } });
    h.context.refreshTaskInbox();
    pc.incoming({ type: 'response', requestId: request().requestId, ok: false });
    const watch = () => pc.frames.filter(frame => frame.action === 'task.notifications.watch').at(-1);
    assert.deepEqual(Array.from(watch().payload.threadIds ?? []), ['b', 'a']);

    if (change === 'opt-out') {
      h.context.watchTaskNotifications('');
      assert.equal(watch().payload.threadId, 'a');
      h.context.setForeground(false);
      assert.deepEqual([...watch().payload.threadIds], []);
    } else if (change === 'device') {
      h.context.selectDevice('other');
      h.channels.at(-1).becomeReady();
    } else {
      ws.close(1006);
      h.advance(500);
      h.sockets.at(-1).server({ type: 'auth.ok', teamAuth: { account: { id: change === 'account' ? 'bob' : 'alice' } }, ...h.devices() });
      h.channels.at(-1).becomeReady();
    }
    const current = h.channels.at(-1);
    const before = h.events.length;
    for (const channel of new Set([pc, current])) {
      channel.incoming({ type: 'event', event: 'task.notification', payload: { threadId: 'a', kind: 'approval', eventId: 'approval:1' } });
    }
    assert.equal(h.events.length, before, change);
    const count = current.frames.length;
    h.advance(15_000);
    if (change === 'disconnect') assert.equal(current.frames.at(-1).payload.threadId, 'b');
    else assert.equal(current.frames.length, count, change);
  }
});

test('account direct and shared chats work without any paired desktop and keep their reply routes separate', () => {
  const h = harness(), ws = loginForChats(h);
  const ui = h.context, account = 'member-a';
  assert.equal(h.events.find(event => event.type === 'authenticated').teamAccountId, account);
  ui.directRequest('direct.channels', {}, 'directory', account, chatRelay);
  const directory = ws.frames.at(-1);
  const channels = ['dog', 'dot', 'muse', 'cue'].map((name, i) => ({ id: 'api:' + name, name,
    provider: ['dot', 'botark-dot', 'botark-muse', 'botark-cue'][i] }));
  ws.server({ type: 'relay.response', requestId: directory.requestId, ok: true, data: { accountId: account, channels } });
  assert.deepEqual(h.events.at(-1), { type: 'directResponse', relayOrigin: chatRelay,
    requestId: 'directory', action: 'direct.channels', teamAccountId: account, ok: true, data: { accountId: account, channels } });
  const frames = channels.map(entry => {
    ui.directRequest('direct.history', { channelId: entry.id }, 'read-' + entry.name, account, chatRelay);
    return ws.frames.at(-1);
  });
  ui.researchRequest('collab.list', { projectId: 'group' }, 'projects', account, chatRelay);
  const projects = ws.frames.at(-1);
  for (const [action, payload] of [
    ['collab.createProject', { name: '资料聊天室', createId: 'stable-project-id' }],
    ['collab.saveMemory', { projectId: 'group', kind: 'rule', text: '保留五个预览窗口' }],
    ['collab.deleteMemory', { projectId: 'group', id: 'rule-1', expectedAt: 1234 }],
    ['collab.setFailover', { projectId: 'group', routes: ['pc1','pc2'] }],
    ['collab.setManagedPolicy', { projectId: 'group', policy: { maxReworks: 1, maxParallel: 2, maxMinutes: 60, maxRepeated: 2, diagnostics: true, writeTransfer: false } }],
    ['collab.alertRegister', {}],
    ['collab.alertDisable', {}],
    ['collab.configureMember', { projectId: 'group', deviceId: 'api:dot', workspace: '', enabled: true }],
  ]) {
    ui.researchRequest(action, payload, 'setup', account, chatRelay);
    const request = ws.frames.at(-1);
    assert.equal(request.action, action);
    assert.deepEqual(request.payload, payload);
    ws.server({ type: 'relay.response', requestId: request.requestId, ok: false, error: 'owner_required' });
    assert.equal(h.events.at(-1).error, 'owner_required');
  }
  const group = { projectId: 'group', messageId: 'stable-group-post', text: '资料', targetDeviceIds: ['api:muse'] };
  ui.researchRequest('collab.room.send', group, 'group-post', account, chatRelay);
  assert.deepEqual(ws.frames.at(-1).payload, group);
  ws.server({ type: 'relay.response', requestId: projects.requestId, ok: true, data: { viewerId: account, projects: [] } });
  assert.equal(h.events.at(-1).type, 'researchResponse');
  assert.equal(h.events.at(-1).ok, true);
  for (const frame of frames.reverse()) {
    const channelId = frame.payload.channelId;
    ws.server({ type: 'relay.response', requestId: frame.requestId, ok: true, data: { turns: [{ text: channelId }] } });
    assert.equal(h.events.at(-1).requestId, 'read-' + channelId.slice(4));
    assert.equal(h.events.at(-1).channelId, channelId);
    assert.equal(h.events.at(-1).data.turns[0].text, channelId);
  }
  ws.server({ type: 'direct.changed', channelId: 'api:dog' });
  assert.deepEqual(h.events.at(-1), { type: 'directChanged', relayOrigin: chatRelay, teamAccountId: account, channelId: 'api:dog' });
  ws.server({ type: 'collab.changed' });
  assert.deepEqual(h.events.slice(-2).map(e => [e.type, e.channelId]), [['researchChanged', undefined], ['directChanged', '']]);
  assert.equal(h.channels.length, 0);
});

test('a lost direct send acknowledgement keeps its message ID and reconnect never replays a send', () => {
  const h = harness(), ws = loginForChats(h);
  const payload = { channelId: 'api:dog', text: 'one question', clientMessageId: 'stable-private-post' };
  h.context.directRequest('direct.send', payload, 'send-a', 'member-a', chatRelay);
  const sent = ws.frames.at(-1);
  assert.deepEqual(sent.payload, payload);
  ws.close(1006);
  assert.equal(h.events.find(e => e.requestId === 'send-a').error, 'direct_delivery_unknown');
  h.advance(500);
  const resumed = h.sockets.at(-1);
  resumed.server({ type: 'auth.ok', teamAuth: { required: true, account: { id: 'member-a', username: 'user' } }, ...h.devices([]) });
  assert.equal(resumed.frames.length, 0);
  // A deliberate retry carries the same application-level ID and a fresh transport correlation ID.
  h.context.directRequest('direct.send', payload, 'send-b', 'member-a', chatRelay);
  const retry = resumed.frames.at(-1);
  assert.deepEqual(retry.payload, sent.payload);
  assert.notEqual(retry.requestId, sent.requestId);
  h.advance(20_000);
  assert.equal(h.events.find(e => e.requestId === 'send-b').error, 'direct_delivery_unknown');
  resumed.server({ type: 'relay.response', requestId: retry.requestId, ok: true, data: { turn: {} } });
  assert.equal(h.events.filter(e => e.requestId === 'send-b').length, 1);
});

test('queued Android calls and late replies cannot cross a relay, account, logout or action boundary', () => {
  const h = harness(), first = loginForChats(h);
  const ui = h.context, payload = { channelId: 'api:cue', text: 'private', clientMessageId: 'only-a' };
  ui.directRequest('direct.channels', {}, 'wrong-directory', 'member-a', chatRelay);
  first.server({ type: 'relay.response', requestId: first.frames.at(-1).requestId, ok: true,
    data: { accountId: 'member-b', channels: ['private-name'] } });
  assert.equal(h.events.at(-1).error, 'account_mismatch');
  assert.equal('data' in h.events.at(-1), false);
  ui.directRequest('direct.history', { channelId: 'api:cue' }, 'past', 'member-a', chatRelay);
  const oldRead = first.frames.at(-1);
  const other = loginForChats(h, 'member-b', 'https://other.test');
  first.server({ type: 'relay.response', requestId: oldRead.requestId, ok: true, data: { turns: [{ text: 'private-name' }] } });
  first.server({ type: 'direct.changed', channelId: 'old' });
  ui.directRequest('direct.send', payload, 'wrong-account', 'member-a', 'https://other.test');
  ui.directRequest('direct.send', payload, 'wrong-origin', 'member-b', chatRelay);
  ui.researchRequest('collab.room.send', {}, 'stale-group', 'member-a', chatRelay);
  ui.researchRequest('team.logout', {}, 'bad-action', 'member-b', 'https://other.test');
  ui.directRequest('collab.list', {}, 'wrong-area', 'member-b', 'https://other.test');
  assert.equal(other.frames.length, 0);
  assert.equal(JSON.stringify(h.events).includes('private-name'), false);
  ui.directRequest('direct.send', payload, 'logout-send', 'member-b', 'https://other.test');
  ui.teamSignOut();
  assert.equal(h.events.at(-1).error, 'direct_delivery_unknown');
  other.server({ type: 'direct.changed', channelId: 'old' });
  ui.directRequest('direct.channels', {}, 'signing-out', 'member-b', 'https://other.test');
  assert.equal(other.frames.at(-1).action, 'team.logout');
  assert.equal(h.events.some(e => e.type === 'directChanged' && e.channelId === 'old'), false);
  const unbound = harness(); unbound.connect();
  unbound.context.directRequest('direct.channels', {}, 'pairing-only', '', 'https://relay.test');
  assert.equal(unbound.events.at(-1).error, 'account_login_required');
});

test('connector restart clears stale keys, recovers the selected route and never replays mutation requests',()=>{
  const h=harness(), ws=h.connect();h.context.selectDevice('pc');
  const old=h.channels[0];old.becomeReady();
  h.context.request('send-once','turn.start',{threadId:'thread',text:'example',allowDesktopTextFallback:true});
  assert.equal(old.frames.length,1);
  assert.equal(old.frames[0].payload.allowDesktopTextFallback,true);
  ws.server({type:'presence',...h.devices([],['pc'])});
  assert.equal(old.cleared,true);
  assert.ok(h.events.some(e=>e.type==='disconnected'&&e.scope==='device'));
  h.context.request('offline-send','turn.start',{text:'not sent'});
  assert.ok(h.events.some(e=>e.type==='requestFailed'&&e.requestId==='offline-send'));
  ws.server({type:'presence',...h.devices()});
  assert.equal(h.channels.length,2);
  const recovered=h.channels[1];recovered.becomeReady();
  assert.equal(recovered.frames.length,0,'neither prior nor offline mutation may be replayed');
  h.context.request('fresh-read','session.read',{threadId:'thread'});
  assert.equal(recovered.frames[0].action,'session.read');
  const inventory=h.events.filter(e=>e.type==='devices').at(-1);
  assert.equal(inventory.selectedDeviceId,'pc');assert.equal(inventory.selectedOnline,true);
});

test('paired phone gates device routes until password login, reconnects and can log out',()=>{
  const h=harness();
  h.context.connect('https://relay.invalid/','');
  const ws=h.sockets.at(-1);
  ws.server({type:'auth.ok',teamAuth:{required:true,configured:true,account:null},...h.devices()});
  const prompt=h.events.find(e=>e.type==='teamRequired');
  assert.equal(prompt.setup,false);
  h.context.selectDevice('pc');
  assert.equal(h.channels.length,0);
  h.context.teamSignIn(prompt.connection,'morgan','example-only password');
  const login=ws.frames.at(-1);
  assert.equal(login.action,'team.login');
  ws.server({type:'relay.response',requestId:login.requestId,ok:false,error:'invalid_credentials'});
  assert.equal(h.events.at(-1).type,'teamError');
  h.context.teamSignIn(prompt.connection,'morgan','sample replacement password');
  ws.server({type:'relay.response',requestId:ws.frames.at(-1).requestId,ok:true,data:{ok:true}});
  const resumed=h.sockets.at(-1);
  assert.notEqual(ws,resumed);
  resumed.server({type:'auth.ok',teamAuth:{required:true,configured:true,account:{username:'morgan'}},...h.devices()});
  assert.equal(h.channels.length,1);
  h.context.teamSignIn(prompt.connection,'morgan','stale password');
  assert.equal(resumed.frames.some(f=>f.action==='team.login'),false);
  h.context.teamSignOut();
  assert.equal(resumed.frames.at(-1).action,'team.logout');
  assert.equal(JSON.stringify(h.events).includes('example-only password'),false);
});

test('an empty team offers setup and sends the owner credentials only on user submission',()=>{
  const h=harness();
  h.context.connect('https://relay.invalid/','');
  const ws=h.sockets.at(-1);
  ws.server({type:'auth.ok',teamAuth:{required:true,configured:false,account:null}});
  const prompt=h.events.find(e=>e.type==='teamRequired');
  assert.equal(prompt.setup,true);
  assert.equal(ws.frames.length,0);
  h.context.teamSignIn(prompt.connection,'firstowner','setup-only test password');
  assert.equal(ws.frames.at(-1).action,'team.bootstrap');
});

test('new phones sign in with a signed device key and password, without a pairing credential',()=>{
  const h=harness();
  h.context.connect('https://relay.invalid/','');
  const ws=h.sockets[0], teamAuth={required:true,directLogin:true,configured:true,canBootstrap:false};
  ws.server({type:'auth.challenge',challenge:'fresh',protocol:{version:1},teamAuth});
  assert.equal(ws.frames[0].type,'auth.device');
  assert.equal(ws.frames[0].pairingId,undefined);
  ws.server({type:'auth.ok',teamAuth:{...teamAuth,account:null},devices:[],environments:[]});
  const prompt=h.events.at(-1);
  assert.equal(prompt.type,'teamRequired');assert.equal(prompt.setupPending,false);
  h.context.teamSignIn(prompt.connection,'morgan','sample direct password');
  const login=ws.frames.at(-1);assert.equal(login.action,'team.login');
  ws.server({type:'relay.response',requestId:login.requestId,ok:true});
  const resumed=h.sockets[1];
  resumed.server({type:'auth.challenge',challenge:'next',protocol:{version:1},teamAuth});
  assert.equal(resumed.frames[0].type,'auth.device');assert.equal(resumed.frames.length,1);
  resumed.server({type:'auth.ok',teamAuth:{...teamAuth,account:{username:'morgan'}},...h.devices()});
  assert.ok(h.events.some(e=>e.type==='authenticated'&&e.teamAccount==='morgan'));
  resumed.close(4403);h.advance(500);
  const revoked=h.sockets[2];assert.ok(revoked);
  revoked.server({type:'auth.challenge',challenge:'again',protocol:{version:1},teamAuth});
  revoked.server({type:'auth.ok',teamAuth:{...teamAuth,account:null},devices:[]});
  assert.equal(h.events.at(-1).type,'teamRequired');assert.equal(revoked.frames.length,1);
  assert.equal(JSON.stringify(h.events).includes('sample direct password'),false);
});

test('only trusted devices may offer owner setup on a new direct-login relay',()=>{
  for (const canBootstrap of [false,true]) {
    const h=harness();h.context.connect('https://relay.invalid/','');
    const ws=h.sockets[0];
    ws.server({type:'auth.ok',teamAuth:{required:true,configured:false,directLogin:true,canBootstrap,account:null}});
    const prompt=h.events.at(-1);assert.equal(prompt.type,'teamRequired');
    assert.equal(prompt.setup,canBootstrap);assert.equal(prompt.setupPending,!canBootstrap);
    h.context.teamSignIn(prompt.connection,'owner','sample owner password');
    assert.equal(ws.frames.at(-1)?.action,canBootstrap?'team.bootstrap':undefined);
  }
});

test('failed handshakes retry at most three times, even with repeated online presence',()=>{
  const h=harness(),ws=h.connect();h.context.selectDevice('pc');
  h.channels[0].fail();h.advance(500);assert.equal(h.channels.length,2);
  h.channels[1].fail();h.advance(1000);assert.equal(h.channels.length,3);
  h.channels[2].fail();h.advance(60000);
  for(let i=0;i<10;i++)ws.server({type:'presence',...h.devices()});
  assert.equal(h.channels.length,3);assert.equal(h.timers.size,0);
  assert.ok(h.events.some(e=>e.type==='error'&&e.scope==='device'));
  h.context.selectDevice('pc');assert.equal(h.channels.length,4,'explicit user retry resets the budget');
});

test('missing handshake responses time out with a bounded retry budget',()=>{
  const h=harness();h.connect();h.context.selectDevice('pc');h.advance(60000);
  assert.equal(h.channels.length,3);assert.equal(h.timers.size,0);
  assert.ok(h.channels.every(c=>c.cleared));
});

test('stale channel callbacks cannot render old frames or change current device readiness',()=>{
  const h=harness(),ws=h.connect();ws.server({type:'presence',...h.devices(['pc','other'])});
  h.context.selectDevice('pc');const old=h.channels[0];h.context.selectDevice('other');
  const current=h.channels[1];const before=h.events.length;
  old.becomeReady();old.fail();old.incoming({type:'response',requestId:'old'});
  assert.equal(h.events.length,before);
  current.becomeReady();current.incoming({type:'response',requestId:'new'});
  const event=h.events.at(-1);assert.equal(event.type,'frame');assert.equal(event.deviceId,'other');
  assert.equal(event.frame.requestId,'new');
});

test('opted-in task watch renews on the secure channel in the background, without forwarding its bookkeeping',()=>{
  const h=harness();h.connect();h.context.selectDevice('pc');
  const channel=h.channels[0];channel.becomeReady();h.advance(15_000);
  assert.equal(channel.frames.length,0,'no watch before opt-in');
  h.context.watchTaskNotifications('session-a');
  const first=channel.frames[0];
  assert.equal(first.action,'task.notifications.watch');
  assert.equal(first.payload.threadId,'session-a');
  h.context.watchTaskNotifications('session-a');
  const before=h.events.length;
  channel.incoming({type:'ack',requestId:first.requestId});
  channel.incoming({type:'response',requestId:first.requestId,ok:true});
  assert.equal(h.events.length,before);
  h.context.setForeground(false);
  h.advance(15_000);
  assert.equal(channel.frames.length,2);
  assert.notEqual(channel.frames[1].requestId,first.requestId);
  const event=threadId=>({type:'event',event:'task.notification',payload:{threadId,kind:'completed',eventId:'turn:one'}});
  channel.incoming(event('session-b'));
  assert.equal(h.events.length,before);
  channel.incoming(event('session-a'));
  assert.equal(h.events.at(-1).relayOrigin,'https://relay.test');
  assert.equal(h.events.at(-1).deviceId,'pc');
  h.context.watchTaskNotifications('');
  assert.deepEqual([...channel.frames.at(-1).payload.threadIds],[]);
  channel.incoming(event('session-a'));
  h.advance(60_000);
  assert.equal(h.events.length,before+1);
  assert.equal(channel.frames.length,3);
});

test('task watch survives a transient channel loss and cannot leak across a device or relay switch',()=>{
  const h=harness(),ws=h.connect();
  ws.server({type:'presence',...h.devices(['pc','other'])});h.context.selectDevice('pc');
  const old=h.channels[0];old.becomeReady();h.context.watchTaskNotifications('session-a');
  ws.server({type:'presence',...h.devices(['other'],['pc'])});h.advance(60_000);
  assert.equal(old.frames.length,1);
  ws.server({type:'presence',...h.devices(['pc','other'])});
  const recovered=h.channels[1];recovered.becomeReady();
  assert.equal(recovered.frames[0].payload.threadId,'session-a');
  h.context.selectDevice('other');
  assert.deepEqual([...recovered.frames.at(-1).payload.threadIds],[]);
  const current=h.channels[2];current.becomeReady();h.advance(30_000);
  assert.equal(current.frames.length,0);
  h.context.watchTaskNotifications('session-b');
  const next=h.connect('https://elsewhere.test/');
  assert.deepEqual([...current.frames.at(-1).payload.threadIds],[]);
  const before=h.events.length;
  current.incoming({type:'event',event:'task.notification',payload:{threadId:'session-b'}});
  assert.equal(h.events.length,before);
  h.context.selectDevice('pc');
  h.channels[3].becomeReady();h.advance(30_000);
  assert.equal(h.channels[3].frames.length,0);
  assert.equal(next.url,'wss://elsewhere.test/ws');
});

test('same relay reconnect restores route, a different relay requires selection, old socket errors are ignored',()=>{
  const h=harness(),old=h.connect();h.context.selectDevice('pc');h.channels[0].becomeReady();
  const current=h.connect();assert.equal(h.channels.length,2);
  const before=h.events.length;old.onerror?.();old.server({type:'presence',...h.devices([],['pc'])});
  assert.equal(h.events.length,before);
  h.connect('https://different.test/');assert.equal(h.channels.length,2);
  assert.equal(h.events.filter(e=>e.type==='devices').at(-1).selectedDeviceId,'');
  const last=h.events.length;current.onerror?.();assert.equal(h.events.length,last);
});

test('cancel invalidates delayed retries and ignores late auth success',()=>{
  const h=harness(),ws=h.connect();h.context.selectDevice('pc');h.channels[0].fail();
  h.context.cancelConnection();const before=h.events.length;
  h.advance(60000);ws.server({type:'auth.ok',...h.devices()});ws.onerror?.();
  assert.equal(h.events.length,before);assert.equal(h.channels.length,1);assert.equal(h.timers.size,0);
});

test('offline registered devices are not treated as reachable and healthy presence does not rehandshake',()=>{
  const h=harness(),ws=h.connect();ws.server({type:'presence',...h.devices([],['pc'])});h.context.selectDevice('pc');
  assert.equal(h.channels.length,0);
  ws.server({type:'presence',...h.devices()});assert.equal(h.channels.length,1);h.channels[0].becomeReady();
  for(let i=0;i<10;i++)ws.server({type:'presence',...h.devices()});
  assert.equal(h.channels.length,1);
  assert.equal(h.events.filter(e=>e.type==='devices').at(-1).channelReady,true);
});

test('native startup selection from inventory does not create duplicate handshakes',()=>{
  const h=harness({autoSelect:true});h.connect();assert.equal(h.channels.length,1);
  h.channels[0].becomeReady();assert.equal(h.events.filter(e=>e.type==='ready').length,1);
});

test('relay session expiry reauthenticates with the saved device key and recovers the selected route without replay',()=>{
  const h=harness();h.context.connect('https://relay.test/','single-use-pairing');const ws=h.sockets[0];
  ws.server({type:'auth.challenge',challenge:'first'});
  assert.equal(ws.frames[0].type,'auth.enroll');
  ws.server({type:'auth.ok',...h.devices()});h.context.selectDevice('pc');
  const old=h.channels[0];old.becomeReady();h.context.request('sent','turn.start',{threadId:'thread',text:'send once',allowDesktopTextFallback:true});
  ws.close(4005);
  assert.equal(old.cleared,true);
  const disconnected=h.events.filter(e=>e.type==='disconnected').at(-1);
  assert.equal(disconnected.scope,'relay');assert.equal(disconnected.code,4005);assert.equal(disconnected.retrying,true);
  const cleared=h.events.filter(e=>e.type==='devices').at(-1);
  assert.equal(cleared.relayAuthenticated,false);assert.deepEqual(cleared.devices,[]);
  assert.equal(cleared.selectedOnline,false);assert.equal(cleared.channelReady,false);
  h.advance(500);const retry=h.sockets[1];assert.equal(retry.url,ws.url);
  retry.server({type:'auth.challenge',challenge:'second'});
  assert.equal(retry.frames[0].type,'auth.device');assert.equal('pairingId' in retry.frames[0],false);
  retry.server({type:'auth.ok',...h.devices()});
  const current=h.channels[1];assert.equal(current.options.routeDeviceId,'pc');current.becomeReady();
  assert.deepEqual(current.frames,[]);
  assert.equal(h.events.filter(e=>e.type==='devices').at(-1).relayAuthenticated,true);
  h.context.request('fresh','session.read',{});assert.equal(current.frames[0].requestId,'fresh');
});

test('relay retries wait while the app is in the background, including a scheduled retry',()=>{
  const h=harness(),ws=h.connect();ws.close(1006);
  h.context.setForeground(false);h.advance(60000);assert.equal(h.sockets.length,1);
  h.context.setForeground(true);h.advance(500);assert.equal(h.sockets.length,2);
  h.context.setForeground(false);h.sockets[1].close(1006);
  const disconnected=h.events.filter(e=>e.type==='disconnected').at(-1);
  assert.equal(disconnected.retrying,false);
  h.advance(60000);assert.equal(h.sockets.length,2);
  h.context.setForeground(true);h.advance(1000);assert.equal(h.sockets.length,3);
});

test('transient relay retries back off and stop after five attempts',()=>{
  const h=harness(),ws=h.connect();ws.close(1006);
  for(const [i, delay] of [500,1000,2000,4000,8000].entries()) {
    h.advance(delay-1);assert.equal(h.sockets.length,i+1);
    h.advance(1);assert.equal(h.sockets.length,i+2);h.sockets.at(-1).close(1006);
  }
  h.advance(60000);assert.equal(h.sockets.length,6);assert.equal(h.timers.size,0);
  assert.equal(h.events.filter(e=>e.type==='disconnected').at(-1).retrying,false);
});

test('authentication and approval failures, incomplete pairing, and explicit cancellation never retry',()=>{
  for(const code of [4001,4003,4403,4406,4407,4409,4429]) {
    const h=harness(),ws=h.connect();ws.close(code);h.advance(60000);
    assert.equal(h.sockets.length,1,`close ${code} must not retry`);
  }
  const pairing=harness();pairing.context.connect('https://relay.test/','pending-pairing');
  pairing.sockets[0].close(1006);pairing.advance(60000);assert.equal(pairing.sockets.length,1);
  const cancelled=harness();cancelled.connect().close(4005);cancelled.context.cancelConnection();
  cancelled.advance(60000);assert.equal(cancelled.sockets.length,1);
});

test('selecting a stale device during a relay outage is distinct from a confirmed offline device',()=>{
  const h=harness(),ws=h.connect();ws.close(1006);h.context.selectDevice('pc');
  assert.equal(h.events.at(-1).scope,'relay');assert.doesNotMatch(h.events.at(-1).message,/电脑尚未在线/);
  h.advance(500);h.sockets.at(-1).server({type:'auth.ok',...h.devices([],['pc'])});
  h.context.selectDevice('pc');assert.equal(h.events.at(-1).scope,'device');
  assert.match(h.events.at(-1).message,/电脑尚未在线/);
});
