<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  cancelBill, createPaymentAdjustment, getBill, listBills, listUnits, registerPayment,
  type BillDetailResponse, type BillResponse,
  type BillStatus, type FeeType, type PaymentSummary, type UnitResponse,
} from '@property-agent/api-client'
import { useAuthStore } from '@/stores/auth'
import { staffSessionScope } from '@/shared/api/sessionScope'
import { readSelectedBill, resolveBill, takeBillSelection, type FinanceBillSelection } from '@/admin/agent/financeBillNavigation'
import { errorMessage, isStateOrVersionConflict, isUserCancellation, problemStatus } from '@/shared/api/errors'
import { centsToMoney, moneyToCents } from '@/shared/money'
import PrototypeStatGrid from '@/admin/components/PrototypeStatGrid.vue'
import BillTrendPanel from './BillTrendPanel.vue'
import {
  allocationError as calcAllocationError,
  allocationTotalCents as calcAllocationTotalCents,
  allocationValid as calcAllocationValid,
  canCancelDetail as calcCanCancelDetail,
  buildBillListQuery,
  moneyForSubmission,
} from './billingLogic'

const auth = useAuthStore()
const canFinance = computed(() => auth.hasAnyRole(['ROLE-003']))
const staffScope = computed(() => auth.user ? staffSessionScope(auth.user) : '')
const loading = ref(false)
const billingAccessError = ref('')
let listRead = 0
let billingAccessVersion = 0
const items = ref<BillResponse[]>([])
const payableBills = ref<BillResponse[]>([])
const units = ref<UnitResponse[]>([])
const total = ref(0)
const page = ref(1)
const query = reactive({ feeType: '', status: '', unitId: '', periodStart: '', periodEnd: '', limit: 20 })
const detailVisible = ref(false)
const detail = ref<BillDetailResponse | null>(null)
let handoff = takeBillSelection()
const chatOrigin = Boolean(handoff)
const fromChat = ref(false)
const selectionError = ref('')
let chatSelection: FinanceBillSelection | undefined
let chatRequest: InstanceType<typeof window.AbortController> | undefined
let selectionTimer: number | undefined
let detailRead = 0
const billDetailTab = ref('overview')
const paymentVisible = ref(false)
const payment = reactive({ amount: 0, paidAt: '', method: 'BANK_TRANSFER', reference: '', note: '', allocations: [] as Array<{billId:string;amount:number}> })
const paymentSubmitting = ref(false)
const paymentSubmissionKey = ref('')
const paymentSubmissionFingerprint = ref('')
const adjustmentVisible = ref(false)
const adjustment = reactive({ paymentId: '', type: 'REVERSAL', amount: 0, reason: '' })
const adjustmentSubmitting = ref(false)
const adjustmentSubmissionKey = ref('')
const adjustmentSubmissionFingerprint = ref('')
const cancelSubmitting = ref(false)
const summaryStats = computed(() => {
  const sum = (field: 'amount' | 'paidAmount' | 'unpaidAmount') => items.value.reduce((value, item) => value + (Number(item[field]) || 0), 0)
  return [
    { label: '账单记录', value: loading.value ? '—' : total.value, note: '当前筛选结果', tone: 'brand' as const, icon: 'document' as const },
    { label: '本页应收', value: loading.value ? '—' : `¥${sum('amount').toFixed(2)}`, note: '当前页合计', tone: 'brand' as const, icon: 'chart' as const },
    { label: '本页已收', value: loading.value ? '—' : `¥${sum('paidAmount').toFixed(2)}`, note: '当前页合计', tone: 'success' as const, icon: 'document' as const },
    { label: '本页未收', value: loading.value ? '—' : `¥${sum('unpaidAmount').toFixed(2)}`, note: '当前页合计', tone: 'warning' as const, icon: 'clock' as const },
  ]
})

const STATUS_TEXT: Record<string,string> = { CONFIRMED_UNPAID:'未缴', PARTIALLY_PAID:'部分缴费', PAID:'已缴清', CANCELLED:'已取消', DRAFT_PREVIEW:'预览' }
const FEE_TYPE_TEXT: Record<string, string> = { PROPERTY_FEE: '物业费', PARKING_FEE: '停车费' }
const PAYMENT_METHOD_TEXT: Record<string, string> = { CASH: '现金', BANK_TRANSFER: '银行转账', WECHAT: '微信', ALIPAY: '支付宝', OTHER: '其他' }
const ADJUSTMENT_TYPE_TEXT: Record<string, string> = { REVERSAL: '冲销', CORRECTION: '更正' }
const STATUS_TAG: Record<string,'warning'|'primary'|'success'|'info'> = { CONFIRMED_UNPAID:'warning', PARTIALLY_PAID:'primary', PAID:'success', CANCELLED:'info', DRAFT_PREVIEW:'info' }
const allocationTotalCents = computed(() => calcAllocationTotalCents(payment.allocations))
const paymentAmountCents = computed(() => moneyToCents(payment.amount))
const allocationTotalText = computed(() => centsToMoney(allocationTotalCents.value ?? 0))
const paymentAmountText = computed(() => centsToMoney(paymentAmountCents.value ?? 0))
const hasAllocationErrors = computed(() => payment.allocations.some((row, index) => !!allocationError(row, index)))
const allocationValid = computed(() => calcAllocationValid(
  paymentAmountCents.value, allocationTotalCents.value, payment.allocations.length, hasAllocationErrors.value))
