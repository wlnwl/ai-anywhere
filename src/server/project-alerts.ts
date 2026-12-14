import { createHash, createPrivateKey, generateKeyPairSync, randomBytes, sign } from 'node:crypto';
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname } from 'node:path';
import type { IncomingMessage, ServerResponse } from 'node:http';
import type { CollabProject } from '../shared/collaboration.js';
import type { TeamSession } from './team-accounts.js';
import { replaceFileSync } from './replace-file.js';

type Kind = 'completed' | 'failed' | 'approval' | 'input';
type Event = { seq: number; projectId: string; kind: Kind; at: number };
type Client = { actor: TeamSession; key: string; digest?: string; endpoint?: string };
type Store = { privateKey?: string; serial: number; events: Event[]; clients: Client[] };
const hash = (s: string) => createHash('sha256').update(s).digest('hex');
const encode = (json: unknown) => Buffer.from(JSON.stringify(json)).toString('base64url');

function changes(projects: readonly CollabProject[]) {
  const entries = new Map<string, { projectId: string; kind: Kind; at: number }>();
  for (const project of projects) {
    const projectId = project.id;
    for (const pub of project.publications ?? []) {
      if (pub.status === 'proposed' && !pub.archivedAt)
        entries.set(projectId + ':plan:' + pub.id + ':' + pub.revision, { projectId, kind:'input', at:pub.createdAt });
    }
    for (const t of project.tasks) {
      let kind: Kind | undefined;
      if (t.status === 'queued' || t.status === 'running') {
        if (t.approval?.decision === null) kind = 'approval';
        else if (t.roomManaged?.activity?.warning || t.roomManaged?.queueIssue === 'offline') kind = 'input';
        else if ((t.decisionGate && !t.decisionGate.releasedAt) || t.workerEvents?.some(e => !e.repliedAt)) kind = 'input';
      } else if (t.roomManaged) {
        if (t.roomManaged.phase === 'summary') {
          if (t.status === 'completed' && t.roomManaged.verdict === 'passed') kind = 'completed';
          else if (t.status === 'failed' || t.roomManaged.verdict === 'blocked') kind = 'failed';
        } else if (t.result === 'collab_managed_budget_reached' || t.roomDispatchIssue || (t.roomManaged.phase === 'office' && t.status === 'failed')) kind = 'failed';
      } else if (!t.roomMessageId || t.roomReturnForTaskId) {
        if (t.status === 'failed' || t.status === 'completed') kind = t.status;
      }
      if (kind) entries.set(projectId + ':' + t.id + ':' + kind, { projectId, kind, at:t.updatedAt });
    }
  }
  return entries;
}

export function pushEndpoint(value: unknown) {
  if (typeof value !== 'string' || value.length > 4096) throw new Error('alert_endpoint_invalid');
  const url = new URL(value);
  const ok = ['fcm.googleapis.com','updates.push.services.mozilla.com','web.push.apple.com'].includes(url.hostname)
    || url.hostname.endsWith('.notify.windows.com') || url.hostname.endsWith('.push.apple.com');
  if (!ok || url.protocol !== 'https:' || url.username || url.password || url.port || url.hash || url.pathname.length < 4)
    throw new Error('alert_endpoint_invalid');
  return url.href;
}

// RFC 8292 VAPID. A wakeup carries no title, message, project identifier or file data.
export function wakeHeaders(endpoint: string, pem: string) {
  const key = createPrivateKey(pem);
  const header = encode({typ:'JWT',alg:'ES256'});
  const body = encode({aud:new URL(endpoint).origin, exp:Math.floor(Date.now()/1000)+3600,
    sub:'https://github.com/wlnwl/ai-anywhere'});
  const token = header + '.' + body;
  const signature = sign('sha256', Buffer.from(token), {key,dsaEncoding:'ieee-p1363'}).toString('base64url');
  return { TTL:'86400', Topic:'aia-project', Authorization:'vapid t='+token+'.'+signature+', k='+publicPart(pem) };
}
function publicPart(pem: string) {
  const {x,y} = createPrivateKey(pem).export({format:'jwk'});
  return Buffer.concat([Buffer.from([4]),Buffer.from(x!,'base64url'),Buffer.from(y!,'base64url')]).toString('base64url');
}

