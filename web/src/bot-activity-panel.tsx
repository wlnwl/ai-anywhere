import { useEffect, useId, useRef, useState } from 'react';
import { taskPrerequisites, type CollabProject, type CollabRoomMessage, type CollabTask, type ProjectBot } from '../../src/shared/collaboration';
import { dateLocale, t } from './i18n';
import { managedRole, managedVerdict, RoomReplyProgress } from './room-reply-progress';
import './bot-activity-panel.css';

type Props = {
  project: CollabProject;
  bot: ProjectBot;
  runtimeName: string;
  runtimeLabel?(id: string): string;
  onOpenMessage(id: string): void;
  onMention?(): void;
  onClose(): void;
};

const updated = new Intl.DateTimeFormat(dateLocale, { year: 'numeric', month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit' });
const statuses = {
  queued: t('排队中', 'Queued'), running: t('执行中', 'Running'), completed: t('已完成', 'Completed'),
  failed: t('失败', 'Failed'), cancelled: t('已取消', 'Cancelled'),
};
const dispatchIssues = {
  collab_room_busy: t('队列已满，任务未派出。', 'The queue is full. Work was not dispatched.'),
  collab_room_worker_unavailable: t('负责执行的 Bot 当前不可用。', 'The assigned worker is unavailable.'),
  collab_room_revision_unavailable: t('自动修订未启动，原执行节点当前不可用。', 'The original worker is unavailable. Automatic revision did not start.'),
  collab_room_invalid_assignment: t('分工格式有误，任务未派出。', 'The assignment was invalid. Work was not dispatched.'),
};

function stage(task: CollabTask) {
  switch (task.roomCourtStage) {
    case 'draft': return task.roomCourtRevision ? t('修订', 'Revision') : t('起草', 'Draft');
    case 'review': return task.roomCourtRevision ? t('复审', 'Re-review') : t('复核', 'Review');
    case 'dispatch': return t('派工', 'Dispatch');
  }
  const managed = managedRole(task);
  if (managed) return managed;
  if (task.roomSummaryTaskIds) return t('汇总', 'Summary');
  if (task.publicationRole === 'planner') return t('任务规划', 'Task planning');
  if (task.roomReturnForTaskId) return t('回传', 'Return');
  if (task.roomParentTaskId) return t('协作执行', 'Delegated work');
  return t('回复', 'Reply');
}

function ActivityTask({ task, message, waiting, runtime, onOpenMessage }: {
  task: CollabTask; message?: CollabRoomMessage; waiting: string[]; runtime?: string; onOpenMessage: Props['onOpenMessage'];
}) {
  const heading = message?.text.trim() || message?.attachments?.[0]?.name || task.title;
  return <article className="bot-activity-task" data-task-id={task.id}>
    <div className="bot-activity-task-top">
      <span className="bot-activity-state" data-state={task.status}>{statuses[task.status]}</span>
      <span>{stage(task)}</span>
      <time dateTime={new Date(task.updatedAt).toISOString()}>{updated.format(task.updatedAt)}</time>
    </div>
    <h4 title={heading}>{heading}</h4>
    <div className="bot-activity-meta">
      {runtime && <span>{runtime}</span>}{task.botModel && <span>{task.botModel}</span>}
      {task.roomCallerName && <span>{t('来自 ', 'From ') + task.roomCallerName}</span>}
    </div>
    {!!waiting.length && <p>{t('等待', 'Waiting for')} {waiting.join(t('、', ', '))}</p>}
    {task.status === 'running' && task.approval?.decision === null && <p>{t('等待审批', 'Awaiting approval')} · {task.approval.summary}</p>}
    {task.roomDispatchIssue && <p className="bot-activity-error">{dispatchIssues[task.roomDispatchIssue]}</p>}
    {task.roomMessageId && message && !waiting.length && <RoomReplyProgress task={task} sentAt={message.createdAt} clientSentAt={message.clientSentAt} />}
    {task.result && (task.status === 'failed' ? <p className="bot-activity-error">{task.result}</p> :
      <details className="bot-activity-result"><summary>{t('执行结果', 'Result')}</summary><pre>{managedVerdict(task) ?? task.result}</pre></details>)}
    {message && <button type="button" className="bot-activity-source" onClick={() => onOpenMessage(message.id)}>{t('查看原消息', 'View original message')}</button>}
  </article>;
}

export function BotActivityPanel({ project, bot, runtimeName, runtimeLabel, onOpenMessage, onMention, onClose }: Props) {
  const dialog = useRef<HTMLDialogElement>(null);
  const heading = useId();
  const [limit, setLimit] = useState(10);
  useEffect(() => {
    const element = dialog.current!;
    element.showModal();
    return () => element.close();
  }, []);
  const tasks = project.tasks.filter(task => task.roomBotId === bot.id).sort((a, b) => b.updatedAt - a.updatedAt);
  const current = tasks.filter(task => task.status === 'running' || task.status === 'queued');
  const history = tasks.filter(task => task.status !== 'running' && task.status !== 'queued');
  const taskById = new Map(project.tasks.map(task => [task.id, task]));
  const draw = (task: CollabTask) => {
    const message = project.roomMessages?.find(item => task.roomMessageId ? item.id === task.roomMessageId :
      !!task.publicationId && item.publicationId === task.publicationId);
    const dependencies = [...new Set([...(task.roomSummaryTaskIds ?? []), ...taskPrerequisites(task)])];
    const waiting = task.status === 'queued' ? dependencies.flatMap(id => {
      const dependency = taskById.get(id);
      return dependency && (dependency.status === 'queued' || dependency.status === 'running')
        ? [dependency.roomAgentName || dependency.title] : [];
    }) : [];
    const route = task.deviceId ?? task.targetDeviceId;
    const runtime = route && (runtimeLabel?.(route) || (route === bot.routeId ? runtimeName : route));
    return <ActivityTask key={task.id} task={task} message={message} waiting={waiting} runtime={runtime || undefined} onOpenMessage={onOpenMessage} />;
  };
  return <dialog className="bot-activity-panel" ref={dialog} aria-labelledby={heading} onCancel={event => { event.preventDefault(); onClose(); }}>
    <header className="bot-activity-header">
      <div><span className="bot-activity-kicker">{t('执行情况', 'Bot activity')}</span><h2 id={heading}>{bot.name}</h2>
        <p>{[runtimeName, bot.model || t('节点默认模型', 'Runtime default model')].filter(Boolean).join(' · ')}</p></div>
      <button type="button" className="bot-activity-close" onClick={onClose} aria-label={t('关闭', 'Close')}>×</button>
    </header>
    <div className="bot-activity-body">
      <section><h3>{t('进行中', 'Active')} <span>{current.length}</span></h3>
        {current.length ? current.map(draw) : <p className="bot-activity-empty">{t('当前没有进行中的任务', 'No active tasks')}</p>}
      </section>
      <section><h3>{t('最近记录', 'Recent activity')} <span>{history.length}</span></h3>
        {history.length ? history.slice(0, limit).map(draw) : <p className="bot-activity-empty">{t('暂无执行记录', 'No execution history yet')}</p>}
        {history.length > limit && <button type="button" onClick={() => setLimit(limit + 10)}>{t('加载更多记录', 'Show more activity')}</button>}
      </section>
    </div>
    {onMention && <footer><button type="button" onClick={onMention}>{t('在聊天室点名', 'Mention in room')}</button></footer>}
  </dialog>;
}
