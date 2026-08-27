<script setup lang="ts">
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

    <div class="placeholder-grid">
      <el-card class="placeholder-card" shadow="hover" @click="router.push('/owner/bills')">
        <template #header>物业账单</template>
        <p class="placeholder-text">查看应缴、已缴、未缴金额与账单详情</p>
      </el-card>
      <el-card class="placeholder-card" shadow="hover" @click="router.push('/owner/work-orders')">
        <template #header>报修服务</template>
        <p class="placeholder-text">提交报修并查看处理进度</p>
      </el-card>
      <el-card class="placeholder-card" shadow="hover" @click="router.push('/owner/conversations')">
        <template #header>物业服务</template>
        <p class="placeholder-text">物业咨询与诉求消息，点击进入</p>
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

.placeholder-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(200px, 1fr));
  gap: var(--spacing-sm);
}

.placeholder-text {
  margin: 0;
  color: var(--color-text-secondary);
}
</style>
