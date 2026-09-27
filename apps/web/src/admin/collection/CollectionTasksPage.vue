<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  getCollectionTask,
  listArrears,
  listCollectionTasks,
  type ArrearsItemResponse,
  type CollectionTaskResponse,
  type CollectionTaskStatus,
} from '@property-agent/api-client'
import { errorMessage } from '@/shared/api/errors'
import PrototypeStatGrid from '@/admin/components/PrototypeStatGrid.vue'

const loading = ref(false)
const arrearsLoading = ref(false)
const tasks = ref<CollectionTaskResponse[]>([])
const arrears = ref<ArrearsItemResponse[]>([])
const total = ref(0)
const page = ref(1)
const query = reactive({ status: '' as CollectionTaskStatus | '', arrearsDaysMin: undefined as number | undefined, arrearsDaysMax: undefined as number | undefined, limit: 20 })
const detailVisible = ref(false)
const detail = ref<CollectionTaskResponse | null>(null)
const activeTab = ref('tasks')
const summaryStats = computed(() => [
  { label: '催缴任务', value: loading.value ? '—' : total.value, note: '当前筛选结果', tone: 'brand' as const, icon: 'document' as const },
  { label: '进行中', value: loading.value ? '—' : tasks.value.filter((item) => item.status === 'ACTIVE').length, note: '当前页任务', tone: 'warning' as const, icon: 'clock' as const },
  { label: '已完成', value: loading.value ? '—' : tasks.value.filter((item) => item.status === 'COMPLETED').length, note: '当前页任务', tone: 'success' as const, icon: 'chart' as const },
  { label: '欠费记录', value: arrearsLoading.value ? '—' : arrears.value.length, note: '当前已加载记录', tone: 'danger' as const, icon: 'alert' as const },
])

const STATUS_TEXT: Record<string, string> = { ACTIVE: '活跃', PAUSED: '已暂停', COMPLETED: '已完成', CANCELLED: '已取消' }
const STATUS_TAG: Record<string, 'warning' | 'primary' | 'success' | 'info'> = { ACTIVE: 'warning', PAUSED: 'primary', COMPLETED: 'success', CANCELLED: 'info' }
const STAGE_TEXT: Record<number, string> = { 0: '未开始', 1: 'DAY_1（第 1 天）', 7: 'DAY_7（第 7 天）', 15: 'DAY_15（第 15 天）', 30: 'DAY_30（第 30 天）' }

async function loadTasks() {
  loading.value = true
  try {
    const q: Record<string, unknown> = { offset: (page.value - 1) * query.limit, limit: query.limit }
    if (query.status) q.status = query.status
    const { data } = await listCollectionTasks({ query: q as { status?: CollectionTaskStatus; offset: number; limit: number } })
    if (data) { tasks.value = data.items; total.value = data.total }
  } catch (err) { ElMessage.error(errorMessage(err, '加载催缴任务失败')) } finally { loading.value = false }
}

async function loadArrears() {
  arrearsLoading.value = true
  try {
    const q: Record<string, unknown> = { offset: 0, limit: 100 }
    if (query.arrearsDaysMin !== undefined) q.arrearsDaysMin = query.arrearsDaysMin
    if (query.arrearsDaysMax !== undefined) q.arrearsDaysMax = query.arrearsDaysMax
    const { data } = await listArrears({ query: q as { offset: number; limit: number; arrearsDaysMin?: number; arrearsDaysMax?: number } })
    if (data) { arrears.value = data.items }
  } catch (err) { ElMessage.error(errorMessage(err, '加载欠费清单失败')) } finally { arrearsLoading.value = false }
}

function resetTaskFilters() {
  query.status = ''
  page.value = 1
  loadTasks()
}

async function openDetail(row: CollectionTaskResponse) {
  try {
    const { data } = await getCollectionTask({ path: { taskId: row.id } })
    detail.value = data || null
    detailVisible.value = true
  } catch (err) { ElMessage.error(errorMessage(err, '加载催缴任务详情失败')) }
}

onMounted(() => { loadTasks(); loadArrears() })
</script>

