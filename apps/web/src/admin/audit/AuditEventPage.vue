<script setup lang="ts">
/**
 * PAGE-AUDIT-001：审计查询页面。
 *
 * M8-6b 实现。
 * - 时间范围、业务域、操作者类型、动作、风险等级、结果、关联 ID 筛选
 * - 分页、稳定排序
 * - 详情抽屉（context 脱敏展示）
 * - 对象跳转
 */
import { ref, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import {
  listAuditEvents,
  getAuditEvent,
  type AuditEventResponse,
  type BusinessDomain,
  type AuditActorType,
  type RiskLevel,
} from '@property-agent/api-client'
import { errorMessage } from '@/shared/api/errors'
import { buildObjectRoute } from '@/shared/routes/objectRoutes'

const router = useRouter()

// ==================== Filters ====================
const loading = ref(false)
const items = ref<AuditEventResponse[]>([])
const total = ref(0)
const page = ref(1)

const filters = ref({
  businessDomain: '' as BusinessDomain | '',
  actorType: '' as AuditActorType | '',
  actorId: '',
  action: '',
  objectType: '',
  objectId: '',
  riskLevel: '' as RiskLevel | '',
  result: '' as 'SUCCESS' | 'FAILURE' | 'REJECTED' | '',
  correlationId: '',
  from: '',
  to: '',
})

const domains: BusinessDomain[] = [
  'IDENTITY', 'PROPERTY', 'CUSTOMER_SERVICE', 'WORK_ORDER',
  'BILLING', 'COLLECTION', 'APPROVAL', 'AGENT', 'OPERATIONS', 'SECURITY',
]
const actorTypes: AuditActorType[] = ['STAFF', 'OWNER', 'AGENT', 'SYSTEM', 'WORKER']
const riskLevels: RiskLevel[] = ['L1', 'L2', 'L3']
const results = ['SUCCESS', 'FAILURE', 'REJECTED'] as const

// ==================== Detail Drawer ====================
const drawerVisible = ref(false)
const drawerLoading = ref(false)
const selectedEvent = ref<AuditEventResponse | null>(null)

async function load() {
  loading.value = true
  try {
    const { data } = await listAuditEvents({
      query: {
        offset: (page.value - 1) * 20,
        limit: 20,
        businessDomain: (filters.value.businessDomain || undefined) as BusinessDomain | undefined,
        actorType: (filters.value.actorType || undefined) as AuditActorType | undefined,
        actorId: filters.value.actorId || undefined,
        action: filters.value.action || undefined,
        objectType: filters.value.objectType || undefined,
        objectId: filters.value.objectId || undefined,
        riskLevel: (filters.value.riskLevel || undefined) as RiskLevel | undefined,
        result: (filters.value.result || undefined) as 'SUCCESS' | 'FAILURE' | 'REJECTED' | undefined,
        correlationId: filters.value.correlationId || undefined,
        from: filters.value.from || undefined,
        to: filters.value.to || undefined,
      },
    })
    if (data) {
      items.value = data.items ?? []
      total.value = data.total ?? 0
    }
  } catch (error) {
    ElMessage.error(errorMessage(error, '加载审计事件失败'))
  } finally {
    loading.value = false
  }
}

function onFilterChange() {
  page.value = 1
  load()
}

function resetFilters() {
  filters.value = {
    businessDomain: '', actorType: '', actorId: '', action: '',
    objectType: '', objectId: '', riskLevel: '', result: '',
    correlationId: '', from: '', to: '',
  }
  page.value = 1
  load()
}

const drawerError = ref<string | null>(null)

async function openDetail(event: AuditEventResponse) {
  drawerVisible.value = true
  drawerLoading.value = true
  drawerError.value = null
  selectedEvent.value = null
  try {
    const { data } = await getAuditEvent({ path: { eventId: event.id } })
    selectedEvent.value = data ?? event
  } catch (error) {
    selectedEvent.value = event
    drawerError.value = errorMessage(error, '加载详情失败')
  } finally {
    drawerLoading.value = false
  }
}

function navigateToObject(event: AuditEventResponse) {
  const { objectType, objectId } = event
  if (!objectId) return

  const route = buildObjectRoute(objectType, objectId)
  if (route) {
    router.push(route)
  } else {
    ElMessage.info(`对象类型 ${objectType} 暂不支持跳转`)
  }
}

function resultTagType(result: string): 'success' | 'danger' | 'warning' | undefined {
  if (result === 'SUCCESS') return 'success'
  if (result === 'FAILURE') return 'danger'
  if (result === 'REJECTED') return 'warning'
  return undefined
}

function riskTagType(risk: string | undefined): 'danger' | 'warning' | 'info' | undefined {
  if (risk === 'L3') return 'danger'
  if (risk === 'L2') return 'warning'
  if (risk === 'L1') return 'info'
  return undefined
}

function formatTime(iso: string | undefined): string {
  if (!iso) return '-'
  return new Date(iso).toLocaleString()
}

onMounted(load)
</script>

<template>
  <section class="audit-page">
    <header class="page-header">
      <div>
        <span class="page-kicker">运营与审计</span>
        <h1 class="page-title">审计查询</h1>
        <p class="page-desc">按时间、业务域、操作者、动作、风险等级与结果查询审计事件。</p>
      </div>
    </header>

    <div class="filter-panel">
      <el-form class="filter-form" inline @submit.prevent="load">
        <el-form-item label="业务域">
          <el-select v-model="filters.businessDomain" class="filter-select" clearable placeholder="全部" @change="onFilterChange">
            <el-option v-for="d in domains" :key="d" :label="d" :value="d" />
          </el-select>
        </el-form-item>
        <el-form-item label="操作者类型">
          <el-select v-model="filters.actorType" class="filter-select" clearable placeholder="全部" @change="onFilterChange">
            <el-option v-for="t in actorTypes" :key="t" :label="t" :value="t" />
          </el-select>
        </el-form-item>
        <el-form-item label="动作">
          <el-input v-model="filters.action" class="filter-input" placeholder="如 TOOL_CALL" clearable @keyup.enter="load" />
        </el-form-item>
        <el-form-item label="风险等级">
          <el-select v-model="filters.riskLevel" class="filter-select" clearable placeholder="全部" @change="onFilterChange">
            <el-option v-for="r in riskLevels" :key="r" :label="r" :value="r" />
          </el-select>
        </el-form-item>
        <el-form-item label="结果">
          <el-select v-model="filters.result" class="filter-select" clearable placeholder="全部" @change="onFilterChange">
            <el-option v-for="r in results" :key="r" :label="r" :value="r" />
          </el-select>
        </el-form-item>
        <el-form-item label="关联 ID">
          <el-input v-model="filters.correlationId" class="filter-input filter-input--wide" placeholder="correlationId" clearable @keyup.enter="load" />
        </el-form-item>
        <el-form-item label="对象类型">
          <el-input v-model="filters.objectType" class="filter-input" placeholder="如 failed_task" clearable @keyup.enter="load" />
        </el-form-item>
        <el-form-item label="对象 ID">
          <el-input v-model="filters.objectId" class="filter-input filter-input--wide" placeholder="UUID" clearable @keyup.enter="load" />
        </el-form-item>
        <el-form-item label="从">
          <el-date-picker v-model="filters.from" class="filter-date" type="datetime" placeholder="开始时间" value-format="YYYY-MM-DDTHH:mm:ss" clearable />
        </el-form-item>
        <el-form-item label="至">
          <el-date-picker v-model="filters.to" class="filter-date" type="datetime" placeholder="结束时间" value-format="YYYY-MM-DDTHH:mm:ss" clearable />
        </el-form-item>
        <el-form-item class="filter-actions">
          <el-button type="primary" @click="page = 1; load()">查询</el-button>
          <el-button @click="resetFilters">重置</el-button>
        </el-form-item>
      </el-form>
    </div>

    <div class="table-wrap">
      <el-table
        v-loading="loading"
        :data="items"
        border
        stripe
        class="audit-table"
        @row-click="openDetail"
      >
        <el-table-column prop="occurredAt" label="时间" width="180">
          <template #default="{ row }">{{ formatTime(row.occurredAt) }}</template>
        </el-table-column>
        <el-table-column prop="businessDomain" label="业务域" width="150" show-overflow-tooltip />
        <el-table-column prop="actorType" label="操作者类型" width="110" />
        <el-table-column prop="actorName" label="操作者" width="140" show-overflow-tooltip />
        <el-table-column prop="action" label="动作" width="200" show-overflow-tooltip />
        <el-table-column label="风险" width="100">
          <template #default="{ row }">
            <el-tag v-if="row.riskLevel" :type="riskTagType(row.riskLevel)" size="small">
              {{ row.riskLevel }}
            </el-tag>
            <span v-else class="muted">未标注</span>
          </template>
        </el-table-column>
        <el-table-column prop="objectType" label="对象类型" width="140" show-overflow-tooltip />
        <el-table-column label="结果" width="100">
          <template #default="{ row }">
            <el-tag :type="resultTagType(row.result)" size="small">{{ row.result }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="correlationId" label="关联 ID" width="220" show-overflow-tooltip />
      </el-table>
    </div>

    <el-empty v-if="!loading && !items.length" description="暂无审计事件" />
    <el-pagination
      v-model:current-page="page"
      :page-size="20"
      :total="total"
      layout="total,prev,pager,next"
      class="pager"
      @current-change="load"
    />

    <el-drawer v-model="drawerVisible" title="审计事件详情" size="min(560px, 100vw)" :destroy-on-close="true" class="audit-drawer">
      <div v-if="drawerLoading" v-loading="true" class="drawer-loading" />
      <el-alert v-if="drawerError" class="drawer-error" :title="drawerError" type="warning" show-icon :closable="false" />
      <div v-if="selectedEvent" class="detail-content">
        <el-descriptions :column="1" border size="small" class="detail-descriptions">
          <el-descriptions-item label="ID"><span class="identifier-value">{{ selectedEvent.id }}</span></el-descriptions-item>
          <el-descriptions-item label="时间">{{ formatTime(selectedEvent.occurredAt) }}</el-descriptions-item>
          <el-descriptions-item label="业务域">
            <el-tag size="small">{{ selectedEvent.businessDomain }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="操作者类型">{{ selectedEvent.actorType }}</el-descriptions-item>
          <el-descriptions-item label="操作者 ID"><span class="identifier-value">{{ selectedEvent.actorId ?? '-' }}</span></el-descriptions-item>
          <el-descriptions-item label="操作者名称">{{ selectedEvent.actorName ?? '-' }}</el-descriptions-item>
          <el-descriptions-item label="被操作者"><span class="identifier-value">{{ selectedEvent.subjectActorId ?? '-' }}</span></el-descriptions-item>
          <el-descriptions-item label="动作">{{ selectedEvent.action }}</el-descriptions-item>
          <el-descriptions-item label="风险等级">
            <el-tag v-if="selectedEvent.riskLevel" :type="riskTagType(selectedEvent.riskLevel)" size="small">
              {{ selectedEvent.riskLevel }}
            </el-tag>
            <span v-else class="muted">未标注</span>
          </el-descriptions-item>
          <el-descriptions-item label="对象类型">{{ selectedEvent.objectType }}</el-descriptions-item>
          <el-descriptions-item label="对象 ID">
            <el-link class="identifier-link" type="primary" @click="navigateToObject(selectedEvent!)">
              <span class="identifier-value">{{ selectedEvent.objectId }}</span>
            </el-link>
          </el-descriptions-item>
          <el-descriptions-item label="前置状态">{{ selectedEvent.fromState ?? '-' }}</el-descriptions-item>
          <el-descriptions-item label="后置状态">{{ selectedEvent.toState ?? '-' }}</el-descriptions-item>
          <el-descriptions-item label="结果">
            <el-tag :type="resultTagType(selectedEvent.result)" size="small">{{ selectedEvent.result }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="原因">{{ selectedEvent.reason ?? '-' }}</el-descriptions-item>
          <el-descriptions-item label="关联 ID"><span class="identifier-value">{{ selectedEvent.correlationId ?? '-' }}</span></el-descriptions-item>
        </el-descriptions>

        <div v-if="selectedEvent.context" class="context-section">
          <h2>上下文（脱敏摘要）</h2>
          <pre class="context-json">{{ JSON.stringify(selectedEvent.context, null, 2) }}</pre>
        </div>
      </div>
    </el-drawer>
  </section>
</template>

<style scoped>
.audit-page {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-6);
}

.page-header {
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

.page-desc {
  margin: var(--spacing-2) 0 0;
  color: var(--color-text-secondary);
  line-height: var(--line-height-body);
}

.filter-panel {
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
  margin: 0;
}

.filter-form :deep(.el-form-item) {
  margin-bottom: 0;
}

.filter-select {
  width: 180px;
}

.filter-input {
  width: 180px;
}

.filter-input--wide {
  width: 220px;
}

.filter-date {
  width: 220px;
}

.filter-actions {
  margin-left: auto;
}

.table-wrap {
  min-width: 0;
  overflow-x: auto;
}

.audit-table {
  min-width: 1240px;
  cursor: pointer;
}

.muted {
  color: var(--color-text-secondary);
}

.pager {
  align-self: flex-end;
}

.drawer-loading {
  min-height: var(--spacing-12);
}

.drawer-error {
  margin-bottom: var(--spacing-3);
}

.detail-content {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-4);
  min-width: 0;
}

.detail-descriptions {
  width: 100%;
  overflow-x: auto;
}

.detail-descriptions :deep(.el-descriptions__cell) {
  overflow-wrap: anywhere;
}

.identifier-value {
  overflow-wrap: anywhere;
  word-break: break-word;
}

.identifier-link {
  max-width: 100%;
  white-space: normal;
  text-align: left;
}

.context-section h2 {
  margin: 0 0 var(--spacing-2);
  color: var(--color-text-secondary);
  font-size: var(--font-size-h3);
  line-height: var(--line-height-heading);
}

.context-json {
  max-height: 50vh;
  margin: 0;
  padding: var(--spacing-3);
  overflow: auto;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  background: var(--color-surface-soft);
  color: var(--color-text-regular);
  font-size: var(--font-size-secondary);
  line-height: var(--line-height-body);
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  word-break: break-word;
}

@media (max-width: 767px) {
  .audit-page {
    gap: var(--spacing-4);
  }

  .page-title {
    font-size: var(--font-size-h2);
  }

  .filter-panel {
    padding: var(--spacing-3);
  }

  .filter-form {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .filter-select,
  .filter-input,
  .filter-input--wide,
  .filter-date {
    width: 100%;
  }

  .filter-actions {
    grid-column: 1 / -1;
    margin-left: 0;
  }

  .filter-actions :deep(.el-button) {
    min-width: 96px;
  }

  .pager {
    align-self: center;
  }
}
</style>
