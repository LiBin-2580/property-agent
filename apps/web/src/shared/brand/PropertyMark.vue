<script setup lang="ts">
/** 万象智枢品牌标记：门洞、屋脊与一方院落。仅作为品牌/导航图形，不代替文字。 */
</script>

<template>
  <svg class="property-mark" viewBox="0 0 40 40" fill="none" aria-hidden="true">
    <path class="mark-roof" d="M5.5 18.5 20 6.5l14.5 12" />
    <path class="mark-frame" d="M9.5 18.5v15h21v-15" />
    <path class="mark-arch" d="M16.5 33.5v-7.2a3.5 3.5 0 0 1 7 0v7.2" />
    <path class="mark-court" d="M13 23.5h3.5M23.5 23.5H27" />
    <circle class="mark-light" cx="20" cy="3.6" r="1.5" />
  </svg>
</template>

<style scoped>
.property-mark {
  display: block;
  width: 100%;
  height: 100%;
  overflow: visible;
}

.mark-roof,
.mark-frame,
.mark-arch,
.mark-court {
  stroke: currentColor;
  stroke-width: 1.7;
  stroke-linecap: round;
  stroke-linejoin: round;
}

.mark-frame {
  stroke-width: 1.4;
  opacity: 0.86;
}

.mark-court {
  opacity: 0.52;
}

.mark-light {
  fill: var(--p018-brass);
  filter: drop-shadow(0 0 4px var(--p018-highlight-line));
}
</style>
