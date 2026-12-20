<template>
  <div class="abp">
    <div class="abp-main">
      <!-- 左栏：书单信息与导读（独立滚动） -->
      <aside class="abp-info">
        <div class="abp-info-scroll">
          <span class="abp-kicker">书单信息</span>
          <div class="abp-title-wrap">
            <input
              class="abp-title-input"
              :value="title"
              :maxlength="BOOK_LIST_TITLE_MAX_LEN"
              placeholder="书单名称"
              aria-label="书单名称"
              @input="onTitleInput"
            />
            <span
              class="abp-title-count"
              :class="{ 'is-limit': title.length >= BOOK_LIST_TITLE_MAX_LEN }"
            >{{ title.length }}/{{ BOOK_LIST_TITLE_MAX_LEN }}</span>
          </div>
          <el-input
            class="abp-desc-input"
            type="textarea"
            :model-value="description"
            maxlength="200"
            :autosize="descAutosize"
            resize="none"
            placeholder="一句话简介（选填）"
            aria-label="书单简介"
            @update:model-value="emit('update:description', $event)"
          />

          <div v-if="metaChips.length" class="abp-chips">
            <span v-for="chip in metaChips" :key="chip.label" class="abp-chip" :class="{ 'is-warn': chip.warn }">
              {{ chip.label }}
            </span>
          </div>

          <div class="abp-divider"></div>

          <div class="abp-section-head">
            <span class="abp-kicker">阅读导读</span>
            <span class="abp-muted">AI 生成 · 仅供参考</span>
          </div>
          <div v-if="guideLines.length" class="abp-guide">
            <template v-for="(line, i) in guideLines" :key="i">
              <h4 v-if="line.type === 'heading'" class="abp-guide-heading">{{ line.text }}</h4>
              <p v-else-if="line.type === 'text'" class="abp-guide-p">{{ line.text }}</p>
              <div v-else class="abp-guide-gap"></div>
            </template>
          </div>
          <p v-else class="abp-empty">本次未生成导读，保存后可在书单详情中补充。</p>
          <p class="abp-disclaimer">书目均来自馆藏并已通过服务端校验；导读与推荐理由由 AI 生成，请以实际馆藏状态为准。</p>
        </div>
      </aside>

      <!-- 右栏：阅读线（独立滚动，不带动整个弹窗） -->
      <section class="abp-line">
        <header class="abp-line-head">
          <div>
            <span class="abp-kicker">阅读线</span>
            <h4>按阶段循序阅读</h4>
          </div>
          <span class="abp-total">{{ totalBooks }} 本</span>
        </header>
        <div class="abp-line-scroll">
          <div v-if="!stages.length" class="abp-empty">暂无可展示的书目</div>
          <section v-for="(stage, si) in stages" :key="si" class="abp-stage">
            <header class="abp-stage-head">
              <span class="abp-stage-no">{{ String(si + 1).padStart(2, '0') }}</span>
              <div class="abp-stage-copy">
                <h5>{{ stage.name || `第 ${si + 1} 阶段` }}</h5>
                <p v-if="stage.goal">{{ stage.goal }}</p>
              </div>
              <span class="abp-stage-count">{{ (stage.items || []).length }} 本</span>
            </header>
            <ul class="abp-items">
              <li v-for="(item, ii) in stage.items || []" :key="item.bookId || ii" class="abp-item">
                <span class="abp-order">{{ ii + 1 }}</span>
                <div class="abp-cover">
                  <img
                    v-if="item.coverUrl && !brokenCovers.has(item.bookId)"
                    :src="item.coverUrl"
                    :alt="item.title"
                    loading="lazy"
                    @error="brokenCovers.add(item.bookId)"
                  />
                  <span v-else>{{ item.title?.charAt(0) || '书' }}</span>
                </div>
                <div class="abp-item-main">
                  <div class="abp-item-title-row">
                    <h6>{{ item.title }}</h6>
                    <span v-if="item.alreadyRead" class="abp-tag is-done">已读过 · 计入完成</span>
                  </div>
                  <div class="abp-item-author">
                    {{ item.author || '佚名' }}
                    <template v-if="item.location"> · {{ item.location }}</template>
                  </div>
                  <p v-if="item.reason" class="abp-item-reason">{{ item.reason }}</p>
                  <div class="abp-item-foot">
                    <span v-if="item.availableCount > 0" class="abp-tag is-ok">
                      可借 {{ item.availableCount }}/{{ item.totalCount }}
                    </span>
                    <span v-else class="abp-tag is-off">暂无可借</span>
                  </div>
                </div>
              </li>
            </ul>
          </section>
        </div>
      </section>
    </div>

    <footer class="abp-foot">
      <span class="abp-foot-note">保存后可在「我的书单」中管理阅读线，阅读进度按借阅历史自动统计</span>
      <div class="abp-foot-actions">
        <el-button text :disabled="saving || regenerating" @click="emit('back')">返回修改</el-button>
        <el-button :loading="regenerating" :disabled="saving" @click="emit('regenerate')">
          {{ regenerating ? '重新编排中…' : '重新生成' }}
        </el-button>
        <el-button
          type="primary"
          :loading="saving"
          :disabled="regenerating || !totalBooks"
          @click="emit('save')"
        >{{ saving ? '保存中…' : '保存为书单' }}</el-button>
      </div>
    </footer>
  </div>
