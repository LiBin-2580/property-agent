<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  createOwnerAccount,
  disableOwnerAccount,
  enableOwnerAccount,
  listOwnerAccounts,
  listOwnerContacts,
  resetOwnerPassword,
  updateOwnerAccount,
  getOwnerAccountStatistics,
  type OwnerAccountStatisticsResponse,
  type OwnerAccountResponse,
  type OwnerContactResponse,
} from '@property-agent/api-client'
import { useAuthStore } from '@/stores/auth'
import { errorMessage } from '@/shared/api/errors'
import PrototypeStatGrid from '@/admin/components/PrototypeStatGrid.vue'

const PHONE_PATTERN = /^1[3-9]\d{9}$/

const auth = useAuthStore()
const router = useRouter()
const canManage = auth.hasAnyRole(['ROLE-001'])
const canEditOwnerAccount = auth.hasAnyRole(['ROLE-001', 'ROLE-002'])
const canViewStatistics = auth.hasAnyRole(['ROLE-001', 'ROLE-002'])

const loading = ref(false)
const statsLoaded = ref(false)
const ownerStatistics = ref<OwnerAccountStatisticsResponse | null>(null)
const ownerStatisticsLoading = ref(false)
const ownerStatisticsUnavailable = ref(false)
const items = ref<OwnerAccountResponse[]>([])
const total = ref(0)
const query = reactive({
  keyword: '',
  offset: 0,
  limit: 20,
})
const page = ref(1)

const summaryStats = computed(() => [
  { label: '业主账号', value: statsLoaded.value ? total.value : '—', note: '当前筛选结果', tone: 'brand' as const, icon: 'people' as const },
  { label: '正常', value: statsLoaded.value ? items.value.filter((item) => item.status === 'ACTIVE').length : '—', note: '本页账号', tone: 'success' as const, icon: 'chart' as const },
  { label: '已停用', value: statsLoaded.value ? items.value.filter((item) => item.status !== 'ACTIVE').length : '—', note: '本页账号', tone: 'warning' as const, icon: 'clock' as const },
  { label: '已绑定房屋', value: statsLoaded.value ? items.value.reduce((sum, item) => sum + (item.units?.length ?? 0), 0) : '—', note: '本页账号房屋数', tone: 'ai' as const, icon: 'building' as const },
  ...(canViewStatistics
    ? [{ label: '本周新增', value: ownerStatistics.value?.thisWeekCreatedCount ?? (ownerStatisticsLoading.value ? '…' : '—'), note: '按账号创建时间统计', tone: 'brand' as const, icon: 'chart' as const }]
    : []),
])

const dialogVisible = ref(false)
const contactLoading = ref(false)
const contacts = ref<OwnerContactResponse[]>([])
const form = reactive({
  contactId: '',
  phone: '',
  password: '',
})
const submitting = ref(false)
const editDialogVisible = ref(false)
const editingAccount = ref<OwnerAccountResponse | null>(null)
const editPhone = ref('')
const editSubmitting = ref(false)
let contactSearchTimer: ReturnType<typeof window.setTimeout> | undefined

async function load() {
  if (canViewStatistics) {
    void loadStatistics()
  }
  loading.value = true
  statsLoaded.value = false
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
      statsLoaded.value = true
    }
  } catch (err) {
    ElMessage.error(errorMessage(err, '加载业主账号列表失败'))
  } finally {
    loading.value = false
  }
}

