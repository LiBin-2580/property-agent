import { beforeEach, describe, expect, it, vi } from 'vitest'
import { ref } from 'vue'
import type { WorkOrderDetailResponse } from '@property-agent/api-client'
import { assignWorkOrder, listWorkOrderRepairerCandidates } from '@property-agent/api-client'
import { useWorkOrderAssignment } from '@/admin/workorders/useWorkOrderAssignment'

vi.mock('@property-agent/api-client', () => ({ assignWorkOrder: vi.fn(), listWorkOrderRepairerCandidates: vi.fn() }))

function setup(recommendedRepairerId: string | null = null, roles = ['ROLE-002']) {
  const detail = ref({ id: 'order', status: 'PENDING_ASSIGNMENT', version: '3', recommendedRepairerId,
    expectedCompletionAt: '2026-10-13T08:00:00Z' } as WorkOrderDetailResponse)
  const confirm = vi.fn().mockResolvedValue(undefined), reload = vi.fn().mockResolvedValue(undefined)
  const assignment = useWorkOrderAssignment({ detail: () => detail.value, roles: () => roles,
    confirm, reload, success: vi.fn(), error: vi.fn() })
  return { assignment, detail, confirm, reload }
}

beforeEach(() => {
  vi.resetAllMocks()
  vi.mocked(listWorkOrderRepairerCandidates).mockResolvedValue({ data: [{ id: 'repairer', name: '张师傅' }, { id: 'other', name: '李师傅' }] } as never)
  vi.mocked(assignWorkOrder).mockResolvedValue({ response: { status: 200 } } as never)
})

