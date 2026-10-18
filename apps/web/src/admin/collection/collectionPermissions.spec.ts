import { describe, expect, it } from 'vitest'
import {
  canAccessCollection,
  canCreateCollectionTask,
  canRequestCollectionRecovery,
  canSkipCollectionReminder,
} from './collectionPermissions'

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

  it('仅 ROLE-003 可跳过活跃任务中的待处理提醒', () => {
    expect(canSkipCollectionReminder(['ROLE-003'], 'ACTIVE', 'PENDING')).toBe(true)
    expect(canSkipCollectionReminder(['ROLE-003'], 'PAUSED', 'DRAFT_LETTER')).toBe(true)
    expect(canSkipCollectionReminder(['ROLE-001'], 'ACTIVE', 'PENDING')).toBe(false)
    expect(canSkipCollectionReminder(['ROLE-003'], 'COMPLETED', 'PENDING')).toBe(false)
    expect(canSkipCollectionReminder(['ROLE-003'], 'ACTIVE', 'SENT')).toBe(false)
  })

  it('经理或财务仅可为暂停任务的已解决争议申请恢复', () => {
    expect(canRequestCollectionRecovery(['ROLE-001'], 'PAUSED', 'SERVICE_RESOLVED')).toBe(true)
    expect(canRequestCollectionRecovery(['ROLE-003'], 'PAUSED', 'SERVICE_RESOLVED')).toBe(true)
    expect(canRequestCollectionRecovery(['ROLE-002'], 'PAUSED', 'SERVICE_RESOLVED')).toBe(false)
    expect(canRequestCollectionRecovery(['ROLE-003'], 'ACTIVE', 'SERVICE_RESOLVED')).toBe(false)
    expect(canRequestCollectionRecovery(['ROLE-003'], 'PAUSED', 'RECOVERY_PENDING')).toBe(false)
    expect(canRequestCollectionRecovery(['ROLE-003'], 'COMPLETED', 'SERVICE_RESOLVED')).toBe(false)
  })

  it('仅财务可见人工新建催缴任务入口', () => {
    expect(canCreateCollectionTask(['ROLE-003'])).toBe(true)
    expect(canCreateCollectionTask(['ROLE-001', 'ROLE-003'])).toBe(true)
    expect(canCreateCollectionTask(['ROLE-001'])).toBe(false)
    expect(canCreateCollectionTask(['ROLE-002'])).toBe(false)
    expect(canCreateCollectionTask([])).toBe(false)
  })
})
