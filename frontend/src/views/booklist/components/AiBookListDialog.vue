<template>
  <el-dialog
    :model-value="modelValue"
    :width="dialogWidth"
    align-center
    append-to-body
    class="abd-dialog"
    :close-on-click-modal="!generating"
    :show-close="!generating"
    @update:model-value="onVisibleChange"
    @open="reset"
  >
    <template #header>
      <div class="abd-head">
        <div class="abd-head-copy">
          <span class="abd-eyebrow">AI 书单工坊</span>
          <h3>{{ step === 'preview' ? '预览与保存' : '生成一份专属书单' }}</h3>
        </div>
        <ol class="abd-indicator" aria-label="生成步骤">
          <li :class="{ active: step === 'form', done: step === 'preview' }">
            <i>1</i><span>生成条件</span>
          </li>
          <li class="abd-indicator-sep" aria-hidden="true"></li>
          <li :class="{ active: step === 'preview' }">
            <i>2</i><span>预览保存</span>
          </li>
        </ol>
      </div>
    </template>

    <!-- 第一步：生成条件（紧凑居中，无滚动） -->
    <div v-if="step === 'form' && !generating" class="abd-form">
      <p class="abd-lead">
        根据你的真实借阅记录与馆藏情况，结合协同过滤与主题语义生成导读和阅读线。
        生成结果只作预览，确认后才会保存到「我的书单」。
      </p>

      <div class="abd-field">
        <label class="abd-label" for="abd-theme-input">
          主题 / 兴趣 <em>选填</em>
        </label>
        <el-input
          id="abd-theme-input"
          v-model="form.theme"
          size="large"
          :maxlength="AI_THEME_MAX_LEN"
          show-word-limit
          placeholder="例如：中国近代史入门、科幻小说；不填则按借阅历史推荐"
          @keyup.enter="generate"
        />
        <div class="abd-presets">
          <span class="abd-presets-label">试试</span>
          <button
            v-for="preset in AI_THEME_PRESETS"
            :key="preset"
            type="button"
            class="abd-preset"
            :class="{ active: form.theme === preset }"
            @click="form.theme = form.theme === preset ? '' : preset"
          >{{ preset }}</button>
        </div>
      </div>

      <div class="abd-field">
        <span class="abd-label">书目数量</span>
        <div class="abd-counts" role="group" aria-label="书目数量">
          <button
            v-for="n in AI_COUNT_PRESETS"
            :key="n"
            type="button"
            class="abd-count-opt"
            :class="{ active: form.count === n }"
            :aria-pressed="form.count === n"
            @click="form.count = n"
          >{{ n }} 本</button>
        </div>
      </div>

      <div class="abd-switch-card" :class="{ 'is-on': form.includeRead }">
        <div class="abd-switch-copy">
          <span class="abd-switch-title">包含已读过的书</span>
          <span class="abd-switch-tip">默认排除已读；打开后历史已读图书会标注「已读过」，保存后直接计入完成。</span>
        </div>
        <el-switch v-model="form.includeRead" />
      </div>

      <div class="abd-actions">
        <el-button size="large" @click="onVisibleChange(false)">取消</el-button>
        <el-button size="large" type="primary" @click="generate">生成书单预览</el-button>
      </div>
    </div>

    <!-- 首次生成中（从表单发起时整块显示生成动画；预览里点重新生成则保留旧草稿并叠加遮罩） -->
    <AiBookListGenerating v-else-if="step === 'form' || !draft" />

    <!-- 第二步：固定高度的双栏预览，左右各自滚动，不滚动整个弹窗 -->
    <div v-else class="abd-preview">
      <AiBookListPreview
        :draft="draft"
        :title="editTitle"
        :description="editDescription"
        :saving="saving"
        :regenerating="generating"
        @update:title="editTitle = $event"
        @update:description="editDescription = $event"
        @save="saveDraft"
        @regenerate="generate"
        @back="backToForm"
      />
      <Transition name="abd-fade">
        <div v-if="generating" class="abd-regen" role="status" aria-live="polite">
          <div class="abd-regen-box">
            <span class="abd-regen-orbit" aria-hidden="true"><i></i></span>
            <p>正在重新编排书单…</p>
          </div>
        </div>
      </Transition>
    </div>
  </el-dialog>
</template>

