import { useEffect, useRef, useState } from 'react';
import type { CollabProject } from '../../src/shared/collaboration';
import { t } from './i18n';

type Props = { request<T>(action: string, payload: Record<string, unknown>): Promise<T>; viewerId?: string; projects: CollabProject[] };
const labels = { approval:t('需要审批','Approval'), input:t('需要确认','Input requested'),
  failed:t('任务受阻','Blocked'), completed:t('任务完成','Completed') };
type Updates = {publicKey:string; subscribed:boolean; seq:number;
  events:Array<{seq:number;projectId:string;at:number;kind:keyof typeof labels}>};
const scope = '/ai-task-notifications/';
const supported = () => typeof window !== 'undefined' && window.isSecureContext && 'Notification' in window &&
  'PushManager' in window && 'serviceWorker' in navigator;
async function activeRegistration() {
  const reg = await navigator.serviceWorker.register('/ai-task-push.js',{scope});
  const installing = reg.installing || reg.waiting;
  if (!reg.active && installing) await new Promise<void>((resolve,reject)=>{
    const ready = () => {
      if (installing.state === 'activated') resolve();
      else if (installing.state === 'redundant') reject(new Error('registration failed'));
    };
    installing.addEventListener('statechange',ready);
    ready();
  });
  return reg;
}
export function TaskPush({request, viewerId, projects}: Props) {
  const [info, setInfo]=useState<Updates>();
  const [busy,setBusy]=useState(false);
  const [error,setError]=useState('');
  const [opened,setOpened]=useState(false);
  const root=useRef<HTMLDivElement>(null);
  const fail=t('未能启用推送，请检查系统通知权限和浏览器推送服务。','Check browser permissions and your push service.');
  useEffect(()=>{
    const box=root.current?.closest('details');
    if (!box) return;
    const update=()=>setOpened(box.open);
    update();
    box.addEventListener('toggle',update);
    return ()=>box.removeEventListener('toggle',update);
  },[]);
  useEffect(()=>{
    if (!opened || !viewerId) return;
    let stale=false;
    request<Updates>('collab.alertList',{}).then(value=>{
      if (!stale) {setInfo(value);setError('');}
    },()=>{if (!stale) setError(t('暂时无法获取提醒。','Alerts unavailable.'));});
    return ()=>{stale=true;};
  },[opened,request,viewerId,projects]);
  async function toggle() {
    if (!info || busy) return;
    setBusy(true);setError('');
    try {
      if (info.subscribed) {
        await request('collab.alertDisable',{});
        setInfo({...info,subscribed:false});
        const reg=await navigator.serviceWorker.getRegistration(scope);
        if (reg?.scope===new URL(scope,location.origin).href) await (await reg.pushManager.getSubscription())?.unsubscribe();
      } else {
        if ((await Notification.requestPermission())!=='granted') throw new Error();
        const reg=await activeRegistration();
        const key=Uint8Array.from(atob(info.publicKey.replace(/-/g,'+').replace(/_/g,'/')),c=>c.charCodeAt(0));
        const prior=await reg.pushManager.getSubscription();
        if (prior?.options.applicationServerKey && new Uint8Array(prior.options.applicationServerKey).toString()!==key.toString())
          await prior.unsubscribe();
        const subscription=await reg.pushManager.subscribe({userVisibleOnly:true,applicationServerKey:key});
        await request('collab.alertRegister',{endpoint:subscription.endpoint});
        setInfo({...info,subscribed:true});
      }
    } catch { setError(fail); } finally {setBusy(false);}
  }
  return <div ref={root} className="task-alerts">
    {supported() ? <button type="button" onClick={toggle} disabled={busy || !info}>
      {info?.subscribed ? t('关闭浏览器推送','Disable push') : t('开启浏览器推送','Enable push')}</button>
      : <span>{t('当前浏览器不支持推送，可在这里查看错过的提醒。','Push unavailable. Check recent events here.')}</span>}
    {error && <span role="status">{error}</span>}
    {info && <span>{t('近期项目提醒 · 锁屏不显示正文','Recent project events · private notifications')}</span>}
    {info?.events.length===0 && <span>{t('暂无新提醒','No recent events')}</span>}
    <div className="task-alert-list">
      {info?.events.slice().reverse().map(event=>{
        const p=projects.find(row=>row.id===event.projectId);
        return p && <div key={event.seq}>
          <time>{new Date(event.at).toLocaleString()}</time> · {p.name} · {labels[event.kind]}
        </div>;
      })}
    </div>
  </div>;
}
