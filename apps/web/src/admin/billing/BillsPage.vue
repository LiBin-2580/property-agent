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

const STATUS_TEXT: Record<string,string> = { CONFIRMED_UNPAID:'未缴', PARTIALLY_PAID:'部分缴费', PAID:'已缴清', CANCELLED:'已取消', DRAFT_PREVIEW:'预览' }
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
    <header class="page-heading">
      <div>
        <span class="page-kicker">财务运营</span>
        <h1>账单与缴费</h1>
        <p>查询账单、登记线下收款并保留更正轨迹。</p>
      </div>
    </header>
    <div class="page-toolbar">
      <div class="filters">
        <el-select v-model="query.feeType" clearable placeholder="全部费用" class="filter-item" @change="load">
          <el-option label="物业费" value="PROPERTY_FEE" /><el-option label="停车费" value="PARKING_FEE" />
        </el-select>
        <el-select v-model="query.status" clearable placeholder="全部状态" class="filter-item" @change="load">
          <el-option v-for="(label,key) in STATUS_TEXT" :key="key" :label="label" :value="key" />
        </el-select>
        <el-select v-model="query.unitId" clearable filterable placeholder="全部房屋" class="filter-unit" @change="load">
          <el-option v-for="unit in units" :key="unit.id" :label="`${unit.buildingName || ''}${unit.buildingName ? ' / ' : ''}${unit.name}`" :value="unit.id" />
        </el-select>
        <el-date-picker v-model="query.periodStart" value-format="YYYY-MM-DD" clearable placeholder="账期开始" class="filter-date" @change="load" />
        <el-date-picker v-model="query.periodEnd" value-format="YYYY-MM-DD" clearable placeholder="账期结束" class="filter-date" @change="load" />
      </div>
      <el-button @click="load">刷新</el-button>
    </div>
    <div class="table-wrap">
      <el-table v-loading="loading" :data="items" border stripe>
        <el-table-column prop="no" label="账单号" min-width="170" />
        <el-table-column prop="unitName" label="房屋" />
        <el-table-column prop="ownerName" label="责任人" />
        <el-table-column prop="feeType" label="费用" />
        <el-table-column prop="amount" label="应缴" />
        <el-table-column prop="paidAmount" label="已缴" />
        <el-table-column prop="unpaidAmount" label="未缴" />
        <el-table-column label="状态">
          <template #default="{row}"><el-tag :type="STATUS_TAG[row.status]" size="small">{{ STATUS_TEXT[row.status] }}</el-tag></template>
        </el-table-column>
        <el-table-column label="操作" width="180" fixed="right">
          <template #default="{row}">
            <el-button link type="primary" @click="openDetail(asBill(row))">详情</el-button>
            <el-button v-if="canFinance && ['CONFIRMED_UNPAID','PARTIALLY_PAID'].includes(row.status)" link type="success" @click="openPayment(asBill(row))">登记缴费</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>
    <el-pagination
      v-model:current-page="page"
      :page-size="query.limit"
      :total="total"
      layout="total, prev, pager, next"
      class="pager"
      @current-change="load"
    />
    <el-drawer v-model="detailVisible" title="账单详情" size="min(640px, calc(100vw - var(--spacing-4)))">
      <template v-if="detail">
        <el-descriptions border :column="2">
          <el-descriptions-item label="账单号">{{ detail.no }}</el-descriptions-item>
          <el-descriptions-item label="房屋">{{ detail.unitName }}</el-descriptions-item>
          <el-descriptions-item label="计算依据" :span="2">{{ detail.basis }}</el-descriptions-item>
          <el-descriptions-item label="应缴">{{ detail.amount }}</el-descriptions-item>
          <el-descriptions-item label="已缴">{{ detail.paidAmount }}</el-descriptions-item>
          <el-descriptions-item label="未缴">{{ detail.unpaidAmount }}</el-descriptions-item>
        </el-descriptions>
        <el-button v-if="canCancelDetail" class="cancel-detail" type="danger" plain @click="doCancel(detail)">取消该账单</el-button>
        <h2 class="detail-section-title">缴费记录</h2>
        <el-empty v-if="!detail.payments?.length" description="暂无缴费记录" />
        <el-card v-for="p in detail.payments" :key="p.id" class="record" shadow="never">
          <div>{{ p.paidAt }} · {{ p.method }} · {{ p.amount }}</div>
          <el-button v-if="canFinance" link type="primary" @click="openAdjustment(p.id)">冲销/更正</el-button>
        </el-card>
        <h2 class="detail-section-title">更正轨迹</h2>
        <el-timeline><el-timeline-item v-for="a in detail.adjustments" :key="a.id" :timestamp="a.createdAt">{{ a.type }} {{ a.amount }}：{{ a.reason }}<span v-if="a.operatorName"> · {{ a.operatorName }}</span></el-timeline-item></el-timeline>
      </template>
    </el-drawer>
    <el-dialog v-model="paymentVisible" title="登记线下缴费" width="min(680px, calc(100vw - var(--spacing-8)))">
      <el-form class="payment-form" label-position="top">
        <el-form-item label="收款金额"><el-input-number v-model="payment.amount" :min="0.01" :precision="2" /></el-form-item>
        <el-form-item label="收款时间"><el-date-picker v-model="payment.paidAt" type="datetime" value-format="YYYY-MM-DDTHH:mm" /></el-form-item>
        <el-form-item label="方式"><el-select v-model="payment.method"><el-option label="现金" value="CASH" /><el-option label="银行转账" value="BANK_TRANSFER" /><el-option label="微信" value="WECHAT" /><el-option label="支付宝" value="ALIPAY" /><el-option label="其他" value="OTHER" /></el-select></el-form-item>
        <el-form-item label="凭据"><el-input v-model="payment.reference" /></el-form-item>
        <el-form-item label="备注"><el-input v-model="payment.note" /></el-form-item>
        <el-form-item label="账单分配">
          <div class="allocations">
            <div v-for="(row,index) in payment.allocations" :key="index" class="allocation" :class="{invalid:!!allocationError(row,index)}">
              <el-select v-model="row.billId" filterable placeholder="选择账单"><el-option v-for="bill in payableBills" :key="bill.id" :label="`${bill.no} · ${bill.unitName}（未缴 ${bill.unpaidAmount}）`" :value="bill.id" /></el-select>
              <el-input-number v-model="row.amount" :min="0.01" :precision="2" />
              <el-button class="allocation-remove" link type="danger" @click="removeAllocation(index)">移除</el-button>
              <span v-if="allocationError(row,index)" class="allocation-error">{{ allocationError(row,index) }}</span>
            </div>
            <el-button link type="primary" @click="addAllocation">添加账单</el-button>
            <el-alert :type="allocationValid ? 'success' : 'warning'" :title="`已分配 ${allocationTotalText} / 收款 ${paymentAmountText}`" :closable="false" />
          </div>
        </el-form-item>
      </el-form>
      <template #footer><el-button @click="paymentVisible=false">取消</el-button><el-button type="primary" :disabled="!allocationValid" @click="submitPayment">确认登记</el-button></template>
    </el-dialog>
    <el-dialog v-model="adjustmentVisible" title="冲销/更正" width="min(480px, calc(100vw - var(--spacing-8)))">
      <el-form class="adjustment-form" label-position="top">
        <el-form-item label="类型"><el-radio-group v-model="adjustment.type"><el-radio value="REVERSAL">冲销</el-radio><el-radio value="CORRECTION">更正</el-radio></el-radio-group></el-form-item>
        <el-form-item label="金额"><el-input-number v-model="adjustment.amount" :min="0.01" :precision="2" /></el-form-item>
        <el-form-item label="原因"><el-input v-model="adjustment.reason" type="textarea" /></el-form-item>
      </el-form>
      <template #footer><el-button @click="adjustmentVisible=false">取消</el-button><el-button type="primary" @click="submitAdjustment">提交</el-button></template>
    </el-dialog>
  </section>
