import { describe, expect, it } from 'vitest'
import dialogSource from '@/admin/collection/CollectionTaskCreateDialog.vue?raw'
import collectionPageSource from '@/admin/collection/CollectionTasksPage.vue?raw'

describe('collection task create safety', () => {
  it('reuses a stable idempotency key per bill and disables duplicate submits', () => {
    expect(dialogSource).toContain('attempt = { billId, key: globalThis.crypto.randomUUID() }')
    expect(dialogSource).toContain("if (!attempt || attempt.billId !== billId)")
    expect(dialogSource).toContain("headers: { 'Idempotency-Key': attempt.key }")
    expect(dialogSource).toContain('if (submitting.value) return')
    expect(dialogSource).toContain(':disabled="submitting"')
    expect(dialogSource).toContain(':loading="submitting"')
  })

  it('surfaces conflicts to the page instead of reporting success', () => {
    expect(dialogSource).toContain('isStateOrVersionConflict(err)')
    expect(dialogSource).toContain("emit('conflict')")
    expect(dialogSource).toContain("emit('created', data.id)")
    expect(dialogSource).toContain("if (!data?.id) throw new Error('创建催缴任务响应为空')")
  })

  it('exposes the create entry only to finance and hides it when a task exists', () => {
    expect(collectionPageSource).toContain('canCreateCollectionTask(auth.user?.roles || []')
    expect(collectionPageSource).toContain('CollectionTaskCreateDialog')
    expect(collectionPageSource).toContain('@created="onTaskCreated"')
    expect(collectionPageSource).toContain('@conflict="onCreateConflict"')
  })

  it('offers a page-level entry with an in-dialog bill picker', () => {
    // 页面级入口始终可见（不再只藏在欠费清单行内）
    expect(collectionPageSource).toContain('新建催缴任务')
    expect(collectionPageSource).toContain('@click="openCreateTask()"')
    expect(collectionPageSource).toContain(':units="units"')
    // 弹窗无预选账单时从欠费清单挑选，并支持重新选择
    expect(dialogSource).toContain('listArrears')
    expect(dialogSource).toContain('重新选择账单')
    expect(dialogSource).toContain('selected.value = props.bill ?? null')
  })

  it('refreshes list and arrears after create or conflict', () => {
    expect(collectionPageSource).toContain('await Promise.all([loadTasks(), loadArrears()])')
    expect(collectionPageSource).toContain('该账单已存在有效催缴任务')
  })
})
