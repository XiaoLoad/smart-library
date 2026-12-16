<template>
  <!-- 三点墨：思考态的统一指示器，滴入纸面后依次晕开 -->
  <span class="ac-ink" aria-hidden="true">
    <i></i>
    <i></i>
    <i></i>
  </span>
</template>

<script setup>
// 纯装饰：只负责动画，状态文案由调用方的 role="status" 承载
</script>

<style scoped>
.ac-ink {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}

.ac-ink i {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--ai-indigo);
  opacity: 0.22;
  transform: scale(0.55);
  animation: ac-ink-bloom 1.5s var(--ease-soft) infinite;
}

/* 依次错开，形成"一滴接一滴渗开"的节奏，而不是三个点一起闪 */
.ac-ink i:nth-child(2) {
  animation-delay: 0.18s;
}

.ac-ink i:nth-child(3) {
  animation-delay: 0.36s;
}

@keyframes ac-ink-bloom {
  0%,
  100% {
    transform: scale(0.55);
    opacity: 0.22;
  }
  45% {
    transform: scale(1);
    opacity: 0.8;
  }
}

/* 减少动效时保留静态三点，不用动画 */
@media (prefers-reduced-motion: reduce) {
  .ac-ink i {
    animation: none;
    opacity: 0.5;
  }
}
</style>
