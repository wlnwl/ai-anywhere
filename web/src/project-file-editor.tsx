import { useEffect, useRef, useState } from 'react';
import type { ProjectFileContent, ProjectFileContext, ProjectFilePage } from '../../src/shared/project-editor';
import './project-file-editor.css';
import { ProjectSourceEditor } from './project-source-editor';
import { t } from './i18n';

type Request = <T>(action: string, payload: Record<string, unknown>) => Promise<T>;
type Props = { request: Request; context: ProjectFileContext; worktreeId?: string; onDirtyChange?(dirty: boolean): void };
type Directory = ProjectFilePage & { open: boolean; pending?: boolean; error?: string };
type Document = ProjectFileContent & { path: string; draft: string };

function describe(reason: unknown) {
  const code = reason instanceof Error ? reason.message : String(reason);
  switch (code) {
    case 'workspace_access_denied': case 'account_forbidden': return t('当前账号没有此工作区的文件权限。', 'Your account cannot access files in this workspace.');
    case 'workspace_host_unbound': return t('项目未绑定到所选节点。', 'This project is not bound to the selected host.');
    case 'workspace_tools_unavailable': case 'unsupported_action': case 'unsupported_relay_action':
      return t('此节点尚未启用原生工作区工具。请检查节点版本和协作目录。', 'This host needs an updated connector with a configured collaboration directory.');
    case 'workspace_file_changed': return t('磁盘内容已变更，草稿已保留。请核对磁盘版本。', 'The file changed on disk. Review the disk version alongside your draft.');
    case 'workspace_file_busy': return t('另一项保存正在进行，请稍后重试。', 'Another save is in progress. Try again shortly.');
    case 'workspace_file_missing': return t('文件或目录已移动，请刷新文件树。', 'The file or folder moved. Refresh the tree.');
    case 'workspace_file_denied': return t('节点操作系统拒绝访问此文件。', 'The host operating system denied file access.');
    case 'workspace_too_large': return t('文本编辑器支持最大 256 KiB 的文件。', 'The text editor supports files up to 256 KiB.');
    case 'workspace_link_unsupported': case 'workspace_file_unsupported': case 'workspace_content_invalid': case 'workspace_encoding_invalid':
      return t('仅可编辑工作区内的普通 UTF-8 文本文件。', 'Choose a regular UTF-8 text file inside the workspace.');
    default: return code;
  }
}

export function ProjectFileEditor(props: Props) {
  return <FileEditor key={JSON.stringify([props.context.projectId, props.context.workspaceId, props.context.deviceId, props.worktreeId])} {...props} />;
}

