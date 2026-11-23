<script setup lang="ts">
import { onUnmounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { listStaffFinancePayers, listStaffFinancePayerBills } from '@property-agent/api-client'
import { errorMessage, problemStatus, requireApiData } from '@/shared/api/errors'
import { financeReadOptions, goToSelectedBill, hasCurrentFinanceSession, type FinanceBillAccess } from './financeBillNavigation'

const props = defineProps<{ turnId: string; access: FinanceBillAccess }>()
const emit = defineEmits<{ revalidate: [] }>()
const router = useRouter()
type PayerPage = NonNullable<Awaited<ReturnType<typeof listStaffFinancePayers>>['data']>
type BillsPage = NonNullable<Awaited<ReturnType<typeof listStaffFinancePayerBills>>['data']>
type Payer = PayerPage['items'][number]
type Choice = BillsPage['items'][number]
const limit = 10
const expanded = ref(false)
const payers = ref<PayerPage>()
const payer = ref<Payer>()
const bills = ref<BillsPage>()
const busy = ref(false)
const error = ref('')
let active: InstanceType<typeof window.AbortController> | undefined
type ReadSignal = InstanceType<typeof window.AbortSignal>

function reset() {
  active?.abort()
  active = undefined
  busy.value = false
  error.value = ''
  payers.value = undefined
  payer.value = undefined
  bills.value = undefined
}

function begin() {
  active?.abort()
  active = new window.AbortController()
  busy.value = true
  error.value = ''
  return active.signal
}

async function current(signal: ReadSignal) {
  if (signal.aborted) return false
  try {
    if (await hasCurrentFinanceSession(props.access, signal)) return true
  } catch { /* Re-authenticate the page before showing either list. */ }
  if (!signal.aborted) { reset(); emit('revalidate') }
  return false
}

function failed(err: unknown, signal: ReadSignal) {
  if (signal.aborted) return
  const status = problemStatus(err)
  if (status === 401 || status === 403) { reset(); emit('revalidate'); return }
  if (status === 404 || status === 409) {
    reset()
    error.value = '原查询或选择已变更，请重新读取责任人。'
  } else {
    error.value = errorMessage(err, '暂时无法读取，请重新读取责任人。')
  }
}

async function loadPayers(offset = 0) {
  reset()
  const signal = begin()
  try {
    const result = requireApiData(await listStaffFinancePayers({
      ...financeReadOptions(props.access, signal), path: { turnId: props.turnId }, body: { offset, limit },
    }), '读取缴费责任人失败。')
    if (await current(signal)) payers.value = result
  } catch (err) { failed(err, signal) }
  finally { if (!signal.aborted) busy.value = false }
}

async function loadBills(row: Payer, offset = 0) {
  const signal = begin()
  payer.value = row
  bills.value = undefined
  try {
    const result = requireApiData(await listStaffFinancePayerBills({
      ...financeReadOptions(props.access, signal), path: { turnId: props.turnId },
      body: { payerGroupRef: row.payerGroupRef, offset, limit },
    }), '读取责任人账单失败。')
    if (await current(signal)) bills.value = result
  } catch (err) { failed(err, signal) }
  finally { if (!signal.aborted) busy.value = false }
}

function toggle() {
  expanded.value = !expanded.value
  if (expanded.value) void loadPayers()
  else reset()
}

function select(row: Payer) {
  if (payer.value?.payerGroupRef !== row.payerGroupRef) { void loadBills(row); return }
  active?.abort()
  busy.value = false
  error.value = ''
  payer.value = undefined
  bills.value = undefined
}

async function openBill(choice: Choice) {
  const signal = begin()
  try {
    await goToSelectedBill(router, { ...props.access, turnId: props.turnId, billChoiceRef: choice.billChoiceRef })
  } catch (err) { failed(err, signal) }
  finally { if (!signal.aborted) busy.value = false }
}

watch(() => [props.access.scope, props.access.session, props.turnId], () => { reset(); expanded.value = false }, {flush:'sync'})
onUnmounted(reset)
</script>

<template>
  <div class="drill">
    <button type="button" class="toggle" :aria-expanded="expanded" @click="toggle">
      {{ expanded ? '收起缴费责任人' : '查看缴费责任人' }}
    </button>
    <template v-if="expanded">
      <div v-if="payers" class="payer-list" role="region" aria-label="缴费责任人">
        <p v-if="!payers.items.length">当前筛选下没有可识别的缴费责任人。</p>
        <table v-else>
          <thead><tr><th scope="col">缴费责任人</th><th scope="col" class="number">账单</th><th scope="col" class="number">未收（元）</th></tr></thead>
          <tbody>
            <tr v-for="row in payers.items" :key="row.payerGroupRef">
              <td>
                <button type="button" class="link" :aria-expanded="payer?.payerGroupRef === row.payerGroupRef" @click="select(row)">{{ row.payerName || '未记姓名' }}</button>
                <span v-if="row.unitHint" class="unit">{{ row.unitHint }}</span>
              </td>
              <td class="number">{{ row.bills }}</td><td class="number">{{ row.amount }}</td>
            </tr>
          </tbody>
        </table>
        <nav v-if="payers.total > limit || payers.offset" class="pager" aria-label="责任人分页">
          <button type="button" :disabled="busy || !payers.offset" @click="loadPayers(payers.offset-limit)">上一页责任人</button>
          <span>共 {{ payers.total }} 人</span>
          <button type="button" :disabled="busy || payers.offset+limit>=payers.total" @click="loadPayers(payers.offset+limit)">下一页责任人</button>
        </nav>
      </div>
      <section v-if="payer" class="choices" :aria-label="(payer.payerName || '该责任人')+'的账单'">
        <h3>{{ payer.payerName || '该责任人' }}的账单</h3>
        <template v-if="bills">
          <p v-if="!bills.items.length">当前筛选下已没有匹配账单。</p>
          <ul v-else>
            <li v-for="choice in bills.items" :key="choice.billChoiceRef">
              <div class="identity">
                <strong>{{ choice.no || '未记录编号' }}</strong><span class="unit">{{ choice.unitName }}</span>
                <span class="status" :class="choice.status === 'PARTIALLY_PAID' ? 'is-partial' : 'is-unpaid'">{{ choice.status === 'PARTIALLY_PAID' ? '部分缴费' : choice.status === 'CONFIRMED_UNPAID' ? '未缴' : choice.status }}</span>
              </div>
              <div class="amount">未收 {{ choice.unpaidAmount }} 元</div>
              <button type="button" class="link" :disabled="busy" :aria-label="'查看 '+(choice.no || choice.unitName)+' 详情'" @click="openBill(choice)">查看详情</button>
              <dl class="facts">
                <div><dt>账期</dt><dd>{{ choice.periodStart }} 至 {{ choice.periodEnd }}</dd></div>
                <div><dt>到期日</dt><dd>{{ choice.dueDate }}</dd></div>
                <div><dt>应收</dt><dd>{{ choice.amount }} 元</dd></div>
                <div><dt>已付</dt><dd>{{ choice.paidAmount }} 元</dd></div>
              </dl>
            </li>
          </ul>
          <nav v-if="bills.total > limit || bills.offset" class="pager" aria-label="账单分页">
            <button type="button" :disabled="busy || !bills.offset" @click="loadBills(payer,bills.offset-limit)">上一页账单</button>
            <span>共 {{ bills.total }} 张</span>
            <button type="button" :disabled="busy || bills.offset+limit>=bills.total" @click="loadBills(payer,bills.offset+limit)">下一页账单</button>
          </nav>
        </template>
      </section>
      <p v-if="busy" role="status">正在读取…</p>
      <p v-if="error" role="alert">{{ error }} <button type="button" class="link" @click="loadPayers()">重新读取责任人</button></p>
    </template>
  </div>
</template>

<style scoped>
.drill { margin: var(--spacing-3) 0; font-size: 0.875rem; }
.drill button { font: inherit; cursor: pointer; min-height: 34px; }
.drill button:focus-visible { outline: 2px solid var(--color-brand-600); outline-offset: 2px; }
.drill button:disabled { cursor: default; opacity: 0.5; }
.toggle, .pager button {
  padding: 5px 12px;
  background: var(--color-surface);
  color: var(--color-brand-700);
  border: 1px solid var(--color-border-strong);
  border-radius: var(--radius-sm);
  font-weight: 500;
}
.toggle:hover:not(:disabled), .pager button:hover:not(:disabled) {
  background: var(--color-brand-50);
  border-color: var(--color-brand-200);
}
.link { border: 0; background: none; color: var(--color-brand-700); padding: 2px 0; font-weight: 500; }
.link:hover, .link[aria-expanded=true] { text-decoration: underline; }
.payer-list {
  margin: var(--spacing-3) 0;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  overflow-x: auto;
  background: var(--color-surface);
}
table { width: 100%; border-collapse: collapse; }
th, td { text-align: left; padding: 8px 12px; border-bottom: 1px solid var(--color-border); }
tbody tr:last-child td { border-bottom: 0; }
th { background: var(--color-surface-soft); color: var(--color-text-secondary); font-size: 0.8rem; font-weight: 600; }
.number, .amount { text-align: right; font-variant-numeric: tabular-nums; white-space: nowrap; }
.amount { font-weight: 600; color: var(--color-text-primary); }
.unit, .facts { color: var(--color-text-secondary); font-size: 0.82rem; overflow-wrap: anywhere; }
.unit { margin-left: 0.5rem; }
.status {
  display: inline-block;
  margin-left: 0.5rem;
  padding: 1px 8px;
  border-radius: var(--radius-pill);
  font-size: 0.76rem;
  font-weight: 600;
}
.status.is-partial { background: var(--color-warning-soft); color: var(--color-warning-text); }
.status.is-unpaid { background: var(--color-danger-soft); color: var(--color-danger-text); }
.choices {
  margin-top: var(--spacing-3);
  padding: var(--spacing-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  background: var(--color-surface-soft);
}
.choices h3 { font-size: 0.95rem; margin: 0 0 var(--spacing-2); color: var(--color-text-primary); }
.choices ul { padding: 0; margin: 0; list-style: none; display: flex; flex-direction: column; gap: var(--spacing-2); }
.choices li {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto auto;
  grid-template-areas: "identity amount action" "facts facts facts";
  align-items: center;
  column-gap: 16px;
  row-gap: 6px;
  padding: var(--spacing-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  background: var(--color-surface);
}
.identity { grid-area: identity; overflow-wrap: anywhere; }
.choices li .amount { grid-area: amount; }
.choices li .link { grid-area: action; justify-self: end; }
.facts { grid-area: facts; display: flex; flex-wrap: wrap; gap: 4px 16px; margin: 0; }
.facts div { display: flex; gap: 4px; }
.facts dd { margin: 0; font-variant-numeric: tabular-nums; color: var(--color-text-regular); }
.pager { display: flex; align-items: center; gap: var(--spacing-2); flex-wrap: wrap; padding: var(--spacing-2) var(--spacing-3); font-size: 0.82rem; color: var(--color-text-secondary); }
[role=alert] { color: var(--color-danger-text); }
@media (max-width: 600px) {
  .choices li { grid-template-columns: minmax(0, 1fr) auto; grid-template-areas: "identity amount" "facts facts" "action action"; }
  .facts { row-gap: 4px; }
}
</style>
