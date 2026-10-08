<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import {
  createOwnerNotificationBatch,
  getOwnerNotificationBatch,
  listBuildings,
  listOwnerAccounts,
  previewOwnerNotificationBatch,
  type OwnerNotificationAudience,
  type OwnerNotificationBatchResponse,
  type OwnerNotificationPreviewResponse,
  type OwnerAccountResponse,
  type BuildingResponse,
} from '@property-agent/api-client'
import { errorMessage } from '@/shared/api/errors'

const scope = ref<OwnerNotificationAudience['scope']>('COMMUNITY')
const title = ref('')
const content = ref('')
const buildingIds = ref<string[]>([])
const ownerAccountIds = ref<string[]>([])
const buildings = ref<BuildingResponse[]>([])
const accounts = ref<OwnerAccountResponse[]>([])
const accountQuery = ref('')
const loadingOptions = ref(false)
const loadingAccounts = ref(false)
const previewing = ref(false)
const submitting = ref(false)
const preview = ref<OwnerNotificationPreviewResponse | null>(null)
const batch = ref<OwnerNotificationBatchResponse | null>(null)
const batchLoading = ref(false)
const requestError = ref('')
let pollTimer: ReturnType<typeof window.setTimeout> | undefined
let pollGeneration = 0

const audience = computed<OwnerNotificationAudience>(() => {
  if (scope.value === 'BUILDINGS') return { scope: scope.value, buildingIds: buildingIds.value }
  if (scope.value === 'ACCOUNTS') return { scope: scope.value, ownerAccountIds: ownerAccountIds.value }
  return { scope: 'COMMUNITY' }
})
const canPreview = computed(() => title.value.trim() && content.value.trim()
  && (scope.value === 'COMMUNITY' || (scope.value === 'BUILDINGS' ? buildingIds.value.length > 0 : ownerAccountIds.value.length > 0)))

async function loadBuildings() {
  loadingOptions.value = true
  try {
    const { data } = await listBuildings()
    buildings.value = data ?? []
  } catch (error) {
    requestError.value = errorMessage(error, '楼栋列表加载失败')
  } finally {
    loadingOptions.value = false
  }
}

async function searchAccounts(keyword = accountQuery.value) {
  loadingAccounts.value = true
  try {
    const { data } = await listOwnerAccounts({ query: { keyword: keyword || undefined, offset: 0, limit: 100 } })
    accounts.value = data?.items ?? []
  } catch (error) {
    requestError.value = errorMessage(error, '业主账号加载失败')
  } finally {
    loadingAccounts.value = false
  }
}

function invalidatePreview() {
  preview.value = null
}

async function makePreview() {
  if (!canPreview.value) return
  previewing.value = true
  requestError.value = ''
  batch.value = null
  try {
    const { data } = await previewOwnerNotificationBatch({
      body: { title: title.value.trim(), content: content.value.trim(), audience: audience.value },
    })
    preview.value = data ?? null
  } catch (error) {
    requestError.value = errorMessage(error, '预览失败，请检查受众后重试')
  } finally {
    previewing.value = false
  }
}

async function submitBatch() {
  if (!preview.value || !canPreview.value) return
  submitting.value = true
  requestError.value = ''
  try {
    const { data } = await createOwnerNotificationBatch({
      headers: { 'Idempotency-Key': globalThis.crypto.randomUUID() },
      body: {
        title: title.value.trim(), content: content.value.trim(), audience: audience.value,
        previewFingerprint: preview.value.previewFingerprint,
      },
    })
    batch.value = data ?? null
    preview.value = null
    if (batch.value?.status === 'RUNNING') pollBatch(batch.value.id)
  } catch (error) {
    requestError.value = errorMessage(error, '受理失败。若提示预览过期，请重新预览后确认')
  } finally {
    submitting.value = false
  }
}

async function pollBatch(id: string) {
  if (pollTimer) window.clearTimeout(pollTimer)
  const generation = ++pollGeneration
  batchLoading.value = true
  try {
    const { data } = await getOwnerNotificationBatch({ path: { batchId: id } })
    if (generation !== pollGeneration || !data) return
    batch.value = data
    if (data.status === 'RUNNING') pollTimer = window.setTimeout(() => pollBatch(id), 2000)
  } catch (error) {
    requestError.value = errorMessage(error, '批次状态查询失败；可稍后重试查询')
  } finally {
    if (generation === pollGeneration) batchLoading.value = false
  }
}

function resumePolling() {
  if (batch.value?.status === 'RUNNING') pollBatch(batch.value.id)
}

watch([scope, title, content, buildingIds, ownerAccountIds], invalidatePreview, { deep: true })
watch(scope, (value) => {
  if (value === 'BUILDINGS' && buildings.value.length === 0) void loadBuildings()
  if (value === 'ACCOUNTS' && accounts.value.length === 0) void searchAccounts('')
})
onMounted(() => { if (scope.value === 'BUILDINGS') void loadBuildings() })
onBeforeUnmount(() => { pollGeneration++; if (pollTimer) window.clearTimeout(pollTimer) })
</script>

