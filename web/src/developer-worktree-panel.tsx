import { useEffect, useState, type FormEvent } from 'react';
import type { DeveloperWorktree, DeveloperWorktreeList } from '../../src/shared/developer-worktrees';
import { t } from './i18n';
import type { RoomAttachmentRequest } from './room-attachments';
import './developer-worktrees.css';

type Props = {
  request: RoomAttachmentRequest;
  context: { projectId: string; workspaceId?: string; deviceId?: string };
  activeId: string;
  onSelect(id: string): void;
  canWrite: boolean;
};

function message(error: unknown) {
  const code = error instanceof Error ? error.message : String(error);
  const explanations: Record<string, string> = {
    workspace_worktree_invalid_name: t('请输入有效的 Git 分支名称。', 'Enter a valid Git branch name.'),
    workspace_worktree_branch_exists: t('分支已经存在，请换一个名称。', 'This branch exists. Choose another name.'),
    workspace_worktree_busy: t('工作树中还有运行中的终端。请先关闭终端。', 'Close the running terminal in this worktree first.'),
    workspace_worktree_dirty: t('工作树中还有修改或本地文件。请先保存或移走这些文件。', 'This worktree contains changes or local files. Commit or move them first.'),
    workspace_worktree_protected: t('这个工作树受保护，或已经切换到其他分支。', 'This worktree is protected or has switched branches.'),
    workspace_worktree_not_found: t('工作树已不存在，请刷新列表。', 'This worktree is no longer available. Refresh the list.'),
    workspace_worktree_remove_failed: t('Git 拒绝移除工作树。请检查锁、子模块和未保存文件。', 'Git declined removal. Check locks, submodules and local files.'),
    collab_git_project_must_be_repository_root: t('项目目录需要绑定到 Git 仓库根目录。', 'Bind this project to the Git repository root.'),
    collab_git_committed_base_required: t('仓库需要先有一个提交才能创建工作树。', 'Make the first repository commit before creating a worktree.'),
    collab_git_store_inside_project: t('请将节点状态目录放在项目仓库之外。', 'Place the connector state directory outside the project repository.'),
  };
  return explanations[code] ?? code;
}

export function DeveloperWorktreePanel({ request, context: { projectId, workspaceId, deviceId }, activeId, onSelect, canWrite }: Props) {
  const [data, setData] = useState<DeveloperWorktreeList>();
  const [name, setName] = useState('');
  const [removing, setRemoving] = useState('');
  const [generation, setGeneration] = useState(0);
  const [busy, setBusy] = useState(false);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');

  useEffect(() => {
    let live = true;
    setLoading(true); setError('');
    request<DeveloperWorktreeList>('workspace.worktrees.list', { projectId, workspaceId, deviceId }).then(value => {
      if (live) setData(value);
    }).catch(reason => { if (live) { setData(undefined); setError(message(reason)); } })
      .finally(() => { if (live) setLoading(false); });
    return () => { live = false; };
  }, [request, projectId, workspaceId, deviceId, generation]);
  const active = data?.worktrees.find(tree => tree.id === activeId);
  const disabled = busy || loading;

  async function create(event: FormEvent) {
    event.preventDefault();
    if (!canWrite || disabled || !active || !name.trim()) return;
    setBusy(true); setError('');
    try {
      await request('workspace.worktrees.create', { projectId, workspaceId, deviceId, name, parentId: active.id });
      setName(''); setGeneration(n => n + 1);
    } catch (reason) { setError(message(reason)); }
    finally { setBusy(false); }
  }

  async function remove(tree: DeveloperWorktree) {
    if (!canWrite || disabled || tree.id !== removing || tree.id === activeId) return;
    setBusy(true); setError('');
    try {
      await request('workspace.worktrees.remove', { projectId, workspaceId, deviceId, worktreeId: tree.id, confirm: true });
      setRemoving(''); setGeneration(n => n + 1);
    } catch (reason) { setError(message(reason)); }
    finally { setBusy(false); }
  }

  return <section className="developer-trees" aria-label={t('Git 工作树', 'Git worktrees')}>
    <header><h2>{t('Git 工作树', 'Git worktrees')}</h2>
      <button type="button" disabled={disabled} onClick={() => setGeneration(n => n + 1)}>{t('刷新', 'Refresh')}</button>
    </header>
    {error && <p className="collab-error" role="alert">{error}</p>}
    {loading && !data && <p role="status">{t('正在读取宿主上的仓库…', 'Reading the repository on the host…')}</p>}
    {data && !data.repository && <p>{t('此项目目录未初始化 Git。', 'This project folder has no Git repository.')}</p>}
    {data?.repository && <>
      <ul>{data.worktrees.map(tree => {
        const parent = data.worktrees.find(item => item.id === tree.parentId);
        return <li key={tree.id}>
          <div className="developer-tree-row">
            <button type="button" className="developer-tree-select" aria-pressed={tree.id === activeId} disabled={disabled}
              onClick={() => { setRemoving(''); onSelect(tree.id); }}>
              <strong>{tree.id === 'main' ? t('项目目录', 'Project folder') : tree.name}</strong>
              <code>{tree.branch ?? t('分离的 HEAD', 'Detached HEAD')} · {tree.head.slice(0, 10)}</code>
            </button>
            {canWrite && tree.removable && tree.id !== activeId && removing !== tree.id &&
              <button type="button" disabled={disabled} onClick={() => setRemoving(tree.id)}>{t('移除', 'Remove')}</button>}
          </div>
          {tree.base && <small>{t('创建自', 'Created from')} {parent?.name ?? t('已移除的工作树', 'Removed worktree')} · {tree.base.slice(0, 10)}</small>}
          {tree.locked && <small>{t('已锁定', 'Locked')}</small>}
          {removing === tree.id && tree.id !== activeId && <div className="developer-tree-confirm">
            <span>{t('移除这个检出目录？Git 分支将保留。', 'Remove this checkout and keep the Git branch?')}</span>
            <button type="button" disabled={disabled} onClick={() => void remove(tree)}>{t('确认移除', 'Confirm removal')}</button>
            <button type="button" disabled={disabled} onClick={() => setRemoving('')}>{t('取消', 'Cancel')}</button>
          </div>}
        </li>;
      })}</ul>
      {canWrite && active && <form onSubmit={create}>
        <label>{t('新工作树名称', 'New worktree name')}
          <input value={name} maxLength={80} onChange={e => setName(e.currentTarget.value)} disabled={disabled} placeholder="feature/search" />
        </label>
        <small>{t('基于所选工作树的提交', 'Based on the selected commit')} <code>{active.head.slice(0, 10)}</code></small>
        <button type="submit" disabled={disabled || !name.trim()}>{t('创建工作树', 'Create worktree')}</button>
      </form>}
    </>}
  </section>;
}
