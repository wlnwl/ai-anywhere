import { useState } from 'react';
import { t } from './i18n';
import type { RoomAttachmentRequest } from './room-attachments';

type NativeLaunch = { webUrl: string; path: string; branch: string };

export function OrcaNativeTools({ projectId, taskId, attempt, request, fullWorkspace = false }: {
  projectId: string; taskId: string; attempt?: number; request: RoomAttachmentRequest; fullWorkspace?: boolean;
}) {
  const [launch, setLaunch] = useState<NativeLaunch>();
  const [pending, setPending] = useState(false);
  const [error, setError] = useState('');

  async function open() {
    setPending(true);
    setError('');
    try {
      const tool = await request<NativeLaunch>('collab.openOrcaWorktree', { projectId, taskId, attempt });
      if (new URL(tool.webUrl).origin === window.location.origin) throw new Error('orca_runtime_same_origin');
      setLaunch(tool);
    } catch (error) {
      setError(error instanceof Error && error.message === 'orca_runtime_not_configured'
        ? t('这台执行设备尚未配置 Orca 运行时。', 'Orca is not configured on this worker.')
        : t('无法打开当前任务的 Orca 工作树。', 'Could not open the Orca worktree for this task.'));
    } finally {
      setPending(false);
    }
  }

  return <section className="orca-native-tools" data-full-workspace={fullWorkspace} aria-label={fullWorkspace ? t('AI Anywhere 桌面工作区', 'AI Anywhere desktop workspace') : t('Orca 原生工具', 'Native Orca tools')}>
    {launch ? <>
      <div className="orca-native-toolbar">
        <p className="collab-meta" title={launch.path}>
          {t('在 Orca 中选择分支', 'Select this branch in Orca')} <code>{launch.branch}</code>
        </p>
        <a href={launch.webUrl} target="_blank" rel="noopener noreferrer">{t('独立打开 Orca', 'Open Orca in a new tab')}</a>
        <button type="button" onClick={() => setLaunch(undefined)}>{t('关闭 Orca 面板', 'Close Orca pane')}</button>
      </div>
      <iframe title={t('Orca 终端、浏览器与文件树', 'Orca terminal, browser, and file tree')}
        src={launch.webUrl} referrerPolicy="no-referrer" allow="clipboard-read; clipboard-write; loopback-network; local-network-access"
        sandbox="allow-scripts allow-same-origin allow-forms allow-downloads" />
    </> : <>
      <button type="button" disabled={pending} onClick={() => void open()}>
        {pending ? t('正在连接…', 'Connecting…') : fullWorkspace ? t('打开桌面工作区', 'Open desktop workspace') : t('连接 Orca', 'Connect to Orca')}</button>
      {error && <p role="alert" className="collab-error">{error}</p>}
    </>}
  </section>;
}
