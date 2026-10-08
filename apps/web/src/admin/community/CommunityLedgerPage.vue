<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { getCommunity, getCommunityLastEdit, listBuildings, listUnits, updateCommunity, type BuildingResponse, type CommunityResponse } from '@property-agent/api-client'
import { useAuthStore } from '@/stores/auth'
import { errorMessage } from '@/shared/api/errors'
import BuildingSection from './components/BuildingSection.vue'
import UnitSection from './components/UnitSection.vue'
import PrototypeStatGrid from '@/admin/components/PrototypeStatGrid.vue'

const auth = useAuthStore()
const canEdit = auth.hasAnyRole(['ROLE-001'])
// 台账最近编辑时间仅 ROLE-001/002（契约 x-roles）；前端不发无效请求，服务端仍强制校验
const canViewLastEdit = auth.hasAnyRole(['ROLE-001', 'ROLE-002'])

const loading = ref(false)
const community = ref<CommunityResponse | null>(null)
const buildingTotal = ref<number | null>(null)
const buildings = ref<BuildingResponse[]>([])
const buildingsLoadFailed = ref(false)
const unitTotal = ref<number | null>(null)
const unitsLoadFailed = ref(false)

// 台账最近编辑时间（FR-ADM-013）：独立加载，失败不影响页面其他区块
const lastEditLoading = ref(false)
const lastEditedAt = ref<string | null>(null)
const lastEditUnavailable = ref(false)
const lastEditFetch: typeof globalThis.fetch = (input, init) => globalThis.fetch(input, {
  ...init,
  signal: globalThis.AbortSignal.timeout(15_000),
})

function formatLastEditedAt(value: string): string {
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  return date.toLocaleString('zh-CN', {
    timeZone: 'Asia/Shanghai',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    hour12: false,
  })
}

async function loadLastEdit() {
  if (!canViewLastEdit) return
  lastEditLoading.value = true
  lastEditUnavailable.value = false
  try {
    const { data } = await getCommunityLastEdit({ fetch: lastEditFetch })
    lastEditedAt.value = data?.lastEditedAt ?? null
    if (!lastEditedAt.value) lastEditUnavailable.value = true
  } catch {
    // 查询失败显示不可用并可重试；不得显示 0、客户端当前时间或过期旧值
    lastEditedAt.value = null
    lastEditUnavailable.value = true
  } finally {
    lastEditLoading.value = false
  }
}

const summaryStats = computed(() => [
  { label: '在管小区', value: community.value ? '1 个' : '-', note: community.value?.name ?? '小区信息暂不可用', tone: 'brand' as const, icon: 'building' as const },
  { label: '楼栋数', value: buildingTotal.value ?? '-', note: '当前小区楼栋', tone: 'success' as const, icon: 'chart' as const },
  { label: '房屋数', value: unitTotal.value ?? '-', note: '当前小区房屋', tone: 'ai' as const, icon: 'document' as const },
  { label: '入住率', value: '-', note: '台账接口未提供入住统计', tone: 'warning' as const, icon: 'clock' as const },
])

const editVisible = ref(false)
const form = ref({ name: '', address: '' })
const submitting = ref(false)

async function load() {
  loading.value = true
  const [communityResult, buildingsResult, unitsResult] = await Promise.allSettled([
    getCommunity(),
    listBuildings(),
    listUnits(),
  ])
  community.value = communityResult.status === 'fulfilled' ? (communityResult.value.data ?? null) : null
  buildings.value = buildingsResult.status === 'fulfilled' ? buildingsResult.value.data ?? [] : []
  buildingsLoadFailed.value = buildingsResult.status === 'rejected'
  buildingTotal.value = buildingsResult.status === 'fulfilled' ? buildings.value.length : null
  unitTotal.value = unitsResult.status === 'fulfilled' ? unitsResult.value.data?.total ?? 0 : null
  unitsLoadFailed.value = unitsResult.status === 'rejected'
  if (communityResult.status === 'rejected') {
    ElMessage.error(errorMessage(communityResult.reason, '加载小区信息失败'))
  }
  loading.value = false
}

