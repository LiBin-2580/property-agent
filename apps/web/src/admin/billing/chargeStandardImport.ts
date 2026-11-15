import type { ChargeStandardImportBatchResponse } from '@property-agent/api-client'

/**
 * 31 收费标准批量导入的展示态纯函数（FR-BILL-016）。
 *
 * <p>从页面抽出以便单元测试；页面仅负责请求与渲染。</p>
 */

export function canConfirmImport(batch: ChargeStandardImportBatchResponse): boolean {
  return batch.status === 'READY'
}

export function importAlertType(batch: ChargeStandardImportBatchResponse): 'success' | 'warning' | 'info' {
  if (batch.status === 'READY') return 'success'
  if (batch.status === 'INVALID') return 'warning'
  return 'info'
}

export function importSummaryText(batch: ChargeStandardImportBatchResponse): string {
  if (batch.status === 'READY') {
    return `校验通过，共 ${batch.validRows} 行可导入；确认后整批写入，任一行失败全批不落库。`
  }
  if (batch.status === 'INVALID') {
    return `校验未通过：${batch.errorCount} 行存在错误，修正后请重新上传。`
  }
  if (batch.status === 'CONFIRMED') {
    return `导入完成，已创建 ${batch.validRows} 个收费标准。`
  }
  return '批次写入失败，请重新上传。'
}

export function importStatusText(batch: ChargeStandardImportBatchResponse): string {
  const map: Record<string, string> = { READY: '校验通过', INVALID: '校验未通过', CONFIRMED: '已导入', FAILED: '写入失败' }
  return map[batch.status] ?? batch.status
}