<template>
  <div class="notice-page">
    <div class="page-heading">
      <div>
        <p class="eyebrow">物业服务 · 站内公告</p>
        <h1>业主公告</h1>
        <p class="intro">公告只在业主 Web 消息页展示，不发送短信、微信或邮件。请只发布物业公共服务和维修安排。</p>
      </div>
      <el-tag type="info" effect="plain">仅 ROLE-001</el-tag>
    </div>

    <el-alert v-if="requestError" :title="requestError" type="error" show-icon :closable="false" class="notice-alert" />

    <el-card shadow="never" class="notice-card">
      <template #header><strong>编写公告</strong></template>
      <el-form label-position="top">
        <el-form-item label="标题">
          <el-input v-model="title" maxlength="100" show-word-limit placeholder="例如：本周电梯检修安排" />
        </el-form-item>
        <el-form-item label="正文">
          <el-input v-model="content" type="textarea" :rows="5" maxlength="1000" show-word-limit placeholder="填写物业服务或公共设施维护信息" />
        </el-form-item>
        <el-form-item label="接收范围">
          <el-radio-group v-model="scope">
            <el-radio value="COMMUNITY">整个小区</el-radio>
            <el-radio value="BUILDINGS">指定楼栋</el-radio>
            <el-radio value="ACCOUNTS">指定业主账号</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item v-if="scope === 'BUILDINGS'" label="楼栋">
          <el-select v-model="buildingIds" multiple filterable :loading="loadingOptions" placeholder="选择楼栋" class="audience-select">
            <el-option v-for="building in buildings" :key="building.id" :label="building.name" :value="building.id" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="scope === 'ACCOUNTS'" label="业主账号">
          <el-select v-model="ownerAccountIds" multiple filterable remote reserve-keyword :remote-method="searchAccounts" :loading="loadingAccounts" placeholder="按姓名或手机号搜索" class="audience-select">
            <el-option v-for="account in accounts" :key="account.id" :label="`${account.contactName || '业主'} · ${account.id.slice(0, 8)}`" :value="account.id" />
          </el-select>
        </el-form-item>
      </el-form>
      <div class="actions">
        <el-button type="primary" :loading="previewing" :disabled="!canPreview" @click="makePreview">预览收件人</el-button>
        <span class="helper">每批最多 1000 个有效账号；每个账号最多接收一份。</span>
      </div>
    </el-card>

    <el-card v-if="preview" shadow="never" class="notice-card">
      <template #header><div class="card-heading"><strong>确认公告与收件人</strong><el-tag>{{ preview.recipientCount }} 人</el-tag></div></template>
      <h2 class="preview-title">{{ title.trim() }}</h2>
      <p class="preview-content">{{ content.trim() }}</p>
      <el-table :data="preview.recipients" max-height="300" size="small" aria-label="公告收件人预览">
        <el-table-column prop="contactName" label="业主" />
        <el-table-column prop="ownerAccountId" label="账号 ID" min-width="270" />
      </el-table>
      <div class="actions">
        <el-button @click="makePreview">重新预览</el-button>
        <el-button type="primary" :loading="submitting" @click="submitBatch">确认并受理</el-button>
      </div>
    </el-card>

    <el-card v-if="batch" shadow="never" class="notice-card">
      <template #header><div class="card-heading"><strong>批次进度</strong><el-tag :type="batch.status === 'COMPLETED' ? 'success' : batch.status === 'INTERRUPTED' ? 'danger' : 'warning'">{{ batch.status }}</el-tag></div></template>
      <p>{{ batch.title }}</p>
      <p class="counts">总计 {{ batch.recipientCount }} · 已入箱 {{ batch.sentCount }} · 已跳过 {{ batch.skippedCount }} · 失败 {{ batch.failedCount }} · 待处理 {{ batch.pendingCount }}</p>
      <el-progress :percentage="batch.recipientCount ? Math.round((batch.sentCount + batch.skippedCount + batch.failedCount) * 100 / batch.recipientCount) : 0" :status="batch.status === 'INTERRUPTED' ? 'exception' : undefined" />
      <div v-loading="batchLoading" class="batch-items">
        <el-table :data="batch.items" max-height="320" size="small">
          <el-table-column prop="ownerAccountId" label="业主账号 ID" min-width="270" />
          <el-table-column prop="status" label="状态" width="120" />
          <el-table-column prop="errorCode" label="错误分类" width="220" />
        </el-table>
      </div>
      <el-alert v-if="batch.status === 'INTERRUPTED'" title="批次已中断。请重新预览未完成或失败的账号，再创建新批次。" type="warning" :closable="false" />
      <div class="actions"><el-button v-if="batch.status !== 'COMPLETED'" @click="resumePolling">刷新进度</el-button></div>
    </el-card>
  </div>
</template>

<style scoped>
.notice-page { display: grid; gap: var(--spacing-lg); max-width: 1080px; margin: 0 auto; }
.page-heading, .card-heading, .actions { display: flex; align-items: center; justify-content: space-between; gap: var(--spacing-md); }
.page-heading h1 { margin: 0; font-size: var(--font-size-xl); color: var(--color-text-primary); }
.eyebrow { margin: 0 0 var(--spacing-xs); color: var(--color-brand); font-size: var(--font-size-sm); }
.intro, .helper { color: var(--color-text-secondary); font-size: var(--font-size-sm); }
.notice-card { border-color: var(--color-border); }
.notice-alert { margin-bottom: var(--spacing-sm); }
.audience-select { width: min(100%, 600px); }
.actions { justify-content: flex-start; margin-top: var(--spacing-md); flex-wrap: wrap; }
.preview-title { margin: 0 0 var(--spacing-sm); }
.preview-content { white-space: pre-wrap; line-height: 1.7; }
.counts { color: var(--color-text-secondary); }
.batch-items { margin: var(--spacing-md) 0; }
@media (max-width: 720px) { .page-heading, .card-heading { align-items: flex-start; flex-direction: column; } }
</style>
