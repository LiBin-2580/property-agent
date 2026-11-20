import type { AssistantFailureReason } from '@property-agent/api-client'

export function newAssistantKey() {
  if (typeof window.crypto.randomUUID === 'function') return window.crypto.randomUUID()
  const bytes = window.crypto.getRandomValues(new Uint8Array(16))
  const fields = new DataView(bytes.buffer)
  fields.setUint8(6, (fields.getUint8(6) & 0x0f) | 0x40)
  fields.setUint8(8, (fields.getUint8(8) & 0x3f) | 0x80)
  const hex = Array.from(bytes, value => value.toString(16).padStart(2, '0')).join('')
  return [hex.slice(0, 8), hex.slice(8, 12), hex.slice(12, 16), hex.slice(16, 20), hex.slice(20)].join('-')
}

export function assistantRequest(signal: AbortSignal) {
  return { signal: window.AbortSignal.any([signal, window.AbortSignal.timeout(15000)]), throwOnError: false as const, cache: 'no-store' as const }
}

const failureMessages: Record<AssistantFailureReason, string> = {
  MODEL_UNAVAILABLE: '该型号当前不可用，请联系管理员检查型号目录。',
  DEPLOYMENT_CHANGED: '服务部署已变更，请重新验证候选型号后再启用。',
  ACCESS_CHANGED: '账号权限已变更，请重新登录核对。',
  PROVIDER_AUTH: '供应商拒绝认证，请管理员检查部署凭据和型号权限。',
  RATE_LIMITED: '请求受到限流，请稍后再试。',
  INVALID_MODEL_OUTPUT: '模型答复未通过校验，请核对型号是否支持所需能力。',
  RESULT_UNKNOWN: '请求可能已经发送，但未收到可确认的结果。请先核对调用记录。',
  EXPIRED: '任务已超时。如仍需查询，可重新发起。',
  SERVICE_UNAVAILABLE: '服务暂不可用，请稍后再试。',
  POLICY_DENIED: '当前小区未获准执行此查询，请联系管理员。',
}

export function assistantFailure(reason?: AssistantFailureReason | null) {
  return reason ? failureMessages[reason] ?? '未能确认结果，请联系管理员。' : '未能确认结果，请联系管理员。'
}
