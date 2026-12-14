import type { AgentHealth } from '../../src/shared/agent-health';
import './agent-health.css';
import { lazy, Suspense, useEffect, useRef, useState, type FormEvent } from 'react';
import { COLLAB_ROOM_MAX_TARGETS, type CollabMember, type CollabProject, type CollabTask, type PublicationAgent, type ProjectWorkspace as NamedWorkspace } from '../../src/shared/collaboration';
import { defaultRoomResponders } from '../../src/shared/agent-mentions';
import type { RoomAttachment } from '../../src/shared/room-attachments';
import { CollaborationRoom, type RoomAgent } from './collaboration-room';
import { findResearchProject, type ResearchPanel } from './research-room-draft';
import { publicationIssue } from './room-publication';
import { OrcaWorkspaceDock } from './orca-workspace-dock';
import { WorkspaceDeveloperTools } from './workspace-developer-tools';
import type { HostRequest } from './workspace-host-connection';
import { OrcaNativeTools } from './orca-native-tools';
import { FusionProjectRail, type FusionRailAgent } from './fusion-project-rail';
import type { CenterView, DirectDevice } from './work-center';
import { initialWorkspaceSelection } from './workspace-first-read';
import { projectRoomBots } from '../../src/shared/project-bots';
import { CollaborationFiles } from './collaboration-files';
import { AgentChannelsPanel, channelDisplayName, historicalChannel, type BotArkMode, type BotArkNodes, type Channel } from './agent-channels';
import { BotArkPanel } from './botark-panel';
import { isBotArkProvider } from '../../src/shared/agent-providers';
import { LocalAgentPanel, WorkerForm } from './local-agent-panel';
import { CollaborationPermissions, CollaborationPlanForm, CollaborationWebSearch, selectedWorkspaceEdits } from './collaboration-plan-form';
import { environmentDisplayName, type EnvironmentLabels } from './execution-environments';
import { TaskFlowControls } from './task-flow-controls';
import './task-flow.css';
import { CollaborationTasks, statusLabels } from './collaboration-tasks';
import { t } from './i18n';
import { BrandMark } from './brand-mark';
import { WorkspaceSuiteControl } from './workbench-suite';
import { AndroidDownloadLink } from './android-download-link';
import { CreateProjectForm } from './create-project-form';
import { ProjectMemory, ProjectFailover, ManagedLimits } from './project-memory';
import { managedPolicy } from '../../src/shared/managed-policy';
import { CoordinatorOptions } from './coordinator-options';
import type { DirectDraft } from './direct-chat';
const AgentHealthPanel = lazy(() => import('./agent-health-panel'));
const WorkCenter = lazy(() => import('./work-center-panel'));
const DirectChat = lazy(() => import('./direct-chat'));

const CreateWorkspaceDialog = lazy(() => import('./create-workspace-dialog').then(m => ({ default: m.CreateWorkspaceDialog })));
const ProjectBotDialog = lazy(() => import('./project-bot-dialog').then(m => ({ default: m.ProjectBotDialog })));
const BotActivityPanel = lazy(() => import('./bot-activity-panel').then(m => ({ default: m.BotActivityPanel })));
const loadRunWorkbench = () => import('./publication-workbench');
const loadWorktreeInspector = () => import('./orca-worktree-inspector');
const PublicationWorkbench = lazy(() => loadRunWorkbench().then(m => ({ default: m.PublicationWorkbench })));
const OrcaWorktreeInspector = lazy(() => loadWorktreeInspector().then(m => ({ default: m.OrcaWorktreeInspector })));

type Request = <T>(action: string, payload: Record<string, unknown>) => Promise<T>;
type Commit = (action: string, payload: Record<string, unknown>, onError?: (message: string, code: string) => void) => Promise<CollabProject | undefined>;
type Devices = { deviceIds: string[]; onlineIds: string[]; labels: EnvironmentLabels };
type CatalogEntry = PublicationAgent & { host?: string; id: string; name: string; roomName?: string; aliases: string[]; runtime: string; collaborationPermissionMode?: string; webSearch?: boolean };
type BoardView = 'board' | 'local' | 'api' | 'botark';
type NativeWorkspace = { projectId: string; taskId?: string; workspaceId?: string };
type DockPane = 'runs' | 'room' | 'inspect' | 'native';
type ProjectSection = DockPane | 'tasks' | 'files' | 'settings';
type BoardProps = Devices & { hostRequest?: HostRequest; researchPanel?: ResearchPanel; view: BoardView; setView: (view: BoardView) => void; isOwner: boolean; request: Request; revision: number; directRevisions?: Record<string, number>; relayOnline: boolean; onClose: () => void };

function errorLabel(err: unknown) {
  const code = err instanceof Error ? err.message : String(err);
  if (code === 'collab_bot_route_unavailable') return t('请先将运行节点加入此项目并启用。', 'Add the runtime to this project and enable it first.');
  if (code === 'collab_bot_route_changed') return t('这个 Bot 的执行节点已更改。请关闭并重新打开 Bot 设置。', 'This bot’s runtime changed. Close and reopen its settings.');
  if (code === 'collab_bot_model_unavailable') return t('此运行节点目前无法使用所选模型，请重新选择。', 'The selected model is unavailable on this runtime. Choose another model.');
  if (code === 'collab_bot_effort_unavailable') return t('所选模型不支持这个推理强度，请重新选择。', 'Choose a reasoning effort supported by this model.');
  if (code === 'collab_bot_name_taken') return t('此名称已被项目成员使用，请换一个。', 'Another project member uses this name. Choose a different name.');
  if (code === 'collab_bot_invalid_name') return t('名称中不能含有 @、方括号或换行。', 'Use a name without @, square brackets or line breaks.');
  if (code === 'collab_bot_not_found') return t('这个 Bot 已被移除。', 'This bot has been removed.');
  if (code === 'collab_bot_create_conflict') return t('上次创建的 Bot 配置已变更。请在侧栏找到它后继续编辑。', 'The bot from the previous creation attempt has changed. Open it from the sidebar to edit it.');
  if (code === 'collab_bot_busy') return t('这个 Bot 还有待处理的回复，完成后可移除。', 'Wait for this bot’s pending replies before removing it.');
  if (code === 'collab_workspace_name_taken') return t('项目里已有同名工作区，请换一个名称。', 'A workspace in this project already uses that name.');
  if (code === 'collab_workspace_invalid_name') return t('请输入单行工作区名称。', 'Enter a single-line workspace name.');
  if (code === 'collab_workspace_host_unavailable') return t('主机未加入这个项目或已停用。请选择可用主机。', 'Select an enabled host in this project.');
  if (code === 'collab_workspace_agent_unavailable') return t('此主机上的代理已变更，请重新选择。', 'Select an available agent on this host.');
  if (code === 'collab_workspace_not_found') return t('此工作区已不可用，请返回项目聊天室。', 'This workspace is unavailable. Return to the project room.');
  if (code === 'collab_workspace_create_conflict') return t('工作区已存在，请从侧栏打开。', 'This workspace already exists. Open it from the sidebar.');
  if (code === 'collab_room_message_conflict') return t('消息标识已被使用，请刷新后重试。', 'This message ID is already in use. Refresh and try again.');
  if (code === 'collab_room_continue_conflict') return t('这条原帖的轮次已变更，请刷新后查看最新进度。', 'This discussion has advanced. Refresh to see its current round.');
  if (code === 'collab_room_continue_unavailable') return t('这条原帖当前无法继续，请查看最新派工和回报。', 'This discussion cannot be continued now. Check its assignments and replies.');
  if (code === 'collab_room_next_stage_required') return t('上一轮已汇总，请填写下一阶段的任务。', 'The previous round was summarized. Describe the next stage to continue.');
  if (code === 'collab_workspace_absolute_required') return t('请输入执行设备上的绝对路径。', 'Enter an absolute path on the worker.');
  if (code === 'collab_workspace_binding_changed') return t('执行节点的项目目录已变更，请刷新后重新选择。', 'The bound project directory changed. Refresh and choose the runtime again.');
  if (code === 'collab_invalid_room_template') return t('当前中继无法创建此聊天室模板。', 'This relay cannot create the selected room template.');
  if (code === 'collab_member_busy') return t('设备正在执行任务。完成后可更改它的设置。', 'Wait for the current task to finish before changing this worker.');
  if (code === 'collab_invalid_schedule') return t('请选择将来的启动时间。', 'Choose a future start time.');
  if (code === 'collab_schedule_already_started') return t('节点已认领这项任务。', 'A worker already claimed this task.');
  if (code === 'collab_gate_prerequisite_pending') return t('请先完成决策门所依赖的任务。', 'Complete the prerequisites before releasing this gate.');
  if (code === 'collab_gate_run_locked') return t('方案已确认或归档，开工决策门已锁定。', 'The plan has been confirmed or archived and its start gate is locked.');
  if (code === 'collab_invalid_dependency') return t('请选择此项目中最多 16 个有效前置任务。', 'Choose up to 16 valid prerequisites from this project.');
  if (code === 'collab_invalid_issue_url') return t('请输入 GitHub、GitLab、Jira 或 Linear 的 HTTPS 工单链接。', 'Enter an HTTPS issue URL for GitHub, GitLab, Jira or Linear.');
  if (code === 'collab_issue_limit') return t('每个任务或 Run 最多可关联 8 个工单。', 'Each task or run can link up to eight issues.');
  if (code === 'collab_project_busy') return t('项目有正在执行的任务。完成后可删除项目。', 'Wait for running tasks to finish before deleting the project.');
  if (code === 'collab_connector_not_approved') return t('此设备需要重新配对。', 'Pair this connector again.');
  if (code === 'collab_invalid_files') return t('每项任务最多可选 32 个共享文件。', 'Select up to 32 shared files per task.');
  if (code === 'collab_task_not_failed') return t('此任务已由其他控制端重新排队。', 'Another controller has already requeued this task.');
  if (code === 'collab_review_agent_required') return t('请选择项目中已启用、已获准的 Antigravity 连接器。', 'Choose an enabled, approved Antigravity connector in this project.');
  if (code === 'collab_review_busy') return t('当前复查结束后可更换复查节点。', 'Wait for the current review to finish before changing the reviewer.');
  if (code === 'collab_review_pending') return t('该任务正在等待复查结果，请查看原任务与复查记录。', 'Check the original task and its review before retrying.');
  if (code === 'collab_file_missing') return t('此任务的共享文件已被移除。', 'A shared file for this task was removed.');
  if (code === 'collab_approval_expired') return t('这次审批请求已失效，请查看任务的最新状态。', 'This approval request expired. Check the latest task status.');
  if (code === 'collab_approval_decided') return t('其他设备已经处理了这次审批。', 'Another device already decided this request.');
  if (code === 'collab_room_retry_confirm') return t('送达结果不明，请先确认原会话没有执行。', 'Verify the original turn before retrying.');
  if (code === 'collab_room_retry_changed') return t('这条回复已更新或属于协作流程，请在原帖查看进度。', 'The reply changed or belongs to a workflow. Check its thread.');
  if (code === 'collab_room_retry_unavailable') return t('此通道当前不可用，请检查连接或改选其他成员。', 'Check the channel or choose another member.');
  if (code === 'collab_room_busy') return t('聊天室正在处理多条回复，请稍候重试。', 'Several replies are still pending. Retry in a moment.');
  if (code === 'collab_memory_conflict') return t('项目记忆已更新，请刷新后重新编辑。', 'This entry changed. Refresh and edit it again.');
  if (code === 'collab_memory_invalid') return t('每条记忆需填写 1 至 1200 字，每个项目最多 32 条。', 'Use 1–1,200 characters per entry and up to 32 entries per project.');
  if (code === 'collab_managed_backup_required') return t('请先启用托管并设置候补节点。', 'Enable managed mode and add a backup first.');
  if (code === 'collab_managed_policy_invalid') return t('托管限额无效，请检查输入范围。', 'Review the managed limits and try again.');
  if (code === 'collab_failover_invalid') return t('候补节点不可用，请重新选择项目中已启用的 Codex 或 agy。', 'Choose an enabled Codex or agy worker in this project.');
  if (code === 'collab_managed_unavailable') return t('无法启用托管。请检查尚书省是否为总指挥，以及执行节点和 Git 仓库配置。', 'Managed mode is unavailable. Check the default coordinator, workers and Git repository.');
  if (code === 'collab_court_offices_unavailable') return t('请在项目设置中检查中书省、门下省是否已启用，并确认它们的 Agent 通道在线后再发送。', 'Check that the Secretariat and Chancellery are enabled in project settings and that their agent channels are online, then send again.');
  if (code === 'collab_room_invalid_targets' || code === 'collab_unknown_target') return t('邀请的 Agent 已变更，请重新选择。', 'Invited agents have changed. Select their names again.');
  if (code === 'collab_mention_ambiguous') return t('多个项目成员使用这个名称。请从 @ 候选列表选择具体成员。', 'Several project members use this name. Choose a member from the @ suggestions.');
  if (code === 'collab_mention_unknown' || code === 'collab_mention_invalid') return t('请从 @ 候选列表选择已启用的项目成员。', 'Choose an enabled project member from the @ suggestions.');
  if (code === 'collab_web_search_unavailable') return t('请选择支持联网搜索的 Agent。', 'Choose an agent that supports web search.');
  if (/^collab_(publication|delivery|worker)_|^room_attachment_/.test(code) || code === 'git_baseline_missing' || code === 'workspace_unavailable') return publicationIssue(code);
  return code;
}

