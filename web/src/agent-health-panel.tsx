import { useEffect, useRef, useState } from 'react';
import type { AgentHealth, AgentCondition } from '../../src/shared/agent-health';
import { t, dateLocale } from './i18n';
import type { RoomAttachmentRequest } from './room-attachments';
import './agent-health.css';

const labels: Record<AgentCondition, string> = {
  connected: t('节点在线', 'Connected'), unknown: t('尚未验证', 'Not checked'), healthy: t('可用', 'Available'),
  expiring: t('登录即将到期', 'Sign-in expiring'), login: t('需要重新登录', 'Sign in again'), quota: t('额度不足', 'Quota exhausted'),
  limited: t('限流中', 'Rate limited'), offline: t('离线', 'Offline'), busy: t('使用中', 'Busy'),
  unavailable: t('服务不可用', 'Unavailable'), binding: t('绑定已变更', 'Check binding'), disabled: t('已停用', 'Disabled'),
  uncertain: t('送达待核对', 'Delivery unconfirmed'),
};

const clock = new Intl.DateTimeFormat(dateLocale, { month: 'numeric', day: 'numeric', hour: '2-digit', minute: '2-digit' });
const needsAttention = (s: AgentCondition) => !['healthy','busy','connected','unknown','disabled'].includes(s);

type Route = { id: string; name: string; roomName?: string; online?: boolean; lastSeenAt?: number; runtime?: string; host?: string };
type Props = { checks: AgentHealth[]; catalog: Route[]; owner: boolean; online: boolean; request: RoomAttachmentRequest;
  openSettings: (native: boolean) => void; close: () => void };

export default function AgentHealthPanel({ checks, catalog, owner, online, request, openSettings, close }: Props) {
  const modal = useRef<HTMLDialogElement>(null);
  const [running, setRunning] = useState('');
  const [message, setMessage] = useState('');
  const [attention, setAttention] = useState(false);
  const [result, setResult] = useState<AgentHealth>();
  useEffect(() => {
    const el = modal.current!;
    el.showModal();
    return () => el.close();
  }, []);
  const rows = catalog.map(route => {
    const stored = checks.find(c => c.id === route.id);
    const check: AgentHealth = stored ? (result?.id === route.id && (result.checkedAt ?? 0) > (stored.checkedAt ?? 0)
      ? { ...result, probe: stored.probe } : stored)
      : { id: route.id, failures: 0, state: !route.online ? 'offline' : route.id.startsWith('api:') ? 'unknown' : 'connected' };
    return { route, check };
  }).sort((a,b) => Number(needsAttention(b.check.state)) - Number(needsAttention(a.check.state)));
  const issues = rows.filter(({ check }) => needsAttention(check.state));
  async function probe(route: Route) {
    setRunning(route.id); setMessage('');
    try {
      const row = await request<AgentHealth>('agent.probe', { id: route.id });
      setResult(row); setMessage((route.roomName ?? route.name) + ' · ' + labels[row.state]);
    } catch (e) {
      const code = e instanceof Error ? e.message : String(e);
      setMessage(code === 'agent_channel_busy' ? t('节点正在处理请求，请稍后检查。', 'Busy. Check again later.')
        : code === 'agent_probe_upgrade_required' ? t('此设备需要更新 BotArk 原生服务。', 'Update the native BotArk host.')
        : code === 'agent_probe_model_missing' ? t('模型列表没有当前模型，请核对配置。', 'Configured model not returned. Check its name.')
        : t('无法读取状态。请检查通道设置或查看最近一次回复。', 'Check the channel settings or the most recent reply.'));
    } finally { setRunning(''); }
  }
  return <dialog ref={modal} className="agent-health-sheet" aria-label={t('Agent 健康中心', 'Agent health')} onCancel={close}>
    <header><div><h2>{t('Agent 健康中心', 'Agent health')}</h2>
      <p>{t('检查账号和模型列表，不发送聊天消息。节点在线仅代表连接正常。', 'Checks accounts and model lists without sending a chat. Connected indicates transport only.')}</p></div>
      <button aria-label={t('关闭', 'Close')} onClick={close}>×</button></header>
    <nav><button aria-pressed={!attention} onClick={() => setAttention(false)}>{t('全部', 'All')} {rows.length}</button>
      <button aria-pressed={attention} onClick={() => setAttention(true)}>{t('需关注', 'Attention')} {issues.length}</button></nav>
    {!!message && <p role="status">{message}</p>}
    <ul>{(attention ? issues : rows).map(({ route, check: c }) => {
      const native = route.runtime?.startsWith('botark-') === true;
      return <li key={route.id} data-state={c.state}>
        <div className="agent-health-name"><strong>{route.roomName ?? route.name}</strong>
          <span>{labels[c.state]}</span></div>
        <p>{[route.runtime, c.state === 'offline' && route.lastSeenAt && t('最后在线 ', 'Last online ') + clock.format(route.lastSeenAt),
          c.checkedAt && t('检查于 ', 'Checked ') + clock.format(c.checkedAt),
          c.latencyMs != null && c.latencyMs + ' ms', c.lastSuccess && t('最近成功 ', 'Last reply ') + clock.format(c.lastSuccess),
          c.expiresAt && t('到期 ', 'Expires ') + clock.format(c.expiresAt), c.failures > 0 && t('连续失败 ', 'Failures ') + c.failures,
          c.blockedUntil && t('暂停派发至 ', 'Paused until ') + clock.format(c.blockedUntil),
          c.nextProbeAt && c.failures > 0 && c.nextProbeAt > Date.now() && c.nextProbeAt !== c.blockedUntil &&
            t('最早复查 ', 'Recheck from ') + clock.format(c.nextProbeAt)].filter(Boolean).join(' · ')}</p>
        {c.state === 'offline' && !route.id.startsWith('api:') && <p>{t('托管任务可由项目已授权的候补接管，直聊仍等待原设备。', 'Managed work can use authorized backups. Direct chats wait for this device.')}</p>}
        {c.state === 'login' && <p>{native ? t('在对应设备的 BotArk 中完成登录，再点检查。', 'Sign in on the BotArk host, then check again.')
          : t('检查服务商授权和通道密钥。', 'Review provider access and the configured key.')}</p>}
        {owner && c.probe && <button disabled={!online || !!running || c.state === 'busy'} onClick={() => void probe(route)}>
          {running === route.id ? t('检查中…', 'Checking…') : t('立即检查', 'Check now')}</button>}
        {owner && route.id.startsWith('api:') && needsAttention(c.state) && <button onClick={() => openSettings(native)}>
          {native ? t('管理 BotArk', 'Manage BotArk') : t('通道设置', 'Channel settings')}</button>}
      </li>;
    })}</ul>
    {!(attention ? issues : rows).length && <p>{attention ? t('没有需要处理的异常。', 'Nothing needs attention.') : t('还没有接入节点。', 'No connected agents.')}</p>}
  </dialog>;
}
