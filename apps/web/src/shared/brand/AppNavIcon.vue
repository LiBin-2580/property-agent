<script setup lang="ts">
defineProps<{
  name: 'shift' | 'spark' | 'people' | 'building' | 'book' | 'wrench' | 'chat' | 'circuit' | 'ledger' | 'coin' | 'search' | 'alert' | 'home' | 'bill' | 'user'
}>()
</script>

<template>
  <svg class="app-nav-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
    <template v-if="name === 'shift'">
      <path d="M4 19V7.5L12 4l8 3.5V19" /><path d="M8 19v-5h8v5M3 19h18" /><path d="M9 8h.01M15 8h.01" />
    </template>
    <template v-else-if="name === 'spark'">
      <path d="M12 3.5 13.7 9l5.3 1.8-5.3 1.7L12 18l-1.7-5.5L5 10.8 10.3 9 12 3.5Z" /><path d="M18.5 16.5 19.2 19l2.3.7-2.3.8-.7 2.3-.8-2.3-2.2-.8 2.2-.7.8-2.5Z" />
    </template>
    <template v-else-if="name === 'people'">
      <circle cx="9" cy="8" r="2.6" /><path d="M4 19v-1a5 5 0 0 1 10 0v1M16 6.4a2.6 2.6 0 0 1 0 5.1M17 14.2a4.3 4.3 0 0 1 3 4.1V19h-3" />
    </template>
    <template v-else-if="name === 'building'">
      <path d="M4 20V5.5L13 3v17M13 9h7v11M2.5 20h19" /><path d="M7 8h2M7 12h2M7 16h2M16 12h1M16 16h1" />
    </template>
    <template v-else-if="name === 'book'">
      <path d="M4 5.5A2.5 2.5 0 0 1 6.5 3H20v16.5H6.5A2.5 2.5 0 0 0 4 22V5.5Z" /><path d="M4 18.5A2.5 2.5 0 0 1 6.5 16H20M8 7h8M8 10.5h6" />
    </template>
    <template v-else-if="name === 'wrench'">
      <path d="M14.5 6.5a4.3 4.3 0 0 0-5.6 5.6L3.8 17.2a2 2 0 0 0 2.9 2.9l5.1-5.1a4.3 4.3 0 0 0 5.6-5.6l-2.7 2.7-2.9-2.9 2.7-2.7Z" />
    </template>
    <template v-else-if="name === 'chat'">
      <path d="M4 5.5h16v10H9l-5 4v-14Z" /><path d="M8 9h8M8 12h5" />
    </template>
    <template v-else-if="name === 'circuit'">
      <circle cx="12" cy="12" r="2.2" /><path d="M12 3v4M12 17v4M3 12h4M17 12h4M6 6l2.7 2.7M15.3 15.3 18 18M18 6l-2.7 2.7M8.7 15.3 6 18" />
    </template>
    <template v-else-if="name === 'ledger'">
      <path d="M5 4h14v16H5zM8.5 8h7M8.5 12h7M8.5 16h4" />
    </template>
    <template v-else-if="name === 'coin'">
      <ellipse cx="12" cy="6.5" rx="7" ry="3" /><path d="M5 6.5v5c0 1.7 3.1 3 7 3s7-1.3 7-3v-5M5 11.5v5c0 1.7 3.1 3 7 3s7-1.3 7-3v-5" />
    </template>
    <template v-else-if="name === 'search'">
      <circle cx="10.5" cy="10.5" r="6" /><path d="m15 15 5 5M8 10.5h5M10.5 8v5" />
    </template>
    <template v-else-if="name === 'alert'">
      <path d="M12 3.5 21 20H3l9-16.5Z" /><path d="M12 9v4.5M12 17h.01" />
    </template>
    <template v-else-if="name === 'home'">
      <path d="M4 11 12 4l8 7v9h-5v-5H9v5H4v-9Z" />
    </template>
    <template v-else-if="name === 'bill'">
      <path d="M6 3h12v18l-3-1.8L12 21l-3-1.8L6 21V3Z" /><path d="M9 7.5h6M9 11h6M9 14.5h3" />
    </template>
    <template v-else>
      <circle cx="12" cy="8" r="3.2" /><path d="M5 21a7 7 0 0 1 14 0" />
    </template>
  </svg>
</template>

<style scoped>
.app-nav-icon {
  width: 19px;
  height: 19px;
  flex: 0 0 auto;
}
</style>
