import { useId, useRef, useState, type FormEvent } from 'react';
import type { CollabProject, CollabPublication, CollabTask } from '../../src/shared/collaboration';
import { parsePublicationReview, publicationPlannerBlocker } from '../../src/shared/publication-plan';
import { PublishedPatch, statusLabels, TaskApproval } from './collaboration-tasks';
import { MessageMarkdown } from './message-markdown';
import { RoomAttachmentList, type AttachmentAccess } from './room-attachments';
import { dateLocale, t } from './i18n';

type Commit = (action: string, payload: Record<string, unknown>) => Promise<CollabProject | undefined>;
type CoordinatorOption = { id: string; name: string; online?: boolean; publicationRead?: boolean; runtime?: string };

export function PublicationForm({ projectId, busy, commit, close, runOptions }: {
  projectId: string; busy: boolean; commit: Commit; close(published: boolean, id?: string): void;
  runOptions?: { coordinatorId?: string; coordinatorName?: string; agents?: CoordinatorOption[] };
}) {
  const [goal, setGoal] = useState('');
  const [constraints, setConstraints] = useState('');
  const [acceptance, setAcceptance] = useState('');
  const [manual, setManual] = useState(false);
  const [compare, setCompare] = useState(false);
  const [coordinatorId, setCoordinatorId] = useState('');
  const [sending, setSending] = useState(false);
  const submission = useRef({ signature: '', id: '' });
  const canPublish = !busy && !sending && !!goal.trim() && (Boolean(runOptions) || !!acceptance.trim());
  async function publish(event: FormEvent) {
    event.preventDefault();
    if (!canPublish) return;
    const task = { projectId, goal: goal.trim(),
      ...((!runOptions || constraints.trim()) && { constraints: constraints.trim() }),
      ...((!runOptions || acceptance.trim()) && { acceptance: acceptance.trim() }),
      ...(runOptions && !manual && coordinatorId && { coordinatorId }),
      ...(runOptions && manual && { manual: true }),
      ...(runOptions && compare && { mode: 'compare' }),
    };
    const signature = JSON.stringify(task);
    if (submission.current.signature !== signature) submission.current = { signature, id: crypto.randomUUID() };
    setSending(true);
    try {
      if (await commit('collab.publishTask', { ...task, messageId: submission.current.id })) close(true, submission.current.id);
    } finally { setSending(false); }
  }
  return <form className="publication-form collab-fields" aria-label={t('发布团队任务', 'Publish a team task')} onSubmit={publish}>
    {runOptions && !manual && <label>{t('本次总指挥', 'Coordinator for this run')}
      <select name="coordinatorId" value={coordinatorId} disabled={busy || sending} onChange={event => setCoordinatorId(event.target.value)}>
        <option value="">{runOptions.coordinatorName ? `${t('项目默认', 'Project default')} · ${runOptions.coordinatorName}` : t('由工作台自动选择', 'Select automatically')}</option>
        {runOptions.agents?.filter(agent => agent.publicationRead || agent.id === coordinatorId).map(agent =>
          <option key={agent.id} value={agent.id} disabled={agent.online === false || !agent.publicationRead}>
            {agent.name}{agent.runtime && ` · ${agent.runtime}`}{agent.online === false && t(' · 离线', ' · Offline')}
          </option>)}
      </select>
    </label>}
    <label>{t('目标', 'Goal')}<textarea name="goal" autoFocus required maxLength={4000} rows={2} value={goal}
      disabled={sending} onChange={event => setGoal(event.target.value)} /></label>
    <label>{t('限制（可选）', 'Constraints (optional)')}<textarea name="constraints" maxLength={2000} rows={2} value={constraints}
      disabled={sending} onChange={event => setConstraints(event.target.value)} /></label>
    <label>{runOptions ? t('验收标准（可选）', 'Acceptance criteria (optional)') : t('验收标准', 'Acceptance criteria')}
      <textarea name="acceptance" required={!runOptions} maxLength={2000} rows={2} value={acceptance}
      disabled={sending} onChange={event => setAcceptance(event.target.value)} /></label>
    {runOptions && <div className="run-launch-modes">
      <label className="collab-check"><input type="checkbox" checked={manual} disabled={sending}
        onChange={event => setManual(event.target.checked)} />{t('手动画分工方案', 'Build the plan manually')}</label>
      <label className="collab-check"><input type="checkbox" checked={compare} disabled={sending}
        onChange={event => setCompare(event.target.checked)} />{t('并行对比候选方案', 'Compare parallel candidates')}</label>
    </div>}
    <div className="publication-actions"><button type="button" disabled={sending} onClick={() => close(false)}>{t('取消', 'Cancel')}</button>
      <button className="collab-primary" disabled={!canPublish}>{sending ? t('发布中…', 'Publishing…')
        : manual ? t('创建方案草稿', 'Create plan draft') : t('发布并生成方案', 'Publish and plan')}</button></div>
  </form>;
}

