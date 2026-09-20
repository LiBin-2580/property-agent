<script setup lang="ts">
import { onShow } from '@dcloudio/uni-app'
import ComingSoonPage from '@/components/ComingSoonPage.vue'
import { useSession } from '@/stores/session'
onShow(() => useSession().ensureRepairer())
</script>
<template><ComingSoonPage identity="repair" current="work-orders" title="我的维修工单" description="查看分配给本人的工单并更新维修进度。" /></template>
