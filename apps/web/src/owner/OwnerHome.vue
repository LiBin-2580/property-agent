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
import AppNavIcon from '@/shared/brand/AppNavIcon.vue'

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
    <el-alert v-if="summaryError" title="部分数据暂不可用" type="warning" show-icon :closable="false" class="summary-alert" />
    <div v-loading="summaryLoading" class="summary-grid">
      <el-card class="summary-card" shadow="hover" @click="router.push('/owner/bills')">
        <el-badge :value="outstandingBillCount" :hidden="outstandingBillCount === 0" :max="99">
          <div class="summary-icon"><AppNavIcon name="bill" /></div>
        </el-badge>
        <div class="summary-title">欠费</div>
        <div class="summary-count">{{ outstandingBillCount }}</div>
      </el-card>
      <el-card class="summary-card" shadow="hover" @click="router.push('/owner/work-orders')">
        <el-badge :value="activeWorkOrderCount" :hidden="activeWorkOrderCount === 0" :max="99">
          <div class="summary-icon"><AppNavIcon name="wrench" /></div>
        </el-badge>
        <div class="summary-title">进行中报修</div>
        <div class="summary-count">{{ activeWorkOrderCount }}</div>
      </el-card>
      <el-card class="summary-card" shadow="hover" @click="router.push('/owner/conversations')">
        <el-badge :value="unreadMessageCount" :hidden="unreadMessageCount === 0" :max="99">
          <div class="summary-icon"><AppNavIcon name="chat" /></div>
        </el-badge>
        <div class="summary-title">新消息</div>
        <div class="summary-count">{{ unreadMessageCount }}</div>
      </el-card>
    </div>

    <!-- 快捷入口 -->
    <div class="status-grid">
      <el-card class="status-card" shadow="hover" @click="router.push('/owner/bills')">
        <div class="status-icon"><AppNavIcon name="bill" /></div>
        <div class="status-title">物业账单</div>
        <div class="status-desc">查看应缴、已缴、未缴金额与账单详情</div>
      </el-card>
      <el-card class="status-card" shadow="hover" @click="router.push('/owner/work-orders')">
        <div class="status-icon"><AppNavIcon name="wrench" /></div>
        <div class="status-title">报修服务</div>
        <div class="status-desc">提交报修并查看处理进度</div>
      </el-card>
      <el-card class="status-card" shadow="hover" @click="router.push('/owner/conversations')">
        <div class="status-icon"><AppNavIcon name="chat" /></div>
        <div class="status-title">物业服务</div>
        <div class="status-desc">物业咨询与诉求消息，点击进入</div>
      </el-card>
    </div>
  </div>
</template>

<style scoped>
.owner-home {
  display: grid;
  gap: var(--spacing-4);
  padding: 0;
}

.owner-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--spacing-3);
}

.owner-title {
  margin: 0;
  color: var(--p018-ink);
  font-family: var(--p018-font-display);
  font-size: 30px;
  font-weight: 600;
  letter-spacing: 0.01em;
  line-height: 1.3;
}

.owner-greeting {
  margin: 5px 0 0;
  color: var(--p018-ink-muted);
  font-size: 13px;
  line-height: 1.6;
}

.summary-alert {
  margin-bottom: 0;
}

.owner-empty {
  padding: var(--spacing-lg) 0;
}

.unit-list {
  display: grid;
  gap: var(--spacing-sm);
}

.unit-name {
  display: flex;
  align-items: center;
  gap: var(--spacing-sm);
}

.summary-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
}

.summary-card {
  cursor: pointer;
  padding: 14px 8px;
  text-align: center;
}

.summary-icon {
  display: inline-grid;
  width: 34px;
  height: 34px;
  margin-bottom: 6px;
  place-items: center;
  border-radius: 10px;
  background: var(--p018-brass-soft);
  color: var(--p018-accent-deep);
}

.summary-icon :deep(.app-nav-icon) {
  width: 20px;
  height: 20px;
}

.summary-title {
  margin-bottom: 2px;
  color: var(--p018-ink-muted);
  font-size: 12px;
  font-weight: 500;
}

.summary-count {
  color: var(--p018-accent-deep);
  font-family: var(--p018-font-display);
  font-size: 24px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  line-height: 1.15;
}

.status-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
  gap: 8px;
}

.status-card {
  cursor: pointer;
  padding: 16px;
  text-align: left;
}

.status-icon {
  display: inline-grid;
  width: 34px;
  height: 34px;
  margin-bottom: 8px;
  place-items: center;
  border: 1px solid var(--p018-border);
  border-radius: 10px;
  background: var(--p018-paper-sunk);
  color: var(--p018-ink-soft);
}

.status-icon :deep(.app-nav-icon) {
  width: 20px;
  height: 20px;
}

.status-title {
  margin-bottom: 3px;
  color: var(--p018-ink);
  font-size: 14px;
  font-weight: 600;
}

.status-desc {
  color: var(--p018-ink-muted);
  font-size: 12px;
  line-height: 1.55;
}
</style>