function openEdit() {
  if (!community.value) return
  form.value = { name: community.value.name, address: community.value.address ?? '' }
  editVisible.value = true
}

async function submitEdit() {
  submitting.value = true
  try {
    const { data } = await updateCommunity({
      body: { name: form.value.name, address: form.value.address || undefined },
    })
    community.value = data ?? null
    editVisible.value = false
    ElMessage.success('小区信息已更新')
  } catch (err) {
    ElMessage.error(errorMessage(err, '保存失败，请检查输入'))
  } finally {
    submitting.value = false
  }
}

onMounted(() => {
  void load()
  void loadLastEdit()
})
</script>

<template>
  <div class="ledger-page">
    <header class="page-heading">
      <div>
        <p class="page-path">业主与房屋 / 小区台账</p>
        <h1>小区台账</h1>
        <p>管理小区、楼栋、房屋及入住等基础数据，支持查看现有台账并维护楼栋与房屋信息。</p>
      </div>
      <el-button v-if="canEdit && community" type="primary" plain @click="openEdit">编辑小区信息</el-button>
    </header>

    <PrototypeStatGrid :items="summaryStats" />

    <section class="insight-grid" aria-label="台账概览">
      <article class="insight-card" aria-labelledby="building-overview-title">
        <div class="insight-heading">
          <h2 id="building-overview-title" class="card-title">楼栋分布</h2>
          <span class="insight-total">{{ buildingTotal ?? '—' }} 栋</span>
        </div>
        <p class="card-note">当前小区楼栋清单</p>
        <el-skeleton v-if="loading" :rows="2" animated />
        <el-alert v-else-if="buildingsLoadFailed" title="楼栋数据加载失败，请刷新页面重试。" type="error" :closable="false" />
        <el-empty v-else-if="!buildings.length" description="暂无可展示的楼栋" :image-size="48" />
        <ul v-else class="building-overview-list">
          <li v-for="building in buildings" :key="building.id">
            <span>{{ building.name }}</span>
            <span v-if="building.code" class="building-code">{{ building.code }}</span>
          </li>
        </ul>
        <p class="data-boundary">当前接口没有楼栋类型字段，暂不计算高层、多层等分类占比。</p>
      </article>

      <article class="insight-card" aria-labelledby="unit-overview-title">
        <div class="insight-heading">
          <h2 id="unit-overview-title" class="card-title">房屋结构</h2>
          <span class="insight-total">{{ unitTotal ?? '—' }} 套</span>
        </div>
        <div class="unavailable-state">
          <span class="unavailable-mark" aria-hidden="true">⌂</span>
          <p>{{ unitsLoadFailed ? '房屋数据加载失败' : '暂无户型结构统计' }}</p>
          <small>{{ unitsLoadFailed ? '请刷新页面重试。' : '房屋接口未提供户型分类字段，现阶段仅展示房屋总数。' }}</small>
        </div>
      </article>

      <article class="insight-card" aria-labelledby="recent-update-title">
        <div class="insight-heading">
          <h2 id="recent-update-title" class="card-title">最近更新</h2>
        </div>
        <el-skeleton v-if="lastEditLoading" :rows="2" animated />
        <div v-else-if="!canViewLastEdit" class="unavailable-state">
          <span class="unavailable-mark" aria-hidden="true">◷</span>
          <p>无权查看最近编辑时间</p>
          <small>台账最近编辑时间仅对经理与客服角色开放。</small>
        </div>
        <div v-else-if="lastEditUnavailable" class="unavailable-state">
          <span class="unavailable-mark" aria-hidden="true">◷</span>
          <p>最近编辑时间暂不可用</p>
          <small>查询失败，请重试。</small>
          <el-button class="unavailable-retry" size="small" @click="loadLastEdit">重试</el-button>
        </div>
        <div v-else class="last-edit-state">
          <p class="last-edit-time">{{ formatLastEditedAt(lastEditedAt ?? '') }}</p>
          <small>台账最近编辑时间（北京时间）</small>
        </div>
      </article>
    </section>

    <section class="ledger-maintenance" aria-labelledby="ledger-maintenance-title">
      <div class="section-heading">
        <div>
          <h2 id="ledger-maintenance-title">台账维护</h2>
          <p v-if="community">{{ community.name }}<span v-if="community.address"> · {{ community.address }}</span></p>
          <p v-else>小区信息加载失败，请刷新页面重试。</p>
        </div>
      </div>
      <BuildingSection />
      <UnitSection />
    </section>

    <el-dialog v-model="editVisible" title="编辑小区信息" width="480px">
      <el-form label-width="90px">
        <el-form-item label="小区名称">
          <el-input v-model="form.name" maxlength="128" placeholder="小区名称" />
        </el-form-item>
        <el-form-item label="地址">
          <el-input v-model="form.address" maxlength="256" placeholder="小区地址" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="editVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submitEdit">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.page-heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--spacing-4);
}