export default function CollaborationBoard({ request, hostRequest, researchPanel, revision, directRevisions, relayOnline, deviceIds, onlineIds, labels, onClose, view, setView, isOwner }: BoardProps) {
  const [projects, setProjects] = useState<CollabProject[] | null>(null);
  const [viewerId, setViewerId] = useState<string>();
  const [directDevices, setDirectDevices] = useState<DirectDevice[]>([]);
  const [center, setCenter] = useState<CenterView | undefined>(() => {
    const value = !researchPanel && new URLSearchParams(window.location?.search).get('center');
    return value === 'tasks' || value === 'deliveries' ? value : undefined;
  });
  function changeCenter(next?: CenterView) {
    setCenter(next);
    if (!window.location?.href) return;
    const url = new URL(window.location.href);
    if (next) url.searchParams.set('center', next);
    else url.searchParams.delete('center');
    window.history.replaceState(window.history.state, '', url);
  }
  const [channels, setChannels] = useState<Channel[]>([]);
  const [botArkMode, setBotArkMode] = useState<BotArkMode>('desktop');
  const [botArkNodes, setBotArkNodes] = useState<BotArkNodes>();
  const [checks, setChecks] = useState<AgentHealth[]>([]);
  const [showHealth, setShowHealth] = useState(false);
  const [replyOptions, setReplyOptions] = useState<Record<string, 'confirm' | 'ready'>>();
  const [catalog, setCatalog] = useState<CatalogEntry[]>([]);
  const [canManageChannels, setCanManageChannels] = useState(false);
  const [canApproveRoomTools, setCanApproveRoomTools] = useState(false);
  const [canContinueCourt, setCanContinueCourt] = useState(false);
  const [coordinatorRoomTemplate, setCoordinatorRoomTemplate] = useState(false);
  const [threeProvincesRoomTemplate, setThreeProvincesRoomTemplate] = useState(false);
  const [initialSelection] = useState(() => initialWorkspaceSelection(window.location?.search || '', !!researchPanel));
  const [researchAlias, setResearchAlias] = useState(initialSelection.research);
  const [selectedId, setSelectedId] = useState(initialSelection.projectId);
  const [spaceId, setSpaceId] = useState(initialSelection.workspaceId);
  const [roomJump, setRoomJump] = useState<{ projectId: string; workspaceId: string; id: string }>();
  const [creatingWorkspace, setCreatingWorkspace] = useState(false);
  const [nativeWorkspace, setNativeWorkspace] = useState<NativeWorkspace>();
  const [selectedWorker, setSelectedWorker] = useState('');
  const [creating, setCreating] = useState(false);
  const [saving, setSaving] = useState(false);
  const busy = saving || !relayOnline;
  const [readError, setReadError] = useState('');
  const [writeError, setWriteError] = useState('');
  const [refresh, setRefresh] = useState(0);
  const mutating = useRef(false);
  const includeDirectDevices = center === 'tasks';
  useEffect(() => {
    if (!relayOnline || !includeDirectDevices) return;
    function refreshDevices() {
      if (!document.hidden) setRefresh(value => value + 1);
    }
    const timer = window.setInterval(refreshDevices, 12_000);
    document.addEventListener('visibilitychange', refreshDevices);
    return () => {
      window.clearInterval(timer);
      document.removeEventListener('visibilitychange', refreshDevices);
    };
  }, [relayOnline, includeDirectDevices]);
  useEffect(() => {
    if (researchPanel || view !== 'board') return;
    const params = new URLSearchParams(window.location?.search);
    if (params.get('section') === 'inspect') void loadWorktreeInspector().catch(() => {});
    else if (params.get('run') && !params.has('section')) void loadRunWorkbench().catch(() => {});
  }, [researchPanel, view]);
  const project = researchPanel || researchAlias ? findResearchProject(projects ?? []) : selectedId ? projects?.find(item => item.id === selectedId) : projects?.[0];
  const space = !researchPanel ? project?.workspaces?.find(item => item.id === spaceId) : undefined;
  const missingProject = Boolean(selectedId && projects !== null && !project);

  function selectProject(id: string) {
    if (id !== selectedId && selectedId) setSpaceId('');
    setSelectedId(id);
    if (!window.location?.href) return;
    const url = new URL(window.location.href);
    if (researchAlias) {
      for (const key of ['research', 'workspace', 'run', 'run-view', 'layout', 'popout']) url.searchParams.delete(key);
      url.searchParams.set('section', 'room');
      setResearchAlias(false);
    }
    if (url.searchParams.get('project') !== id) {
      if (selectedId) url.searchParams.delete('workspace');
      url.searchParams.delete('run');
      url.searchParams.delete('run-view');
    }
    if (id) url.searchParams.set('project', id);
    else url.searchParams.delete('project');
    window.history.replaceState(window.history.state, '', url);
  }

  function openWorkspace(projectId: string, workspaceId: string, messageId?: string) {
    selectProject(projectId);
    setSpaceId(workspaceId);
    setRoomJump(messageId ? { projectId, workspaceId, id: messageId } : undefined);
    setCreatingWorkspace(false);
    setCreating(false);
    setView('board');
    setWriteError('');
    setRefresh(value => value + 1);
    if (!window.location?.href) return;
    const url = new URL(window.location.href);
    if (workspaceId) url.searchParams.set('workspace', workspaceId);
    else url.searchParams.delete('workspace');
    url.searchParams.set('section', 'room');
    for (const key of ['run', 'run-view', 'layout', 'popout']) url.searchParams.delete(key);
    window.history.replaceState(window.history.state, '', url);
  }

  useEffect(() => {
    if (project && window.location?.href && (!selectedId || (researchPanel && selectedId !== project.id))) selectProject(project.id);
  }, [selectedId, project?.id, researchPanel, researchAlias]);

  useEffect(() => {
    if (!relayOnline) return;
    let current = true;
    request<{ projects: CollabProject[]; viewerId?: string; directDevices?: DirectDevice[]; agentHealth?: AgentHealth[]; replyOptions?: Record<string, 'confirm' | 'ready'>; agentCatalog?: CatalogEntry[]; channels?: Channel[]; botArkMode?: BotArkMode; botArkNodes?: BotArkNodes; canManageChannels?: boolean; canApproveRoomTools?: boolean; canContinueCourt?: boolean; coordinatorRoomTemplate?: boolean; threeProvincesRoomTemplate?: boolean; nativeWorkspace?: NativeWorkspace }>('collab.list', { projectId: selectedId, ...(spaceId && { workspaceId: spaceId }), ...(includeDirectDevices && { includeDirectDevices }) }).then(response => {
      if (current) {
        setDirectDevices(response.directDevices ?? []);
        setProjects(response.projects); setViewerId(response.viewerId); setChannels(response.channels ?? []);
        setBotArkMode(response.botArkMode ?? 'desktop');
        setBotArkNodes(response.botArkNodes);
        setCatalog(response.agentCatalog ?? []);
        setChecks(response.agentHealth ?? []);
        setReplyOptions(response.replyOptions);
        setCoordinatorRoomTemplate(response.coordinatorRoomTemplate === true);
        setThreeProvincesRoomTemplate(response.threeProvincesRoomTemplate === true);
        setNativeWorkspace(response.nativeWorkspace);
        setCanManageChannels(response.canManageChannels === true);
        setCanApproveRoomTools(response.canApproveRoomTools === true);
        setCanContinueCourt(response.canContinueCourt === true);
        setReadError('');
      }
    }).catch(error => { if (current) setReadError(errorLabel(error)); });
    return () => { current = false; };
  }, [request, revision, refresh, relayOnline, selectedId, spaceId, includeDirectDevices]);

  function applyProject(updated: CollabProject) {
    setProjects(previous => {
      const list = previous ?? [];
      return list.some(item => item.id === updated.id)
        ? list.map(item => item.id === updated.id ? updated : item) : [...list, updated];
    });
  }

  const commit: Commit = async (action, payload, onError = setWriteError) => {
    if (mutating.current || !relayOnline) return;
    mutating.current = true;
    setSaving(true);
    setWriteError('');
    try {
      if (action === 'collab.deleteProject') {
        await request(action, payload);
        setProjects(previous => previous?.filter(item => item.id !== payload.projectId) ?? []);
        selectProject('');
        return;
      }
      const { project: updated } = await request<{ project: CollabProject }>(action, payload);
      applyProject(updated);
      return updated;
    } catch (error) {
      onError(errorLabel(error), error instanceof Error ? error.message : String(error));
    } finally {
      setSaving(false);
      mutating.current = false;
    }
  };

  async function createProject(payload: Record<string, unknown>) {
    const created = await commit('collab.createProject', payload);
    if (!created) return;
    if (created.coordinatorRoom) openWorkspace(created.id, '');
    else { selectProject(created.id); setCreating(false); }
  }

  const wrongResearchAccount = researchPanel && (!researchPanel.accountId || researchPanel.accountId !== viewerId);
  const researchUnavailable = wrongResearchAccount || ((researchPanel || researchAlias) && !project);
  return <main className="collab-board workspace-page" data-workspace-view={view} aria-label={researchPanel ? '资料聊天室' : undefined} aria-labelledby={researchPanel ? undefined : 'collab-title'}>
    {!researchPanel &&
    <header className="collab-head"><div className="workspace-head-inner">
      <div className="workspace-brand"><BrandMark className="workspace-brand-mark" size={24} />
        <span className="workspace-brand-name">AI Anywhere</span>
        <h1 id="collab-title">{view === 'board' ? t('协作工作台', 'Team workspace') : t('连接其他 Agent', 'Connect another agent')}</h1></div>
      {projects && projects.length > 0 && <div className="workspace-project-switch">
        <select aria-label={t('共享项目', 'Shared project')} value={project?.id || ''} disabled={busy} onChange={event => {
          selectProject(event.target.value); setCreating(false); setWriteError('');
        }}>
          {(missingProject || (researchAlias && !project)) && <option value="" disabled>{t('选择项目', 'Choose a project')}</option>}
          {projects.map(item => <option key={item.id} value={item.id}>{item.name}</option>)}
        </select>
        <button type="button" className="workspace-project-add" aria-label={creating ? t('取消', 'Cancel') : t('新建项目', 'New project')}
          title={creating ? t('取消', 'Cancel') : t('新建项目', 'New project')} disabled={busy}
          onClick={() => { setCreating(value => !value); setWriteError(''); }}><span aria-hidden="true">{creating ? '×' : '+'}</span></button>
      </div>}
      <div className="workspace-head-actions">
        <button type="button" className="center-launch" aria-label={t('全局任务指挥中心', 'Task center')} title={t('全局任务指挥中心', 'Task center')} aria-haspopup="dialog" onClick={() => changeCenter('tasks')}>
          <svg viewBox="0 0 24 24" width="17" height="17" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" fill="none" aria-hidden="true"><path d="m3 6 2 2 4-5m-6 11 2 2 4-5M13 6h8m-8 8h8M3 21h18" /></svg>
          <span>{t('任务指挥中心', 'Task center')}</span>
        </button>
        <button type="button" className="center-launch" aria-label={t('成果交付中心', 'Deliveries')} title={t('成果交付中心', 'Deliveries')} aria-haspopup="dialog" onClick={() => changeCenter('deliveries')}>
          <svg viewBox="0 0 24 24" width="17" height="17" stroke="currentColor" strokeWidth="1.8" strokeLinejoin="round" fill="none" aria-hidden="true"><path d="m3 7 9-5 9 5v10l-9 5-9-5zm0 0 9 5 9-5m-9 5v10M7.5 4.5l9 5" /></svg>
          <span>{t('成果交付', 'Deliveries')}</span>
        </button>
        <button type="button" className="center-launch" aria-label={t('Agent 健康中心', 'Agent health')} title={t('Agent 健康中心', 'Agent health')} aria-haspopup="dialog" onClick={() => setShowHealth(true)}>
          <svg viewBox="0 0 24 24" width="17" height="17" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" fill="none" aria-hidden="true"><path d="M2 12h5l3-9 4 18 3-9h5" /></svg>
          <span>{t('通道健康', 'Health')}</span>
        </button>
        <AndroidDownloadLink />
        <WorkspaceSuiteControl
          project={project}
          agents={catalog
            .filter(agent => project?.members.some(member => member.deviceId === agent.id && member.enabled))
            .map(agent => ({ id: agent.id, name: agent.roomName || agent.name, runtime: agent.runtime, online: agent.online ?? onlineIds.includes(agent.id) }))}
        />
        <a className="workspace-back" href="/" onClick={event => {
          if (!event.ctrlKey && !event.metaKey && !event.shiftKey && !event.altKey) { event.preventDefault(); onClose(); }
        }} aria-label={t('返回直聊', 'Direct chat')} title={t('返回直聊', 'Direct chat')}>
          <span aria-hidden="true">←</span><span className="workspace-back-label">{t('返回直聊', 'Direct chat')}</span>
        </a>
      </div>
    </div></header>}
    <div className="collab-body">
      {!relayOnline && <p role="status">{t('正在重新连接中继…', 'Reconnecting to the relay…')}</p>}
      {readError && <div role="alert" className="collab-error">{readError} <button type="button" disabled={!relayOnline} onClick={() => setRefresh(value => value + 1)}>{t('重新加载', 'Reload')}</button></div>}
      {writeError && <p role="alert" className="collab-error">{writeError}</p>}
      {projects === null && !readError && <p role="status">{t('正在读取项目…', 'Loading projects…')}</p>}
      {projects !== null && researchUnavailable && <p role="status">{wrongResearchAccount
        ? t('请登录资料项目所在的团队账号。', 'Sign in to the team that owns the research room.')
        : t('未找到唯一的资料聊天室。请先在工作台确认资料项目。', 'Cannot identify a single research room. Check the research project in the workspace.')}</p>}
      {projects !== null && !researchUnavailable && !researchAlias && <>
        {view !== 'board' && <nav className="collab-connect-nav" aria-label={t('Agent 接入方式', 'Agent connection type')}>
          <button type="button" aria-pressed={view === 'local'} onClick={() => setView('local')}>{t('本地 Agent', 'Local agent')}</button>
          {canManageChannels && <button type="button" aria-pressed={view === 'api'} onClick={() => setView('api')}>{t('模型 API', 'Model API')}</button>}
          {canManageChannels && <button type="button" aria-pressed={view === 'botark'} onClick={() => setView('botark')}>{botArkMode === 'cloud' ? 'Muse / Dot / Cue' : 'Muse / Dot'}</button>}
          <button type="button" onClick={() => setView('board')}>{t('返回协作工作台', 'Back to team workspace')}</button>
        </nav>}
        {view === 'api' && canManageChannels && <AgentChannelsPanel key={view + (creating ? 'new-project' : project?.id ?? '')}
          channels={channels} botArkMode={botArkMode} botArkNodes={botArkNodes} project={creating ? undefined : project} initialOpen={view === 'api'}
          request={request} online={relayOnline} refresh={() => setRefresh(value => value + 1)} />}
        {view === 'botark' && (canManageChannels ? <BotArkPanel key={botArkMode} mode={botArkMode} nodes={botArkNodes} project={creating ? undefined : project} channels={channels} request={request} online={relayOnline}
          refresh={() => setRefresh(v => v + 1)} /> : <p>{t('请由团队管理员连接个人助手。', 'A team owner can connect personal assistants.')}</p>)}
        {view === 'local' && <LocalAgentPanel request={request} isOwner={isOwner} online={relayOnline}
          onApproved={id => {setSelectedWorker(id); setRefresh(value => value + 1);}} />}
        {missingProject && !creating ? <section className="collab-section" role="status">
          <h3>{t('项目不可用', 'Project unavailable')}</h3>
          <p>{projects.length ? t('此链接的项目已移除或无法访问。请在上方选择要打开的项目。', 'This project was removed or is unavailable. Choose a project above.')
            : t('当前没有可用的共享项目。', 'There are no available shared projects.')}</p>
          {!projects.length && <button type="button" disabled={busy} onClick={() => setCreating(true)}>{t('新建项目', 'New project')}</button>}
        </section> : creating || !project
          ? <CreateProjectForm busy={busy} source={project} allowCoordinator={isOwner && coordinatorRoomTemplate}
              allowThreeProvinces={isOwner && threeProvincesRoomTemplate}
              routes={catalog.filter(route => {
                if (!(route.online ?? onlineIds.includes(route.id))) return false;
                const channel = channels.find(item => item.id === route.id);
                return !channel || (channel.enabled && !historicalChannel(channel, botArkMode));
              })} create={createProject} />
          : view === 'local' ? <section className="collab-section collab-fields"><h3>{t('将设备加入项目', 'Add the worker to a project')}</h3>
              <WorkerForm project={project} deviceIds={catalog.filter(c => !c.id.startsWith('api:')).map(c => c.id)}
                onlineIds={onlineIds} labels={{...labels, ...Object.fromEntries(catalog.map(c => [c.id, c.name]))}}
                busy={busy} commit={commit} selected={selectedWorker} onSelect={setSelectedWorker} />
            </section>
          : view === 'board' && !researchPanel && spaceId && !space ? <section role="status" className="collab-section">
            <h3>{t('工作区不可用', 'Workspace unavailable')}</h3>
            <button onClick={() => openWorkspace(project.id, '')}>{t('返回项目聊天室', 'Return to project chat')}</button>
          </section> : view === 'board' && <ProjectWorkspace key={JSON.stringify([viewerId,project.id,spaceId])} project={project} space={space} researchPanel={researchPanel} flowOwner={isOwner} writeError={writeError}
              directRevisions={directRevisions} relayOnline={relayOnline}
              openSpace={(id, messageId) => openWorkspace(project.id, id, messageId)}
              requestedMessage={roomJump?.projectId === project.id && roomJump.workspaceId === (space?.id ?? '') ? roomJump : undefined}
              messageOpened={() => setRoomJump(undefined)} createWorkspace={() => setCreatingWorkspace(true)} viewerId={viewerId} deviceIds={deviceIds} onlineIds={onlineIds}
              labels={labels} busy={busy} commit={commit} request={request} revision={revision} hostRequest={isOwner ? hostRequest : undefined}
              nativeWorkspace={isOwner && nativeWorkspace?.projectId === project.id && nativeWorkspace.workspaceId === space?.id ? nativeWorkspace : undefined}
              channels={channels} replyOptions={replyOptions} botArkMode={botArkMode} botArkNodes={botArkNodes} catalog={catalog} canManageChannels={canManageChannels} canApproveRoomTools={canApproveRoomTools} canContinueCourt={canContinueCourt} connectAgent={() => setView('local')} connectPersonal={() => setView('botark')} refresh={() => setRefresh(value => value + 1)} />}
        {creatingWorkspace && project && <Suspense fallback={null}><CreateWorkspaceDialog projects={projects} initialProjectId={project.id} catalog={catalog}
          busy={busy} owner={isOwner} request={request} commit={commit} applyProject={applyProject} open={openWorkspace} close={() => setCreatingWorkspace(false)} /></Suspense>}
      </>}
    </div>
    {showHealth && !researchPanel && <Suspense fallback={null}>
      <AgentHealthPanel checks={checks} catalog={catalog} owner={canManageChannels} online={relayOnline} request={request}
        close={() => setShowHealth(false)} openSettings={native => { setShowHealth(false); setView(native ? 'botark' : 'api'); }} />
    </Suspense>}
    {!researchPanel && center && projects && <Suspense fallback={<p role="status">{t('加载中…', 'Loading…')}</p>}>
      <WorkCenter key={viewerId} policy={{ canManage: canManageChannels, busy, commit }} view={center} changeView={changeCenter} projects={projects} devices={directDevices} viewerId={viewerId}
        request={request} online={relayOnline} error={readError} refresh={() => setRefresh(value => value + 1)}
        name={id => directDevices.find(item => item.deviceId === id)?.name ?? catalog.find(item => item.id === id)?.name ?? environmentDisplayName(id, labels)}
        openThread={(projectId, workspaceId, messageId) => { changeCenter(); openWorkspace(projectId, workspaceId, messageId); }} />
    </Suspense>}
  </main>;
}

