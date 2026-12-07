import { useEffect, useId, useState } from 'react';
import type { CollabFile, CollabProject, CollabTask } from '../../src/shared/collaboration';
import { describeTextPreviewFile } from '../../src/shared/text-preview';
import { CodePreview } from './code-preview';
import { OrcaNativeTools } from './orca-native-tools';
import { statusLabels } from './collaboration-tasks';
import { dateLocale, t } from './i18n';
import { RoomAttachmentList, useRoomAttachmentAccess, type RoomAttachmentRequest } from './room-attachments';
import './orca-worktree-inspector.css';

type InspectorProps = {
  project: CollabProject;
  request: RoomAttachmentRequest;
  selectedRunId?: string;
  canOpenNativeOrca?: boolean;
  name: (id: string) => string;
};

type Attempt = NonNullable<CollabTask['workerHistory']>[number];
type LoadState<T> = { data: T } | { error: true } | undefined;

const inspectorViews = [
  ['output', t('执行输出', 'Output')],
  ['changes', t('代码变更', 'Changes')],
  ['files', t('交付文件', 'Files')],
  ['native', t('Orca 原生工具', 'Native Orca tools')],
] as const;
const eventTime = new Intl.DateTimeFormat(dateLocale, { dateStyle: 'medium', timeStyle: 'short' });

function WorkerOutput({ task, attempt }: { task: CollabTask; attempt?: Attempt }) {
  const attemptNumber = attempt?.attempt ?? task.workerAttempt;
  const events = (task.workerEvents ?? []).filter(event => attemptNumber === undefined || event.attempt === attemptNumber);
  const result = attempt?.result ?? task.result;
  const approval = attempt ? undefined : task.approval;
  const tests = attempt ? undefined : task.publicationTests;
  return <div className="orca-inspector-stack">
    {approval && <section>
      <h3>{approval.decision === null ? t('等待批准', 'Awaiting approval')
        : approval.decision === 'allow' ? t('操作已批准', 'Operation approved') : t('操作被拒绝', 'Operation denied')}</h3>
      <pre>{approval.summary}</pre>
    </section>}
    {events.length > 0 && <section>
      <h3>{t('Worker 事件', 'Worker events')}</h3>
      <ol className="orca-inspector-events">
        {events.map(event => <li key={event.id}>
          <div><strong>{event.event === 'ask' ? t('请求补充信息', 'Question') : t('需要人工介入', 'Escalation')}</strong>
            <time dateTime={new Date(event.createdAt).toISOString()}>{eventTime.format(event.createdAt)}</time></div>
          <p>{event.message}</p>
          {event.reply !== undefined && <p className="orca-inspector-reply">{t('回复', 'Reply')} · {event.reply}</p>}
        </li>)}
      </ol>
    </section>}
    <section>
      <h3>{t('Worker 回执', 'Worker report')}</h3>
      {result ? <pre>{result}</pre>
        : <p className="collab-meta">{t('这个任务还没有提交回执。', 'This task has not reported an outcome yet.')}</p>}
    </section>
    {!!tests?.length && <section>
      <h3>{t('测试记录', 'Test results')}</h3>
      <ul className="orca-inspector-tests">
        {tests.map((test, index) => <li key={index}>
          <code>{test.command}</code>
          <span className={'run-status ' + (test.exitCode === 0 ? 'completed' : 'failed')}>
            {t('退出码', 'Exit')} {test.exitCode}</span>
        </li>)}
      </ul>
    </section>}
  </div>;
}

function SavedChanges({ projectId, taskId, request }: { projectId: string; taskId: string; request: RoomAttachmentRequest }) {
  const [patch, setPatch] = useState<LoadState<string>>();
  const [reload, setReload] = useState(0);
  useEffect(() => {
    let active = true;
    void request<{ content: string }>('collab.taskPatch', { projectId, taskId }).then(({ content }) => {
      if (active) setPatch({ data: content });
    }).catch(() => {
      if (active) setPatch({ error: true });
    });
    return () => { active = false; };
  }, [projectId, taskId, request, reload]);

  if (!patch) return <p className="collab-meta" role="status">{t('正在读取已发布的 Git 补丁…', 'Loading the published Git patch…')}</p>;
  if ('error' in patch) return <div className="orca-inspector-notice">
    <p className="collab-error" role="alert">{t('无法读取或验证 Git 补丁。', 'The Git patch could not be loaded or verified.')}</p>
    <button type="button" onClick={() => { setPatch(undefined); setReload(value => value + 1); }}>{t('重试', 'Retry')}</button>
  </div>;
  return patch.data
    ? <CodePreview content={patch.data} language="diff" />
    : <p className="collab-meta">{t('这个补丁没有代码变更。', 'This patch has no code changes.')}</p>;
}

