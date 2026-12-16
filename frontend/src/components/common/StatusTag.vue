<template>
  <span class="c-status-tag" :class="`is-${type}`">
    <i v-if="dot" class="c-status-tag__dot" aria-hidden="true"></i>
    <span>{{ label }}</span>
  </span>
</template>

<script setup>
defineProps({
  label: { type: String, required: true },
  type: {
    type: String,
    default: 'info',
    validator: (v) => ['success', 'warning', 'danger', 'info', 'muted'].includes(v),
  },
  dot: { type: Boolean, default: true },
})
</script>

<style scoped>
.c-status-tag {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 2px 8px;
  border-radius: var(--radius-sm);
  font-size: var(--fs-caption);
  font-weight: 500;
  line-height: 1.5;
  white-space: nowrap;
}

.c-status-tag__dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: currentColor;
  flex-shrink: 0;
}

.c-status-tag.is-success {
  color: var(--color-success);
  background: var(--color-secondary-light);
}

.c-status-tag.is-warning {
  color: var(--color-warning);
  background: color-mix(in srgb, var(--color-warning) 12%, transparent);
}

.c-status-tag.is-danger {
  color: var(--color-danger);
  background: color-mix(in srgb, var(--color-danger) 10%, transparent);
}

.c-status-tag.is-info {
  color: var(--color-primary);
  background: var(--color-primary-light);
}

.c-status-tag.is-muted {
  color: var(--color-text-tertiary);
  background: var(--color-bg-subtle);
}
</style>
