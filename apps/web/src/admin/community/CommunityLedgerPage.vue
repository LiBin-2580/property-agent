<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { getCommunity, listBuildings, listUnits, updateCommunity, type BuildingResponse, type CommunityResponse } from '@property-agent/api-client'
import { useAuthStore } from '@/stores/auth'
import { errorMessage } from '@/shared/api/errors'
import BuildingSection from './components/BuildingSection.vue'
import UnitSection from './components/UnitSection.vue'
import PrototypeStatGrid from '@/admin/components/PrototypeStatGrid.vue'

const auth = useAuthStore()
const canEdit = auth.hasAnyRole(['ROLE-001'])

const loading = ref(false)
const community = ref<CommunityResponse | null>(null)
const buildingTotal = ref(0)
const buildings = ref<BuildingResponse[]>([])
const buildingsLoadFailed = ref(false)
const unitTotal = ref(0)

const summaryStats = computed(() => [
  { label: '小区', value: community.value?.name ?? '-', note: community.value?.address || '暂无地址', tone: 'brand' as const, icon: 'building' as const },
  { label: '楼栋数', value: buildingTotal.value, note: '当前小区楼栋', tone: 'success' as const, icon: 'chart' as const },
  { label: '房屋数', value: unitTotal.value, note: '当前小区房屋', tone: 'ai' as const, icon: 'document' as const },
  { label: '入住率', value: '-', note: '暂无可计算数据', tone: 'warning' as const, icon: 'clock' as const },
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
  buildingTotal.value = buildings.value.length
  unitTotal.value = unitsResult.status === 'fulfilled' ? unitsResult.value.data?.total ?? 0 : 0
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

onMounted(load)
</script>

<template>
  <div class="ledger-page">
    <header class="page-heading">
      <div>
        <p class="page-path">业主与房屋 / 小区台账</p>
        <h1>小区台账</h1>
        <p>维护小区信息、楼栋与房屋结构，是业主与账单的主数据来源。</p>
      </div>
    </header>

    <PrototypeStatGrid :items="summaryStats" />

    <div class="ledger-overview">
      <div class="community-card">
        <div class="card-header">
          <h2 class="card-title">小区信息</h2>
          <el-button v-if="canEdit" size="small" type="primary" plain @click="openEdit">编辑</el-button>
        </div>
        <el-skeleton v-if="loading" :rows="2" animated />
        <template v-else-if="community">
          <div class="card-field">
            <span class="field-label">小区名称</span>
            <span class="field-value">{{ community.name }}</span>
          </div>
          <div class="card-field">
            <span class="field-label">地址</span>
            <span class="field-value">{{ community.address || '未填写' }}</span>
          </div>
        </template>
        <el-empty v-else description="小区信息加载失败" />
      </div>

      <aside class="ledger-aside">
        <section class="community-card" aria-labelledby="building-overview-title">
          <h2 id="building-overview-title" class="card-title">楼栋分布</h2>
          <p class="card-note">当前小区楼栋清单</p>
          <p v-if="buildingsLoadFailed" class="card-note">楼栋数据加载失败，请刷新页面重试。</p>
          <p v-else-if="!buildings.length" class="card-note">暂无可展示的楼栋。</p>
          <ul v-else class="building-overview-list">
            <li v-for="building in buildings" :key="building.id">{{ building.name }}</li>
          </ul>
        </section>
        <section class="community-card" aria-labelledby="recent-update-title">
          <h2 id="recent-update-title" class="card-title">最近更新</h2>
          <p class="card-note">当前台账接口未提供更新时间或变更记录，暂无法展示。</p>
        </section>
      </aside>
    </div>

    <BuildingSection />
    <UnitSection />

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

.ledger-overview { display: grid; grid-template-columns: minmax(0, 1fr) minmax(280px, 300px); align-items: start; gap: var(--spacing-4); min-width: 0; }
.ledger-aside { display: grid; gap: var(--spacing-4); min-width: 0; }
.building-overview-list { display: flex; flex-wrap: wrap; gap: var(--spacing-2); padding: 0; list-style: none; }
.building-overview-list li { padding: var(--spacing-1) var(--spacing-2); border: 1px solid var(--color-border); border-radius: var(--radius-sm); background: var(--color-surface-soft); }
.card-note { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
@media (max-width: 1100px) { .ledger-overview { grid-template-columns: minmax(0, 1fr); } .ledger-aside { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
@media (max-width: 700px) { .ledger-aside { grid-template-columns: minmax(0, 1fr); } }

.community-card {
  border: 1px solid var(--color-border);
  border-radius: var(--radius-lg);
  padding: var(--spacing-6);
  background: var(--color-surface);
}

.card-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: var(--spacing-4);
}

.card-title {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h2);
  line-height: var(--line-height-h2);
  font-weight: 600;
}

.card-field {
  display: flex;
  gap: var(--spacing-4);
  padding: var(--spacing-2) 0;
}

.field-label {
  width: 80px;
  color: var(--color-text-secondary);
}

.field-value {
  color: var(--color-text-regular);
}
</style>
