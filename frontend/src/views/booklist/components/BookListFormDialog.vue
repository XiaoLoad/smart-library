<template>
  <el-dialog
    :model-value="modelValue"
    :title="isEdit ? '编辑书单' : '新建书单'"
    width="520px"
    append-to-body
    @update:model-value="emit('update:modelValue', $event)"
    @open="syncForm"
  >
    <el-form label-position="top" @submit.prevent>
      <el-form-item label="书单名称" required :error="titleError">
        <el-input
          v-model="form.title"
          :maxlength="BOOK_LIST_TITLE_MAX_LEN"
          show-word-limit
          placeholder="例如：中国近代史入门阅读"
        />
      </el-form-item>
      <el-form-item label="简介">
        <el-input
          v-model="form.description"
          type="textarea"
          :rows="2"
          maxlength="200"
          show-word-limit
          placeholder="一句话说明这份书单想读什么"
        />
      </el-form-item>
      <el-form-item label="阅读导读">
        <el-input
          v-model="form.guide"
          type="textarea"
          :rows="5"
          maxlength="4000"
          show-word-limit
          placeholder="可填写阅读建议；AI 生成的书单会自动填入导读，也可以在这里修改"
        />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="emit('update:modelValue', false)">取消</el-button>
      <el-button type="primary" :loading="saving" :disabled="!canSubmit" @click="submit">
        {{ isEdit ? '保存修改' : '创建书单' }}
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { bookListApi } from '@/api'
import { BOOK_LIST_SOURCE_MANUAL, BOOK_LIST_TITLE_MAX_LEN } from '@/utils/bookList'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  mode: { type: String, default: 'create' },
  list: { type: Object, default: null },
})
const emit = defineEmits(['update:modelValue', 'saved'])

const saving = ref(false)
const form = reactive({ title: '', description: '', guide: '' })
const isEdit = computed(() => props.mode === 'edit' && props.list?.id != null)
const titleError = computed(() => {
  const len = form.title.trim().length
  return len > BOOK_LIST_TITLE_MAX_LEN ? `书单名称不能超过 ${BOOK_LIST_TITLE_MAX_LEN} 个字` : ''
})
const canSubmit = computed(() => !!form.title.trim() && !titleError.value)

const syncForm = () => {
  form.title = props.list?.title || ''
  form.description = props.list?.description || ''
  form.guide = props.list?.guide || ''
}

const submit = async () => {
  const title = form.title.trim()
  if (!title || title.length > BOOK_LIST_TITLE_MAX_LEN || saving.value) return
  saving.value = true
  try {
    const payload = {
      title,
      description: form.description.trim(),
      guide: form.guide.trim(),
    }
    const detail = isEdit.value
      ? await bookListApi.update(props.list.id, payload)
      : await bookListApi.create({ ...payload, source: BOOK_LIST_SOURCE_MANUAL, stages: [] })
    ElMessage.success(isEdit.value ? '书单已更新' : '书单已创建')
    emit('saved', detail)
    emit('update:modelValue', false)
  } catch {
    // 拦截器已提示
  } finally {
    saving.value = false
  }
}
</script>