const adjustmentValid = computed(() => {
  const amount = moneyToCents(adjustment.amount)
  return amount !== null && amount > 0 && adjustment.reason.trim().length > 0
})

async function loadUnits() {
  const loaded: UnitResponse[] = []
  for (let offset = 0; ; offset += 100) {
    const { data } = await listUnits({ query: { offset, limit: 100 } })
    if (!data) break
    loaded.push(...data.items)
    if (loaded.length >= data.total || data.items.length === 0) break
  }
  units.value = loaded
}

async function loadPayableBills() {
  const loaded: BillResponse[] = []
  for (const status of ['CONFIRMED_UNPAID', 'PARTIALLY_PAID'] as const) {
    for (let offset = 0; ; offset += 100) {
      const { data } = await listBills({ query: { status, offset, limit: 100 } })
      if (!data) break
      loaded.push(...data.items)
      if (offset + data.items.length >= data.total || data.items.length === 0) break
    }
  }
  return loaded
}

function allocationError(row:{billId:string;amount:number},index:number){
  return calcAllocationError(row, index, payment.allocations, payableBills.value)
}
function paymentAllocationForBill(paymentRecord: PaymentSummary) {
  const billId = detail.value?.id
  if (!billId) return '—'
  const amounts = paymentRecord.allocations.filter((allocation) => allocation.billId === billId).map((allocation) => `¥ ${allocation.amount}`)
  return amounts.join('、') || '—'
}

function clearBillingReads() {
  billingAccessVersion++
  listRead++
  detailRead++
  loading.value = false
  items.value = []
  total.value = 0
  payableBills.value = []
  detail.value = null
  detailVisible.value = false
  paymentVisible.value = false
  adjustmentVisible.value = false
}

function handleReadDenied(err: unknown, accessVersion = billingAccessVersion): boolean {
  if (accessVersion !== billingAccessVersion) return true
  if (problemStatus(err) !== 403) return false
  clearBillingReads()
  billingAccessError.value = errorMessage(err, '当前账号无权查看账单')
  return true
}

