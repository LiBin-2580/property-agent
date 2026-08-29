import { describe, expect, it } from 'vitest'
import { canViewTimeoutSettings, canManageTimeoutSettings } from '@/admin/workorders/workOrderPermissions'

describe('timeout settings permissions', () => {
  it('allows ROLE-001 to view and manage timeout settings', () => {
    expect(canViewTimeoutSettings(['ROLE-001'])).toBe(true)
    expect(canManageTimeoutSettings(['ROLE-001'])).toBe(true)
  })

  it('denies ROLE-002 from viewing or managing timeout settings', () => {
    expect(canViewTimeoutSettings(['ROLE-002'])).toBe(false)
    expect(canManageTimeoutSettings(['ROLE-002'])).toBe(false)
  })

  it('denies ROLE-004 from viewing or managing timeout settings', () => {
    expect(canViewTimeoutSettings(['ROLE-004'])).toBe(false)
    expect(canManageTimeoutSettings(['ROLE-004'])).toBe(false)
  })

  it('denies ROLE-005 from viewing or managing timeout settings', () => {
    expect(canViewTimeoutSettings(['ROLE-005'])).toBe(false)
    expect(canManageTimeoutSettings(['ROLE-005'])).toBe(false)
  })

  it('denies empty roles from viewing or managing timeout settings', () => {
    expect(canViewTimeoutSettings([])).toBe(false)
    expect(canManageTimeoutSettings([])).toBe(false)
  })
})
