<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  createInternalAccount,
  disableInternalAccount,
  enableInternalAccount,
  getRepairerSkillProfile,
  listAuditEvents,
  listInternalAccounts,
  replaceRepairerSkillProfile,
  resetInternalPassword,
  updateInternalAccount,
  type AccountStatus,
  type AuditEventResponse,
  type InternalAccountResponse,
  type RepairSkill,
  type Role,
} from '@property-agent/api-client'
import PrototypeStatGrid from '@/admin/components/PrototypeStatGrid.vue'

const ROLE_OPTIONS: { value: Role; label: string; description: string }[] = [
  { value: 'ROLE-001', label: '经理/管理员', description: '账号与角色、全局查看、审批和 Agent 治理' },
  { value: 'ROLE-002', label: '客服人员', description: '业主对话、报修跟进和人工接管' },
  { value: 'ROLE-003', label: '财务/收费', description: '账单、缴费、催缴和财务审批' },
  { value: 'ROLE-004', label: '维修人员', description: '分配给自己的工单、处理记录与完工提交' },
]

const ROLE_LABEL: Record<string, string> = Object.fromEntries(
  ROLE_OPTIONS.map((o) => [o.value, o.label]),
)
const ACCOUNT_CHANGE_ACTIONS = [
  'INTERNAL_ACCOUNT_CREATED',
  'INTERNAL_ACCOUNT_UPDATED',
  'INTERNAL_ACCOUNT_ENABLED',
  'INTERNAL_ACCOUNT_DISABLED',
  'INTERNAL_PASSWORD_RESET',
  'INTERNAL_PASSWORD_CHANGED',
] as const
const ACCOUNT_CHANGE_LABEL: Record<(typeof ACCOUNT_CHANGE_ACTIONS)[number], string> = {
  INTERNAL_ACCOUNT_CREATED: '创建账号',
  INTERNAL_ACCOUNT_UPDATED: '更新账号',
  INTERNAL_ACCOUNT_ENABLED: '启用账号',
  INTERNAL_ACCOUNT_DISABLED: '停用账号',
  INTERNAL_PASSWORD_RESET: '管理员重置密码',
  INTERNAL_PASSWORD_CHANGED: '本人修改密码',
}

const REPAIR_SKILL_LABELS: Record<RepairSkill, string> = {
  PLUMBING: '给排水',
  ELECTRICAL: '电气照明',
  APPLIANCE: '家用电器',
  DECORATION: '装修门窗',
  LOCK_HARDWARE: '门锁门禁',
  PUBLIC_FACILITY: '公共设施',
  GENERAL: '综合维修',
}
const skillDialog = ref(false)
const skillTarget = ref<InternalAccountResponse | null>(null)
const skillLoading = ref(false)
const skillSaving = ref(false)
const skillError = ref('')
const skillForm = reactive({
  primarySkill: undefined as RepairSkill | undefined,
  secondarySkills: [] as RepairSkill[],
  onDuty: false,
  maxActiveOrders: 5 as number | undefined,
})
let skillRequest = 0

async function openSkillProfile(account: InternalAccountResponse) {
  const request = ++skillRequest
  skillTarget.value = account
  skillDialog.value = true
  skillLoading.value = true
  skillError.value = ''
  Object.assign(skillForm, {
    primarySkill: undefined, secondarySkills: [], onDuty: false, maxActiveOrders: 5,
  })
  try {
    const { data, response } = await getRepairerSkillProfile({
      path: { accountId: account.id },
      throwOnError: false,
    })
    if (request !== skillRequest) return
    if (data) Object.assign(skillForm, data)
    else if (response?.status !== 404) skillError.value = '维修技能档案加载失败'
  } catch {
    if (request === skillRequest) skillError.value = '维修技能档案加载失败'
  } finally {
    if (request === skillRequest) skillLoading.value = false
  }
}

