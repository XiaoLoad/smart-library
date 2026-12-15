<template>
  <!-- 纯装饰层：不进无障碍树，也不接收指针事件（交互仍归页面本身） -->
  <div ref="hostRef" class="three-stage" :class="{ 'is-ready': ready }" aria-hidden="true"></div>
</template>

<script setup>
import { ref } from 'vue'
import { useThreeStage } from '@/three/core/useStage'

const props = defineProps({
  /* 传一个返回 import() 的函数：three 与场景代码在这次调用之后才开始下载 */
  load: { type: Function, required: true },
  /* 容器在此之前已被 CSS 隐藏时的视口下限，用于省掉看不见的 WebGL 上下文 */
  minWidth: { type: Number, default: 0 },
})

const hostRef = ref(null)
const { ready } = useThreeStage({
  hostRef,
  load: () => props.load(),
  minWidth: props.minWidth,
})
</script>

<style scoped>
.three-stage {
  position: absolute;
  inset: 0;
  overflow: hidden;
  pointer-events: none;
  /* 场景首帧渲染完才淡入，避免出现一帧空白画布 */
  opacity: 0;
  transition: opacity 1.4s var(--ease-soft);
}

.three-stage.is-ready {
  opacity: 1;
}

.three-stage :deep(canvas) {
  display: block;
  width: 100%;
  height: 100%;
}
</style>
