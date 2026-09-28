import { describe, expect, it } from 'vitest'
import billsPageSource from '@/admin/billing/BillsPage.vue?raw'

describe('billing write safety', () => {
  it('reuses one idempotency key per payment or adjustment form attempt', () => {
    expect(billsPageSource).toContain('paymentSubmissionKey.value')
    expect(billsPageSource).toContain('adjustmentSubmissionKey.value')
    expect(billsPageSource).toContain("'Idempotency-Key': paymentSubmissionKey.value")
    expect(billsPageSource).toContain("'Idempotency-Key': adjustmentSubmissionKey.value")
  })

  it('guards payment and adjustment mutations against duplicate clicks', () => {
    expect(billsPageSource).toMatch(/submitPayment\(\)[\s\S]*paymentSubmitting\.value/)
    expect(billsPageSource).toMatch(/submitAdjustment\(\)[\s\S]*adjustmentSubmitting\.value/)
    expect(billsPageSource).toContain(':loading="paymentSubmitting"')
    expect(billsPageSource).toContain(':loading="adjustmentSubmitting"')
  })

  it('validates payment time and adjustment fields before building requests', () => {
    expect(billsPageSource).toContain('!payment.paidAt')
    expect(billsPageSource).toContain('adjustmentValid')
    expect(billsPageSource).toContain(':disabled="!adjustmentValid || adjustmentSubmitting"')
  })

  it('refreshes the bill after a state or version conflict', () => {
    expect(billsPageSource).toContain('isStateOrVersionConflict(err)')
    expect(billsPageSource).toMatch(/refreshBill[\s\S]*await load\(\)[\s\S]*getBill/)
  })

  it('treats closing the cancellation prompt as a user action', () => {
    expect(billsPageSource).toContain('isUserCancellation(err)')
  })
})
