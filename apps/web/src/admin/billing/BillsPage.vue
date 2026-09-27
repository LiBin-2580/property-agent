<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  cancelBill, createPaymentAdjustment, getBill, listBills, listUnits, registerPayment,
  type BillDetailResponse, type BillResponse,
  type BillStatus, type FeeType, type UnitResponse,
} from '@property-agent/api-client'
import { useAuthStore } from '@/stores/auth'
import { errorMessage } from '@/shared/api/errors'
import { centsToMoney, moneyToCents } from '@/shared/money'
import PrototypeStatGrid from '@/admin/components/PrototypeStatGrid.vue'
import {
  allocationError as calcAllocationError,
  allocationTotalCents as calcAllocationTotalCents,
  allocationValid as calcAllocationValid,
  canCancelDetail as calcCanCancelDetail,
  buildBillListQuery,
  moneyForSubmission,
} from './billingLogic'

const auth = useAuthStore()
const canFinance = auth.hasAnyRole(['ROLE-003'])
const loading = ref(false)
const items = ref<BillResponse[]>([])
const payableBills = ref<BillResponse[]>([])
const units = ref<UnitResponse[]>([])
const total = ref(0)
const page = ref(1)
const query = reactive({ feeType: '', status: '', unitId: '', periodStart: '', periodEnd: '', limit: 20 })
const detailVisible = ref(false)
const detail = ref<BillDetailResponse | null>(null)
const paymentVisible = ref(false)
const payment = reactive({ amount: 0, paidAt: '', method: 'BANK_TRANSFER', reference: '', note: '', allocations: [] as Array<{billId:string;amount:number}> })
const adjustmentVisible = ref(false)
const adjustment = reactive({ paymentId: '', type: 'REVERSAL', amount: 0, reason: '' })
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
const STATUS_TAG: Record<string,'warning'|'primary'|'success'|'info'> = { CONFIRMED_UNPAID:'warning', PARTIALLY_PAID:'primary', PAID:'success', CANCELLED:'info', DRAFT_PREVIEW:'info' }
const allocationTotalCents = computed(() => calcAllocationTotalCents(payment.allocations))
const paymentAmountCents = computed(() => moneyToCents(payment.amount))
const allocationTotalText = computed(() => centsToMoney(allocationTotalCents.value ?? 0))
const paymentAmountText = computed(() => centsToMoney(paymentAmountCents.value ?? 0))
const hasAllocationErrors = computed(() => payment.allocations.some((row, index) => !!allocationError(row, index)))
const allocationValid = computed(() => calcAllocationValid(
  paymentAmountCents.value, allocationTotalCents.value, payment.allocations.length, hasAllocationErrors.value))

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
  payableBills.value = loaded
}

function allocationError(row:{billId:string;amount:number},index:number){
  return calcAllocationError(row, index, payment.allocations, payableBills.value)
}

