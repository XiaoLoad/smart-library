<template>
  <header class="c-page-header">
    <div class="c-page-header__main">
      <slot name="eyebrow" />
      <h1 class="c-page-header__title">{{ title }}</h1>
      <p v-if="description || $slots.description" class="c-page-header__desc">
        <slot name="description">{{ description }}</slot>
      </p>
    </div>
    <div v-if="$slots.meta || $slots.actions" class="c-page-header__side">
      <slot name="meta" />
      <slot name="actions" />
    </div>
  </header>
</template>

<script setup>
defineProps({
  title: { type: String, required: true },
  description: { type: String, default: '' },
})
</script>

<style scoped>
.c-page-header {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: var(--space-5);
  margin-bottom: var(--space-5);
}

.c-page-header__main {
  min-width: 0;
}

.c-page-header__title {
  margin: 0 0 var(--space-2);
  font-family: var(--font-serif);
  font-size: clamp(1.75rem, 2.2vw, 2.05rem);
  font-weight: 600;
  line-height: 1.15;
  letter-spacing: -0.02em;
  color: var(--color-text);
}

.c-page-header__desc {
  margin: 0;
  font-size: var(--fs-small);
  line-height: 1.7;
  color: var(--color-text-tertiary);
}

.c-page-header__side {
  flex-shrink: 0;
  display: flex;
  align-items: flex-end;
  justify-content: flex-end;
  flex-wrap: wrap;
  gap: var(--space-3) var(--space-4);
  padding-bottom: 2px;
}

@media (max-width: 768px) {
  .c-page-header {
    flex-direction: column;
    align-items: flex-start;
    gap: var(--space-3);
  }

  .c-page-header__side {
    width: 100%;
    justify-content: flex-start;
  }
}
</style>
