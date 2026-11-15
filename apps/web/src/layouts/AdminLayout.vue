<script setup lang="ts">
import { RouterView } from 'vue-router'
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const router = useRouter()
const route = useRoute()
const loggingOut = ref(false)
const mobileMenuOpen = ref(false)
const navigation = computed(() => {
  const showAccounts = auth.hasAnyRole(['ROLE-001'])
  const showCommunity = auth.hasAnyRole(['ROLE-001', 'ROLE-002'])
  const showOwnerContacts = auth.hasAnyRole(['ROLE-001', 'ROLE-002', 'ROLE-003'])
  const showOwnerAccounts = auth.hasAnyRole(['ROLE-001', 'ROLE-002'])
  const showOwnerNotifications = auth.hasAnyRole(['ROLE-001'])
  const showImports = auth.hasAnyRole(['ROLE-001'])
  const showKnowledge = auth.hasAnyRole(['ROLE-001', 'ROLE-002', 'ROLE-003'])
  const showStaffAssistant = auth.hasAnyRole(['ROLE-001', 'ROLE-002', 'ROLE-003'])
  const showConversations = auth.hasAnyRole(['ROLE-001', 'ROLE-002'])
  const showAgentControls = auth.hasAnyRole(['ROLE-001', 'ROLE-002', 'ROLE-003'])
  const showBilling = auth.hasAnyRole(['ROLE-001', 'ROLE-003'])
  const showBillGeneration = auth.hasAnyRole(['ROLE-003'])
  const showWorkOrders = auth.hasAnyRole(['ROLE-001', 'ROLE-002'])
  const showCollection = auth.hasAnyRole(['ROLE-001', 'ROLE-003'])
  const showAuditEvents = auth.hasAnyRole(['ROLE-001', 'ROLE-002', 'ROLE-003', 'ROLE-004'])
  const showAuditExceptions = auth.hasAnyRole(['ROLE-001'])
  return {
    showAccounts, showCommunity, showOwnerContacts, showOwnerAccounts, showOwnerNotifications, showImports,
    showKnowledge, showStaffAssistant, showConversations, showAgentControls, showBilling, showBillGeneration,
    showWorkOrders, showCollection, showAuditEvents, showAuditExceptions,
  }
})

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
  <el-container class="admin-layout">
    <button
      v-if="mobileMenuOpen"
      class="admin-menu-overlay"
      type="button"
      aria-label="关闭管理端导航"
      @click="closeMobileMenu"
    />
    <el-aside width="228px" class="admin-aside" :class="{ 'is-open': mobileMenuOpen }">
      <div class="admin-brand-row">
        <div class="admin-brand-block">
          <span class="admin-brand-mark" aria-hidden="true"><svg viewBox="0 0 24 24" fill="none"><path d="m3 10 9-7 9 7v10a1 1 0 0 1-1 1h-5v-6H9v6H4a1 1 0 0 1-1-1V10Z" fill="currentColor" /><path d="M9 21v-6h6v6" stroke="var(--color-nav)" stroke-width="1.5" stroke-linejoin="round" /></svg></span>
          <div>
            <div class="admin-brand">物业 Agent</div>
            <div class="admin-brand-caption">让物业服务更智能</div>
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
        <el-menu-item index="/admin">工作台</el-menu-item>
        <el-menu-item v-if="navigation.showAccounts" index="/admin/accounts">账号管理</el-menu-item>
        <el-menu-item v-if="navigation.showCommunity" index="/admin/community">小区台账</el-menu-item>
        <el-menu-item v-if="navigation.showOwnerContacts" index="/admin/owner-contacts">业主联系人</el-menu-item>
        <el-menu-item v-if="navigation.showOwnerAccounts" index="/admin/owner-accounts">业主账号</el-menu-item>
        <el-menu-item v-if="navigation.showOwnerNotifications" index="/admin/owner-notifications">业主公告</el-menu-item>
        <el-menu-item v-if="navigation.showImports" index="/admin/imports">台账导入</el-menu-item>
        <el-menu-item v-if="navigation.showKnowledge" index="/admin/knowledge">知识库</el-menu-item>
        <el-menu-item v-if="navigation.showStaffAssistant" index="/admin/staff-assistant">AI 助手</el-menu-item>
        <el-menu-item v-if="navigation.showWorkOrders" index="/admin/work-orders">工单管理</el-menu-item>
        <el-sub-menu v-if="navigation.showConversations" index="customerservice">
          <template #title>客服中心</template>
          <el-menu-item index="/admin/conversations">对话列表</el-menu-item>
        </el-sub-menu>
        <el-sub-menu v-if="navigation.showAgentControls" index="agent">
          <template #title>Agent 中心</template>
          <el-menu-item index="/admin/agent-controls">控制与失败任务</el-menu-item>
          <el-menu-item index="/admin/approvals">审批队列</el-menu-item>
        </el-sub-menu>
        <el-sub-menu v-if="navigation.showBilling" index="billing">
          <template #title>收费管理</template>
          <el-menu-item index="/admin/billing/standards">收费标准</el-menu-item>
          <el-menu-item v-if="navigation.showBillGeneration" index="/admin/billing/generate">账单生成</el-menu-item>
          <el-menu-item index="/admin/billing/bills">账单与缴费</el-menu-item>
        </el-sub-menu>
        <el-menu-item v-if="navigation.showCollection" index="/admin/collection">催缴管理</el-menu-item>
        <el-menu-item v-if="navigation.showAuditEvents" index="/admin/audit-events">审计查询</el-menu-item>
        <el-menu-item v-if="navigation.showAuditExceptions" index="/admin/audit-exceptions">异常处置</el-menu-item>
      </el-menu>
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
            <span class="admin-header-eyebrow">物业 Agent · 管理端</span>
            <strong>{{ auth.user?.communityName || '运营工作区' }}</strong>
          </div>
        </div>
        <div class="admin-account">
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
  color: var(--color-text-primary);
}