async function saveSkillProfile() {
  const account = skillTarget.value
  const { primarySkill, secondarySkills, onDuty, maxActiveOrders } = skillForm
  if (!account || !primarySkill || !maxActiveOrders || skillSaving.value) return
  skillSaving.value = true
  skillError.value = ''
  try {
    const { data } = await replaceRepairerSkillProfile({
      path: { accountId: account.id },
      body: {
        primarySkill, secondarySkills: secondarySkills.filter((skill) => skill !== primarySkill),
        onDuty, maxActiveOrders,
      },
    })
    if (!data) throw new Error('保存失败')
    skillDialog.value = false
    ElMessage.success('维修技能档案已保存')
  } catch {
    skillError.value = '保存失败，请确认账号仍启用后重试'
  } finally {
    skillSaving.value = false
  }
}

const loading = ref(false)
const items = ref<InternalAccountResponse[]>([])
const total = ref(0)
const query = reactive({
  role: undefined as Role | undefined,
  status: undefined as AccountStatus | undefined,
  offset: 0,
  limit: 20,
})
const page = ref(1)

const summaryStats = computed(() => [
  { label: '账号总数', value: total.value, note: '当前筛选结果', tone: 'brand' as const, icon: 'people' as const },
  { label: '启用中', value: items.value.filter((item) => item.status === 'ACTIVE').length, note: '本页账号', tone: 'success' as const, icon: 'chart' as const },
  { label: '已停用', value: items.value.filter((item) => item.status !== 'ACTIVE').length, note: '本页账号', tone: 'warning' as const, icon: 'clock' as const },
  { label: '客服/财务在页', value: items.value.filter((item) => item.roles.some((r) => r === 'ROLE-002' || r === 'ROLE-003')).length, note: '本页账号', tone: 'ai' as const, icon: 'document' as const },
])

const roleOverview = computed(() => ROLE_OPTIONS.map((role) => ({
  ...role,
  count: items.value.filter((account) => account.roles.includes(role.value)).length,
})))
const activityStatus = ref<'idle' | 'loading' | 'success' | 'error'>('idle')
const recentLogins = ref<AuditEventResponse[]>([])
const loginHistoryAccount = ref<InternalAccountResponse | null>(null)
let loginRequestSeq = 0
const accountChangeStatus = ref<'idle' | 'loading' | 'success' | 'error'>('idle')
const recentAccountChanges = ref<AuditEventResponse[]>([])
let accountChangeRequestSeq = 0

/**
 * 最近成功登录：选中账号时按 objectType/objectId 过滤（P016-B02-C02），
 * 未选中时保留全局概览。请求序号用于忽略过期响应，避免快速切换账号时串数据。
 */
async function loadRecentLogins(account: InternalAccountResponse | null = loginHistoryAccount.value) {
  const seq = ++loginRequestSeq
  activityStatus.value = 'loading'
  try {
    const { data } = await listAuditEvents({
      query: {
        businessDomain: 'IDENTITY',
        objectType: account ? 'internal_account' : undefined,
        objectId: account?.id,
        action: 'LOGIN_SUCCEEDED',
        result: 'SUCCESS',
        offset: 0,
        limit: 4,
      },
    })
    if (seq !== loginRequestSeq) return
    recentLogins.value = data?.items ?? []
    activityStatus.value = 'success'
  } catch {
    if (seq !== loginRequestSeq) return
    recentLogins.value = []
    activityStatus.value = 'error'
  }
}

function openLoginHistory(account: InternalAccountResponse) {
  loginHistoryAccount.value = account
  void loadRecentLogins(account)
  void loadAccountChanges(account)
}

function clearLoginHistory() {
  loginHistoryAccount.value = null
  void loadRecentLogins(null)
  void loadAccountChanges(null)
}

function retryLoginHistory() {
  void loadRecentLogins()
}

