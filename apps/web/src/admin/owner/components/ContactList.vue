<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  createOwnerContact,
  listOwnerContacts,
  listUnits,
  updateOwnerContact,
  type OwnerContactResponse,
  type UnitResponse,
} from '@property-agent/api-client'
import { useAuthStore } from '@/stores/auth'
import { errorMessage } from '@/shared/api/errors'

const auth = useAuthStore()
const canCreate = auth.hasAnyRole(['ROLE-001', 'ROLE-002'])
const canEdit = auth.hasAnyRole(['ROLE-001', 'ROLE-002'])

const loading = ref(false)
const items = ref<OwnerContactResponse[]>([])
const total = ref(0)
const query = reactive({ keyword: '', offset: 0, limit: 20 })
const page = ref(1)

const dialogVisible = ref(false)
const editing = ref<OwnerContactResponse | null>(null)
const form = reactive({ name: '', phone: '', unitIds: [] as string[] })
const submitting = ref(false)

const unitOptions = ref<UnitResponse[]>([])
const unitLoading = ref(false)

async function load() {
  loading.value = true
  try {
    const { data } = await listOwnerContacts({
      query: {
        keyword: query.keyword || undefined,
        offset: (page.value - 1) * query.limit,
        limit: query.limit,
      },
    })
    if (data) {
      items.value = data.items
      total.value = data.total
    }
  } catch (err) {
    ElMessage.error(errorMessage(err, '加载联系人列表失败'))
  } finally {
    loading.value = false
  }
}

async function loadUnitOptions() {
  unitLoading.value = true
  try {
    const { data } = await listUnits({ query: { offset: 0, limit: 100 } })
    unitOptions.value = data?.items ?? []
  } catch {
    unitOptions.value = []
  } finally {
    unitLoading.value = false
  }
}

function resetForm() {
  form.name = ''
  form.phone = ''
  form.unitIds = []
}

function openCreate() {
  editing.value = null
  resetForm()
  dialogVisible.value = true
}

function openEdit(contact: OwnerContactResponse) {
  editing.value = contact
  form.name = contact.name
  form.phone = contact.phone
  form.unitIds = []
  dialogVisible.value = true
}

async function submitForm() {
  submitting.value = true
  try {
    if (editing.value) {
      await updateOwnerContact({
        path: { contactId: editing.value.id },
        body: { name: form.name, phone: form.phone },
      })
      ElMessage.success('联系人已更新')
    } else {
      await createOwnerContact({
        body: {
          name: form.name,
          phone: form.phone,
          unitIds: form.unitIds.length > 0 ? form.unitIds : undefined,
        },
      })
      ElMessage.success('联系人已创建')
    }
    dialogVisible.value = false
    await load()
  } catch (err) {
    ElMessage.error(errorMessage(err, editing.value ? '更新失败' : '创建失败'))
  } finally {
    submitting.value = false
  }
}

const asContact = (row: unknown) => row as OwnerContactResponse

onMounted(() => {
  load()
  loadUnitOptions()
})
</script>

<template>
  <section class="contact-section">
    <div class="section-header">
      <div class="section-heading">
        <span class="section-kicker">联系人资料</span>
        <h2 class="section-title">业主联系人</h2>
      </div>
      <div class="header-actions">
        <el-input
          v-model="query.keyword"
          placeholder="姓名/手机号关键字"
          clearable
          class="filter-item"
          @keyup.enter="page = 1; load()"
          @clear="page = 1; load()"
        />
        <el-button @click="page = 1; load()">搜索</el-button>
        <el-button v-if="canCreate" type="primary" @click="openCreate">新建联系人</el-button>
      </div>
    </div>
    <el-table v-loading="loading" :data="items" border stripe size="small" class="contact-table">
      <el-table-column prop="name" label="姓名" min-width="120" />
      <el-table-column prop="phone" label="手机号" min-width="130" />
      <el-table-column label="关联房屋" min-width="180">
        <template #default="{ row }">
          <el-tag v-for="u in row.units" :key="u.unitId" size="small" class="unit-tag">
            {{ u.unitName }}
          </el-tag>
          <span v-if="row.units.length === 0" class="muted">未关联</span>
        </template>
      </el-table-column>
      <el-table-column v-if="canEdit" label="操作" width="90" fixed="right">
        <template #default="{ row }">
          <el-button size="small" @click="openEdit(asContact(row))">编辑</el-button>
        </template>
      </el-table-column>
    </el-table>
    <el-empty v-if="!loading && items.length === 0" description="暂无联系人" :image-size="60" />
    <el-pagination
      v-if="total > 0"
      v-model:current-page="page"
      :page-size="query.limit"
      :total="total"
      layout="total, prev, pager, next"
      class="pager"
      @current-change="load"
    />

    <el-dialog
      v-model="dialogVisible"
      :title="editing ? '编辑联系人' : '新建联系人'"
      width="min(560px, calc(100vw - var(--spacing-8)))"
    >
      <el-form label-position="top">
        <el-form-item label="姓名">
          <el-input v-model="form.name" maxlength="64" placeholder="业主姓名" />
        </el-form-item>
        <el-form-item label="手机号">
          <el-input v-model="form.phone" maxlength="11" placeholder="11 位手机号" />
        </el-form-item>
        <el-form-item v-if="!editing" label="关联房屋">
          <el-select
            v-model="form.unitIds"
            multiple
            filterable
            :loading="unitLoading"
            placeholder="选择房屋（可多选，创建后不可改）"
            class="form-control"
          >
            <el-option v-for="u in unitOptions" :key="u.id" :label="u.name" :value="u.id" />
          </el-select>
        </el-form-item>
        <el-form-item v-else label="关联房屋">
          <span class="muted">关联房屋创建后不可修改</span>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submitForm">保存</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<style scoped>
.contact-section {
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  padding: var(--spacing-6);
  background: var(--color-surface);
  box-shadow: var(--shadow-sm);
}

.section-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: var(--spacing-4);
  gap: var(--spacing-4);
  flex-wrap: wrap;
}

.section-heading {
  min-width: 0;
}

.section-kicker {
  color: var(--color-ai-600);
  font-size: var(--font-size-secondary);
  font-weight: 800;
  letter-spacing: 0.02em;
}

.section-title {
  margin: var(--spacing-1) 0 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h2);
  line-height: var(--line-height-heading);
}

.header-actions {
  display: flex;
  gap: var(--spacing-2);
  align-items: center;
  flex-wrap: wrap;
  justify-content: flex-end;
}

.filter-item {
  width: 200px;
}

.unit-tag {
  margin-right: var(--spacing-1);
}

.muted {
  color: var(--color-text-secondary);
}

.pager {
  margin-top: var(--spacing-4);
  justify-content: flex-end;
}

.contact-table {
  overflow-x: auto;
}

.form-control {
  width: 100%;
}

@media (max-width: 767px) {
  .contact-section {
    padding: var(--spacing-4);
  }

  .section-header {
    align-items: stretch;
    flex-direction: column;
  }

  .header-actions {
    align-items: stretch;
    flex-direction: column;
  }

  .filter-item,
  .header-actions :deep(.el-button) {
    width: 100%;
  }

  .pager {
    justify-content: center;
  }
}
</style>
