import { useState } from 'react';
import type { CollabProject, CollabTask } from '../../src/shared/collaboration';
import { formatDate } from './app-utils';
import { botArkReplyError } from './botark-reply-error';
import { t } from './i18n';
import { MessageMarkdown } from './message-markdown';
import { managedVerdict, RoomReplyProgress } from './room-reply-progress';

const states: Record<CollabTask['status'], string> = {
  queued: t('排队中', 'Queued'),
  running: t('执行中', 'Running'),
  completed: t('已完成', 'Completed'),
  failed: t('失败', 'Failed'),
  cancelled: t('已取消', 'Cancelled'),
};

export type BotRoomHistoryProps = {
  project: CollabProject;
  botId: string;
  canApproveRoomTools: boolean;
  onOpenMessage(id: string): void;
};

export function BotRoomHistory({ project, botId, canApproveRoomTools, onOpenMessage }: BotRoomHistoryProps) {
  const [limit, setLimit] = useState(12);
  const byMessage = new Map<string, CollabTask[]>();
  for (const task of project.tasks) {
    if (task.roomBotId !== botId || !task.roomMessageId) continue;
    const replies = byMessage.get(task.roomMessageId);
    if (replies) replies.push(task);
    else byMessage.set(task.roomMessageId, [task]);
  }
  const messages = (project.roomMessages ?? []).filter(message => byMessage.has(message.id));
  if (!messages.length) return null;

  return <section className="direct-room-history" aria-label={t('协作聊天室记录', 'Team chat history')}>
    <div className="direct-room-heading">
      <h2>{t('协作聊天室', 'Team chat')}</h2>
      {messages.length > limit && <button type="button" className="load-older" onClick={() => setLimit(n => n + 12)}>
        {t('查看更多协作记录', 'Show earlier team messages')}
      </button>}
    </div>
    {messages.slice(-limit).map(message => <article className="direct-room-thread direct-turns" key={message.id}>
      <div className="direct-user">
        <div className="direct-room-source">
          <span className="direct-meta">{message.authorName} · {formatDate(message.createdAt)}</span>
          <button type="button" onClick={() => onOpenMessage(message.id)}>{t('查看原消息', 'View original message')}</button>
        </div>
        <div className="message user">
          {message.text && <MessageMarkdown text={message.text} />}
          {message.attachments?.map(file => <p key={file.id}>{file.name}</p>)}
        </div>
      </div>
      {byMessage.get(message.id)!.map(task => {
        const failure = task.status === 'failed' || task.result === 'Task finished without a final message.';
        const pendingApproval = task.status === 'running' && task.approval?.decision === null;
        const error = task.result === 'collab_room_no_final_reply' || task.result === 'Task finished without a final message.'
          ? t('Agent 结束了本轮，未返回回复正文。', 'The agent ended the turn without a reply.')
          : task.result === 'collab_room_tool_denied'
            ? t('工具请求被拒绝，Agent 未能继续回复。', 'The tool request was denied and the agent could not finish its reply.')
            : botArkReplyError(task.result) ?? task.result;
        return <div className="direct-reply" key={task.id}>
          <span className="direct-meta">{[task.roomAgentName, failure ? states.failed : states[task.status],
            task.roomCourtRun && task.roomCourtRun > 1 ? t(`第 ${task.roomCourtRun} 轮`, `Round ${task.roomCourtRun}`) : ''].filter(Boolean).join(' · ')}</span>
          {failure ? <div className="message error">{error || states.failed}</div>
            : task.result ? <div className="message assistant" data-assistant-reply=""><MessageMarkdown text={managedVerdict(task) ?? task.result} /></div> : null}
          <RoomReplyProgress task={failure ? { ...task, status: 'failed' } : task} sentAt={message.createdAt}
            clientSentAt={message.clientSentAt} canApproveRoomTools={canApproveRoomTools} detailLabel={t('执行详情', 'Execution details')}>
            {task.botModel && <p>{t('模型', 'Model')} · {task.botModel}</p>}
            {pendingApproval && <p>{t('等待工具审批', 'Awaiting tool approval')}{canApproveRoomTools && task.approval?.summary ? ' · ' + task.approval.summary : ''}</p>}
          </RoomReplyProgress>
        </div>;
      })}
    </article>)}
  </section>;
}