async function load() {
  loading.value = true
  try {
    const q = buildBillListQuery({ ...query, offset: (page.value - 1) * query.limit })
    const { data } = await listBills({ query: q as { feeType?: FeeType; status?: BillStatus; unitId?: string; periodStart?: string; periodEnd?: string; offset: number; limit: number } })
    if (data) { items.value = data.items; total.value = data.total }
  } catch (err) { ElMessage.error(errorMessage(err, '加载账单失败')) } finally { loading.value = false }
}
function resetFilters() {
  Object.assign(query, { feeType: '', status: '', unitId: '', periodStart: '', periodEnd: '' })
  page.value = 1
  load()
}
async function openDetail(row: BillResponse) { try { const {data}=await getBill({path:{billId:row.id}}); detail.value=data||null; detailVisible.value=true } catch(err){ElMessage.error(errorMessage(err,'加载账单详情失败'))} }
async function openPayment(row?: BillResponse) { const target=row||detail.value; if(!target)return;try{await loadPayableBills();Object.assign(payment,{amount:Number(target.unpaidAmount),paidAt:new Date().toISOString().slice(0,16),method:'BANK_TRANSFER',reference:'',note:'',allocations:[{billId:target.id,amount:Number(target.unpaidAmount)}]});paymentVisible.value=true}catch(err){ElMessage.error(errorMessage(err,'加载可缴账单失败'))} }
function addAllocation(){payment.allocations.push({billId:'',amount:0})}
function removeAllocation(index:number){payment.allocations.splice(index,1)}
// moneyForSubmission imported from billingLogic
async function submitPayment(){if(!allocationValid.value||paymentAmountCents.value===null){ElMessage.warning('请确认分配总额等于收款金额，且不超过各账单未缴余额');return}try{await registerPayment({headers:{'Idempotency-Key':globalThis.crypto.randomUUID()},body:{amount:centsToMoney(paymentAmountCents.value),paidAt:new Date(payment.paidAt).toISOString(),method:payment.method as 'CASH'|'BANK_TRANSFER'|'WECHAT'|'ALIPAY'|'OTHER',reference:payment.reference||undefined,note:payment.note||undefined,allocations:payment.allocations.map(row=>({billId:row.billId,amount:moneyForSubmission(row.amount)}))}});ElMessage.success('缴费登记成功');paymentVisible.value=false;await load();if(detail.value)await openDetail(detail.value)}catch(err){ElMessage.error(errorMessage(err,'缴费登记失败'))}}
function openAdjustment(paymentId:string){Object.assign(adjustment,{paymentId,type:'REVERSAL',amount:0,reason:''});adjustmentVisible.value=true}
async function submitAdjustment(){try{await createPaymentAdjustment({path:{paymentId:adjustment.paymentId},headers:{'Idempotency-Key':globalThis.crypto.randomUUID()},body:{type:adjustment.type as 'REVERSAL'|'CORRECTION',amount:moneyForSubmission(adjustment.amount),reason:adjustment.reason}});ElMessage.success('更正轨迹已记录');adjustmentVisible.value=false;if(detail.value)await openDetail(detail.value);await load()}catch(err){ElMessage.error(errorMessage(err,'更正失败'))}}
const canCancelDetail=computed(()=>calcCanCancelDetail(detail.value, canFinance))
async function doCancel(row:BillResponse){try{const {value}=await ElMessageBox.prompt('请输入取消原因','取消账单',{inputValidator:v=>!!v.trim()||'请输入原因'});await cancelBill({path:{billId:row.id},headers:{'Idempotency-Key':globalThis.crypto.randomUUID(),'If-Match':row.version||'0'},body:{reason:value}});ElMessage.success('账单已取消');detailVisible.value=false;await load()}catch(err){if(err instanceof Error&&err.name==='CanceledError')return;ElMessage.error(errorMessage(err,'取消失败'))}}
const asBill=(row:unknown)=>row as BillResponse
onMounted(()=>{load();loadUnits().catch(err=>ElMessage.error(errorMessage(err,'加载房屋列表失败')))})
</script>

