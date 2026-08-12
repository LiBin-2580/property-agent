<script setup lang="ts">
import { useRouter } from 'vue-router'
import type { InternalLoginRequest } from '@property-agent/api-client'

const router = useRouter()

const placeholderForm: InternalLoginRequest = {
  username: '',
  password: '',
}

function goAdmin() {
  void router.push('/admin')
}

function goRepair() {
  void router.push('/repair')
}

function goOwner() {
  void router.push('/owner')
}
</script>

<template>
  <div class="login-page">
    <el-card class="login-card">
      <template #header>
        <h1>物业 Agent 登录占位页</h1>
      </template>
      <p class="login-tip">认证功能属 M2 里程碑，当前为骨架占位。</p>
      <el-input v-model="placeholderForm.username" placeholder="账号" class="login-field" />
      <el-input v-model="placeholderForm.password" type="password" placeholder="密码" class="login-field" />
      <div class="login-actions">
        <el-button type="primary" @click="goAdmin">进入物业管理端</el-button>
        <el-button @click="goRepair">进入维修端</el-button>
        <el-button @click="goOwner">进入业主端</el-button>
      </div>
    </el-card>
  </div>
</template>

<style scoped>
.login-page {
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 100vh;
  background: var(--color-bg);
}

.login-card {
  width: 360px;
}

.login-tip {
  color: var(--color-text-secondary);
}

.login-field {
  margin-bottom: var(--spacing-sm);
}

.login-actions {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-sm);
}
</style>