</template>

<script setup>
import { computed, reactive } from 'vue'
import { BOOK_LIST_TITLE_MAX_LEN, parseGuideLines } from '@/utils/bookList'

const props = defineProps({
  draft: { type: Object, required: true },
  title: { type: String, default: '' },
  description: { type: String, default: '' },
  saving: { type: Boolean, default: false },
  regenerating: { type: Boolean, default: false },
})
const emit = defineEmits(['update:title', 'update:description', 'save', 'regenerate', 'back'])

// 简介按内容自动撑高（至少 2 行，不设上限），避免长简介在文本域里被裁切
const DESC_MIN_ROWS = 2
const descAutosize = { minRows: DESC_MIN_ROWS }
const brokenCovers = reactive(new Set())
const onTitleInput = (event) => {
  // 双保险：maxlength 限制输入，这里再按字符上限截断一次，避免粘贴/输入法组合产生越界值
  emit('update:title', String(event?.target?.value || '').slice(0, BOOK_LIST_TITLE_MAX_LEN))
}
const meta = computed(() => props.draft?.meta || {})
const stages = computed(() => (Array.isArray(props.draft?.stages) ? props.draft.stages : []))
const guideLines = computed(() => parseGuideLines(props.draft?.guide || ''))
const totalBooks = computed(() =>
  stages.value.reduce((sum, s) => sum + (Array.isArray(s.items) ? s.items.length : 0), 0)
)
const metaChips = computed(() => {
  const m = meta.value
  const chips = []
  if (m.theme) chips.push({ label: `主题：${m.theme}`, warn: false })
  if (m.strategyLabel) chips.push({ label: m.strategyLabel, warn: false })
  if (m.historyCount != null) chips.push({ label: `基于 ${m.historyCount} 本历史借阅`, warn: false })
  if (m.filteredCount > 0) chips.push({ label: `已过滤 ${m.filteredCount} 本未收录`, warn: true })
  if (m.fallbackUsed) chips.push({ label: 'AI 暂不可用 · 基础书单', warn: true })
  if (m.insufficient) chips.push({ label: '馆藏可推荐数量不足', warn: true })
  return chips
})
</script>

