<script setup lang="ts">
/**
 * PAGE-OWN-001：业主首页。
 *
 * M8-6c 实现：
 * - 房屋摘要
 * - 业务状态摘要（欠费、进行中报修、未读消息）
 * - 账单、报修、消息快捷入口
 * - 不暴露内部失败任务、审计、模型错误或 Prompt
 */
import { ref, computed, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { useOwnerAuthStore } from '@/stores/ownerAuth'
import { getOwnerDashboardSummary } from '@property-agent/api-client'

const ownerAuth = useOwnerAuthStore()
const router = useRouter()

const user = computed(() => ownerAuth.user)
const units = computed(() => user.value?.units ?? [])

const summaryLoading = ref(false)
const summaryError = ref(false)
const outstandingBillCount = ref<number>(0)
const activeWorkOrderCount = ref<number>(0)
const unreadMessageCount = ref<number>(0)

async function loadSummary() {
  summaryLoading.value = true
  summaryError.value = false
  try {
    const { data } = await getOwnerDashboardSummary()
    if (data) {
      outstandingBillCount.value = data.outstandingBillCount
      activeWorkOrderCount.value = data.activeWorkOrderCount
      unreadMessageCount.value = data.unreadMessageCount
    }
  } catch {
    summaryError.value = true
  } finally {
    summaryLoading.value = false
  }
}

async function logout() {
  await ownerAuth.logout()
  router.replace({ name: 'owner-login' })
}

onMounted(loadSummary)
</script>

<template>
  <div class="owner-home">
    <div class="owner-header">
      <div>
        <h2 class="owner-title">我的房屋</h2>
        <p class="owner-greeting">您好，{{ user?.name ?? '' }}（{{ user?.phone ?? '' }}）</p>
      </div>
      <el-button link type="primary" @click="logout">退出登录</el-button>
    </div>

    <el-empty
      v-if="units.length === 0"
      description="暂未绑定房屋，请联系物业"
      class="owner-empty"
    />

    <div v-else class="unit-list">
      <el-card v-for="unit in units" :key="unit.unitId" class="unit-card">
        <div class="unit-name">
          {{ unit.unitName }}
          <el-tag v-if="unit.isPrimaryPayer" size="small" type="primary">主要缴费责任人</el-tag>
        </div>
      </el-card>
    </div>

    <!-- 业务状态摘要 -->
    <el-alert v-if="summaryError" title="部分数据暂不可用" type="warning" show-icon :closable="false" style="margin-bottom: 12px;" />
    <div v-loading="summaryLoading" class="summary-grid">
      <el-card class="summary-card" shadow="hover" @click="router.push('/owner/bills')">
        <el-badge :value="outstandingBillCount" :hidden="outstandingBillCount === 0" :max="99">
          <div class="summary-icon">💰</div>
        </el-badge>
        <div class="summary-title">欠费</div>
        <div class="summary-count">{{ outstandingBillCount }}</div>
      </el-card>
      <el-card class="summary-card" shadow="hover" @click="router.push('/owner/work-orders')">
        <el-badge :value="activeWorkOrderCount" :hidden="activeWorkOrderCount === 0" :max="99">
          <div class="summary-icon">🔧</div>
        </el-badge>
        <div class="summary-title">进行中报修</div>
        <div class="summary-count">{{ activeWorkOrderCount }}</div>
      </el-card>
      <el-card class="summary-card" shadow="hover" @click="router.push('/owner/conversations')">
        <el-badge :value="unreadMessageCount" :hidden="unreadMessageCount === 0" :max="99">
          <div class="summary-icon">💬</div>
        </el-badge>
        <div class="summary-title">新消息</div>
        <div class="summary-count">{{ unreadMessageCount }}</div>
      </el-card>
    </div>

    <!-- 快捷入口 -->
    <div class="status-grid">
      <el-card class="status-card" shadow="hover" @click="router.push('/owner/bills')">
        <div class="status-icon">💰</div>
        <div class="status-title">物业账单</div>
        <div class="status-desc">查看应缴、已缴、未缴金额与账单详情</div>
      </el-card>
      <el-card class="status-card" shadow="hover" @click="router.push('/owner/work-orders')">
        <div class="status-icon">🔧</div>
        <div class="status-title">报修服务</div>
        <div class="status-desc">提交报修并查看处理进度</div>
      </el-card>
      <RouterLink class="status-link" :to="{ name: 'owner-conversations' }">
        <el-card class="status-card" shadow="hover">
          <div class="status-icon" aria-hidden="true">💬</div>
          <div class="status-title">物业 AI 助手</div>
          <div class="status-desc">咨询物业事项，获取报修指引</div>
        </el-card>
      </RouterLink>
    </div>
  </div>
</template>

<style scoped>
.owner-home {
  padding: var(--spacing-lg);
}

.owner-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  margin-bottom: var(--spacing-lg);
}

.owner-title {
  margin: 0;
  font-size: var(--font-size-xl);
}

.owner-greeting {
  margin: var(--spacing-xs) 0 0;
  color: var(--color-text-secondary);
}

.owner-empty {
  padding: var(--spacing-lg) 0;
}

.unit-list {
  display: grid;
  gap: var(--spacing-sm);
  margin-bottom: var(--spacing-lg);
}

.unit-name {
  display: flex;
  align-items: center;
  gap: var(--spacing-sm);
}

.summary-grid {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: var(--spacing-md);
  margin-bottom: var(--spacing-lg);
}

.summary-card {
  cursor: pointer;
  text-align: center;
  padding: var(--spacing-md);
}

.summary-icon {
  font-size: 28px;
  margin-bottom: var(--spacing-xs);
}

.summary-title {
  font-weight: 600;
  margin-bottom: var(--spacing-xs);
}

.summary-count {
  font-size: var(--font-size-lg);
  color: var(--color-primary);
  font-weight: 700;
}

.status-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(200px, 1fr));
  gap: var(--spacing-md);
}

.status-link {
  display: grid;
  border-radius: var(--radius-md);
  color: inherit;
  text-decoration: none;
}

.status-link:focus-visible {
  outline: 2px solid var(--color-primary);
  outline-offset: 2px;
}

.status-card {
  cursor: pointer;
  text-align: center;
  padding: var(--spacing-md);
}

.status-icon {
  font-size: 32px;
  margin-bottom: var(--spacing-sm);
}

.status-title {
  font-weight: 600;
  margin-bottom: var(--spacing-xs);
}

.status-desc {
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}
</style>
