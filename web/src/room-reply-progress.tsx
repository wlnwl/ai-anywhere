import { useEffect, useState, type ReactNode } from 'react';
import { elapsedLabel } from './live-activity';
import { managedFailure, managedRound, type ManagedRound } from './work-center';
import { threeProvincesShortName } from '../../src/shared/three-provinces';
import type { CollabTask, RoomReplyMilestone } from '../../src/shared/collaboration';
import { roomReplyAuthorId } from '../../src/shared/room-reply-palette';
import { dateLocale, t } from './i18n';

const clock = new Intl.DateTimeFormat(dateLocale, { hour: '2-digit', minute: '2-digit', second: '2-digit' });

export function recoveryLabel(task: CollabTask) {
  const mode = task.roomManaged;
  if (!mode) return '';
  const kind = mode.failureKind && {
    evidence: t('缺少凭据', 'Missing evidence'), tests: t('测试未通过', 'Failed tests'),
    implementation: t('代码需修改', 'Changes needed'), execution: t('执行中断', 'Execution interrupted'),
    review: t('复核异常', 'Review issue'), external: t('等待外部条件', 'External dependency'),
    stalled: task.result === 'collab_managed_budget_reached' ? t('本轮已到时', 'Round timed out') : t('未取得有效进展', 'No progress'),
  }[mode.failureKind];
  const action = mode.recovery && {
    verify: t('仅补验', 'Verify only'), repair: t('修复并复测', 'Fix and retest'),
    retry: t('自动重试', 'Automatic retry'), manual: t('需人工处理', 'Needs attention'),
  }[mode.recovery];
  return [kind, action].filter(Boolean).join(' · ');
}

// The relay can reject an apparent pass when the patch or test evidence is missing.
export function managedVerdict(task: CollabTask) {
  const managed = task.roomManaged;
  if (managed?.phase !== 'acceptance' || !managed.verdict) return;
  const label = { passed: t('验收通过', 'Accepted'), rework: t('退回返工', 'Rework requested'), blocked: t('托管受阻', 'Blocked') };
  return [label[managed.verdict], recoveryLabel(task), managed.reason].filter(Boolean).join(' · ');
}

export function managedRole(task: CollabTask) {
  const managed = task.roomManaged;
  if (!managed) return;
  switch (managed.phase) {
    case 'work':
      if (managed.attempt > 1) return [t(`返工 ${managed.attempt - 1}/${managed.reworkLimit ?? 2}`, `Rework ${managed.attempt - 1}/${managed.reworkLimit ?? 2}`), recoveryLabel(task)].filter(Boolean).join(' · ');
      return task.workspaceEdits ? t('执行 · 独立工作树', 'Work · Isolated worktree') : t('执行 · 只读', 'Work · Read-only');
    case 'acceptance': return t('自动验收', 'Acceptance');
    case 'summary': return managed.systemSummaryCause ? t('系统汇总', 'System summary') : t('汇总', 'Summary');
  }
}

export function managedStatus(task: CollabTask) {
  const managed = task.roomManaged;
  if (!managed || (task.status !== 'queued' && task.status !== 'running')) return;
  if (managed.reconnectingAt != null) return t('连接中断，等待自动恢复', 'Disconnected, waiting to resume');
  if (managed.queueIssue) return {
    capacity: t('等待并行名额', 'Waiting for a worker slot'),
    offline: t('执行节点离线', 'Worker offline'),
    waiting: t('等待可用节点或执行条件', 'Waiting for an eligible worker'),
  }[managed.queueIssue];
  if (task.status !== 'running') return;
  const a = managed.activity;
  if (a) {
    const label = {
      model: t('等待模型回复', 'Waiting for model'), tool: t('执行工具', 'Running tool'),
      build: t('正在编译', 'Building'), download: t('下载依赖', 'Downloading dependencies'),
      test: t('运行测试', 'Running tests'), reply: t('正在输出', 'Responding'),
      approval: t('核对工具权限', 'Checking permissions'), delivery: t('保存执行成果', 'Saving work'),
    }[a.stage];
    const issue = a.warning && {
      stalled: t('长时间没有新进展', 'No recent progress'),
      heartbeat: t('未收到连接器心跳', 'Missing heartbeat'),
      deadline: t('本轮已到时，核对结果中', 'Round timed out, checking results'),
    }[a.warning];
    return [issue, label].filter(Boolean).join(' · ');
  }
  if (managed.phase === 'work' && managed.recovery === 'verify') return t('正在补证', 'Verifying');
  if (managed.phase === 'work') return managed.attempt > 1 ? t('正在返工', 'Reworking') : t('正在执行', 'Executing');
  if (managed.phase === 'acceptance') return t('正在自动验收', 'Checking results');
  if (managed.phase === 'summary') return t('正在汇总', 'Summarizing');
  if (task.roomCourtStage === 'draft') return task.roomCourtRevision ? t('修订中', 'Revising') : t('正在拟案', 'Drafting');
  if (task.roomCourtStage === 'review') return task.roomCourtRevision ? t('复审中', 'Reviewing revision') : t('正在复核', 'Reviewing');
  if (task.roomCourtStage === 'dispatch') return t('正在派工', 'Dispatching');
}

