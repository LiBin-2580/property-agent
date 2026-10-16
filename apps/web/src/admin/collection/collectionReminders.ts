import { ref } from 'vue'
import type {
  CollectionReminderQueryPage,
  QueryCollectionReminderRecordsData,
  ReminderStatus,
} from '@property-agent/api-client'

export interface ReminderFilters {
  status: ReminderStatus | ''
  createdFrom: string
  createdTo: string
  limit: number
}

export const REMINDER_STATUS_TEXT: Record<ReminderStatus, string> = {
  PENDING: '待发送', SENDING: '发送中', SENT: '记录为已发送', SKIPPED: '已跳过',
  FAILED: '发送失败', RETRY: '待重试', DRAFT_LETTER: '催缴函待审批',
}

export function reminderStatusText(status: string): string {
  return REMINDER_STATUS_TEXT[status as ReminderStatus] || status
}

export function validateReminderSkipReason(value: string): true | string {
  if ([...value].length > 500) return '原因不能超过 500 个字符'
  if (!value.trim()) return '请输入原因'
  return true
}

export function isSkippedReminderResponse(data: { id?: string; status?: string } | null | undefined, reminderId: string): boolean {
  return data?.id === reminderId && data.status === 'SKIPPED'
}

export async function refreshDetailIfCurrent(taskId: string, requestId: number,
  current: () => { visible: boolean; taskId: string | undefined; requestId: number },
  refreshList: () => Promise<void>, reopen: () => Promise<void>): Promise<void> {
  await refreshList()
  const state = current()
  if (state.visible && state.taskId === taskId && state.requestId === requestId) await reopen()
}

type Query = NonNullable<QueryCollectionReminderRecordsData['query']>
type Fetcher = (taskId: string, query: Query) => Promise<CollectionReminderQueryPage>

export function useCollectionReminders(fetcher: Fetcher) {
  const filters = ref<ReminderFilters>({ status: '', createdFrom: '', createdTo: '', limit: 20 })
  const page = ref(1)
  const data = ref<CollectionReminderQueryPage | null>(null)
  const state = ref<'idle' | 'loading' | 'success' | 'empty' | 'error'>('idle')
  const error = ref('')
  let sequence = 0
  let activeTaskId: string | null = null

  function resetResults() {
    data.value = null
    error.value = ''
    state.value = 'idle'
  }

  async function load(taskId = activeTaskId) {
    const request = ++sequence
    if (taskId !== activeTaskId) page.value = 1
    activeTaskId = taskId
    data.value = null
    error.value = ''
    if (!taskId) { state.value = 'idle'; return }
    if (filters.value.createdFrom && filters.value.createdTo
      && filters.value.createdTo < filters.value.createdFrom) {
      state.value = 'error'
      error.value = '结束日期不得早于开始日期'
      return
    }
    state.value = 'loading'
    const query: Query = { offset: (page.value - 1) * filters.value.limit, limit: filters.value.limit }
    if (filters.value.status) query.status = filters.value.status
    if (filters.value.createdFrom) query.createdFrom = filters.value.createdFrom
    if (filters.value.createdTo) query.createdTo = filters.value.createdTo
    try {
      const result = await fetcher(taskId, query)
      if (request !== sequence) return
      data.value = result
      state.value = result.items.length === 0 ? 'empty' : 'success'
    } catch {
      if (request !== sequence) return
      data.value = null
      state.value = 'error'
      error.value = '提醒记录暂不可用，请重试'
    }
  }

  function query() { page.value = 1; return load() }
  function reset() {
    filters.value = { status: '', createdFrom: '', createdTo: '', limit: 20 }
    page.value = 1
    return load()
  }
  function changePage(nextPage: number) { page.value = nextPage; return load() }
  function invalidate() {
    ++sequence
    activeTaskId = null
    resetResults()
  }

  return { filters, page, data, state, error, load, query, reset, changePage, invalidate }
}
