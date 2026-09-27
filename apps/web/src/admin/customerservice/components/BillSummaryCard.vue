<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { getCustomerServiceBillSummary, type CustomerServiceBillSummary } from '@property-agent/api-client'
import { errorMessage } from '@/shared/api/errors'
import {
  BILL_STATUS_TEXT,
  BILL_STATUS_TAG,
  FEE_TYPE_TEXT,
  formatMoney,
  formatPeriod,
  placeholder,
} from './billSummary'

const props = defineProps<{
  billId: string
}>()

const loading = ref(false)
const bill = ref<CustomerServiceBillSummary | null>(null)
const error = ref('')

async function load() {
  loading.value = true
  error.value = ''
  try {
    const { data } = await getCustomerServiceBillSummary({ path: { billId: props.billId } })
    bill.value = data ?? null
  } catch (err) {
    error.value = errorMessage(err, '加载账单摘要失败')
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<template>
  <el-card v-loading="loading" class="bill-summary-card" shadow="never">
    <template #header>
      <span class="card-title">账单摘要</span>
    </template>

    <template v-if="error">
      <el-result icon="error" title="加载失败" :sub-title="error">
        <template #extra>
          <el-button type="primary" @click="load">重试</el-button>
        </template>
      </el-result>
    </template>

    <template v-else-if="bill">
      <div class="summary-grid">
        <div class="summary-item">
          <span class="item-label">费用类型</span>
          <span class="item-value">{{ FEE_TYPE_TEXT[bill.feeType] ?? bill.feeType }}</span>
        </div>
        <div class="summary-item">
          <span class="item-label">账期</span>
          <span class="item-value">{{ formatPeriod(bill.periodStart, bill.periodEnd) }}</span>
        </div>
        <div class="summary-item">
          <span class="item-label">应缴</span>
          <span class="item-value amount">{{ formatMoney(bill.amount) }}</span>
        </div>
        <div class="summary-item">
          <span class="item-label">已缴</span>
          <span class="item-value">{{ formatMoney(bill.paidAmount) }}</span>
        </div>
        <div class="summary-item highlight">
          <span class="item-label">未缴</span>
          <span class="item-value unpaid">{{ formatMoney(bill.unpaidAmount) }}</span>
        </div>
        <div class="summary-item">
          <span class="item-label">到期日</span>
          <span class="item-value">{{ bill.dueDate ?? '—' }}</span>
        </div>
        <div class="summary-item">
          <span class="item-label">欠费时长</span>
          <span class="item-value">{{ bill.arrearsDays != null ? `${bill.arrearsDays} 天` : '—' }}</span>
        </div>
        <div class="summary-item">
          <span class="item-label">状态</span>
          <el-tag :type="BILL_STATUS_TAG[bill.status] ?? 'info'" size="small">
            {{ BILL_STATUS_TEXT[bill.status] ?? bill.status }}
          </el-tag>
        </div>
        <div class="summary-item">
          <span class="item-label">缴费承诺</span>
          <span class="item-value">{{ placeholder() }}</span>
        </div>
        <div class="summary-item">
          <span class="item-label">服务争议</span>
          <span class="item-value">{{ placeholder() }}</span>
        </div>
      </div>
    </template>

    <el-empty v-else description="暂无账单数据" />
  </el-card>
</template>

<style scoped>
.bill-summary-card {
  margin-bottom: var(--spacing-4);
}

.card-title {
  font-weight: 600;
  font-size: var(--font-size-body);
}

.summary-grid {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: var(--spacing-2);
}

.summary-item {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-1);
}

.item-label {
  font-size: var(--font-size-secondary);
  color: var(--color-text-secondary);
}

.item-value {
  font-size: var(--font-size-body);
}

.item-value.amount {
  font-weight: 600;
}

.item-value.unpaid {
  font-weight: 600;
  font-size: var(--font-size-h2);
  color: var(--color-danger-text);
}
</style>
