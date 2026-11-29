<script setup lang="ts">
import { RouterView } from 'vue-router'
import { ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useAuthStore } from '@/stores/auth'
import PropertyMark from '@/shared/brand/PropertyMark.vue'
import AppNavIcon from '@/shared/brand/AppNavIcon.vue'

const auth = useAuthStore()
const router = useRouter()
const route = useRoute()
const loggingOut = ref(false)
const mobileMenuOpen = ref(false)
const showAccounts = auth.hasAnyRole(['ROLE-001'])
const showCommunity = auth.hasAnyRole(['ROLE-001', 'ROLE-002'])
const showOwnerContacts = auth.hasAnyRole(['ROLE-001', 'ROLE-002', 'ROLE-003'])
const showOwnerAccounts = auth.hasAnyRole(['ROLE-001', 'ROLE-002'])
const showOwnerNotifications = auth.hasAnyRole(['ROLE-001'])
const showImports = auth.hasAnyRole(['ROLE-001'])
const showKnowledge = auth.hasAnyRole(['ROLE-001', 'ROLE-002', 'ROLE-003'])
const showConversations = auth.hasAnyRole(['ROLE-001', 'ROLE-002'])
const showAgentControls = auth.hasAnyRole(['ROLE-001', 'ROLE-002', 'ROLE-003'])
const showBilling = auth.hasAnyRole(['ROLE-001', 'ROLE-003'])
const showBillGeneration = auth.hasAnyRole(['ROLE-003'])
const showWorkOrders = auth.hasAnyRole(['ROLE-001', 'ROLE-002'])
const showCollection = auth.hasAnyRole(['ROLE-001', 'ROLE-003'])
const showAuditEvents = auth.hasAnyRole(['ROLE-001', 'ROLE-002', 'ROLE-003', 'ROLE-004'])
const showAuditExceptions = auth.hasAnyRole(['ROLE-001'])

function closeMobileMenu() {
  mobileMenuOpen.value = false
}

async function logout() {
  loggingOut.value = true
  try {
    await auth.logout()
    await router.replace('/login')
  } catch {
    ElMessage.error('退出登录失败，请重试')
  } finally {
    loggingOut.value = false
  }
}
</script>

