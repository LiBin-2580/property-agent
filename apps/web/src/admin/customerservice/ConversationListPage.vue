<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { listConversations, getConversationStatistics, type ConversationStatus, type ConversationControlStateFilter, type ConversationSummaryResponse, type ConversationStatisticsResponse } from '@property-agent/api-client'
import { errorMessage } from '@/shared/api/errors'
import { useAuthStore } from '@/stores/auth'
import PrototypeStatGrid from '@/admin/components/PrototypeStatGrid.vue'
import StaffConversationCreateDialog from './StaffConversationCreateDialog.vue'
import { buildSummaryStats, buildSourceSlices, buildStatsMeta } from './conversationStats'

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

const SOURCE_TEXT: Record<string, string> = {
  LEGACY: '历史会话',
  OWNER: '业主发起',
  STAFF: '客服发起',
  COLLECTION_REMINDER: '系统催缴',
}

const router = useRouter()
const auth = useAuthStore()
const createDialogVisible = ref(false)
const canCreateStaffConversation = computed(() => auth.hasAnyRole(['ROLE-001', 'ROLE-002']))

const loading = ref(false)
const statsLoaded = ref(false)
const items = ref<ConversationSummaryResponse[]>([])
const total = ref(0)
const page = ref(1)
const pageSize = 20

const filterStatus = ref<ConversationStatus | ''>('')
const filterControl = ref<ConversationControlStateFilter | ''>('')
const keyword = ref('')
const stats = ref<ConversationStatisticsResponse | null>(null)
const statsError = ref(false)
const statsLoading = ref(false)
const statDate = ref<string>('') // 上海日期（YYYY-MM-DD），空=当日（Product Design PAGE-CS-001 日期选择）
let statsRequestSeq = 0 // 竞态保护：只接受最后一次请求的响应（M5 Review ⚠️-5）

const summaryStats = computed(() => buildSummaryStats(stats.value, statsLoaded.value, statsError.value))
const statsMeta = computed(() => buildStatsMeta(stats.value))
const sourceSlices = computed(() => buildSourceSlices(stats.value))

async function loadStats() {
  const seq = ++statsRequestSeq
  statsLoading.value = true
  statsError.value = false
  try {
    const { data } = await getConversationStatistics({
      query: {
        statDate: statDate.value || undefined,
        status: filterStatus.value || undefined,
        controlState: filterControl.value || undefined,
        keyword: keyword.value.trim() || undefined,
      },
    })
    if (seq !== statsRequestSeq) return // 过期响应丢弃，不覆盖新筛选结果
    if (data) {
      stats.value = data
      statsLoaded.value = true
    }
  } catch {
    if (seq !== statsRequestSeq) return
    // 统计失败显示不可用和重试，不以 0 伪装（FR-CS-011）
    statsError.value = true
    statsLoaded.value = false
    stats.value = null
  } finally {
    if (seq === statsRequestSeq) statsLoading.value = false
  }
}

