import { describe, expect, it } from 'vitest'
import type { CollectionReminderQueryPage } from '@property-agent/api-client'
import { isSkippedReminderResponse, refreshDetailIfCurrent, reminderStatusText, useCollectionReminders, validateReminderSkipReason } from './collectionReminders'

const page = (items: CollectionReminderQueryPage['items'] = []): CollectionReminderQueryPage => ({
  offset: 0, limit: 20, total: items.length, items,
  sentCount: 1, failedCount: 2, retryCount: 3,
})

describe('催缴提醒查询模型', () => {
  it('校验跳过原因按 Unicode 码点计数并核实成功响应状态', () => {
    expect(validateReminderSkipReason('😀'.repeat(500))).toBe(true)
    expect(validateReminderSkipReason('😀'.repeat(501))).toBe('原因不能超过 500 个字符')
    expect(validateReminderSkipReason('\uFEFF\u00A0')).toBe('请输入原因')
    expect(validateReminderSkipReason('\u001C')).toBe(true)
    expect(isSkippedReminderResponse({ id: 'r1', status: 'SKIPPED' }, 'r1')).toBe(true)
    expect(isSkippedReminderResponse({ id: 'r1', status: 'PENDING' }, 'r1')).toBe(false)
    expect(isSkippedReminderResponse(null, 'r1')).toBe(false)
  })

  it('列表刷新期间关闭或切换详情时不重开旧任务（含相同 ID 的新请求）', async () => {
    let finishRefresh: () => void = () => { throw new Error('未初始化') }
    let state = { visible: true, taskId: 'task-a', requestId: 7 }
    let reopened = 0
    const refresh = refreshDetailIfCurrent('task-a', 7, () => state,
      () => new Promise<void>(resolve => { finishRefresh = resolve }), async () => { reopened++ })
    state = { visible: true, taskId: 'task-a', requestId: 9 }
    finishRefresh()
    await refresh
    expect(reopened).toBe(0)
  })
  it('页面使用的查询模型发送筛选参数并执行查询、重置和分页', async () => {
    const calls: Array<{ taskId: string; query: object }> = []
    const model = useCollectionReminders(async (taskId, query) => {
      calls.push({ taskId, query })
      return page([{ id: 'r1', sequence: 7, scheduledDay: 7, stage: 7, status: 'SENT', deliveryStatus: 'UNAVAILABLE' }])
    })
    model.filters.value.status = 'SENT'
    model.filters.value.createdFrom = '2026-05-01'
    model.filters.value.createdTo = '2026-05-02'
    await model.load('task-a')
    expect(calls[0]).toEqual({ taskId: 'task-a', query: { offset: 0, limit: 20, status: 'SENT', createdFrom: '2026-05-01', createdTo: '2026-05-02' } })
    expect(model.data.value?.items[0]?.scheduledDay).toBe(7)
    expect(model.state.value).toBe('success')
    expect(reminderStatusText('SENT')).toBe('记录为已发送')
    expect(reminderStatusText('SENDING')).toBe('发送中')
    expect(reminderStatusText('RETRY')).toBe('待重试')

    await model.changePage(2)
    expect(calls[1]?.query).toMatchObject({ offset: 20, limit: 20, status: 'SENT' })
    await model.reset()
    expect(model.page.value).toBe(1)
    expect(model.filters.value).toEqual({ status: '', createdFrom: '', createdTo: '', limit: 20 })
    expect(calls[2]?.query).toEqual({ offset: 0, limit: 20 })
  })

  it('失败清除旧数据并可重试恢复，非法日期范围不会伪造零计数', async () => {
    let fail = false
    let requests = 0
    const model = useCollectionReminders(async () => {
      requests++
      if (fail) throw new Error('network')
      return page([{ id: 'r1', sequence: 1, scheduledDay: 1, stage: 1, status: 'SENT', deliveryStatus: 'UNAVAILABLE' }])
    })
    await model.load('task-a')
    fail = true
    await model.load('task-a')
    expect(model.state.value).toBe('error')
    expect(model.data.value).toBeNull()
    expect(model.error.value).toContain('请重试')
    fail = false
    await model.load('task-a')
    expect(model.state.value).toBe('success')
    expect(requests).toBe(3)
    model.filters.value.createdFrom = '2026-05-03'
    model.filters.value.createdTo = '2026-05-02'
    await model.query()
    expect(model.state.value).toBe('error')
    expect(model.data.value).toBeNull()
    expect(requests).toBe(3)
  })

  it('任务切换和关闭后，较晚返回的旧响应不能覆盖当前状态', async () => {
    let resolveFirst: (value: CollectionReminderQueryPage) => void = () => { throw new Error('未初始化') }
    let resolveOnClose: (value: CollectionReminderQueryPage) => void = () => { throw new Error('未初始化') }
    let count = 0
    const model = useCollectionReminders(async (taskId) => {
      if (++count === 1) return await new Promise(resolve => { resolveFirst = resolve })
      if (taskId === 'task-close') return await new Promise(resolve => { resolveOnClose = resolve })
      return page([{ id: taskId, sequence: 1, scheduledDay: 1, stage: 1, status: 'SENT', deliveryStatus: 'UNAVAILABLE' }])
    })
    const oldTask = model.load('task-a')
    await model.load('task-b')
    expect(model.data.value?.items[0]?.id).toBe('task-b')
    await model.changePage(2)
    await model.load('task-c')
    expect(model.page.value).toBe(1)
    expect(model.data.value?.offset).toBe(0)
    await model.changePage(2)
    model.invalidate()
    await model.load('task-d')
    expect(model.page.value).toBe(1)
    expect(model.data.value?.offset).toBe(0)
    resolveFirst(page([{ id: 'task-a', sequence: 1, scheduledDay: 1, stage: 1, status: 'SENT', deliveryStatus: 'UNAVAILABLE' }]))
    await oldTask
    expect(model.data.value?.items[0]?.id).toBe('task-d')

    const pending = model.load('task-close')
    model.invalidate()
    resolveOnClose(page([{ id: 'late', sequence: 1, scheduledDay: 1, stage: 1, status: 'SENT', deliveryStatus: 'UNAVAILABLE' }]))
    await pending
    expect(model.state.value).toBe('idle')
    expect(model.data.value).toBeNull()
  })

  it('空结果使用 empty 状态', async () => {
    const model = useCollectionReminders(async () => page())
    await model.load('task-empty')
    expect(model.state.value).toBe('empty')
    expect(model.data.value?.total).toBe(0)
  })
})
