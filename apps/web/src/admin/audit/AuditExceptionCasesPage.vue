<script setup lang="ts">
/**
 * PAGE-AUDIT-002：审计异常处置队列与详情（P016-B02-C05）。
 *
 * 仅 ROLE-001：认领、转派、关闭、重开，全部更新携带当前 version 的 If-Match；
 * 冲突时保留填写内容并刷新详情，不自动重放。不显示源事件 context。
 */
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import {
  listAuditExceptionCases,
  getAuditExceptionCase,
  claimAuditExceptionCase,
  reassignAuditExceptionCase,
  closeAuditExceptionCase,
  reopenAuditExceptionCase,
  listAuditEvents,
  listInternalAccounts,
  type AuditExceptionCaseListItem,
  type AuditExceptionCaseResponse,
  type AuditEventResponse,
} from '@property-agent/api-client'
import { errorMessage, isStateOrVersionConflict } from '@/shared/api/errors'

const route = useRoute()
const router = useRouter()

const STATUS_TEXT: Record<string, string> = { OPEN: '待处理', IN_PROGRESS: '处理中', CLOSED: '已关闭' }
const RESOLUTION_TEXT: Record<string, string> = { FIXED: '已修复', FALSE_POSITIVE: '误报' }

const loading = ref(false)
const items = ref<AuditExceptionCaseListItem[]>([])
const total = ref(0)
const page = ref(1)
const statusFilter = ref<'' | 'OPEN' | 'IN_PROGRESS' | 'CLOSED'>('')
const assigneeFilter = ref('')
const unassignedOnly = ref(false)

const detailVisible = ref(false)
const detailLoading = ref(false)
const detail = ref<AuditExceptionCaseResponse | null>(null)
const timeline = ref<AuditEventResponse[]>([])
const candidates = ref<Array<{ id: string; name: string }>>([])

const reassignTarget = ref('')
const closeResolution = ref<'FIXED' | 'FALSE_POSITIVE'>('FIXED')
const closeReason = ref('')
const reopenReason = ref('')
const actionLoading = ref(false)

const canClaim = computed(() => detail.value?.status === 'OPEN' && !detail.value?.assigneeActorId)
const canReassign = computed(() => detail.value != null
  && (detail.value.status === 'OPEN' || detail.value.status === 'IN_PROGRESS')
  && !!detail.value.assigneeActorId)
const canClose = computed(() => detail.value?.status === 'OPEN' || detail.value?.status === 'IN_PROGRESS')
const canReopen = computed(() => detail.value?.status === 'CLOSED')

async function load() {
  loading.value = true
  try {
    const { data } = await listAuditExceptionCases({
      query: {
        offset: (page.value - 1) * 20,
        limit: 20,
        status: statusFilter.value || undefined,
        assigneeActorId: unassignedOnly.value ? undefined : (assigneeFilter.value || undefined),
        unassigned: unassignedOnly.value,
      },
    })
    items.value = data?.items ?? []
    total.value = data?.total ?? 0
  } catch (error) {
    ElMessage.error(errorMessage(error, '加载处置队列失败'))
  } finally {
    loading.value = false
  }
}

async function loadCandidates() {
  try {
    const { data } = await listInternalAccounts({ query: { role: 'ROLE-001', status: 'ACTIVE', limit: 100 } })
    candidates.value = (data?.items ?? []).map((account) => ({ id: account.id, name: account.displayName }))
  } catch {
    candidates.value = []
  }
}

/** 清空动作表单：仅在进入新 Case 或操作成功后调用；冲突刷新必须保留用户输入。 */
function resetActionForm() {
  reassignTarget.value = ''
  closeResolution.value = 'FIXED'
  closeReason.value = ''
  reopenReason.value = ''
}

/** 打开或刷新 Case 详情；preserveForm=true 用于冲突恢复，保留已填写的动作输入。 */
async function openDetail(caseId: string, options: { preserveForm?: boolean } = {}) {
  detailVisible.value = true
  detailLoading.value = true
  detail.value = null
  timeline.value = []
  if (!options.preserveForm) {
    resetActionForm()
  }
  try {
    const { data } = await getAuditExceptionCase({ path: { caseId } })
    detail.value = data ?? null
    const { data: events } = await listAuditEvents({
      query: { businessDomain: 'OPERATIONS', objectType: 'exception_case', objectId: caseId, limit: 20 },
    })
    timeline.value = events?.items ?? []
  } catch (error) {
    ElMessage.error(errorMessage(error, '加载处置详情失败'))
  } finally {
    detailLoading.value = false
  }
}

