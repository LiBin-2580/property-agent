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
import { computed, ref, onMounted } from 'vue'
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
import PrototypeStatGrid from '@/admin/components/PrototypeStatGrid.vue'

const router = useRouter()

// ==================== Filters ====================
const loading = ref(false)
const items = ref<AuditEventResponse[]>([])
const total = ref(0)
const page = ref(1)
const advancedFiltersVisible = ref(false)
const summaryStats = computed(() => [
  { label: '审计事件', value: loading.value ? '—' : total.value, note: '当前筛选结果', tone: 'brand' as const, icon: 'document' as const },
  { label: '高风险', value: loading.value ? '—' : items.value.filter((item) => item.riskLevel === 'L3').length, note: '当前页事件', tone: 'danger' as const, icon: 'alert' as const },
  { label: '已拒绝', value: loading.value ? '—' : items.value.filter((item) => item.result === 'REJECTED').length, note: '当前页事件', tone: 'warning' as const, icon: 'clock' as const },
  { label: '操作人', value: loading.value ? '—' : new Set(items.value.map((item) => item.actorName).filter(Boolean)).size, note: '当前页去重人数', tone: 'ai' as const, icon: 'people' as const },
])
const pageRiskCounts = computed(() => [
  { label: '高风险', count: items.value.filter((item) => item.riskLevel === 'L3').length, tone: 'danger' },
  { label: '中风险', count: items.value.filter((item) => item.riskLevel === 'L2').length, tone: 'warning' },
  { label: '低风险', count: items.value.filter((item) => item.riskLevel === 'L1').length, tone: 'brand' },
])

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
const DOMAIN_TEXT: Record<BusinessDomain, string> = {
  IDENTITY: '账号与身份', PROPERTY: '小区台账', CUSTOMER_SERVICE: '客服中心', WORK_ORDER: '工单',
  BILLING: '收费', COLLECTION: '催缴', APPROVAL: '审批', AGENT: 'Agent', OPERATIONS: '运营', SECURITY: '安全',
}
const ACTOR_TYPE_TEXT: Record<AuditActorType, string> = { STAFF: '物业员工', OWNER: '业主', AGENT: 'Agent', SYSTEM: '系统', WORKER: '维修人员' }
const RESULT_TEXT: Record<string, string> = { SUCCESS: '成功', FAILURE: '失败', REJECTED: '已拒绝' }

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

function riskText(risk: string | undefined): string {
  return ({ L1: 'L1 自动执行', L2: 'L2 人工审批', L3: 'L3 人工处理' } as Record<string, string>)[risk || ''] || risk || '-'
}
function riskFilterText(risk: RiskLevel): string { return ({ L1: '低风险 · L1', L2: '中风险 · L2', L3: '高风险 · L3' } as Record<RiskLevel, string>)[risk] }

function resultText(result: string): string {
  return RESULT_TEXT[result] || result
}

function domainText(domain: string | undefined): string { return domain ? DOMAIN_TEXT[domain as BusinessDomain] || domain : '-' }
function actorTypeText(actorType: string | undefined): string { return actorType ? ACTOR_TYPE_TEXT[actorType as AuditActorType] || actorType : '-' }

function formatTime(iso: string | undefined): string {
  if (!iso) return '-'
  return new Date(iso).toLocaleString()
}

onMounted(load)
</script>