describe('人工派单请求闭环', () => {
  it('推荐仍有效时默认选择推荐人，可改选其他人并明确确认', async () => {
    const { assignment, confirm } = setup('repairer')
    await assignment.open()
    expect(assignment.repairerId.value).toBe('repairer')
    assignment.repairerId.value = 'other'
    assignment.reason.value = '  技能匹配  '
    await assignment.submit()
    expect(confirm).toHaveBeenCalledWith(expect.stringContaining('李师傅；派单原因：技能匹配'))
    expect(assignWorkOrder).toHaveBeenCalledWith(expect.objectContaining({ body: {
      repairerId: 'other', reason: '技能匹配', expectedCompletionAt: '2026-10-13T08:00:00Z',
    } }))
  })

  it.each([null, 'disabled'])('无有效推荐 %s 时可手选，失效推荐不会进入选择值', async recommended => {
    const { assignment } = setup(recommended)
    await assignment.open()
    expect(assignment.repairerId.value).toBe('')
    assignment.repairerId.value = 'repairer'
    assignment.reason.value = '人工建单派发'
    await assignment.submit()
    expect(assignWorkOrder).toHaveBeenCalledOnce()
  })

  it('管理员可选择推荐人提交，202只反馈进入审批或人工流程', async () => {
    const success = vi.fn()
    const assignment = useWorkOrderAssignment({
      detail: () => ({ id: 'order', status: 'PENDING_ASSIGNMENT', version: '2', recommendedRepairerId: 'repairer' } as WorkOrderDetailResponse),
      roles: () => ['ROLE-001'], confirm: vi.fn().mockResolvedValue(undefined),
      reload: vi.fn().mockResolvedValue(undefined), success, error: vi.fn(),
    })
    await assignment.open()
    assignment.reason.value = '确认推荐人'
    vi.mocked(assignWorkOrder).mockResolvedValueOnce({ response: { status: 202 } } as never)
    await assignment.submit()
    expect(assignWorkOrder).toHaveBeenCalledWith(expect.objectContaining({ body: { repairerId: 'repairer', reason: '确认推荐人' } }))
    expect(success).toHaveBeenCalledWith('已进入审批或人工处理流程')
  })

  it('候选查询期间禁止提交，加载完成后恢复', async () => {
    const { assignment } = setup('repairer')
    let resolveQuery!: (value: never) => void
    vi.mocked(listWorkOrderRepairerCandidates).mockReturnValueOnce(new Promise(resolve => { resolveQuery = resolve }) as never)
    const opening = assignment.open()
    expect(assignment.candidateLoading.value).toBe(true)
    assignment.reason.value = '派单'
    await assignment.submit()
    expect(assignWorkOrder).not.toHaveBeenCalled()
    resolveQuery({ data: [{ id: 'repairer', name: '张师傅' }] } as never)
    await opening
    expect(assignment.candidateLoading.value).toBe(false)
    await assignment.submit()
    expect(assignWorkOrder).toHaveBeenCalledOnce()
  })

  it('取消表单或确认弹窗均不产生派单请求', async () => {
    const { assignment, confirm } = setup('repairer')
    await assignment.open()
    assignment.visible.value = false
    expect(assignWorkOrder).not.toHaveBeenCalled()
    assignment.reason.value = '测试'
    confirm.mockRejectedValueOnce('cancel')
    await assignment.submit()
    expect(assignWorkOrder).not.toHaveBeenCalled()
    expect(assignment.attempt.value).toBeNull()
  })

  it('结果未知后详情变化与表单被改动也只能复用原载荷、版本和 Key', async () => {
    const { assignment, detail } = setup('repairer')
    await assignment.open()
    assignment.reason.value = '原原因'
    vi.mocked(assignWorkOrder).mockRejectedValueOnce(new TypeError('网络中断'))
    await assignment.submit()
    const first = vi.mocked(assignWorkOrder).mock.calls[0]?.[0]
    expect(assignment.locked.value).toBe(true)
    assignment.reason.value = '新的原因'
    assignment.repairerId.value = 'other'
    detail.value = { ...detail.value, version: '4', status: 'PENDING_ACCEPTANCE', expectedCompletionAt: null }
    assignment.visible.value = false
    await assignment.open()
    expect(assignment.canResume.value).toBe(true)
    await assignment.submit()
    expect(vi.mocked(assignWorkOrder).mock.calls[1]?.[0]).toEqual(first)
    expect(assignment.attempt.value).toBeNull()
  })

  it('明确冲突清除旧请求并刷新，不自动换 Key 再提交', async () => {
    const { assignment, reload } = setup('repairer')
    await assignment.open()
    assignment.reason.value = '派单'
    vi.mocked(assignWorkOrder).mockRejectedValueOnce({ status: 409, code: 'VERSION_CONFLICT' })
    await assignment.submit()
    expect(reload).toHaveBeenCalledOnce()
    expect(assignment.attempt.value).toBeNull()
    expect(assignWorkOrder).toHaveBeenCalledOnce()
  })

  it.each([['ROLE-003'], ['ROLE-004']])('拒绝没有派单权限的角色 %s', async role => {
    const { assignment } = setup(null, [role])
    await assignment.open()
    expect(listWorkOrderRepairerCandidates).not.toHaveBeenCalled()
  })

  it('非待派单工单不能创建新请求', async () => {
    const { assignment, detail } = setup()
    detail.value.status = 'IN_PROGRESS'
    await assignment.open()
    await assignment.submit()
    expect(listWorkOrderRepairerCandidates).not.toHaveBeenCalled()
    expect(assignWorkOrder).not.toHaveBeenCalled()
  })

  it('候选加载失败可重新查询，空结果不能提交', async () => {
    const { assignment } = setup()
    vi.mocked(listWorkOrderRepairerCandidates).mockRejectedValueOnce(new Error('离线'))
    await assignment.open()
    expect(assignment.candidateError.value).toContain('查询失败')
    expect(assignment.candidateLoading.value).toBe(false)
    vi.mocked(listWorkOrderRepairerCandidates).mockResolvedValueOnce({ data: [] } as never)
    await assignment.loadCandidates()
    assignment.reason.value = '派单'
    await assignment.submit()
    expect(assignment.candidates.value).toEqual([])
    expect(assignWorkOrder).not.toHaveBeenCalled()
  })
})
