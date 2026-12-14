import { failureCondition } from '../../src/shared/agent-health';
import { t } from './i18n';

export function botArkReplyError(code: string, runtime?: string): string | undefined {
  if (code === 'agent_cooling_down') return t('此通道连续失败，已短暂停止派发。可在通道健康中重新检查。', 'Channel paused after repeated failures. Check it in Agent health.');
  if (code === 'dot_no_subscription') return t('Dot 订阅已失效，请重新订阅并检查连接。', 'Restore the Dot subscription and check the connection.');
  switch (failureCondition(code)) {
    case 'login': return runtime?.startsWith('botark-') || code.startsWith('botark_')
      ? t('登录已失效。请在对应设备的 BotArk 中重新登录，再检查通道。', 'Sign in to BotArk on its host, then check the channel.')
      : t('通道授权失效，请检查 API 密钥或访问权限。', 'Check the API key or channel permissions.');
    case 'limited': return t('请求过于频繁，请稍后重试或切换 Agent。', 'Rate limited. Wait a moment or switch agents.');
    case 'quota': return t('模型额度不足，请补充额度或切换 Agent。', 'Model quota exhausted. Top up or switch agents.');
    case 'binding': return t('账号或实例绑定已变更，请先核对通道。', 'Account or instance changed. Verify this channel.');
    case 'unavailable': return t('服务暂时不可用，重发前请先核对送达状态。', 'Service unavailable. Check delivery before retrying.');
    case 'busy': return t('助手正在执行其他请求，请稍后重试。', 'Assistant busy. Try again later.');
  }
  const legacyTimeout = code === 'The operation was aborted due to timeout';
  if (code === 'botark_dot_reply_timeout' || (legacyTimeout && runtime === 'botark-dot')) {
    return t('等待 Dot 回复超时，消息可能已送达。重发前请先在 BotArk 中核对这次会话。',
      'Timed out waiting for Dot’s reply. Your message may have arrived. Check the conversation in BotArk before sending it again.');
  }
  if (code === 'botark_native_turn_aborted' || code === 'This operation was aborted') {
    return t('等待助手回复已中止（服务重启、连接中断或已取消），消息可能已送达。重发前请先在 BotArk 中核对这次会话。',
      'Stopped waiting for the assistant’s reply (service restarted, connection dropped, or cancelled). Your message may have arrived. Check the conversation in BotArk before sending it again.');
  }
  if (code === 'botark_reply_timeout' || legacyTimeout) {
    return t('等待助手回复超时，消息可能已送达。重发前请先核对这次会话。',
      'Timed out waiting for the assistant’s reply. Your message may have arrived. Check the conversation before sending it again.');
  }
  if (failureCondition(code) === 'uncertain') return t('暂未确认最终回复，请先核对原会话，避免重复执行。', 'No confirmed reply. Check the original conversation before retrying.');
}