export function managedHeadline(run: ManagedRound) {
  const { focus, accepted, ended } = run;
  if (accepted) return focus.roomManaged?.systemSummaryCause
    ? t('已验收 · 系统汇总', 'Accepted · System summary') : t('已验收并汇总', 'Accepted and summarized');
  if (ended != null) {
    if (focus.status === 'cancelled') return t('已取消', 'Cancelled');
    if (focus.status === 'failed' || focus.roomManaged?.verdict === 'blocked') return t('托管受阻', 'Blocked');
    return t('请查看本轮结果', 'Check this round’s results');
  }
  const operator = focus.roomAgentName && (threeProvincesShortName(focus.roomAgentName) || focus.roomAgentName);
  const status = focus.approval?.decision === null ? t('等待审批', 'Approval needed')
    : managedStatus(focus) ?? t('等待节点领取', 'Waiting for worker');
  const mode = focus.roomManaged!;
  const revision = mode.phase === 'work' && mode.attempt > 1 && mode.activity &&
    (mode.recovery === 'verify' ? t('补证', 'Verification') : t('返工', 'Rework') + ' ' + (mode.attempt - 1) + '/' + (mode.reworkLimit ?? 2));
  return [operator, revision, status].filter(Boolean).join(' · ');
}

const stages = {
  draft: t('拟案', 'Draft'), review: t('复核', 'Review'), dispatch: t('派工', 'Assign'),
  work: t('执行', 'Work'), acceptance: t('验收', 'Verify'), summary: t('汇总', 'Report'),
};

function RoundTimer({ started, ended }: Pick<ManagedRound, 'started' | 'ended'>) {
  const [now, setNow] = useState(Date.now);
  useEffect(() => {
    if (ended != null) return;
    const timer = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(timer);
  }, [ended]);
  return <span className="managed-elapsed" aria-live="off">{ended != null ? t('用时', 'Duration') : t('已用时', 'Elapsed')} {elapsedLabel(started, ended ?? now)}</span>;
}

export function ManagedProgress({ run, children }: { run: ManagedRound; children?: ReactNode }) {
  const { current, workers, retained, completed, pending, focus, started, progress, ended } = run;
  const failed = workers.length - completed - pending;
  const mode = focus.roomManaged!;
  const stage = focus.roomCourtStage ?? mode.phase;
  const blocked = mode.verdict === 'blocked' || focus.status === 'failed';
  const reason = blocked && !focus.roomDispatchIssue && (managedFailure(focus.result) ?? mode.reason);
  const waiting = workers.filter(task => task !== focus && task.status === 'queued' && task.roomManaged?.queueIssue);
  const deadline = current.find(task => task.roomManaged?.deadline)?.roomManaged?.deadline;
  return <section className="room-thread-receipt managed-progress" tabIndex={-1} aria-label={t('托管进度', 'Managed progress')}>
    <div className="managed-header">
      <strong role="status">{t('总指挥托管', 'Managed')} · {managedHeadline(run)}</strong>
      <span>{t('第 ' + run.round + ' 轮', 'Round ' + run.round)}</span>
      <RoundTimer started={started} ended={ended} />
    </div>
    <ol className="managed-steps" aria-label={t('执行阶段', 'Stages')}>
      {Object.entries(stages).map(([key, label]) => {
        // Use the revised draft/review and the latest independent check, not a rejected attempt.
        const row = current.filter(task => (task.roomCourtStage ?? task.roomManaged!.phase) === key).at(-1);
        const active = key === stage && ended == null;
        const done = key === 'work' ? workers.length && completed === workers.length : row?.status === 'completed';
        const issue = key === 'work' ? failed : row?.status === 'failed' || row?.roomManaged?.verdict === 'blocked';
        const state = active ? 'active' : issue ? 'blocked' : done ? 'done' : 'pending';
        const description = active ? t('进行中', 'Current') : issue ? t('受阻', 'Blocked')
          : done ? t('已完成', 'Complete') : t('未完成', 'Incomplete');
        return <li key={key} data-step-state={state} aria-current={active ? 'step' : undefined}
          aria-label={label + ' · ' + description}>{label}</li>;
      })}
    </ol>
    <div className="managed-metrics">
      {!!workers.length && <span>{t('执行回报', 'Worker results')} {completed}/{workers.length}</span>}
      {!!pending && <span>{t('待回报', 'Pending')} {pending}</span>}
      {!!failed && <span>{t('未完成', 'Unfinished')} {failed}</span>}
      {!!retained.length && <span>{t(`沿用 ${retained.length} 份回执`, `Reused ${retained.length} reports`)}</span>}
      {!!progress && <span className="managed-last">{t('最近进展', 'Last progress')} <time
        dateTime={new Date(progress).toISOString()}>{clock.format(progress)}</time></span>}
      {ended == null && !!deadline && <span>{t('本轮截止', 'Deadline')} {clock.format(deadline)}</span>}
    </div>
    {waiting.length > 0 && <div className="managed-metrics">{[...new Set(waiting.map(managedStatus))].join(' · ')}</div>}
    {reason && <p className="managed-reason">{reason}</p>}
    {children}
  </section>;
}

