import { describe, expect, it } from 'vitest'
import { isApprovalRefreshConflict } from './approvalConflict'

describe('approval conflict recovery', () => {
  it.each(['STATE_CONFLICT', 'VERSION_CONFLICT'])(
    'refreshes approval data for %s',
    (code) => {
      expect(isApprovalRefreshConflict({ code })).toBe(true)
    },
  )

  it.each([
    { code: 'VALIDATION_FAILED' },
    { code: 'FORBIDDEN' },
    new Error('普通网络错误'),
    null,
    undefined,
  ])('does not refresh for non-conflict errors', (error) => {
    expect(isApprovalRefreshConflict(error)).toBe(false)
  })
})