async function load() {
  const generation = ++listRead
  const accessVersion = billingAccessVersion
  loading.value = true
  try {
    const q = buildBillListQuery({ ...query, offset: (page.value - 1) * query.limit })
    const { data } = await listBills({ query: q as { feeType?: FeeType; status?: BillStatus; unitId?: string; periodStart?: string; periodEnd?: string; offset: number; limit: number } })
    if (generation !== listRead || !data) return
    items.value = data.items
    total.value = data.total
    billingAccessError.value = ''
  } catch (err) {
    if (!handleReadDenied(err, accessVersion) && generation === listRead) ElMessage.error(errorMessage(err, '加载账单失败'))
  } finally {
    if (generation === listRead) loading.value = false
  }
}
function resetFilters() {
  Object.assign(query, { feeType: '', status: '', unitId: '', periodStart: '', periodEnd: '' })
  page.value = 1
  load()
}
async function openDetail(row: BillResponse) {
  clearChatSelection()
  selectionError.value = ''
  const generation = ++detailRead
  const accessVersion = billingAccessVersion
  try {
    const { data } = await getBill({ path: { billId: row.id } })
    if (generation !== detailRead) return
    detail.value = data || null
    billDetailTab.value = 'overview'
    detailVisible.value = true
  } catch (err) {
    if (!handleReadDenied(err, accessVersion) && generation === detailRead) ElMessage.error(errorMessage(err, '加载账单详情失败'))
  }
}
async function refreshBill(billId?: string) {
  if (fromChat.value) return
  const generation = ++detailRead
  const accessVersion = billingAccessVersion
  await load()
  if (!billId || generation !== detailRead) return
  try {
    const { data } = await getBill({ path: { billId } })
    if (generation !== detailRead) return
    detail.value = data || null
    detailVisible.value = Boolean(data)
  } catch (err) {
    if (handleReadDenied(err, accessVersion) || generation !== detailRead) return
    detail.value = null
    detailVisible.value = false
  }
}
async function openPayment(row?: BillResponse) {
  if (fromChat.value && (!row || row === detail.value)) return
  clearChatSelection()
  const target = row || detail.value
  if (!target) return
  const generation = detailRead
  const accessVersion = billingAccessVersion
  try {
    const loaded = await loadPayableBills()
    if (generation !== detailRead) return
    payableBills.value = loaded
    Object.assign(payment, { amount: Number(target.unpaidAmount), paidAt: new Date().toISOString().slice(0, 16), method: 'BANK_TRANSFER', reference: '', note: '', allocations: [{ billId: target.id, amount: Number(target.unpaidAmount) }] })
    paymentSubmissionKey.value = ''
    paymentSubmissionFingerprint.value = ''
    paymentVisible.value = true
  } catch (err) {
    if (!handleReadDenied(err, accessVersion) && generation === detailRead) ElMessage.error(errorMessage(err, '加载可缴账单失败'))
  }
}
function addAllocation(){payment.allocations.push({billId:'',amount:0})}
function removeAllocation(index:number){payment.allocations.splice(index,1)}
// moneyForSubmission imported from billingLogic
async function submitPayment() {
  if (paymentSubmitting.value) return
  if (!allocationValid.value || paymentAmountCents.value === null || !payment.paidAt) {
    ElMessage.warning('请填写收款时间，并确认分配总额等于收款金额且不超过各账单未缴余额')
    return
  }
  const body = {
    amount: centsToMoney(paymentAmountCents.value),
    paidAt: new Date(payment.paidAt).toISOString(),
    method: payment.method as 'CASH' | 'BANK_TRANSFER' | 'WECHAT' | 'ALIPAY' | 'OTHER',
    reference: payment.reference || undefined,
    note: payment.note || undefined,
    allocations: payment.allocations.map((row) => ({ billId: row.billId, amount: moneyForSubmission(row.amount) })),
  }
  const fingerprint = JSON.stringify(body)
  if (!paymentSubmissionKey.value || paymentSubmissionFingerprint.value !== fingerprint) {
    paymentSubmissionKey.value = globalThis.crypto.randomUUID()
    paymentSubmissionFingerprint.value = fingerprint
  }
  paymentSubmitting.value = true
  try {
    await registerPayment({ headers: { 'Idempotency-Key': paymentSubmissionKey.value }, body })
    ElMessage.success('缴费登记成功')
    paymentVisible.value = false
    paymentSubmissionKey.value = ''
    paymentSubmissionFingerprint.value = ''
    await refreshBill(detail.value?.id)
  } catch (err) {
    ElMessage.error(errorMessage(err, '缴费登记失败'))
    if (isStateOrVersionConflict(err)) await refreshBill(detail.value?.id)
  } finally {
    paymentSubmitting.value = false
  }
}
function openAdjustment(paymentId:string) {
  if (fromChat.value) return
  Object.assign(adjustment, { paymentId, type: 'REVERSAL', amount: 0, reason: '' })
  adjustmentSubmissionKey.value = ''
  adjustmentSubmissionFingerprint.value = ''
  adjustmentVisible.value = true
}
async function submitAdjustment() {
  if (adjustmentSubmitting.value) return
  if (!adjustmentValid.value) {
    ElMessage.warning('请输入大于 0 的更正金额和原因')
    return
  }
  const body = { type: adjustment.type as 'REVERSAL' | 'CORRECTION', amount: moneyForSubmission(adjustment.amount), reason: adjustment.reason }
  const fingerprint = JSON.stringify(body)
  if (!adjustmentSubmissionKey.value || adjustmentSubmissionFingerprint.value !== fingerprint) {
    adjustmentSubmissionKey.value = globalThis.crypto.randomUUID()
    adjustmentSubmissionFingerprint.value = fingerprint
  }
  adjustmentSubmitting.value = true
  try {
    await createPaymentAdjustment({ path: { paymentId: adjustment.paymentId }, headers: { 'Idempotency-Key': adjustmentSubmissionKey.value }, body })
    ElMessage.success('更正轨迹已记录')
    adjustmentVisible.value = false
    adjustmentSubmissionKey.value = ''
    adjustmentSubmissionFingerprint.value = ''
    await refreshBill(detail.value?.id)
  } catch (err) {
    ElMessage.error(errorMessage(err, '更正失败'))
    if (isStateOrVersionConflict(err)) await refreshBill(detail.value?.id)
  } finally {
    adjustmentSubmitting.value = false
  }
}
const canCancelDetail=computed(()=>!fromChat.value && calcCanCancelDetail(detail.value, canFinance.value))
async function doCancel(row:BillResponse) {
  if (fromChat.value || cancelSubmitting.value) return
  cancelSubmitting.value = true
  try {
    const { value } = await ElMessageBox.prompt('请输入取消原因', '取消账单', { inputValidator: (input) => !!input.trim() || '请输入原因' })
    await cancelBill({ path: { billId: row.id }, headers: { 'Idempotency-Key': globalThis.crypto.randomUUID(), 'If-Match': row.version || '0' }, body: { reason: value } })
    ElMessage.success('账单已取消')
    detailVisible.value = false
    await load()
  } catch (err) {
    if (isUserCancellation(err)) return
    ElMessage.error(errorMessage(err, '取消失败'))
    if (isStateOrVersionConflict(err)) await refreshBill(row.id)
  } finally {
    cancelSubmitting.value = false
  }
}
const asBill=(row:unknown)=>row as BillResponse
function clearChatSelection(message = '') {
  if (!chatSelection) return
  chatSelection = undefined
  chatRequest?.abort()
  chatRequest = undefined
  window.clearInterval(selectionTimer)
  fromChat.value = false
  detail.value = null
  detailVisible.value = false
  selectionError.value = message
}

