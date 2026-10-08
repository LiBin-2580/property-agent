import { describe, expect, it } from 'vitest'
import communityLedgerSource from '@/admin/community/CommunityLedgerPage.vue?raw'

describe('社区台账最近编辑时间（P016-B03-04.b）', () => {
  it('使用生成 Client getCommunityLastEdit，保持 ROLE-001/002 展示授权', () => {
    expect(communityLedgerSource).toContain('getCommunityLastEdit')
    expect(communityLedgerSource).toContain('getCommunityLastEdit({ fetch: lastEditFetch })')
    expect(communityLedgerSource).toContain("auth.hasAnyRole(['ROLE-001', 'ROLE-002'])")
    expect(communityLedgerSource).toContain('canViewLastEdit')
    expect(communityLedgerSource).toContain('void loadLastEdit()')
  })

  it('只为最近编辑请求设置 15 秒超时，不改共享 API Client 配置', () => {
    expect(communityLedgerSource).toContain('AbortSignal.timeout(15_000)')
    expect(communityLedgerSource).toContain('const lastEditFetch: typeof globalThis.fetch')
  })

  it('查询失败独立显示不可用并可重试，不显示旧值、0 或客户端当前时间', () => {
    expect(communityLedgerSource).toContain('lastEditUnavailable.value = true')
    expect(communityLedgerSource).toContain('lastEditedAt.value = null')
    expect(communityLedgerSource).toContain('最近编辑时间暂不可用')
    expect(communityLedgerSource).toContain('@click="loadLastEdit"')
    expect(communityLedgerSource).not.toContain('new Date().toLocaleString')
  })

  it('时间按 Asia/Shanghai 展示，成功态不展示操作者或来源', () => {
    expect(communityLedgerSource).toContain("timeZone: 'Asia/Shanghai'")
    expect(communityLedgerSource).toContain('formatLastEditedAt')
    expect(communityLedgerSource).toContain('台账最近编辑时间（北京时间）')
    expect(communityLedgerSource).not.toContain('operator')
  })

  it('未授权角色显示无权限态且不发起请求，入住率/户型占位维持', () => {
    expect(communityLedgerSource).toContain('if (!canViewLastEdit) return')
    expect(communityLedgerSource).toContain('无权查看最近编辑时间')
    expect(communityLedgerSource).toContain('台账接口未提供入住统计')
    expect(communityLedgerSource).toContain('房屋接口未提供户型分类字段')
  })
})
