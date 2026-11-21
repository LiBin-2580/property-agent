import { nextTick } from 'vue'
import type { Router } from 'vue-router'
import { getBill, getStaffFinanceChatContext, resolveStaffFinanceBill } from '@property-agent/api-client'
import { requireApiData } from '@/shared/api/errors'
import { assistantRequest } from './assistantRequests'

export type FinanceBillAccess = { scope: string; session: string }
export type FinanceBillSelection = FinanceBillAccess & { turnId: string; billChoiceRef: string }

// An empty handoff still identifies a cancelled chat navigation; it carries no private fields.
type Handoff = { selection?: FinanceBillSelection }
let pending: Handoff | undefined

export async function goToSelectedBill(router: Router, selection: FinanceBillSelection) {
  const handoff: Handoff = { selection }
  pending = handoff
  const cancel = () => { delete handoff.selection }
  const visibility = () => { if (document.visibilityState === 'hidden') cancel() }
  window.addEventListener('blur', cancel)
  window.addEventListener('pagehide', cancel)
  document.addEventListener('visibilitychange', visibility)
  try {
    const failed = await router.push({ name: 'admin-billing-bills' })
    if (failed) throw new Error('打开账单页失败。')
    await nextTick()
  } finally {
    if (pending === handoff) pending = undefined
    window.removeEventListener('blur', cancel)
    window.removeEventListener('pagehide', cancel)
    document.removeEventListener('visibilitychange', visibility)
  }
}

export function takeBillSelection() {
  const handoff = pending
  pending = undefined
  return handoff
}

export function financeReadOptions(access: FinanceBillAccess, signal: AbortSignal) {
  return { ...assistantRequest(signal), headers: {
    'X-Expected-Overview-Scope': access.scope,
    'X-Expected-Staff-Session': access.session,
  } }
}

export async function hasCurrentFinanceSession(access: FinanceBillAccess, signal: AbortSignal) {
  const ctx = requireApiData(await getStaffFinanceChatContext({
    ...assistantRequest(signal), headers: { 'X-Expected-Overview-Scope': access.scope },
  }), '暂时无法核对当前账号。')
  return !signal.aborted && ctx.enabled && ctx.canQuery && ctx.sessionContext === access.session
}

export async function resolveBill(selection: FinanceBillSelection, signal: AbortSignal) {
  return requireApiData(await resolveStaffFinanceBill({
    ...financeReadOptions(selection, signal), path: { turnId: selection.turnId },
    body: { billChoiceRef: selection.billChoiceRef },
  }), '请返回工作对话重新选择账单。')
}

export async function readSelectedBill(selection: FinanceBillSelection, signal: AbortSignal) {
  const first = await resolveBill(selection, signal)
  signal.throwIfAborted()
  const bill = requireApiData(await getBill({
    ...assistantRequest(signal), path: { billId: first.billId },
  }), '无法读取选中的账单。')
  signal.throwIfAborted()
  const final = await resolveBill(selection, signal)
  signal.throwIfAborted()
  if (first.billId !== final.billId || first.version !== final.version ||
      bill.id !== final.billId || bill.version !== final.version) {
    throw new Error('账单已变更，请返回工作对话重新选择。')
  }
  return bill
}
