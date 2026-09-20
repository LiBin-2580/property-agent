<script setup lang="ts">
import { onShow } from '@dcloudio/uni-app'
import ComingSoonPage from '@/components/ComingSoonPage.vue'
import { useSession } from '@/stores/session'
onShow(() => useSession().ensureOwner())
</script>
<template><ComingSoonPage identity="owner" current="conversations" title="物业服务" description="咨询物业问题并查看 Agent 或人工客服回复。" /></template>
