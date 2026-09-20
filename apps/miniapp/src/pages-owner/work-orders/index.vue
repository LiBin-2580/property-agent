<script setup lang="ts">
import { onShow } from '@dcloudio/uni-app'
import ComingSoonPage from '@/components/ComingSoonPage.vue'
import { useSession } from '@/stores/session'
onShow(() => useSession().ensureOwner())
</script>
<template><ComingSoonPage identity="owner" current="work-orders" title="我的报修" description="提交报修并查看维修处理进度。" /></template>