function FileEditor({ request, context, worktreeId, onDirtyChange }: Props) {
  const [dirs, setDirs] = useState<Record<string, Directory>>({});
  const [doc, setDoc] = useState<Document>();
  const [loading, setLoading] = useState('');
  const [error, setError] = useState('');
  const [saved, setSaved] = useState(false);
  const [conflict, setConflict] = useState<ProjectFileContent>();
  const [saving, setSaving] = useState(false);
  const dirty = !!doc && doc.text !== doc.draft;
  const dirtyListener = useRef(onDirtyChange);
  dirtyListener.current = onDirtyChange;
  useEffect(() => { dirtyListener.current?.(dirty); }, [dirty]);
  const saveLock = useRef(false);
  const reads = useRef(0);
  const versions = useRef(new Map<string, number>());
  const latest = useRef({ request, context, worktreeId });
  latest.current = { request, context, worktreeId };
  const rpc = <T,>(action: string, body: Record<string, unknown>) => {
    const bound = latest.current;
    return bound.request<T>('workspace.files.' + action, { ...bound.context, worktreeId: bound.worktreeId, ...body });
  };
  async function list(path: string, after?: string) {
    const version = (versions.current.get(path) ?? 0) + 1;
    versions.current.set(path, version);
    setDirs(old => ({ ...old, [path]: { ...(Object.hasOwn(old, path) ? old[path] : { entries: [] }), open: true, pending: true, error: '' } }));
    try {
      const page = await rpc<ProjectFilePage>('list', { path, after });
      if (versions.current.get(path) !== version) return;
      setDirs(old => ({ ...old, [path]: { open: old[path].open, entries: after ? [...old[path].entries, ...page.entries] : page.entries, next: page.next } }));
    } catch (reason) {
      if (versions.current.get(path) === version) setDirs(old => ({ ...old, [path]: { ...old[path], pending: false, error: describe(reason) } }));
    }
  }
  useEffect(() => { void list(''); return () => { versions.current.clear(); reads.current++; }; }, []);
  async function read(path: string) {
    if (saveLock.current || (doc && doc.draft !== doc.text && !window.confirm(t('放弃当前草稿并读取磁盘内容？', 'Discard this draft and read the file from disk?')))) return;
    const id = ++reads.current;
    setLoading(path); setError(''); setSaved(false);
    try {
      const file = await rpc<ProjectFileContent>('read', { path });
      if (id === reads.current) { setDoc({ ...file, path, draft: file.text }); setConflict(undefined); }
    } catch (reason) { if (id === reads.current) setError(describe(reason)); }
    finally { if (id === reads.current) setLoading(''); }
  }
  async function save() {
    if (!doc || doc.draft === doc.text || loading || saveLock.current || conflict) return;
    setError(''); setSaved(false); setSaving(true); saveLock.current = true;
    try {
      const result = await rpc<{ revision: string }>('save', { path: doc.path, revision: doc.revision, text: doc.draft });
      setDoc({ ...doc, text: doc.draft, revision: result.revision }); setSaved(true);
    } catch (reason) {
      setError(describe(reason));
      if (reason instanceof Error && reason.message === 'workspace_file_changed') {
        try { setConflict(await rpc<ProjectFileContent>('read', { path: doc.path })); }
        catch (readError) { setError(describe(readError)); }
      }
    }
    finally { setSaving(false); saveLock.current = false; }
  }
  function tree(parent: string, depth: number) {
    const directory = dirs[parent];
    if (!directory?.open) return null;
    return <ul>{directory.entries.map(entry => {
      const path = parent ? parent + '/' + entry.name : entry.name;
      const folder = entry.kind === 'directory';
      return <li key={path}>
        <button type="button" title={path} style={{ paddingInlineStart: 6 + Math.min(depth, 10) * 10 }}
          aria-expanded={folder ? !!dirs[path]?.open : undefined} aria-current={!folder && doc?.path === path ? 'page' : undefined}
          onClick={() => {
            if (!folder) { void read(path); return; }
            if (!Object.hasOwn(dirs, path) || dirs[path].error) void list(path);
            else setDirs(old => ({ ...old, [path]: { ...old[path], open: !old[path].open } }));
          }}><span aria-hidden="true">{folder ? (dirs[path]?.open ? '▾' : '▸') : '·'}</span>{entry.name}</button>
        {folder && tree(path, depth + 1)}
      </li>;
    })}
      {directory.error && <li role="alert">{directory.error} <button type="button" onClick={() => void list(parent)}>{t('重试', 'Retry')}</button></li>}
      {directory.pending && <li role="status">{t('正在读取…', 'Loading…')}</li>}
      {!directory.pending && !directory.error && !directory.entries.length && <li>{t('空目录', 'Empty folder')}</li>}
      {directory.next && <li><button type="button" disabled={directory.pending} onClick={() => void list(parent, directory.next)}>{t('查看更多', 'Show more')}</button></li>}
    </ul>;
  }
  const [query, setQuery] = useState('');
  const [matches, setMatches] = useState<{ files: string[]; truncated: boolean }>();
  const [searching, setSearching] = useState(false);
  const searchVersion = useRef(0);
  async function find() {
    const id = ++searchVersion.current;
    const term = query.trim();
    setMatches(undefined); setSearching(!!term);
    if (!term) return;
    try {
      const result = await rpc<{ files: string[]; truncated: boolean }>('find', { query: term });
      if (searchVersion.current === id) setMatches(result);
    } catch (reason) { if (searchVersion.current === id) setError(describe(reason)); }
    finally { if (searchVersion.current === id) setSearching(false); }
  }
  return <section className="project-file-editor" aria-label={t('项目文件编辑器', 'Project file editor')}>
    <nav aria-label={t('项目文件树', 'Project file tree')}>
      <header><strong>{t('文件', 'Files')}</strong><button type="button" aria-label={t('刷新文件树', 'Refresh file tree')} onClick={() => void list('')}>↻</button></header>
      <form className="project-file-search" onSubmit={event => { event.preventDefault(); void find(); }}>
        <input type="search" value={query} placeholder={t('按文件名查找', 'Find file by name')} aria-label={t('查找文件', 'Find file')}
          onChange={event => { ++searchVersion.current; setSearching(false); setQuery(event.target.value); setMatches(undefined); }} />
        <button type="submit" disabled={searching || !query.trim()}>{t('查找', 'Find')}</button>
      </form>
      {searching && <small role="status">{t('正在查找…', 'Searching…')}</small>}
      {matches ? <><ul>{matches.files.map(file => <li key={file}><button type="button" onClick={() => void read(file)}>{file}</button></li>)}</ul>
        {!matches.files.length && <small>{t('未找到匹配文件', 'No matching files')}</small>}
        {matches.truncated && <small>{t('已达到查找上限。可在文件树中继续浏览。', 'Search limit reached. Browse the tree for more files.')}</small>}
        <button type="button" onClick={() => { setMatches(undefined); setQuery(''); }}>{t('返回文件树', 'Back to tree')}</button>
      </> : tree('', 0)}
    </nav>
    <div className="project-file-document">
      {doc && <header><span title={doc.path}>{doc.path}{doc.text !== doc.draft ? ' *' : ''}</span>
        <button type="button" disabled={saving || !!loading} onClick={() => void read(doc.path)}>{t('重新读取', 'Reload')}</button>
        <button type="button" disabled={saving || !!loading || !!conflict || doc.draft === doc.text} onClick={() => void save()}>{t('保存', 'Save')}</button></header>}
      {error && <p role="alert">{error}</p>}
      {conflict && doc && <section className="project-file-conflict">
        <details open><summary>{t('磁盘版本', 'Disk version')}</summary><pre>{conflict.text}</pre></details>
        <button type="button" onClick={() => {
          setDoc({ ...doc, ...conflict }); setConflict(undefined); setError('');
        }}>{t('保留草稿，继续编辑', 'Keep draft and continue editing')}</button>
        <button type="button" onClick={() => {
          setDoc({ ...doc, ...conflict, draft: conflict.text }); setConflict(undefined); setError('');
        }}>{t('采用磁盘版本', 'Use disk version')}</button>
      </section>}
      {loading ? <p role="status">{t('正在读取 ', 'Opening ') + loading}</p> : !doc && <p>{t('从文件树打开文本文件。', 'Open a text file from the tree.')}</p>}
      {doc && <ProjectSourceEditor key={doc.path} file={doc.path} text={doc.draft} readOnly={saving || !!loading}
        onChange={draft => { setDoc({ ...doc, draft }); setSaved(false); }} onSave={() => void save()} />}
      {saved && <small role="status">{t('已保存', 'Saved')}</small>}
    </div>
  </section>;
}
