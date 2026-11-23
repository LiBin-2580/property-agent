<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue'
import { getBillTrend } from '@property-agent/api-client'
import { problemStatus, requireApiData } from '@/shared/api/errors'
import { channelShare, defaultTrendMonths, trendMoney, useBillTrend } from './billTrend'

const emit = defineEmits<{ readDenied: [error: unknown] }>()
const range = ref<string[] | null>(defaultTrendMonths())
const { data, state, error, load, dispose } = useBillTrend(async (startMonth, endMonth) => {
  const result = await getBillTrend({ query: { startMonth, endMonth } })
  return requireApiData(result, '查询失败')
}, (err) => {
  if (problemStatus(err) === 403) emit('readDenied', err)
})
const names: Record<string, string> = { CASH: '现金', BANK_TRANSFER: '银行转账', WECHAT: '微信', ALIPAY: '支付宝', OTHER: '其他' }
onMounted(() => { void load(range.value) })
onUnmounted(dispose)
</script>

<template>
  <section class="trend-panel" aria-label="账单趋势统计" :aria-busy="state === 'loading'">
    <div class="trend-heading">
      <h2>账单趋势</h2>
      <div class="trend-controls">
        <el-date-picker v-model="range" type="monthrange" value-format="YYYY-MM" start-placeholder="开始月份" end-placeholder="结束月份" aria-label="趋势统计月份范围" />
        <el-button type="primary" @click="load(range)">查询趋势</el-button>
      </div>
    </div>
    <p class="trend-note">按上海自然月展示收款；当前净额归原收款月份，随后续冲销/更正变化，并非历史月末余额。统计独立于账单列表筛选。</p>
    <p v-if="state === 'loading'" role="status">正在加载趋势统计…</p>
    <div v-else-if="state === 'error'" role="alert">
      <p>{{ error }}</p><el-button @click="load(range)">重试</el-button>
    </div>
    <template v-else-if="data">
      <p v-if="state === 'empty'" role="status">所选月份暂无登记收款，以下空月与渠道均为零。</p>
      <div class="trend-grid">
        <section aria-label="月度收款趋势">
          <h3>月度收款</h3>
          <el-table :data="data.monthlyReceipts" border>
            <el-table-column prop="month" label="月份" min-width="100" />
            <el-table-column label="原始登记" min-width="110"><template #default="{ row }">¥ {{ trendMoney(row.amounts.registeredAmount) }}</template></el-table-column>
            <el-table-column label="冲销/更正" min-width="110"><template #default="{ row }">¥ {{ trendMoney(row.amounts.adjustedAmount) }}</template></el-table-column>
            <el-table-column label="当前净额" min-width="110"><template #default="{ row }">¥ {{ trendMoney(row.amounts.netAmount) }}</template></el-table-column>
          </el-table>
        </section>
        <section aria-label="支付渠道汇总">
          <h3>支付渠道占比</h3>
          <p class="trend-note">占比按原始登记收款金额计算。</p>
          <el-table :data="data.channels" border>
            <el-table-column label="方式"><template #default="{ row }">{{ names[row.method] }}</template></el-table-column>
            <el-table-column label="原始登记" min-width="110"><template #default="{ row }">¥ {{ trendMoney(row.amounts.registeredAmount) }}</template></el-table-column>
            <el-table-column label="当前净额" min-width="110"><template #default="{ row }">¥ {{ trendMoney(row.amounts.netAmount) }}</template></el-table-column>
            <el-table-column label="占比"><template #default="{ row }">{{ channelShare(row.amounts.registeredAmount, data.totals.registeredAmount) }}</template></el-table-column>
          </el-table>
        </section>
      </div>
      <p>区间原始登记 ¥ {{ trendMoney(data.totals.registeredAmount) }}；冲销/更正 ¥ {{ trendMoney(data.totals.adjustedAmount) }}；当前净额 ¥ {{ trendMoney(data.totals.netAmount) }}</p>
      <section aria-label="独立账期收缴率汇总">
        <h3>账期收缴率 · 独立口径</h3>
        <p>账期 {{ data.collectionRate.periodStart }} 至 {{ data.collectionRate.periodEnd }}：已确认应缴 ¥ {{ trendMoney(data.collectionRate.confirmedAmount) }}，累计实缴 ¥ {{ trendMoney(data.collectionRate.collectedAmount) }}，收缴率 {{ data.collectionRate.confirmedAmount === '0' ? '无到期应缴' : data.collectionRate.rate + '%' }}。</p>
        <p class="trend-note">取消账单 ¥ {{ trendMoney(data.collectionRate.cancelledAmount ?? '0') }}、未到期账单 ¥ {{ trendMoney(data.collectionRate.notDueAmount ?? '0') }}不计入分母；该指标依据账期与当前账单余额，与按收款日期统计的金额不同。</p>
      </section>
    </template>
  </section>
</template>

<style scoped>
.trend-panel { padding: var(--spacing-4); border: 1px solid var(--color-border); border-radius: var(--radius-lg); background: var(--color-surface); }
.trend-heading, .trend-controls { display: flex; align-items: center; gap: var(--spacing-3); flex-wrap: wrap; }
.trend-heading { justify-content: space-between; }
.trend-grid { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); gap: var(--spacing-4); }
.trend-note { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
@media (max-width: 1100px) { .trend-grid { grid-template-columns: 1fr; } }
</style>