async function load() {
  loading.value = true
  statsLoaded.value = false
  void loadStats()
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
      statsLoaded.value = true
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
        <p class="page-description">查看与管理业主会话，及时响应业主需求，提升服务质量。</p>
      </div>
      <div class="page-actions">
        <el-button v-if="canCreateStaffConversation" type="primary" @click="createDialogVisible = true">新建会话</el-button>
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
      </div>
    </header>

    <StaffConversationCreateDialog
      v-model="createDialogVisible"
      @created="openDetail"
    />

    <div class="stats-region" :aria-busy="statsLoading">
      <div class="stats-toolbar">
        <el-date-picker
          v-model="statDate"
          type="date"
          value-format="YYYY-MM-DD"
          placeholder="统计日期（默认当日）"
          :clearable="true"
          class="stat-date-picker"
          @change="loadStats"
        />
        <span v-if="statsMeta" class="stats-meta">{{ statsMeta }}</span>
        <el-button v-if="statsError" link type="primary" class="stats-retry" @click="loadStats">重试统计</el-button>
      </div>
      <PrototypeStatGrid :items="summaryStats" />
      <div v-if="statsLoaded && sourceSlices.length" class="source-breakdown" aria-label="来源分布">
        <span v-for="slice in sourceSlices" :key="slice.label" class="source-slice">
          {{ slice.label }} {{ slice.count }}
        </span>
      </div>
    </div>

    <div class="conversation-workspace">
      <section class="conversation-panel" aria-label="会话列表">
        <div class="panel-heading"><h2>会话列表</h2><span>当前筛选共 {{ statsLoaded ? total : '—' }} 条</span></div>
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
              <el-option label="人工暂停" value="PAUSED" />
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
          <el-table-column label="来源" width="110">
            <template #default="{ row }">
              <el-tag v-if="row.source === 'COLLECTION_REMINDER'" type="warning" size="small" effect="plain">
                系统催缴
              </el-tag>
              <span v-else class="source-text">{{ SOURCE_TEXT[row.source] ?? '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="业务状态" width="110">
            <template #default="{ row }">
              <el-tag :type="STATUS_TAG[row.status] ?? 'info'" size="small">
                {{ STATUS_TEXT[row.status] ?? row.status }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="接管状态" width="150">
            <template #default="{ row }">
              <el-tag v-if="row.source === 'COLLECTION_REMINDER'" type="info" size="small" effect="plain">
                系统通知
              </el-tag>
              <template v-else>
                <el-tag :type="CONTROL_TAG[row.controlState] ?? 'info'" size="small" effect="plain">
                  {{ CONTROL_TEXT[row.controlState] ?? row.controlState }}
                </el-tag>
                <el-tag v-if="row.agentPaused" type="warning" size="small" class="paused-tag">已暂停</el-tag>
              </template>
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
      <aside class="conversation-focus-panel" aria-label="最近会话摘要">
        <div class="panel-heading"><h2>最近会话</h2><span>本页数据</span></div>
        <el-skeleton v-if="loading && !items.length" :rows="5" animated />
        <template v-else-if="items[0]">
          <div class="conversation-owner">
            <span class="conversation-avatar" aria-hidden="true">{{ items[0].ownerName?.slice(0, 1) || '业' }}</span>
            <div><strong>{{ items[0].ownerName || '业主信息未提供' }}</strong><span>{{ items[0].unitName || '房屋信息未提供' }}</span></div>
          </div>
          <dl class="conversation-facts">
            <div><dt>会话编号</dt><dd>{{ items[0].id }}</dd></div>
            <div><dt>业务状态</dt><dd><el-tag size="small" :type="STATUS_TAG[items[0].status] ?? 'info'">{{ STATUS_TEXT[items[0].status] ?? items[0].status }}</el-tag></dd></div>
            <div><dt>接管状态</dt><dd>{{ items[0].source === 'COLLECTION_REMINDER' ? '系统通知' : (CONTROL_TEXT[items[0].controlState] ?? items[0].controlState) }}</dd></div>
            <div><dt>最近消息</dt><dd class="conversation-message">{{ items[0].lastMessagePreview || '暂无消息内容' }}</dd></div>
            <div><dt>消息时间</dt><dd>{{ formatTime(items[0].lastMessageAt) || '—' }}</dd></div>
          </dl>
          <el-button type="primary" class="conversation-detail-button" @click="openDetail(items[0].id)">打开对话详情</el-button>
          <div class="recent-conversation-list">
            <h3>本页其他会话</h3>
            <button v-for="item in items.slice(1, 5)" :key="item.id" type="button" @click="openDetail(item.id)">
              <span><strong>{{ item.ownerName || '业主' }}</strong><small>{{ item.unitName || '房屋信息未提供' }}</small></span>
              <time>{{ formatTime(item.lastMessageAt) }}</time>
            </button>
          </div>
        </template>
        <el-empty v-else description="当前筛选暂无对话" :image-size="72" />
      </aside>
    </div>
  </div>
</template>

<style scoped>
.stats-toolbar {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 8px;
  flex-wrap: wrap;
}
.stats-meta {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}
.source-breakdown {
  display: flex;
  gap: 16px;
  margin-top: 8px;
  flex-wrap: wrap;
}
.source-slice {
  font-size: 12px;
  color: var(--el-text-color-regular);
}

.page-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: flex-end;
  gap: var(--spacing-4);
}

.page-actions { display: flex; align-items: center; gap: var(--spacing-2); }

.page-title {
  margin: var(--spacing-1) 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h1);
  line-height: var(--line-height-h1);
}

.conversation-list-page { display: grid; gap: var(--spacing-5); }
.conversation-workspace { display: grid; grid-template-columns: minmax(0, 1.8fr) minmax(300px, .9fr); gap: var(--spacing-3); align-items: start; }
.conversation-focus-panel { min-width: 0; padding: var(--spacing-4); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-surface); box-shadow: var(--shadow-sm); }
.conversation-owner { display: flex; align-items: center; gap: var(--spacing-3); padding: var(--spacing-3) 0 var(--spacing-4); border-bottom: 1px solid var(--color-border); }
.conversation-avatar { display: grid; width: 48px; height: 48px; flex: 0 0 auto; place-items: center; border-radius: 50%; background: var(--color-ai-100); color: var(--color-ai-600); font-size: var(--font-size-h2); font-weight: 700; }
.conversation-owner div { display: grid; min-width: 0; gap: var(--spacing-1); }
.conversation-owner strong { color: var(--color-text-primary); }
.conversation-owner div span { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.conversation-facts { display: grid; gap: var(--spacing-3); margin: var(--spacing-4) 0; }
.conversation-facts div { display: grid; grid-template-columns: 92px minmax(0, 1fr); gap: var(--spacing-2); align-items: start; }
.conversation-facts dt { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.conversation-facts dd { min-width: 0; margin: 0; color: var(--color-text-primary); overflow-wrap: anywhere; }
.conversation-message { padding: var(--spacing-3); border-radius: var(--radius-sm); background: var(--color-surface-soft); line-height: var(--line-height-body); }
.conversation-detail-button { width: 100%; }
.recent-conversation-list { margin-top: var(--spacing-5); border-top: 1px solid var(--color-border); }
.recent-conversation-list h3 { margin: var(--spacing-4) 0 var(--spacing-2); font-size: var(--font-size-h3); }
.recent-conversation-list button { display: flex; width: 100%; align-items: center; justify-content: space-between; gap: var(--spacing-2); padding: var(--spacing-3) 0; border: 0; border-bottom: 1px solid var(--color-border); background: transparent; color: var(--color-text-primary); text-align: left; cursor: pointer; }
.recent-conversation-list button span { display: grid; min-width: 0; gap: var(--spacing-1); }
.recent-conversation-list button small, .recent-conversation-list time { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.recent-conversation-list button small { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.recent-conversation-list time { flex: 0 0 auto; }
@media (max-width: 1100px) { .conversation-workspace { grid-template-columns: 1fr; } }
.page-path,
.page-description { margin: 0; color: var(--color-text-secondary); }
.page-path { font-size: var(--font-size-secondary); }
.conversation-panel { min-width: 0; padding: var(--spacing-4); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-surface); box-shadow: var(--shadow-sm); }
.panel-heading { display: flex; align-items: center; justify-content: space-between; gap: var(--spacing-3); margin-bottom: var(--spacing-4); }
.panel-heading h2 { margin: 0; font-size: var(--font-size-h3); }
.conversation-panel .panel-heading h2::before, .conversation-focus-panel .panel-heading h2::before { display: inline-block; width: 4px; height: 20px; margin-right: var(--spacing-2); border-radius: var(--radius-pill); background: var(--color-brand-600); content: ''; vertical-align: -4px; }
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