<template>
  <section class="bills-page">
    <header><p class="page-path">收费管理 / 账单与缴费</p><h1>账单与缴费</h1><p>管理账单、缴费记录和支付状态；线下收款与更正轨迹在此留痕。</p></header>
    <PrototypeStatGrid :items="summaryStats" />
    <div class="bill-overview-grid" aria-label="账单统计">
      <section class="bill-side-panel bill-trend-panel">
        <div class="panel-heading"><h2>账单趋势</h2><span>趋势 API 待接入</span></div>
        <div class="unavailable-chart"><el-empty description="接入趋势统计接口后显示" :image-size="58" /></div>
      </section>
      <section class="bill-side-panel bill-channel-panel">
        <div class="panel-heading"><h2>支付渠道占比</h2></div>
        <div class="unavailable-chart"><el-empty description="账单列表不含渠道汇总数据" :image-size="58" /></div>
      </section>
    </div>
    <div class="bills-workspace">
      <section class="bills-panel" aria-label="账单与缴费记录">
        <div class="panel-heading"><h2>账单列表</h2><span>当前筛选共 {{ total }} 条</span></div>
        <div class="bill-status-summary" aria-label="本页缴费状态">
          <span>本页 {{ items.length }} 条</span>
          <span>已缴清 <strong>{{ items.filter((item) => item.status === 'PAID').length }}</strong></span>
          <span>部分缴费 <strong>{{ items.filter((item) => item.status === 'PARTIALLY_PAID').length }}</strong></span>
          <span>未缴 <strong>{{ items.filter((item) => item.status === 'CONFIRMED_UNPAID').length }}</strong></span>
        </div>
        <div class="toolbar"><el-select v-model="query.feeType" clearable placeholder="全部费用类型"><el-option label="物业费" value="PROPERTY_FEE" /><el-option label="停车费" value="PARKING_FEE" /></el-select><el-select v-model="query.status" clearable placeholder="全部状态"><el-option v-for="(label,key) in STATUS_TEXT" :key="key" :label="label" :value="key" /></el-select><el-select v-model="query.unitId" clearable filterable placeholder="全部房屋"><el-option v-for="unit in units" :key="unit.id" :label="`${unit.buildingName || ''}${unit.buildingName ? ' / ' : ''}${unit.name}`" :value="unit.id" /></el-select><el-date-picker v-model="query.periodStart" value-format="YYYY-MM-DD" clearable placeholder="账期开始" /><el-date-picker v-model="query.periodEnd" value-format="YYYY-MM-DD" clearable placeholder="账期结束" /><el-button type="primary" @click="page = 1; load()">查询</el-button><el-button @click="resetFilters">重置</el-button></div>
        <el-table v-loading="loading" :data="items" border><el-table-column prop="no" label="账单号" min-width="170" /><el-table-column prop="unitName" label="房屋" /><el-table-column prop="ownerName" label="责任人" /><el-table-column label="费用"><template #default="{ row }">{{ FEE_TYPE_TEXT[row.feeType] ?? row.feeType }}</template></el-table-column><el-table-column prop="amount" label="应缴" /><el-table-column prop="paidAmount" label="已缴" /><el-table-column prop="unpaidAmount" label="未缴" /><el-table-column label="状态"><template #default="{row}"><el-tag :type="STATUS_TAG[row.status]">{{ STATUS_TEXT[row.status] }}</el-tag></template></el-table-column><el-table-column label="操作" width="180"><template #default="{row}"><el-button link type="primary" @click="openDetail(asBill(row))">详情</el-button><el-button v-if="canFinance&&['CONFIRMED_UNPAID','PARTIALLY_PAID'].includes(row.status)" link type="success" @click="openPayment(asBill(row))">登记缴费</el-button></template></el-table-column></el-table><el-pagination v-model:current-page="page" :page-size="query.limit" :total="total" layout="total,prev,pager,next" @current-change="load" />
      </section>
      <aside class="bills-side-panels" aria-label="账单辅助信息">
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
    <el-drawer v-model="detailVisible" title="账单详情" size="640px"><template v-if="detail"><el-descriptions border :column="2"><el-descriptions-item label="账单号">{{ detail.no }}</el-descriptions-item><el-descriptions-item label="房屋">{{ detail.unitName }}</el-descriptions-item><el-descriptions-item label="计算依据" :span="2">{{ detail.basis }}</el-descriptions-item><el-descriptions-item label="应缴">{{ detail.amount }}</el-descriptions-item><el-descriptions-item label="已缴">{{ detail.paidAmount }}</el-descriptions-item><el-descriptions-item label="未缴">{{ detail.unpaidAmount }}</el-descriptions-item></el-descriptions><el-button v-if="canCancelDetail" class="cancel-detail" type="danger" plain @click="doCancel(detail)">取消该账单</el-button><h3>缴费记录</h3><el-empty v-if="!detail.payments?.length" description="暂无缴费记录" /><el-card v-for="p in detail.payments" :key="p.id" class="record"><div>{{ p.paidAt }} · {{ p.method }} · {{ p.amount }}</div><el-button v-if="canFinance" link type="primary" @click="openAdjustment(p.id)">冲销/更正</el-button></el-card><h3>更正轨迹</h3><el-timeline><el-timeline-item v-for="a in detail.adjustments" :key="a.id" :timestamp="a.createdAt">{{ a.type }} {{ a.amount }}：{{ a.reason }}<span v-if="a.operatorName"> · {{ a.operatorName }}</span></el-timeline-item></el-timeline></template></el-drawer>
    <el-dialog v-model="paymentVisible" title="登记线下缴费" width="680px"><el-form label-width="90px"><el-form-item label="收款金额"><el-input-number v-model="payment.amount" :min="0.01" :precision="2" /></el-form-item><el-form-item label="收款时间"><el-date-picker v-model="payment.paidAt" type="datetime" value-format="YYYY-MM-DDTHH:mm" /></el-form-item><el-form-item label="方式"><el-select v-model="payment.method"><el-option label="现金" value="CASH" /><el-option label="银行转账" value="BANK_TRANSFER" /><el-option label="微信" value="WECHAT" /><el-option label="支付宝" value="ALIPAY" /><el-option label="其他" value="OTHER" /></el-select></el-form-item><el-form-item label="凭据"><el-input v-model="payment.reference" /></el-form-item><el-form-item label="备注"><el-input v-model="payment.note" /></el-form-item><el-form-item label="账单分配"><div class="allocations"><div v-for="(row,index) in payment.allocations" :key="index" class="allocation" :class="{invalid:!!allocationError(row,index)}"><el-select v-model="row.billId" filterable placeholder="选择账单"><el-option v-for="bill in payableBills" :key="bill.id" :label="`${bill.no} · ${bill.unitName}（未缴 ${bill.unpaidAmount}）`" :value="bill.id" /></el-select><el-input-number v-model="row.amount" :min="0.01" :precision="2" /><el-button link type="danger" @click="removeAllocation(index)">移除</el-button><span v-if="allocationError(row,index)" class="allocation-error">{{ allocationError(row,index) }}</span></div><el-button link type="primary" @click="addAllocation">添加账单</el-button><el-alert :type="allocationValid?'success':'warning'" :title="`已分配 ${allocationTotalText} / 收款 ${paymentAmountText}`" :closable="false" /></div></el-form-item></el-form><template #footer><el-button @click="paymentVisible=false">取消</el-button><el-button type="primary" :disabled="!allocationValid" @click="submitPayment">确认登记</el-button></template></el-dialog>
    <el-dialog v-model="adjustmentVisible" title="冲销/更正" width="480px"><el-form label-width="80px"><el-form-item label="类型"><el-radio-group v-model="adjustment.type"><el-radio value="REVERSAL">冲销</el-radio><el-radio value="CORRECTION">更正</el-radio></el-radio-group></el-form-item><el-form-item label="金额"><el-input-number v-model="adjustment.amount" :min="0.01" :precision="2" /></el-form-item><el-form-item label="原因"><el-input v-model="adjustment.reason" type="textarea" /></el-form-item></el-form><template #footer><el-button @click="adjustmentVisible=false">取消</el-button><el-button type="primary" @click="submitAdjustment">提交</el-button></template></el-dialog>
  </section>
</template>
<style scoped>
.bills-page { display: grid; gap: var(--spacing-5); }
.bill-overview-grid { display: grid; grid-template-columns: minmax(0, 2fr) minmax(280px, 1fr); gap: var(--spacing-4); align-items: stretch; }
.bills-workspace { display: grid; grid-template-columns: minmax(0, 2fr) minmax(280px, 1fr); gap: var(--spacing-4); align-items: start; }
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
.record { margin-bottom: var(--spacing-2); border: 1px solid var(--color-border); }
.record :deep(.el-card__body) { display: flex; justify-content: space-between; }
.cancel-detail { margin-top: var(--spacing-4); }
.allocations { display: grid; gap: var(--spacing-2); width: 100%; }
.allocation { display: grid; grid-template-columns: minmax(0, 1fr) 160px 48px; gap: var(--spacing-2); }
.allocation.invalid :deep(.el-input__wrapper), .allocation.invalid :deep(.el-select__wrapper) { box-shadow: var(--shadow-focus); }
.allocation-error { grid-column: 1 / -1; color: var(--color-danger-text); font-size: var(--font-size-secondary); }
@media (max-width: 1100px) { .bill-overview-grid, .bills-workspace { grid-template-columns: 1fr; } }
</style>
