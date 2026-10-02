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
    expect(auditPageSource).toMatch(/<el-drawer[^>]*size="min\(860px, 96vw\)"/s)
  })
})

describe('AuditEventPage aggregate statistics', () => {
  it('loads global statistics through the generated Client independently of list filters', () => {
    expect(auditPageSource).toMatch(/getAuditEventStatistics/)
    expect(auditPageSource).toMatch(/async function loadStatistics\(\)/)
    expect(auditPageSource).toMatch(/onMounted\(\(\) => \{[\s\S]*?void load\(\)[\s\S]*?void loadStatistics\(\)/)
    expect(auditPageSource).toMatch(/getAuditEventStatistics\(\)/)
  })

  it('distinguishes loading and unavailable states without rendering stale zero values', () => {
    expect(auditPageSource).toMatch(/statisticsLoading/)
    expect(auditPageSource).toMatch(/statisticsUnavailable/)
    expect(auditPageSource).toMatch(/统计暂不可用，请重试/)
    expect(auditPageSource).toMatch(/statistics\.value = null/)
  })

  it('shows the current month marker and screening disclaimer without account identities or actions', () => {
    expect(auditPageSource).toMatch(/month\.currentMonth/)
    expect(auditPageSource).toMatch(/不代表账号已被入侵/)
    expect(auditPageSource).toMatch(/疑似异常登录账号/)
    expect(auditPageSource).not.toMatch(/冻结账号|通知账号|处置异常账号/)
  })
})
