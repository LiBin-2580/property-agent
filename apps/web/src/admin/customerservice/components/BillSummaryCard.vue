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
      <div class="card-heading">
        <div>
          <span class="card-kicker">客服可见 · 脱敏摘要</span>
          <h2 class="card-title">账单摘要</h2>
        </div>
        <span class="privacy-note">不含支付凭据</span>
      </div>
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
  border: 1px solid var(--color-ai-100);
  border-radius: var(--radius-md);
  background: var(--color-ai-50);
}

.bill-summary-card :deep(.el-card__header),
.bill-summary-card :deep(.el-card__body) {
  background: var(--color-ai-50);
}

.card-heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--spacing-4);
}

.card-kicker {
  color: var(--color-ai-600);
  font-size: var(--font-size-secondary);
  font-weight: 800;
  letter-spacing: 0.02em;
}

.card-title {
  margin: var(--spacing-1) 0 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h3);
  line-height: var(--line-height-heading);
}

.privacy-note {
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
  line-height: var(--line-height-secondary);
  text-align: right;
}

.summary-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--spacing-3);
}

.summary-item {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: var(--spacing-1);
  padding: var(--spacing-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  background: var(--color-surface);
}

.summary-item.highlight {
  border-color: var(--color-warning);
  background: var(--color-warning-soft);
}

.item-label {
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
}

.item-value {
  min-width: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-body);
  line-height: var(--line-height-body);
  overflow-wrap: anywhere;
}

.item-value.amount {
  font-weight: 700;
}

.item-value.unpaid {
  color: var(--color-warning-text);
  font-size: var(--font-size-h3);
  font-weight: 700;
}

@media (max-width: 767px) {
  .card-heading {
    flex-direction: column;
    gap: var(--spacing-1);
  }

  .privacy-note {
    text-align: left;
  }

  .summary-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 480px) {
  .summary-grid {
    grid-template-columns: 1fr;
  }
}
</style>