<style scoped>
.abp {
  display: flex;
  flex-direction: column;
  height: min(76vh, 700px);
  min-height: 440px;
  background: var(--color-bg-elevated);
}
.abp-main {
  flex: 1;
  min-height: 0;
  display: grid;
  grid-template-columns: minmax(300px, 370px) minmax(0, 1fr);
}
.abp-info {
  min-height: 0;
  border-right: 1px solid var(--color-divider);
  background: var(--color-bg-subtle);
}
.abp-info-scroll {
  height: 100%;
  overflow-y: auto;
  padding: var(--space-5);
}
.abp-kicker { display: block; font-size: var(--fs-caption); letter-spacing: var(--ls-wide); color: var(--color-primary); }
.abp-title-wrap {
  position: relative;
  margin-top: var(--space-2);
}
.abp-title-input {
  display: block;
  width: 100%;
  padding: 0 52px var(--space-2) 0;
  border: none;
  border-bottom: 1px solid var(--color-border-strong);
  background: transparent;
  color: var(--color-text);
  font-family: var(--font-serif);
  font-size: var(--fs-h2);
  font-weight: 600;
  line-height: 1.35;
  outline: none;
  transition: border-color var(--duration-fast) var(--ease-soft);
}
.abp-title-count {
  position: absolute;
  right: 0;
  bottom: 10px;
  font-family: var(--font-mono);
  font-size: 10px;
  color: var(--color-text-tertiary);
  pointer-events: none;
}
.abp-title-count.is-limit {
  color: var(--color-warning);
}
.abp-title-input:focus {
  border-bottom-color: var(--color-primary);
}
.abp-desc-input { margin-top: var(--space-3); }
.abp-desc-input :deep(.el-textarea__inner) {
  padding: var(--space-2) var(--space-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-elevated);
  color: var(--color-text-secondary);
  font: inherit;
  font-size: var(--fs-small);
  line-height: 1.65;
  box-shadow: none;
  resize: none;
}
.abp-desc-input :deep(.el-textarea__inner:focus) {
  border-color: var(--color-primary);
  box-shadow: none;
}
.abp-chips { display: flex; flex-wrap: wrap; gap: var(--space-1); margin-top: var(--space-3); }
.abp-chip {
  padding: 1px 8px;
  border-radius: var(--radius-pill);
  background: var(--color-primary-light);
  color: var(--color-primary);
  font-size: var(--fs-caption);
  line-height: 1.7;
}
.abp-chip.is-warn { background: color-mix(in srgb, var(--color-warning) 14%, transparent); color: var(--color-warning); }
.abp-divider { height: 1px; margin: var(--space-4) 0; background: var(--color-divider); }
.abp-section-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: var(--space-2);
  margin-bottom: var(--space-2);
}
.abp-muted { font-size: var(--fs-caption); color: var(--color-text-tertiary); }
.abp-guide-heading {
  margin: var(--space-3) 0 var(--space-1);
  font-family: var(--font-serif);
  font-size: var(--fs-body);
  font-weight: 600;
  color: var(--color-text);
}
.abp-guide-heading:first-child {
  margin-top: 0;
}
.abp-guide-p {
  margin: 0;
  font-size: var(--fs-small);
  line-height: 1.8;
  color: var(--color-text-secondary);
  white-space: pre-wrap;
  word-break: break-word;
}
.abp-guide-gap { height: var(--space-2); }
.abp-empty { margin: 0; padding: var(--space-4) 0; font-size: var(--fs-small); color: var(--color-text-tertiary); text-align: center; }
.abp-disclaimer {
  margin: var(--space-4) 0 0;
  padding-top: var(--space-3);
  border-top: 1px dashed var(--color-divider);
  font-size: var(--fs-caption);
  line-height: 1.6;
  color: var(--color-text-tertiary);
}

