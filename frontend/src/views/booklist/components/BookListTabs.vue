<template>
  <div
    class="blt"
    role="tablist"
    aria-label="筛选书单"
    :style="{ '--blt-count': tabs.length, '--blt-index': activeIndex }"
  >
    <span class="blt-thumb" aria-hidden="true"></span>
    <button
      v-for="t in tabs"
      :key="t.value"
      type="button"
      class="blt-tab"
      :class="{ 'is-active': modelValue === t.value }"
      role="tab"
      :aria-selected="modelValue === t.value"
      @click="emit('update:modelValue', t.value)"
    >
      <span>{{ t.label }}</span>
      <span class="blt-count">{{ t.count }}</span>
    </button>
  </div>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({
  tabs: { type: Array, required: true },
  modelValue: { type: String, required: true },
})
const emit = defineEmits(['update:modelValue'])

const activeIndex = computed(() => {
  const index = props.tabs.findIndex((t) => t.value === props.modelValue)
  return index < 0 ? 0 : index
})
</script>

<style scoped>
/* 分段筛选：等宽列 + 绝对定位滑块，滑块宽度取轨道内容宽度均分 */
.blt {
  --blt-count: 4;
  --blt-index: 0;
  position: relative;
  display: inline-grid;
  grid-auto-flow: column;
  grid-auto-columns: 1fr;
  padding: 4px;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-pill);
  background: var(--color-bg-subtle);
}
.blt-thumb {
  position: absolute;
  top: 4px;
  bottom: 4px;
  left: 4px;
  width: calc((100% - 8px) / var(--blt-count));
  border-radius: var(--radius-pill);
  background: var(--color-bg-elevated);
  box-shadow: var(--shadow-sm);
  transform: translateX(calc(var(--blt-index) * 100%));
  transition: transform var(--duration) var(--ease-out);
  pointer-events: none;
}
[data-theme='dark'] .blt-thumb {
  background: var(--color-bg-muted);
}
.blt-tab {
  position: relative;
  z-index: 1;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: var(--space-2);
  padding: 6px 14px;
  border: none;
  border-radius: var(--radius-pill);
  background: transparent;
  color: var(--color-text-secondary);
  font: inherit;
  font-size: var(--fs-small);
  font-weight: 500;
  white-space: nowrap;
  cursor: pointer;
  transition: color var(--duration-fast) var(--ease-soft);
}
.blt-tab:hover {
  color: var(--color-primary);
}
.blt-tab.is-active {
  color: var(--color-primary);
}
.blt-count {
  min-width: 18px;
  padding: 0 5px;
  border-radius: var(--radius-pill);
  background: var(--color-bg-muted);
  color: var(--color-text-tertiary);
  font-family: var(--font-mono);
  font-size: 11px;
  line-height: 18px;
  text-align: center;
}
.blt-tab.is-active .blt-count {
  background: var(--color-primary-light);
  color: var(--color-primary);
}

@media (max-width: 768px) {
  .blt {
    width: 100%;
  }
  .blt-tab {
    gap: 4px;
    padding: 6px 6px;
    font-size: var(--fs-caption);
  }
}
</style>