async function openChatSelection(target: FinanceBillSelection) {
  detailRead++
  chatSelection = target
  fromChat.value = true
  if (target.scope !== staffScope.value || document.visibilityState === 'hidden' || !document.hasFocus()) {
    clearChatSelection('当前会话已变更，请返回工作对话重新选择账单。')
    return
  }
  const request = chatRequest = new window.AbortController()
  try {
    const selected = await readSelectedBill(target, request.signal)
    if (request.signal.aborted || target.scope !== staffScope.value) return
    detail.value = selected
    billDetailTab.value = 'overview'
    detailVisible.value = true
    let checking = false
    selectionTimer = window.setInterval(async () => {
      if (checking || request.signal.aborted) return
      checking = true
      try {
        const fresh = await resolveBill(target, request.signal)
        if (!request.signal.aborted && (fresh.billId !== selected.id || fresh.version !== selected.version)) {
          clearChatSelection('账单已变更，请返回工作对话重新选择。')
        }
      } catch {
        if (!request.signal.aborted) clearChatSelection('暂时无法核对这张账单，请返回工作对话重新选择。')
      } finally { checking = false }
    }, 20000)
  } catch {
    if (!request.signal.aborted) clearChatSelection('暂时无法打开这张账单，请返回工作对话重新选择。')
  }
}
function suspendChat() { clearChatSelection('请返回工作对话重新选择账单。') }
function chatVisibility() { if (document.visibilityState === 'hidden') suspendChat() }
watch(staffScope, () => {
  clearBillingReads()
  billingAccessError.value = ''
  suspendChat()
}, {flush:'sync'})
watch(detailVisible, visible => { if (!visible) clearChatSelection() }, {flush:'sync'})
onMounted(() => {
  window.addEventListener('blur', suspendChat)
  window.addEventListener('pagehide', suspendChat)
  document.addEventListener('visibilitychange', chatVisibility)
  if (handoff?.selection) {
    const selected = handoff.selection
    handoff = undefined
    void openChatSelection(selected)
  } else if (chatOrigin) {
    selectionError.value = '本次账单查看已取消，请返回工作对话重新选择。'
  } else {
    void load()
    void loadUnits().catch(err=>ElMessage.error(errorMessage(err,'加载房屋列表失败')))
  }
})
onUnmounted(() => {
  billingAccessVersion++
  listRead++
  detailRead++
  clearChatSelection()
  window.removeEventListener('blur', suspendChat)
  window.removeEventListener('pagehide', suspendChat)
  document.removeEventListener('visibilitychange', chatVisibility)
})
</script>