.admin-aside {
  height: 100vh;
  min-height: 0;
  overflow-x: hidden;
  overflow-y: auto;
  background: linear-gradient(180deg, var(--color-admin-nav-start), var(--color-admin-nav-end));
  border-right: 1px solid color-mix(in srgb, var(--color-surface) 10%, transparent);
  color: var(--color-surface);
  transition: width var(--duration-overlay) ease, transform var(--duration-overlay) ease;
}

.admin-brand-row,
.admin-brand-block,
.admin-header-title {
  display: flex;
  align-items: center;
}

.admin-brand-row {
  min-height: 64px;
  padding: 0 var(--spacing-6);
  justify-content: space-between;
  border-bottom: 1px solid color-mix(in srgb, var(--color-surface) 10%, transparent);
}

.admin-brand-block {
  gap: var(--spacing-3);
}

.admin-brand-mark {
  display: inline-grid;
  width: 38px;
  height: 38px;
  place-items: center;
  border-radius: var(--radius-md);
  background: linear-gradient(145deg, var(--color-brand-500), var(--color-ai-500));
  color: var(--color-surface);
  font-size: var(--font-size-h3);
  font-weight: 700;
}

.admin-brand-mark svg { width: 23px; height: 23px; }

.admin-brand {
  color: var(--color-surface);
  font-size: var(--font-size-h2);
  font-weight: 700;
  line-height: var(--line-height-h3);
}

.admin-brand-caption {
  margin-top: var(--spacing-1);
  color: color-mix(in srgb, var(--color-surface) 64%, transparent);
  font-size: var(--font-size-secondary);
  line-height: var(--line-height-secondary);
}

.admin-menu {
  border-right: none;
  padding: var(--spacing-3) var(--spacing-2);
  background: transparent;
  --el-menu-bg-color: transparent;
  --el-menu-text-color: color-mix(in srgb, var(--color-surface) 72%, transparent);
  --el-menu-active-color: var(--color-surface);
  --el-menu-hover-bg-color: color-mix(in srgb, var(--color-brand-500) 22%, transparent);
  --el-menu-item-height: 47px;
  --el-menu-sub-item-height: 40px;
}

.admin-menu :deep(.el-menu-item),
.admin-menu :deep(.el-sub-menu__title) {
  margin: var(--spacing-1) 0;
  border-radius: var(--radius-sm);
  line-height: 47px;
  transition: background-color var(--duration-interaction) ease, color var(--duration-interaction) ease;
}

.admin-menu :deep(.el-menu-item.is-active),
.admin-menu :deep(.el-sub-menu.is-active > .el-sub-menu__title) {
  background: color-mix(in srgb, var(--color-brand-500) 38%, transparent);
  font-weight: 600;
  border-left: var(--spacing-1) solid var(--color-brand-500);
  box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--color-brand-200) 18%, transparent);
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

.admin-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  height: 64px;
  padding: 0 var(--admin-content-inline);
  border-bottom: 1px solid var(--color-border);
  background: color-mix(in srgb, var(--color-surface) 94%, transparent);
  backdrop-filter: blur(var(--admin-header-blur));
}

.admin-header-title {
  gap: var(--spacing-4);
  min-width: 0;
}

.admin-header-context {
  min-width: 0;
}

.admin-account {
  display: flex;
  align-items: center;
  gap: var(--spacing-3);
  white-space: nowrap;
}

.admin-account-avatar {
  display: inline-grid;
  width: var(--spacing-10);
  height: var(--spacing-10);
  place-items: center;
  border-radius: var(--radius-pill);
  background: var(--color-brand-50);
  color: var(--color-brand-700);
  font-weight: 700;
}

.admin-account-name {
  font-weight: 600;
}

.admin-header-eyebrow {
  display: block;
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
  line-height: var(--line-height-secondary);
}

.admin-header-title strong {
  display: block;
  margin-top: var(--spacing-1);
  color: var(--color-text-primary);
  font-size: var(--font-size-h3);
  line-height: var(--line-height-h3);
}

.admin-logout {
  min-height: 36px;
  padding-inline: var(--spacing-3);
  border-radius: var(--radius-sm);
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
    overflow-y: auto;
    box-shadow: var(--shadow-md);
    transform: translateX(-100%);
    transition: transform var(--el-transition-duration);
  }

  .admin-aside.is-open {
    transform: translateX(0);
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
    background: var(--el-overlay-color-lighter);
  }

  .admin-header {
    height: auto;
    min-height: 60px;
    padding: var(--spacing-3) var(--spacing-4);
  }

  .admin-header-title {
    min-width: 0;
  }

  .admin-account-name,
  .admin-account-avatar {
    display: none;
  }

  .admin-main {
    padding: var(--spacing-4);
  }

  .admin-header-eyebrow {
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
    max-width: 42vw;
  }
}
</style>
