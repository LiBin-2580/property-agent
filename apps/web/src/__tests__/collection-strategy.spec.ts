import { describe, expect, it } from 'vitest'
import { canEditCollectionStrategy } from '@/admin/collection/collectionPermissions'
import collectionPageSource from '@/admin/collection/CollectionTasksPage.vue?raw'

/** 15.c/29 催缴策略：权限门禁与页面安全约定（TEST-WEB-29）。 */

describe('canEditCollectionStrategy', () => {
  it('仅 ROLE-003 可编辑策略', () => {
    expect(canEditCollectionStrategy(['ROLE-003'])).toBe(true)
    expect(canEditCollectionStrategy(['ROLE-001'])).toBe(false)
    expect(canEditCollectionStrategy(['ROLE-002'])).toBe(false)
    expect(canEditCollectionStrategy([])).toBe(false)
  })
})

describe('CollectionTasksPage 策略面板安全约定（源码防回归）', () => {
  it('保存携带 If-Match 乐观锁版本', () => {
    expect(collectionPageSource).toContain("'If-Match': strategy.value.version || '0'")
  })

  it('保存共用 loading 守卫，版本冲突后重载配置', () => {
    expect(collectionPageSource).toContain('if (strategySaving.value || !strategy.value) return')
    expect(collectionPageSource).toContain('if (isStateOrVersionConflict(err)) await openStrategyDialog()')
  })

  it('编辑开关仅 ROLE-003 可操作，查看对所有催缴角色开放', () => {
    expect(collectionPageSource).toContain('v-if="canEditStrategy"')
    expect(collectionPageSource).toContain(':disabled="!canEditStrategy || strategySaving || strategyLoading"')
  })

  it('全量四节点提交，渠道固定 OWNER_WEB', () => {
    for (const stage of ['1', '7', '15', '30']) {
      expect(collectionPageSource).toContain(`'${stage}': { enabled: strategyForm['${stage}'], channel: 'OWNER_WEB' }`)
    }
  })
})
