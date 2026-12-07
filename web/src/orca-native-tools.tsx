import { useEffect, useState } from 'react';
import { t } from './i18n';
import type { RoomAttachmentRequest } from './room-attachments';
import './orca-native-tools.css';

type NativeLaunch = { webUrl: string; path: string; branch?: string };
type FrameState = 'loading' | 'opened' | 'unavailable';

export function OrcaNativeTools({ projectId, taskId, attempt, request, onClose, onShowWorktree }: {
  projectId: string;
  taskId?: string;
  attempt?: number;
  request: RoomAttachmentRequest;
  onClose?: () => void;
  onShowWorktree?: () => void;
}) {
  const [launch, setLaunch] = useState<NativeLaunch>();
  const [pending, setPending] = useState(false);
  const [error, setError] = useState('');
  const [frame, setFrame] = useState<FrameState>('loading');

  useEffect(() => {
    if (!launch || frame !== 'loading') return;
    const timer = window.setTimeout(() => setFrame('unavailable'), 8000);
    return () => window.clearTimeout(timer);
  }, [launch, frame]);

  async function open() {
    setLaunch(undefined);
    setPending(true);
    setError('');
    try {
      const tool = await request<NativeLaunch>('collab.openOrcaWorktree', { projectId, taskId, attempt });
      if (new URL(tool.webUrl).origin === window.location.origin) throw new Error('orca_runtime_same_origin');
      setFrame('loading');
      setLaunch(tool);
    } catch (error) {
      setError(error instanceof Error && error.message === 'orca_runtime_not_configured'
        ? t('此项目暂无可用的 Orca 运行时。', 'This project has no available Orca runtime.')
        : t('无法打开 Orca 工作区。', 'Could not open the Orca workspace.'));
    } finally {
      setPending(false);
    }
  }

  const loopback = launch && ['127.0.0.1', 'localhost', '[::1]'].includes(new URL(launch.webUrl).hostname);

  return <section className="orca-native-tools orca-native-tools-docked" aria-label={t('Orca 终端与预览', 'Orca terminal and preview')}>
    <div className="orca-native-toolbar">
      {launch && <p className="collab-meta" title={launch.path}>
        <code>{launch.branch ?? launch.path}</code>
      </p>}
      <button type="button" disabled={pending} onClick={() => void open()}>
        {pending ? t('正在打开…', 'Opening…') : launch || error
          ? t('重新连接', 'Reconnect') : t('连接 Orca', 'Connect to Orca')}
      </button>
      {onShowWorktree && <button type="button" onClick={onShowWorktree}>{t('查看远程工作树', 'View remote worktree')}</button>}
      {launch && <a href={launch.webUrl} target="_blank" rel="noopener noreferrer">{t('独立打开', 'Open in new tab')}</a>}
      {onClose && <button type="button" onClick={onClose}>{t('收起面板', 'Close pane')}</button>}
    </div>
    {!launch && !error && <p className="orca-native-status collab-meta">
      {t('在安装并运行 Orca 的设备上使用交互终端和预览。', 'Use the interactive terminal and preview on the device running Orca.')}
    </p>}
    {error && <p role="alert" className="orca-native-status collab-error">{error}</p>}
    {launch && <>
      {frame === 'loading' && <p role="status" className="orca-native-status collab-meta">
        {t('正在加载 Orca 页面…', 'Loading the Orca page…')}
      </p>}
      {frame === 'unavailable' && <p role="status" className="orca-native-status collab-meta">
        {t('Orca 页面暂未响应。可以重试，或继续查看远程工作树和 Diff。', 'The Orca page has not responded. Retry or continue with the remote worktree and diff.')}
      </p>}
      {frame === 'opened' && loopback && <p className="orca-native-status collab-meta">
        {t('本地面板仅在 Orca 所在设备可用。若未显示画面，仍可查看远程 Diff。', 'This local pane is available on the Orca device. If it is blank, the remote diff is still available.')}
      </p>}
      <iframe title={t('Orca 终端、浏览器与文件树', 'Orca terminal, browser, and file tree')}
        src={launch.webUrl} hidden={frame === 'unavailable'} referrerPolicy="no-referrer" allow="clipboard-read; clipboard-write; loopback-network; local-network-access"
        sandbox="allow-scripts allow-same-origin allow-forms allow-downloads"
        onLoad={() => setFrame('opened')} onError={() => setFrame('unavailable')} />
    </>}
  </section>;
}
