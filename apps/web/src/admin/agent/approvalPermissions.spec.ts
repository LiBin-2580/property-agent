import { describe, expect, it } from 'vitest'
import { canApproveApproval, canWithdrawApproval } from './approvalPermissions'

describe('approval permissions', () => {
  it('uses all current roles', () => {
    expect(canApproveApproval(['ROLE-002', 'ROLE-001'], { status: 'PENDING' })).toBe(true)
    expect(canApproveApproval(['ROLE-002', 'ROLE-003'], { requiresRole003: true, status: 'PENDING' })).toBe(true)
  })
  it('hides terminal actions', () => expect(canApproveApproval(['ROLE-001'], { status: 'APPROVED' })).toBe(false))
  it('allows current requester withdrawal', () => {
    expect(canWithdrawApproval(['ROLE-003'], { requesterId: 'me', status: 'PENDING' }, 'me')).toBe(true)
    expect(canWithdrawApproval(['ROLE-003'], { requesterId: 'other', status: 'PENDING' }, 'me')).toBe(false)
  })
  it('denies role 002 approval', () => expect(canApproveApproval(['ROLE-002'], { status: 'PENDING' })).toBe(false))
  it('denies withdrawal for another requester', () => expect(canWithdrawApproval(['ROLE-001'], { requesterId: 'other', status: 'PENDING' }, 'me')).toBe(false))
  it('denies non-pending withdrawal', () => expect(canWithdrawApproval(['ROLE-002'], { requesterId: 'me', status: 'RETURNED' }, 'me')).toBe(false))
})
