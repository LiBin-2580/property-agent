<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { listWorkOrders, type WorkOrderResponse, type WorkOrderRisk, type WorkOrderStatus } from '@property-agent/api-client'
import { errorMessage } from '@/shared/api/errors'
import PrototypeStatGrid from '@/admin/components/PrototypeStatGrid.vue'
const router = useRouter()
const loading = ref(false), items = ref<WorkOrderResponse[]>([]), total = ref(0), page = ref(1)
const filters = ref({ status: '', riskLevel: '', buildingId: '', keyword: '' })
const statuses = ['PENDING_INFO','PENDING_ASSIGNMENT','PENDING_ACCEPTANCE','IN_PROGRESS','PENDING_INSPECTION','CLOSED','CANCELLED','REJECTED']
const summaryStats = computed(() => [
  { label: '工单总数', value: total.value, note: '当前筛选结果', tone: 'brand' as const, icon: 'document' as const },
  { label: '处理中', value: items.value.filter((item) => item.status === 'IN_PROGRESS').length, note: '本页工单', tone: 'warning' as const, icon: 'clock' as const },
  { label: '待验收', value: items.value.filter((item) => item.status === 'PENDING_INSPECTION').length, note: '本页工单', tone: 'danger' as const, icon: 'alert' as const },
  { label: '已关闭', value: items.value.filter((item) => item.status === 'CLOSED').length, note: '本页工单', tone: 'success' as const, icon: 'chart' as const },
])
function statusTagType(status: string): 'success' | 'info' | 'warning' | 'danger' | undefined {
  if (status === 'CLOSED') return 'success'
  if (status === 'CANCELLED' || status === 'REJECTED') return 'info'
  if (status === 'PENDING_INSPECTION' || status === 'PENDING_ACCEPTANCE') return 'warning'
  return undefined
}
function statusText(status: string): string {
  return ({ PENDING_INFO: '待补充信息', PENDING_ASSIGNMENT: '待派单', PENDING_ACCEPTANCE: '待接单', IN_PROGRESS: '处理中', PENDING_INSPECTION: '待验收', CLOSED: '已关闭', CANCELLED: '已取消', REJECTED: '已驳回' } as Record<string, string>)[status] || status
}
function riskText(risk: string): string {
  return ({ NORMAL: '普通', EMERGENCY: '紧急', L3_RISK: 'L3 高风险' } as Record<string, string>)[risk] || risk
}
async function load() { loading.value = true; try { const { data } = await listWorkOrders({ query: { ...filters.value, status: (filters.value.status || undefined) as WorkOrderStatus | undefined, riskLevel: (filters.value.riskLevel || undefined) as WorkOrderRisk | undefined, buildingId: filters.value.buildingId || undefined, keyword: filters.value.keyword || undefined, offset: (page.value - 1) * 20, limit: 20 } }); if (data) { items.value = data.items; total.value = data.total } } catch (error) { ElMessage.error(errorMessage(error, '加载工单失败')) } finally { loading.value = false } }
onMounted(load)
</script>
<template>
  <section class="work-orders">
    <header class="page-heading"><div><p class="page-path">报修管理 / 工单管理</p><h1>工单管理</h1><p>按状态、风险、楼栋和工单号/房屋/业主关键词筛选。</p></div></header>
    <PrototypeStatGrid :items="summaryStats" />
    <el-form inline @submit.prevent="load"><el-select v-model="filters.status" clearable placeholder="状态" @change="load"><el-option v-for="status in statuses" :key="status" :label="statusText(status)" :value="status" /></el-select><el-select v-model="filters.riskLevel" clearable placeholder="风险"><el-option label="普通" value="NORMAL" /><el-option label="紧急" value="EMERGENCY" /><el-option label="L3 高风险" value="L3_RISK" /></el-select><el-input v-model="filters.buildingId" placeholder="楼栋 ID" clearable /><el-input v-model="filters.keyword" placeholder="工单号/房屋/业主" clearable @keyup.enter="load" /><el-button type="primary" @click="page=1;load()">查询</el-button></el-form><el-table v-loading="loading" :data="items" border><el-table-column prop="no" label="工单号" min-width="180" /><el-table-column prop="unitName" label="房屋" /><el-table-column prop="ownerName" label="业主" /><el-table-column prop="description" label="问题" min-width="220" /><el-table-column label="状态" width="160"><template #default="{ row }"><el-tag :type="statusTagType(row.status)" size="small">{{ statusText(row.status) }}</el-tag></template></el-table-column><el-table-column label="风险"><template #default="{ row }">{{ riskText(row.riskLevel) }}</template></el-table-column><el-table-column label="操作" width="90"><template #default="{ row }"><el-button link type="primary" @click="router.push({ name:'admin-workorder-detail', params:{ workOrderId: row.id } })">详情</el-button></template></el-table-column></el-table><el-empty v-if="!loading&&!items.length" description="暂无工单" /><el-pagination v-model:current-page="page" :page-size="20" :total="total" layout="total,prev,pager,next" @current-change="load" />
  </section>
</template>
<style scoped>
.work-orders { display: grid; gap: var(--spacing-4); }
.page-heading { display: flex; align-items: flex-start; justify-content: space-between; gap: var(--spacing-4); }
header { display: flex; justify-content: space-between; }
h1 { margin: var(--spacing-1) 0; color: var(--color-text-primary); font-size: var(--font-size-h1); line-height: var(--line-height-h1); }
h2 { margin: 0; color: var(--color-text-primary); font-size: var(--font-size-h2); line-height: var(--line-height-h2); }
p { margin: var(--spacing-1) 0 0; color: var(--color-text-secondary); }
.page-path { font-size: var(--font-size-secondary); }
.el-form { margin: 0; }
</style>
