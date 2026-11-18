import { describe, expect, it } from 'vitest'
import adminHomeSource from '@/admin/AdminHome.vue?raw'

describe('P016-B02-C01 管理端“我的待办”接线', () => {
  it('只使用生成 Client 的 listMyWorkItems 并传递既有分页与状态参数', () => {
    expect(adminHomeSource).toMatch(/import \{[^}]*listMyWorkItems[^}]*\} from '@property-agent\/api-client'/)
    expect(adminHomeSource).toContain('await listMyWorkItems({')
    expect(adminHomeSource).toContain('offset: workItems.value.length')
    expect(adminHomeSource).toContain('limit: workItemPageSize')
    expect(adminHomeSource).toContain('status: workItemStatus.value || undefined')
  })

  it('保留“我的待办”文案并区分加载、空态、失败重试与加载更多', () => {
    expect(adminHomeSource).toContain('<h2>我的待办</h2>')
    expect(adminHomeSource).toContain('正在加载待办…')
    expect(adminHomeSource).toContain('当前没有需要处理的待办')
    expect(adminHomeSource).toContain("errorMessage(error, '待办加载失败')")
    expect(adminHomeSource).toContain('加载更多')
  })

  it('待办面板为只读接线：不引入任何写操作或写请求', () => {
    expect(adminHomeSource).not.toMatch(/create[A-Z]|assign[A-Z]|update[A-Z]|delete[A-Z]|approve[A-Z]|reject[A-Z]/)
    expect(adminHomeSource).not.toContain("method: 'POST'")
    expect(adminHomeSource).not.toContain("method: 'PUT'")
    expect(adminHomeSource).not.toContain("method: 'DELETE'")
  })
})

describe('P016-B07 看板摘要基线', () => {
  it('区分暂停查询失败与可见范围内的空结果', () => {
    expect(adminHomeSource).toContain('pausedAgents ?? null')
    expect(adminHomeSource).toMatch(/v-if="pausedAgents === null"[\s\S]*暂停信息暂不可用[\s\S]*v-else-if="!pausedAgents\.length"[\s\S]*当前可见范围暂无暂停记录/)
    expect(adminHomeSource).not.toContain('AI 服务状态正常')
  })

  it('按审批队列原有读取角色显示入口', () => {
    expect(adminHomeSource).toContain("auth.hasAnyRole(['ROLE-001', 'ROLE-002', 'ROLE-003'])")
    expect(adminHomeSource).toMatch(/<article v-if="canReadApprovals"[\s\S]*前往审批队列/)
  })
})
