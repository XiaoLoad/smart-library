<template>
  <svg
    :width="size"
    :height="size"
    viewBox="0 0 24 24"
    fill="none"
    stroke="currentColor"
    :stroke-width="strokeWidth"
    stroke-linecap="round"
    stroke-linejoin="round"
    aria-hidden="true"
    v-html="ICONS[name] || ''"
  />
</template>

<script setup>
/**
 * AI 助手页专用图标。规格与全站 AppIcon 完全一致（24 网格 / 1.75 线宽 / 圆头圆角 / currentColor），
 * 只收录 AppIcon 没有的几个，避免为一个页面去改全站共用的图标表。
 */
defineProps({
  name: { type: String, required: true },
  size: { type: [Number, String], default: 18 },
  strokeWidth: { type: [Number, String], default: 1.75 },
})

const ICONS = {
  // 会话栏 · 侧栏面板
  panel: '<rect x="3.5" y="5" width="17" height="14" rx="2.5"/><path d="M9.5 5v14"/>',
  // 搜索
  search: '<circle cx="11" cy="11" r="6.5"/><path d="m19.5 19.5-3.8-3.8"/>',
  // 复制
  copy: '<rect x="8.5" y="8.5" width="11.5" height="11.5" rx="2"/><path d="M5.5 15.5a2 2 0 0 1-2-2v-8a2 2 0 0 1 2-2h8a2 2 0 0 1 2 2"/>',
  // 停止 · 实心方块
  stop: '<rect x="6.5" y="6.5" width="11" height="11" rx="1.5" fill="currentColor"/>',
  // 关闭
  close: '<path d="M6.5 6.5l11 11M17.5 6.5l-11 11"/>',
  // 朗读 · 音量
  speaker: '<path d="M4 9.5v5h3.3l4.7 4V5.5l-4.7 4z"/><path d="M15.4 9.2a4 4 0 0 1 0 5.6M17.9 6.8a7.5 7.5 0 0 1 0 10.4"/>',
  // 提示 · 感叹号
  alert: '<path d="M12 4.5 3.75 18.75h16.5z"/><path d="M12 10v4M12 16.6v.1"/>',
}
</script>