export const publicationStages: Record<string, string> = {
  planning: t('规划中', 'Planning'), proposed: t('待确认方案', 'Awaiting confirmation'), blocked: t('规划受阻', 'Planning blocked'),
  executing: t('执行中', 'Executing'), completed: t('已完成', 'Completed'),
};

export function publicationIssue(code: string) {
  const labels: Record<string, string> = {
    collab_publication_no_planner: t('没有在线且支持规划的项目成员。', 'No online project member can plan this task.'),
    collab_publication_member_offline: t('指定成员离线或已移出项目。', 'An assigned member is offline or has left the project.'),
    collab_publication_capability_required: t('指定成员缺少该分工要求的执行权限。', 'An assigned member lacks the capability required for this step.'),
    collab_publication_baseline_required: t('写入节点尚未上报 Git 基线。', 'A write-capable worker has not reported its Git baseline.'),
    collab_publication_baseline_mismatch: t('执行节点的 Git 基线与方案不一致。', 'The worker Git baseline does not match the plan.'),
    collab_publication_binding_changed: t('项目的工作目录或设备绑定已更改。', 'The project workspace or device binding has changed.'),
    collab_publication_invalid_path: t('方案中的文件范围无效。', 'The plan contains an invalid file scope.'),
    collab_publication_invalid_plan: t('规划 Agent 返回的方案格式无效。', 'The planning agent returned an invalid plan.'),
    collab_publication_invalid_dependencies: t('方案包含缺失或循环的前置步骤。', 'The plan has a missing or cyclic dependency.'),
    collab_publication_independent_reviewer_required: t('需要一名未参与执行的独立复查员。', 'The plan needs a reviewer outside its execution steps.'),
    collab_publication_planner_failed: t('规划未完成，请检查规划节点后重新规划。', 'Planning failed. Check the planning worker and replan.'),
    collab_publication_planner_needs_context: t('规划 Agent 需要补充项目信息。', 'The planner needs more project context.'),
    git_baseline_missing: t('工作目录缺少可用的 Git 基线。', 'The workspace has no usable Git baseline.'),
    workspace_unavailable: t('节点无法访问此项目的工作目录。', 'The worker cannot access this project workspace.'),
    collab_publication_scope_busy: t('另一个任务正在修改同一文件范围，完成后会继续派发。', 'Another task is editing the same files. Dispatch will continue when it finishes.'),
    collab_agy_publication_network_error: t('AGY 无法连接模型服务，请在连接恢复后重试。', 'AGY could not reach its model service. Retry after connectivity returns.'),
    collab_agy_publication_login_required: t('执行节点上的 AGY 需要重新登录。', 'AGY needs to sign in again on this worker.'),
    collab_publication_review_failed: t('独立复查未通过，请查看复查回执。', 'Independent review did not pass. See the review report.'),
    collab_publication_task_failed: t('有分工执行失败，请查看对应的执行回执。', 'An assignment failed. See its worker report.'),
    collab_publication_author_required: t('请由任务发布者处理此方案。', 'Only the publisher can act on this plan.'),
    collab_publication_stale: t('方案已更新，请核对最新分工。', 'The plan changed. Check the latest assignments.'),
    collab_publication_not_ready: t('方案尚未准备好确认。', 'The plan is not ready for confirmation.'),
    collab_publication_not_replannable: t('任务当前无法重新规划。', 'This task cannot be replanned in its current state.'),
    collab_publication_coordinator_unavailable: t('总指挥必须是在线并支持规划的项目成员。', 'The coordinator must be an online project member that can plan.'),
    collab_publication_invalid_layout: t('画布位置无效，请重新排列步骤。', 'The canvas layout is invalid. Rearrange the steps.'),
    collab_publication_invalid_candidates: t('候选需使用不同的写入节点和相同的文件范围，且彼此独立。', 'Candidates need separate write workers, the same file scope, and independent execution.'),
    collab_publication_invalid_candidate: t('候选补丁已更新或未通过校验，请刷新后重试。', 'The candidate patch has changed or failed validation. Refresh and try again.'),
    collab_publication_candidate_already_selected: t('本轮已经选定候选。', 'A candidate is already selected in this round.'),
    collab_publication_candidate_superseded: t('本轮已选定候选，该分工已结束。', 'A candidate has been selected and this assignment is closed.'),
    collab_publication_archive_active: t('仍有 Worker 正在执行或排队，请等当前工作结束后归档。', 'Workers are still running or queued. Wait for them before archiving.'),
    collab_worker_event_expired: t('该 Worker 的本次执行已结束，请查看当前回执。', 'This worker attempt has ended. See the current receipt.'),
    collab_worker_event_conflict: t('这个问题已在其他设备答复。', 'This question was already answered on another device.'),
    collab_delivery_not_ready: t('当前运行尚未达到交付或归档条件。', 'This run is not ready for delivery or archiving.'),
    collab_delivery_invalid_target: t('请输入有效的 GitHub 仓库和目标分支。', 'Enter a valid GitHub repository and base branch.'),
    collab_delivery_target_changed: t('交付已经入队，请在原交付上重试。', 'Delivery is already queued. Retry the existing delivery.'),
    collab_delivery_connector_update_required: t('交付节点的连接器需要更新。', 'The delivery worker needs an updated connector.'),
    collab_delivery_remote_mismatch: t('执行节点的 Git origin 与填写的仓库不同。', 'The worker’s Git origin does not match that repository.'),
    collab_delivery_base_changed: t('远端目标分支已前进，需要用当前基线重新验收。', 'The remote base advanced. Validate against the current base.'),
    collab_delivery_github_unavailable: t('交付节点无法运行 GitHub CLI，请检查安装与登录状态。', 'The delivery worker could not use GitHub CLI. Check its installation and sign-in.'),
    collab_delivery_pr_not_confirmed: t('暂时无法核对草稿 PR，可以重试现有交付。', 'The draft PR could not be confirmed yet. Retry the existing delivery.'),
    collab_delivery_pr_mismatch: t('PR 的来源、目标分支或提交与交付记录不符。', 'The PR source, base, or commit does not match the delivery.'),
    collab_delivery_pr_ambiguous: t('找到多个可能匹配的 PR，请在 GitHub 核对。', 'Several PRs could match. Check the repository on GitHub.'),
    room_attachment_not_found: t('找不到此项目的附件，请重新选择。', 'This attachment is unavailable in the project. Select it again.'),
    room_attachment_task_text_required: t('每个任务最多选 4 个 UTF-8 文本附件，合计不超过 64 KiB。', 'Choose up to four UTF-8 text attachments per task, up to 64 KiB total.'),
    room_attachment_task_integrity: t('附件内容与存储的校验值不符。', 'The attachment does not match its stored checksum.'),
    room_attachment_task_unavailable: t('执行时无法读取或核对任务附件。', 'The worker could not read or verify its task attachments.'),
  };
  return Object.hasOwn(labels, code) ? labels[code] : code;
}