<template>
  <div class="audit-page">
    <header class="page-header">
      <p class="page-path">管理端 / 审计查询</p>
      <h1 class="page-title">审计查询</h1>
      <p class="page-desc">查询系统操作日志，识别风险行为，保障系统安全与合规。</p>
    </header>

    <PrototypeStatGrid :items="summaryStats" />

    <section class="audit-panel" aria-label="审计日志查询">
      <div class="panel-heading"><h2>审计日志查询</h2><span>当前筛选共 {{ total }} 条</span></div>
      <!-- Filters -->
      <el-form inline class="filter-form" @submit.prevent="load">
        <el-form-item label="业务域">
          <el-select v-model="filters.businessDomain" class="filter-select" clearable placeholder="全部模块" @change="onFilterChange">
            <el-option v-for="d in domains" :key="d" :label="domainText(d)" :value="d" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="advancedFiltersVisible" label="操作者类型">
          <el-select v-model="filters.actorType" class="filter-select" clearable placeholder="全部" @change="onFilterChange">
            <el-option v-for="t in actorTypes" :key="t" :label="actorTypeText(t)" :value="t" />
          </el-select>
        </el-form-item>
        <el-form-item label="动作">
          <el-input v-model="filters.action" placeholder="如 TOOL_CALL" clearable @keyup.enter="load" />
        </el-form-item>
        <el-form-item label="风险等级">
          <el-select v-model="filters.riskLevel" class="filter-select" clearable placeholder="全部" @change="onFilterChange">
            <el-option v-for="r in riskLevels" :key="r" :label="riskFilterText(r)" :value="r" />
          </el-select>
        </el-form-item>
        <el-form-item label="结果">
          <el-select v-model="filters.result" class="filter-select" clearable placeholder="全部" @change="onFilterChange">
            <el-option v-for="r in results" :key="r" :label="RESULT_TEXT[r]" :value="r" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="advancedFiltersVisible" label="操作人 ID">
          <el-input v-model="filters.actorId" placeholder="请输入操作人 ID" clearable @keyup.enter="load" />
        </el-form-item>
        <el-form-item v-if="advancedFiltersVisible" label="关联 ID">
          <el-input v-model="filters.correlationId" placeholder="correlationId" clearable @keyup.enter="load" />
        </el-form-item>
        <el-form-item v-if="advancedFiltersVisible" label="对象类型">
          <el-input v-model="filters.objectType" placeholder="如 failed_task" clearable @keyup.enter="load" />
        </el-form-item>
        <el-form-item v-if="advancedFiltersVisible" label="对象 ID">
          <el-input v-model="filters.objectId" placeholder="UUID" clearable @keyup.enter="load" />
        </el-form-item>
        <el-form-item label="从">
          <el-date-picker v-model="filters.from" type="datetime" placeholder="开始时间" value-format="YYYY-MM-DDTHH:mm:ss" clearable />
        </el-form-item>
        <el-form-item label="至">
          <el-date-picker v-model="filters.to" type="datetime" placeholder="结束时间" value-format="YYYY-MM-DDTHH:mm:ss" clearable />
        </el-form-item>
        <el-form-item>
          <el-button @click="advancedFiltersVisible = !advancedFiltersVisible">{{ advancedFiltersVisible ? '收起筛选' : '更多筛选' }}</el-button>
          <el-button type="primary" @click="page = 1; load()">查询</el-button>
          <el-button @click="resetFilters">重置</el-button>
        </el-form-item>
      </el-form>

      <div class="audit-results-grid">
        <div class="audit-results-main">
          <!-- Table -->
          <el-table v-loading="loading" :data="items" border class="audit-table" @row-click="openDetail">
            <el-table-column prop="occurredAt" label="时间" width="180">
              <template #default="{ row }">{{ formatTime(row.occurredAt) }}</template>
            </el-table-column>
            <el-table-column label="业务域" width="125"><template #default="{ row }">{{ domainText(row.businessDomain) }}</template></el-table-column>
            <el-table-column label="操作者类型" width="100"><template #default="{ row }">{{ actorTypeText(row.actorType) }}</template></el-table-column>
            <el-table-column prop="actorName" label="操作者" width="120" show-overflow-tooltip />
            <el-table-column prop="action" label="动作" width="170" show-overflow-tooltip />
            <el-table-column label="风险" width="110">
              <template #default="{ row }">
                <el-tag v-if="row.riskLevel" :type="riskTagType(row.riskLevel)" size="small">
                  {{ riskText(row.riskLevel) }}
                </el-tag>
                <span v-else>-</span>
              </template>
            </el-table-column>
            <el-table-column prop="objectType" label="对象类型" width="110" show-overflow-tooltip />
            <el-table-column label="结果" width="90">
              <template #default="{ row }">
                <el-tag :type="resultTagType(row.result)" size="small">{{ resultText(row.result) }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="70">
              <template #default="{ row }">
                <el-button link type="primary" @click.stop="openDetail(row as AuditEventResponse)">详情</el-button>
              </template>
            </el-table-column>
          </el-table>

          <el-empty v-if="!loading && !items.length" description="暂无审计事件" />
          <el-pagination
            v-model:current-page="page"
            :page-size="20" :total="total"
            layout="total,prev,pager,next"
            @current-change="load"
          />
        </div>
        <aside class="audit-insights" aria-label="当前页审计摘要">
          <section class="insight-panel">
            <h3>事件时间线 <span>本页</span></h3>
            <el-empty v-if="!items.length" description="暂无事件" :image-size="52" />
            <ol v-else class="event-timeline">
              <li v-for="event in items.slice(0, 5)" :key="event.id" :class="`result-${event.result.toLowerCase()}`">
                <strong>{{ event.actorName || event.actorType }} {{ event.action }}</strong>
                <span>{{ formatTime(event.occurredAt) }} · {{ domainText(event.businessDomain) }}</span>
              </li>
            </ol>
          </section>
          <section class="insight-panel">
            <h3>风险等级分布 <span>当前页</span></h3>
            <div v-for="risk in pageRiskCounts" :key="risk.label" class="risk-row">
              <span class="risk-dot" :class="`risk-${risk.tone}`" />
              <span>{{ risk.label }}</span>
              <strong>{{ risk.count }}</strong>
            </div>
          </section>
          <section class="insight-panel">
            <h3>最近异常</h3>
            <el-empty v-if="!items.some((event) => event.result !== 'SUCCESS')" description="本页暂无异常事件" :image-size="52" />
            <div v-for="event in items.filter((entry) => entry.result !== 'SUCCESS').slice(0, 4)" :key="event.id" class="anomaly-row">
              <el-tag :type="resultTagType(event.result)" size="small">{{ resultText(event.result) }}</el-tag>
              <span>{{ event.action }} · {{ formatTime(event.occurredAt) }}</span>
            </div>
          </section>
        </aside>
      </div>
    </section>

    <!-- Detail Drawer -->
    <el-drawer v-model="drawerVisible" title="审计事件详情" size="min(560px, 100vw)" :destroy-on-close="true">
      <div v-if="drawerLoading" v-loading="true" class="drawer-loading" />
      <el-alert v-if="drawerError" :title="drawerError" type="warning" show-icon :closable="false" class="drawer-alert" />
      <div v-if="selectedEvent" class="detail-content">
        <el-descriptions :column="1" border size="small">
          <el-descriptions-item label="ID">{{ selectedEvent.id }}</el-descriptions-item>
          <el-descriptions-item label="时间">{{ formatTime(selectedEvent.occurredAt) }}</el-descriptions-item>
          <el-descriptions-item label="业务域">
            <el-tag size="small">{{ domainText(selectedEvent.businessDomain) }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="操作者类型">{{ actorTypeText(selectedEvent.actorType) }}</el-descriptions-item>
          <el-descriptions-item label="操作者 ID">{{ selectedEvent.actorId ?? '-' }}</el-descriptions-item>
          <el-descriptions-item label="操作者名称">{{ selectedEvent.actorName ?? '-' }}</el-descriptions-item>
          <el-descriptions-item label="被操作者">{{ selectedEvent.subjectActorId ?? '-' }}</el-descriptions-item>
          <el-descriptions-item label="动作">{{ selectedEvent.action }}</el-descriptions-item>
          <el-descriptions-item label="风险等级">
            <el-tag v-if="selectedEvent.riskLevel" :type="riskTagType(selectedEvent.riskLevel)" size="small">
              {{ riskText(selectedEvent.riskLevel) }}
            </el-tag>
            <span v-else>-</span>
          </el-descriptions-item>
          <el-descriptions-item label="对象类型">{{ selectedEvent.objectType }}</el-descriptions-item>
          <el-descriptions-item label="对象 ID">
            <el-link type="primary" @click="navigateToObject(selectedEvent!)">
              {{ selectedEvent.objectId }}
            </el-link>
          </el-descriptions-item>
          <el-descriptions-item label="前置状态">{{ selectedEvent.fromState ?? '-' }}</el-descriptions-item>
          <el-descriptions-item label="后置状态">{{ selectedEvent.toState ?? '-' }}</el-descriptions-item>
          <el-descriptions-item label="结果">
            <el-tag :type="resultTagType(selectedEvent.result)" size="small">{{ resultText(selectedEvent.result) }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="原因">{{ selectedEvent.reason ?? '-' }}</el-descriptions-item>
          <el-descriptions-item label="关联 ID">{{ selectedEvent.correlationId ?? '-' }}</el-descriptions-item>
        </el-descriptions>

        <div v-if="selectedEvent.context" class="context-section">
          <h4>上下文（脱敏摘要）</h4>
          <pre class="context-json">{{ JSON.stringify(selectedEvent.context, null, 2) }}</pre>
        </div>
      </div>
    </el-drawer>
  </div>
</template>

<style scoped>
.audit-page {
  display: grid;
  gap: var(--spacing-5);
}

.page-header {
  margin-bottom: 0;
}

.page-title {
  margin: var(--spacing-1) 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h1);
  line-height: var(--line-height-h1);
}

.page-path { margin: 0; color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.audit-panel { min-width: 0; padding: var(--spacing-5); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-surface); }
.panel-heading { display: flex; align-items: center; justify-content: space-between; gap: var(--spacing-3); margin-bottom: var(--spacing-4); }
.panel-heading h2 { margin: 0; font-size: var(--font-size-h3); }
.panel-heading h2::before { display: inline-block; width: 3px; height: 18px; margin-right: var(--spacing-2); border-radius: var(--radius-full); background: var(--color-brand-600); content: ''; vertical-align: -3px; }
.panel-heading span { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.audit-panel :deep(.el-table th.el-table__cell) { background: var(--color-surface-soft); }
.audit-results-grid { display: grid; grid-template-columns: minmax(0, 2fr) minmax(260px, .9fr); gap: var(--spacing-4); align-items: start; }
.audit-results-main { min-width: 0; }
.audit-insights { display: grid; gap: var(--spacing-4); }
.insight-panel { min-width: 0; padding: var(--spacing-4); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-surface); }
.insight-panel h3 { display: flex; justify-content: space-between; margin: 0 0 var(--spacing-3); font-size: var(--font-size-h3); }
.insight-panel h3 span { color: var(--color-text-secondary); font-size: var(--font-size-secondary); font-weight: 400; }
.event-timeline { display: grid; gap: var(--spacing-3); margin: 0; padding: 0 0 0 var(--spacing-4); list-style: none; border-left: 2px solid var(--color-border); }
.event-timeline li { display: grid; gap: var(--spacing-1); position: relative; }
.event-timeline li::before { position: absolute; left: calc(-1 * var(--spacing-4) - 5px); top: 4px; width: 8px; height: 8px; border-radius: 50%; background: var(--color-brand-600); content: ''; }
.event-timeline li.result-failure::before, .event-timeline li.result-rejected::before { background: var(--color-danger); }
.event-timeline strong { overflow: hidden; color: var(--color-text-primary); font-size: var(--font-size-secondary); text-overflow: ellipsis; white-space: nowrap; }
.event-timeline span { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.risk-row { display: grid; grid-template-columns: auto 1fr auto; align-items: center; gap: var(--spacing-2); padding: var(--spacing-2) 0; border-bottom: 1px solid var(--color-border); color: var(--color-text-secondary); }
.risk-row:last-child { border-bottom: 0; }
.risk-row strong { color: var(--color-text-primary); }
.risk-dot { width: 9px; height: 9px; border-radius: 50%; background: var(--color-brand-600); }
.risk-dot.risk-danger { background: var(--color-danger); }
.risk-dot.risk-warning { background: var(--color-warning); }
.anomaly-row { display: flex; align-items: center; gap: var(--spacing-2); padding: var(--spacing-2) 0; border-bottom: 1px solid var(--color-border); }
.anomaly-row span { overflow: hidden; color: var(--color-text-secondary); font-size: var(--font-size-secondary); text-overflow: ellipsis; white-space: nowrap; }

.page-desc {
  margin: var(--spacing-1) 0 0;
  color: var(--color-text-secondary);
}

.filter-form {
  margin: 0;
}

.filter-select {
  width: 180px;
}

.audit-table {
  cursor: pointer;
}

.el-pagination {
  justify-content: flex-end;
}

.detail-content {
  display: grid;
  gap: var(--spacing-4);
}

.context-section h4 {
  margin: var(--spacing-2) 0;
  font-size: var(--font-size-secondary);
  color: var(--color-text-secondary);
}

.context-json {
  background: var(--color-surface-soft);
  padding: var(--spacing-2);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  font-size: var(--font-size-caption);
  overflow-x: auto;
  white-space: pre-wrap;
  word-break: break-all;
  max-height: 300px;
}

.drawer-loading {
  height: 200px;
}

.drawer-alert {
  margin-bottom: var(--spacing-3);
}
@media (max-width: 1050px) { .audit-results-grid { grid-template-columns: 1fr; } }
</style>
