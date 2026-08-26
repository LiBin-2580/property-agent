import { centsToMoney, moneyToCents } from '@/shared/money'

// ---------- 账单分配校验 ----------

/**
 * 计算单行分配错误。
 * 从 BillsPage.vue 提取的纯逻辑，不依赖 Vue 组件或 API。
 */
export function allocationError(
  row: { billId: string; amount: number },
  index: number,
  allocations: Array<{ billId: string; amount: number }>,
  payableBills: Array<{ id: string; unpaidAmount: string }>,
): string {
  if (!row.billId) return '请选择账单'
  if (allocations.some((item, i) => i !== index && item.billId === row.billId))
    return '同一账单不能重复分配'
  const allocated = moneyToCents(row.amount)
  const bill = payableBills.find((b) => b.id === row.billId)
  const unpaid = moneyToCents(bill?.unpaidAmount ?? null)
  if (allocated === null || allocated <= 0) return '分配金额必须大于 0'
  if (unpaid === null) return '账单余额不可用'
  return allocated > unpaid ? `最多可分配 ${centsToMoney(unpaid)}` : ''
}

/**
 * 分配总额（整数分），任一行为无效金额时返回 null。
 */
export function allocationTotalCents(
  allocations: Array<{ amount: number }>,
): number | null {
  let total = 0
  for (const row of allocations) {
    const cents = moneyToCents(row.amount)
    if (cents === null) return null
    total += cents
  }
  return Number.isSafeInteger(total) ? total : null
}

/**
 * 校验整组分配是否可以提交。
 */
export function allocationValid(
  paymentAmountCents: number | null,
  allocTotalCents: number | null,
  allocationCount: number,
  hasErrors: boolean,
): boolean {
  return (
    paymentAmountCents !== null &&
    paymentAmountCents > 0 &&
    allocTotalCents === paymentAmountCents &&
    allocationCount > 0 &&
    !hasErrors
  )
}

// ---------- 账单取消校验 ----------

/**
 * 判断是否允许取消账单详情。
 * ROLE-003 + CONFIRMED_UNPAID + 无任何缴费/调整记录。
 */
export function canCancelDetail(
  detail: { status: string; payments?: unknown[]; adjustments?: unknown[] } | null,
  canFinance: boolean,
): boolean {
  return (
    !!detail &&
    canFinance &&
    detail.status === 'CONFIRMED_UNPAID' &&
    (!detail.payments || detail.payments.length === 0) &&
    (!detail.adjustments || detail.adjustments.length === 0)
  )
}

// ---------- 账单列表查询参数构建 ----------

export interface BillListQuery {
  feeType?: string
  status?: string
  unitId?: string
  periodStart?: string
  periodEnd?: string
  offset: number
  limit: number
}

/**
 * 构建账单列表查询参数。
 * 空字符串转为 undefined，保证 API 不收到空查询参数。
 */
export function buildBillListQuery(params: {
  feeType: string
  status: string
  unitId: string
  periodStart: string
  periodEnd: string
  offset: number
  limit: number
}): BillListQuery {
  return {
    feeType: params.feeType || undefined,
    status: params.status || undefined,
    unitId: params.unitId || undefined,
    periodStart: params.periodStart || undefined,
    periodEnd: params.periodEnd || undefined,
    offset: params.offset,
    limit: params.limit,
  }
}

// ---------- 预览请求体构建 ----------

export interface PreviewBody {
  feeType: string
  periodStart: string
  periodEnd: string
  unitIds?: string[]
}

/**
 * 构建预览请求体。
 * unitIds 为空数组时省略（表示全部房屋），非空时传入。
 */
export function buildPreviewBody(params: {
  feeType: string
  periodStart: string
  periodEnd: string
  unitIds: string[]
}): PreviewBody {
  return {
    feeType: params.feeType,
    periodStart: params.periodStart,
    periodEnd: params.periodEnd,
    ...(params.unitIds.length ? { unitIds: params.unitIds } : {}),
  }
}

// ---------- 金额提交格式化 ----------

/**
 * 将数字金额转为两位小数字符串（提交 API 用）。
 * 使用整数分中间值保证精度。
 */
export function moneyForSubmission(value: number): string {
  const cents = moneyToCents(value)
  if (cents === null) throw new Error('Invalid money amount')
  return centsToMoney(cents)
}
