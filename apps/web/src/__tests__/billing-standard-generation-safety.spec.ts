import { describe, expect, it } from 'vitest'
import chargeStandardSource from '@/admin/billing/ChargeStandardPage.vue?raw'
import billGenerationSource from '@/admin/billing/BillGenerationPage.vue?raw'

describe('charge standard write safety', () => {
  it('guards save and disable actions against duplicate submissions', () => {
    expect(chargeStandardSource).toMatch(/save\(\)[\s\S]*if \(saving\.value\) return/)
    expect(chargeStandardSource).toContain('disablePendingId.value')
    expect(chargeStandardSource).toContain(':loading="disablePendingId === row.id"')
  })

  it('reloads and closes stale edit state after a version conflict', () => {
    expect(chargeStandardSource).toContain('isStateOrVersionConflict(err)')
    expect(chargeStandardSource).toMatch(/isStateOrVersionConflict\(err\)[\s\S]*dialog\.value = false[\s\S]*await load\(\)/)
  })

  it('validates the effective date range before saving', () => {
    expect(chargeStandardSource).toContain('form.unitPrice <= 0')
    expect(chargeStandardSource).toContain('form.effectiveTo < form.effectiveFrom')
  })
})

describe('bill generation write safety', () => {
  it('invalidates a preview when its source form changes', () => {
    expect(billGenerationSource).toContain('watch(form')
    expect(billGenerationSource).toMatch(/watch\(form[\s\S]*preview\.value = null/)
  })

  it('reuses one idempotency key for retries of the same preview', () => {
    expect(billGenerationSource).toContain('generationSubmissionKey.value')
    expect(billGenerationSource).toContain("'Idempotency-Key': generationSubmissionKey.value")
    expect(billGenerationSource).toMatch(/confirmGenerate\(\)[\s\S]*if \(generating\.value\) return/)
  })

  it('rejects reversed periods and discards conflicted or expired previews', () => {
    expect(billGenerationSource).toContain('form.periodStart > form.periodEnd')
    expect(billGenerationSource).toContain("hasProblemCode(err, ['BILL_GENERATION_CONFLICT', 'PREVIEW_EXPIRED'])")
    expect(billGenerationSource).toMatch(/hasProblemCode[\s\S]*preview\.value = null/)
  })
})
