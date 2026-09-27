<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  createOwnerAccount,
  disableOwnerAccount,
  enableOwnerAccount,
  listOwnerAccounts,
  listOwnerContacts,
  resetOwnerPassword,
  type OwnerAccountResponse,
  type OwnerContactResponse,
} from '@property-agent/api-client'
import { useAuthStore } from '@/stores/auth'
import { errorMessage } from '@/shared/api/errors'

const PHONE_PATTERN = /^1[3-9]\d{9}$/

const auth = useAuthStore()
const canManage = auth.hasAnyRole(['ROLE-001'])

const loading = ref(false)
const items = ref<OwnerAccountResponse[]>([])
const total = ref(0)
const query = reactive({
  keyword: '',
  offset: 0,
  limit: 20,
})
const page = ref(1)

const dialogVisible = ref(false)
const contactLoading = ref(false)
const contacts = ref<OwnerContactResponse[]>([])
const form = reactive({
  contactId: '',
  phone: '',
  password: '',
})
const submitting = ref(false)
let contactSearchTimer: ReturnType<typeof window.setTimeout> | undefined

async function load() {
  loading.value = true
  try {
    const { data } = await listOwnerAccounts({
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
    ElMessage.error(errorMessage(err, '加载业主账号列表失败'))
  } finally {
    loading.value = false
  }
}

function search() {
  page.value = 1
  load()
}

function resetForm() {
  form.contactId = ''
  form.phone = ''
  form.password = ''
}

async function loadContacts(keyword: string) {
  contactLoading.value = true
  try {
    const { data } = await listOwnerContacts({
      query: { keyword: keyword || undefined, limit: 20 },
    })
    if (data) {
      contacts.value = data.items
    }
  } catch (err) {
    ElMessage.error(errorMessage(err, '加载联系人失败'))
  } finally {
    contactLoading.value = false
  }
}

function searchContacts(keyword: string) {
  if (contactSearchTimer) {
    window.clearTimeout(contactSearchTimer)
  }
  contactSearchTimer = window.setTimeout(() => loadContacts(keyword), 300)
}

async function openCreate() {
  resetForm()
  dialogVisible.value = true
  await loadContacts('')
}

async function onContactSelected(contactId: string) {
  const contact = contacts.value.find((c) => c.id === contactId)
  if (!contact) {
    return
  }
  form.phone = contact.phone || ''
  if (!contact.phone) {
    return
  }
  try {
    const { data } = await listOwnerAccounts({ query: { keyword: contact.phone, limit: 20 } })
    const duplicated = data?.items.some((a) => a.contactId === contactId)
    if (duplicated) {
      ElMessage.warning(`该联系人已存在业主账号（手机号 ${contact.phone}），不能重复创建`)
      form.contactId = ''
      form.phone = ''
    }
  } catch {
    // 防呆查询失败不阻塞，后端 findByContactId 兜底
  }
}

async function submitForm() {
  if (!form.contactId) {
    ElMessage.warning('请选择联系人')
    return
  }
  if (!PHONE_PATTERN.test(form.phone)) {
    ElMessage.warning('请输入正确的 11 位手机号')
    return
  }
  if (!form.password || form.password.length < 8) {
    ElMessage.warning('初始密码至少 8 位')
    return
  }
  submitting.value = true
  try {
    await createOwnerAccount({
      body: { contactId: form.contactId, phone: form.phone, password: form.password },
    })
    ElMessage.success('业主账号创建成功')
    dialogVisible.value = false
    await load()
  } catch (err) {
    ElMessage.error(errorMessage(err, '创建失败，请检查输入'))
  } finally {
    submitting.value = false
  }
}

async function confirmDisable(account: OwnerAccountResponse) {
  try {
    await ElMessageBox.confirm(
      `停用后「${account.contactName || account.phone}」将立即退出登录，确定停用？`,
      '停用账号',
      { type: 'warning' },
    )
    await disableOwnerAccount({ path: { ownerAccountId: account.id } })
    ElMessage.success('已停用')
    await load()
  } catch (err) {
    if (err instanceof Error && err.name === 'CanceledError') {
      return
    }
    ElMessage.error(errorMessage(err, '停用失败，请重试'))
  }
}

async function confirmEnable(account: OwnerAccountResponse) {
  try {
    await ElMessageBox.confirm(
      `启用后「${account.contactName || account.phone}」可重新登录，确定启用？`,
      '启用账号',
      { type: 'warning' },
    )
    await enableOwnerAccount({ path: { ownerAccountId: account.id } })
    ElMessage.success('已启用')
    await load()
  } catch (err) {
    if (err instanceof Error && err.name === 'CanceledError') {
      return
    }
    ElMessage.error(errorMessage(err, '启用失败，请重试'))
  }
}

async function confirmReset(account: OwnerAccountResponse) {
  let value: string
  try {
    const result = await ElMessageBox.prompt(
      `为「${account.contactName || account.phone}」设置新密码（至少 8 位）`,
      '重置密码',
      { inputType: 'password', inputValidator: (v) => (v && v.length >= 8) || '密码至少 8 位' },
    )
    value = result.value
  } catch {
    return
  }
  try {
    await resetOwnerPassword({
      path: { ownerAccountId: account.id },
      body: { newPassword: value },
    })
    ElMessage.success('密码已重置，该业主其他会话已退出')
  } catch (err) {
    ElMessage.error(errorMessage(err, '重置失败，请重试'))
  }
}

const asAccount = (row: unknown) => row as OwnerAccountResponse

onMounted(load)
</script>

<template>
  <section class="owner-accounts-page">
    <header class="page-heading">
      <div>
        <span class="page-kicker">基础管理 · 业主服务</span>
        <h1 class="page-title">业主账号</h1>
        <p class="page-description">维护业主登录账号、绑定房屋和账号状态。</p>
      </div>
    </header>

    <div class="page-toolbar">
      <div class="filters">
        <el-input
          v-model="query.keyword"
          placeholder="搜索手机号或姓名"
          clearable
          class="search-input"
          @keyup.enter="search"
          @clear="search"
        />
        <el-button @click="search">搜索账号</el-button>
      </div>
      <el-button type="primary" @click="openCreate">新建业主账号</el-button>
    </div>

    <div class="table-wrap">
      <el-table v-loading="loading" :data="items" border stripe class="owner-accounts-table">
        <el-table-column prop="contactName" label="联系人" min-width="140" show-overflow-tooltip>
          <template #default="{ row }">{{ row.contactName || '—' }}</template>
        </el-table-column>
        <el-table-column prop="phone" label="手机号" min-width="140" />
        <el-table-column label="绑定房屋" min-width="170">
          <template #default="{ row }">
            <template v-if="row.units && row.units.length > 0">
              <el-popover placement="bottom" trigger="hover">
                <template #reference>
                  <el-link type="primary">{{ row.units.length }} 套</el-link>
                </template>
                <div v-for="u in row.units" :key="u.id" class="unit-line">
                  <span class="unit-name">{{ u.unitName }}</span>
                  <el-tag v-if="u.isPrimaryPayer" type="danger" size="small">主要缴费责任人</el-tag>
                </div>
              </el-popover>
            </template>
            <span v-else class="muted">未绑定</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="96">
          <template #default="{ row }">
            <el-tag :type="row.status === 'ACTIVE' ? 'success' : 'info'" size="small">
              {{ row.status === 'ACTIVE' ? '正常' : '停用' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column v-if="canManage" label="操作" width="240" fixed="right">
          <template #default="{ row }">
            <div class="row-actions">
              <el-button size="small" @click="confirmReset(asAccount(row))">重置密码</el-button>
              <el-button
                v-if="row.status === 'ACTIVE'"
                size="small"
                type="danger"
                plain
                @click="confirmDisable(asAccount(row))"
              >
                停用
              </el-button>
              <el-button v-else size="small" type="success" plain @click="confirmEnable(asAccount(row))">启用</el-button>
            </div>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <el-empty v-if="!loading && !items.length" description="暂无业主账号" />
    <el-pagination
      v-model:current-page="page"
      :page-size="query.limit"
      :total="total"
      layout="total, prev, pager, next"
      class="pager"
      @current-change="load"
    />

    <el-dialog
      v-model="dialogVisible"
      title="新建业主账号"
      width="min(520px, calc(100vw - var(--spacing-8)))"
      class="owner-dialog"
    >
      <el-form :model="form" class="owner-form" label-position="top">
        <el-form-item label="联系人">
          <el-select
            v-model="form.contactId"
            class="contact-select"
            filterable
            remote
            clearable
            :remote-method="searchContacts"
            :loading="contactLoading"
            placeholder="搜索姓名或手机号"
            @change="onContactSelected"
          >
            <el-option
              v-for="c in contacts"
              :key="c.id"
              :label="`${c.name}（${c.phone || '无手机号'}）`"
              :value="c.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="手机号">
          <el-input v-model="form.phone" placeholder="登录手机号，选中联系人后自动带入" maxlength="11" />
        </el-form-item>
        <el-form-item label="初始密码">
          <el-input v-model="form.password" type="password" show-password placeholder="至少 8 位" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submitForm">创建</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<style scoped>
.owner-accounts-page {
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

.page-description {
  margin: var(--spacing-2) 0 0;
  color: var(--color-text-secondary);
  line-height: var(--line-height-body);
}

.page-toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: var(--spacing-4);
  padding: var(--spacing-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-surface);
}

.filters {
  display: flex;
  flex-wrap: wrap;
  gap: var(--spacing-2);
  min-width: 0;
}

.search-input {
  width: min(260px, 100%);
}

.table-wrap {
  min-width: 0;
  overflow-x: auto;
}

.owner-accounts-table {
  min-width: 720px;
}

.row-actions {
  display: flex;
  flex-wrap: wrap;
  gap: var(--spacing-1);
}

.unit-line {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--spacing-2);
  padding: var(--spacing-1) 0;
}

.unit-name {
  min-width: 0;
  overflow-wrap: anywhere;
}

.muted {
  color: var(--color-text-secondary);
}

.pager {
  align-self: flex-end;
}

.contact-select,
.owner-form :deep(.el-input) {
  width: 100%;
}

@media (max-width: 767px) {
  .owner-accounts-page {
    gap: var(--spacing-4);
  }

  .page-title {
    font-size: var(--font-size-h2);
  }

  .page-toolbar {
    align-items: stretch;
    flex-direction: column;
    padding: var(--spacing-3);
  }

  .filters {
    display: grid;
    grid-template-columns: minmax(0, 1fr) auto;
  }

  .search-input {
    width: auto;
  }

  .pager {
    align-self: center;
  }
}
</style>