<template>
  <el-container class="admin-layout p018">
    <button
      v-if="mobileMenuOpen"
      class="admin-menu-overlay"
      type="button"
      aria-label="关闭管理端导航"
      @click="closeMobileMenu"
    />
    <el-aside width="236px" class="admin-aside" :class="{ 'is-open': mobileMenuOpen }">
      <div class="admin-brand-row">
        <div class="admin-brand-block">
          <span class="admin-brand-mark" aria-hidden="true"><PropertyMark /></span>
          <div class="admin-brand-copy">
            <div class="admin-brand">万象智枢</div>
            <div class="admin-brand-caption">{{ auth.user?.communityName || '物业管理工作区' }}</div>
          </div>
        </div>
        <el-button
          link
          class="mobile-menu-close"
          aria-label="关闭管理端导航"
          @click="closeMobileMenu"
        >
          关闭
        </el-button>
      </div>

      <el-menu router :default-active="route.path" class="admin-menu" @select="closeMobileMenu">
        <el-menu-item index="/admin">
          <AppNavIcon name="shift" />
          <span>工作台</span>
          <span class="nav-current" aria-hidden="true" />
        </el-menu-item>
        <el-sub-menu v-if="auth.hasAnyRole(['ROLE-001','ROLE-002','ROLE-003'])" index="staff-assistant">
          <template #title><AppNavIcon name="spark" /><span>AI 助手</span></template>
          <el-menu-item index="/admin/assistant/chat">工作对话</el-menu-item>
          <el-menu-item v-if="auth.hasAnyRole(['ROLE-001','ROLE-002'])" index="/admin/staff-assistant/dispatch-advice">待派工单与候选查询</el-menu-item>
          <el-menu-item v-if="auth.hasAnyRole(['ROLE-001'])" index="/admin/staff-assistant/model-settings">模型设置</el-menu-item>
        </el-sub-menu>
        <el-menu-item v-if="showAccounts" index="/admin/accounts"><AppNavIcon name="people" /><span>账号管理</span></el-menu-item>
        <el-menu-item v-if="showCommunity" index="/admin/community"><AppNavIcon name="building" /><span>小区台账</span></el-menu-item>
        <el-menu-item v-if="showOwnerContacts" index="/admin/owner-contacts"><AppNavIcon name="people" /><span>业主联系人</span></el-menu-item>
        <el-menu-item v-if="showOwnerAccounts" index="/admin/owner-accounts"><AppNavIcon name="user" /><span>业主账号</span></el-menu-item>
        <el-menu-item v-if="showOwnerNotifications" index="/admin/owner-notifications"><AppNavIcon name="chat" /><span>业主公告</span></el-menu-item>
        <el-menu-item v-if="showImports" index="/admin/imports"><AppNavIcon name="ledger" /><span>台账导入</span></el-menu-item>
        <el-menu-item v-if="showKnowledge" index="/admin/knowledge"><AppNavIcon name="book" /><span>知识库</span></el-menu-item>
        <el-menu-item v-if="showWorkOrders" index="/admin/work-orders"><AppNavIcon name="wrench" /><span>工单管理</span></el-menu-item>
        <el-sub-menu v-if="showConversations" index="customerservice">
          <template #title><AppNavIcon name="chat" /><span>客服中心</span></template>
          <el-menu-item index="/admin/conversations">对话列表</el-menu-item>
        </el-sub-menu>
        <el-sub-menu v-if="showAgentControls" index="agent">
          <template #title><AppNavIcon name="circuit" /><span>Agent 中心</span></template>
          <el-menu-item index="/admin/agent-controls">控制与失败任务</el-menu-item>
          <el-menu-item index="/admin/approvals">审批队列</el-menu-item>
        </el-sub-menu>
        <el-sub-menu v-if="showBilling" index="billing">
          <template #title><AppNavIcon name="ledger" /><span>收费管理</span></template>
          <el-menu-item index="/admin/billing/standards">收费标准</el-menu-item>
          <el-menu-item v-if="showBillGeneration" index="/admin/billing/generate">账单生成</el-menu-item>
          <el-menu-item index="/admin/billing/bills">账单与缴费</el-menu-item>
        </el-sub-menu>
        <el-menu-item v-if="showCollection" index="/admin/collection"><AppNavIcon name="coin" /><span>催缴管理</span></el-menu-item>
        <el-menu-item v-if="showAuditEvents" index="/admin/audit-events"><AppNavIcon name="search" /><span>审计查询</span></el-menu-item>
        <el-menu-item v-if="showAuditExceptions" index="/admin/audit-exceptions"><AppNavIcon name="alert" /><span>异常处置</span></el-menu-item>
      </el-menu>

      <div class="nav-footer">
        <span class="nav-footer-mark" aria-hidden="true"><PropertyMark /></span>
        <div>
          <strong>万象智枢</strong>
          <span>运营工作区</span>
        </div>
      </div>
    </el-aside>

    <el-container class="admin-content">
      <el-header class="admin-header">
        <div class="admin-header-title">
          <el-button
            class="mobile-menu-button"
            aria-label="打开管理端导航"
            @click="mobileMenuOpen = true"
          >
            菜单
          </el-button>
          <div class="admin-header-context">
            <span class="admin-header-eyebrow">万象智枢 · 管理端</span>
            <strong>{{ auth.user?.communityName || '运营工作区' }}</strong>
          </div>
        </div>
        <div class="admin-account">
          <span class="header-live"><span class="header-live-dot" aria-hidden="true" /> 已登录</span>
          <span class="admin-account-avatar" aria-hidden="true">{{ auth.user?.displayName?.slice(0, 1) || '管' }}</span>
          <span class="admin-account-name">{{ auth.user?.displayName || '管理员' }}</span>
          <el-button
            link
            type="primary"
            class="admin-logout"
            :loading="loggingOut"
            @click="logout"
          >
            退出登录
          </el-button>
        </div>
      </el-header>
      <el-main class="admin-main">
        <RouterView />
      </el-main>
    </el-container>
  </el-container>
