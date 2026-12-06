import { Fragment, useId, useState } from 'react';
import type { CollabProject, CollabPublication, CollabTask } from '../../src/shared/collaboration';
import { comparePublicationFile, parsePublicationPatch, type PublicationLineAnchor, type PublicationPatchFile } from '../../src/shared/publication-review';
import { t } from './i18n';
import './publication-candidate-review.css';

type Props = {
  projectId: string;
  run: CollabPublication;
  candidates: CollabTask[];
  viewerId?: string;
  busy: boolean;
  reviewTask?: CollabTask;
  commit(action: string, payload: Record<string, unknown>): Promise<CollabProject | undefined>;
  loadPatch(taskId: string): Promise<string>;
};

type ReviewSelection = PublicationLineAnchor & { taskId: string; patchHash: string; id: string };
const pageSize = 100;

function fileChange(files: PublicationPatchFile[]) {
  if (files.some(file => file.binary)) return { marker: 'B', label: t('二进制文件', 'Binary file') };
  if (files.every(file => file.metadata.some(line => line.startsWith('new file mode ')))) return { marker: 'A', label: t('新增', 'Added') };
  if (files.every(file => file.metadata.some(line => line.startsWith('deleted file mode ')))) return { marker: 'D', label: t('删除', 'Deleted') };
  if (files.every(file => file.metadata.some(line => line.startsWith('rename from ')))) return { marker: 'R', label: t('重命名', 'Renamed') };
  return { marker: 'M', label: t('修改', 'Modified') };
}

