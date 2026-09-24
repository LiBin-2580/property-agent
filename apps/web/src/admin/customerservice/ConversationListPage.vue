<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { listConversations, type ConversationStatus, type ConversationControlState, type ConversationSummaryResponse } from '@property-agent/api-client'
import { errorMessage } from '@/shared/api/errors'
import PrototypeStatGrid from '@/admin/components/PrototypeStatGrid.vue'

const STATUS_TEXT: Record<string, string> = {
  OPEN: '待处理',
  WAITING_OWNER: '等待业主',
  WAITING_STAFF: '客服处理中',
  RESOLVED: '已解决',
}

const STATUS_TAG: Record<string, 'primary' | 'warning' | 'success' | 'info'> = {
  OPEN: 'primary',
  WAITING_OWNER: 'warning',
  WAITING_STAFF: 'warning',
  RESOLVED: 'success',
}

const CONTROL_TEXT: Record<string, string> = {
  AGENT_ACTIVE: '自动处理',
  HUMAN_TAKEOVER: '人工接管中',
  PAUSED: '已暂停',
}

const CONTROL_TAG: Record<string, 'info' | 'warning'> = {
  AGENT_ACTIVE: 'info',
  HUMAN_TAKEOVER: 'warning',
  PAUSED: 'warning',
}

const router = useRouter()

const loading = ref(false)
const items = ref<ConversationSummaryResponse[]>([])
const total = ref(0)
const page = ref(1)
const pageSize = 20

const filterStatus = ref<ConversationStatus | ''>('')
const filterControl = ref<ConversationControlState | ''>('')
const keyword = ref('')
const summaryStats = computed(() => [
  { label: '对话总数', value: total.value, note: '当前筛选结果', tone: 'brand' as const, icon: 'people' as const },
  { label: '待处理', value: items.value.filter((item) => item.status === 'OPEN').length, note: '本页对话', tone: 'warning' as const, icon: 'clock' as const },
  { label: '人工接管', value: items.value.filter((item) => item.controlState === 'HUMAN_TAKEOVER').length, note: '本页对话', tone: 'ai' as const, icon: 'people' as const },
  { label: '已解决', value: items.value.filter((item) => item.status === 'RESOLVED').length, note: '本页对话', tone: 'success' as const, icon: 'chart' as const },
])

async function load() {
  loading.value = true
  try {
    const { data } = await listConversations({
      query: {
        offset: (page.value - 1) * pageSize,
        limit: pageSize,
        status: filterStatus.value || undefined,
        controlState: filterControl.value || undefined,
        keyword: keyword.value.trim() || undefined,
      },
    })
    if (data) {
      items.value = data.items
      total.value = data.total
    }
  } catch (err) {
    ElMessage.error(errorMessage(err, '加载对话列表失败'))
  } finally {
    loading.value = false
  }
}

function search() {
  page.value = 1
  load()
}

function reset() {
  filterStatus.value = ''
  filterControl.value = ''
  keyword.value = ''
  search()
}

function openDetail(id: string) {
  router.push(`/admin/conversations/${id}`)
}

function formatTime(iso: string | undefined) {
  if (!iso) {
    return ''
  }
  return new Date(iso).toLocaleString()
}

onMounted(load)
</script>