</template>

<style scoped>
.admin-layout {
  height: 100vh;
  min-height: 0;
  overflow: hidden;
  background: var(--color-page);
  color: var(--p018-ink);
}

.admin-aside {
  position: relative;
  height: 100vh;
  min-height: 0;
  overflow-x: hidden;
  overflow-y: auto;
  border-right: 1px solid var(--p018-glass-border-dark);
  background: var(--color-nav);
  background: linear-gradient(180deg, var(--color-nav), var(--p018-ridge));
  box-shadow: inset -1px 0 0 var(--p018-glass-border-dark);
  color: var(--p018-paper-raised);
  transition: width var(--duration-overlay) ease, transform var(--duration-overlay) ease;
  scrollbar-color: var(--p018-ridge-soft) transparent;
}

.admin-aside::before {
  position: fixed;
  top: 0;
  left: 0;
  width: 236px;
  height: 100vh;
  background:
    linear-gradient(90deg, var(--p018-glass-border-dark) 1px, transparent 1px),
    radial-gradient(circle at 18% 8%, var(--p018-glass-border-dark), transparent 38%);
  background-size: 38px 38px, auto;
  content: '';
  opacity: 0.42;
  pointer-events: none;
}

.admin-brand-row,
.admin-brand-block,
.admin-header-title,
.admin-account,
.header-live {
  display: flex;
  align-items: center;
}

.admin-brand-row {
  position: relative;
  z-index: 1;
  min-height: 76px;
  padding: 0 var(--spacing-5);
  justify-content: space-between;
  border-bottom: 1px solid var(--p018-glass-border-dark);
}

.admin-brand-block {
  min-width: 0;
  gap: var(--spacing-3);
}

.admin-brand-mark {
  display: inline-grid;
  width: 40px;
  height: 40px;
  flex: 0 0 auto;
  place-items: center;
  padding: 7px;
  border: 1px solid var(--p018-highlight-line);
  border-radius: var(--p018-radius-sm);
  background: color-mix(in srgb, var(--p018-brass) 12%, transparent);
  color: var(--p018-brass-soft);
  box-shadow: inset 0 1px 0 var(--p018-glass-border-dark);
}

.admin-brand-copy {
  min-width: 0;
}

.admin-brand {
  color: var(--p018-paper-raised);
  font-family: var(--p018-font-display);
  font-size: 19px;
  font-weight: 600;
  line-height: 1.35;
  letter-spacing: 0.08em;
}