export function PublicationCandidateReview({ projectId, run, candidates, viewerId, busy, reviewTask, commit, loadPatch }: Props) {
  const ready = candidates.filter(task => task.status === 'completed' && task.worktreePatchHash && task.worktree?.base && task.worktree.base === run.plan?.baseline);
  const [aId, setAId] = useState(''), [bId, setBId] = useState('');
  const a = ready.find(task => task.id === aId) ?? ready[0];
  const compatible = ready.filter(task => task.id !== a?.id && task.worktree?.base === a.worktree?.base);
  const b = compatible.find(task => task.id === bId) ?? compatible[0];
  const [view, setView] = useState<'baseline' | 'compare' | null>(null);
  const [selectedFile, setSelectedFile] = useState('');
  const [patches, setPatches] = useState<Record<string, PublicationPatchFile[]>>({});
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(false);
  const [rowLimit, setRowLimit] = useState(pageSize);
  const [selection, setSelection] = useState<ReviewSelection>();
  const [message, setMessage] = useState('');
  const annotationInput = useId();
  const leftFiles = a && patches[a.worktreePatchHash!];
  const rightFiles = view === 'compare' && b ? patches[b.worktreePatchHash!] : undefined;
  const changedFiles = new Map<string, PublicationPatchFile[]>();
  for (const file of [...(leftFiles ?? []), ...(rightFiles ?? [])]) {
    const versions = changedFiles.get(file.path);
    if (versions) versions.push(file);
    else changedFiles.set(file.path, [file]);
  }
  const paths = [...changedFiles.keys()].sort((previous, next) => previous.localeCompare(next));
  const path = paths.includes(selectedFile) ? selectedFile : paths[0];
  const left = leftFiles?.find(file => file.path === path), right = rightFiles?.find(file => file.path === path);
  const notes = run.candidateAnnotations ?? [];
  const candidateNotes = notes.filter(note => note.taskId === a?.id && note.patchHash === a?.worktreePatchHash);
  const fileNotes = candidateNotes.filter(note => note.path === path);
  const pastNotes = notes.filter(note => note.round !== (run.round ?? 1));
  const canAnnotate = !!viewerId && viewerId === run.authorId && !run.archivedAt;
  const canRework = canAnnotate && !run.deliveryTaskId && a && a.id === run.selectedCandidateId &&
    (reviewTask?.status === 'completed' || reviewTask?.status === 'failed') &&
    candidateNotes.length > 0;

  function reset() {
    setView(null);
    setRowLimit(pageSize);
    setSelection(undefined);
    setMessage('');
    setError(false);
  }

  function selectFile(next: string) {
    setSelectedFile(next);
    setRowLimit(pageSize);
    setSelection(undefined);
    setMessage('');
  }

  async function open(mode: 'baseline' | 'compare') {
    if (!a || (mode === 'compare' && !b) || loading) return;
    reset();
    setView(mode);
    setLoading(true);
    try {
      const entries = await Promise.all((b && mode === 'compare' ? [a, b] : [a]).map(async task => {
        const hash = task.worktreePatchHash!;
        return [hash, patches[hash] ?? parsePublicationPatch(await loadPatch(task.id))] as const;
      }));
      setPatches(current => ({ ...current, ...Object.fromEntries(entries) }));
    } catch {
      setError(true);
    } finally {
      setLoading(false);
    }
  }

  function noteForm(anchor: ReviewSelection) {
    return <form className="candidate-note-form" onSubmit={async event => {
      event.preventDefault();
      if (!message.trim() || busy) return;
      const { id, ...position } = anchor;
      if (await commit('collab.annotatePublicationCandidate', { projectId, publicationId: run.id, revision: run.revision,
        ...position, annotationId: id, message: message.trim() })) { setMessage(''); setSelection(undefined); }
    }}>
      <label htmlFor={annotationInput}>
        {anchor.side === 'before' ? t('基线行', 'Baseline line') : t('候选行', 'Candidate line')} {anchor.line}
      </label>
      <textarea id={annotationInput} autoFocus rows={2} maxLength={600} required disabled={busy} value={message}
        onChange={event => setMessage(event.target.value)} onKeyDown={event => {
          if (event.nativeEvent.isComposing || busy) return;
          if (event.key === 'Escape') { event.preventDefault(); setSelection(undefined); setMessage(''); }
          if (event.key === 'Enter' && (event.ctrlKey || event.metaKey)) {
            event.preventDefault(); event.currentTarget.form?.requestSubmit();
          }
        }} />
      <div className="candidate-note-actions"><button type="button" disabled={busy} onClick={() => { setSelection(undefined); setMessage(''); }}>{t('取消', 'Cancel')}</button>
        <button type="submit" disabled={busy || !message.trim()}>{t('保存行批注', 'Save line note')}</button></div>
    </form>;
  }

  if (!a && !pastNotes.length) return null;
  let rendered = 0;
  return <section className="candidate-diff" aria-label={t('查看和批注代码差异', 'Inspect and annotate code differences')}>
    {a && <>
      <div className="candidate-diff-options">
        <label>{t('候选 A', 'Candidate A')}<select value={a.id} disabled={loading} onChange={event => { reset(); setAId(event.target.value); }}>
          {ready.map(task => <option key={task.id} value={task.id}>{task.title}</option>)}
        </select></label>
        {b && <label>{t('候选 B', 'Candidate B')}<select value={b.id} disabled={loading} onChange={event => { reset(); setBId(event.target.value); }}>
          {compatible.map(task => <option key={task.id} value={task.id}>{task.title}</option>)}
        </select></label>}
        <div className="candidate-diff-modes">
          <button type="button" disabled={loading} aria-pressed={view === 'baseline'} onClick={() => void open('baseline')}>{t('基线 → 候选 A', 'Baseline → Candidate A')}</button>
          <button type="button" disabled={loading || !b} aria-pressed={view === 'compare'} onClick={() => void open('compare')}>{t('候选 A ↔ 候选 B', 'Candidate A ↔ Candidate B')}</button>
        </div>
        {canRework && <button className="candidate-send-notes" type="button" disabled={busy} onClick={() => void commit('collab.revisePublication', {
          projectId, publicationId: run.id, revision: run.revision, reviewTaskId: reviewTask.id, annotatedTaskId: a.id, patchHash: a.worktreePatchHash,
        })}>{t('把批注发给原 Worker 返工', 'Send notes back to the original worker')}</button>}
      </div>
      {loading && <p role="status" className="candidate-diff-message">{t('正在读取差异…', 'Loading changes…')}</p>}
      {error && <p role="alert" className="candidate-diff-message">{t('无法读取补丁，重新选择对比方式即可重试。', 'Could not load a patch. Select a comparison mode to retry.')}</p>}
      {view && !loading && !error && !path && <p className="candidate-diff-message">{t('没有可查看的文件改动。', 'There are no changed files to inspect.')}</p>}
      {view && !loading && !error && path && <div className="candidate-review-panes">
        <nav className="candidate-file-browser" aria-label={t('改动文件', 'Changed files')}>
          <h5>{t('文件', 'Files')} <span>{paths.length}</span></h5>
          <div className="candidate-files">
            {paths.map(name => {
              const slash = name.lastIndexOf('/');
              const change = fileChange(changedFiles.get(name)!);
              const count = candidateNotes.filter(note => note.path === name).length;
              return <button type="button" key={name} title={`${name} · ${change.label}`} aria-label={`${name} · ${change.label}`}
                aria-current={name === path ? 'true' : undefined} onClick={() => selectFile(name)}>
                <span className="candidate-file-marker" data-change={change.marker} aria-hidden="true">{change.marker}</span>
                <span className="candidate-file-label"><strong>{name.slice(slash + 1)}</strong>
                  {slash !== -1 && <small>{name.slice(0, slash)}</small>}</span>
                {count > 0 && <small className="candidate-file-notes" aria-label={`${t('批注', 'Notes')} ${count}`}>{count}</small>}
              </button>;
            })}
          </div>
        </nav>
        <div className="candidate-review-content">
          <label className="candidate-file-picker">{t('改动文件', 'Changed files')}<select value={path} onChange={event => selectFile(event.target.value)}>
            {paths.map(name => <option key={name} value={name}>{name}</option>)}
          </select></label>
          <div className="candidate-file-heading" title={path}><code>{path}</code></div>
          {view === 'compare' ? <CandidateFileComparison key={path} left={left} right={right} leftTitle={a.title} rightTitle={b?.title ?? ''} />
            : <>
              {left?.metadata.length ? <pre className="candidate-file-meta">{left.metadata.join('\n')}</pre> : null}
              {left?.binary && <p className="candidate-diff-message">{t('二进制补丁没有可批注的文本行。', 'This binary patch has no text lines to annotate.')}</p>}
              {left?.hunks.length ? <div className="candidate-diff-code" aria-label={t('代码行', 'Code lines')}>
                {left.hunks.map(hunk => {
                  if (rendered >= rowLimit) return null;
                  const rows = hunk.rows.slice(0, rowLimit - rendered);
                  rendered += rows.length;
                  return <div key={hunk.heading}>
                    <code className="candidate-hunk">{hunk.heading}</code>
                    {rows.map(row => {
                      const anchor = canAnnotate && selection?.path === path && selection.taskId === a.id &&
                        selection.patchHash === a.worktreePatchHash && row[selection.side] === selection.line ? selection : undefined;
                      const change = row.before === undefined ? 'add' : row.after === undefined ? 'remove' : 'context';
                      return <Fragment key={`${row.before ?? ''}:${row.after ?? ''}`}>
                        <div className="candidate-code-row" data-change={change}>
                          {(['before', 'after'] as const).map(side => {
                            const line = row[side];
                            const noteCount = fileNotes.filter(note => note.side === side && note.line === line).length;
                            return <span key={side} className="candidate-line-number">
                              {line !== undefined && (canAnnotate ? <button type="button" aria-pressed={anchor?.side === side} aria-label={`${side === 'before'
                                ? t('批注修改前第', 'Annotate baseline line ') : t('批注修改后第', 'Annotate candidate line ')}${line}${t('行', '')}`}
                                onClick={() => { setSelection({ path, side, line, taskId: a.id, patchHash: a.worktreePatchHash!, id: crypto.randomUUID() }); setMessage(''); }}>
                                {line}{noteCount > 0 && <span className="candidate-note-dot" aria-hidden="true" />}
                              </button> : line)}
                            </span>;
                          })}
                          <span className="candidate-code-sign" aria-hidden="true">{change === 'add' ? '+' : change === 'remove' ? '−' : ''}</span>
                          <code>{row.text}{row.noNewline && <span aria-label={t('文件末尾无换行', 'No newline at end of file')}> ↵</span>}</code>
                        </div>
                        {anchor && noteForm(anchor)}
                      </Fragment>;
                    })}
                  </div>;
                })}
              </div> : null}
              {left && rendered < left.hunks.reduce((sum, hunk) => sum + hunk.rows.length, 0) && <button type="button" className="candidate-show-more"
                onClick={() => setRowLimit(limit => limit + pageSize)}>{t('显示更多代码', 'Show more lines')}</button>}
              {fileNotes.length > 0 && <ul className="candidate-notes">{fileNotes.map(note => <li key={note.id}>
                <strong>{note.authorName}</strong> · {note.side === 'before' ? t('基线行', 'Baseline line') : t('候选行', 'Candidate line')} {note.line}
                <p>{note.message}</p>
              </li>)}</ul>}
            </>}
        </div>
      </div>}
    </>}
    {!!pastNotes.length && <details className="candidate-notes-history"><summary>{t('历史版本批注', 'Past version notes')}</summary>
      <ul className="candidate-notes">{pastNotes.map(note => <li key={note.id}>
        <strong>{t(`第 ${note.round} 轮`, `Round ${note.round}`)}</strong> · <code>{note.patchHash.slice(0, 12)}</code> · {note.path}:{note.line}
        <p>{note.message}</p>
      </li>)}</ul>
    </details>}
  </section>;
}