async function loadAccountChanges(account: InternalAccountResponse | null = loginHistoryAccount.value) {
  const seq = ++accountChangeRequestSeq
  if (!account) {
    recentAccountChanges.value = []
    accountChangeStatus.value = 'idle'
    return
  }
  accountChangeStatus.value = 'loading'
  try {
    const pages = await Promise.all(ACCOUNT_CHANGE_ACTIONS.map(async (action) => {
      const { data } = await listAuditEvents({
        query: {
          businessDomain: 'IDENTITY',
          objectType: 'internal_account',
          objectId: account.id,
          action,
          result: 'SUCCESS',
          offset: 0,
          limit: 4,
        },
      })
      return data?.items ?? []
    }))
    if (seq !== accountChangeRequestSeq) return
    recentAccountChanges.value = [...new Map(pages.flat().map((event) => [event.id, event])).values()]
      .sort((a, b) => Date.parse(b.occurredAt) - Date.parse(a.occurredAt) || b.id.localeCompare(a.id))
      .slice(0, 4)
    accountChangeStatus.value = 'success'
  } catch {
    if (seq !== accountChangeRequestSeq) return
    recentAccountChanges.value = []
    accountChangeStatus.value = 'error'
  }
}

function retryAccountChanges() {
  void loadAccountChanges()
}

const dialogVisible = ref(false)
const editing = ref<InternalAccountResponse | null>(null)
const form = reactive({
  username: '',
  displayName: '',
  phone: '',
  password: '',
  roles: [] as Role[],
})
const submitting = ref(false)

async function load() {
  loading.value = true
  try {
    const { data } = await listInternalAccounts({
      query: {
        role: query.role,
        status: query.status,
        offset: (page.value - 1) * query.limit,
        limit: query.limit,
      },
    })
    if (data) {
      items.value = data.items
      total.value = data.total
    }
  } catch {
    ElMessage.error('加载账号列表失败')
  } finally {
    loading.value = false
  }
}

function resetForm() {
  form.username = ''
  form.displayName = ''
  form.phone = ''
  form.password = ''
  form.roles = []
}

function openCreate() {
  editing.value = null
  resetForm()
  dialogVisible.value = true
}

function openEdit(account: InternalAccountResponse) {
  editing.value = account
  form.username = account.username
  form.displayName = account.displayName
  form.phone = account.phone ?? ''
  form.password = ''
  form.roles = [...account.roles]
  dialogVisible.value = true
}

async function submitForm() {
  submitting.value = true
  try {
    if (editing.value) {
      await updateInternalAccount({
        path: { accountId: editing.value.id },
        body: {
          displayName: form.displayName,
          roles: form.roles,
          version: editing.value.version,
        },
      })
      ElMessage.success('账号已更新')
    } else {
      await createInternalAccount({
        body: {
          username: form.username,
          displayName: form.displayName,
          phone: form.phone || undefined,
          password: form.password,
          roles: form.roles,
        },
      })
      ElMessage.success('账号已创建')
    }
    dialogVisible.value = false
    await load()
  } catch {
    ElMessage.error(editing.value ? '更新失败，可能版本冲突，请刷新重试' : '创建失败，用户名可能已存在')
  } finally {
    submitting.value = false
  }
}

async function confirmDisable(account: InternalAccountResponse) {
  await ElMessageBox.confirm(`停用后「${account.displayName}」将立即退出登录，确定停用？`, '停用账号', {
    type: 'warning',
  })
  try {
    await disableInternalAccount({ path: { accountId: account.id } })
    ElMessage.success('已停用')
    await load()
  } catch {
    ElMessage.error('停用失败')
  }
}

async function confirmEnable(account: InternalAccountResponse) {
  try {
    await enableInternalAccount({ path: { accountId: account.id } })
    ElMessage.success('已启用')
    await load()
  } catch {
    ElMessage.error('启用失败')
  }
}

async function confirmReset(account: InternalAccountResponse) {
  const { value } = await ElMessageBox.prompt(
    `为「${account.displayName}」设置新密码（至少 8 位）`,
    '重置密码',
    { inputType: 'password', inputValidator: (v) => (v && v.length >= 8) || '密码至少 8 位' },
  )
  try {
    await resetInternalPassword({ path: { accountId: account.id }, body: { newPassword: value } })
    ElMessage.success('密码已重置，该账号其他会话已退出')
  } catch {
    ElMessage.error('重置失败')
  }
}

const asAccount = (row: unknown) => row as InternalAccountResponse

onMounted(() => {
  void load()
  void loadRecentLogins()
})
</script>

