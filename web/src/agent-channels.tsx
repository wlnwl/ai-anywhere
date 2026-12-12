import { useId, useState, type FormEvent } from 'react';
import { agentProviders, isBotArkProvider, supportsDirectApiChat, type AgentProvider } from '../../src/shared/agent-providers';
import type { CollabProject } from '../../src/shared/collaboration';
import { t } from './i18n';

export type Channel = {
  id: string; name: string; provider: AgentProvider; model: string; models?: string[]; modelEfforts?: Record<string, string[]>; baseUrl: string; enabled: boolean;
  botArkMode?: BotArkMode; botArkNode?: BotArkNode; directChat?: boolean;
};
export type BotArkMode = 'cloud' | 'desktop';
export type BotArkNode = 'windows' | 'cloud';
export type BotArkNodes = Partial<Record<BotArkNode, string>>;
export const channelWriteError = t('未能保存通道配置。请检查中继上的文件占用和写入权限后重试。', 'Could not save the channel. Check file locks and write permissions on the relay, then retry.');
export function botArkNodeName(node: BotArkNode, nodes?: BotArkNodes) {
  return nodes?.[node] || (node === 'windows' ? t('Windows 本机', 'Windows PC') : t('云端', 'Cloud'));
}
export function channelDisplayName(channel: Channel, nodes?: BotArkNodes) {
  const node = channel.botArkNode ?? (channel.botArkMode === 'cloud' ? 'cloud' : undefined);
  return node ? channel.name + ' · ' + botArkNodeName(node, nodes) : channel.name;
}
export function historicalChannel(channel: Channel, mode: BotArkMode) {
  return isBotArkProvider(channel.provider) && (channel.botArkNode ? 'cloud' : channel.botArkMode ?? 'desktop') !== mode;
}
type Request = <T>(action: string, payload: Record<string, unknown>) => Promise<T>;
type ChannelProject = Pick<CollabProject, 'id' | 'name' | 'members'>;