function CandidateFileComparison({ left, right, leftTitle, rightTitle }: {
  left?: PublicationPatchFile; right?: PublicationPatchFile; leftTitle: string; rightTitle: string;
}) {
  const [visible, setVisible] = useState(pageSize);
  if (left?.binary || right?.binary) return <p className="candidate-diff-message">{t('二进制候选请分别打开原始补丁。', 'Open each binary candidate’s original patch for details.')}</p>;
  const blocks = comparePublicationFile(left, right);
  const metadata = JSON.stringify(left?.metadata ?? []) !== JSON.stringify(right?.metadata ?? []);
  if (!blocks.length && !metadata) return <p className="candidate-diff-message">{t('两份候选在这个文件中的文本相同。', 'The candidates have identical text changes in this file.')}</p>;
  let remaining = visible;
  return <>
    <div className="candidate-pair candidate-pair-heading"><strong>{leftTitle}</strong><strong>{rightTitle}</strong></div>
    {metadata && <div className="candidate-pair candidate-file-meta"><pre>{left?.metadata.join('\n')}</pre><pre>{right?.metadata.join('\n')}</pre></div>}
    {blocks.map(block => {
      if (remaining <= 0) return null;
      const limit = remaining;
      remaining -= Math.max(block.left.length, block.right.length);
      return <div className="candidate-pair candidate-pair-block" key={`${block.leftStart}:${block.rightStart}`}>
        {(['left', 'right'] as const).map(side => {
          const start = side === 'left' ? block.leftStart : block.rightStart;
          return <div key={side} className="candidate-diff-code">
            <code className="candidate-hunk"><strong className="candidate-pane-title">{side === 'left' ? leftTitle : rightTitle}</strong>
              {block[side].length ? `${start}–${start + block[side].length - 1}` : t('此段无文本', 'No lines in this span')}</code>
            {block[side].slice(0, limit).map((line, index) => <div key={start + index} className="candidate-code-row">
              <span className="candidate-line-number">{start + index}</span><code>{line.text}{line.noNewline && <span aria-label={t('文件末尾无换行', 'No newline at end of file')}> ↵</span>}</code>
            </div>)}
          </div>;
        })}
      </div>;
    })}
    {remaining < 0 && <button type="button" className="candidate-show-more" onClick={() => setVisible(limit => limit + pageSize)}>{t('显示更多代码', 'Show more lines')}</button>}
  </>;
}