function InspectorFiles({ project, task, attempt, request }: {
  project: CollabProject; task?: CollabTask; attempt?: Attempt; request: RoomAttachmentRequest;
}) {
  const access = useRoomAttachmentAccess(project.id, request);
  const artifacts = (attempt ? attempt.artifacts : task?.publicationArtifacts) ?? [];
  const inputIds = new Set(task?.publicationAttachmentIds ?? []);
  const inputs = Array.from(new Map((project.roomMessages ?? []).flatMap(message => (message.attachments ?? [])
    .filter(file => inputIds.has(file.id)).map(file => [file.id, file] as const))).values());
  const [shared, setShared] = useState<LoadState<CollabFile[]>>();
  const [selected, setSelected] = useState('');
  const [reload, setReload] = useState(0);
  const readShared = !task || task.fileIds.length > 0;
  useEffect(() => {
    if (!readShared) return;
    let active = true;
    void request<{ files: CollabFile[] }>('collab.files.list', { projectId: project.id }).then(({ files }) => {
      if (active) setShared({ data: files });
    }).catch(() => {
      if (active) setShared({ error: true });
    });
    return () => { active = false; };
  }, [readShared, project.id, request, reload]);
  const files = shared && 'data' in shared ? shared.data.filter(file => !task || task.fileIds.includes(file.id)) : [];
  const file = files.find(item => item.id === selected);
  const language = file && (describeTextPreviewFile(file.name)?.language ?? 'plaintext');

  return <div className="orca-inspector-stack">
    {task && <section>
      <h3>{t('Worker 产物', 'Worker artifacts')}</h3>
      {artifacts.length > 0 ? <RoomAttachmentList files={artifacts} access={access} />
        : <p className="collab-meta">{t('这个尝试还没有提交文件。', 'This attempt has not published any files.')}</p>}
    </section>}
    {inputs.length > 0 && <section>
      <h3>{t('任务附件', 'Task attachments')}</h3>
      <RoomAttachmentList files={inputs} access={access} />
    </section>}
    {readShared && <section>
      <h3>{task ? t('任务使用的共享文件', 'Shared files used by this task') : t('项目共享文件', 'Project shared files')}</h3>
      {!shared ? <p className="collab-meta" role="status">{t('正在读取共享文件…', 'Loading shared files…')}</p>
        : 'error' in shared ? <div className="orca-inspector-notice">
          <p className="collab-error" role="alert">{t('无法读取共享文件。', 'Shared files could not be loaded.')}</p>
          <button type="button" onClick={() => { setShared(undefined); setReload(value => value + 1); }}>{t('重试', 'Retry')}</button>
        </div>
        : files.length ? <ul className="orca-inspector-files">
          {files.map(item => <li key={item.id}>
            <button type="button" title={item.name} aria-pressed={item.id === selected} onClick={() => setSelected(item.id)}>{item.name}</button>
          </li>)}
        </ul> : <p className="collab-meta">{t('当前没有可浏览的共享文件。', 'No shared files are available here.')}</p>}
      {file && language && <CodePreview key={file.id} content={file.text} language={language} />}
    </section>}
  </div>;
}

export function OrcaWorktreeInspector(props: InspectorProps) {
  return <WorktreeInspectorPane key={props.project.id + '/' + (props.selectedRunId ?? '')} {...props} />;
}