.page-heading h1 {
  margin: var(--spacing-1) 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h1);
  line-height: var(--line-height-h1);
}

.page-heading p {
  margin: var(--spacing-1) 0 0;
  color: var(--color-text-secondary);
}

.page-path {
  font-size: var(--font-size-secondary);
}

.ledger-page {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-6);
}

.insight-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: var(--spacing-3); min-width: 0; }
.insight-card { min-width: 0; min-height: 224px; padding: var(--spacing-4); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-surface); box-shadow: var(--shadow-sm); }
.insight-heading { display: flex; align-items: center; justify-content: space-between; gap: var(--spacing-2); padding-bottom: var(--spacing-3); border-bottom: 1px solid var(--color-border); }
.insight-heading .card-title { font-size: var(--font-size-h3); }
.insight-total { color: var(--color-text-secondary); font-size: var(--font-size-secondary); white-space: nowrap; }
.card-note { margin: var(--spacing-3) 0; color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.building-overview-list { display: flex; flex-direction: column; gap: var(--spacing-2); max-height: 116px; overflow: auto; padding: 0; list-style: none; }
.building-overview-list li { display: flex; align-items: center; justify-content: space-between; gap: var(--spacing-2); padding: var(--spacing-2) var(--spacing-3); border: 1px solid var(--color-border); border-radius: var(--radius-sm); background: var(--color-surface-soft); }
.building-code { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.data-boundary { margin: var(--spacing-2) 0 0; color: var(--color-text-secondary); font-size: var(--font-size-caption); line-height: var(--line-height-secondary); }
.unavailable-state { display: flex; flex-direction: column; align-items: center; justify-content: center; min-height: 154px; text-align: center; }
.unavailable-state .unavailable-retry { margin-top: var(--spacing-2); }
.last-edit-state { display: flex; flex-direction: column; align-items: center; justify-content: center; min-height: 154px; text-align: center; }
.last-edit-time { margin: var(--spacing-2) 0 var(--spacing-1); color: var(--color-text-primary); font-size: var(--font-size-h3); font-variant-numeric: tabular-nums; }
.last-edit-state small { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.unavailable-mark { color: var(--color-text-placeholder); font-size: 26px; line-height: 1; }
.unavailable-state p { margin: var(--spacing-2) 0 var(--spacing-1); color: var(--color-text-regular); font-size: var(--font-size-body); }
.unavailable-state small { max-width: 280px; color: var(--color-text-secondary); font-size: var(--font-size-secondary); line-height: var(--line-height-secondary); }
.ledger-maintenance { display: flex; flex-direction: column; gap: var(--spacing-3); }
.section-heading { display: flex; align-items: center; justify-content: space-between; gap: var(--spacing-4); }
.section-heading h2 { margin: 0; color: var(--color-text-primary); font-size: var(--font-size-h2); }
.section-heading p { margin: var(--spacing-1) 0 0; color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
@media (max-width: 1000px) { .insight-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); } .insight-card:last-child { grid-column: 1 / -1; } }
@media (max-width: 700px) { .insight-grid { grid-template-columns: minmax(0, 1fr); } .insight-card:last-child { grid-column: auto; } }

.card-title {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h2);
  line-height: var(--line-height-h2);
  font-weight: 600;
}

</style>
