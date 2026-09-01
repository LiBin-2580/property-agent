<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  getCollectionTask,
  listArrears,
  listCollectionTasks,
  type ArrearsResponse,
  type CollectionTaskDetailResponse,
  type CollectionTaskResponse,
} from '@property-agent/api-client'
import { errorMessage } from '@/shared/api/errors'

const loading = ref(false)
const tasks = ref<CollectionTaskResponse[]>([])
const arrears = ref<ArrearsResponse[]>([])
const total = ref(0)
const page = ref(1)
const query = reactive({ status: '', arrearsDaysMin: undefined as number | undefined, arrearsDaysMax: undefined as number | undefined, limit: 20 })
const detailVisible = ref(false)
const detail = ref<CollectionTaskDetailResponse | null>(null)
const activeTab = ref('tasks')

const STATUS_TEXT: Record<string, string> = { ACTIVE: '活跃', PAUSED: '已暂停', COMPLETED: '已完成', CANCELLED: '已取消' }
const STATUS_TAG: Record<string, 'warning' | 'primary' | 'success' | 'info'> = { ACTIVE: 'warning', PAUSED: 'primary', COMPLETED: 'success', CANCELLED: 'info' }
const STAGE_TEXT: Record<number, string> = { 0: '未开始', 1: 'DAY_1', 7: 'DAY_7', 15: 'DAY_15', 30: 'DAY_30' }

async function loadTasks() {
  loading.value = true
  try {
    const q: Record<string, unknown> = { offset: (page.value - 1) * query.limit, limit: query.limit }
    if (query.status) q.status = query.status
    const { data } = await listCollectionTasks({ query: q as { status?: string; offset: number; limit: number } })
    if (data) { tasks.value = data.items; total.value = data.total }
  } catch (err) { ElMessage.error(errorMessage(err, '加载催缴任务失败')) } finally { loading.value = false }
}

async function loadArrears() {
  try {
    const q: Record<string, unknown> = { offset: 0, limit: 100 }
    if (query.arrearsDaysMin !== undefined) q.arrearsDaysMin = query.arrearsDaysMin
    if (query.arrearsDaysMax !== undefined) q.arrearsDaysMax = query.arrearsDaysMax
    const { data } = await listArrears({ query: q as { offset: number; limit: number; arrearsDaysMin?: number; arrearsDaysMax?: number } })
    if (data) { arrears.value = data.items }
  } catch (err) { ElMessage.error(errorMessage(err, '加载欠费清单失败')) }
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
      <h2>催缴管理</h2>
      <p>查看欠费清单和催缴任务，管理缴费承诺与服务争议。</p>
    </header>

    <el-tabs v-model="activeTab">
      <el-tab-pane label="催缴任务" name="tasks">
        <div class="toolbar">
          <el-select v-model="query.status" clearable placeholder="全部状态" @change="loadTasks">
            <el-option v-for="(label, key) in STATUS_TEXT" :key="key" :label="label" :value="key" />
          </el-select>
          <el-button @click="loadTasks">刷新</el-button>
        </div>

        <el-table v-loading="loading" :data="tasks" border>
          <el-table-column prop="id" label="任务 ID" min-width="280" show-overflow-tooltip>
            <template #default="{ row }">
              <el-button link type="primary" @click="openDetail(row)">{{ row.id }}</el-button>
            </template>
          </el-table-column>
          <el-table-column prop="billId" label="账单 ID" min-width="280" show-overflow-tooltip />
          <el-table-column prop="ownerAccountId" label="业主 ID" min-width="280" show-overflow-tooltip />
          <el-table-column prop="unitId" label="房屋 ID" min-width="280" show-overflow-tooltip />
          <el-table-column label="状态" width="100">
            <template #default="{ row }">
              <el-tag :type="STATUS_TAG[row.status]">{{ STATUS_TEXT[row.status] || row.status }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="当前阶段" width="100">
            <template #default="{ row }">
              <el-tag>{{ STAGE_TEXT[row.currentStage] || `DAY_${row.currentStage}` }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="createdAt" label="创建时间" width="180" />
        </el-table>

        <el-pagination v-model:current-page="page" :page-size="query.limit" :total="total" layout="total,prev,pager,next" @current-change="loadTasks" />
      </el-tab-pane>

      <el-tab-pane label="欠费清单" name="arrears">
        <div class="toolbar">
          <el-input-number v-model="query.arrearsDaysMin" :min="0" placeholder="最少逾期天数" clearable @change="loadArrears" />
          <el-input-number v-model="query.arrearsDaysMax" :min="0" placeholder="最多逾期天数" clearable @change="loadArrears" />
          <el-button @click="loadArrears">刷新</el-button>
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

    <el-drawer v-model="detailVisible" title="催缴任务详情" size="700px">
      <template v-if="detail">
        <el-descriptions border :column="2">
          <el-descriptions-item label="任务 ID">{{ detail.id }}</el-descriptions-item>
          <el-descriptions-item label="状态">
            <el-tag :type="STATUS_TAG[detail.status]">{{ STATUS_TEXT[detail.status] || detail.status }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="当前阶段">{{ STAGE_TEXT[detail.currentStage] || `DAY_${detail.currentStage}` }}</el-descriptions-item>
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
  gap: var(--spacing-md);
}
header h2 {
  margin: 0;
}
header p {
  color: var(--color-text-secondary);
}
.toolbar {
  display: flex;
  gap: var(--spacing-sm);
  flex-wrap: wrap;
  margin-bottom: var(--spacing-md);
}
h3 {
  margin-top: var(--spacing-lg);
  margin-bottom: var(--spacing-sm);
}
</style>