<template>
  <div class="account-page">
    <header class="page-heading">
      <div>
        <p class="page-path">管理系统 / 账号管理</p>
        <h1>账号管理</h1>
        <p>维护内部账号、角色分配与账号启停。</p>
      </div>
    </header>

    <PrototypeStatGrid :items="summaryStats" />

    <div class="account-content">
      <div class="account-main">
        <section class="account-panel" aria-labelledby="role-overview-title">
          <div class="panel-heading">
            <div>
              <h2 id="role-overview-title">角色权限概览</h2>
              <p>现有角色分配 · 人数为当前筛选页，兼任账号可能重复计入</p>
            </div>
          </div>
          <div class="role-grid">
            <div v-for="role in roleOverview" :key="role.value" class="role-card" :class="`role-${role.value}`">
              <div class="role-card-heading">
                <span class="role-icon" aria-hidden="true"><svg viewBox="0 0 24 24" fill="currentColor"><circle cx="12" cy="12" r="4" /></svg></span>
                <div>
                  <strong>{{ role.label }}</strong>
                  <span class="role-count">{{ role.count }} 人</span>
                </div>
              </div>
              <span class="role-description">{{ role.description }}</span>
            </div>
          </div>
        </section>

        <section class="account-panel" aria-labelledby="account-list-title">
          <div class="panel-heading">
            <div>
              <h2 id="account-list-title">账号列表</h2>
              <p>按角色和状态筛选内部账号</p>
            </div>
            <el-button type="primary" @click="openCreate">新建账号</el-button>
          </div>
          <div class="page-toolbar">
            <div class="filters">
              <el-select v-model="query.role" placeholder="全部角色" clearable class="filter-item" @change="page = 1; load()">
                <el-option v-for="o in ROLE_OPTIONS" :key="o.value" :label="o.label" :value="o.value" />
              </el-select>
              <el-select v-model="query.status" placeholder="全部状态" clearable class="filter-item" @change="page = 1; load()">
                <el-option label="正常" value="ACTIVE" />
                <el-option label="停用" value="DISABLED" />
              </el-select>
            </div>
          </div>

          <el-table v-loading="loading" :data="items" border stripe>
            <el-table-column prop="username" label="账号" min-width="110" />
            <el-table-column prop="displayName" label="姓名" min-width="100" />
            <el-table-column label="角色" min-width="130">
              <template #default="{ row }">
                <el-tag v-for="r in row.roles" :key="r" class="role-tag" size="small">
                  {{ ROLE_LABEL[r] ?? r }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="状态" width="75">
              <template #default="{ row }">
                <el-tag :type="row.status === 'ACTIVE' ? 'success' : 'info'" size="small">
                  {{ row.status === 'ACTIVE' ? '正常' : '停用' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" min-width="340">
              <template #default="{ row }">
                <el-button size="small" @click="openLoginHistory(asAccount(row))">操作历史</el-button>
                <el-button size="small" @click="openEdit(asAccount(row))">编辑</el-button>
                <el-button
                  v-if="row.status === 'ACTIVE' && asAccount(row).roles.includes('ROLE-004')"
                  size="small"
                  @click="openSkillProfile(asAccount(row))"
                >维修技能</el-button>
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
      </div>
      <aside class="account-aside">
        <section class="account-panel" aria-labelledby="account-activity-title">
          <div class="panel-heading">
            <div>
              <h2 id="account-activity-title">{{ loginHistoryAccount ? '账号登录记录' : '近期账号动态' }}</h2>
              <p v-if="loginHistoryAccount">
                账号：{{ loginHistoryAccount.displayName }}（{{ loginHistoryAccount.username }}）· 最近 4 条成功登录
              </p>
              <p v-else>最近 4 条成功登录审计</p>
            </div>
            <el-button v-if="loginHistoryAccount" link type="primary" @click="clearLoginHistory">查看全部</el-button>
          </div>
          <p v-if="activityStatus === 'loading'" class="panel-empty">正在加载登录记录…</p>
          <p v-else-if="activityStatus === 'error'" class="panel-empty">
            登录记录加载失败，请稍后重试。
            <el-button link type="primary" @click="retryLoginHistory">重试</el-button>
          </p>
          <p v-else-if="!recentLogins.length" class="panel-empty">
            {{ loginHistoryAccount ? '该账号暂无成功登录记录。' : '暂无可展示的登录记录。' }}
          </p>
          <ol v-else class="activity-list">
            <li v-for="event in recentLogins" :key="event.id">
              <strong>{{ event.actorName || '内部账号' }} 登录成功</strong>
              <time :datetime="event.occurredAt">{{ new Date(event.occurredAt).toLocaleString('zh-CN') }}</time>
            </li>
          </ol>
        </section>
        <section class="account-panel" aria-labelledby="permission-history-title">
          <div class="panel-heading">
            <div>
              <h2 id="permission-history-title">权限变更记录</h2>
              <p v-if="loginHistoryAccount">账号：{{ loginHistoryAccount.displayName }} · 最近 4 条成功变更</p>
              <p v-else>从账号列表选择“操作历史”查看</p>
            </div>
          </div>
          <p v-if="accountChangeStatus === 'loading'" class="panel-empty">正在加载账号操作历史…</p>
          <p v-else-if="accountChangeStatus === 'error'" class="panel-empty">
            操作历史加载失败，请稍后重试。
            <el-button link type="primary" @click="retryAccountChanges">重试</el-button>
          </p>
          <p v-else-if="accountChangeStatus === 'idle'" class="panel-empty">请选择一个账号查看操作历史。</p>
          <p v-else-if="!recentAccountChanges.length" class="panel-empty">该账号暂无成功变更记录。</p>
          <ol v-else class="activity-list">
            <li v-for="event in recentAccountChanges" :key="event.id">
              <strong>{{ ACCOUNT_CHANGE_LABEL[event.action as keyof typeof ACCOUNT_CHANGE_LABEL] ?? '账号操作' }}</strong>
              <span>操作者 {{ event.actorId || '未知' }}</span>
              <time :datetime="event.occurredAt">{{ new Date(event.occurredAt).toLocaleString('zh-CN') }}</time>
            </li>
          </ol>
        </section>
      </aside>
    </div>

    <el-dialog v-model="dialogVisible" :title="editing ? '编辑账号' : '新建账号'" width="480px">
      <el-form :model="form" label-width="90px">
        <el-form-item label="账号">
          <el-input v-model="form.username" :disabled="!!editing" placeholder="登录账号" />
        </el-form-item>
        <el-form-item label="姓名">
          <el-input v-model="form.displayName" placeholder="显示姓名" />
        </el-form-item>
        <el-form-item label="手机号">
          <el-input v-model="form.phone" placeholder="选填，11 位手机号" />
        </el-form-item>
        <el-form-item v-if="!editing" label="初始密码">
          <el-input v-model="form.password" type="password" show-password placeholder="至少 8 位" />
        </el-form-item>
        <el-form-item label="角色">
          <el-checkbox-group v-model="form.roles">
            <el-checkbox v-for="o in ROLE_OPTIONS" :key="o.value" :value="o.value">
              {{ o.label }}
            </el-checkbox>
          </el-checkbox-group>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submitForm">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="skillDialog"
      :title="skillTarget ? `维修技能 · ${skillTarget.displayName}` : '维修技能'"
      width="min(480px, 94vw)"
      :close-on-click-modal="!skillSaving"
      :close-on-press-escape="!skillSaving"
      :show-close="!skillSaving"
    >
      <el-skeleton v-if="skillLoading" :rows="4" animated />
      <template v-else>
        <el-alert v-if="skillError" :title="skillError" type="error" :closable="false" show-icon />
        <el-button
          v-if="skillError === '维修技能档案加载失败' && skillTarget"
          text
          @click="openSkillProfile(skillTarget)"
        >重新加载</el-button>
        <el-form v-else :model="skillForm" label-position="top" :disabled="skillSaving">
          <el-form-item label="主专长" required>
            <el-select v-model="skillForm.primarySkill" placeholder="选择一项" class="skill-select">
              <el-option v-for="(label, code) in REPAIR_SKILL_LABELS" :key="code" :label="label" :value="code" />
            </el-select>
          </el-form-item>
          <el-form-item label="辅专长">
            <el-select v-model="skillForm.secondarySkills" multiple placeholder="可选多项" class="skill-select">
              <el-option
                v-for="(label, code) in REPAIR_SKILL_LABELS"
                :key="code"
                :label="label"
                :value="code"
                :disabled="code === skillForm.primarySkill"
              />
            </el-select>
          </el-form-item>
          <el-form-item label="最大在手工单数" required>
            <el-input-number v-model="skillForm.maxActiveOrders" :min="1" :max="50" :precision="0" />
          </el-form-item>
          <el-form-item label="参与自动推荐">
            <el-switch v-model="skillForm.onDuty" active-text="在岗" inactive-text="停派" />
          </el-form-item>
        </el-form>
      </template>
      <template #footer>
        <el-button :disabled="skillSaving" @click="skillDialog = false">取消</el-button>
        <el-button
          type="primary"
          :loading="skillSaving"
          :disabled="skillLoading || skillError === '维修技能档案加载失败' || !skillForm.primarySkill || !skillForm.maxActiveOrders"
          @click="saveSkillProfile"
        >保存技能档案</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.skill-select {
  width: 100%;
}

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

.account-page { display: grid; gap: var(--spacing-3); }

.account-content {
  display: grid;
  grid-template-columns: minmax(0, 2.2fr) minmax(280px, .9fr);
  align-items: start;
  gap: var(--spacing-3);
  min-width: 0;
}

.account-main,
.account-aside {
  display: grid;
  gap: var(--spacing-3);
  min-width: 0;
}

.account-panel {
  min-width: 0;
  padding: var(--admin-panel-padding);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-surface);
  box-shadow: var(--shadow-sm);
}

.panel-heading {
  display: flex;
  align-items: start;
  justify-content: space-between;
  gap: var(--spacing-3);
  margin-bottom: var(--spacing-3);
}

.panel-heading h2 {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h3);
}

.panel-heading p,
.panel-empty,
.role-description,
.activity-list time {
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
}

.panel-heading p {
  margin: var(--spacing-2) 0 0;
}

.role-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: var(--spacing-2);
}

