<script setup lang="ts">
/**
 * PAGE-OWN-001：业主首页。
 *
 * M8-6c 实现：
 * - 房屋摘要
 * - 账单、报修、消息快捷入口
 * - 不暴露内部失败任务、审计、模型错误或 Prompt
 */
import { computed } from 'vue'
import { useRouter } from 'vue-router'
import { useOwnerAuthStore } from '@/stores/ownerAuth'

const ownerAuth = useOwnerAuthStore()
const router = useRouter()

const user = computed(() => ownerAuth.user)
const units = computed(() => user.value?.units ?? [])

async function logout() {
  await ownerAuth.logout()
  router.replace({ name: 'owner-login' })
}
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
      <el-card class="status-card" shadow="hover" @click="router.push('/owner/conversations')">
        <div class="status-icon">💬</div>
        <div class="status-title">物业服务</div>
        <div class="status-desc">物业咨询与诉求消息，点击进入</div>
      </el-card>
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

.status-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(200px, 1fr));
  gap: var(--spacing-md);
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