.admin-brand-caption {
  margin-top: 1px;
  overflow: hidden;
  color: var(--p018-stone-soft);
  font-size: 12px;
  font-weight: 400;
  letter-spacing: 0.01em;
  line-height: 1.5;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.admin-menu {
  position: relative;
  z-index: 1;
  border-right: none;
  padding: 14px var(--spacing-3) 12px;
  background: transparent;
  --el-menu-bg-color: transparent;
  --el-menu-text-color: color-mix(in srgb, var(--p018-paper-raised) 74%, transparent);
  --el-menu-active-color: var(--p018-paper-raised);
  --el-menu-hover-bg-color: color-mix(in srgb, var(--p018-brass) 12%, transparent);
  --el-menu-item-height: 44px;
  --el-menu-sub-item-height: 38px;
}

.admin-menu :deep(.el-menu-item),
.admin-menu :deep(.el-sub-menu__title) {
  min-height: 44px;
  margin: 2px 0;
  gap: var(--spacing-3);
  border-radius: var(--p018-radius-sm);
  color: color-mix(in srgb, var(--p018-paper-raised) 74%, transparent);
  line-height: 44px;
  transition: background-color var(--p018-quick) ease, color var(--p018-quick) ease, transform var(--p018-press) var(--p018-ease-press);
}

.admin-menu :deep(.el-menu-item:active),
.admin-menu :deep(.el-sub-menu__title:active) {
  transform: scale(0.985);
}

.admin-menu :deep(.el-menu-item.is-active),
.admin-menu :deep(.el-sub-menu.is-active > .el-sub-menu__title) {
  background: color-mix(in srgb, var(--p018-paper-raised) 12%, transparent);
  box-shadow: inset 0 0 0 1px var(--p018-glass-border-dark), inset 0 1px 0 var(--p018-glass-border-dark);
  color: var(--p018-paper-raised);
  font-weight: 600;
}

.admin-menu :deep(.el-menu-item.is-active)::before {
  position: absolute;
  left: 0;
  width: 3px;
  height: 18px;
  border-radius: 0 999px 999px 0;
  background: var(--p018-brass);
  content: '';
}

.admin-menu :deep(.el-sub-menu .el-menu-item) {
  min-height: 36px;
  padding-left: 48px !important;
  color: color-mix(in srgb, var(--p018-paper-raised) 62%, transparent);
  font-size: 12px;
  line-height: 36px;
}

.admin-menu :deep(.el-menu-item:focus-visible),
.admin-menu :deep(.el-sub-menu__title:focus-visible),
.mobile-menu-button:focus-visible,
.mobile-menu-close:focus-visible,
.admin-menu-overlay:focus-visible,
.admin-logout:focus-visible {
  outline: none;
  box-shadow: var(--shadow-focus);
}

.nav-current {
  width: 5px;
  height: 5px;
  margin-left: auto;
  border-radius: 50%;
  background: var(--p018-brass);
  box-shadow: 0 0 0 4px color-mix(in srgb, var(--p018-brass) 14%, transparent);
}

.nav-footer {
  position: relative;
  z-index: 1;
  display: flex;
  align-items: center;
  gap: var(--spacing-3);
  margin: 8px var(--spacing-4) 18px;
  padding: 14px;
  border: 1px solid var(--p018-glass-border-dark);
  border-radius: var(--p018-radius-sm);
  background: color-mix(in srgb, var(--p018-paper-raised) 4%, transparent);
}

.nav-footer-mark {
  width: 26px;
  height: 26px;
  flex: 0 0 auto;
  color: var(--p018-brass);
}

.nav-footer div {
  display: grid;
  min-width: 0;
  gap: 2px;
}

.nav-footer strong {
  color: color-mix(in srgb, var(--p018-paper-raised) 82%, transparent);
  font-size: 12px;
  font-weight: 600;
}

.nav-footer span {
  color: color-mix(in srgb, var(--p018-paper-raised) 52%, transparent);
  font-size: 12px;
}

.admin-header {
  position: relative;
  z-index: 5;
  display: flex;
  height: 64px;
  align-items: center;
  justify-content: space-between;
  padding: 0 var(--admin-content-inline);
  border-bottom: 1px solid var(--p018-glass-border-light);
  background: var(--p018-paper-raised);
  background: var(--p018-glass-light);
  box-shadow: inset 0 1px 0 var(--p018-specular), 0 4px 22px color-mix(in srgb, var(--p018-ridge) 6%, transparent);
  -webkit-backdrop-filter: blur(22px) saturate(1.16);
  backdrop-filter: blur(22px) saturate(1.16);
}

.admin-header-title {
  min-width: 0;
  gap: var(--spacing-4);
}

.admin-header-context {
  min-width: 0;
}

.admin-account {
  gap: var(--spacing-3);
  white-space: nowrap;
}

.header-live {
  gap: var(--spacing-2);
  min-height: 28px;
  padding: 0 10px;
  border: 1px solid var(--p018-success-soft);
  border-radius: 999px;
  background: var(--p018-success-soft);
  color: var(--p018-success);
  font-size: 12px;
  font-weight: 600;
}

.header-live-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--p018-success);
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--p018-success) 14%, transparent);
}