/* 阅读线右栏 */
.abp-line {
  min-height: 0;
  display: flex;
  flex-direction: column;
}
.abp-line-head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: var(--space-3);
  padding: var(--space-4) var(--space-5) var(--space-3);
  border-bottom: 1px solid var(--color-divider);
}
.abp-line-head h4 {
  margin: var(--space-1) 0 0;
  font-family: var(--font-serif);
  font-size: var(--fs-h3);
  font-weight: 600;
  color: var(--color-text);
}
.abp-total { font-family: var(--font-mono); font-size: var(--fs-small); color: var(--color-text-tertiary); }
.abp-line-scroll {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: var(--space-4) var(--space-5) var(--space-5);
  display: flex;
  flex-direction: column;
  gap: var(--space-5);
}
.abp-stage-head {
  display: flex;
  align-items: flex-start;
  gap: var(--space-2);
  margin-bottom: var(--space-2);
}
.abp-stage-no {
  flex-shrink: 0;
  padding-top: 3px;
  font-family: var(--font-mono);
  font-size: var(--fs-caption);
  color: var(--color-primary);
}
.abp-stage-copy {
  flex: 1;
  min-width: 0;
}
.abp-stage-copy h5 {
  margin: 0;
  font-family: var(--font-serif);
  font-size: var(--fs-body);
  font-weight: 600;
  color: var(--color-text);
}
.abp-stage-copy p {
  margin: 2px 0 0;
  font-size: var(--fs-caption);
  line-height: 1.6;
  color: var(--color-text-tertiary);
}
.abp-stage-count {
  flex-shrink: 0;
  font-size: var(--fs-caption);
  color: var(--color-text-tertiary);
}
.abp-items {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
}
.abp-item {
  display: flex;
  align-items: flex-start;
  gap: var(--space-3);
  padding: var(--space-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-elevated);
  transition: border-color var(--duration-fast) var(--ease-soft), box-shadow var(--duration-fast) var(--ease-soft);
}
.abp-item:hover { border-color: var(--color-border-strong); box-shadow: var(--shadow-sm); }
.abp-order {
  flex-shrink: 0;
  width: 20px;
  height: 20px;
  margin-top: 2px;
  display: grid;
  place-items: center;
  border-radius: 50%;
  background: var(--color-bg-subtle);
  color: var(--color-text-secondary);
  font-family: var(--font-mono);
  font-size: var(--fs-caption);
}
.abp-cover {
  flex-shrink: 0;
  width: 44px;
  height: 60px;
  display: grid;
  place-items: center;
  overflow: hidden;
  border-radius: var(--radius-sm);
  background: var(--color-bg-muted);
  color: var(--color-text-tertiary);
  font-family: var(--font-serif);
  font-size: 18px;
}
.abp-cover img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}
.abp-item-main {
  flex: 1;
  min-width: 0;
}
.abp-item-title-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--space-1) var(--space-2);
}
.abp-item-title-row h6 {
  margin: 0;
  font-family: var(--font-serif);
  font-size: var(--fs-body);
  font-weight: 600;
  color: var(--color-text);
}
.abp-item-author {
  margin-top: 2px;
  font-size: var(--fs-caption);
  color: var(--color-text-tertiary);
}
.abp-item-reason {
  margin: var(--space-2) 0 0;
  font-size: var(--fs-small);
  line-height: 1.65;
  color: var(--color-text-secondary);
}
.abp-item-foot {
  margin-top: var(--space-2);
}
.abp-tag {
  display: inline-block;
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  line-height: 1.6;
}
.abp-tag.is-done { background: var(--color-secondary-light); color: var(--color-secondary); }
.abp-tag.is-ok { background: color-mix(in srgb, var(--color-success) 12%, transparent); color: var(--color-success); }
.abp-tag.is-off { background: var(--color-bg-muted); color: var(--color-text-tertiary); }
.abp-foot {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
  padding: var(--space-3) var(--space-5);
  border-top: 1px solid var(--color-divider);
  background: var(--color-bg-subtle);
}
.abp-foot-note { font-size: var(--fs-caption); line-height: 1.5; color: var(--color-text-tertiary); }
.abp-foot-actions { flex-shrink: 0; display: flex; align-items: center; gap: var(--space-2); }
@media (max-width: 860px) {
  .abp {
    height: min(78vh, 720px);
  }
  .abp-main {
    display: block;
    overflow-y: auto;
  }
  .abp-info {
    border-right: none;
    border-bottom: 1px solid var(--color-divider);
  }
  .abp-info-scroll,
  .abp-line-scroll {
    height: auto;
    overflow: visible;
  }
  .abp-foot {
    flex-direction: column;
    align-items: stretch;
  }
  .abp-foot-actions {
    justify-content: flex-end;
    flex-wrap: wrap;
  }
}
</style>
