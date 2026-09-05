import { describe, expect, it } from 'vitest'
import { getAllowedScopes, canPauseScope } from './agentControlPermissions'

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
})
