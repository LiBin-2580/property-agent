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
  exportAuditEvents,
  getAuditEvent,
  getAuditEventStatistics,
  type AuditEventResponse,
  type AuditEventStatistics,
  type BusinessDomain,
  type AuditActorType,
  type RiskLevel,
} from '@property-agent/api-client'
import { errorMessage } from '@/shared/api/errors'
import { useAuthStore } from '@/stores/auth'
import { buildObjectRoute } from '@/shared/routes/objectRoutes'
import PrototypeStatGrid from '@/admin/components/PrototypeStatGrid.vue'

const router = useRouter()
const auth = useAuthStore()
const canExport = auth.hasAnyRole(['ROLE-001'])

// ==================== Filters ====================
const loading = ref(false)
const exportLoading = ref(false)
const statisticsLoading = ref(false)
const statisticsUnavailable = ref(false)
const statistics = ref<AuditEventStatistics | null>(null)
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
const monthlyTrend = computed(() => {
  const counts = statistics.value?.monthlyEventCounts ?? []
  const maxCount = Math.max(1, ...counts.map((item) => item.eventCount))
  return counts.map((item) => ({
    ...item,
    width: `${Math.max(item.eventCount > 0 ? 4 : 0, (item.eventCount / maxCount) * 100)}%`,
  }))
})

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
const endOfSelectedDay = new Date(2000, 0, 1, 23, 59, 59, 999)

function toApiTimestamp(value: string): string | undefined {
  if (!value) return undefined
  return new Date(value).toISOString()
}

// ==================== Detail Drawer ====================
const drawerVisible = ref(false)
const drawerLoading = ref(false)
const selectedEvent = ref<AuditEventResponse | null>(null)
const activeDetailTab = ref('overview')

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
        from: toApiTimestamp(filters.value.from),
        to: toApiTimestamp(filters.value.to),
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

async function loadStatistics() {
  statisticsLoading.value = true
  statisticsUnavailable.value = false
  statistics.value = null
  try {
    const { data } = await getAuditEventStatistics()
    if (data) statistics.value = data
    else statisticsUnavailable.value = true
  } catch {
    statisticsUnavailable.value = true
  } finally {
    statisticsLoading.value = false
  }
}

