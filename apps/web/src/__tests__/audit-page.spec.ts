import { describe, expect, it } from 'vitest'
import { buildObjectRoute, OBJECT_ROUTE_MAP } from '@/shared/routes/objectRoutes'
import auditPageSource from '@/admin/audit/AuditEventPage.vue?raw'

describe('objectRoutes', () => {
  describe('buildObjectRoute', () => {
    it('work_order returns correct route with workOrderId param', () => {
      const result = buildObjectRoute('work_order', 'wo-123')
      expect(result).toEqual({ name: 'admin-workorder-detail', params: { workOrderId: 'wo-123' } })
    })

    it('conversation returns correct route with id param', () => {
      const result = buildObjectRoute('conversation', 'conv-456')
      expect(result).toEqual({ name: 'admin-conversation-detail', params: { id: 'conv-456' } })
    })

    it('agent_control returns route without params', () => {
      const result = buildObjectRoute('agent_control', 'ctrl-789')
      expect(result).toEqual({ name: 'admin-agent-controls' })
    })

    it('unknown type returns null', () => {
      expect(buildObjectRoute('unknown_type', 'x')).toBeNull()
    })
  })

  describe('OBJECT_ROUTE_MAP coverage', () => {
    it('maps all expected object types', () => {
      expect(OBJECT_ROUTE_MAP['conversation']).toBeDefined()
      expect(OBJECT_ROUTE_MAP['work_order']).toBeDefined()
      expect(OBJECT_ROUTE_MAP['agent_control']).toBeDefined()
      expect(OBJECT_ROUTE_MAP['failed_task']).toBeDefined()
      expect(OBJECT_ROUTE_MAP['work_item']).toBeDefined()
    })

    it('work_order uses workOrderId param key', () => {
      const route = OBJECT_ROUTE_MAP['work_order']
      if (route) expect(route.paramKey).toBe('workOrderId')
    })
  })
})

describe('AuditEventPage filter presentation', () => {
  it('keeps select values readable instead of collapsing to the clear icon', () => {
    expect(auditPageSource.match(/class="filter-select"/g)).toHaveLength(4)
    expect(auditPageSource).toMatch(/\.filter-select\s*\{[^}]*width:\s*180px/)
  })

  it('caps the detail drawer at the mobile viewport width', () => {
    expect(auditPageSource).toMatch(/<el-drawer[^>]*size="min\(560px, 100vw\)"/s)
  })
})
