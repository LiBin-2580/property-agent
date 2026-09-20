<script setup lang="ts">
import { onShow } from '@dcloudio/uni-app'
import ComingSoonPage from '@/components/ComingSoonPage.vue'
import { useSession } from '@/stores/session'
onShow(() => useSession().ensureOwner())
</script>
<template><ComingSoonPage identity="owner" current="bills" title="物业账单" description="查看本人绑定房屋的账期、金额与缴费状态。" /></template>