<template>
  <section class="bills-page">
    <header><p class="page-path">收费管理 / 账单与缴费</p><h1>账单与缴费</h1><p v-if="!chatOrigin">管理账单、缴费记录和支付状态；线下收款与更正轨迹在此留痕。</p></header>
    <section v-if="chatOrigin" aria-label="工作对话账单">
      <p v-if="fromChat && !detailVisible" role="status">正在核对选中的账单…</p>
      <p v-else-if="selectionError" role="alert">{{ selectionError }}</p>
      <p v-else-if="!detailVisible">本次账单查看已关闭。</p>
      <RouterLink to="/admin/assistant/chat">返回工作对话</RouterLink>
    </section>
    <PrototypeStatGrid v-if="!chatOrigin && !billingAccessError" :items="summaryStats" />
    <BillTrendPanel v-if="!chatOrigin && !billingAccessError" :key="staffScope" @read-denied="handleReadDenied" />
    <div v-if="!chatOrigin" class="bills-workspace" :class="{ 'bills-workspace-denied': billingAccessError }">
      <section class="bills-panel" aria-label="账单与缴费记录">
        <div class="panel-heading"><h2>账单列表</h2><span v-if="!billingAccessError">当前筛选共 {{ total }} 条</span></div>
        <div v-if="!billingAccessError" class="bill-status-summary" aria-label="本页缴费状态">
          <span>本页 {{ items.length }} 条</span>
          <span>已缴清 <strong>{{ items.filter((item) => item.status === 'PAID').length }}</strong></span>
          <span>部分缴费 <strong>{{ items.filter((item) => item.status === 'PARTIALLY_PAID').length }}</strong></span>
          <span>未缴 <strong>{{ items.filter((item) => item.status === 'CONFIRMED_UNPAID').length }}</strong></span>
        </div>
        <div class="toolbar"><el-select v-model="query.feeType" clearable placeholder="全部费用类型"><el-option label="物业费" value="PROPERTY_FEE" /><el-option label="停车费" value="PARKING_FEE" /></el-select><el-select v-model="query.status" clearable placeholder="全部状态"><el-option v-for="(label,key) in STATUS_TEXT" :key="key" :label="label" :value="key" /></el-select><el-select v-model="query.unitId" clearable filterable placeholder="全部房屋"><el-option v-for="unit in units" :key="unit.id" :label="`${unit.buildingName || ''}${unit.buildingName ? ' / ' : ''}${unit.name}`" :value="unit.id" /></el-select><el-date-picker v-model="query.periodStart" value-format="YYYY-MM-DD" clearable placeholder="账期开始" /><el-date-picker v-model="query.periodEnd" value-format="YYYY-MM-DD" clearable placeholder="账期结束" /><el-button type="primary" @click="page = 1; load()">查询</el-button><el-button @click="resetFilters">重置</el-button></div>
        <el-alert v-if="billingAccessError" class="billing-access-alert" type="error" :title="billingAccessError" description="权限恢复后可重新查询。" :closable="false" show-icon />
        <el-table v-else v-loading="loading" :data="items" border><el-table-column prop="no" label="账单号" min-width="170" /><el-table-column prop="unitName" label="房屋" /><el-table-column prop="ownerName" label="责任人" /><el-table-column label="费用"><template #default="{ row }">{{ FEE_TYPE_TEXT[row.feeType] ?? row.feeType }}</template></el-table-column><el-table-column prop="amount" label="应缴" /><el-table-column prop="paidAmount" label="已缴" /><el-table-column prop="unpaidAmount" label="未缴" /><el-table-column label="状态"><template #default="{row}"><el-tag :type="STATUS_TAG[row.status]">{{ STATUS_TEXT[row.status] }}</el-tag></template></el-table-column><el-table-column label="操作" width="180"><template #default="{row}"><el-button link type="primary" @click="openDetail(asBill(row))">详情</el-button><el-button v-if="canFinance&&['CONFIRMED_UNPAID','PARTIALLY_PAID'].includes(row.status)" link type="success" @click="openPayment(asBill(row))">登记缴费</el-button></template></el-table-column></el-table><el-pagination v-if="!billingAccessError" v-model:current-page="page" :page-size="query.limit" :total="total" layout="total,prev,pager,next" @current-change="load" />
      </section>
      <aside v-if="!billingAccessError" class="bills-side-panels" aria-label="账单辅助信息">
        <section class="bill-side-panel">
          <div class="panel-heading"><h2>最近缴费记录</h2></div>
          <el-empty description="请打开账单详情查看实际缴费记录" :image-size="58" />
        </section>
        <section class="bill-side-panel">
          <div class="panel-heading"><h2>异常支付提醒</h2></div>
          <el-empty description="当前接口未提供异常支付汇总" :image-size="58" />
        </section>
      </aside>
    </div>
    <el-drawer v-model="detailVisible" title="账单详情" size="min(960px, 96vw)" class="bill-detail-drawer">
      <template v-if="detail">
        <section class="bill-detail-hero">
          <div class="bill-detail-identity">
            <span class="bill-detail-code">{{ detail.no }}</span>
            <h2>{{ detail.unitName || '房屋信息未提供' }}<span v-if="detail.ownerName"> · {{ detail.ownerName }}</span></h2>
            <p>{{ FEE_TYPE_TEXT[detail.feeType] || detail.feeType }}<span v-if="detail.periodStart || detail.periodEnd"> · {{ detail.periodStart || '—' }} 至 {{ detail.periodEnd || '—' }}</span></p>
            <div class="bill-detail-badges">
              <el-tag :type="STATUS_TAG[detail.status]">{{ STATUS_TEXT[detail.status] || detail.status }}</el-tag>
              <el-tag v-if="detail.collectionTaskId" type="warning">关联催缴任务</el-tag>
              <el-tag v-if="detail.disputeId" type="danger">关联服务争议</el-tag>
            </div>
          </div>
          <div v-if="!fromChat" class="bill-detail-actions">
            <el-button v-if="canFinance && ['CONFIRMED_UNPAID', 'PARTIALLY_PAID'].includes(detail.status)" type="primary" @click="openPayment(detail)">登记缴费</el-button>
            <el-button v-if="canCancelDetail" type="danger" plain :loading="cancelSubmitting" :disabled="cancelSubmitting" @click="doCancel(detail)">取消账单</el-button>
          </div>
          <div class="bill-detail-summary-grid">
            <article class="bill-detail-summary-card"><span>应缴金额</span><strong>¥ {{ detail.amount }}</strong><small>账单总额</small></article>
            <article class="bill-detail-summary-card"><span>已缴金额</span><strong>¥ {{ detail.paidAmount }}</strong><small>{{ detail.payments?.length || 0 }} 笔缴费记录</small></article>
            <article class="bill-detail-summary-card"><span>未缴金额</span><strong>¥ {{ detail.unpaidAmount }}</strong><small>{{ detail.status === 'PAID' ? '账单已结清' : '当前待缴余额' }}</small></article>
            <article class="bill-detail-summary-card"><span>到期时间</span><strong>{{ detail.dueDate || '—' }}</strong><small>账单确认于 {{ detail.confirmedAt || '—' }}</small></article>
          </div>
        </section>

        <el-tabs v-model="billDetailTab" class="bill-detail-tabs">
          <el-tab-pane label="账单概览" name="overview">
            <section class="bill-detail-section">
              <div class="bill-detail-section-head"><div><h3>账单信息</h3><p>账单金额、账期和房屋信息</p></div></div>
              <dl class="bill-detail-kv">
                <div><dt>账单号</dt><dd>{{ detail.no }}</dd></div>
                <div><dt>账单状态</dt><dd><el-tag size="small" :type="STATUS_TAG[detail.status]">{{ STATUS_TEXT[detail.status] || detail.status }}</el-tag></dd></div>
                <div><dt>房屋</dt><dd>{{ detail.unitName || '未提供' }}</dd></div>
                <div><dt>缴费责任人</dt><dd>{{ detail.ownerName || '未提供' }}</dd></div>
                <div><dt>费用类型</dt><dd>{{ FEE_TYPE_TEXT[detail.feeType] || detail.feeType }}</dd></div>
                <div><dt>账期</dt><dd>{{ detail.periodStart || '—' }} 至 {{ detail.periodEnd || '—' }}</dd></div>
                <div><dt>到期时间</dt><dd>{{ detail.dueDate || '未提供' }}</dd></div>
                <div><dt>确认时间</dt><dd>{{ detail.confirmedAt || '未提供' }}</dd></div>
                <div><dt>应缴金额</dt><dd>¥ {{ detail.amount }}</dd></div>
                <div><dt>已缴金额</dt><dd>¥ {{ detail.paidAmount }}</dd></div>
                <div><dt>未缴金额</dt><dd>¥ {{ detail.unpaidAmount }}</dd></div>
                <div v-if="detail.cancelledAt"><dt>取消时间</dt><dd>{{ detail.cancelledAt }}</dd></div>
                <div v-if="detail.collectionTaskId"><dt>催缴任务</dt><dd>{{ detail.collectionTaskId }}</dd></div>
                <div v-if="detail.disputeId"><dt>服务争议</dt><dd>{{ detail.disputeId }}</dd></div>
                <div v-if="detail.basis" class="bill-detail-kv-full"><dt>计算依据</dt><dd>{{ detail.basis }}</dd></div>
              </dl>
            </section>
          </el-tab-pane>

          <el-tab-pane label="缴费记录" name="payments">
            <section class="bill-detail-section">
              <div class="bill-detail-section-head"><div><h3>缴费记录</h3><p>本账单的真实缴费及账单分摊记录</p></div><span>{{ detail.payments?.length || 0 }} 笔</span></div>
              <el-empty v-if="!detail.payments?.length" description="暂无缴费记录" :image-size="64" />
              <el-table v-else :data="detail.payments" border>
                <el-table-column label="收款时间" min-width="180"><template #default="{ row }">{{ row.paidAt }}</template></el-table-column>
                <el-table-column label="缴费方式" width="140"><template #default="{ row }">{{ PAYMENT_METHOD_TEXT[row.method] || row.method }}</template></el-table-column>
                <el-table-column label="收款总额" width="140"><template #default="{ row }">¥ {{ row.amount }}</template></el-table-column>
                <el-table-column label="凭据" min-width="160"><template #default="{ row }">{{ row.reference || '—' }}</template></el-table-column>
                <el-table-column label="本账单入账" min-width="160"><template #default="{ row }">{{ paymentAllocationForBill(row as PaymentSummary) }}</template></el-table-column>
                <el-table-column label="操作" width="130"><template #default="{ row }"><el-button v-if="canFinance && !fromChat" link type="primary" @click="openAdjustment(row.id)">冲销/更正</el-button><span v-else>—</span></template></el-table-column>
              </el-table>
            </section>
          </el-tab-pane>

          <el-tab-pane label="更正轨迹" name="adjustments">
            <section class="bill-detail-section">
              <div class="bill-detail-section-head"><div><h3>缴费更正轨迹</h3><p>账单关联缴费的冲销与更正记录</p></div><span>{{ detail.adjustments?.length || 0 }} 条</span></div>
              <el-empty v-if="!detail.adjustments?.length" description="暂无更正轨迹" :image-size="64" />
              <el-timeline v-else>
                <el-timeline-item v-for="adjustmentItem in detail.adjustments" :key="adjustmentItem.id" :timestamp="adjustmentItem.createdAt">
                  <div class="bill-adjustment-title"><el-tag size="small" :type="adjustmentItem.type === 'REVERSAL' ? 'warning' : 'primary'">{{ ADJUSTMENT_TYPE_TEXT[adjustmentItem.type] || adjustmentItem.type }}</el-tag><strong>¥ {{ adjustmentItem.amount }}</strong></div>
                  <p class="bill-adjustment-reason">{{ adjustmentItem.reason }}</p>
                  <small v-if="adjustmentItem.operatorName" class="bill-adjustment-operator">操作人：{{ adjustmentItem.operatorName }}</small>
                </el-timeline-item>
              </el-timeline>
            </section>
          </el-tab-pane>
        </el-tabs>
      </template>
    </el-drawer>
    <el-dialog v-model="paymentVisible" title="登记线下缴费" width="680px"><el-form label-width="90px"><el-form-item label="收款金额"><el-input-number v-model="payment.amount" :min="0.01" :precision="2" /></el-form-item><el-form-item label="收款时间"><el-date-picker v-model="payment.paidAt" type="datetime" value-format="YYYY-MM-DDTHH:mm" /></el-form-item><el-form-item label="方式"><el-select v-model="payment.method"><el-option label="现金" value="CASH" /><el-option label="银行转账" value="BANK_TRANSFER" /><el-option label="微信" value="WECHAT" /><el-option label="支付宝" value="ALIPAY" /><el-option label="其他" value="OTHER" /></el-select></el-form-item><el-form-item label="凭据"><el-input v-model="payment.reference" /></el-form-item><el-form-item label="备注"><el-input v-model="payment.note" /></el-form-item><el-form-item label="账单分配"><div class="allocations"><div v-for="(row,index) in payment.allocations" :key="index" class="allocation" :class="{invalid:!!allocationError(row,index)}"><el-select v-model="row.billId" filterable placeholder="选择账单"><el-option v-for="bill in payableBills" :key="bill.id" :label="`${bill.no} · ${bill.unitName}（未缴 ${bill.unpaidAmount}）`" :value="bill.id" /></el-select><el-input-number v-model="row.amount" :min="0.01" :precision="2" /><el-button link type="danger" @click="removeAllocation(index)">移除</el-button><span v-if="allocationError(row,index)" class="allocation-error">{{ allocationError(row,index) }}</span></div><el-button link type="primary" @click="addAllocation">添加账单</el-button><el-alert :type="allocationValid?'success':'warning'" :title="`已分配 ${allocationTotalText} / 收款 ${paymentAmountText}`" :closable="false" /></div></el-form-item></el-form><template #footer><el-button :disabled="paymentSubmitting" @click="paymentVisible=false">取消</el-button><el-button type="primary" :loading="paymentSubmitting" :disabled="!allocationValid || paymentSubmitting" @click="submitPayment">确认登记</el-button></template></el-dialog>
    <el-dialog v-model="adjustmentVisible" title="冲销/更正" width="480px"><el-form label-width="80px"><el-form-item label="类型"><el-radio-group v-model="adjustment.type"><el-radio value="REVERSAL">冲销</el-radio><el-radio value="CORRECTION">更正</el-radio></el-radio-group></el-form-item><el-form-item label="金额"><el-input-number v-model="adjustment.amount" :min="0.01" :precision="2" /></el-form-item><el-form-item label="原因"><el-input v-model="adjustment.reason" type="textarea" /></el-form-item></el-form><template #footer><el-button :disabled="adjustmentSubmitting" @click="adjustmentVisible=false">取消</el-button><el-button type="primary" :loading="adjustmentSubmitting" :disabled="!adjustmentValid || adjustmentSubmitting" @click="submitAdjustment">提交</el-button></template></el-dialog>
  </section>
