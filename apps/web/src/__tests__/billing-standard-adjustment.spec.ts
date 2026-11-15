import { describe, expect, it } from 'vitest'
import chargeStandardPageSource from '@/admin/billing/ChargeStandardPage.vue?raw'

/** 16.d 收费标准调价申请：页面安全约定（TEST-WEB-16D）。 */

describe('ChargeStandardPage 调价安全约定（源码防回归）', () => {
  it('调价入口仅 ROLE-003（canEdit）可见', () => {
    expect(chargeStandardPageSource).toContain('v-if="canEdit&&row.status===\'ACTIVE\'"')
    expect(chargeStandardPageSource).toContain('@click="openAdjust(asStandard(row))"')
  })

  it('提交防重与输入校验', () => {
    expect(chargeStandardPageSource).toContain('if (adjusting.value || !adjustTarget.value) return')
    expect(chargeStandardPageSource).toContain("'新单价与当前单价相同'")
    expect(chargeStandardPageSource).toContain("'请填写新单价与生效日期'")
  })

  it('生效不回算历史账单的固定说明', () => {
    expect(chargeStandardPageSource).toContain('调整不回算历史账单')
    expect(chargeStandardPageSource).toContain('历史账单不回算；生效前账单金额保持不变')
  })

  it('申请记录与生效历史对全部催缴/账务角色开放（只读）', () => {
    expect(chargeStandardPageSource).toContain('openAdjustments')
    expect(chargeStandardPageSource).toContain('openHistory(asStandard(row))')
    expect(chargeStandardPageSource).not.toContain('v-if="canEdit" @click="openAdjustments"')
  })
})