function ManagedCourtSettings({ project, busy, canManage, commit }: {
  project: CollabProject; busy: boolean; canManage: boolean; commit: Commit;
}) {
  const room = project.coordinatorRoom!;
  const [managed, setManaged] = useState(room.managed === true);
  const [directory, setDirectory] = useState(room.managedWorkspace ?? '');
  const ready = project.coordinatorId === room.leadBotId;
  const changed = managed !== !!room.managed || (managed && directory.trim() !== (room.managedWorkspace ?? ''));
  const title = t('总指挥托管模式', 'Managed coordinator mode');
  const { maxReworks } = managedPolicy(project);
  return <section className="collab-section" aria-label={title}>
    <h3>{title} 4.0 · {room.managed ? t('已开启', 'On') : t('已关闭', 'Off')}</h3>
    <p className="collab-help">{t('仅团队管理员发起的新任务和「继续原帖」可自动执行。尚书省派工，门下省验收。', 'Only new tasks and thread continuations from the team owner run automatically. The coordinator delegates and the Chancellery checks the results. ')}
      {maxReworks === 0 ? t('自动返工已关闭。', 'Automatic rework is off.') :
        t(`最多返工 ${maxReworks} 次。缺少凭据时只补验，有问题的部门单独返工。`,
          `Rework limit: ${maxReworks}. Only the affected teams rerun. Missing evidence triggers verification.`)}</p>
    <p className="collab-help">{t('工部使用电脑上的 Codex 在已授权仓库的独立工作树里改代码、回传测试记录。写入接管需单独授权。不会自动合并或发布。', 'The Ministry of Works starts edits with Codex in an isolated worktree of an authorized repository. Write handover needs a separate grant. Merges and deployments remain manual.')}</p>
    <p className="collab-help">{t('把需要的安装包、设备和截图写进任务要求。原帖和任务中心会显示验收清单及尚缺的证据。', 'Specify required builds, devices and screenshots in the request. The thread and task center show a checklist and missing evidence.')}</p>
    {canManage && <div className="collab-fields">
      <label className="collab-check"><input name="managed" type="checkbox" checked={managed}
        disabled={busy || (!ready && !managed)} onChange={event => setManaged(event.target.checked)} />
        {t('启用总指挥托管', 'Enable managed mode')}</label>
      {!ready && <p className="collab-help">{t('请先将项目总指挥切回尚书省。', 'Select the original coordinator first.')}</p>}
      {managed && <label>{t('Git 仓库绝对路径（可选）', 'Absolute Git repository path (optional)')}
        <input type="text" name="managedWorkspace" value={directory} disabled={busy || !ready} spellCheck={false} maxLength={4096}
          placeholder={t('留空使用执行节点的项目目录', 'Defaults to the worker’s project directory')}
          onChange={event => setDirectory(event.currentTarget.value)} />
      </label>}
      <div className="collab-channel-actions"><button className="collab-primary" type="button"
        disabled={busy || !changed || (managed && !ready)}
        onClick={() => void commit('collab.configureCoordinator', { projectId: project.id, coordinatorId: project.coordinatorId ?? null,
          managed, ...(managed && directory.trim() && { managedWorkspace: directory.trim() }) })}>
        {t('保存托管设置', 'Save managed mode')}
      </button></div>
    </div>}
  </section>;
}

