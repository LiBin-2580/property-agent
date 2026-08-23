<script setup lang="ts">
/**
 * PAGE-AGT-002：Agent 控制与失败任务（骨架）。
 *
 * M4-5 只做页面框架 + 空态/占位；暂停/恢复操作与失败任务列表在 M8 提供。
 */
</script>

<template>
  <div class="agent-control-page">
    <div class="page-header">
      <h3 class="page-title">Agent 控制与失败任务</h3>
    </div>

    <el-empty description="暂停/恢复操作与失败任务列表将在 M8 提供">
      <template #image>
        <el-icon :size="64" class="empty-icon">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.5">
            <path d="M9.75 3.104v5.714a2.25 2.25 0 0 1-.659 1.591L5 14.5M9.75 3.104c-.251.023-.501.05-.75.082m.75-.082a24.301 24.301 0 0 1 4.5 0m0 0v5.714a2.25 2.25 0 0 0 .659 1.591L19 14.5m-4.75-11.396c.251.023.501.05.75.082M12 21a8.966 8.966 0 0 0 5.982-2.275M12 21a8.966 8.966 0 0 1-5.982-2.275M15.75 12a3.75 3.75 0 1 1-7.5 0 3.75 3.75 0 0 1 7.5 0Z" />
          </svg>
        </el-icon>
      </template>
    </el-empty>
  </div>
</template>

<style scoped>
.agent-control-page {
  padding: var(--spacing-md);
}

.page-header {
  margin-bottom: var(--spacing-lg);
}

.page-title {
  margin: 0;
  font-size: var(--font-size-lg);
}

.empty-icon {
  color: var(--color-text-muted);
}
</style>
