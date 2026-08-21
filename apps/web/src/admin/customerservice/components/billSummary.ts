/**
 * 账单摘要纯函数模块（P004-M3-4 步骤 4）。
 *
 * <p>映射表与格式化函数，BillSummaryCard.vue 只做渲染接线；
 * 单元测试覆盖纯函数（与 auth-store.spec.ts 同模式，假设 3）。</p>
 */

/** 账单状态文本映射（契约 BillStatus）。 */
export const BILL_STATUS_TEXT: Record<string, string> = {
  DRAFT_PREVIEW: '草稿预览',
  CONFIRMED_UNPAID: '未缴',
  PARTIALLY_PAID: '部分缴纳',
  PAID: '已缴',
  CANCELLED: '已取消',
}

/** 账单状态标签类型映射。 */
export const BILL_STATUS_TAG: Record<string, 'info' | 'warning' | 'primary' | 'success'> = {
  DRAFT_PREVIEW: 'info',
  CONFIRMED_UNPAID: 'warning',
  PARTIALLY_PAID: 'primary',
  PAID: 'success',
  CANCELLED: 'info',
}

/** 费用类型文本映射（契约 FeeType）。 */
export const FEE_TYPE_TEXT: Record<string, string> = {
  PROPERTY_FEE: '物业费',
  PARKING_FEE: '停车费',
}

/**
 * 金额格式化（假设 1：契约已是字符串，恒原样返回）。
 * null/undefined → '—'。
 */
export function formatMoney(money?: string | null): string {
  if (money == null || money === '') {
    return '—'
  }
  return money
}

/**
 * 账期格式化：`2026-01 ~ 2026-01` 格式。
 * 缺少 end 时只显示 start。
 */
export function formatPeriod(periodStart?: string | null, periodEnd?: string | null): string {
  if (!periodStart && !periodEnd) {
    return '—'
  }
  if (!periodStart) {
    return periodEnd ?? '—'
  }
  if (!periodEnd) {
    return periodStart
  }
  return `${periodStart} ~ ${periodEnd}`
}

/**
 * 承诺/争议位统一占位（M3 恒 null，M7 接线）。
 */
export function placeholder(): string {
  return '—'
}