function RoomResponderSettings({ project, agents, busy, canManage, commit }: {
  project: CollabProject; agents: RoomAgent[]; busy: boolean; canManage: boolean; commit: Commit;
}) {
  const [draft, setDraft] = useState<string[]>();
  const configured = project.roomResponderIds !== undefined;
  const selected = defaultRoomResponders(agents, COLLAB_ROOM_MAX_TARGETS, draft ?? project.roomResponderIds).map(agent => agent.id);
  const heading = t('聊天室默认回复者', 'Default room responders');

  async function save(ids: string[] | null) {
    if (await commit('collab.configureRoomResponders', { projectId: project.id, roomResponderIds: ids })) setDraft(undefined);
  }

  return <section className="collab-section" aria-label={heading}>
    <h3>{heading}</h3>
    <p className="collab-help">{configured
      ? t('当前使用项目名单。', 'Using this project’s selection.')
      : t('当前由系统自动选择。', 'Using automatic selection.')}{' '}
      {t(`未 @ 成员时，最多由 ${COLLAB_ROOM_MAX_TARGETS} 个成员回复。清空并保存可关闭自动回复。`,
        `Up to ${COLLAB_ROOM_MAX_TARGETS} members reply when nobody is mentioned. Save an empty selection to turn off automatic replies.`)}</p>
    <div className="collab-fields">{agents.map(agent => <label key={agent.id} className="collab-check">
      <input type="checkbox" value={agent.id} checked={selected.includes(agent.id)}
        disabled={!canManage || busy || (!selected.includes(agent.id) && selected.length >= COLLAB_ROOM_MAX_TARGETS)}
        onChange={event => setDraft(event.target.checked ? [...selected, agent.id] : selected.filter(id => id !== agent.id))} />
      {agent.name}</label>)}</div>
    {!agents.length && <p className="collab-help">{t('请先在项目中启用 Agent。', 'Enable an agent in this project first.')}</p>}
    {canManage ? <div className="collab-channel-actions">
      <button type="button" className="collab-primary" disabled={busy || JSON.stringify(selected) === JSON.stringify(project.roomResponderIds)}
        onClick={() => void save(selected)}>{t('保存回复者', 'Save responders')}</button>
      <button type="button" disabled={busy || (!configured && !draft)}
        onClick={() => void save(null)}>{t('恢复自动选择', 'Restore automatic selection')}</button>
    </div> : <p className="collab-help">{t('仅团队管理员可更改默认回复者。', 'Only the team owner can change the default responders.')}</p>}
  </section>;
}