<script setup>
import { computed, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { bookListApi } from '@/api'
import AiBookListGenerating from './AiBookListGenerating.vue'
import AiBookListPreview from './AiBookListPreview.vue'
import {
  AI_COUNT_DEFAULT,
  AI_COUNT_PRESETS,
  AI_THEME_MAX_LEN,
  AI_THEME_PRESETS,
  BOOK_LIST_TITLE_MAX_LEN,
  buildDraftSavePayload,
} from '@/utils/bookList'

defineProps({
  modelValue: { type: Boolean, default: false },
})
const emit = defineEmits(['update:modelValue', 'saved'])

const router = useRouter()
const step = ref('form')
const generating = ref(false)
const saving = ref(false)
const draft = ref(null)
const editTitle = ref('')
const editDescription = ref('')
const form = reactive({ theme: '', count: AI_COUNT_DEFAULT, includeRead: false })

const dialogWidth = computed(() => (step.value === 'preview' && draft.value ? '1040px' : '600px'))

const reset = () => {
  step.value = 'form'
  generating.value = false
  saving.value = false
  draft.value = null
  editTitle.value = ''
  editDescription.value = ''
  form.theme = ''
  form.count = AI_COUNT_DEFAULT
  form.includeRead = false
}

const onVisibleChange = (visible) => {
  if (generating.value && !visible) return
  emit('update:modelValue', visible)
}

const generate = async () => {
  if (generating.value) return
  generating.value = true
  try {
    const theme = form.theme.trim()
    const data = await bookListApi.generateAi({
      theme: theme || undefined,
      count: form.count,
      includeRead: form.includeRead,
      // 重新生成时作废旧草稿，避免旧预览仍被当作有效草稿保存
      replaceDraftId: draft.value?.draftId || undefined,
    })
    draft.value = data
    editTitle.value = String(data?.title || '').slice(0, BOOK_LIST_TITLE_MAX_LEN)
    editDescription.value = data?.description || ''
    step.value = 'preview'
  } catch {
    // 拦截器已提示；首次生成失败留在表单，重新生成失败保留旧草稿
  } finally {
    generating.value = false
  }
}

const backToForm = () => {
  if (generating.value) return
  step.value = 'form'
}

const saveDraft = async () => {
  if (saving.value || generating.value || !draft.value) return
  const title = editTitle.value.trim() || draft.value.title || ''
  if (!title) {
    ElMessage.warning('请填写书单名称')
    return
  }
  if (title.length > BOOK_LIST_TITLE_MAX_LEN) {
    ElMessage.warning(`书单名称最多 ${BOOK_LIST_TITLE_MAX_LEN} 个字`)
    return
  }
  saving.value = true
  try {
    // 草稿已落库：优先走草稿保存接口（幂等，带标题/简介覆盖）；旧响应无 draftId 时回退直接创建
    const detail = draft.value?.draftId != null
      ? await bookListApi.saveDraft(draft.value.draftId, { title, description: editDescription.value })
      : await bookListApi.create(
        buildDraftSavePayload(draft.value, { title, description: editDescription.value })
      )
    ElMessage.success('已保存到我的书单')
    if (detail?.completedCount > 0) {
      ElMessage.info(`其中 ${detail.completedCount} 本你已读过，已直接计入完成`)
    }
    emit('saved', detail)
    emit('update:modelValue', false)
    if (detail?.id != null) router.push(`/booklist/${detail.id}`)
  } catch {
    // 拦截器已提示
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
/* el-dialog 会被 teleport 到 body，根节点样式用 :global 命中 */
:global(.abd-dialog) {
  max-width: 94vw;
  padding: 0;
  overflow: hidden;
  border-radius: var(--radius-lg);
  background: var(--color-bg-elevated);
}
:global(.abd-dialog .el-dialog__header) {
  margin: 0;
  padding: 18px 24px 14px;
  border-bottom: 1px solid var(--color-divider);
}
:global(.abd-dialog .el-dialog__headerbtn) {
  top: 16px;
  right: 16px;
}
:global(.abd-dialog .el-dialog__body) {
  padding: 0;
}
.abd-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-4);
  padding-right: 28px;
}
.abd-eyebrow {
  display: block;
  margin-bottom: 2px;
  font-size: var(--fs-caption);
  letter-spacing: var(--ls-wide);
  color: var(--color-primary);
}
.abd-head-copy h3 {
  margin: 0;
  font-family: var(--font-serif);
  font-size: var(--fs-h3);
  font-weight: 600;
  color: var(--color-text);
}
.abd-indicator {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  list-style: none;
  margin: 0;
  padding: 0;
  font-size: var(--fs-caption);
  color: var(--color-text-tertiary);
}
.abd-indicator li {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  white-space: nowrap;
}
.abd-indicator i {
  width: 20px;
  height: 20px;
  display: grid;
  place-items: center;
  border-radius: 50%;
  border: 1px solid var(--color-border-strong);
  font-style: normal;
  font-family: var(--font-mono);
  font-size: 10px;
}
.abd-indicator li.active {
  color: var(--color-primary);
  font-weight: 500;
}
.abd-indicator li.active i {
  border-color: var(--color-primary);
  background: var(--color-primary);
  color: var(--color-text-inverse);
}
.abd-indicator li.done {
  color: var(--color-secondary);
}
.abd-indicator li.done i {
  border-color: var(--color-secondary);
  background: var(--color-secondary);
  color: var(--color-text-inverse);
}
.abd-indicator-sep {
  width: 18px;
  height: 1px;
  background: var(--color-border-strong);
}

/* 表单 */
.abd-form { padding: var(--space-5) var(--space-6); }
.abd-lead {
  margin: 0 0 var(--space-4);
  font-size: var(--fs-small);
  line-height: 1.7;
  color: var(--color-text-secondary);
}
.abd-field { margin-bottom: var(--space-4); }
.abd-label {
  display: flex;
  align-items: baseline;
  gap: var(--space-2);
  margin-bottom: var(--space-2);
  font-size: var(--fs-small);
  font-weight: 600;
  color: var(--color-text);
}
.abd-label em { font-style: normal; font-weight: 400; font-size: var(--fs-caption); color: var(--color-text-tertiary); }
.abd-presets { display: flex; align-items: center; flex-wrap: wrap; gap: var(--space-2); margin-top: var(--space-3); }
.abd-presets-label { font-size: var(--fs-caption); color: var(--color-text-tertiary); }
.abd-preset {
  padding: 3px 10px;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-pill);
  background: var(--color-bg-elevated);
  color: var(--color-text-secondary);
  font: inherit;
  font-size: var(--fs-caption);
  cursor: pointer;
  transition: all var(--duration-fast) var(--ease-soft);
}
.abd-preset:hover,
.abd-preset.active { border-color: var(--color-primary); background: var(--color-primary-light); color: var(--color-primary); }
.abd-counts { display: flex; gap: var(--space-2); }
.abd-count-opt {
  flex: 1;
  height: 38px;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-elevated);
  color: var(--color-text-secondary);
  font: inherit;
  font-size: var(--fs-small);
  cursor: pointer;
  transition: all var(--duration-fast) var(--ease-soft);
}
.abd-count-opt:hover { border-color: var(--color-primary); color: var(--color-primary); }
.abd-count-opt.active {
  border-color: var(--color-primary);
  background: var(--color-primary);
  color: var(--color-text-inverse);
  font-weight: 500;
}
.abd-switch-card {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-4);
  padding: var(--space-3) var(--space-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-subtle);
  transition: border-color var(--duration-fast) var(--ease-soft);
}
.abd-switch-card.is-on {
  border-color: color-mix(in srgb, var(--color-primary) 45%, var(--color-border));
  background: color-mix(in srgb, var(--color-primary-light) 55%, var(--color-bg-elevated));
}
.abd-switch-copy {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.abd-switch-title {
  font-size: var(--fs-small);
  font-weight: 600;
  color: var(--color-text);
}
.abd-switch-tip {
  font-size: var(--fs-caption);
  line-height: 1.55;
  color: var(--color-text-tertiary);
}
.abd-actions { display: flex; justify-content: flex-end; gap: var(--space-2); margin-top: var(--space-5); }

/* 预览外层与重新生成遮罩 */
.abd-preview { position: relative; }
.abd-regen {
  position: absolute;
  inset: 0;
  z-index: 5;
  display: grid;
  place-items: center;
  background: color-mix(in srgb, var(--color-bg-elevated) 72%, transparent);
  backdrop-filter: blur(2px);
}
.abd-regen-box {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: var(--space-3);
  padding: var(--space-5) var(--space-6);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-lg);
  background: var(--color-bg-elevated);
  box-shadow: var(--shadow-md);
}
.abd-regen-orbit {
  position: relative;
  width: 40px;
  height: 40px;
  border: 1px solid var(--color-border);
  border-radius: 50%;
  animation: abd-spin 2.4s linear infinite;
}
.abd-regen-orbit i {
  position: absolute;
  top: -4px;
  left: 50%;
  width: 8px;
  height: 8px;
  margin-left: -4px;
  border-radius: 50%;
  background: var(--color-primary);
  box-shadow: 0 0 0 4px color-mix(in srgb, var(--color-primary) 18%, transparent);
}
.abd-regen-box p {
  margin: 0;
  font-size: var(--fs-small);
  color: var(--color-text-secondary);
}
.abd-fade-enter-active,
.abd-fade-leave-active {
  transition: opacity var(--duration-fast) var(--ease-soft);
}
.abd-fade-enter-from,
.abd-fade-leave-to {
  opacity: 0;
}
@keyframes abd-spin {
  to { transform: rotate(360deg); }
}
@media (max-width: 640px) {
  .abd-head { flex-direction: column; align-items: flex-start; gap: var(--space-2); }
  .abd-form { padding: var(--space-4); }
  .abd-counts { flex-wrap: wrap; }
  .abd-count-opt { flex: 1 0 28%; }
}
</style>
