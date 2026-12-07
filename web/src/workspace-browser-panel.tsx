import { useEffect, useState } from 'react';
import { HtmlPreview } from './html-preview';
import type { ProjectFileContent, ProjectFileContext } from '../../src/shared/project-editor';
import type { RoomAttachmentRequest } from './room-attachments';
import { t } from './i18n';

export function WorkspaceBrowserPanel({
  projectId,
  context,
  worktreeId,
  request,
}: {
  projectId: string;
  context: ProjectFileContext;
  worktreeId: string;
  request?: RoomAttachmentRequest;
}) {
  const [source, setSource] = useState<'web' | 'repo'>('web');
  const [repoPath, setRepoPath] = useState('');
  const [htmlFile, setDocument] = useState<ProjectFileContent & { path: string }>();
  const [fileError, setFileError] = useState('');
  const [reading, setReading] = useState(false);
  async function openFile(path: string) {
    if (!request || !/\.html?$/i.test(path)) {
      setFileError(t('请输入项目内的 HTML 文件路径。', 'Enter an HTML file path in this project.'));
      return;
    }
    setReading(true);
    setFileError('');
    try {
      const file = await request<ProjectFileContent>('workspace.files.read', { ...context, worktreeId, path });
      setDocument({ ...file, path });
      setRepoPath(path);
    } catch (cause) {
      setFileError(cause instanceof Error ? cause.message : String(cause));
    } finally {
      setReading(false);
    }
  }
  const [history, setHistory] = useState<string[]>([]);
  const [index, setIndex] = useState(-1);
  const [generation, reload] = useState(0);
  const [draft, setDraft] = useState('');
  const [error, setError] = useState('');
  const [narrow, setNarrow] = useState(false);
  const [noteOpen, setNoteOpen] = useState(false);
  const [note, setNote] = useState('');
  const [noteStatus, setNoteStatus] = useState('');
  const url = history[index];
  const noteKey = JSON.stringify(['aia.preview.note', projectId, url]);
  useEffect(() => {
    setDraft(url ?? '');
    setError('');
    setNoteStatus('');
    setNoteOpen(false);
    try {
      setNote(localStorage.getItem(noteKey) ?? '');
    } catch {
      setNote('');
    }
  }, [url, noteKey]);
  useEffect(() => {
    function blocked(event: SecurityPolicyViolationEvent) {
      if (event.effectiveDirective !== 'frame-src' || !url) return;
      if (event.blockedURI === new URL(url).origin || event.blockedURI.startsWith(new URL(url).origin + '/'))
        setError(
          t(
            '此地址未获中继允许嵌入。可在独立浏览器打开，或由管理员配置 BRIDGE_WORKSPACE_PREVIEW_ORIGINS。',
            'This origin is outside the relay preview list. Open it externally or configure BRIDGE_WORKSPACE_PREVIEW_ORIGINS.',
          ),
        );
    }
    document.addEventListener('securitypolicyviolation', blocked);
    return () => document.removeEventListener('securitypolicyviolation', blocked);
  }, [url]);
  return (
    <div className="tools-browser">
      {request && (
        <div className="tools-preview-actions">
          <button aria-pressed={source === 'web'} onClick={() => setSource('web')}>
            {t('网址', 'Web address')}
          </button>
          <button aria-pressed={source === 'repo'} onClick={() => setSource('repo')}>
            {t('项目 HTML', 'Project HTML')}
          </button>
        </div>
      )}
      {source === 'repo' ? (
        <>
          <form
            onSubmit={(e) => {
              e.preventDefault();
              void openFile(repoPath);
            }}
          >
            <input
              aria-label={t('项目 HTML 路径', 'Project HTML path')}
              placeholder="index.html"
              value={repoPath}
              onChange={(e) => setRepoPath(e.target.value)}
            />
            <button disabled={reading || !repoPath.trim()}>{t('预览文件', 'Preview file')}</button>
          </form>
          {fileError && <p role="alert">{fileError}</p>}
          {htmlFile && (
            <HtmlPreview
              key={htmlFile.path + htmlFile.revision}
              source={htmlFile.text}
              name={htmlFile.path}
              path={'/' + htmlFile.path}
              onOpen={(path) => void openFile(path.replace(/^\/+/u, ''))}
            />
          )}
        </>
      ) : (
        <>
          <form
            onSubmit={(event) => {
              event.preventDefault();
              try {
                const next = new URL(draft);
                if (
                  !['https:', 'http:'].includes(next.protocol) ||
                  next.username ||
                  next.password ||
                  next.origin === location.origin
                )
                  throw Error();
                if (url === next.href) reload((value) => value + 1);
                else {
                  setHistory([...history.slice(0, index + 1), next.href]);
                  setIndex(index + 1);
                }
                setError('');
              } catch {
                setError(
                  t('请输入其他站点的 HTTP 或 HTTPS 地址。', 'Enter an HTTP or HTTPS address on another origin.'),
                );
              }
            }}
          >
            <button
              type="button"
              disabled={index <= 0}
              onClick={() => setIndex(index - 1)}
              aria-label={t('后退', 'Back')}
            >
              ←
            </button>
            <button
              type="button"
              disabled={index + 1 >= history.length}
              onClick={() => setIndex(index + 1)}
              aria-label={t('前进', 'Forward')}
            >
              →
            </button>
            <input
              type="url"
              placeholder="https://"
              aria-label={t('预览地址', 'Preview URL')}
              value={draft}
              onChange={(e) => setDraft(e.target.value)}
              required
            />
            <button>{t('前往', 'Go')}</button>
            {url && (
              <a href={url} target="_blank" rel="noopener noreferrer">
                {t('独立打开', 'Open externally')}
              </a>
            )}
          </form>
          {error && <p role="alert">{error}</p>}
          {url && (
            <div className="tools-preview-actions">
              <button aria-pressed={narrow} onClick={() => setNarrow(!narrow)}>
                {t('窄屏预览', 'Narrow viewport')}
              </button>
              <button aria-expanded={noteOpen} onClick={() => setNoteOpen(!noteOpen)}>
                {t('个人页面批注', 'Personal page note')}
              </button>
            </div>
          )}
          {url && noteOpen && (
            <div>
              <textarea
                aria-label={t('页面批注', 'Page note')}
                maxLength={4000}
                value={note}
                onChange={(e) => {
                  setNote(e.target.value);
                  setNoteStatus('');
                }}
              />
              <button
                onClick={() => {
                  try {
                    if (note.trim()) localStorage.setItem(noteKey, note);
                    else localStorage.removeItem(noteKey);
                    setNoteStatus(t('已保存在此浏览器。', 'Saved in this browser.'));
                  } catch {
                    setNoteStatus(t('浏览器未允许保存。', 'Browser storage is unavailable.'));
                  }
                }}
              >
                {t('保存批注', 'Save note')}
              </button>
              <small role="status">{noteStatus}</small>
            </div>
          )}
          {url && (
            <iframe
              className={narrow ? 'tools-preview-narrow' : undefined}
              key={generation}
              title={t('网页预览', 'Web preview')}
              src={url}
              sandbox="allow-scripts allow-forms"
              referrerPolicy="no-referrer"
            />
          )}
        </>
      )}
    </div>
  );
}