<template>
  <section class="collection-page">
    <header>
      <p class="page-path">收费管理 / 催缴管理</p>
      <h1>催缴管理</h1>
      <p>查看欠费清单和催缴任务，管理缴费承诺与服务争议。</p>
    </header>

    <PrototypeStatGrid :items="summaryStats" />

    <section class="collection-panel" aria-label="催缴任务与欠费清单">
      <div class="panel-heading"><h2>催缴任务列表</h2><span>当前筛选共 {{ total }} 条任务</span></div>
      <el-tabs v-model="activeTab">
        <el-tab-pane label="催缴任务" name="tasks">
          <div class="toolbar">
            <el-select v-model="query.status" clearable placeholder="全部状态">
              <el-option v-for="(label, key) in STATUS_TEXT" :key="key" :label="label" :value="key" />
            </el-select>
            <el-button type="primary" @click="page = 1; loadTasks()">查询</el-button>
            <el-button @click="resetTaskFilters">重置</el-button>
          </div>

          <el-table v-loading="loading" :data="tasks" border>
            <el-table-column prop="id" label="任务编号" min-width="150" show-overflow-tooltip>
              <template #default="{ row }">
                <el-button link type="primary" @click="openDetail(row as CollectionTaskResponse)">{{ row.id }}</el-button>
              </template>
            </el-table-column>
            <el-table-column prop="ownerName" label="业主" min-width="100"><template #default="{ row }">{{ row.ownerName || '—' }}</template></el-table-column>
            <el-table-column prop="unitName" label="房屋" min-width="115"><template #default="{ row }">{{ row.unitName || '—' }}</template></el-table-column>
            <el-table-column prop="billNo" label="账单编号" min-width="150"><template #default="{ row }">{{ row.billNo || row.billId }}</template></el-table-column>
            <el-table-column label="状态" width="100">
              <template #default="{ row }">
                <el-tag :type="STATUS_TAG[row.status]">{{ STATUS_TEXT[row.status] || row.status }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="nextActionAt" label="下次处理时间" min-width="155"><template #default="{ row }">{{ row.nextActionAt || '—' }}</template></el-table-column>
            <el-table-column prop="createdAt" label="创建时间" min-width="155" />
          </el-table>

          <el-pagination v-model:current-page="page" :page-size="query.limit" :total="total" layout="total,prev,pager,next" @current-change="loadTasks" />
        </el-tab-pane>

        <el-tab-pane label="欠费清单" name="arrears">
          <div class="toolbar">
            <el-input-number v-model="query.arrearsDaysMin" :min="0" placeholder="最少逾期天数" clearable />
            <el-input-number v-model="query.arrearsDaysMax" :min="0" placeholder="最多逾期天数" clearable />
            <el-button type="primary" @click="loadArrears">查询</el-button>
            <el-button @click="query.arrearsDaysMin = undefined; query.arrearsDaysMax = undefined; loadArrears()">重置</el-button>
          </div>

          <el-table :data="arrears" border>
            <el-table-column prop="ownerName" label="业主姓名" />
            <el-table-column prop="unitName" label="房屋编号" />
            <el-table-column prop="feeType" label="费用类型" width="100">
              <template #default="{ row }">
                {{ row.feeType === 'PROPERTY_FEE' ? '物业费' : '停车费' }}
              </template>
            </el-table-column>
            <el-table-column prop="unpaidAmount" label="欠费金额" width="120" />
            <el-table-column prop="dueDate" label="到期日" width="120" />
            <el-table-column prop="arrearsDays" label="逾期天数" width="100" />
          </el-table>
        </el-tab-pane>
      </el-tabs>
    </section>

    <section class="collection-support-grid" aria-label="催缴趋势与辅助信息">
      <article class="collection-support-panel">
        <div class="support-heading"><h2>回款趋势</h2><span>统计接口待接入</span></div>
        <el-empty description="当前没有回款趋势统计，待 API 提供时间序列数据" :image-size="54" />
      </article>
      <article class="collection-support-panel">
        <div class="support-heading"><h2>催缴阶段</h2><span>系统阶段枚举</span></div>
        <div v-for="[stage, label] in Object.entries(STAGE_TEXT)" :key="stage" class="stage-preview-row">
          <span>{{ label }}</span><el-tag size="small" effect="plain">DAY_{{ stage }}</el-tag>
        </div>
      </article>
      <article class="collection-support-panel">
        <div class="support-heading"><h2>逾期情况</h2><span>当前已加载欠费记录</span></div>
        <el-empty v-if="arrearsLoading" description="正在加载欠费记录" :image-size="54" />
        <el-empty v-else-if="!arrears.length" description="当前没有欠费记录" :image-size="54" />
        <div v-for="row in [...arrears].sort((a, b) => b.arrearsDays - a.arrearsDays).slice(0, 4)" :key="row.billId" class="arrears-preview-row">
          <span><strong>{{ row.ownerName || '业主' }}</strong><small>{{ row.unitName }}</small></span>
          <b>{{ row.arrearsDays }} 天</b>
        </div>
      </article>
      <article class="collection-support-panel">
        <div class="support-heading"><h2>最近沟通记录</h2><span>记录列表 API 待接入</span></div>
        <el-empty description="暂未提供催缴沟通记录列表，请在任务详情查看提醒记录" :image-size="54" />
      </article>
    </section>

    <el-drawer v-model="detailVisible" title="催缴任务详情" size="700px">
      <template v-if="detail">
        <el-descriptions border :column="2">
          <el-descriptions-item label="任务 ID">{{ detail.id }}</el-descriptions-item>
          <el-descriptions-item label="状态">
            <el-tag :type="STATUS_TAG[detail.status]">{{ STATUS_TEXT[detail.status] || detail.status }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="创建时间">{{ detail.createdAt }}</el-descriptions-item>
        </el-descriptions>

        <h3>提醒记录</h3>
        <el-empty v-if="!detail.reminders?.length" description="暂无提醒记录" />
        <el-table v-else :data="detail.reminders" border size="small">
          <el-table-column prop="stage" label="阶段" width="80">
            <template #default="{ row }">{{ STAGE_TEXT[row.stage] || `DAY_${row.stage}` }}</template>
          </el-table-column>
          <el-table-column prop="status" label="状态" width="100" />
          <el-table-column prop="sentAt" label="发送时间" width="180" />
          <el-table-column prop="templateId" label="模板" />
        </el-table>

        <h3>缴费承诺</h3>
        <el-empty v-if="!detail.promises?.length" description="暂无缴费承诺" />
        <el-table v-else :data="detail.promises" border size="small">
          <el-table-column prop="promisedDate" label="承诺日期" width="120" />
          <el-table-column prop="promisedAmount" label="承诺金额" width="120" />
          <el-table-column prop="status" label="状态" width="100" />
        </el-table>

        <h3>服务争议</h3>
        <el-empty v-if="!detail.disputes?.length" description="暂无服务争议" />
        <el-table v-else :data="detail.disputes" border size="small">
          <el-table-column prop="status" label="状态" width="120" />
          <el-table-column prop="reason" label="原因" />
          <el-table-column prop="createdAt" label="创建时间" width="180" />
        </el-table>
      </template>
    </el-drawer>
  </section>
</template>

<style scoped>
.collection-page {
  display: grid;
  gap: var(--spacing-5);
}
header h1 {
  margin: var(--spacing-1) 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h1);
  line-height: var(--line-height-h1);
}
header p:last-child {
  margin: var(--spacing-2) 0 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-body);
}
.page-path { margin: 0; color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.collection-panel { min-width: 0; padding: var(--spacing-5); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-surface); }
.collection-support-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: var(--spacing-4); }
.collection-support-panel { min-width: 0; padding: var(--spacing-4); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-surface); }
.support-heading { display: flex; align-items: center; justify-content: space-between; gap: var(--spacing-2); margin-bottom: var(--spacing-3); }
.support-heading h2 { margin: 0; font-size: var(--font-size-h3); }
.support-heading span { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.arrears-preview-row, .stage-preview-row, .collection-status-row { display: flex; align-items: center; justify-content: space-between; gap: var(--spacing-2); min-height: 38px; padding: var(--spacing-2) 0; border-bottom: 1px solid var(--color-border); }
.arrears-preview-row span { display: grid; min-width: 0; gap: var(--spacing-1); }
.arrears-preview-row small { overflow: hidden; color: var(--color-text-secondary); font-size: var(--font-size-secondary); text-overflow: ellipsis; white-space: nowrap; }
.arrears-preview-row b { flex: 0 0 auto; color: var(--color-danger-text); }
.stage-preview-row:last-child { border-bottom: 0; }
.panel-heading { display: flex; align-items: center; justify-content: space-between; gap: var(--spacing-3); margin-bottom: var(--spacing-4); }
.panel-heading h2 { margin: 0; font-size: var(--font-size-h3); }
.panel-heading span { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.collection-panel :deep(.el-table th.el-table__cell) { background: var(--color-surface-soft); }
.collection-panel :deep(.el-pagination) { justify-content: flex-end; margin-top: var(--spacing-4); }
.toolbar {
  display: flex;
  align-items: center;
  gap: var(--spacing-2);
  flex-wrap: wrap;
  margin-bottom: var(--spacing-4);
}
.toolbar :deep(.el-select) { width: calc(var(--spacing-12) * 4); flex: 0 0 auto; }
h3 {
  margin-top: var(--spacing-6);
  margin-bottom: var(--spacing-2);
  color: var(--color-text-primary);
  font-size: var(--font-size-h3);
  line-height: var(--line-height-h3);
}
@media (max-width: 1050px) { .collection-support-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
@media (max-width: 600px) { .collection-support-grid { grid-template-columns: 1fr; } }
</style>