function WorktreeInspectorPane({ project, request, selectedRunId, canOpenNativeOrca, name }: InspectorProps) {
  const headingId = useId();
  const [view, setView] = useState<(typeof inspectorViews)[number][0]>('output');
  const [taskId, setTaskId] = useState<string>();
  const [attemptNumber, setAttemptNumber] = useState(0);
  const tasks = project.tasks.filter(task => selectedRunId
    ? task.publicationId === selectedRunId
    : !task.roomMessageId && (task.publicationId || task.worktree || task.worktreeMode === 'required' || task.worktreeMode === 'auto'))
    .sort((a, b) => b.createdAt - a.createdAt);
  const task = taskId === '' ? undefined
    : tasks.find(item => item.id === taskId)
      ?? tasks.find(item => item.status === 'running' && item.worktree)
      ?? tasks.find(item => item.worktree)
      ?? tasks[0];
  const attempt = task?.workerHistory?.find(item => item.attempt === attemptNumber);
  const worktree = attempt ? attempt.worktree : task?.worktree;
  const deviceId = attempt ? attempt.deviceId : task?.deviceId ?? task?.targetDeviceId;
  const hasPatch = !attempt && task?.status === 'completed' && task.worktree && task.worktreePatchHash;
  const nativeTask = canOpenNativeOrca && !attempt && task?.worktree ? task : undefined;
  const currentView = view === 'native' && !nativeTask ? 'output' : view;

  return <section className="orca-inspector" aria-labelledby={headingId}>
    <header className="orca-inspector-head">
      <h2 id={headingId}>{t('工作树检查器', 'Worktree inspector')}</h2>
      {tasks.length > 0 && <label className="orca-inspector-picker">
        <span>{t('任务', 'Task')}</span>
        <select value={task?.id ?? ''} onChange={event => { setTaskId(event.currentTarget.value); setAttemptNumber(0); }}>
          {!selectedRunId && <option value="">{t('项目总览', 'Project overview')}</option>}
          {tasks.map(item => <option key={item.id} value={item.id}>
            {[item.title, item.worktree?.branch].filter(Boolean).join(' · ')}
          </option>)}
        </select>
      </label>}
      {!!task?.workerHistory?.length && <label className="orca-inspector-picker">
        <span>{t('执行尝试', 'Attempt')}</span>
        <select value={attempt?.attempt ?? 0} onChange={event => setAttemptNumber(Number(event.currentTarget.value))}>
          <option value={0}>{t('当前尝试', 'Current attempt')}</option>
          {task.workerHistory.map(item => <option key={item.attempt} value={item.attempt}>
            #{item.attempt} · {eventTime.format(item.completedAt)}
          </option>)}
        </select>
      </label>}
      {task && <div className="orca-inspector-meta">
        <span title={deviceId ? name(deviceId) : undefined}>
          {deviceId ? name(deviceId) : t('未分配设备', 'No device assigned')}
        </span>
        {attempt ? <span>{t('历史尝试', 'Past attempt')}</span>
          : <span className={'run-status ' + task.status}>{statusLabels[task.status]}</span>}
      </div>}
      {worktree && <dl className="orca-inspector-tree">
        <dt>{t('分支', 'Branch')}</dt><dd><code title={worktree.branch}>{worktree.branch}</code></dd>
        <dt>{t('基线', 'Base')}</dt><dd><code title={worktree.base}>{worktree.base.slice(0, 12)}</code></dd>
        <dt>{t('路径', 'Path')}</dt><dd><code title={worktree.path}>{worktree.path}</code></dd>
      </dl>}
    </header>
    <div className="orca-inspector-views" role="group" aria-label={t('工作树视图', 'Worktree views')}>
      {inspectorViews.filter(([value]) => value !== 'native' || nativeTask).map(([value, label]) => <button key={value} type="button" aria-pressed={currentView === value}
        onClick={() => setView(value)}>{label}</button>)}
    </div>
    <div className="orca-inspector-body">
      {currentView === 'native' && nativeTask && <OrcaNativeTools key={nativeTask.id + '/' + (nativeTask.workerAttempt ?? '')}
        projectId={project.id} taskId={nativeTask.id} attempt={nativeTask.workerAttempt} request={request} />}
      {currentView === 'output' && (task ? <WorkerOutput task={task} attempt={attempt} />
        : <p className="collab-meta">{t('派发任务后，可在这里追踪执行结果。', 'Dispatched tasks will report their outcomes here.')}</p>)}
      {currentView === 'changes' && (hasPatch
        ? <SavedChanges key={task.id + '/' + task.worktreePatchHash} projectId={project.id} taskId={task.id} request={request} />
        : <p className="collab-meta">{attempt
          ? t('历史尝试保留了回执和产物。', 'Past attempts retain their reports and artifacts.')
          : t('当前还没有已发布的 Git 补丁。', 'No Git patch has been published yet.')}</p>)}
      {currentView === 'files' && (task || !selectedRunId
        ? <InspectorFiles key={(task?.id ?? 'project') + '/' + (attempt?.attempt ?? 'current')}
          project={project} task={task} attempt={attempt} request={request} />
        : <p className="collab-meta">{t('这次运行还没有可浏览的文件。', 'No files are available for this run yet.')}</p>)}
    </div>
  </section>;
}