// Use the recorded invitation, including the direct tasks of older room histories.
// Agent-to-agent calls are displayed in the thread but are not new invitations from the user.
export function RoomThreadReceipt({ targets, replies, managed = managedRound(replies), children }: {
  targets: readonly string[]; replies: readonly CollabTask[]; managed?: ManagedRound | null; children?: ReactNode;
}) {
  if (managed) return <ManagedProgress run={managed}>{children}</ManagedProgress>;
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
  const finalLabel = task.roomManaged?.systemSummaryCause ? t('系统汇总完成', 'System summary generated')
    : task.status === 'completed' ? t('回复完成', 'Reply completed')
    : task.status === 'cancelled' ? t('已取消', 'Cancelled') : t('回复失败', 'Reply failed');
  const last = progress?.events.at(-1);
  const approvalLabel = canApproveRoomTools === false ? t('等待管理员批准工具', 'Waiting for the team owner to approve the tool')
    : t('等待你批准', 'Awaiting approval');
  const status = ended ? finalLabel : task.approval?.decision === null ? approvalLabel
    : managedStatus(task) ?? (task.status === 'queued' ? t('等待节点领取', 'Waiting for worker')
    : last ? label(last.kind) : t('任务已分配给节点', 'Assigned to worker'));
  const [expanded, setExpanded] = useState(false);
  const [now, setNow] = useState(0);
  useEffect(() => {
    if (ended || !expanded) return;
    const timer = window.setInterval(() => setNow(Date.now()), 1000);
    return () => window.clearInterval(timer);
  }, [ended, expanded]);
  const mode = task.roomManaged;
  const steps = [
    { text: t('中继收到消息', 'Message reached relay'), at: sentAt },
    ...(progress ? [{ text: t('任务分配给节点', 'Assigned to worker'), at: progress.claimedAt },
      ...progress.events.map(event => ({ text: label(event.kind), at: event.at }))] : []),
    ...(mode?.activity ? [{ text: t('最近有效进展', 'Last progress'), at: mode.activity.progressAt },
      { text: t('最近连接器心跳', 'Last heartbeat'), at: mode.activity.heartbeatAt }] : []),
    ...(mode?.stoppedAt ? [{ text: t('原进程已停止，已保存补丁', 'Writer stopped, patch saved'), at: mode.stoppedAt }] : []),
    ...(ended ? [{ text: finalLabel, at: task.updatedAt }] : []),
  ];
  return <details className="room-reply-progress" onToggle={event => {
    setExpanded(event.currentTarget.open);
    if (event.currentTarget.open) setNow(Date.now());
  }}>
    <summary>{detailLabel ?? (ended && task.status !== 'cancelled' ? t('查看回复耗时', 'Reply timing') : status)}</summary>
    {children}
    {mode?.transfer && <p>{t('候补已接收补丁', 'Backup patch')} · {mode.transfer.paths.length} {t('个文件', 'files')} · {mode.transfer.hash.slice(0, 10)}</p>}
    {!ended && mode?.deadline && <p>{t('本轮截止', 'Round deadline')} · {clock.format(mode.deadline)}</p>}
    {expanded && !ended && <p>{t('距发送', 'Time since sending')} {elapsedLabel(sentAt, now)}</p>}
    <ol>{clientSentAt && <li><span>{t('发送设备时间', 'Sent on device')}</span>
      <time dateTime={new Date(clientSentAt).toISOString()}>{clock.format(clientSentAt)}</time></li>}
    {steps.map(step => <li key={step.text}><span>{step.text}</span>
      <time dateTime={new Date(step.at).toISOString()}>{clock.format(step.at)}</time>
      <span>+{((Math.max(0, step.at - sentAt)) / 1000).toFixed(1)} s</span></li>)}</ol>
  </details>;
}
