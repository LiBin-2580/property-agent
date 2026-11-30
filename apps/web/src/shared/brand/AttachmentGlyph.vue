<script setup lang="ts">
withDefaults(defineProps<{
  index?: number
  image?: boolean
}>(), { index: 1, image: true })
</script>

<template>
  <span class="attachment-glyph" aria-hidden="true">
    <svg viewBox="0 0 84 72" fill="none">
      <path class="sheet-back" d="M17 9h45l12 12v43H17z" />
      <path class="sheet-front" d="M10 14h44l11 11v38H10z" />
      <path class="fold" d="M54 14v12h11" />
      <template v-if="image">
        <path class="horizon" d="M18 52 34 34l10 10 6-6 8 10" />
        <circle class="sun" cx="25" cy="27" r="4" />
      </template>
      <template v-else>
        <path class="copy-line" d="M20 30h26M20 39h26M20 48h16" />
      </template>
      <path class="index-tick" d="M61 55h8M65 51v8" />
      <text class="index" x="63" y="66">{{ index }}</text>
    </svg>
  </span>
</template>

<style scoped>
.attachment-glyph {
  display: block;
  width: 100%;
  aspect-ratio: 84 / 72;
  color: var(--p018-ink-muted);
}

.attachment-glyph svg {
  width: 100%;
  height: 100%;
}

.sheet-back {
  fill: var(--p018-paper-deep);
  opacity: 0.52;
}

.sheet-front {
  fill: var(--p018-paper-raised);
  stroke: var(--p018-border-strong);
  stroke-width: 1.2;
}

.fold,
.horizon,
.copy-line {
  stroke: var(--p018-ink-muted);
  stroke-width: 1.2;
  stroke-linecap: round;
  stroke-linejoin: round;
}

.horizon,
.copy-line {
  opacity: 0.46;
}

.sun {
  fill: var(--p018-brass-soft);
  stroke: var(--p018-brass);
  stroke-width: 1;
}

.index-tick {
  stroke: var(--p018-brass);
  stroke-width: 1;
  stroke-linecap: round;
}

.index {
  fill: var(--p018-ink-muted);
  font-family: var(--p018-font-mono);
  font-size: 8px;
  text-anchor: middle;
  letter-spacing: 0.08em;
}
</style>