type CardProps = {
  projectId: string; publication: CollabPublication; tasks: CollabTask[]; viewerId?: string;
  name: (id: string) => string; busy: boolean; commit: Commit; loadPatch?: (taskId: string) => Promise<string>;
  openRun?(section?: 'execution'): void;
  attachmentAccess?: AttachmentAccess;
  hidePlanActions?: boolean;
  focusedTaskId?: string;
};

export function PublicationCard({ projectId, publication, tasks, viewerId, name, busy, commit, loadPatch, openRun, attachmentAccess,
  hidePlanActions, focusedTaskId }: CardProps) {
  const heading = useId();
  const { goal, plan, status, revision } = publication;
  const constraints = plan?.brief?.constraints ?? publication.constraints;
  const acceptance = plan?.brief?.acceptance ?? publication.acceptance;
  const author = !!viewerId && viewerId === publication.authorId;
  const round = publication.round ?? 1;
  const work = tasks.filter(task => task.publicationRole !== 'planner' && (task.publicationRound ?? 1) === round);
  const history = [...new Set(tasks.filter(task => task.publicationRole !== 'planner' && (task.publicationRound ?? 1) < round)
    .map(task => task.publicationRound ?? 1))].sort((a, b) => a - b);
  const planner = tasks.find(task => task.id === publication.plannerTaskId);
  const reviewer = work.find(task => task.publicationRole === 'review');
  const address = { projectId, publicationId: publication.id, revision };
  function delivery(task: CollabTask) {
    const current = (task.publicationRound ?? 1) === round;
    const approval = current && task.status === 'running' ? task.approval : undefined;
    const finished = task.status === 'completed' || task.status === 'failed';
    const review = task.publicationRole === 'review' && task.result ? parsePublicationReview(task.result) : undefined;
    return <div className="publication-delivery">
      {(!focusedTaskId || task.publicationRole === 'review') && <p className="publication-claim"><strong>{statusLabels[task.status]}</strong>
        {task.deviceId ? t(' · 已认领 · ', ' · Claimed by ') + name(task.deviceId) : task.status === 'queued' && t(' · 等待认领', ' · Awaiting claim')}</p>}
      {approval && <TaskApproval approval={approval} busy={busy} decide={decision => void commit('collab.decideApproval',
        { projectId, taskId: task.id, approvalId: approval.id, decision })} />}
      {openRun && task.workerEvents?.filter(event => event.attempt === task.workerAttempt).map(event => <div key={event.id} className="run-worker-event">
        <strong>{event.event === 'ask' ? t('Worker 提问', 'Worker question') : t('Worker 阻塞升级', 'Worker escalation')}</strong>
        <p>{event.message}</p>
        {event.reply !== undefined ? <p>{t('答复', 'Answer')} · {event.reply}</p> : task.status === 'running' &&
          <button type="button" onClick={() => openRun('execution')}>{t('前往 Run 查看待答复事项', 'Open the run to answer')}</button>}
      </div>)}
      {task.worktree && <details className="publication-worktree"><summary>Git worktree · <code>{task.worktree.branch}</code></summary>
        <dl><dt>{t('工作目录', 'Directory')}</dt><dd><code>{task.worktree.path}</code></dd>
          <dt>{t('基线提交', 'Base commit')}</dt><dd><code>{task.worktree.base}</code></dd></dl></details>}
      {task.worktree && task.worktreePatchHash && task.status === 'completed' && loadPatch &&
        <PublishedPatch key={task.worktreePatchHash} load={() => loadPatch(task.id)} />}
      {!!task.publicationTests?.length && <div className="publication-tests"><h6>{t('测试记录', 'Test records')}</h6>
        <ul>{task.publicationTests.map((test, index) => <li key={index}><code>{test.command}</code> <span className={test.exitCode === 0 ? '' : 'collab-error'}>
          {t('退出码 ', 'Exit code ')}{test.exitCode}</span></li>)}</ul></div>}
      {!!task.publicationArtifacts?.length && <div className="publication-tests"><h6>{t('Worker 证据文件', 'Worker evidence')}</h6>
        <RoomAttachmentList files={task.publicationArtifacts} access={attachmentAccess} /></div>}
      {finished && !task.publicationTests?.length && <p className="collab-meta">{t('未上报可核对的测试记录。', 'No verifiable test records were reported.')}</p>}
      {task.result && <details className="publication-receipt" open={task.status === 'failed' || task.publicationRole === 'review'}>
        <summary>{task.publicationRole === 'review' ? t('复查回执', 'Review report') : t('执行回执', 'Worker report')}</summary>
        {review && <strong>{review.decision === 'pass' ? t('通过验收', 'Accepted') : t('需要修改', 'Changes requested')}</strong>}
        <div className="progress-markdown"><MessageMarkdown text={review?.evidence ?? publicationIssue(task.result)} highlightCode /></div></details>}
      {author && current && task.status === 'failed' && task.publicationRole !== 'planner' && !publication.archivedAt &&
        (task.publicationRole !== 'work' || (!publication.selectedCandidateId && status !== 'completed')) && <button type="button" disabled={busy}
        onClick={() => void commit('collab.retryTask', { projectId, taskId: task.id })}>{task.publicationRole === 'review'
          ? t('重新执行复查', 'Retry review') : t('按原授权重试', 'Retry with approved scope')}</button>}
    </div>;
  }

  if (focusedTaskId) {
    const task = tasks.find(item => item.id === focusedTaskId);
    if (!task) return null;
    const canRework = author && task.id === reviewer?.id && status === 'executing' && task.status === 'failed';
    return <section className="publication-focused" aria-label={t('任务回执', 'Task receipt')}>
      {delivery(task)}
      {canRework && <button type="button" disabled={busy} onClick={() => void commit('collab.revisePublication',
        { ...address, reviewTaskId: task.id })}>{t('按原方案返工', 'Rework under the approved plan')}</button>}
    </section>;
  }

  return <section className="publication-card" aria-labelledby={heading}>
    <header className="publication-heading"><strong>{t('团队任务', 'Team task')}</strong>
      <span className={'publication-stage ' + status}>{publication.archivedAt ? t('已归档', 'Archived') : publicationStages[status] ?? status}{round > 1 && t(` · 第 ${round} 轮`, ` · Round ${round}`)}</span>
      {openRun && <button type="button" onClick={() => openRun()}>{t('打开作业', 'Open run')}</button>}
    </header>
    <h4 id={heading}>{goal}</h4>
    <p className="collab-meta">{publication.authorName} · <time dateTime={new Date(publication.createdAt).toISOString()}>
      {new Date(publication.createdAt).toLocaleString(dateLocale)}</time></p>
    <dl className="publication-brief">
      {constraints && <><dt>{t('限制', 'Constraints')}</dt><dd>{constraints}</dd></>}
      {acceptance && <><dt>{t('验收标准', 'Acceptance criteria')}</dt><dd>{acceptance}</dd></>}
    </dl>
    {planner && <p className="collab-meta">{t('规划 Agent', 'Planner')} · {name(planner.deviceId || planner.targetDeviceId || '')} · {statusLabels[planner.status]}</p>}
    {publication.confirmedAt && <p className="collab-meta">{t('方案已确认', 'Plan confirmed')} · <time dateTime={new Date(publication.confirmedAt).toISOString()}>
      {new Date(publication.confirmedAt).toLocaleString(dateLocale)}</time></p>}
    {publication.blocker && <p className="publication-blocker" role="status"><strong>{t('卡点', 'Blocker')}</strong> {publicationIssue(publication.blocker)}</p>}
    {status === 'blocked' && planner?.result && <details open={publication.blocker === 'collab_publication_planner_needs_context'}>
      <summary>{t('规划回执', 'Planner report')}</summary>
      <MessageMarkdown text={publicationPlannerBlocker(planner.result) ?? planner.result} highlightCode /></details>}
    {plan && <>
      <h5>{t('分工方案', 'Work plan')}</h5>
      {plan.baseline && <p className="collab-meta">{t('基线提交', 'Base commit')} · <code>{plan.baseline}</code></p>}
      <ol className="publication-steps">{plan.steps.map(step => {
        const task = work.find(item => item.publicationRole === 'work' && item.publicationStepKey === step.key);
        return <li key={step.key}><h6>{step.title}</h6>
          <dl><dt>{t('负责成员', 'Assignee')}</dt><dd>{name(step.assigneeId)}</dd>
            <dt>{step.permission === 'write' ? t('允许修改', 'May edit') : t('只读范围', 'Read scope')}</dt>
            <dd>{step.paths.length ? <ul className="publication-paths">{step.paths.map(path => <li key={path}><code>{path}</code></li>)}</ul>
              : t('无指定文件', 'No files specified')}</dd>
            <dt>{t('交付物', 'Deliverable')}</dt><dd>{step.deliverable}</dd>
            <dt>{t('前置步骤', 'Depends on')}</dt><dd>{step.dependsOn.length ? step.dependsOn.map(key => plan.steps.find(item => item.key === key)?.title || key).join('、') : t('无', 'None')}</dd>
          </dl>{task && delivery(task)}</li>;
      })}</ol>
      <section className="publication-review"><h5>{t('独立复查', 'Independent review')} · {name(plan.reviewerId)}</h5>{reviewer && delivery(reviewer)}
        {author && status === 'executing' && reviewer?.status === 'failed' && <button type="button" disabled={busy}
          onClick={() => void commit('collab.revisePublication', { ...address, reviewTaskId: reviewer.id })}>{t('按原方案返工', 'Rework under the approved plan')}</button>}
      </section>
    </>}
    {history.map(previous => <details key={previous} className="publication-history"><summary>{t(`第 ${previous} 轮记录`, `Round ${previous} records`)}</summary>
      {tasks.filter(task => task.publicationRole !== 'planner' && (task.publicationRound ?? 1) === previous).map(task => <div key={task.id}>
        <h6>{task.publicationRole === 'review' ? t('独立复查', 'Independent review') : task.title}</h6>{delivery(task)}</div>)}</details>)}
    {status === 'proposed' && !author && <p className="collab-help">{t('等待发布者确认方案。', 'Waiting for the publisher to confirm the plan.')}</p>}
    {!hidePlanActions && author && (status === 'proposed' || publication.canReplan) && <div className="publication-actions">
      {publication.canReplan && <button type="button" disabled={busy} onClick={() => void commit('collab.replanPublication', address)}>{t('重新规划', 'Replan')}</button>}
      {status === 'proposed' && plan && <button type="button" className="collab-primary" disabled={busy || !!publication.blocker}
        onClick={() => void commit('collab.confirmPublication', address)}>{t('确认方案并开工', 'Confirm plan and start')}</button>}
    </div>}
  </section>;
}
