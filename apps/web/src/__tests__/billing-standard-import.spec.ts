import { describe, expect, it } from 'vitest'
import {
  canConfirmImport,
  importAlertType,
  importStatusText,
  importSummaryText,
} from '@/admin/billing/chargeStandardImport'
import chargeStandardPageSource from '@/admin/billing/ChargeStandardPage.vue?raw'
import type { ChargeStandardImportBatchResponse } from '@property-agent/api-client'

/** 31 收费标准批量导入：展示态纯函数与页面安全约定（TEST-WEB-31）。 */

function batch(overrides: Partial<ChargeStandardImportBatchResponse>): ChargeStandardImportBatchResponse {
  return {
    id: 'b1b1b1b1-0000-0000-0000-000000000001',
    fileName: 'standards.csv',
    status: 'READY',
    totalRows: 2,
    validRows: 2,
    errorCount: 0,
    rows: [],
    errors: [],
    version: '0',
    createdAt: '2026-11-15T00:00:00Z',
    confirmedAt: null,
    ...overrides,
  }
}

describe('chargeStandardImport 展示态', () => {
  it('仅 READY 批次可确认', () => {
    expect(canConfirmImport(batch({ status: 'READY' }))).toBe(true)
    expect(canConfirmImport(batch({ status: 'INVALID' }))).toBe(false)
    expect(canConfirmImport(batch({ status: 'CONFIRMED' }))).toBe(false)
    expect(canConfirmImport(batch({ status: 'FAILED' }))).toBe(false)
  })

  it('状态文案与提示类型按批次状态区分', () => {
    expect(importAlertType(batch({ status: 'READY' }))).toBe('success')
    expect(importAlertType(batch({ status: 'INVALID' }))).toBe('warning')
    expect(importAlertType(batch({ status: 'CONFIRMED' }))).toBe('info')
    expect(importStatusText(batch({ status: 'INVALID' }))).toBe('校验未通过')
    expect(importSummaryText(batch({ status: 'INVALID', errorCount: 3 }))).toContain('3 行存在错误')
    expect(importSummaryText(batch({ status: 'CONFIRMED', validRows: 5 }))).toContain('5 个收费标准')
    expect(importSummaryText(batch({ status: 'FAILED' }))).toContain('重新上传')
  })
})

describe('ChargeStandardPage 导入安全约定（源码防回归）', () => {
  it('入口仅 ROLE-003 可见，复用 canEdit', () => {
    expect(chargeStandardPageSource).toMatch(/<el-button v-if="canEdit" type="primary" plain @click="openImport">/)
  })

  it('上传与确认共享 loading 守卫，防重复提交', () => {
    expect(chargeStandardPageSource).toContain('if (importing.value) return')
    expect(chargeStandardPageSource).toContain('if (importing.value || !importReport.value || !canConfirmImport(importReport.value)) return')
    expect(chargeStandardPageSource).toContain(':loading="importing"')
    expect(chargeStandardPageSource).toContain(':disabled="importing || !importReport || !canConfirmImport(importReport)"')
  })

  it('确认携带幂等键与 If-Match 版本', () => {
    expect(chargeStandardPageSource).toContain("'Idempotency-Key': globalThis.crypto.randomUUID()")
    expect(chargeStandardPageSource).toContain("'If-Match': importReport.value.version || '0'")
  })

  it('上传前必须选择文件，确认走 canConfirmImport 白名单', () => {
    expect(chargeStandardPageSource).toContain('if (!importFile.value)')
    expect(chargeStandardPageSource).toContain('!canConfirmImport(importReport.value)')
  })

  it('版本冲突后关闭弹窗并刷新列表', () => {
    expect(chargeStandardPageSource).toContain('if (isStateOrVersionConflict(err)) {\n      importDialog.value = false\n      await load()\n    }')
  })
})
