import { describe, expect, it } from 'vitest'
import collectionPageSource from '@/admin/collection/CollectionTasksPage.vue?raw'

/** 14.f 人工沟通摘要：页面展示约定（TEST-WEB-14F）。 */

describe('CollectionTasksPage 沟通概要卡（源码防回归）', () => {
  it('仅在有摘要时展示（无绑定业主不渲染）', () => {
    expect(collectionPageSource).toContain('v-if="detail.communicationSummary"')
    expect(collectionPageSource).toContain('人工沟通概要')
  })

  it('摘要级展示：不含正文入口，只含计数/时间/方向', () => {
    expect(collectionPageSource).toContain('通知会话消息')
    expect(collectionPageSource).toContain('notificationMessageCount')
    expect(collectionPageSource).toContain('DIRECTION_TEXT')
    expect(collectionPageSource).not.toContain('查看正文')
  })

  it('同期沟通明确标注非任务专属口径', () => {
    expect(collectionPageSource).toContain('按业主/房屋聚合的普通会话消息，非任务专属，不与欠费任务绑定')
  })

  it('零计数空态如实展示', () => {
    expect(collectionPageSource).toContain('暂无沟通记录')
  })
})
