<script setup lang="ts">
import { useRouter } from 'vue-router'

const router = useRouter()

function backHome() {
  void router.replace({ name: 'login' })
}
</script>

<template>
  <div class="forbidden-page">
    <el-result icon="warning" title="无权限" sub-title="当前账号缺少访问该页面的角色（FLOW-001 第 4 步）。">
      <template #extra>
        <el-button type="primary" @click="backHome">返回登录</el-button>
      </template>
    </el-result>
  </div>
</template>

<style scoped>
.forbidden-page {
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 100vh;
  background: var(--color-bg);
}
</style>