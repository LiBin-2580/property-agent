<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { listWorkOrders, type WorkOrderResponse, type WorkOrderRisk, type WorkOrderStatus } from '@property-agent/api-client'
import { errorMessage } from '@/shared/api/errors'
const router = useRouter()
const loading = ref(false), items = ref<WorkOrderResponse[]>([]), total = ref(0), page = ref(1)
const filters = ref({ status: '', riskLevel: '', buildingId: '', keyword: '' })
const statuses = ['PENDING_INFO','PENDING_ASSIGNMENT','PENDING_ACCEPTANCE','IN_PROGRESS','PENDING_INSPECTION','CLOSED','CANCELLED','REJECTED']
function statusTagType(status: string): 'success' | 'info' | 'warning' | 'danger' | undefined {
  if (status === 'CLOSED') return 'success'
  if (status === 'CANCELLED' || status === 'REJECTED') return 'info'
  if (status === 'PENDING_INSPECTION' || status === 'PENDING_ACCEPTANCE') return 'warning'
  return undefined
}
async function load() { loading.value = true; try { const { data } = await listWorkOrders({ query: { ...filters.value, status: (filters.value.status || undefined) as WorkOrderStatus | undefined, riskLevel: (filters.value.riskLevel || undefined) as WorkOrderRisk | undefined, buildingId: filters.value.buildingId || undefined, keyword: filters.value.keyword || undefined, offset: (page.value - 1) * 20, limit: 20 } }); if (data) { items.value = data.items; total.value = data.total } } catch (error) { ElMessage.error(errorMessage(error, '加载工单失败')) } finally { loading.value = false } }
onMounted(load)
</script>
<template>
  <section class="work-orders">
    <header class="page-heading">
      <div>
        <span class="page-kicker">服务运营 · 工单</span>
        <h1 class="page-title">工单管理</h1>
        <p class="page-description">按状态、风险、楼栋和工单号、房屋或业主关键词筛选。</p>
      </div>
    </header>

    <div class="page-toolbar">
      <el-form class="filter-form" label-position="top" @submit.prevent="load">
        <el-form-item label="业务状态" class="filter-field">
          <el-select v-model="filters.status" clearable placeholder="全部状态" @change="load">
            <el-option
              v-for="status in statuses"
              :key="status"
              :label="status === 'PENDING_INFO' ? '待补充信息' : status === 'PENDING_ASSIGNMENT' ? '待派单' : status === 'PENDING_ACCEPTANCE' ? '待接单' : status === 'IN_PROGRESS' ? '处理中' : status === 'PENDING_INSPECTION' ? '待验收' : status === 'CLOSED' ? '已关闭' : status === 'CANCELLED' ? '已取消' : '已驳回'"
              :value="status"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="风险等级" class="filter-field">
          <el-select v-model="filters.riskLevel" clearable placeholder="全部风险">
            <el-option label="普通" value="NORMAL" />
            <el-option label="紧急" value="EMERGENCY" />
            <el-option label="L3 高风险" value="L3_RISK" />
          </el-select>
        </el-form-item>
        <el-form-item label="楼栋" class="filter-field filter-field--building">
          <el-input v-model="filters.buildingId" placeholder="输入楼栋 ID" clearable />
        </el-form-item>
        <el-form-item label="关键词" class="filter-field filter-field--keyword">
          <el-input v-model="filters.keyword" placeholder="工单号 / 房屋 / 业主" clearable @keyup.enter="load" />
        </el-form-item>
        <el-form-item class="filter-action">
          <el-button type="primary" @click="page=1;load()">查询工单</el-button>
        </el-form-item>
      </el-form>
    </div>

    <div class="table-wrap">
      <el-table v-loading="loading" :data="items" border stripe class="work-order-table">
        <el-table-column prop="no" label="工单号" min-width="180" show-overflow-tooltip />
        <el-table-column prop="unitName" label="房屋" min-width="120" show-overflow-tooltip />
        <el-table-column prop="ownerName" label="业主" min-width="110" show-overflow-tooltip />
        <el-table-column prop="description" label="问题" min-width="220" show-overflow-tooltip />
        <el-table-column label="业务状态" width="132" fixed="right">
          <template #default="{ row }">
            <el-tag :type="statusTagType(row.status)" size="small">
              {{ row.status === 'PENDING_INFO' ? '待补充信息' : row.status === 'PENDING_ASSIGNMENT' ? '待派单' : row.status === 'PENDING_ACCEPTANCE' ? '待接单' : row.status === 'IN_PROGRESS' ? '处理中' : row.status === 'PENDING_INSPECTION' ? '待验收' : row.status === 'CLOSED' ? '已关闭' : row.status === 'CANCELLED' ? '已取消' : row.status === 'REJECTED' ? '已驳回' : row.status }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="风险" width="120">
          <template #default="{ row }">
            <span class="risk-text" :class="{ 'risk-text--high': row.riskLevel === 'L3_RISK', 'risk-text--urgent': row.riskLevel === 'EMERGENCY' }">
              {{ row.riskLevel === 'L3_RISK' ? 'L3 高风险' : row.riskLevel === 'EMERGENCY' ? '紧急' : row.riskLevel === 'NORMAL' ? '普通' : row.riskLevel }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="90" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="router.push({ name:'admin-workorder-detail', params:{ workOrderId: row.id } })">查看详情</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <el-empty v-if="!loading&&!items.length" description="暂无工单" />
    <el-pagination v-model:current-page="page" :page-size="20" :total="total" layout="total,prev,pager,next" class="pager" @current-change="load" />
  </section>
</template>

<style scoped>
.work-orders {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-6);
}

.page-heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--spacing-4);
}

.page-kicker {
  color: var(--color-ai-600);
  font-size: var(--font-size-secondary);
  font-weight: 800;
  letter-spacing: 0.02em;
}

.page-title {
  margin: var(--spacing-1) 0 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h1);
  line-height: var(--line-height-heading);
}

.page-description {
  margin: var(--spacing-2) 0 0;
  color: var(--color-text-secondary);
  line-height: var(--line-height-body);
}

.page-toolbar {
  padding: var(--spacing-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-surface);
}

.filter-form {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-end;
  gap: var(--spacing-3);
}

.filter-form :deep(.el-form-item) {
  margin-bottom: 0;
}

.filter-field {
  width: 180px;
}

.filter-field--building {
  width: 160px;
}

.filter-field--keyword {
  flex: 1 1 240px;
  min-width: 220px;
}

.filter-action {
  margin-left: auto;
}

.table-wrap {
  min-width: 0;
  overflow-x: auto;
}

.work-order-table {
  min-width: 860px;
}

.risk-text {
  color: var(--color-text-regular);
  font-size: var(--font-size-secondary);
}

.risk-text--urgent {
  color: var(--color-warning-text);
  font-weight: 700;
}

.risk-text--high {
  color: var(--color-danger-text);
  font-weight: 700;
}

.pager {
  align-self: flex-end;
}

@media (max-width: 767px) {
  .work-orders {
    gap: var(--spacing-4);
  }

  .page-title {
    font-size: var(--font-size-h2);
  }

  .page-toolbar {
    padding: var(--spacing-3);
  }

  .filter-form {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .filter-field,
  .filter-field--building,
  .filter-field--keyword {
    width: auto;
    min-width: 0;
  }

  .filter-field--keyword,
  .filter-action {
    grid-column: 1 / -1;
  }

  .filter-action {
    margin-left: 0;
  }

  .filter-action :deep(.el-button) {
    width: 100%;
  }

  .pager {
    align-self: center;
  }
}
</style>
