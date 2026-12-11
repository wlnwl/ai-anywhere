import { useEffect, useState, type ReactNode } from 'react';
import { elapsedLabel } from './live-activity';
import type { CollabTask, RoomReplyMilestone } from '../../src/shared/collaboration';
import { roomReplyAuthorId } from '../../src/shared/room-reply-palette';
import { dateLocale, t } from './i18n';

const clock = new Intl.DateTimeFormat(dateLocale, { hour: '2-digit', minute: '2-digit', second: '2-digit' });

// Use the recorded invitation, including the direct tasks of older room histories.
// Agent-to-agent calls are displayed in the thread but are not new invitations from the user.
export function RoomThreadReceipt({ targets, replies }: { targets: readonly string[]; replies: readonly CollabTask[] }) {
  const direct = new Map(replies.filter(task => !task.roomParentTaskId && !task.roomReturnForTaskId)
    .map(task => [roomReplyAuthorId(task), task]));
  const ids = new Set([...targets, ...direct.keys()]);
  if (!ids.size) return null;
  const completed = [...direct.values()].filter(task => task.status === 'completed').length;
  const pending = [...direct.values()].filter(task => task.status !== 'completed');
  const count = `${completed}/${ids.size}`;
  const states = pending.map(task => {
    const name = task.roomAgentName || task.targetDeviceId || task.deviceId || 'Agent';
    if (task.status === 'failed') return t(`${name} 回复失败`, `${name} failed`);
    if (task.status === 'cancelled') return t(`${name} 已取消`, `${name} cancelled`);
    if (task.approval?.decision === null) return t(`${name} 待审批`, `${name} needs approval`);
    return task.status === 'running' ? t(`${name} 回复中`, `${name} replying`) : t(`${name} 排队中`, `${name} queued`);
  });
  return <p className="room-thread-receipt">
    <strong>{t(`已回复 ${count}`, `${count} replied`)}</strong>
    {states.length > 0 && <span>{states.join(t('、', ', '))}</span>}
  </p>;
}

function label(kind: RoomReplyMilestone) {
  switch (kind) {
    case 'received': return t('节点已接收', 'Worker received the request');
    case 'started': return t('智能体已开始执行', 'Agent started');
    case 'tool': return t('已调用工具', 'Tool invoked');
    case 'testing': return t('已启动测试或检查', 'Test or check started');
    case 'reply': return t('已收到首段回复', 'First reply received');
  }
}

export function RoomReplyProgress({ task, sentAt, clientSentAt, canApproveRoomTools, detailLabel, children }: {
  task: CollabTask; sentAt: number; clientSentAt?: number; canApproveRoomTools?: boolean; detailLabel?: string; children?: ReactNode;
}) {
  const progress = task.roomProgress;
  const ended = ['completed', 'failed', 'cancelled'].includes(task.status);
  const finalLabel = task.status === 'completed' ? t('回复完成', 'Reply completed')
    : task.status === 'cancelled' ? t('已取消', 'Cancelled') : t('回复失败', 'Reply failed');
  const last = progress?.events.at(-1);
  const approvalLabel = canApproveRoomTools === false ? t('等待管理员批准工具', 'Waiting for the team owner to approve the tool')
    : t('等待你批准', 'Awaiting approval');
  const status = ended ? finalLabel : task.approval?.decision === null ? approvalLabel
    : task.status === 'queued' ? t('等待节点领取', 'Waiting for worker')
    : last ? label(last.kind) : t('任务已分配给节点', 'Assigned to worker');
  const [expanded, setExpanded] = useState(false);
  const [now, setNow] = useState(0);
  useEffect(() => {
    if (ended || !expanded) return;
    const timer = window.setInterval(() => setNow(Date.now()), 1000);
    return () => window.clearInterval(timer);
  }, [ended, expanded]);
  const steps = [
    { text: t('中继收到消息', 'Message reached relay'), at: sentAt },
    ...(progress ? [{ text: t('任务分配给节点', 'Assigned to worker'), at: progress.claimedAt },
      ...progress.events.map(event => ({ text: label(event.kind), at: event.at }))] : []),
    ...(ended ? [{ text: finalLabel, at: task.updatedAt }] : []),
  ];
  return <details className="room-reply-progress" onToggle={event => {
    setExpanded(event.currentTarget.open);
    if (event.currentTarget.open) setNow(Date.now());
  }}>
    <summary>{detailLabel ?? (ended && task.status !== 'cancelled' ? t('查看回复耗时', 'Reply timing') : status)}</summary>
    {children}
    {expanded && !ended && <p>{t('距发送', 'Time since sending')} {elapsedLabel(sentAt, now)}</p>}
    <ol>{clientSentAt && <li><span>{t('发送设备时间', 'Sent on device')}</span>
      <time dateTime={new Date(clientSentAt).toISOString()}>{clock.format(clientSentAt)}</time></li>}
    {steps.map(step => <li key={step.text}><span>{step.text}</span>
      <time dateTime={new Date(step.at).toISOString()}>{clock.format(step.at)}</time>
      <span>+{((Math.max(0, step.at - sentAt)) / 1000).toFixed(1)} s</span></li>)}</ol>
  </details>;
}