</template>

<style scoped>
.bills-page {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-6);
}

.page-heading h1 {
  margin: var(--spacing-1) 0 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h1);
  line-height: var(--line-height-heading);
}

.page-heading p {
  margin: var(--spacing-2) 0 0;
  color: var(--color-text-secondary);
}

.page-kicker {
  color: var(--color-brand-600);
  font-size: var(--font-size-secondary);
  font-weight: 800;
}

.page-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: var(--spacing-4);
  padding: var(--spacing-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-surface);
}

.filters {
  display: flex;
  flex-wrap: wrap;
  gap: var(--spacing-2);
  min-width: 0;
}

.filter-item {
  width: 140px;
}

.filter-unit {
  width: 180px;
}

.filter-date {
  width: 180px;
}

.table-wrap {
  min-width: 0;
  overflow-x: auto;
}

.pager {
  justify-content: flex-end;
}

.detail-section-title {
  margin: var(--spacing-6) 0 var(--spacing-3);
  color: var(--color-text-primary);
  font-size: var(--font-size-h3);
  line-height: var(--line-height-heading);
}

.cancel-detail {
  margin-top: var(--spacing-4);
}

.record {
  margin-bottom: var(--spacing-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
}

.record :deep(.el-card__body) {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: var(--spacing-3);
}

.payment-form :deep(.el-input-number),
.payment-form :deep(.el-date-editor),
.payment-form :deep(.el-select),
.adjustment-form :deep(.el-input-number) {
  width: 100%;
}

.allocations {
  display: grid;
  gap: var(--spacing-3);
  width: 100%;
  min-width: 0;
}

.allocation {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(8rem, 10rem) auto;
  align-items: start;
  gap: var(--spacing-2);
  min-width: 0;
}

.allocation.invalid :deep(.el-input__wrapper),
.allocation.invalid :deep(.el-select__wrapper) {
  outline: 1px solid var(--color-danger);
  outline-offset: -1px;
}

.allocation-error {
  grid-column: 1 / -1;
  color: var(--color-danger-text);
  font-size: var(--font-size-secondary);
}

@media (max-width: 767px) {
  .bills-page {
    gap: var(--spacing-4);
  }

  .page-heading h1 {
    font-size: var(--font-size-h2);
  }

  .page-toolbar,
  .filters {
    align-items: stretch;
    flex-direction: column;
  }

  .filter-item,
  .filter-unit,
  .filter-date,
  .page-toolbar > .el-button {
    width: 100%;
  }

  .pager {
    justify-content: center;
  }

  .allocation {
    grid-template-columns: 1fr;
  }

  .allocation-remove {
    justify-self: start;
  }

  .allocation-error {
    grid-column: auto;
  }

  .record :deep(.el-card__body) {
    align-items: flex-start;
    flex-direction: column;
  }
}
</style>