/** 冲突/失败后刷新详情与队列；保留表单输入，不自动重放写命令。 */
async function runAction(caseId: string, action: () => Promise<unknown>, successText: string) {
  if (actionLoading.value || !detail.value) return
  actionLoading.value = true
  try {
    await action()
    ElMessage.success(successText)
    await load()
    await openDetail(caseId)
  } catch (error) {
    if (isStateOrVersionConflict(error)) {
      await load()
      // 冲突恢复：只刷新详情，保留已填写的关闭/重开/转派输入，不自动重放写命令
      await openDetail(caseId, { preserveForm: true })
      ElMessage.warning(errorMessage(error, 'Case 已被他人更新，请基于最新版本重试'))
    } else {
      ElMessage.error(errorMessage(error, '操作失败'))
    }
  } finally {
    actionLoading.value = false
  }
}

async function doClaim() {
  if (!detail.value) return
  const caseId = detail.value.id
  const version = String(detail.value.version)
  await runAction(caseId,
    () => claimAuditExceptionCase({ path: { caseId }, headers: { 'If-Match': version } }), '已认领')
}

async function doReassign() {
  if (!detail.value) return
  if (!reassignTarget.value) {
    ElMessage.warning('请选择转派目标')
    return
  }
  const caseId = detail.value.id
  const version = String(detail.value.version)
  await runAction(caseId, () => reassignAuditExceptionCase({
    path: { caseId },
    headers: { 'If-Match': version },
    body: { assigneeActorId: reassignTarget.value },
  }), '已转派')
}

function validReason(raw: string): string | null {
  const trimmed = raw.trim()
  const codePoints = [...trimmed].length
  if (codePoints < 1 || codePoints > 500) {
    ElMessage.error('原因需为去除首尾空白后 1–500 个字符')
    return null
  }
  return trimmed
}

async function doClose() {
  if (!detail.value) return
  const reason = validReason(closeReason.value)
  if (reason === null) return
  const caseId = detail.value.id
  const version = String(detail.value.version)
  await runAction(caseId, () => closeAuditExceptionCase({
    path: { caseId },
    headers: { 'If-Match': version },
    body: { resolution: closeResolution.value, reason },
  }), '已关闭')
}

async function doReopen() {
  if (!detail.value) return
  const reason = validReason(reopenReason.value)
  if (reason === null) return
  const caseId = detail.value.id
  const version = String(detail.value.version)
  await runAction(caseId, () => reopenAuditExceptionCase({
    path: { caseId },
    headers: { 'If-Match': version },
    body: { reason },
  }), '已重开')
}

function openSourceEvent() {
  if (!detail.value?.sourceAuditEventId) return
  router.push({ name: 'admin-audit-events', query: { eventId: detail.value.sourceAuditEventId } })
}

function candidateName(actorId?: string | null): string {
  if (!actorId) return '未分派'
  return candidates.value.find((c) => c.id === actorId)?.name || actorId
}

function statusText(status: string): string { return STATUS_TEXT[status] || status }
function statusTagType(status: string): 'primary' | 'warning' | 'info' {
  if (status === 'CLOSED') return 'info'
  if (status === 'IN_PROGRESS') return 'warning'
  return 'primary'
}
function formatTime(iso?: string | null): string { return iso ? new Date(iso).toLocaleString() : '-' }

onMounted(() => {
  void load()
  void loadCandidates()
  const caseId = route.query.caseId
  if (typeof caseId === 'string' && caseId) void openDetail(caseId)
})
</script>