.admin-account-avatar {
  display: inline-grid;
  width: var(--spacing-10);
  height: var(--spacing-10);
  place-items: center;
  border: 1px solid var(--p018-brass-soft);
  border-radius: var(--radius-pill);
  background: var(--p018-brass-soft);
  color: var(--p018-accent-deep);
  font-family: var(--p018-font-display);
  font-weight: 600;
}

.admin-account-name {
  color: var(--p018-ink);
  font-weight: 600;
}

.admin-header-eyebrow {
  display: block;
  color: var(--p018-ink-muted);
  font-family: var(--font-family-base);
  font-size: 12px;
  font-weight: 500;
  letter-spacing: 0.01em;
  line-height: 1.5;
}

.admin-header-title strong {
  display: block;
  margin-top: var(--spacing-1);
  color: var(--p018-ink);
  font-size: var(--font-size-h3);
  line-height: var(--line-height-h3);
}

.admin-logout {
  min-height: 36px;
  padding-inline: var(--spacing-3);
  border-radius: var(--radius-sm);
  color: var(--p018-accent-deep);
}

.admin-content {
  height: 100vh;
  min-width: 0;
  min-height: 0;
  overflow: hidden;
  background: var(--color-page);
}

.admin-main {
  flex: 1;
  min-width: 0;
  min-height: 0;
  overflow-x: hidden;
  overflow-y: auto;
  padding: var(--spacing-5) var(--admin-content-inline) var(--spacing-8);
  background-color: var(--p018-paper);
  background-image:
    radial-gradient(circle at 12% 6%, var(--p018-specular-soft), transparent 30%),
    linear-gradient(90deg, var(--p018-grid-line) 1px, transparent 1px),
    linear-gradient(var(--p018-grid-line) 1px, transparent 1px);
  background-size: auto, 56px 56px, 56px 56px;
}

.mobile-menu-button,
.mobile-menu-close,
.admin-menu-overlay {
  display: none;
}

@media (max-width: 767px) {
  .admin-aside {
    position: fixed;
    inset: 0 auto 0 0;
    z-index: 2001;
    width: min(84vw, 300px);
    overflow-y: auto;
    box-shadow: var(--p018-shadow-lift);
    transform: translateX(-100%);
    transition: transform var(--el-transition-duration);
  }

  .admin-aside.is-open {
    transform: translateX(0);
  }

  .admin-aside::before {
    width: 100%;
  }

  .admin-brand-row {
    min-height: 68px;
    padding: 0 var(--spacing-4);
  }

  .mobile-menu-button,
  .mobile-menu-close {
    display: inline-flex;
    min-height: 44px;
  }

  .mobile-menu-button {
    margin-right: var(--spacing-2);
  }

  .mobile-menu-close {
    margin-right: var(--spacing-2);
  }

  .admin-menu-overlay {
    display: block;
    position: fixed;
    inset: 0;
    z-index: 2000;
    padding: 0;
    border: 0;
    background: color-mix(in srgb, var(--p018-ridge) 56%, transparent);
    -webkit-backdrop-filter: blur(6px);
    backdrop-filter: blur(6px);
  }

  .admin-header {
    height: auto;
    min-height: 60px;
    padding: var(--spacing-3) var(--spacing-4);
  }

  .admin-header-title {
    min-width: 0;
  }

  .header-live,
  .admin-account-name,
  .admin-account-avatar {
    display: none;
  }

  .admin-main {
    padding: var(--spacing-4);
  }

  .admin-header-eyebrow {
    max-width: 42vw;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
}
</style>