<template>
  <div class="conversation-list-page">
    <header class="page-toolbar">
      <div>
        <p class="page-path">客服中心 / 对话列表</p>
        <h1 class="page-title">对话列表</h1>
        <p class="page-description">查看业主诉求和处理状态，进入详情继续跟进。</p>
      </div>
      <el-popover placement="bottom-end" :width="420" trigger="click">
        <template #reference><el-button link type="primary">状态说明</el-button></template>
        <div class="status-help">
          <p><b>待处理：</b>新对话或等待态收到业主新消息，需要 Agent 或客服处理。</p>
          <p><b>等待业主：</b>Agent 或客服已回答，等待业主继续反馈。</p>
          <p><b>客服处理中：</b>Agent 已转人工或需要客服补充处理。</p>
          <p><b>已解决：</b>当前问题已经结束；收到业主新消息后回到“待处理”。</p>
          <p><b>接管状态：</b>人工接管或暂停时，Agent 不执行写操作。</p>
        </div>
      </el-popover>
    </header>

    <PrototypeStatGrid :items="summaryStats" />

    <section class="conversation-panel" aria-label="会话列表">
      <div class="panel-heading"><h2>会话列表</h2><span>当前筛选共 {{ total }} 条</span></div>
      <el-form inline class="filter-bar">
        <el-form-item label="业务状态">
          <el-select v-model="filterStatus" placeholder="全部" clearable class="filter-select">
            <el-option label="待处理" value="OPEN" />
            <el-option label="等待业主" value="WAITING_OWNER" />
            <el-option label="客服处理中" value="WAITING_STAFF" />
            <el-option label="已解决" value="RESOLVED" />
          </el-select>
        </el-form-item>
        <el-form-item label="接管状态">
          <el-select v-model="filterControl" placeholder="全部" clearable class="filter-select">
            <el-option label="自动处理" value="AGENT_ACTIVE" />
            <el-option label="人工接管中" value="HUMAN_TAKEOVER" />
          </el-select>
        </el-form-item>
        <el-form-item label="关键词">
          <el-input
            v-model="keyword"
            placeholder="业主姓名 / 房屋 / 消息内容"
            clearable
            class="keyword-input"
            @keydown.enter="search"
          />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="search">搜索</el-button>
          <el-button @click="reset">重置</el-button>
        </el-form-item>
      </el-form>

      <el-empty v-if="!loading && total === 0" description="暂无对话" />

      <el-table v-loading="loading" :data="items" class="conversation-table" @row-click="(row: ConversationSummaryResponse) => openDetail(row.id)">
        <el-table-column label="业主姓名" prop="ownerName" min-width="110">
          <template #default="{ row }">{{ row.ownerName || '—' }}</template>
        </el-table-column>
        <el-table-column label="房屋" prop="unitName" min-width="120">
          <template #default="{ row }">{{ row.unitName || '—' }}</template>
        </el-table-column>
        <el-table-column label="业务状态" width="110">
          <template #default="{ row }">
            <el-tag :type="STATUS_TAG[row.status] ?? 'info'" size="small">
              {{ STATUS_TEXT[row.status] ?? row.status }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="接管状态" width="120">
          <template #default="{ row }">
            <el-tag :type="CONTROL_TAG[row.controlState] ?? 'info'" size="small" effect="plain">
              {{ CONTROL_TEXT[row.controlState] ?? row.controlState }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="最近消息" min-width="220">
          <template #default="{ row }">{{ row.lastMessagePreview || '暂无消息' }}</template>
        </el-table-column>
        <el-table-column label="最后消息时间" width="170">
          <template #default="{ row }">{{ formatTime(row.lastMessageAt) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="90" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click.stop="openDetail(row.id)">查看详情</el-button>
          </template>
        </el-table-column>
      </el-table>

      <el-pagination
        v-if="total > pageSize"
        v-model:current-page="page"
        :page-size="pageSize"
        :total="total"
        layout="prev, pager, next"
        class="pager"
        @current-change="load"
      />
    </section>
  </div>
</template>

<style scoped>
.page-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: flex-end;
  gap: var(--spacing-4);
}

.page-title {
  margin: var(--spacing-1) 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h1);
  line-height: var(--line-height-h1);
}

.conversation-list-page { display: grid; gap: var(--spacing-5); }
.page-path,
.page-description { margin: 0; color: var(--color-text-secondary); }
.page-path { font-size: var(--font-size-secondary); }
.conversation-panel { min-width: 0; padding: var(--spacing-5); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-surface); }
.panel-heading { display: flex; align-items: center; justify-content: space-between; gap: var(--spacing-3); margin-bottom: var(--spacing-4); }
.panel-heading h2 { margin: 0; font-size: var(--font-size-h3); }
.panel-heading span { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.conversation-panel :deep(.el-table th.el-table__cell) { background: var(--color-surface-soft); }

.filter-bar {
  margin-bottom: var(--spacing-4);
}

.filter-select {
  width: 140px;
}

.keyword-input {
  width: 220px;
}

.conversation-table {
  width: 100%;
}

.pager {
  margin-top: var(--spacing-4);
  justify-content: center;
}

.status-help p {
  margin: 0 0 var(--spacing-1);
  line-height: 1.6;
}
</style>