export function AgentChannelsPanel({ channels, project, request, online, refresh, botArkMode, botArkNodes, initialOpen = false }: {
  channels: Channel[]; project?: ChannelProject; request: Request; online: boolean; refresh: () => void; botArkMode: BotArkMode; botArkNodes?: BotArkNodes; initialOpen?: boolean;
}) {
  const [open, setOpen] = useState(initialOpen);
  const [editing, setEditing] = useState(initialOpen ? 'new' : '');
  const [provider, setProvider] = useState<AgentProvider>('anthropic');
  const primaryModelList = useId();
  const [modelRows, setModelRows] = useState<{ key: string; id: string; efforts: string }[]>([]);
  const editableModels = provider === 'openai-compatible' || provider === 'amd';
  const [enabled, setEnabled] = useState(true);
  const [removing, setRemoving] = useState('');
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState('');
  const [error, setError] = useState('');
  const current = channels.find(c => c.id === editing);
  const secure = window.location.protocol === 'https:' || window.isSecureContext;
  const disabled = !online || busy || !secure;
  const routeLabels = channels.map(c => c.id.replace(/^api:/, '').slice(0, 8));

  function edit(channel?: Channel) {
    setEditing(channel?.id || 'new');
    setProvider(channel?.provider || 'anthropic');
    const models = channel?.models ?? (channel?.modelEfforts ? [channel.model] : []);
    setModelRows(models.map(id => ({ key: crypto.randomUUID(), id, efforts: channel?.modelEfforts?.[id]?.join(', ') ?? '' })));
    setEnabled(channel?.enabled ?? true);
    setRemoving(''); setError(''); setMessage('');
  }

  async function perform(work: () => Promise<void>) {
    if (disabled) return;
    setBusy(true); setError(''); setMessage('');
    try { await work(); }
    catch (e) {
      const code = e instanceof Error ? e.message : String(e);
      setError(code === 'agent_channel_in_use' ? t('请先移出使用此通道的项目，并处理排队中的任务。', 'Remove this channel from its projects and resolve queued tasks first.')
        : code === 'agent_channel_busy' ? t('通道正在执行任务或测试。', 'The channel is running a task or test.')
        : code === 'agent_channel_store_write_failed' ? channelWriteError
        : code === 'invalid_agent_models' ? t('模型 ID 必须唯一，每个通道最多 100 个。', 'Use unique model IDs, up to 100 per channel.')
        : code === 'invalid_agent_model_efforts' ? t('每个模型最多支持 16 个不同档位。档位 ID 可用字母、数字、下划线或连字符。', 'Use up to 16 unique effort IDs per model, using letters, digits, underscores or hyphens.')
        : code === 'agent_api_origin_not_allowed' ? t('此 API 地址需要中继管理员加入 BRIDGE_AGENT_API_ORIGINS。', 'Ask the relay operator to add this API origin to BRIDGE_AGENT_API_ORIGINS.')
        : code === 'agent_api_key_required' ? t('请为此 API 地址输入密钥。', 'Enter an API key for this endpoint.') : code);
    } finally { setBusy(false); }
  }

  async function join(channel: Channel, target: ChannelProject) {
    await request('collab.configureMember', { projectId: target.id, deviceId: channel.id, workspace: '', enabled: true });
    setMessage(t(`“${channel.name}”已加入“${target.name}”。`, `${channel.name} joined ${target.name}.`));
    refresh();
  }

  function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const data = new FormData(event.currentTarget);
    const submitter = (event.nativeEvent as SubmitEvent).submitter;
    const addToProject = submitter?.getAttribute('value') === 'join';
    const payload: Record<string, unknown> = { name: data.get('name'), provider, model: data.get('model'),
      enabled, baseUrl: String(data.get('baseUrl') || '').trim() };
    if (editableModels) {
      const primary = String(payload.model ?? '').trim();
      const rows = modelRows.map(row => ({ id: row.id.trim(), efforts: row.efforts.split(/[,，\s]+/u).filter(Boolean) }));
      const ids = rows.map(row => row.id);
      if (new Set(ids).size !== ids.length) { setError(t('同一个模型 ID 只能配置一次。', 'Each model ID can appear only once.')); return; }
      if (ids.length || current?.models) payload.models = ids.includes(primary) ? ids : [primary, ...ids];
      payload.modelEfforts = Object.fromEntries(rows.filter(row => row.efforts.length).map(row => [row.id, row.efforts]));
    }
    if (supportsDirectApiChat(provider)) payload.directChat = data.has('directChat');
    if (editing !== 'new') payload.id = editing;
    if (data.get('apiKey')) payload.apiKey = data.get('apiKey');
    void perform(async () => {
      const { channel } = await request<{ channel: Channel }>('agent.save', payload);
      setEditing('');
      setMessage(t(`通道“${channel.name}”已保存。`, `Channel ${channel.name} saved.`));
      refresh();
      if (addToProject && project && enabled) await join(channel, project);
    });
  }

  return <details className="collab-section" open={open} onToggle={event => setOpen(event.currentTarget.open)}>
    <summary>{t('Agent 通道', 'Agent channels')} · {channels.length}</summary>
    {channels.length > 0 && <ul className="collab-members">{channels.map((c, index) => {
      const joined = project?.members.some(member => member.deviceId === c.id && member.enabled);
      const shortId = routeLabels[index];
      const route = routeLabels.indexOf(shortId) === routeLabels.lastIndexOf(shortId) ? shortId : c.id;
      const modelCount = c.models?.length ?? 1;
      const historical = historicalChannel(c, botArkMode);
      return <li key={c.id} data-channel-id={c.id}>
        <div><strong>{channelDisplayName(c, botArkNodes)}</strong><span className="collab-meta" title={c.id}>{t('通道 ID', 'Channel ID')} {route}</span>
          <span className="collab-meta">{agentProviders[c.provider].label} · {c.model} · {t(`${modelCount} 个模型`, `${modelCount} ${modelCount === 1 ? 'model' : 'models'}`)} · {historical ? t('历史通道 · 仅供查看', 'Historical channel · view only') : c.enabled ? t('已启用', 'Enabled') : t('已暂停', 'Paused')}</span>
          {c.directChat && <span className="collab-meta">{t('已开启直聊', 'Direct chat enabled')}</span>}
          {project && joined && <span className="collab-meta">{t(`已加入“${project.name}”`, `Joined ${project.name}`)}</span>}</div>
        <div className="collab-channel-actions">
          {project && !joined && !historical && <button type="button" disabled={disabled || !c.enabled} onClick={() => void perform(() => join(c, project))}>
            {t(`加入“${project.name}”`, `Add to ${project.name}`)}</button>}
          {!isBotArkProvider(c.provider) && <button type="button" disabled={disabled} onClick={() => edit(c)}>{t('编辑', 'Edit')}</button>}
          {!historical && <button type="button" disabled={disabled || !c.enabled} onClick={() => void perform(async () => {
            await request('agent.test', { id: c.id }); setMessage(t('模型已返回测试响应。', 'The model answered the test request.'));
          })}>{t('测试模型', 'Test model')}</button>}
          <button type="button" disabled={disabled} onClick={() => setRemoving(c.id)}>{t('删除', 'Remove')}</button></div>
      </li>;
    })}</ul>}
    {removing && <div className="collab-channel-actions"><span>{t('删除此通道和保存的密钥？', 'Delete this channel and its saved key?')}</span>
      <button type="button" disabled={disabled} onClick={() => void perform(async () => {
        await request('agent.remove', { id: removing }); setRemoving(''); setEditing('');
        setMessage(t('通道已删除。', 'Channel removed.')); refresh();
      })}>{t('确认删除', 'Confirm removal')}</button>
      <button type="button" disabled={busy} onClick={() => setRemoving('')}>{t('取消', 'Cancel')}</button></div>}
    {!editing && <button type="button" disabled={disabled} onClick={() => edit()}>{t('添加 Agent 通道', 'Add agent channel')}</button>}
    {editing && <form className="collab-fields" key={editing} onSubmit={save}>
      <label>{t('通道名称', 'Channel name')}<input disabled={disabled} required name="name" maxLength={80} defaultValue={current?.name} /></label>
      <label>{t('服务商', 'Provider')}<select name="provider" value={provider} disabled={disabled} onChange={event => { setProvider(event.target.value as AgentProvider); setModelRows([]); }}>
        {Object.entries(agentProviders).filter(([id]) => !isBotArkProvider(id)).map(([id, preset]) => <option key={id} value={id}>{preset.label}</option>)}</select></label>
      {current?.models && current.provider === provider && !editableModels ? <label>{t('默认模型', 'Default model')}<select required disabled={disabled} name="model" defaultValue={current.model}>
        {current.models.map(model => <option key={model} value={model}>{model}</option>)}</select></label>
        : <label>{provider === 'dot' ? t('Dot 事件频道', 'Dot event channel') : (editableModels ? t('默认模型 ID', 'Default model ID') : t('模型 ID', 'Model ID'))}<input key={provider} required disabled={disabled} name="model" defaultValue={current?.provider === provider ? current.model : provider === 'dot' ? 'default' : ''} list={editableModels ? primaryModelList : undefined} autoComplete="off" /></label>}
      {editableModels && <datalist id={primaryModelList}>{modelRows.filter(row => row.id).map(row => <option key={row.key} value={row.id} />)}</datalist>}
      <label>{provider === 'dot' ? t('dots-bridge 应用 API 根地址', 'dots-bridge application API root') : t('API 基础地址（留空使用官方地址）', 'API base URL (optional for official providers)')}<input key={provider} type="url" required={provider === 'dot'} disabled={disabled} name="baseUrl"
        onChange={() => setModelRows([])} defaultValue={current?.provider === provider ? current.baseUrl : ''} placeholder={agentProviders[provider].baseUrl} /></label>
      {editableModels && <details className="agent-model-options">
        <summary>{t('可选模型与推理强度', 'Available models and reasoning efforts')}</summary>
        <p className="collab-help">{t('填写此 API 实际支持的模型。多个档位用逗号分隔，留空沿用服务商默认设置。', 'List models supported by this API. Separate effort IDs with commas, or leave blank for provider defaults.')}</p>
        {modelRows.map(row => <div className="collab-fields" key={row.key}>
          <label>{t('模型 ID', 'Model ID')}<input required disabled={disabled} maxLength={200} value={row.id}
            onChange={event => setModelRows(items => items.map(item => item.key === row.key ? { ...item, id: event.target.value } : item))} /></label>
          <label>{t('推理强度', 'Reasoning efforts')}<input disabled={disabled} maxLength={800} value={row.efforts} placeholder="low, medium, high"
            onChange={event => setModelRows(items => items.map(item => item.key === row.key ? { ...item, efforts: event.target.value } : item))} /></label>
          <button type="button" disabled={disabled} onClick={() => setModelRows(items => items.filter(item => item.key !== row.key))}>{t('移除模型配置', 'Remove model configuration')}</button>
        </div>)}
        <button type="button" disabled={disabled || modelRows.length >= 100} onClick={() => setModelRows(items => [
          ...items, { key: crypto.randomUUID(), id: '', efforts: '' },
        ])}>{t('添加模型配置', 'Add model configuration')}</button>
      </details>}
      {provider === 'dot' && <p className="collab-help">{t('使用已订阅 app.message.created 的频道，并填写该桥的应用 API Key。', 'Use a channel subscribed to app.message.created and the application API key for that bridge.')}</p>}
      <label>{current?.provider === provider ? t('更换 API Key（留空保留）', 'Replace API key (leave blank to keep)') : 'API Key'}
        <input key={provider} disabled={disabled} type="password" required={current?.provider !== provider} name="apiKey" autoComplete="new-password" /></label>
      <label className="collab-check"><input type="checkbox" disabled={disabled} name="enabled" checked={enabled} onChange={e => setEnabled(e.target.checked)} />{t('启用通道', 'Enable channel')}</label>
      {supportsDirectApiChat(provider) && <label className="collab-check">
        <input key={provider} type="checkbox" name="directChat" disabled={disabled} defaultChecked={current?.provider === provider && current.directChat === true} />
        {t('在直聊中显示', 'Show in direct chat')}
      </label>}
      <div className="collab-channel-actions"><button disabled={disabled}>{t('保存通道', 'Save channel')}</button>
        {project && !project.members.some(member => member.deviceId === editing && member.enabled) &&
          <button className="collab-primary" value="join" disabled={disabled || !enabled}>{t(`保存并加入“${project.name}”`, `Save and add to ${project.name}`)}</button>}
        <button type="button" disabled={busy} onClick={() => setEditing('')}>{t('取消', 'Cancel')}</button></div>
    </form>}
    <p className="collab-help">{t('测试会调用一次模型，费用按供应商计费。自定义地址由中继主机通过 BRIDGE_AGENT_API_ORIGINS 授权。', 'Testing sends a model request billed by your provider. The relay operator can allow custom origins with BRIDGE_AGENT_API_ORIGINS.')}</p>
    {!secure && <p role="alert">{t('请使用 HTTPS 管理 API 密钥。', 'Use HTTPS to manage API keys.')}</p>}
    {message && <p role="status">{message}</p>}{error && <p className="collab-error" role="alert">{error}</p>}
  </details>;
}
