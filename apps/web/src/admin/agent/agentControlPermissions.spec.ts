import { describe, expect, it } from 'vitest'
import { getAllowedScopes, canOperateFailedTaskDomain, canPauseScope } from './agentControlPermissions'

describe('agentControlPermissions', () => {
  describe('getAllowedScopes', () => {
    it('ROLE-001 gets all four scopes', () => {
      expect(getAllowedScopes(['ROLE-001'])).toEqual(
        expect.arrayContaining(['AGENT', 'OWNER', 'CONVERSATION', 'COLLECTION']),
      )
    })

    it('ROLE-002 gets CONVERSATION only', () => {
      expect(getAllowedScopes(['ROLE-002'])).toEqual(['CONVERSATION'])
    })

    it('ROLE-003 gets COLLECTION only', () => {
      expect(getAllowedScopes(['ROLE-003'])).toEqual(['COLLECTION'])
    })

    it('ROLE-002 + ROLE-003 union', () => {
      const scopes = getAllowedScopes(['ROLE-002', 'ROLE-003'])
      expect(scopes).toEqual(expect.arrayContaining(['CONVERSATION', 'COLLECTION']))
      expect(scopes).toHaveLength(2)
    })

    it('empty roles returns empty', () => {
      expect(getAllowedScopes([])).toEqual([])
    })

    it('unknown role returns empty', () => {
      expect(getAllowedScopes(['ROLE-999'])).toEqual([])
    })
  })

  describe('canPauseScope', () => {
    it('ROLE-001 can pause all', () => {
      for (const scope of ['AGENT', 'OWNER', 'CONVERSATION', 'COLLECTION']) {
        expect(canPauseScope(['ROLE-001'], scope)).toBe(true)
      }
    })

    it('ROLE-002 cannot pause AGENT', () => {
      expect(canPauseScope(['ROLE-002'], 'AGENT')).toBe(false)
    })

    it('ROLE-003 cannot pause CONVERSATION', () => {
      expect(canPauseScope(['ROLE-003'], 'CONVERSATION')).toBe(false)
    })
  })

  describe('canOperateFailedTaskDomain', () => {
    it('ROLE-001 can operate every visible business domain', () => {
      expect(canOperateFailedTaskDomain(['ROLE-001'], 'WORK_ORDER')).toBe(true)
      expect(canOperateFailedTaskDomain(['ROLE-001'], 'COLLECTION')).toBe(true)
    })

    it('ROLE-002 is limited to CUSTOMER_SERVICE', () => {
      expect(canOperateFailedTaskDomain(['ROLE-002'], 'CUSTOMER_SERVICE')).toBe(true)
      expect(canOperateFailedTaskDomain(['ROLE-002'], 'COLLECTION')).toBe(false)
    })

    it('ROLE-003 is limited to BILLING and COLLECTION', () => {
      expect(canOperateFailedTaskDomain(['ROLE-003'], 'BILLING')).toBe(true)
      expect(canOperateFailedTaskDomain(['ROLE-003'], 'COLLECTION')).toBe(true)
      expect(canOperateFailedTaskDomain(['ROLE-003'], 'CUSTOMER_SERVICE')).toBe(false)
    })

    it('ROLE-004 and unknown roles have no failed-task actions', () => {
      expect(canOperateFailedTaskDomain(['ROLE-004'], 'WORK_ORDER')).toBe(false)
      expect(canOperateFailedTaskDomain([], 'COLLECTION')).toBe(false)
    })
  })
})
