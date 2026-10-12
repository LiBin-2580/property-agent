import { computed, ref } from 'vue'
import { assignWorkOrder, listWorkOrderRepairerCandidates, type AssignmentRequest, type WorkOrderDetailResponse, type ListWorkOrderRepairerCandidatesResponse } from '@property-agent/api-client'
import { canAssignWorkOrder } from './workOrderPermissions'
import { errorMessage } from '@/shared/api/errors'

export function useWorkOrderAssignment(options: {
  detail: () => WorkOrderDetailResponse | null
  roles: () => readonly string[]
  confirm: (message: string) => Promise<unknown>
  reload: () => Promise<void>
  success: (message: string) => void
  error: (message: string) => void
}) {
  const visible = ref(false)
  const status = ref<'idle' | 'loading' | 'error'>('idle')
  const candidates = ref<ListWorkOrderRepairerCandidatesResponse>([])
  const candidateLoading = ref(false)
  const candidateError = ref('')
  const repairerId = ref(''), reason = ref('')
  const attempt = ref<{ key: string; workOrderId: string; version: string; name: string; body: AssignmentRequest } | null>(null)
  const locked = computed(() => attempt.value !== null || status.value === 'loading')
  const canResume = computed(() => attempt.value !== null && attempt.value.workOrderId === options.detail()?.id
    && options.roles().some(role => role === 'ROLE-001' || role === 'ROLE-002'))
  const selectedName = computed(() => attempt.value?.name || candidates.value.find(item => item.id === repairerId.value)?.name || '')
  let querySequence = 0

  async function loadCandidates() {
    const sequence = ++querySequence
    candidateLoading.value = true
    candidateError.value = ''
    candidates.value = []
    try {
      const { data } = await listWorkOrderRepairerCandidates()
      if (sequence !== querySequence) return
      candidates.value = data || []
      if (!candidates.value.some(item => item.id === repairerId.value)) repairerId.value = ''
    } catch (error) {
      if (sequence === querySequence) candidateError.value = errorMessage(error, '维修人员查询失败，请重试')
    } finally {
      if (sequence === querySequence) candidateLoading.value = false
    }
  }

  async function open() {
    const current = options.detail()
    if (!current || status.value === 'loading') return
    if (attempt.value) {
      if (canResume.value) visible.value = true
      return
    }
    if (!canAssignWorkOrder(current.status, options.roles())) return
    repairerId.value = current.recommendedRepairerId || ''
    reason.value = ''
    visible.value = true
    await loadCandidates()
  }

  async function submit() {
    const current = options.detail()
    if (!current || status.value === 'loading') return
    if (attempt.value ? !canResume.value : !canAssignWorkOrder(current.status, options.roles())) return
    if (!attempt.value && (candidateLoading.value || candidateError.value || !selectedName.value
      || !reason.value.trim() || reason.value.trim().length > 500)) return
    // 确认弹窗前冻结完整请求；用户取消时不会保存或发送请求。
    const proposed = attempt.value || {
      key: globalThis.crypto.randomUUID(), workOrderId: current.id, version: current.version || '0',
      name: selectedName.value,
      body: { repairerId: repairerId.value, reason: reason.value.trim(),
        ...(current.expectedCompletionAt ? { expectedCompletionAt: current.expectedCompletionAt } : {}) },
    }
    status.value = 'loading'
    try {
      await options.confirm(`${attempt.value ? '上次请求结果未确认，重试将复用原人员、原因、预计完成时间、版本和幂等键。' : ''}维修人员：${proposed.name}；派单原因：${proposed.body.reason}。${proposed.body.expectedCompletionAt ? `预计完成：${proposed.body.expectedCompletionAt}。` : ''}提交后由服务端按风险规则决定直接派单、审批或人工处理。`)
    } catch {
      status.value = attempt.value ? 'error' : 'idle'
      return
    }
    attempt.value = proposed
    try {
      const { response } = await assignWorkOrder({
        path: { workOrderId: proposed.workOrderId },
        headers: { 'Idempotency-Key': proposed.key, 'If-Match': proposed.version },
        body: proposed.body,
      })
      if (!response || ![200, 202].includes(response.status)) throw new Error('派单结果未确认')
      attempt.value = null
      status.value = 'idle'
      visible.value = false
      options.success(response.status === 202 ? '已进入审批或人工处理流程' : '工单已派单')
      await options.reload()
    } catch (error) {
      const problem = error as { status?: number; code?: string } | null
      if (problem?.status === 409 || ['STATE_CONFLICT', 'VERSION_CONFLICT', 'IDEMPOTENCY_CONFLICT'].includes(problem?.code || '')) {
        attempt.value = null
        status.value = 'idle'
        visible.value = false
        await options.reload()
        options.error('工单状态、版本或维修人员已变化；已刷新详情，请重新确认后再操作')
        return
      }
      status.value = 'error'
      options.error(errorMessage(error, '派单请求结果未确认；请使用原请求安全重试'))
    }
  }

  return { visible, status, candidates, candidateLoading, candidateError, repairerId, reason,
    attempt, locked, canResume, selectedName, open, submit, loadCandidates }
}
