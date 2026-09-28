import { describe, expect, it } from 'vitest'
import approvalPageSource from '@/admin/agent/ApprovalQueuePage.vue?raw'

describe('approval queue recovery', () => {
  it('reloads the affected approval by id after a mutation or conflict', () => {
    expect(approvalPageSource).toMatch(/async function refreshApproval[\s\S]*await load\(\)[\s\S]*getApprovalRequest/)
    expect(approvalPageSource).toContain('isStateOrVersionConflict(e)')
    expect(approvalPageSource).not.toContain("errorMessage(e, '').includes('状态')")
  })

  it('prevents duplicate decisions while keeping repairer override optional', () => {
    expect(approvalPageSource).toContain('pendingAction.value')
    expect(approvalPageSource).not.toContain("ElMessage.warning('请选择在岗维修人员')")
  })

  it('does not request the ROLE-001 account directory for other approval roles', () => {
    expect(approvalPageSource).toMatch(/async function loadRepairers[\s\S]*includes\('ROLE-001'\)[\s\S]*return[\s\S]*listInternalAccounts/)
  })
})