<template>
  <div class="exception-page">
    <header class="page-header">
      <p class="page-path">管理端 / 审计查询 / 异常处置</p>
      <h1 class="page-title">审计异常处置</h1>
      <p class="page-desc">从已授权审计事件建案后，在此认领、转派、关闭与重开；源事件保持只追加，不改写。</p>
    </header>

    <section class="exception-panel">
      <div class="panel-heading">
        <h2>处置队列</h2>
        <span>当前筛选共 {{ total }} 条</span>
      </div>
      <el-form inline class="filter-form" @submit.prevent="page = 1; load()">
        <el-form-item label="状态">
          <el-select v-model="statusFilter" class="filter-select" clearable placeholder="默认：待处理 + 处理中"
                     @change="page = 1; load()">
            <el-option label="待处理" value="OPEN" />
            <el-option label="处理中" value="IN_PROGRESS" />
            <el-option label="已关闭" value="CLOSED" />
          </el-select>
        </el-form-item>
        <el-form-item label="处理人">
          <el-select v-model="assigneeFilter" class="filter-select" clearable filterable
                     placeholder="全部处理人" :disabled="unassignedOnly" @change="page = 1; load()">
            <el-option v-for="c in candidates" :key="c.id" :label="c.name" :value="c.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="未分派">
          <el-switch v-model="unassignedOnly" @change="page = 1; load()" />
        </el-form-item>
        <el-form-item>
          <el-button @click="page = 1; load()">查询</el-button>
        </el-form-item>
      </el-form>

      <el-table v-loading="loading" :data="items" border class="exception-table" @row-click="(row: AuditExceptionCaseListItem) => openDetail(row.id)">
        <el-table-column label="源事件时间" width="180">
          <template #default="{ row }">{{ formatTime(row.sourceEvent.occurredAt) }}</template>
        </el-table-column>
        <el-table-column label="业务域" width="130">
          <template #default="{ row }">{{ row.sourceEvent.businessDomain }}</template>
        </el-table-column>
        <el-table-column label="动作" min-width="180" show-overflow-tooltip>
          <template #default="{ row }">{{ row.sourceEvent.action }}</template>
        </el-table-column>
        <el-table-column label="结果" width="100">
          <template #default="{ row }">{{ row.sourceEvent.result }}</template>
        </el-table-column>
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <el-tag :type="statusTagType(row.status)" size="small">{{ statusText(row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="处理人" width="150" show-overflow-tooltip>
          <template #default="{ row }">{{ candidateName(row.assigneeActorId) }}</template>
        </el-table-column>
        <el-table-column label="更新时间" width="180">
          <template #default="{ row }">{{ formatTime(row.updatedAt) }}</template>
        </el-table-column>
      </el-table>
      <el-empty v-if="!loading && !items.length" description="暂无待处置的审计异常" />
      <el-pagination v-model:current-page="page" :page-size="20" :total="total"
                     layout="total,prev,pager,next" @current-change="load" />
    </section>

    <el-drawer v-model="detailVisible" title="处置详情" size="min(760px, 96vw)">
      <div v-if="detailLoading" v-loading="true" class="detail-loading" />
      <template v-else-if="detail">
        <section class="detail-hero">
          <div>
            <h2>{{ statusText(detail.status) }}</h2>
            <p class="detail-meta">
              处理人：{{ candidateName(detail.assigneeActorId) }} · 版本 {{ detail.version }}
            </p>
          </div>
          <el-tag :type="statusTagType(detail.status)">{{ statusText(detail.status) }}</el-tag>
        </section>

        <section class="detail-block">
          <h3>源事件摘要</h3>
          <dl class="detail-kv">
            <div><dt>发生时间</dt><dd>{{ formatTime(detail.sourceEvent.occurredAt) }}</dd></div>
            <div><dt>业务域</dt><dd>{{ detail.sourceEvent.businessDomain }}</dd></div>
            <div><dt>动作</dt><dd>{{ detail.sourceEvent.action }}</dd></div>
            <div><dt>结果</dt><dd>{{ detail.sourceEvent.result }}</dd></div>
          </dl>
          <el-button link type="primary" @click="openSourceEvent">查看源事件</el-button>
        </section>

        <section v-if="detail.status === 'CLOSED'" class="detail-block">
          <h3>关闭信息</h3>
          <dl class="detail-kv">
            <div><dt>结论</dt><dd>{{ RESOLUTION_TEXT[detail.resolution || ''] || detail.resolution || '-' }}</dd></div>
            <div><dt>关闭者</dt><dd>{{ candidateName(detail.closedByActorId) }}</dd></div>
            <div><dt>关闭时间</dt><dd>{{ formatTime(detail.closedAt) }}</dd></div>
            <div class="kv-full"><dt>原因</dt><dd>{{ detail.reason || '-' }}</dd></div>
          </dl>
        </section>

        <section class="detail-block">
          <h3>处置动作</h3>
          <el-alert type="info" :closable="false" show-icon
                    title="原因填写去除首尾空白后 1–500 个字符，请勿填写姓名、手机号等个人信息。" />
          <div v-if="canClaim" class="action-row">
            <el-button type="primary" :loading="actionLoading" @click="doClaim">认领</el-button>
          </div>
          <div v-if="canReassign" class="action-row">
            <el-select v-model="reassignTarget" class="filter-select" filterable placeholder="选择转派目标">
              <el-option v-for="c in candidates" :key="c.id" :label="c.name" :value="c.id" />
            </el-select>
            <el-button :loading="actionLoading" @click="doReassign">转派</el-button>
          </div>
          <div v-if="canClose" class="action-row">
            <el-select v-model="closeResolution" class="filter-select">
              <el-option label="已修复" value="FIXED" />
              <el-option label="误报" value="FALSE_POSITIVE" />
            </el-select>
            <el-input v-model="closeReason" type="textarea" :rows="2" maxlength="500" show-word-limit
                      placeholder="关闭原因（必填）" />
            <el-button type="danger" :loading="actionLoading" @click="doClose">关闭</el-button>
          </div>
          <div v-if="canReopen" class="action-row">
            <el-input v-model="reopenReason" type="textarea" :rows="2" maxlength="500" show-word-limit
                      placeholder="重开原因（必填）" />
            <el-button type="warning" :loading="actionLoading" @click="doReopen">重开</el-button>
          </div>
        </section>

        <section class="detail-block">
          <h3>处置时间线</h3>
          <el-empty v-if="!timeline.length" description="暂无处置记录" :image-size="52" />
          <ol v-else class="timeline">
            <li v-for="event in timeline" :key="event.id">
              <strong>{{ event.action }}</strong>
              <span>{{ formatTime(event.occurredAt) }} · {{ event.actorName || event.actorType }}</span>
            </li>
          </ol>
        </section>
      </template>
    </el-drawer>
  </div>
</template>

<style scoped>
.exception-page { display: grid; gap: var(--spacing-5); }
.page-header { margin-bottom: 0; }
.page-title { margin: var(--spacing-1) 0; color: var(--color-text-primary); font-size: var(--font-size-h1); }
.page-path { margin: 0; color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.page-desc { margin: var(--spacing-1) 0 0; color: var(--color-text-secondary); }
.exception-panel { min-width: 0; padding: var(--spacing-5); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-surface); }
.panel-heading { display: flex; align-items: center; justify-content: space-between; gap: var(--spacing-3); margin-bottom: var(--spacing-4); }
.panel-heading h2 { margin: 0; font-size: var(--font-size-h3); }
.panel-heading span { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.filter-form { margin: 0; }
.filter-select { width: 200px; }
.exception-table { cursor: pointer; }
.el-pagination { justify-content: flex-end; }
.detail-loading { height: 200px; }
.detail-hero { display: flex; align-items: center; justify-content: space-between; gap: var(--spacing-3); padding: var(--spacing-4); margin-bottom: var(--spacing-4); border-radius: var(--radius-md); background: var(--color-surface-soft); }
.detail-hero h2 { margin: 0; font-size: var(--font-size-h2); color: var(--color-text-primary); }
.detail-meta { margin: var(--spacing-1) 0 0; color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.detail-block { padding: var(--spacing-4); margin-bottom: var(--spacing-4); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-surface); }
.detail-block h3 { margin: 0 0 var(--spacing-3); font-size: var(--font-size-h3); }
.detail-kv { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: var(--spacing-3); margin: 0; }
.detail-kv dt { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.detail-kv dd { margin: var(--spacing-1) 0 0; color: var(--color-text-primary); overflow-wrap: anywhere; }
.detail-kv .kv-full { grid-column: 1 / -1; }
.action-row { display: flex; align-items: flex-start; gap: var(--spacing-3); margin-top: var(--spacing-3); flex-wrap: wrap; }
.timeline { display: grid; gap: var(--spacing-3); margin: 0; padding: 0 0 0 var(--spacing-4); list-style: none; border-left: 2px solid var(--color-border); }
.timeline li { display: grid; gap: var(--spacing-1); }
.timeline strong { color: var(--color-text-primary); font-size: var(--font-size-secondary); }
.timeline span { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
@media (max-width: 760px) { .detail-kv { grid-template-columns: 1fr; } }
</style>