export class ProjectAlerts {
  private store: Store;
  private active: ReturnType<typeof changes>;
  private listeners = new Set<() => void>();
  constructor(private path: string | null, projects: readonly CollabProject[],
      private allowed: (actor: TeamSession, key: string)=>boolean,
      private post: typeof fetch = fetch) {
    this.store = path && existsSync(path) ? JSON.parse(readFileSync(path,'utf8')) : { serial:0, events:[], clients:[] };
    this.active = changes(projects);
  }
  private save() {
    if (!this.path) return;
    mkdirSync(dirname(this.path),{recursive:true,mode:0o700});
    const tmp=this.path+'.'+process.pid+'.tmp';
    writeFileSync(tmp,JSON.stringify(this.store),{mode:0o600});
    replaceFileSync(tmp,this.path);
  }
  private clientKey() {
    if (!this.store.privateKey) {
      this.store.privateKey = generateKeyPairSync('ec',{ namedCurve:'prime256v1' }).privateKey.export({format:'pem',type:'pkcs8'}).toString();
      this.save();
    }
    return publicPart(this.store.privateKey);
  }
  private valid(client: Client) {
    return this.allowed(client.actor,client.key);
  }
  private prune() {
    this.store.clients=this.store.clients.filter(c=>this.valid(c));
  }
  handle(actor: TeamSession, key: string, action:string, payload:Record<string,unknown>) {
    if (!this.allowed(actor,key)) throw new Error('account_forbidden');
    const device = actor.deviceId;
    const current = this.store.clients.find(c=>c.actor.deviceId===device && c.actor.bindingId===actor.bindingId);
    if (action==='collab.alertList') return { events:this.store.events.slice(-50), seq:this.store.serial,
      subscribed: !!current?.endpoint, publicKey:this.clientKey() };
    if (action==='collab.alertRegister') {
      const endpoint = payload.endpoint == null ? undefined : pushEndpoint(payload.endpoint);
      if (endpoint) this.clientKey();
      if (endpoint && this.store.clients.some(c=>c.endpoint===endpoint && c.actor.deviceId!==device && this.valid(c)))
        throw new Error('alert_endpoint_in_use');
      const token=endpoint ? undefined : randomBytes(32).toString('base64url');
      this.prune();
      this.store.clients=this.store.clients.filter(c=>c.actor.deviceId!==device);
      this.store.clients.push({actor,key,...(token ? {digest:hash(token)} : {endpoint})});
      this.save();
      this.wake();
      return {token,seq:this.store.serial};
    }
    if (action==='collab.alertDisable') {
      this.store.clients=this.store.clients.filter(c=>c.actor.deviceId!==device);
      this.save();
      this.wake();
      return {ok:true};
    }
    throw new Error('unsupported_relay_action');
  }
  private async send(client: Client) {
    if (!client.endpoint || !this.store.privateKey || !this.valid(client)) return;
    try {
      const endpoint=pushEndpoint(client.endpoint);
      const r=await this.post(endpoint,{method:'POST',redirect:'error',headers:wakeHeaders(endpoint,this.store.privateKey),
        signal:AbortSignal.timeout(10000)});
      await r.body?.cancel();
      if (r.status===404 || r.status===410) {
        this.store.clients=this.store.clients.filter(c=>c!==client);
        this.save();
      }
    } catch { /* A push service outage must not block durable catch-up. */ }
  }
  update(projects: readonly CollabProject[]) {
    const next=changes(projects);
    const fresh=[...next.entries()].filter(([id])=>!this.active.has(id));
    this.active=next;
    const ids=new Set(projects.map(p=>p.id));
    const before=this.store.events.length;
    this.store.events=this.store.events.filter(e=>ids.has(e.projectId));
    for (const [,event] of fresh) this.store.events.push({...event,seq:++this.store.serial,at:Date.now()});
    if (!fresh.length && before===this.store.events.length) return;
    this.store.events=this.store.events.slice(-256);
    this.prune();
    this.save();
    this.wake();
    if (fresh.length) for (const c of this.store.clients) if (c.endpoint) void this.send(c);
  }
  private wake() { for (const notify of [...this.listeners]) notify(); }
  close() { this.wake(); }
  // This narrowly scoped device credential can read status counts only. It cannot open a workspace.
  poll(req:IncomingMessage,res:ServerResponse) {
    res.setHeader('Cache-Control','private, no-store');
    res.setHeader('Content-Type','application/json');
    const url=new URL(req.url!, 'https://relay.invalid');
    const token=/^Bearer ([a-zA-Z0-9_-]{43})$/.exec(req.headers.authorization??'')?.[1];
    const client=token && this.store.clients.find(c=>c.digest===hash(token));
    if (req.method!=='GET' || !client || !this.valid(client)) {res.writeHead(401).end('{}');return;}
    const since=Number(url.searchParams.get('since')??0);
    if (!Number.isSafeInteger(since) || since<0) {res.writeHead(400).end('{}');return;}
    const respond=()=>{
      if (!this.store.clients.includes(client) || !this.valid(client)) {res.writeHead(401).end('{}');return;}
      const counts={approval:0,input:0,failed:0,completed:0};
      for(const item of this.store.events) if(item.seq>since) counts[item.kind]++;
      res.end(JSON.stringify({seq:this.store.serial,counts}));
    };
    if (since!==this.store.serial || url.searchParams.get('wait')!=='1') {respond();return;}
    if (this.listeners.size>=256) {res.writeHead(429).end('{}');return;}
    const clear=()=>{clearTimeout(timer);this.listeners.delete(ready);};
    const ready=()=>{clear();if (!res.destroyed) respond();};
    const timer=setTimeout(ready,25000);
    this.listeners.add(ready);
    res.on('close',clear);
  }
}
