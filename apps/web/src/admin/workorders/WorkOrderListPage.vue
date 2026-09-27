<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { listWorkOrders, type WorkOrderResponse, type WorkOrderRisk, type WorkOrderStatus } from '@property-agent/api-client'
import { errorMessage } from '@/shared/api/errors'
import PrototypeStatGrid from '@/admin/components/PrototypeStatGrid.vue'
const router = useRouter()
const loading = ref(false), statsLoaded = ref(false), items = ref<WorkOrderResponse[]>([]), total = ref(0), page = ref(1)
const filters = ref({ status: '', riskLevel: '', buildingId: '', keyword: '' })
const statuses = ['PENDING_INFO','PENDING_ASSIGNMENT','PENDING_ACCEPTANCE','IN_PROGRESS','PENDING_INSPECTION','CLOSED','CANCELLED','REJECTED']
const summaryStats = computed(() => [
  { label: '工单总数', value: statsLoaded.value ? total.value : '—', note: '当前筛选结果', tone: 'brand' as const, icon: 'document' as const },
  { label: '处理中', value: statsLoaded.value ? items.value.filter((item) => item.status === 'IN_PROGRESS').length : '—', note: '本页工单', tone: 'warning' as const, icon: 'clock' as const },
  { label: '待验收', value: statsLoaded.value ? items.value.filter((item) => item.status === 'PENDING_INSPECTION').length : '—', note: '本页工单', tone: 'danger' as const, icon: 'alert' as const },
  { label: '已关闭', value: statsLoaded.value ? items.value.filter((item) => item.status === 'CLOSED').length : '—', note: '本页工单', tone: 'success' as const, icon: 'chart' as const },
])
const riskOrders = computed(() => items.value.filter((item) => item.riskLevel !== 'NORMAL').slice(0, 4))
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
async function load() { loading.value = true; statsLoaded.value = false; try { const { data } = await listWorkOrders({ query: { ...filters.value, status: (filters.value.status || undefined) as WorkOrderStatus | undefined, riskLevel: (filters.value.riskLevel || undefined) as WorkOrderRisk | undefined, buildingId: filters.value.buildingId || undefined, keyword: filters.value.keyword || undefined, offset: (page.value - 1) * 20, limit: 20 } }); if (data) { items.value = data.items; total.value = data.total; statsLoaded.value = true } } catch (error) { ElMessage.error(errorMessage(error, '加载工单失败')) } finally { loading.value = false } }
onMounted(load)
</script>
<template>
  <section class="work-orders">
    <header class="page-heading">
      <div>
        <p class="page-path">报修管理 / 工单管理</p>
        <h1>工单管理</h1>
        <p>统一跟踪报修、投诉、服务等各类工单，提升处理效率与业主满意度。</p>
      </div>
    </header>
    <div class="workorder-content">
      <div class="workorder-main">
        <PrototypeStatGrid :items="summaryStats" />
        <section class="workorder-panel" aria-labelledby="workorder-list-title">
          <h2 id="workorder-list-title">工单列表</h2>
          <el-form inline @submit.prevent="page=1;load()">
            <el-select v-model="filters.status" class="short-filter" clearable placeholder="状态" @change="page=1;load()">
              <el-option v-for="status in statuses" :key="status" :label="statusText(status)" :value="status" />
            </el-select>
            <el-select v-model="filters.riskLevel" class="short-filter" clearable placeholder="风险">
              <el-option label="普通" value="NORMAL" />
              <el-option label="紧急" value="EMERGENCY" />
              <el-option label="L3 高风险" value="L3_RISK" />
            </el-select>
            <el-input v-model="filters.buildingId" class="short-filter" placeholder="楼栋 ID" clearable />
            <el-input v-model="filters.keyword" class="keyword-filter" placeholder="工单号/房屋/业主" clearable @keyup.enter="page=1;load()" />
            <el-button type="primary" @click="page=1;load()">查询</el-button>
          </el-form>
          <el-table v-loading="loading" :data="items" border>
            <el-table-column prop="no" label="工单号" min-width="180" />
            <el-table-column prop="unitName" label="房屋" />
            <el-table-column prop="ownerName" label="业主" />
            <el-table-column prop="description" label="问题" min-width="220" />
            <el-table-column label="状态" width="160">
              <template #default="{ row }"><el-tag :type="statusTagType(row.status)" size="small">{{ statusText(row.status) }}</el-tag></template>
            </el-table-column>
            <el-table-column label="风险"><template #default="{ row }">{{ riskText(row.riskLevel) }}</template></el-table-column>
            <el-table-column label="操作" width="90">
              <template #default="{ row }"><el-button link type="primary" @click="router.push({ name:'admin-workorder-detail', params:{ workOrderId: row.id } })">详情</el-button></template>
            </el-table-column>
          </el-table>
          <el-empty v-if="!loading&&!items.length" description="暂无工单" />
          <el-pagination v-model:current-page="page" :page-size="20" :total="total" layout="total,prev,pager,next" @current-change="load" />
        </section>
      </div>
      <aside class="workorder-aside">
        <section class="workorder-panel" aria-labelledby="risk-reminder-title">
          <div class="panel-heading">
            <h2 id="risk-reminder-title">风险工单提醒</h2>
            <span class="panel-caption">{{ statsLoaded ? riskOrders.length : '—' }} 项</span>
          </div>
          <p class="panel-caption">当前筛选页 · 紧急与 L3 高风险</p>
          <p v-if="loading" class="panel-empty">正在加载当前筛选结果…</p>
          <p v-else-if="!riskOrders.length" class="panel-empty">当前页没有紧急或 L3 高风险工单。</p>
          <ul v-else class="risk-list">
            <li v-for="order in riskOrders" :key="order.id">
              <strong>{{ order.no || order.id }}</strong>
              <span>{{ riskText(order.riskLevel) }} · {{ statusText(order.status) }}</span>
              <el-button link type="primary" @click="router.push({ name:'admin-workorder-detail', params:{ workOrderId: order.id } })">查看详情</el-button>
            </li>
          </ul>
        </section>
        <section class="workorder-panel trend-panel" aria-labelledby="workorder-trend-title">
          <div class="panel-heading"><h2 id="workorder-trend-title">工单趋势</h2></div>
          <div class="unavailable-state">
            <span aria-hidden="true">⌁</span>
            <p>趋势数据暂不可用</p>
            <small>当前接口没有工单按日状态汇总。</small>
          </div>
        </section>
      </aside>
    </div>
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
.workorder-content { display: grid; grid-template-columns: minmax(0, 2.2fr) minmax(280px, 0.9fr); align-items: start; gap: var(--spacing-3); min-width: 0; }
.workorder-main, .workorder-aside { display: grid; gap: var(--spacing-3); min-width: 0; }
.workorder-panel { min-width: 0; padding: var(--spacing-4); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-surface); box-shadow: var(--shadow-sm); }
.workorder-panel h2 { font-size: var(--font-size-h3); }
.panel-heading { display: flex; align-items: center; justify-content: space-between; gap: var(--spacing-3); padding-bottom: var(--spacing-3); border-bottom: 1px solid var(--color-border); }
.panel-heading h2 { margin: 0; }
.workorder-panel .el-form { display: flex; flex-wrap: wrap; gap: var(--spacing-2); margin: var(--spacing-4) 0; }
.short-filter { width: 160px; }
.keyword-filter { width: 200px; }
.panel-caption, .panel-empty, .risk-list span { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.panel-empty { margin-top: var(--spacing-4); }
.risk-list { display: grid; gap: var(--spacing-3); margin: var(--spacing-4) 0 0; padding: 0; list-style: none; }
.risk-list li { display: grid; justify-items: start; gap: var(--spacing-1); padding-bottom: var(--spacing-3); border-bottom: 1px solid var(--color-border); }
.unavailable-state { display: flex; min-height: 140px; flex-direction: column; align-items: center; justify-content: center; text-align: center; }
.unavailable-state > span { color: var(--color-text-placeholder); font-size: 26px; line-height: 1; }
.unavailable-state p { margin: var(--spacing-2) 0 var(--spacing-1); color: var(--color-text-regular); font-size: var(--font-size-body); }
.unavailable-state small { max-width: 240px; color: var(--color-text-secondary); font-size: var(--font-size-secondary); line-height: var(--line-height-secondary); }
@media (max-width: 1100px) { .workorder-content { grid-template-columns: minmax(0, 1fr); } .workorder-aside { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
@media (max-width: 700px) { .workorder-aside { grid-template-columns: minmax(0, 1fr); } }
</style>
