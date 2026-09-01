import { describe, expect, it } from 'vitest'
import { canAccessCollection } from './collectionPermissions'

describe('collectionPermissions', () => {
  it('ROLE-001 经理可访问催缴管理', () => {
    expect(canAccessCollection(['ROLE-001'])).toBe(true)
  })

  it('ROLE-003 财务可访问催缴管理', () => {
    expect(canAccessCollection(['ROLE-003'])).toBe(true)
  })

  it('ROLE-002 客服不可访问催缴管理', () => {
    expect(canAccessCollection(['ROLE-002'])).toBe(false)
  })

  it('ROLE-004 维修不可访问催缴管理', () => {
    expect(canAccessCollection(['ROLE-004'])).toBe(false)
  })

  it('ROLE-005 业主不可访问催缴管理', () => {
    expect(canAccessCollection(['ROLE-005'])).toBe(false)
  })

  it('多角色包含 ROLE-001 可访问', () => {
    expect(canAccessCollection(['ROLE-002', 'ROLE-001'])).toBe(true)
  })

  it('多角色包含 ROLE-003 可访问', () => {
    expect(canAccessCollection(['ROLE-002', 'ROLE-003'])).toBe(true)
  })

  it('空角色列表不可访问', () => {
    expect(canAccessCollection([])).toBe(false)
  })
})
