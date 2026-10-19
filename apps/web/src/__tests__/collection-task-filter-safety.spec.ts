import { describe, expect, it } from 'vitest'
import collectionPageSource from '@/admin/collection/CollectionTasksPage.vue?raw'

// 14.d 页面状态与竞态：任务/欠费两条独立请求各自抑制过期回填，
// 非法范围与失败不保留旧结果，重置回到第一页。逻辑函数由 collectionFilters.spec.ts 覆盖。
describe('collection task filter safety', () => {
  it('suppresses stale task and arrears responses via per-request sequence', () => {
    expect(collectionPageSource).toContain('let taskRequestId = 0')
    expect(collectionPageSource).toContain('let arrearsRequestId = 0')
    expect(collectionPageSource).toMatch(/loadTasks[\s\S]*const requestId = \+\+taskRequestId/)
    expect(collectionPageSource).toMatch(/loadArrears[\s\S]*const requestId = \+\+arrearsRequestId/)
    expect(collectionPageSource).toMatch(/if \(requestId === taskRequestId\) \{[\s\S]*tasks\.value = data\.items/)
    expect(collectionPageSource).toMatch(/if \(requestId === arrearsRequestId\) \{[\s\S]*arrears\.value = data\.items/)
  })

  it('clears results and reports an error on an invalid task date range', () => {
    expect(collectionPageSource).toMatch(
      /if \(!validTaskDateRange\(query\)\) \{[\s\S]*tasks\.value = \[\]; total\.value = 0; taskError\.value = true/,
    )
    expect(collectionPageSource).toContain("ElMessage.warning('结束日期不得早于开始日期')")
  })

  it('resets task filters to defaults and returns to the first page', () => {
    expect(collectionPageSource).toMatch(
      /function resetTaskFilters\(\) \{[\s\S]*query\.createdFrom = ''[\s\S]*query\.createdTo = ''[\s\S]*query\.keyword = ''[\s\S]*page\.value = 1[\s\S]*loadTasks\(\)/,
    )
  })

  it('wires pagination and the empty/error/retry states', () => {
    expect(collectionPageSource).toContain(':current-page="page"')
    expect(collectionPageSource).toContain('@current-change="changeTaskPage"')
    expect(collectionPageSource).toMatch(/function changeTaskPage\(nextPage: number\) \{\s*page\.value = nextPage\s*void loadTasks\(\)\s*\}/)
    expect(collectionPageSource).toContain('description="当前筛选没有催缴任务"')
    expect(collectionPageSource).toMatch(/el-alert v-if="taskError"[\s\S]*@click="loadTasks">重试/)
  })
})
