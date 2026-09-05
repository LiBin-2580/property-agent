/**
 * 业主首页摘要结果提取。
 *
 * Promise.allSettled 结果处理：部分失败不影响其他数据。
 */

export function sumFulfilled(results: PromiseSettledResult<{ data?: { total?: number } }>[]): number {
  return results
    .filter((r): r is PromiseFulfilledResult<{ data?: { total?: number } }> => r.status === 'fulfilled')
    .reduce((sum, r) => sum + (r.value.data?.total ?? 0), 0)
}

export function anyRejected(results: PromiseSettledResult<unknown>[]): boolean {
  return results.some((r) => r.status === 'rejected')
}