</template>
<style scoped>
.bills-page { display: grid; gap: var(--spacing-5); }
.bill-overview-grid { display: grid; grid-template-columns: minmax(0, 2fr) minmax(280px, 1fr); gap: var(--spacing-4); align-items: stretch; }
.bills-workspace { display: grid; grid-template-columns: minmax(0, 2fr) minmax(280px, 1fr); gap: var(--spacing-4); align-items: start; }
.bills-workspace-denied { grid-template-columns: minmax(0, 1fr); }
.billing-access-alert { --el-color-error: var(--color-danger-text); }
header h1 { margin: var(--spacing-1) 0; color: var(--color-text-primary); font-size: var(--font-size-h1); line-height: var(--line-height-h1); }
header p { margin: var(--spacing-2) 0 0; color: var(--color-text-secondary); }
.page-path { margin: 0; font-size: var(--font-size-secondary); }
.bills-panel { min-width: 0; padding: var(--spacing-5); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-surface); }
.bills-side-panels { display: grid; gap: var(--spacing-4); min-width: 0; }
.bill-side-panel { min-width: 0; padding: var(--spacing-4); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-surface); }
.bill-side-panel .panel-heading { margin-bottom: var(--spacing-2); }
.bill-side-panel .panel-heading h2 { margin: 0; font-size: var(--font-size-h3); }
.bill-side-panel .panel-heading span { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.unavailable-chart { display: grid; min-height: 168px; place-items: center; }
.bill-status-summary { display: flex; align-items: center; gap: var(--spacing-4); flex-wrap: wrap; padding: 0 0 var(--spacing-3); margin-bottom: var(--spacing-3); border-bottom: 1px solid var(--color-border); color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.bill-status-summary strong { margin-left: var(--spacing-1); color: var(--color-text-primary); }
.panel-heading { display: flex; align-items: center; justify-content: space-between; gap: var(--spacing-3); margin-bottom: var(--spacing-4); }
.panel-heading h2 { margin: 0; font-size: var(--font-size-h3); }
.panel-heading span { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.bills-panel :deep(.el-table th.el-table__cell) { background: var(--color-surface-soft); }
.bills-panel :deep(.el-pagination) { justify-content: flex-end; margin-top: var(--spacing-4); }
.toolbar { display: flex; align-items: center; gap: var(--spacing-2); flex-wrap: wrap; margin-bottom: var(--spacing-4); }
.toolbar :deep(.el-select) { width: calc(var(--spacing-12) * 3); flex: 0 0 auto; }
.toolbar :deep(.el-date-editor) { width: calc(var(--spacing-12) * 4); flex: 0 0 auto; }
.bill-detail-drawer :deep(.el-drawer__body) { padding: 0 var(--spacing-4) var(--spacing-4); overflow-x: hidden; }
.bill-detail-hero { display: grid; grid-template-columns: minmax(0, 1fr) auto; gap: var(--spacing-4); padding: var(--spacing-5); margin: 0 calc(-1 * var(--spacing-4)) var(--spacing-4); border-bottom: 1px solid var(--color-border); background: linear-gradient(135deg, var(--color-surface) 0%, var(--color-surface-soft) 100%); }
.bill-detail-identity { min-width: 0; }
.bill-detail-code { display: inline-flex; padding: 4px 8px; border: 1px solid var(--color-border); border-radius: var(--radius-sm); background: var(--color-surface); color: var(--color-brand-700); font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; font-size: var(--font-size-secondary); }
.bill-detail-identity h2 { margin: var(--spacing-2) 0 0; color: var(--color-text-primary); font-size: var(--font-size-h2); }
.bill-detail-identity p { margin: var(--spacing-1) 0 0; color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.bill-detail-badges, .bill-detail-actions { display: flex; flex-wrap: wrap; align-items: center; gap: var(--spacing-2); }
.bill-detail-badges { margin-top: var(--spacing-3); }
.bill-detail-actions { justify-content: flex-end; align-content: start; }
.bill-detail-summary-grid { display: grid; grid-column: 1 / -1; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: var(--spacing-3); }
.bill-detail-summary-card { display: grid; min-width: 0; gap: var(--spacing-1); padding: var(--spacing-3); border: 1px solid var(--color-border); border-radius: var(--radius-sm); background: var(--color-surface-soft); }
.bill-detail-summary-card span, .bill-detail-summary-card small { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.bill-detail-summary-card strong { overflow-wrap: anywhere; color: var(--color-text-primary); font-size: var(--font-size-body); }
.bill-detail-tabs { padding: 0 var(--spacing-1); }
.bill-detail-tabs :deep(.el-tabs__header) { position: sticky; top: 0; z-index: 2; margin-bottom: var(--spacing-4); background: var(--color-surface); }
.bill-detail-tabs :deep(.el-tabs__content) { overflow: visible; }
.bill-detail-section { min-width: 0; padding: var(--spacing-5); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-surface); }
.bill-detail-section-head { display: flex; align-items: flex-start; justify-content: space-between; gap: var(--spacing-3); margin-bottom: var(--spacing-4); }
.bill-detail-section-head h3 { margin: 0; color: var(--color-text-primary); font-size: var(--font-size-h3); }
.bill-detail-section-head h3::before { display: inline-block; width: 3px; height: 18px; margin-right: var(--spacing-2); border-radius: var(--radius-pill); background: var(--color-brand-600); content: ''; vertical-align: -3px; }
.bill-detail-section-head p, .bill-detail-section-head > span { margin: var(--spacing-1) 0 0; color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.bill-detail-kv { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); margin: 0; border-top: 1px solid var(--color-border); border-left: 1px solid var(--color-border); }
.bill-detail-kv > div { min-width: 0; padding: var(--spacing-3); border-right: 1px solid var(--color-border); border-bottom: 1px solid var(--color-border); }
.bill-detail-kv dt { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.bill-detail-kv dd { margin: var(--spacing-1) 0 0; overflow-wrap: anywhere; color: var(--color-text-primary); }
.bill-detail-kv-full { grid-column: 1 / -1; }
.bill-adjustment-title { display: flex; align-items: center; gap: var(--spacing-2); }
.bill-adjustment-title strong { color: var(--color-text-primary); }
.bill-adjustment-reason { margin: var(--spacing-1) 0; color: var(--color-text-primary); }
.bill-adjustment-operator { color: var(--color-text-secondary); }
.allocations { display: grid; gap: var(--spacing-2); width: 100%; }
.allocation { display: grid; grid-template-columns: minmax(0, 1fr) 160px 48px; gap: var(--spacing-2); }
.allocation.invalid :deep(.el-input__wrapper), .allocation.invalid :deep(.el-select__wrapper) { box-shadow: var(--shadow-focus); }
.allocation-error { grid-column: 1 / -1; color: var(--color-danger-text); font-size: var(--font-size-secondary); }
@media (max-width: 1100px) { .bill-overview-grid, .bills-workspace { grid-template-columns: 1fr; } }
@media (max-width: 760px) { .bill-detail-hero { grid-template-columns: 1fr; } .bill-detail-actions { justify-content: flex-start; } .bill-detail-summary-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); } .bill-detail-kv { grid-template-columns: 1fr; } .bill-detail-kv-full { grid-column: auto; } }
</style>
