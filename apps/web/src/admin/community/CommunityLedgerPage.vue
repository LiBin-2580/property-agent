<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { getCommunity, updateCommunity, type CommunityResponse } from '@property-agent/api-client'
import { useAuthStore } from '@/stores/auth'
import { errorMessage } from '@/shared/api/errors'
import BuildingSection from './components/BuildingSection.vue'
import UnitSection from './components/UnitSection.vue'

const auth = useAuthStore()
const canEdit = auth.hasAnyRole(['ROLE-001'])

const loading = ref(false)
const community = ref<CommunityResponse | null>(null)

const editVisible = ref(false)
const form = ref({ name: '', address: '' })
const submitting = ref(false)

async function load() {
  loading.value = true
  try {
    const { data } = await getCommunity()
    community.value = data ?? null
  } catch (err) {
    ElMessage.error(errorMessage(err, '加载小区信息失败'))
  } finally {
    loading.value = false
  }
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
  <section class="ledger-page">
    <header class="page-heading">
      <div>
        <span class="page-kicker">基础台账</span>
        <h1 class="page-title">小区台账</h1>
        <p class="page-description">维护小区、楼栋与房屋信息，让运营对象和数据来源清晰可追溯。</p>
      </div>
    </header>

    <div class="community-card">
      <div class="card-header">
        <div>
          <span class="card-kicker">社区基础信息</span>
          <h2 class="card-title">小区信息</h2>
        </div>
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

    <BuildingSection />
    <UnitSection />

    <el-dialog
      v-model="editVisible"
      title="编辑小区信息"
      width="min(480px, calc(100vw - var(--spacing-8)))"
    >
      <el-form label-position="top">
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
  </section>
</template>

<style scoped>
.ledger-page {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-6);
}

.page-heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--spacing-4);
}

.page-kicker,
.card-kicker {
  color: var(--color-brand-600);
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

.page-description {
  margin: var(--spacing-2) 0 0;
  color: var(--color-text-secondary);
  line-height: var(--line-height-body);
}

.community-card {
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  padding: var(--spacing-6);
  background: var(--color-surface);
  box-shadow: var(--shadow-sm);
}

.card-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: var(--spacing-4);
  margin-bottom: var(--spacing-4);
}

.card-title {
  margin: var(--spacing-1) 0 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h2);
  line-height: var(--line-height-heading);
}

.card-field {
  display: flex;
  gap: var(--spacing-4);
  padding: var(--spacing-3) 0;
  border-top: 1px solid var(--color-border);
}

.field-label {
  flex: 0 0 80px;
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
  font-weight: 700;
}

.field-value {
  min-width: 0;
  color: var(--color-text-primary);
  line-height: var(--line-height-body);
  overflow-wrap: anywhere;
}

@media (max-width: 767px) {
  .ledger-page {
    gap: var(--spacing-4);
  }

  .page-title {
    font-size: var(--font-size-h2);
  }

  .page-heading,
  .card-header {
    align-items: stretch;
    flex-direction: column;
  }

  .card-header :deep(.el-button) {
    align-self: flex-start;
  }

  .community-card {
    padding: var(--spacing-4);
  }

  .card-field {
    gap: var(--spacing-3);
  }
}
</style>
