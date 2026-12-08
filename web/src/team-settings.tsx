import { useEffect, useRef, useState } from 'react';
import { dateLocale, t } from './i18n';
import { teamAccess, usernameHint, passwordHint, secureAccountTransport, friendlyError, UsernameInput, PasswordInput, type TeamSession, type Request } from './team-account';

type Member = TeamSession & { enabled: boolean; createdAt: number };
type Device = { deviceId: string; label: string; accountId: string; boundAt: number };
type Overview = { accounts: Member[]; devices: Device[] };
type Confirm = { kind: 'disable' | 'revoke'; id: string; label: string };

export function TeamSettings({ account, currentDevice, request, onClose }: {
  account: TeamSession; currentDevice: string; request: Request; onClose: () => void;
}) {
  const dialog = useRef<HTMLDialogElement>(null);
  const [view, setView] = useState<Overview | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [confirm, setConfirm] = useState<Confirm | null>(null);
  const owner = account.role === 'owner';
  useEffect(() => {
    const element = dialog.current!;
    element.showModal();
    return () => element.close();
  }, []);
  useEffect(() => {
    let live = true;
    request<Overview>('team.overview', {}).then(value => { if (live) setView(value); })
      .catch(reason => { if (live) setError(friendlyError(reason)); });
    return () => { live = false; };
  }, [request]);
  async function mutate(action: string, payload: Record<string, unknown>, message = '', form?: HTMLFormElement) {
    if (busy || !secureAccountTransport()) return;
    setBusy(true); setError(''); setNotice('');
    try {
      await request(action, payload);
      form?.reset();
      if (action === 'team.logout' || (action === 'team.revokeDevice' && payload.deviceId === currentDevice)) {
        window.location.reload();
        return;
      }
      setView(await request<Overview>('team.overview', {}));
      setConfirm(null); setNotice(message);
    } catch (reason) { setError(friendlyError(reason)); }
    finally { setBusy(false); }
  }
  return <dialog ref={dialog} className="team-dialog" aria-labelledby="team-dialog-title" onCancel={onClose}>
    <header><h2 id="team-dialog-title">{t('团队账号', 'Team account')}</h2>
      <button type="button" onClick={onClose}>{t('关闭', 'Close')}</button></header>
    <div className="team-scroll">
      <section>
        <div className="team-row"><strong>{account.username}</strong>
          <span>{owner ? t('管理员', 'Owner') : t('成员', 'Member')}</span>
          <button type="button" disabled={busy} onClick={() => void mutate('team.logout', {})}>{t('退出此设备', 'Sign out here')}</button>
        </div>
        <details><summary>{t('修改密码', 'Change password')}</summary>
          <form className="team-fields" onSubmit={e => {
            e.preventDefault();
            const form = e.currentTarget, data = new FormData(form);
            void mutate('team.changePassword', {currentPassword: data.get('currentPassword'), newPassword: data.get('password')},
              t('密码已修改。', 'Password changed.'), form);
          }}>
            <PasswordInput creating={false} current /><PasswordInput creating />
            <small>{passwordHint} {t('其他设备需要重新登录。', 'Other devices will need to sign in again.')}</small>
            <button disabled={busy}>{t('保存新密码', 'Save new password')}</button>
          </form>
        </details>
      </section>
      {owner && <section><h3>{t('团队成员', 'Team members')}</h3>
        {view?.accounts.map(member => <div className="team-row" key={member.id}>
          <span>{member.username}</span>
          <small>{member.role === 'owner' ? t('管理员', 'Owner') : member.enabled ? t('已启用', 'Enabled') : t('已停用', 'Disabled')}</small>
          {member.role !== 'owner' && <button type="button" disabled={busy} onClick={() => member.enabled
            ? setConfirm({kind:'disable',id:member.id,label:member.username})
            : void mutate('team.setEnabled',{accountId:member.id,enabled:true})}>
            {member.enabled ? t('停用', 'Disable') : t('启用', 'Enable')}</button>}
        </div>)}
        <details><summary>{t('添加成员', 'Add member')}</summary>
          <form className="team-fields" onSubmit={e => {
            e.preventDefault();
            const form = e.currentTarget, data = new FormData(form);
            void mutate('team.createMember', {username: data.get('username'), password: data.get('password')},
              t('成员账号已建立。', 'Member account created.'), form);
          }}>
            <p>{teamAccess}</p><UsernameInput creating /><PasswordInput creating />
            <small>{usernameHint} {passwordHint}</small>
            <button disabled={busy}>{t('创建成员账号', 'Create member account')}</button>
          </form>
        </details>
      </section>}
      <section><h3>{t('已登录设备', 'Signed-in devices')}</h3>
        {!view && !error && <p>{t('读取中…', 'Loading…')}</p>}
        {view?.devices.map(device => <div className="team-row" key={device.deviceId}>
          <div><strong>{device.label || device.deviceId.slice(0,12)}</strong>
            <small>{view.accounts.find(member => member.id === device.accountId)?.username} · {device.deviceId.slice(0,8)}
              {device.deviceId === currentDevice && ' · ' + t('当前设备', 'This device')}
              {' · '}{new Date(device.boundAt).toLocaleDateString(dateLocale)}</small></div>
          <button type="button" disabled={busy} onClick={() => setConfirm({kind:'revoke',id:device.deviceId,label:device.label || device.deviceId.slice(0,12)})}>
            {t('撤销设备', 'Revoke device')}</button></div>)}
      </section>
      {confirm && <section className="team-confirm" role="group">
        <p>{confirm.kind === 'disable' ? t(`停用「${confirm.label}」并注销该成员的所有设备？`, `Disable ${confirm.label} and sign out all its devices?`)
          : t(`撤销「${confirm.label}」的登录授权？该设备将退出团队账号。`, `Revoke access for ${confirm.label}? This device will be signed out of the team account.`)}</p>
        <button type="button" disabled={busy} onClick={() => void (confirm.kind === 'disable'
          ? mutate('team.setEnabled',{accountId:confirm.id,enabled:false})
          : mutate('team.revokeDevice',{deviceId:confirm.id}))}>{t('确认', 'Confirm')}</button>
        <button type="button" disabled={busy} onClick={() => setConfirm(null)}>{t('取消', 'Cancel')}</button>
      </section>}
      {error && <p role="alert" className="team-message">{error}</p>}
      {notice && <p role="status">{notice}</p>}
    </div>
  </dialog>;
}
