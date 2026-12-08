import { useState, type FormEvent } from 'react';
import { t } from './i18n';
import { AppearanceToggle } from './appearance-toggle';
import { BrandMark } from './brand-mark';
import { AndroidDownloadLink } from './android-download-link';
import './team-account.css';

export type TeamSession = { id: string; username: string; role: 'owner' | 'member' };
export type TeamAuth = { required: true; configured: boolean; account: TeamSession | null; directLogin?: boolean; canBootstrap?: boolean };
export type Request = <T>(action: string, payload: Record<string, unknown>) => Promise<T>;

export function secureAccountTransport() {
  return window.isSecureContext && (location.protocol === 'https:' || (location.protocol === 'http:' &&
    (location.hostname === 'localhost' || location.hostname.endsWith('.localhost') ||
      location.hostname === '[::1]' || /^127\.\d+\.\d+\.\d+$/.test(location.hostname))));
}

export const teamAccess = t('团队成员可使用此中继的所有执行设备，并查看共享项目、任务和文件。',
  'Team members can use every worker on this relay and view shared projects, tasks and files.');
export const passwordHint = t('密码长度为 12 到 256 个字符。', 'Use a password between 12 and 256 characters.');
export const usernameHint = t('用户名为 3 到 48 个字符，可用字母、数字、点、下划线和连字符。',
  'Use 3–48 letters, numbers, dots, underscores or hyphens for the username.');

export function friendlyError(error: unknown) {
  switch (error instanceof Error ? error.message : '') {
    case 'invalid_credentials': case 'authentication_failed':
      return t('用户名或密码不正确，或账号已停用。', 'Check the username and password, or ask the owner to enable the account.');
    case 'team_auth_rate_limited': return t('尝试次数过多，请稍后再试。', 'Too many attempts. Try again later.');
    case 'invalid_username': return usernameHint;
    case 'invalid_password': return passwordHint;
    case 'username_unavailable': return t('此用户名已被使用。', 'This username is already in use.');
    case 'device_bound_to_another_account': return t('设备已绑定其他账号，请先注销该账号。', 'Sign out of the account currently bound to this device.');
    case 'account_forbidden': return t('此操作需要相应的团队账号权限。', 'This action requires team account permission.');
    case 'team_already_configured': case 'owner_already_configured':
      return t('团队管理员已建立，请刷新页面后登录。', 'The owner has already been created. Refresh to sign in.');
    default: return t('操作未完成，请刷新页面核对状态后重试。', 'The operation did not finish. Refresh to check the current state.');
  }
}

export function UsernameInput({ creating }: { creating: boolean }) {
  return <label>{t('用户名', 'Username')}
    <input name="username" required minLength={3} maxLength={48} autoCapitalize="none" spellCheck={false}
      autoComplete={creating ? 'off' : 'username'} />
  </label>;
}
export function PasswordInput({ creating, current = false }: { creating: boolean; current?: boolean }) {
  return <label>{current ? t('当前密码', 'Current password') : creating ? t('新密码', 'New password') : t('密码', 'Password')}
    <input type="password" name={current ? 'currentPassword' : 'password'} required minLength={creating ? 12 : undefined}
      maxLength={256} autoComplete={creating ? 'new-password' : 'current-password'} />
  </label>;
}

export function TeamLogin({ configured, canBootstrap, request, online, onSignedIn, showDownload }: {
  configured: boolean; canBootstrap: boolean; request: Request; online: boolean; onSignedIn: () => void; showDownload: boolean;
}) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const secure = secureAccountTransport();
  const awaitingOwner = !configured && !canBootstrap;
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!online || busy || !secure || awaitingOwner) return;
    const form = event.currentTarget;
    const data = new FormData(form);
    setBusy(true);
    setError('');
    try {
      await request(configured ? 'team.login' : 'team.bootstrap', { username: data.get('username'), password: data.get('password') });
      form.reset();
      onSignedIn();
      setBusy(false);
    } catch (reason) { setError(friendlyError(reason)); setBusy(false); }
  }
  return <main className="login-shell">
    <div className="login-appearance"><AppearanceToggle /></div>
    <section className="login-card team-login-card">
      <BrandMark />
      <h1>{awaitingOwner ? t('等待管理员初始化', 'Waiting for owner setup')
        : configured ? t('登录 AI Anywhere', 'Sign in to AI Anywhere') : t('建立团队管理员', 'Create the team owner')}</h1>
      <p className="login-copy">{awaitingOwner
        ? t('请让服务器管理员建立首个团队账号，然后刷新页面登录。', 'Ask your server administrator to create the first team account, then refresh to sign in.')
        : configured ? t('使用团队账号和密码登录。此浏览器会记住你的登录状态。', 'Enter your team username and password. This browser will remember your sign-in.')
        : t('此设备已配对。为团队创建第一个账号，用于管理成员和设备。', 'This device is paired. Create the first account to manage team members and devices.')}</p>
      {awaitingOwner && <p><code>./scripts/relay.sh init-owner admin</code></p>}
      <p className="login-copy">{teamAccess}</p>
      {awaitingOwner ? <button type="button" className="pair-device-button" onClick={() => window.location.reload()}>
        {t('刷新登录页', 'Refresh sign-in page')}</button> : <form onSubmit={submit} className="team-fields">
        <UsernameInput creating={!configured} />
        <PasswordInput creating={!configured} />
        {!configured && <small>{usernameHint} {passwordHint}</small>}
        <button type="submit" className="pair-device-button" disabled={busy || !online || !secure}>
          {configured ? t('登录', 'Sign in') : t('创建管理员账号', 'Create owner account')}
        </button>
      </form>}
      {(!secure || !online || error) && <p role="alert" className="team-message">
        {!secure ? t('请通过 HTTPS 地址登录。', 'Open the HTTPS address to sign in.')
          : !online ? t('正在重新连接中继…', 'Reconnecting to relay…') : error}
      </p>}
      {showDownload && <AndroidDownloadLink />}
    </section>
  </main>;
}
