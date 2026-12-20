<template>
  <div class="bs3d" :class="{ 'is-ready': ready }">
    <!-- three.js 挂载点：useThreeStage 负责 renderer 生命周期与降级探测 -->
    <div ref="hostRef" class="bs3d-stage" aria-hidden="true"></div>

    <!-- 无 WebGL / 减少动效 / 窄屏时的静态书架降级：同样展示全部图书 -->
    <div v-if="!ready && disabled" class="bs3d-fallback" role="list" aria-label="书单书架">
      <button
        v-for="b in books"
        :key="b.key"
        type="button"
        class="bs3d-fb-book"
        role="listitem"
        :title="`${b.title} · 点击查看详情`"
        @click="emit('select', b.bookId)"
      >
        <span class="bs3d-fb-cover">
          <img
            v-if="b.coverUrl && !broken.has(b.key)"
            :src="b.coverUrl"
            :alt="b.title"
            loading="lazy"
            @error="broken.add(b.key)"
          />
          <span v-else class="bs3d-fb-char">{{ b.title?.charAt(0) || '书' }}</span>
        </span>
        <span class="bs3d-fb-title">{{ b.title }}</span>
      </button>
    </div>

    <!-- 3D 模式下的交互提示：悬停时显示书名与跳转引导 -->
    <div v-if="ready" class="bs3d-overlay" aria-hidden="true">
      <span v-if="hovered" class="bs3d-tip is-hover">
        《{{ hovered.title }}》<em>点击查看详情 →</em>
      </span>
      <span v-else class="bs3d-tip">悬停抽出封面 · 点击查看详情</span>
    </div>
  </div>
</template>

<script setup>
import { reactive, ref } from 'vue'
import { useThreeStage } from '@/three/core/useStage'

// 小于该宽度时直接用静态书架，避免窄屏下 3D 书本过小与移动端消耗 GPU 流量
const MIN_3D_WIDTH = 1180

const props = defineProps({
  books: { type: Array, default: () => [] },
})
const emit = defineEmits(['select'])

const hostRef = ref(null)
const broken = reactive(new Set())
const hovered = ref(null)
// 预加载好的封面按书目顺序交给场景，首帧即真实封面，避免占位封面替换时闪烁
const coverImages = []

const { ready, disabled } = useThreeStage({
  hostRef,
  load: async () => {
    const module = await import('@/three/scenes/booklistShelf/index.js')
    const loaded = await module.preloadCoverImages(props.books)
    loaded.forEach((img, index) => {
      coverImages[index] = img
    })
    return module
  },
  minWidth: MIN_3D_WIDTH,
  params: {
    books: props.books,
    coverImages,
    onSelect: (bookId) => emit('select', bookId),
    onHover: (book) => {
      hovered.value = book || null
    },
  },
})
</script>

<style scoped>
.bs3d {
  position: relative;
  width: 100%;
  height: 100%;
  min-height: 300px;
  overflow: hidden;
  border-radius: var(--radius-md);
  background: transparent;
}
/* 首帧渲染完成后淡入并轻微上移：形成进入详情页的书架入场过渡 */
.bs3d-stage {
  position: absolute;
  inset: 0;
  opacity: 0;
  transform: translateY(8px);
  transition: opacity 360ms var(--ease-out), transform 460ms var(--ease-out);
}
.bs3d.is-ready .bs3d-stage {
  opacity: 1;
  transform: translateY(0);
}
.bs3d-stage :deep(canvas) {
  display: block;
  width: 100%;
  height: 100%;
}

/* 静态降级书架：奶白档案卡 + 细网格底，与 3D 档案书架同一语言 */
.bs3d-fallback {
  position: absolute;
  inset: 0;
  overflow-y: auto;
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(66px, 1fr));
  gap: var(--space-3) var(--space-2);
  align-content: start;
  padding: var(--space-4) var(--space-3);
  background-color: var(--color-bg-subtle);
  background-image:
    linear-gradient(var(--color-divider) 1px, transparent 1px),
    linear-gradient(90deg, var(--color-divider) 1px, transparent 1px);
  background-size: 28px 28px;
}
.bs3d-fb-book {
  display: flex;
  flex-direction: column;
  align-items: stretch;
  gap: 4px;
  padding: 0;
  border: none;
  background: transparent;
  color: inherit;
  cursor: pointer;
  text-align: left;
}
.bs3d-fb-cover {
  display: grid;
  place-items: center;
  aspect-ratio: 2 / 3;
  overflow: hidden;
  border-radius: 2px 4px 4px 2px;
  border: 1px solid var(--color-border);
  background: var(--color-bg-elevated);
  box-shadow: 4px 6px 12px -8px color-mix(in srgb, var(--color-text) 45%, transparent);
  transition: transform var(--duration-fast) var(--ease-soft), border-color var(--duration-fast) var(--ease-soft);
}
.bs3d-fb-book:hover .bs3d-fb-cover {
  transform: translateY(-5px);
  border-color: var(--color-primary);
}
.bs3d-fb-cover img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}
.bs3d-fb-char {
  font-family: var(--font-serif);
  font-size: 22px;
  font-weight: 700;
  color: var(--color-text);
}
.bs3d-fb-title {
  font-size: var(--fs-caption);
  line-height: 1.35;
  color: var(--color-text-secondary);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.bs3d-overlay {
  position: absolute;
  left: 0;
  right: 0;
  bottom: var(--space-4);
  display: flex;
  justify-content: center;
  padding: 0 var(--space-4);
  pointer-events: none;
}
.bs3d-tip {
  max-width: 100%;
  padding: 5px 14px;
  border-radius: var(--radius-pill);
  background: color-mix(in srgb, var(--color-bg-elevated) 88%, transparent);
  border: 1px solid var(--color-border);
  color: var(--color-text-secondary);
  font-size: var(--fs-caption);
  line-height: 1.6;
  backdrop-filter: blur(8px);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.bs3d-tip.is-hover {
  background: var(--color-primary);
  border-color: var(--color-primary);
  color: var(--color-text-inverse);
  font-weight: 500;
}
.bs3d-tip em {
  margin-left: 6px;
  font-style: normal;
  font-weight: 400;
  color: color-mix(in srgb, var(--color-text-inverse) 72%, transparent);
}
</style>