async function exportCurrentFilter() {
  if (!filters.value.from || !filters.value.to) {
    ElMessage.warning('请先填写导出起止时间')
    return
  }
  const from = new Date(filters.value.from)
  const to = new Date(filters.value.to)
  const toExclusive = new Date(to.getTime() + 1)
  const now = Date.now()
  const range = toExclusive.getTime() - from.getTime()
  if (!Number.isFinite(from.getTime()) || !Number.isFinite(to.getTime())
      || range <= 0 || range > 31 * 24 * 60 * 60 * 1000 || from.getTime() >= now) {
    ElMessage.error('时间范围无效：起点须早于终点和当前时间，且范围不超过 31 天')
    return
  }

  exportLoading.value = true
  try {
    const { data } = await exportAuditEvents({
      parseAs: 'blob',
      body: {
        from: from.toISOString(),
        to: toExclusive.toISOString(),
        businessDomain: filters.value.businessDomain || undefined,
        objectType: filters.value.objectType || undefined,
        objectId: filters.value.objectId || undefined,
        actorType: filters.value.actorType || undefined,
        actorId: filters.value.actorId || undefined,
        action: filters.value.action || undefined,
        riskLevel: filters.value.riskLevel || undefined,
        result: filters.value.result || undefined,
        correlationId: filters.value.correlationId || undefined,
      },
    })
    if (!(data instanceof Blob)) {
      ElMessage.error('服务器未返回可下载的 CSV 文件')
      return
    }
    const url = URL.createObjectURL(data)
    const link = document.createElement('a')
    link.href = url
    link.download = 'audit-events.csv'
    document.body.append(link)
    link.click()
    link.remove()
    window.setTimeout(() => URL.revokeObjectURL(url), 1000)
    ElMessage.success('审计事件已导出')
  } catch (error) {
    ElMessage.error(errorMessage(error, '导出审计事件失败'))
  } finally {
    exportLoading.value = false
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
  activeDetailTab.value = 'overview'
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

onMounted(() => {
  void load()
  void loadStatistics()
})
</script>

<template>
  <div class="audit-page">
    <header class="page-header">
      <p class="page-path">管理端 / 审计查询</p>
      <h1 class="page-title">审计查询</h1>
      <p class="page-desc">查询系统操作日志，识别风险行为，保障系统安全与合规。</p>
    </header>

    <PrototypeStatGrid :items="summaryStats" />

    <section class="audit-statistics audit-panel" aria-label="审计统计">
      <div class="panel-heading">
        <div><h2>审计趋势与安全筛查</h2><p>统计范围不受当前列表筛选和分页影响</p></div>
        <span v-if="statistics">统计截至 {{ formatTime(statistics.asOf) }}</span>
      </div>
      <div v-if="statisticsLoading" class="statistics-state" role="status">正在加载审计统计…</div>
      <div v-else-if="statisticsUnavailable" class="statistics-state statistics-error" role="alert">
        <span>统计暂不可用，请重试。</span>
        <el-button size="small" @click="loadStatistics">重试</el-button>
      </div>
      <div v-else-if="statistics" class="audit-statistics-grid">
        <article class="anomaly-summary">
          <span class="statistics-label">疑似异常登录账号</span>
          <strong>{{ statistics.suspectedAnomalyAccountCount }}</strong>
          <small>最近 30 天的筛查提示，不代表账号已被入侵</small>
        </article>
        <div class="monthly-statistics" aria-label="最近六个月审计事件趋势">
          <div v-for="month in monthlyTrend" :key="month.month" class="monthly-row">
            <span class="monthly-label">{{ month.month }}<em v-if="month.currentMonth">进行中</em></span>
            <div class="monthly-track"><span :style="{ width: month.width }" /></div>
            <strong>{{ month.eventCount }}</strong>
          </div>
        </div>
      </div>
    </section>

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
          <el-date-picker v-model="filters.to" type="datetime" placeholder="结束时间（含所选时刻）" format="YYYY-MM-DD HH:mm:ss" value-format="YYYY-MM-DDTHH:mm:ss.SSS" :default-time="endOfSelectedDay" clearable />
        </el-form-item>
        <el-form-item>
          <el-button @click="advancedFiltersVisible = !advancedFiltersVisible">{{ advancedFiltersVisible ? '收起筛选' : '更多筛选' }}</el-button>
          <el-button type="primary" @click="page = 1; load()">查询</el-button>
          <el-button v-if="canExport" type="success" :loading="exportLoading" :disabled="exportLoading" @click="exportCurrentFilter">导出 CSV</el-button>
          <el-button @click="resetFilters">重置</el-button>
        </el-form-item>
      </el-form>
      <el-alert v-if="canExport" title="导出使用当前筛选，不受列表分页影响；时间范围最多 31 天，匹配超过 10,000 条时不会生成部分文件。" type="info" :closable="false" show-icon class="export-hint" />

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
    <el-drawer v-model="drawerVisible" title="审计事件详情" size="min(860px, 96vw)" class="audit-detail-drawer" :destroy-on-close="true">
      <div v-if="drawerLoading" v-loading="true" class="drawer-loading" />
      <el-alert v-if="drawerError" :title="drawerError" type="warning" show-icon :closable="false" class="drawer-alert" />
      <template v-if="selectedEvent">
        <section class="audit-detail-hero">
          <div class="audit-detail-identity">
            <span class="audit-detail-id">{{ selectedEvent.id }}</span>
            <h2>{{ selectedEvent.action }}</h2>
            <div class="audit-detail-badges">
              <el-tag size="small" type="primary">{{ domainText(selectedEvent.businessDomain) }}</el-tag>
              <el-tag size="small" :type="resultTagType(selectedEvent.result)">{{ resultText(selectedEvent.result) }}</el-tag>
              <el-tag v-if="selectedEvent.riskLevel" size="small" :type="riskTagType(selectedEvent.riskLevel)">{{ riskText(selectedEvent.riskLevel) }}</el-tag>
              <el-tag v-else size="small" type="info">未标记风险</el-tag>
            </div>
          </div>
          <div class="audit-detail-summary-grid">
            <article class="audit-detail-summary-card"><span>发生时间</span><strong>{{ formatTime(selectedEvent.occurredAt) }}</strong><small>审计事件时间</small></article>
            <article class="audit-detail-summary-card"><span>操作人</span><strong>{{ selectedEvent.actorName || '未提供' }}</strong><small>{{ actorTypeText(selectedEvent.actorType) }}</small></article>
            <article class="audit-detail-summary-card"><span>操作对象</span><strong>{{ selectedEvent.objectType || '未提供' }}</strong><small>{{ selectedEvent.objectId ? '可查看对象详情' : '未关联对象 ID' }}</small></article>
            <article class="audit-detail-summary-card"><span>事件结果</span><strong>{{ resultText(selectedEvent.result) }}</strong><small>{{ selectedEvent.riskLevel ? riskText(selectedEvent.riskLevel) : '无风险等级标记' }}</small></article>
          </div>
        </section>

        <el-tabs v-model="activeDetailTab" class="audit-detail-tabs">
          <el-tab-pane label="事件概览" name="overview">
            <section class="audit-detail-section">
              <div class="audit-detail-section-head"><div><h3>事件信息</h3><p>记录本次操作的业务域、动作、结果与原因</p></div></div>
              <dl class="audit-detail-kv">
                <div><dt>事件 ID</dt><dd>{{ selectedEvent.id }}</dd></div>
                <div><dt>发生时间</dt><dd>{{ formatTime(selectedEvent.occurredAt) }}</dd></div>
                <div><dt>业务域</dt><dd>{{ domainText(selectedEvent.businessDomain) }}</dd></div>
                <div><dt>动作</dt><dd>{{ selectedEvent.action }}</dd></div>
                <div><dt>风险等级</dt><dd><el-tag v-if="selectedEvent.riskLevel" size="small" :type="riskTagType(selectedEvent.riskLevel)">{{ riskText(selectedEvent.riskLevel) }}</el-tag><span v-else>未标记</span></dd></div>
                <div><dt>结果</dt><dd><el-tag size="small" :type="resultTagType(selectedEvent.result)">{{ resultText(selectedEvent.result) }}</el-tag></dd></div>
                <div v-if="selectedEvent.reason" class="audit-detail-kv-full"><dt>原因</dt><dd>{{ selectedEvent.reason }}</dd></div>
              </dl>
            </section>
          </el-tab-pane>

          <el-tab-pane label="操作主体与对象" name="actors">
            <div class="audit-detail-two-column">
              <section class="audit-detail-section">
                <div class="audit-detail-section-head"><div><h3>操作主体</h3><p>发起本次审计事件的身份</p></div></div>
                <dl class="audit-detail-kv audit-detail-kv-single">
                  <div><dt>操作者类型</dt><dd>{{ actorTypeText(selectedEvent.actorType) }}</dd></div>
                  <div><dt>操作者名称</dt><dd>{{ selectedEvent.actorName || '未提供' }}</dd></div>
                  <div><dt>操作者 ID</dt><dd>{{ selectedEvent.actorId || '未提供' }}</dd></div>
                  <div><dt>被操作者 ID</dt><dd>{{ selectedEvent.subjectActorId || '未涉及' }}</dd></div>
                </dl>
              </section>
              <section class="audit-detail-section">
                <div class="audit-detail-section-head"><div><h3>业务对象</h3><p>事件实际关联的对象</p></div></div>
                <dl class="audit-detail-kv audit-detail-kv-single">
                  <div><dt>对象类型</dt><dd>{{ selectedEvent.objectType || '未提供' }}</dd></div>
                  <div><dt>对象 ID</dt><dd><el-link v-if="selectedEvent.objectId" type="primary" @click="navigateToObject(selectedEvent)">{{ selectedEvent.objectId }}</el-link><span v-else>未关联对象</span></dd></div>
                </dl>
              </section>
            </div>
          </el-tab-pane>

          <el-tab-pane label="状态与关联" name="state">
            <section class="audit-detail-section">
              <div class="audit-detail-section-head"><div><h3>状态变化</h3><p>仅当事件记录了状态变化时展示</p></div></div>
              <div v-if="selectedEvent.fromState || selectedEvent.toState" class="audit-state-transition">
                <div><span>前置状态</span><strong>{{ selectedEvent.fromState || '未提供' }}</strong></div>
                <span class="audit-state-arrow" aria-hidden="true">→</span>
                <div><span>后置状态</span><strong>{{ selectedEvent.toState || '未提供' }}</strong></div>
              </div>
              <el-empty v-else description="该事件未记录状态变化" :image-size="56" />
              <dl class="audit-detail-kv audit-detail-kv-single audit-correlation-row">
                <div><dt>关联 ID</dt><dd>{{ selectedEvent.correlationId || '未关联' }}</dd></div>
              </dl>
            </section>
          </el-tab-pane>

          <el-tab-pane label="脱敏上下文" name="context">
            <section class="audit-detail-section">
              <div class="audit-detail-section-head"><div><h3>上下文摘要</h3><p>仅展示审计接口返回的脱敏摘要</p></div></div>
              <pre v-if="selectedEvent.context" class="context-json">{{ JSON.stringify(selectedEvent.context, null, 2) }}</pre>
              <el-empty v-else description="该事件没有附加上下文摘要" :image-size="56" />
            </section>
          </el-tab-pane>
        </el-tabs>
      </template>
    </el-drawer>
  </div>
</template>

<style scoped>
.audit-page {
  display: grid;
  gap: var(--spacing-5);
}
.audit-statistics { margin-top: var(--spacing-4); }
.audit-statistics .panel-heading { align-items: flex-start; }
.audit-statistics .panel-heading h2 { margin: 0; }
.audit-statistics .panel-heading p { margin: var(--spacing-1) 0 0; color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.statistics-state { display: flex; align-items: center; justify-content: center; gap: var(--spacing-3); min-height: 112px; color: var(--color-text-secondary); }
.statistics-error { color: var(--color-danger-text); }
.audit-statistics-grid { display: grid; grid-template-columns: minmax(180px, 0.7fr) minmax(0, 2fr); gap: var(--spacing-5); align-items: stretch; }
.anomaly-summary { display: grid; align-content: center; gap: var(--spacing-2); padding: var(--spacing-4); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-surface-soft); }
.statistics-label, .anomaly-summary small { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.anomaly-summary strong { color: var(--color-text-primary); font-size: var(--font-size-h1); line-height: 1.15; }
.monthly-statistics { display: grid; gap: var(--spacing-3); align-content: center; }
.monthly-row { display: grid; grid-template-columns: 96px minmax(0, 1fr) 56px; gap: var(--spacing-3); align-items: center; }
.monthly-label { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.monthly-label em { display: inline-block; margin-left: var(--spacing-1); color: var(--color-brand-700); font-style: normal; }
.monthly-track { height: 10px; overflow: hidden; border-radius: var(--radius-pill); background: var(--color-surface-soft); }
.monthly-track span { display: block; height: 100%; min-width: 0; border-radius: inherit; background: var(--color-brand-600); transition: width 180ms ease; }
.monthly-row strong { color: var(--color-text-primary); font-size: var(--font-size-secondary); text-align: right; }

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

.export-hint {
  margin-top: var(--spacing-3);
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

.audit-detail-drawer :deep(.el-drawer__body) { padding: 0 var(--spacing-4) var(--spacing-4); overflow-x: hidden; }
.audit-detail-hero { display: grid; gap: var(--spacing-4); padding: var(--spacing-5); margin: 0 calc(-1 * var(--spacing-4)) var(--spacing-4); border-bottom: 1px solid var(--color-border); background: linear-gradient(135deg, var(--color-surface) 0%, var(--color-surface-soft) 100%); }
.audit-detail-identity { min-width: 0; }
.audit-detail-id { display: inline-flex; max-width: 100%; overflow-wrap: anywhere; padding: 4px 8px; border: 1px solid var(--color-border); border-radius: var(--radius-sm); background: var(--color-surface); color: var(--color-brand-700); font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; font-size: var(--font-size-secondary); }
.audit-detail-identity h2 { margin: var(--spacing-2) 0 0; overflow-wrap: anywhere; color: var(--color-text-primary); font-size: var(--font-size-h2); }
.audit-detail-badges { display: flex; flex-wrap: wrap; gap: var(--spacing-2); margin-top: var(--spacing-3); }
.audit-detail-summary-grid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: var(--spacing-3); }
.audit-detail-summary-card { display: grid; min-width: 0; gap: var(--spacing-1); padding: var(--spacing-3); border: 1px solid var(--color-border); border-radius: var(--radius-sm); background: var(--color-surface-soft); }
.audit-detail-summary-card span, .audit-detail-summary-card small { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.audit-detail-summary-card strong { overflow-wrap: anywhere; color: var(--color-text-primary); font-size: var(--font-size-body); }
.audit-detail-tabs { padding: 0 var(--spacing-1); }
.audit-detail-tabs :deep(.el-tabs__header) { position: sticky; top: 0; z-index: 2; margin-bottom: var(--spacing-4); background: var(--color-surface); }
.audit-detail-tabs :deep(.el-tabs__content) { overflow: visible; }
.audit-detail-section { min-width: 0; padding: var(--spacing-5); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-surface); }
.audit-detail-section-head { display: flex; align-items: flex-start; justify-content: space-between; gap: var(--spacing-3); margin-bottom: var(--spacing-4); }
.audit-detail-section-head h3 { margin: 0; color: var(--color-text-primary); font-size: var(--font-size-h3); }
.audit-detail-section-head h3::before { display: inline-block; width: 3px; height: 18px; margin-right: var(--spacing-2); border-radius: var(--radius-pill); background: var(--color-brand-600); content: ''; vertical-align: -3px; }
.audit-detail-section-head p { margin: var(--spacing-1) 0 0; color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.audit-detail-kv { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); margin: 0; border-top: 1px solid var(--color-border); border-left: 1px solid var(--color-border); }
.audit-detail-kv > div { min-width: 0; padding: var(--spacing-3); border-right: 1px solid var(--color-border); border-bottom: 1px solid var(--color-border); }
.audit-detail-kv dt { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.audit-detail-kv dd { margin: var(--spacing-1) 0 0; overflow-wrap: anywhere; color: var(--color-text-primary); }
.audit-detail-kv-single { grid-template-columns: 1fr; }
.audit-detail-kv-full { grid-column: 1 / -1; }
.audit-detail-two-column { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: var(--spacing-4); align-items: start; }
.audit-state-transition { display: grid; grid-template-columns: minmax(0, 1fr) auto minmax(0, 1fr); gap: var(--spacing-3); align-items: center; padding: var(--spacing-4); border: 1px solid var(--color-border); border-radius: var(--radius-sm); background: var(--color-surface-soft); }
.audit-state-transition div { display: grid; gap: var(--spacing-1); min-width: 0; }
.audit-state-transition span { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.audit-state-transition strong { overflow-wrap: anywhere; color: var(--color-text-primary); }
.audit-state-arrow { color: var(--color-brand-600) !important; font-size: var(--font-size-h2) !important; }
.audit-correlation-row { margin-top: var(--spacing-4); }

.context-json {
  background: var(--color-surface-soft);
  width: 100%;
  box-sizing: border-box;
  padding: var(--spacing-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  font-size: var(--font-size-caption);
  overflow-x: auto;
  white-space: pre-wrap;
  word-break: break-all;
  max-height: min(55vh, 520px);
  color: var(--color-text-primary);
}

.drawer-loading {
  height: 200px;
}

.drawer-alert {
  margin-bottom: var(--spacing-3);
}
@media (max-width: 1050px) { .audit-results-grid { grid-template-columns: 1fr; } .audit-statistics-grid { grid-template-columns: 1fr; } }
@media (max-width: 760px) { .audit-detail-summary-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); } .audit-detail-two-column { grid-template-columns: 1fr; } .audit-detail-kv { grid-template-columns: 1fr; } .audit-detail-kv-full { grid-column: auto; } .monthly-row { grid-template-columns: 82px minmax(0, 1fr) 42px; gap: var(--spacing-2); } }
</style>
