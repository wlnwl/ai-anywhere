import { useEffect, useState } from 'react';
import type { CollabProject } from '../../src/shared/collaboration';
import { deviceIdFromPublicKey } from '../../src/shared/device-auth';
import { environmentDisplayName, type EnvironmentLabels } from './execution-environments';
import { t } from './i18n';

type Request = <T>(action: string, payload: Record<string, unknown>) => Promise<T>;
type PendingConnector = { requestId: string; id: string; routeDeviceId: string; label: string };

export function LocalAgentPanel({ isOwner, online, request, onApproved }: {
  isOwner: boolean; online: boolean; request: Request; onApproved: (route: string) => void;
}) {
  const [agent, setAgent] = useState('claude-code');
  const [platform, setPlatform] = useState<'linux' | 'windows'>('linux');
  const [copyStatus, setCopyStatus] = useState('');
  const [reload, setReload] = useState(0);
  const [pending, setPending] = useState<PendingConnector[] | null>(null);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [hostRecord, setHostRecord] = useState('');
  let host: { routeDeviceId: string; publicKey: string; label: string; fingerprint: string } | undefined;
  if (hostRecord.trim()) {
    try {
      const { routeDeviceId, publicKey, label } = JSON.parse(hostRecord.trim());
      if (typeof label === 'string' && label.trim() && label.length <= 80 && typeof routeDeviceId === 'string'
          && /^[a-zA-Z0-9._-]{1,128}$/.test(routeDeviceId) && typeof publicKey === 'string') {
        host = { routeDeviceId, publicKey, label, fingerprint: deviceIdFromPublicKey(publicKey) };
      }
    } catch { /* Wait for the complete public registration record. */ }
  }
  useEffect(() => {
    if (platform !== 'windows' || !isOwner || !online) return;
    let mounted = true;
    request<{pending: PendingConnector[]}>('connector.pending', {}).then(result => {
      if (mounted) { setPending(result.pending); setError(''); }
    }).catch(err => { if (mounted) setError(err.message); });
    return () => { mounted = false; };
  }, [platform, isOwner, online, request, reload]);

  async function approve(row: PendingConnector) {
    setSaving(true); setError(''); setNotice('');
    try {
      await request('connector.approve', {requestId: row.requestId});
      setPending(list => list?.filter(item => item.requestId !== row.requestId) ?? []);
      setNotice(t(`已批准 ${row.label}。请在下方将设备绑定到项目目录。`, `Approved ${row.label}. Link this worker to its project directory below.`));
      onApproved(row.routeDeviceId);
    } catch (err) {
      const code = err instanceof Error ? err.message : String(err);
      setError(code === 'connector_request_not_found' ? t('申请已过期或已处理，请刷新列表。', 'Request expired or already handled. Refresh the list.')
        : code === 'device_route_conflict' ? t('路由已被占用。请在新电脑上为连接器指定其他 DeviceId。', 'This route is in use. Set another DeviceId on the new computer.') : code);
    } finally { setSaving(false); }
  }

  const relayUrl = (location.protocol === 'https:' ? 'wss://' : 'ws://') + location.host + '/ws';
  const cli = agent === 'antigravity' ? 'agy' : agent === 'claude-code' ? 'claude' : 'codex';
  const unit = agent === 'codex' ? 'aianywhere-connector' : `aianywhere-${agent}-connector`;
  const setup = platform === 'windows' ? [
    'git clone https://github.com/wlnwl/ai-anywhere.git', 'cd ai-anywhere',
    'npm.cmd ci', 'npm.cmd run build:node',
    '$workspace = (Resolve-Path -LiteralPath (Read-Host "Project folder")).Path',
    '$token = Read-Host "Relay connector token" -AsSecureString',
    '.\\scripts\\install-connector.ps1 -Agent ' + agent + " -BridgeUrl '" + relayUrl.replace(/'/g, "''") + "' -AllowedRoots $workspace -CollaborationRoots $workspace -ConnectorToken $token",
  ].join('\n') : [
    'git clone https://github.com/wlnwl/ai-anywhere.git &&',
    'cd ai-anywhere &&',
    'read -r -p "Existing project directory: " workspace &&',
    '[ -n "$workspace" ] && workspace=$(realpath -e -- "$workspace") &&',
    `sudo sh ./scripts/install-linux-connector.sh --agent ${agent} \\`,
    `  --agent-bin "$(command -v ${cli})" --user "$(id -un)" \\`,
    `  --label "${cli} · $(hostname -s)" --bridge-url '${relayUrl.replace(/'/g, "'\\''")}' \\`,
    '  --collaboration-root "$workspace" --device-key',
  ].join('\n');
  return <>
    <section className="collab-section collab-fields"><h3>{t('接入远程 Agent', 'Connect a remote agent')}</h3>
      <label>{t('执行主机', 'Worker host')}<select value={platform} onChange={e => { setPlatform(e.target.value === 'windows' ? 'windows' : 'linux'); setCopyStatus(''); }}>
        <option value="linux">{t('Linux 服务器 · systemd', 'Linux server · systemd')}</option>
        <option value="windows">{t('Windows 电脑', 'Windows PC')}</option>
      </select></label>
      <label>{t('运行时', 'Runtime')}<select value={agent} onChange={e => { setAgent(e.target.value); setCopyStatus(''); }}>
        <option value="claude-code">Claude Code</option><option value="codex">Codex</option><option value="antigravity">Antigravity (agy)</option>
      </select></label>
      <p className="collab-help">{platform === 'linux'
        ? t('在已登录 CLI 的服务器账号下打开 Bash。需要 Git、systemd、sudo 和 Node.js 22.12+（含 npm）。输入已有项目目录后，服务器用自己的设备密钥主动连接中继。', 'Open Bash as the user signed in to the CLI. Install Git, systemd, sudo and Node.js 22.12+ with npm. Enter an existing project directory. The server connects outbound using its own device key.')
        : t('在执行电脑上安装 Git、Node.js 22.12+，并登录所选 CLI。打开 PowerShell，运行下列命令，输入已有项目目录和管理员提供的连接器令牌。', 'On the worker, install Git and Node.js 22.12+ and sign in to the selected CLI. In PowerShell, run these commands, then enter an existing project folder and the connector token from your administrator.')}</p>
      {agent === 'claude-code' && <p className="collab-help">{t('Claude Code 2.1.248+ 可处理聊天室消息和协作任务。', 'Claude Code 2.1.248+ can handle room messages and team tasks.')}</p>}
      <pre><code>{setup}</code></pre>
      <div className="collab-channel-actions"><button type="button" onClick={async () => {
        try { await navigator.clipboard.writeText(setup); setCopyStatus(t('已复制。', 'Copied.')); }
        catch { setCopyStatus(t('请选中上方命令并复制。', 'Select and copy the commands above.')); }
      }}>{t('复制安装命令', 'Copy setup commands')}</button>
        {copyStatus && <span role="status">{copyStatus}</span>}</div>
      {platform === 'linux' && <p className="collab-help">{t('服务启动后，读取公开登记信息和 SHA-256 指纹。', 'After startup, read the public registration and SHA-256 fingerprint.')}<br />
        <code>sudo journalctl -u {unit} -o cat -g '^Connector (registration|fingerprint):' -n 2 --no-pager</code></p>}
    </section>
    {platform === 'linux' && isOwner && <form className="collab-section collab-fields" onSubmit={async event => {
      event.preventDefault();
      if (!host || saving || !online) return;
      setSaving(true); setError(''); setNotice('');
      try {
        const { routeDeviceId, publicKey, label } = host;
        await request('connector.authorizeKey', { routeDeviceId, publicKey, label });
        setHostRecord(''); onApproved(routeDeviceId);
        setNotice(t(`已登记 ${label}。请在下方绑定项目目录。`, `Registered ${label}. Link its project directory below.`));
      } catch (err) {
        const code = err instanceof Error ? err.message : String(err);
        setError(code === 'device_route_conflict' ? t('设备密钥或路由已绑定。请核对设备身份和路由。', 'This key or route is already bound. Check the worker identity and route.') : code);
      } finally { setSaving(false); }
    }}>
      <h3>{t('登记服务器公钥', 'Register a server key')}</h3>
      <label>{t('粘贴服务器日志中 Connector registration 后的 JSON', 'Paste the JSON after Connector registration in the server log')}
        <textarea rows={2} maxLength={1024} value={hostRecord} onChange={e => setHostRecord(e.target.value)} spellCheck={false} /></label>
      {host ? <div>{host.label} · {host.routeDeviceId}<pre><code>{host.fingerprint}</code></pre></div>
        : hostRecord.trim() && <p className="collab-help">{t('请复制完整的公钥登记记录。', 'Copy the complete public registration record.')}</p>}
      <button type="submit" disabled={!host || saving || !online}>{t('指纹一致，登记设备', 'Fingerprints match · Register device')}</button>
      {error && <p role="alert" className="collab-error">{error}</p>}{notice && <p role="status">{notice}</p>}
    </form>}
    {isOwner && platform === 'windows' ? <section className="collab-section"><h3>{t('待批准的连接器', 'Pending connectors')}</h3>
      <button type="button" disabled={!online || saving} onClick={() => setReload(v => v+1)}>{t('刷新申请', 'Refresh requests')}</button>
      {pending?.length === 0 && <p className="collab-help">{t('暂无申请。新电脑启动连接器后刷新此列表。', 'No pending requests. Start the connector, then refresh this list.')}</p>}
      {Boolean(pending?.length) && <><p className="collab-help">{t('请与执行电脑上的 connector-fingerprint.txt 或连接器日志核对 SHA-256 指纹。', 'Match the SHA-256 fingerprint with connector-fingerprint.txt or the connector log on the worker.')}</p>
        <ul className="collab-members">{pending?.map(row => <li key={row.requestId}><div><strong>{row.label}</strong>
          <code>{row.routeDeviceId}</code><code>{row.id}</code></div>
          <button type="button" disabled={!online || saving} onClick={() => void approve(row)}>{t('批准连接', 'Approve connector')}</button></li>)}</ul></>}
      {notice && <p role="status">{notice}</p>}{error && <p role="alert" className="collab-error">{error}</p>}
    </section> : !isOwner && <p className="collab-help">{t('请将公开登记信息交给团队管理员核对并批准。', 'Ask a team owner to verify and approve this device.')}</p>}
  </>;
}

export function WorkerForm({ project, deviceIds, onlineIds, labels, busy, commit, selected, onSelect }: {
  project: CollabProject; deviceIds: string[]; onlineIds: string[]; labels: EnvironmentLabels; busy: boolean;
  commit: (action: string, payload: Record<string, unknown>) => Promise<CollabProject | undefined>;
  selected: string; onSelect: (id: string) => void;
}) {
  const worker = selected || deviceIds[0];
  const member = project.members.find(item => item.deviceId === worker);
  const [saved, setSaved] = useState('');
  if (!worker) return <p className="collab-help">{t('批准连接器后，设备会出现在这里。', 'Approved connectors will appear here.')}</p>;
  return <>
    <label>{t('设备', 'Device')}<select aria-label={t('设备', 'Device')} value={worker} disabled={busy} onChange={event => {onSelect(event.target.value); setSaved('');}}>
      {!deviceIds.includes(worker) && <option value={worker} disabled>{t('等待设备目录更新…', 'Waiting for the device list…')}</option>}
      {deviceIds.map(id => <option key={id} value={id}>{environmentDisplayName(id, labels)} · {onlineIds.includes(id) ? t('在线', 'Online') : t('离线', 'Offline')}</option>)}
    </select></label>
    {deviceIds.includes(worker) && <form className="collab-fields" key={JSON.stringify([project.id, worker, member?.workspace, member?.enabled])}
      onSubmit={async event => { event.preventDefault(); const data = new FormData(event.currentTarget);
        setSaved('');
        if (await commit('collab.configureMember', { projectId: project.id, deviceId: worker, workspace: String(data.get('workspace') ?? '').trim(), enabled: data.has('enabled') })) setSaved(worker);
      }}>
      <label>{t('设备上的工作目录', 'Workspace on this device')}<input name="workspace" required pattern=".*\S.*" maxLength={4096}
        defaultValue={member?.workspace ?? ''} disabled={busy} placeholder={t('连接器允许访问的本机绝对路径', 'Allowed absolute path on the worker')} /></label>
      <label className="collab-check"><input type="checkbox" name="enabled" defaultChecked={member?.enabled ?? true} disabled={busy} />
        {t('空闲时自动领取下一项任务', 'Claim the next task when idle')}</label>
      <button disabled={busy}>{member ? t('保存设备设置', 'Save worker settings') : t(`加入「${project.name}」`, `Join “${project.name}”`)}</button>
    </form>}
    {saved === worker && member && <p role="status">{t(`已保存到「${project.name}」。`, `Saved to “${project.name}”.`)}</p>}
  </>;
}