function ProjectWorkspace({ replyOptions, project, space, researchPanel, flowOwner, writeError, openSpace, requestedMessage, messageOpened, createWorkspace, viewerId, deviceIds, onlineIds, labels, busy, commit, request, revision, directRevisions, relayOnline, nativeWorkspace, hostRequest, channels, botArkMode, botArkNodes, catalog, canManageChannels, canApproveRoomTools, canContinueCourt, refresh, connectAgent, connectPersonal }: Devices & {
  researchPanel?: ResearchPanel;
  hostRequest?: HostRequest;
  replyOptions?: Record<string, 'confirm' | 'ready'>;
  flowOwner: boolean;
  writeError: string;
  space?: NamedWorkspace; openSpace(id: string, messageId?: string): void; createWorkspace(): void;
  requestedMessage?: { id: string }; messageOpened(): void;
  project: CollabProject; viewerId?: string; busy: boolean; commit: Commit; request: Request; revision: number; nativeWorkspace?: NativeWorkspace;
  directRevisions?: Record<string, number>; relayOnline: boolean;
  channels: Channel[]; botArkMode: BotArkMode; botArkNodes?: BotArkNodes; catalog: CatalogEntry[]; canManageChannels: boolean; refresh: () => void; connectAgent: () => void; connectPersonal: () => void;
  canApproveRoomTools: boolean;
  canContinueCourt: boolean;
}) {
  const [runId, setRunId] = useState(() => new URLSearchParams(window.location?.search).get('run') || '');
  const [runExecution, setRunExecution] = useState(() => new URLSearchParams(window.location?.search).get('run-view') === 'execution');
  const [attachmentForRun, setAttachmentForRun] = useState<RoomAttachment>();
  const [tab, setTab] = useState<ProjectSection>(() => {
    const section = new URLSearchParams(window.location?.search).get('section');
    if (section === 'native' || section === 'room' || section === 'tasks' || section === 'files' || section === 'settings' || section === 'inspect') return section;
    return runId ? 'runs' : 'room';
  });
  const [legacyNative, setLegacyNative] = useState(() => new URLSearchParams(window.location?.search).get('layout') === 'desktop');
  const [dock, setDock] = useState<{ primary: DockPane; focusRequest: number }>(() => ({
    primary: tab === 'runs' || tab === 'inspect' || tab === 'native' ? tab : 'room', focusRequest: 0,
  }));
  const [engineering, setEngineering] = useState(() => {
    if (legacyNative || tab === 'native' || tab === 'inspect') return true;
    try { return localStorage.getItem('bridge.workspace.mode') === 'engineering'; } catch { return false; }
  });
  const [drawerVisited, setDrawerVisited] = useState(tab === 'tasks' || tab === 'files' || tab === 'settings');
  const drawer = useRef<HTMLDialogElement>(null);
  const [runCreating, setRunCreating] = useState(false);
  const [inspection, setInspection] = useState<{ id: string; request: number }>();
  const [requestedMention, setRequestedMention] = useState<{ id: string }>();

  const [taskDraft, setTaskDraft] = useState<{ text: string; target?: string }>();
  const titleField = useRef<HTMLInputElement>(null);
  const [fileIds, setFileIds] = useState<string[]>([]);
  const [taskMode, setTaskMode] = useState('plan');
  const parallel = taskMode === 'parallel';
  const [targetId, setTargetId] = useState(space?.routeId ?? '');
  const [contributors, setContributors] = useState<string[]>([]);
  const lastSubmission = useRef({ signature: '', id: '' });
  const [confirmDelete, setConfirmDelete] = useState(false);
  const [selectedWorker, setSelectedWorker] = useState('');
  const availableMembers = project.members.filter(member => {
    const channel = channels.find(c => c.id === member.deviceId);
    return !channel || (channel.enabled && !historicalChannel(channel, botArkMode));
  });
  const [botEditor, setBotEditor] = useState<string>();
  const [chatBotId, setChatBotId] = useState<string>();
  const [showBotActivity, setShowBotActivity] = useState(false);
  const botDrafts = useRef(new Map<string, DirectDraft>());
  const chatBot = project.bots?.find(bot => bot.id === chatBotId);
  function openBot(id: string) {
    if (!botDrafts.current.has(id)) botDrafts.current.set(id, { text: '' });
    setChatBotId(id);
    setShowBotActivity(false);
  }
  const enabledMembers = availableMembers.filter(item => item.enabled);
  const searchAgents = catalog.filter(agent => agent.webSearch && enabledMembers.some(member => member.deviceId === agent.id));
  const canSearch = (targetId ? searchAgents.some(agent => agent.id === targetId) : searchAgents.some(agent => !agent.id.startsWith('api:'))) &&
    (!parallel || (contributors.length >= 2 && contributors.every(id => searchAgents.some(agent => agent.id === id))));
  const reviewers = catalog.filter(agent => !agent.id.startsWith('api:') && agent.runtime === 'antigravity' &&
    enabledMembers.some(member => member.deviceId === agent.id));
  const name = (id: string) => {
    const bot = project.bots?.find(item => item.id === id);
    if (bot) return bot.name;
    const entry = catalog.find(agent => agent.id === id);
    if (entry?.roomName) return entry.roomName;
    const channel = channels.find(c => c.id === id);
    if (!channel) return entry?.name || environmentDisplayName(id, labels);
    const display = channelDisplayName(channel, botArkNodes);
    return channels.some(c => c.id !== id && channelDisplayName(c, botArkNodes) === display)
      ? display + ' · ' + id.replace(/^api:/, '').slice(0, 8) : display;
  };
  const availability = (id: string) => {
    const channel = channels.find(c => c.id === id);
    if (!channel) return onlineIds.includes(id) ? t('在线', 'Online') : t('离线', 'Offline');
    if (historicalChannel(channel, botArkMode)) return t('历史通道 · 当前模式不可用', 'Historical channel · unavailable in this mode');
    if (!channel.enabled) return t('通道已暂停', 'Channel paused');
    if (isBotArkProvider(channel.provider)) return t('已绑定 BotArk 账号', 'BotArk account linked');
    return channel.provider === 'dot' ? t('已配置事件桥', 'Event bridge configured') : t('API 已启用', 'API enabled');
  };
  const projectAgents = catalog.filter(agent => enabledMembers.some(member => member.deviceId === agent.id)).map(agent => ({
    ...agent, workspace: enabledMembers.find(member => member.deviceId === agent.id)?.workspace, name: name(agent.id), aliases: [...agent.aliases, agent.name], availability: availability(agent.id), online: agent.online ?? onlineIds.includes(agent.id),
  }));
  const chatBots = projectRoomBots(project.bots, projectAgents);
  const roomAgents = [...projectAgents, ...chatBots];
  const railAgents: FusionRailAgent[] = projectAgents.map(agent => {
    const channel = channels.find(item => item.id === agent.id);
    const assistant = isBotArkProvider(channel?.provider ?? agent.runtime) || agent.runtime === 'dot' || channel?.provider === 'dot';
    return { id: agent.id, name: agent.name, group: assistant ? 'assistant' : agent.id.startsWith('api:') ? 'api' : 'device',
      online: agent.online, availability: agent.availability,
      workspace: enabledMembers.find(member => member.deviceId === agent.id)?.workspace };
  });
  for (const bot of project.bots ?? []) {
    const route = projectAgents.find(agent => agent.id === bot.routeId);
    railAgents.push({ id: bot.id, name: bot.name, online: !!route?.online, group: 'bot',
      availability: route ? route.name + ' · ' + route.availability : t('节点未启用', 'Runtime disabled') });
  }
  const tasks = project.tasks.filter(task => !task.roomMessageId && !task.publicationId).sort((a, b) => b.createdAt - a.createdAt);
  const loadPatch = async (taskId: string) => (await request<{content: string}>('collab.taskPatch', { projectId: project.id, taskId })).content;

  async function submitTask(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = event.currentTarget;
    const data = new FormData(form);
    const title = String(data.get('title') ?? '').trim();
    const instructions = String(data.get('instructions') ?? '').trim();
    if (!title) return;
    const target = String(data.get('target') ?? '');
    const dependency = String(data.get('dependency') ?? '');
    const payload = { projectId: project.id, title, instructions, targetDeviceId: target, fileIds, worktreeMode: data.get('worktreeMode'),
      workspaceEdits: selectedWorkspaceEdits(data), ...(data.get('webSearch') === 'on' && { webSearch: true }) };
    let updated;
    if (parallel) {
      const parts = availableMembers.filter(member => contributors.includes(member.deviceId)).map(member => ({
        deviceId: member.deviceId, scope: String(data.get('scope-' + member.deviceId) || '').trim(),
      }));
      const workflow = { ...payload, parts, expectedOutput: String(data.get('expectedOutput') || '').trim() };
      const signature = JSON.stringify(workflow);
      if (lastSubmission.current.signature !== signature) lastSubmission.current = { signature, id: crypto.randomUUID() };
      updated = await commit('collab.addWorkflow', { ...workflow, workflowId: lastSubmission.current.id });
    } else {
      const scheduled = String(data.get('notBefore') ?? '');
      const single = { ...payload, dependsOnTaskId: dependency, ...(scheduled && { notBefore: new Date(scheduled).getTime() }) };
      if (scheduled) {
        const signature = JSON.stringify(single);
        if (lastSubmission.current.signature !== signature) lastSubmission.current = { signature, id: crypto.randomUUID() };
      }
      updated = await commit('collab.addTask', { ...single, ...(scheduled && { scheduleId: lastSubmission.current.id }) });
    }
    if (updated) { form.reset(); setTaskDraft(undefined); setTargetId(parallel ? enabledMembers[0]?.deviceId || '' : ''); setFileIds([]); lastSubmission.current.signature = ''; }
  }

  function toggleMember(item: CollabMember) {
    return commit('collab.configureMember', { projectId: project.id, deviceId: item.deviceId, workspace: item.workspace, enabled: !item.enabled });
  }

  function assignMessage(text: string, target?: string) {
    setTaskDraft({ text, target });
    setTargetId(target && enabledMembers.some(member => member.deviceId === target) ? target : '');
    setTaskMode('simple');
    selectTab('tasks');
  }
  function focusPane(pane: DockPane) {
    setDock(previous => ({ primary: pane, focusRequest: previous.focusRequest + 1 }));
  }

  function writeLocation(section: ProjectSection, selectedRun: string, execution = false) {
    if (!window.location?.href) return;
    const url = new URL(window.location.href);
    url.searchParams.delete('layout');
    if (section === 'runs') url.searchParams.delete('section');
    else url.searchParams.set('section', section);
    if (selectedRun && (section === 'runs' || section === 'inspect')) url.searchParams.set('run', selectedRun);
    else url.searchParams.delete('run');
    if (execution && selectedRun && section === 'runs') url.searchParams.set('run-view', 'execution');
    else url.searchParams.delete('run-view');
    window.history.replaceState(window.history.state, '', url);
    setLegacyNative(false);
  }

  function openRun(id: string, section?: 'execution') {
    setChatBotId(undefined);
    setRunId(id);
    setRunExecution(section === 'execution');
    setRunCreating(false);
    setInspection(undefined);
    setTab('runs');
    focusPane('runs');
    writeLocation('runs', id, section === 'execution');
  }

  function createRun() {
    openRun('');
    setRunCreating(true);
  }

  function inspectTask(task: CollabTask) {
    setChatBotId(undefined);
    setEngineering(true);
    setRunId(task.publicationId ?? '');
    setRunExecution(false);
    setInspection(previous => ({ id: task.id, request: (previous?.request ?? 0) + 1 }));
    setTab('inspect');
    focusPane('inspect');
    writeLocation('inspect', task.publicationId ?? '');
  }

  function changeMode(value: boolean) {
    if (value === engineering) return;
    if (!value) selectTab('room');
    setEngineering(value);
    try { localStorage.setItem('bridge.workspace.mode', value ? 'engineering' : 'simple'); } catch { /* Keep the mode for this visit. */ }
  }

  function selectTab(value: ProjectSection) {
    setChatBotId(undefined);
    if (value === 'native' || value === 'inspect') setEngineering(true);
    if (value === 'tasks' || value === 'files' || value === 'settings') setDrawerVisited(true);
    setTab(value);
    if (value === 'runs' || value === 'room' || value === 'inspect' || value === 'native') focusPane(value);
    writeLocation(value, runId, runExecution);
  }

  function mentionAgent(id: string) {
    selectTab('room');
    setRequestedMention({ id });
  }

  function openBotRoomMessage(id: string) {
    const message = project.roomMessages?.find(item => item.id === id);
    if (!message) return;
    setChatBotId(undefined);
    openSpace(message.workspaceId ?? '', id);
  }

  useEffect(() => {
    if (requestedMessage) selectTab('room');
  }, [requestedMessage]);

  const commitRoom: Commit = (action, payload, onError) => commit(action, space && (action === 'collab.room.send' || action === 'collab.publishTask')
    ? { ...payload, workspaceId: space.id } : payload, onError);
  const tool = tab === 'tasks' || tab === 'files' || tab === 'settings' ? tab : undefined;
  const drawerOpen = !!tool;
  useEffect(() => {
    const dialog = drawer.current;
    if (!dialog || !drawerOpen) return;
    dialog.showModal();
    return () => dialog.close();
  }, [drawerOpen]);
  useEffect(() => {
    if (tab === 'tasks' && taskDraft) titleField.current?.focus();
  }, [taskDraft, tab]);
  function closeDrawer() {
    setTab(dock.primary);
    writeLocation(dock.primary, runId, runExecution);
  }
  if (researchPanel) return <div className="workspace-room-pane">
    <CollaborationRoom replyOptions={replyOptions} project={project} viewerId={viewerId} memberName={name} agents={roomAgents} online={relayOnline} researchPanel={researchPanel}
      busy={busy} canApproveRoomTools={canApproveRoomTools} commit={commitRoom} loadPatch={loadPatch} request={request} />
  </div>;
  const developerTools = <WorkspaceDeveloperTools key={JSON.stringify([project.id, space?.id])} project={project} space={space} requestHost={hostRequest}
    onlineIds={onlineIds} knownIds={deviceIds} name={name} legacy={nativeWorkspace && <OrcaNativeTools projectId={project.id}
      workspaceId={nativeWorkspace.workspaceId} taskId={nativeWorkspace.taskId} request={request} onShowWorktree={() => selectTab('inspect')} />} />;
  if (new URLSearchParams(window.location?.search).get('popout') === '1') return developerTools;
  return <FusionProjectRail engineering={engineering} changeMode={changeMode} project={project} agents={railAgents} currentRunId={runId} currentWorktreeId={inspection?.id} creatingRun={runCreating}
    busy={busy} activeTool={chatBot ? undefined : tool ?? (tab === 'room' || tab === 'native' ? tab : undefined)} selectRun={openRun} createRun={createRun}
    currentBotId={chatBot?.id} selectWorktree={inspectTask} selectAgent={id => project.bots?.some(bot => bot.id === id) ? openBot(id) : mentionAgent(id)}
    selectTool={selectTab} openChat={() => selectTab('room')} name={name}
    currentWorkspaceId={space?.id} selectWorkspace={id => { setChatBotId(undefined); openSpace(id); }} createWorkspace={createWorkspace}
    createBot={canManageChannels ? () => setBotEditor('new') : undefined} editBot={canManageChannels ? setBotEditor : undefined}>
    {botEditor && <Suspense fallback={null}><ProjectBotDialog key={botEditor} bot={project.bots?.find(bot => bot.id === botEditor)} project={project}
      busy={busy} commit={commit} refresh={refresh} routes={projectAgents} close={() => setBotEditor(undefined)} connect={(source, onError) => {
        if (source === 'api') return <AgentChannelsPanel channels={channels} botArkMode={botArkMode} botArkNodes={botArkNodes} project={project}
          request={request} online={!busy} refresh={refresh} initialOpen />;
        if (source === 'assistant') return <BotArkPanel mode={botArkMode} nodes={botArkNodes} project={project} channels={channels} request={request} online={!busy} refresh={refresh} />;
        const workerIds = catalog.filter(agent => !agent.id.startsWith('api:')).map(agent => agent.id);
        return <>{source !== 'manage' && <LocalAgentPanel request={request} online={!busy} isOwner={canManageChannels} onApproved={id => { setSelectedWorker(id); refresh(); }} />}
          <section className="collab-section collab-fields"><h3>{source === 'manage' ? t('项目执行节点', 'Project workers') : t('将节点加入项目', 'Add a runtime to this project')}</h3>
            <WorkerForm project={project} deviceIds={selectedWorker && !workerIds.includes(selectedWorker) ? [] : workerIds} onlineIds={onlineIds}
              labels={{ ...labels, ...Object.fromEntries(catalog.map(agent => [agent.id, agent.name])) }} selected={selectedWorker} onSelect={setSelectedWorker}
              busy={busy} commit={(action, payload) => commit(action, payload, onError)} /></section></>;
      }} /></Suspense>}
    {chatBot && showBotActivity && <Suspense fallback={null}><BotActivityPanel key={chatBot.id} project={project} bot={chatBot}
      runtimeName={name(chatBot.routeId)} runtimeLabel={name} onClose={() => setShowBotActivity(false)}
      onMention={chatBots.some(bot => bot.id === chatBot.id) ? () => mentionAgent(chatBot.id) : undefined}
      onOpenMessage={openBotRoomMessage} /></Suspense>}
    {chatBot && <div className="workspace-dock-region codex-chat-shell project-bot-chat">
      <Suspense fallback={<p role="status">{t('正在打开直聊…', 'Opening chat…')}</p>}>
        <DirectChat key={chatBot.id} channel={{ provider: 'project-bot', projectId: project.id, id: chatBot.id, name: chatBot.name,
          source: [name(chatBot.routeId), chatBot.model].filter(Boolean).join(' · ') }} savedDraft={botDrafts.current.get(chatBot.id)}
          roomHistory={{ project, botId: chatBot.id, canApproveRoomTools, onOpenMessage: openBotRoomMessage }}
          online={relayOnline} channelsLoaded revision={directRevisions?.['project-bot:' + project.id + ':' + chatBot.id] ?? 0} request={request}
          sidebarToggle={<button type="button" className="icon-button" onClick={() => selectTab('room')} title={t('返回项目聊天室', 'Return to project chat')}
            aria-label={t('返回项目聊天室', 'Return to project chat')}>←</button>}
          headerActions={<button type="button" aria-haspopup="dialog" className="project-bot-activity-button" onClick={() => setShowBotActivity(true)}>
            {t('执行情况', 'Activity')}</button>} />
      </Suspense>
    </div>}
    <div className="workspace-dock-region" hidden={!!chatBot}>
      <OrcaWorkspaceDock simple={!engineering} projectId={space ? project.id + '/' + space.id : project.id} primary={dock.primary} focusRequest={dock.focusRequest}
        openNative={legacyNative || tab === 'native'}
        run={runCreating || (project.publications?.length ?? 0) > 0 ? <Suspense fallback={<p role="status">{t('正在打开作业…', 'Opening runs…')}</p>}><PublicationWorkbench key={`${runId}:${runExecution}`}
          project={project} agents={projectAgents} busy={busy} viewerId={viewerId} flowOwner={flowOwner}
          initialExecution={runExecution} selectedId={runId} select={openRun} name={name} commit={commitRoom} loadPatch={loadPatch}
          openSection={selectTab} request={request}
          externalNavigation={{ creating: runCreating, onCreatingChange: setRunCreating }}
          attachmentForRun={attachmentForRun} clearAttachment={() => setAttachmentForRun(undefined)} /></Suspense>
          : <section className="workspace-run-empty"><h3>{t('项目作业', 'Project runs')}</h3>
            <p className="collab-meta">{t(`执行节点在线 ${railAgents.filter(agent => agent.online && agent.group === 'device').length} / ${railAgents.filter(agent => agent.group === 'device').length}`,
              `Workers online ${railAgents.filter(agent => agent.online && agent.group === 'device').length} / ${railAgents.filter(agent => agent.group === 'device').length}`)}</p>
            <div><button type="button" onClick={() => selectTab('room')}>{t('发起群聊讨论', 'Discuss in team chat')}</button>
              <button type="button" onClick={createRun} disabled={busy}>{t('创建对比作业', 'Create a comparison run')}</button>
              <button type="button" onClick={connectAgent}>{t('连接执行设备', 'Connect a worker')}</button></div>
          </section>}
        room={<div className="workspace-room-pane">
          <CollaborationRoom replyOptions={replyOptions} project={project} space={space} viewerId={viewerId} online={relayOnline} memberName={name} loadPatch={loadPatch} busy={busy} canApproveRoomTools={canApproveRoomTools} canContinueCourt={canContinueCourt} commit={commitRoom}
            assign={assignMessage} configure={() => selectTab('settings')} connectPersonal={canManageChannels ? connectPersonal : undefined}
            openRun={openRun} request={request} agents={roomAgents} requestedMention={requestedMention} requestedMessage={requestedMessage} messageOpened={messageOpened}
            useAttachment={file => { setAttachmentForRun(file); if (runId) openRun(runId); else createRun(); }} />
        </div>}
        inspect={<Suspense fallback={<p role="status">{t('正在打开工作树…', 'Opening worktrees…')}</p>}><OrcaWorktreeInspector key={inspection?.request} project={project} request={request}
          selectedRunId={runId || undefined} selectedTaskId={inspection?.id} name={name} /></Suspense>}
        native={developerTools} mobileNative nativeTitle={t('开发工具', 'Developer tools')} />
    </div>
    {drawerVisited && <dialog ref={drawer} className="workspace-tool-drawer" aria-labelledby="workspace-drawer-title"
      onCancel={event => { event.preventDefault(); closeDrawer(); }}
      onClick={event => {
        if (event.target !== event.currentTarget) return;
        const bounds = event.currentTarget.getBoundingClientRect();
        if (event.clientX < bounds.left || event.clientX > bounds.right || event.clientY < bounds.top || event.clientY > bounds.bottom) closeDrawer();
      }}>
      <header><h2 id="workspace-drawer-title">{tool === 'settings' ? t('项目设置', 'Project settings')
        : tool === 'files' ? t('共享文件', 'Shared files') : t('任务队列', 'Task queue')}</h2>
        <button type="button" autoFocus onClick={closeDrawer} aria-label={t('关闭面板', 'Close panel')}>×</button>
      </header>
    {writeError && <p role="alert" className="collab-error">{writeError}</p>}
    {tab === 'files' && <section className="workspace-form-pane" aria-label={t('共享文件', 'Shared files')}>
      <CollaborationFiles projectId={project.id} request={request} revision={revision}
        selected={fileIds} onSelect={setFileIds} language={t('zh-CN', 'en')} />
    </section>}
    <section className="workspace-form-pane" hidden={tab !== 'tasks'} aria-label={t('任务', 'Tasks')}>
    <TaskFlowControls projectId={project.id} tasks={tasks} busy={busy} commit={commit} viewerId={viewerId} owner={flowOwner} />
    <CollaborationTasks tasks={tasks} name={name} busy={busy}
      loadPatch={loadPatch}
      onDecision={(taskId, approvalId, decision) => void commit('collab.decideApproval', { projectId: project.id, taskId, approvalId, decision })}
      onRetry={taskId => void commit('collab.retryTask', { projectId: project.id, taskId })} />
    <section className="collab-section">
      <h3>{t('新任务', 'New task')}</h3>
      <label>{t('调度方式', 'Scheduling')}<select value={taskMode} disabled={busy} onChange={e => {
        setTaskMode(e.target.value); setTargetId(e.target.value === 'parallel' ? enabledMembers[0]?.deviceId || '' : ''); setContributors(enabledMembers.filter(m => !m.deviceId.startsWith('api:')).slice(0, 2).map(m => m.deviceId));
      }}>
        <option value="plan">{t('自动识别任务与依赖', 'Detect tasks and dependencies')}</option>
        <option value="simple">{t('单项任务', 'Single task')}</option>
        <option value="parallel">{t('手动并行分工', 'Assign parallel contributors')}</option>
      </select></label>
      {project.members.some(m => m.deviceId.startsWith('api:')) && <p className="collab-help">{t('指派给 API Agent 时，中继会将项目上下文、所选文件和交接结果发送给对应服务商。', 'Assigning an API agent sends project context, selected files and handoffs to its provider.')}</p>}
      {taskMode === 'plan' ? <CollaborationPlanForm project={{ ...project, members: availableMembers }} agents={catalog.filter(c => enabledMembers.some(m => m.deviceId === c.id))}
        name={name} busy={busy} commit={commit} request={request} revision={revision} /> : <form key={taskDraft ? JSON.stringify(taskDraft) : taskMode} className="collab-fields" onSubmit={submitTask}>
        <label>{t('标题', 'Title')}<input ref={titleField} defaultValue={taskDraft?.text.split(/\r?\n/)[0].slice(0, 160)} name="title" required pattern=".*\S.*" maxLength={160} disabled={busy} /></label>
        <label>{t('任务说明（可选）', 'Instructions (optional)')}<textarea defaultValue={taskDraft?.text.slice(0, 16000)} name="instructions" rows={3} maxLength={16000} disabled={busy}
          placeholder={t('让 Agent 完成什么？如何验证结果？', 'What should the agent do, and how can it verify the result?')} /></label>
        <label>Git worktree<select name="worktreeMode" defaultValue="auto" disabled={busy}>
          <option value="auto">{t('自动 · 在 Git 仓库中隔离', 'Auto · isolate in Git repositories')}</option>
          <option value="required">{t('必须使用 worktree', 'Require a worktree')}</option>
          <option value="off">{t('使用项目原工作目录', 'Use the original project directory')}</option>
        </select></label>
        {parallel && <>
          <p className="collab-help">{t('选择 2 至 8 个连接器，为每项分工写明负责的文件或模块。全部完成后，集成 Agent 会收到每份结果和可用补丁。', 'Select 2–8 workers and assign files or modules to each. The integrator receives their results and available patches after all contributors finish.')}</p>
          {availableMembers.map(member => <div key={member.deviceId}>
            <label className="collab-check"><input type="checkbox" checked={contributors.includes(member.deviceId)}
              disabled={busy || (!contributors.includes(member.deviceId) && contributors.length >= 8)}
              onChange={event => setContributors(event.target.checked ? [...contributors, member.deviceId] : contributors.filter(id => id !== member.deviceId))} />{name(member.deviceId)}</label>
            {contributors.includes(member.deviceId) && <label>{t('负责范围', 'Assigned work')}<textarea required name={'scope-' + member.deviceId} maxLength={2048} rows={2} /></label>}
          </div>)}
          <label>{t('共同验收标准', 'Acceptance criteria')}<textarea required name="expectedOutput" maxLength={2048} rows={2} /></label>
        </>}
        <CollaborationPermissions disabled={busy} />
        <CollaborationWebSearch key={String(canSearch)} disabled={busy || !canSearch} />
        <label>{parallel ? t('负责集成和验证', 'Integrate and verify') : t('分配给', 'Assign to')}<select key={String(parallel)} name="target" disabled={busy} required={parallel} value={targetId} onChange={event => setTargetId(event.target.value)}>
          {!parallel && <option value="">{t('下一个空闲的参与设备', 'Next available worker')}</option>}
          {availableMembers.map(item => <option key={item.deviceId} value={item.deviceId}>
            {name(item.deviceId)} · {availability(item.deviceId)}{!item.enabled && t(' · 已暂停', ' · Paused')}
          </option>)}
        </select></label>
        {!parallel && <label>{t('最早启动时间（可选，本地时间）', 'Earliest start (optional, local time)')}
          <input type="datetime-local" name="notBefore" disabled={busy} /></label>}
        {!parallel && tasks.length > 0 && <label>{t('等待任务', 'Wait for task')}<select aria-label={t('等待任务', 'Wait for task')} name="dependency" defaultValue="" disabled={busy}>
          <option value="">{t('无前置任务', 'No prerequisite')}</option>
          {tasks.filter(task => !task.reviewOfTaskId).map(task => <option key={task.id} value={task.id}>{task.title} · {statusLabels[task.status]}</option>)}
        </select></label>}
        <CollaborationFiles key={project.id} projectId={project.id} request={request} revision={revision}
          selected={fileIds} onSelect={setFileIds} language={t('zh-CN', 'en')} />
        {!enabledMembers.length && <p className="collab-help">{t('任务可以先排队。启用设备的自动领取后即可开始执行。', 'You can queue tasks now. Enable auto-claim on a worker to start execution.')}</p>}
        <button className="collab-primary" disabled={busy || (targetId !== '' && !availableMembers.some(item => item.deviceId === targetId)) || (parallel && availableMembers.filter(item => contributors.includes(item.deviceId)).length < 2)}>
          {parallel ? t('启动并行开发与集成', 'Queue contributors and integration') : t('加入任务队列', 'Queue task')}</button>
      </form>}
    </section>
    </section>
    <section className="workspace-form-pane" hidden={tab !== 'settings'} aria-label={t('项目设置', 'Project settings')}>
    <section className="collab-section collab-fields">
      <h3><label htmlFor="project-coordinator">{t('项目总指挥', 'Project coordinator')}</label></h3>
      <select id="project-coordinator" name="projectCoordinatorId" value={project.coordinatorId ?? ''} disabled={busy || !canManageChannels}
        aria-describedby="project-coordinator-help"
        onChange={event => void commit('collab.configureCoordinator', { projectId: project.id, coordinatorId: event.target.value || null })}>
        <option value="">{t('由工作台自动选择', 'Select automatically')}</option>
        {project.coordinatorId && !roomAgents.some(agent => agent.id === project.coordinatorId) && !project.bots?.some(bot => bot.id === project.coordinatorId) &&
          <option value={project.coordinatorId} disabled>{name(project.coordinatorId)} · {t('不可用', 'Unavailable')}</option>}
        <CoordinatorOptions bots={project.bots} routes={projectAgents} />
      </select>
      <p id="project-coordinator-help" className="collab-help">{project.coordinatorRoom
        ? t('负责新任务的规划，也接收总指挥聊天室里接下来的任务。', 'Plans new runs and leads new tasks in the coordinator room.')
        : t('负责规划新发布的任务。普通群聊仍由下方的默认回复者回复。', 'Plans newly published tasks. The default responders below handle regular chat.')}</p>
      {!projectAgents.length && <p className="collab-help">{t('先在本项目中启用一个 Agent，即可选择它或绑定到它的 Bot。', 'Enable an agent in this project to select it or one of its bots.')}</p>}
      {canManageChannels && !project.bots?.length && <div className="collab-channel-actions">
        <button type="button" disabled={busy} onClick={() => setBotEditor('new')}>{t('新建 Bot', 'New bot')}</button>
      </div>}
      {!canManageChannels && <p className="collab-help">{t('仅团队管理员可更改总指挥。', 'Only the team owner can change the coordinator.')}</p>}
    </section>
    {project.coordinatorRoom?.template === 'three-provinces' &&
      <ManagedCourtSettings key={JSON.stringify([project.coordinatorId, project.coordinatorRoom.managed, project.coordinatorRoom.managedWorkspace])}
        project={project} busy={busy} canManage={flowOwner && canManageChannels} commit={commit} />}
    {project.coordinatorRoom?.template === 'three-provinces' &&
      <ProjectFailover key={JSON.stringify([project.id, project.failoverRoutes])} project={project} agents={projectAgents} name={name}
        busy={busy} canManage={canManageChannels} commit={commit} />}
    {project.coordinatorRoom?.template === 'three-provinces' &&
      <ManagedLimits key={'limits:' + JSON.stringify([project.id, project.managedPolicy])} project={project}
        busy={busy} canManage={canManageChannels} commit={commit} />}
    <ProjectMemory key={project.id} project={project} busy={busy} canManage={canManageChannels} commit={commit} />
    {project.context && <details className="collab-section collab-context"><summary>{t('项目上下文', 'Project context')}</summary><pre>{project.context}</pre></details>}
    <RoomResponderSettings key={JSON.stringify(project.roomResponderIds)} project={project} agents={roomAgents}
      busy={busy} canManage={canManageChannels} commit={commit} />
    <section className="collab-section">
      <h3>{t('执行设备', 'Workers')}</h3>
      <button type="button" className="collab-add-agent" onClick={connectAgent}>{t('连接其他 Agent', 'Connect another agent')}</button>
      <label>{t('失败任务复查节点', 'Reviewer for failed tasks')}
        <select value={project.reviewDeviceId || ''} disabled={busy || (!reviewers.length && !project.reviewDeviceId) ||
          tasks.some(task => task.reviewOfTaskId && task.status === 'running')}
          onChange={event => void commit('collab.configureReview', { projectId: project.id, reviewDeviceId: event.target.value || null })}>
          <option value="">{t('手动检查', 'Review manually')}</option>
          {project.reviewDeviceId && !reviewers.some(agent => agent.id === project.reviewDeviceId) &&
            <option value={project.reviewDeviceId}>{name(project.reviewDeviceId)} · {availability(project.reviewDeviceId)}</option>}
          {reviewers.map(agent => <option key={agent.id} value={agent.id}>{agent.name} · {agent.id}</option>)}
        </select>
      </label>
      <p className="collab-help">{reviewers.length || project.reviewDeviceId
        ? t('启用后，AGY 会检查本项目已有和后续的失败任务。确认可继续时，原任务会自动重试一次。', 'AGY reviews current and future failed tasks in this project. A retry verdict queues the original task once.')
        : t('启用项目中的 Antigravity 节点后，可将失败任务交给它复查。', 'Enable an Antigravity worker in this project to review failed tasks.')}</p>
      {project.members.length > 0 && <ul className="collab-members">{project.members.map(item =>
        <li key={item.deviceId}><div>
          <strong>{name(item.deviceId)}</strong>
          {catalog.find(c => c.id === item.deviceId)?.runtime && <span className="collab-meta">{catalog.find(c => c.id === item.deviceId)?.runtime}</span>}
          {catalog.find(c => c.id === item.deviceId)?.collaborationPermissionMode === 'full' && <span className="collab-meta">
            {catalog.find(c => c.id === item.deviceId)?.runtime === 'antigravity' ? 'Turbo' : t('完全访问权限', 'Full access')}
          </span>}
          <span className="collab-meta">{availability(item.deviceId)} · {item.deviceId.startsWith('api:') ? t('按指派领取', 'Assigned tasks') : item.enabled ? t('自动领取', 'Auto-claim on') : t('已暂停', 'Paused')}</span>
          <code>{item.workspace}</code>
        </div>{(!item.deviceId.startsWith('api:') || canManageChannels) && <button type="button" disabled={busy} onClick={() => void toggleMember(item)}>
          {item.deviceId.startsWith('api:') ? t('移出项目', 'Remove from project') : item.enabled ? t('暂停领取', 'Pause') : t('恢复领取', 'Resume')}</button>}</li>)}</ul>}
      <details className="collab-settings" open={!project.members.length || undefined} key={project.members.length ? 'members' : 'empty'}>
        <summary>{t('配置执行设备', 'Configure a worker')}</summary>
        <WorkerForm project={project} deviceIds={deviceIds} onlineIds={onlineIds} labels={labels} busy={busy}
          commit={commit} selected={selectedWorker} onSelect={setSelectedWorker} />
      </details>
    </section>
    {canManageChannels && <AgentChannelsPanel channels={channels} botArkMode={botArkMode} botArkNodes={botArkNodes} project={project} request={request} online={!busy} refresh={refresh} />}
    <div className="collab-delete">
      {confirmDelete ? <>
        <p>{t(`删除“${project.name}”将永久清除该项目的 ${tasks.length} 项任务、聊天室记录、执行结果、共享文件和设备配置。`,
          `Deleting “${project.name}” permanently removes its ${tasks.length} tasks, room history, results, shared files, and worker settings.`)}</p>
        <button type="button" onClick={() => setConfirmDelete(false)}>{t('取消', 'Cancel')}</button>
        <button type="button" disabled={busy || project.tasks.some(task => task.status === 'running')}
          onClick={() => void commit('collab.deleteProject', { projectId: project.id })}>{t('确认删除项目', 'Confirm project deletion')}</button>
      </> : <button type="button" disabled={busy || project.tasks.some(task => task.status === 'running')}
        onClick={() => setConfirmDelete(true)}>{t('删除项目', 'Delete project')}</button>}
    </div>
    </section>
    </dialog>}
  </FusionProjectRail>;
}