.role-card {
  display: grid;
  align-content: start;
  gap: var(--spacing-2);
  padding: var(--spacing-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-surface-soft);
}

.role-card-heading { display: flex; align-items: center; gap: var(--spacing-2); }
.role-card-heading > div { display: grid; gap: var(--spacing-1); }
.role-card-heading strong { font-size: var(--font-size-secondary); }
.role-icon {
  display: grid;
  width: 40px;
  height: 40px;
  flex: 0 0 auto;
  place-items: center;
  border-radius: var(--radius-md);
  background: var(--color-brand-600);
  color: var(--color-surface);
}
.role-icon svg { width: 20px; height: 20px; }
.role-count {
  display: block;
  color: var(--color-text-primary);
  font-size: var(--font-size-h3);
  font-weight: 700;
}

.role-ROLE-002 .role-icon { background: var(--color-success); }
.role-ROLE-003 .role-icon { background: var(--color-admin-violet); }
.role-ROLE-004 .role-icon { background: var(--color-warning); }

.activity-list {
  display: grid;
  gap: var(--spacing-3);
  margin: 0;
  padding: 0;
  list-style: none;
}

.activity-list li {
  display: grid;
  gap: var(--spacing-1);
  padding-bottom: var(--spacing-3);
  border-bottom: 1px solid var(--color-border);
}

.audit-link {
  color: var(--color-brand-600);
  font-size: var(--font-size-secondary);
}

.audit-link:focus-visible {
  outline: none;
  box-shadow: var(--shadow-focus);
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

.filter-item {
  width: 160px;
}

.role-tag {
  margin-right: var(--spacing-1);
}

.pager {
  margin-top: var(--spacing-4);
  justify-content: flex-end;
}

@media (max-width: 1100px) {
  .role-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .account-content {
    grid-template-columns: minmax(0, 1fr);
  }

  .account-aside {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 700px) {
  .account-aside,
  .role-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