async function loadStatistics() {
  ownerStatisticsLoading.value = true
  ownerStatisticsUnavailable.value = false
  try {
    const { data } = await getOwnerAccountStatistics()
    ownerStatistics.value = data ?? null
    ownerStatisticsUnavailable.value = !data
  } catch {
    ownerStatistics.value = null
    ownerStatisticsUnavailable.value = true
  } finally {
    ownerStatisticsLoading.value = false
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

function openEdit(account: OwnerAccountResponse) {
  editingAccount.value = account
  editPhone.value = account.phone
  editDialogVisible.value = true
}

async function submitEdit() {
  const account = editingAccount.value
  if (!account || editSubmitting.value) return
  if (!PHONE_PATTERN.test(editPhone.value)) {
    ElMessage.warning('请输入正确的 11 位手机号')
    return
  }
  editSubmitting.value = true
  try {
    await updateOwnerAccount({
      path: { ownerAccountId: account.id },
      body: { phone: editPhone.value },
    })
    ElMessage.success('登录手机号已更新，业主需要使用新手机号重新登录')
    editDialogVisible.value = false
    await load()
  } catch (err) {
    ElMessage.error(errorMessage(err, '手机号更新失败，请刷新后重试'))
  } finally {
    editSubmitting.value = false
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
  <div class="owner-accounts-page">
    <header class="page-heading">
      <div>
        <p class="page-path">业主与房屋 / 业主账号</p>
        <h1>业主账号</h1>
        <p>管理业主的登录账号、绑定关系及访问状态，便于业主使用小程序及相关服务。</p>
      </div>
    </header>

    <PrototypeStatGrid :class="{ 'owner-account-stat-grid': canViewStatistics }" :items="summaryStats" />
    <p v-if="canViewStatistics && ownerStatisticsUnavailable" role="status" class="statistics-unavailable">
      本周新增统计暂不可用，账号列表仍可正常使用。
    </p>
    <p v-else-if="canViewStatistics && ownerStatistics" class="statistics-period">
      统计周期：{{ ownerStatistics.weekStart }} 至 {{ ownerStatistics.asOf }}（上海时间周一开始）
    </p>

    <div class="owner-account-content">
      <section class="owner-account-panel" aria-labelledby="owner-account-list-title">
        <h2 id="owner-account-list-title">业主账号列表</h2>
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
            <el-button @click="search">搜索</el-button>
          </div>
          <div class="toolbar-actions">
            <el-button v-if="canManage" @click="router.push('/admin/owner-notifications')">发布物业公告</el-button>
            <el-button type="primary" @click="openCreate">新建业主账号</el-button>
          </div>
        </div>

        <el-table v-loading="loading" :data="items" border stripe>
          <el-table-column prop="contactName" label="联系人" min-width="120">
            <template #default="{ row }">{{ row.contactName || '—' }}</template>
          </el-table-column>
          <el-table-column prop="phone" label="手机号" min-width="130" />
          <el-table-column label="绑定房屋" min-width="150">
            <template #default="{ row }">
              <template v-if="row.units && row.units.length > 0">
                <el-popover placement="bottom" width="260" trigger="hover">
                  <template #reference>
                    <el-link type="primary">{{ row.units.length }} 套</el-link>
                  </template>
                  <div v-for="u in row.units" :key="u.id" class="unit-line">
                    <span>{{ u.unitName }}</span>
                    <el-tag v-if="u.isPrimaryPayer" type="danger" size="small">主要缴费责任人</el-tag>
                  </div>
                </el-popover>
              </template>
              <span v-else class="muted">未绑定</span>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="90">
            <template #default="{ row }">
              <el-tag :type="row.status === 'ACTIVE' ? 'success' : 'info'" size="small">
                {{ row.status === 'ACTIVE' ? '正常' : '停用' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column v-if="canManage || canEditOwnerAccount" label="操作" width="300" fixed="right">
            <template #default="{ row }">
              <el-button v-if="canEditOwnerAccount" size="small" @click="openEdit(asAccount(row))">编辑手机号</el-button>
              <el-button v-if="canManage" size="small" @click="confirmReset(asAccount(row))">重置密码</el-button>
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
            </template>
          </el-table-column>
        </el-table>

        <el-pagination
          v-model:current-page="page"
          :page-size="query.limit"
          :total="total"
          layout="total, prev, pager, next"
          class="pager"
          @current-change="load"
        />
      </section>
      <aside class="owner-account-aside">
        <section class="owner-account-panel" aria-labelledby="opening-process-title">
          <h2 id="opening-process-title">开通流程</h2>
          <ol class="opening-steps">
            <li>
              <strong>维护业主联系人</strong>
              <small>补齐姓名和手机号等基础信息。</small>
            </li>
            <li>
              <strong>开通登录账号</strong>
              <small>选择联系人并设置登录手机号与初始密码。</small>
            </li>
            <li>
              <strong>绑定房屋关系</strong>
              <small>在房屋绑定面板关联业主账号与房屋。</small>
            </li>
            <li>
              <strong>管理账号状态</strong>
              <small>按需启用、停用或重置登录密码。</small>
            </li>
          </ol>
        </section>
        <section class="owner-account-panel" aria-labelledby="recent-registration-title">
          <h2 id="recent-registration-title">最近注册记录</h2>
          <p class="panel-empty">账号列表接口未提供创建时间，暂无法按注册时间展示记录。</p>
        </section>
      </aside>
    </div>

    <el-dialog v-model="dialogVisible" title="新建业主账号" width="480px">
      <el-form :model="form" label-width="90px">
        <el-form-item label="联系人">
          <el-select
            v-model="form.contactId"
            filterable
            remote
            clearable
            :remote-method="searchContacts"
            :loading="contactLoading"
            placeholder="搜索姓名或手机号"
            class="full-width"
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

    <el-dialog v-model="editDialogVisible" title="编辑业主账号手机号" width="440px">
      <el-form label-width="90px" @submit.prevent="submitEdit">
        <el-form-item label="联系人">
          <el-input :model-value="editingAccount?.contactName || '—'" disabled />
        </el-form-item>
        <el-form-item label="登录手机号">
          <el-input v-model="editPhone" maxlength="11" autocomplete="tel" />
        </el-form-item>
        <p class="edit-account-hint">保存后，旧手机号的登录会话将退出。</p>
      </el-form>
      <template #footer>
        <el-button :disabled="editSubmitting" @click="editDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="editSubmitting" @click="submitEdit">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.owner-account-content { display: grid; grid-template-columns: minmax(0, 2.2fr) minmax(300px, 0.9fr); align-items: start; gap: var(--spacing-3); min-width: 0; }
.owner-account-aside { display: grid; gap: var(--spacing-4); min-width: 0; }
.owner-account-panel { min-width: 0; padding: var(--spacing-4); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-surface); box-shadow: var(--shadow-sm); }
.owner-account-panel h2 { margin: 0 0 var(--spacing-3); color: var(--color-text-primary); font-size: var(--font-size-h3); }
.opening-steps { display: grid; gap: var(--spacing-3); margin: 0; padding: 0; list-style: none; counter-reset: opening-step; }
.opening-steps li { position: relative; display: grid; gap: var(--spacing-1); min-height: 42px; padding-left: 34px; counter-increment: opening-step; }
.opening-steps li::before { position: absolute; top: 0; left: 0; display: grid; width: 24px; height: 24px; place-items: center; border-radius: var(--radius-pill); background: var(--color-brand-50); color: var(--color-brand-700); content: counter(opening-step); font-size: var(--font-size-secondary); font-weight: 600; }
.opening-steps strong { color: var(--color-text-primary); font-size: var(--font-size-body); font-weight: 600; }
.opening-steps small { color: var(--color-text-secondary); font-size: var(--font-size-secondary); line-height: var(--line-height-secondary); }
.panel-empty { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.statistics-unavailable, .statistics-period { margin: calc(-1 * var(--spacing-3)) 0 0; color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.owner-account-stat-grid { grid-template-columns: repeat(5, minmax(0, 1fr)); }
@media (max-width: 1100px) { .owner-account-content { grid-template-columns: minmax(0, 1fr); } .owner-account-aside { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
@media (max-width: 1100px) { .owner-account-stat-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
@media (max-width: 700px) { .owner-account-aside { grid-template-columns: minmax(0, 1fr); } }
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

.owner-accounts-page {
  display: grid;
  gap: var(--spacing-4);
}

.page-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: var(--spacing-4);
}

.filters {
  display: flex;
  gap: var(--spacing-2);
}

.toolbar-actions { display: flex; flex-wrap: wrap; gap: var(--spacing-sm); }

.search-input {
  width: 260px;
}

.unit-line {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: var(--spacing-1) 0;
}

.muted {
  color: var(--color-text-secondary);
}

.pager {
  margin-top: var(--spacing-4);
  justify-content: flex-end;
}

.full-width {
  width: 100%;
}

.edit-account-hint {
  margin: 0 0 0 90px;
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
}
</style>
