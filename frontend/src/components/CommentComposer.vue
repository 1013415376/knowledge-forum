<script setup>
import { computed, nextTick, onMounted, ref } from 'vue'
import AppIcon from './AppIcon.vue'
import EmojiPicker from './EmojiPicker.vue'

const props = defineProps({
  placeholder: { type: String, default: '写下你的评论，分享你的见解…' },
  maxLength: { type: Number, default: 1000 },
  submitting: { type: Boolean, default: false },
  submitLabel: { type: String, default: '发表评论' },
  autofocus: { type: Boolean, default: false },
  showCancel: { type: Boolean, default: false },
  compact: { type: Boolean, default: false },
  rows: { type: Number, default: 3 },
})

const emit = defineEmits(['submit', 'cancel'])

const text = ref('')
const textareaRef = ref(null)

const trimmed = computed(() => text.value.trim())
const count = computed(() => text.value.length)
const canSubmit = computed(() => trimmed.value.length > 0 && count.value <= props.maxLength && !props.submitting)
const nearLimit = computed(() => count.value >= props.maxLength * 0.9)

function focus() {
  nextTick(() => {
    const el = textareaRef.value
    if (!el) return
    el.focus()
    const end = el.value.length
    try {
      el.setSelectionRange(end, end)
    } catch (e) {
      // 某些输入框类型不支持 setSelectionRange，忽略
    }
  })
}

function clear() {
  text.value = ''
}

function setValue(value) {
  text.value = String(value == null ? '' : value).slice(0, props.maxLength)
}

/** 在当前光标位置插入文本（表情或纯文本） */
function insertAtCursor(snippet) {
  const el = textareaRef.value
  const value = text.value
  let start = value.length
  let end = value.length
  if (el && typeof el.selectionStart === 'number') {
    start = el.selectionStart
    end = el.selectionEnd
  }
  const nextValue = value.slice(0, start) + snippet + value.slice(end)
  if (nextValue.length > props.maxLength) {
    // 超出上限时不插入，保持光标位置
    return
  }
  text.value = nextValue
  const caret = start + snippet.length
  nextTick(() => {
    const input = textareaRef.value
    if (!input) return
    input.focus()
    try {
      input.setSelectionRange(caret, caret)
    } catch (e) {
      // 忽略
    }
  })
}

function onEmojiSelect(emoji) {
  insertAtCursor(emoji)
}

function handleSubmit() {
  if (!canSubmit.value) return
  emit('submit', trimmed.value)
}

function handleKeydown(event) {
  if ((event.ctrlKey || event.metaKey) && event.key === 'Enter') {
    event.preventDefault()
    handleSubmit()
  }
}

function handleCancel() {
  if (props.submitting) return
  emit('cancel')
}

onMounted(() => {
  if (props.autofocus) focus()
})

defineExpose({ focus, clear, setValue, insertAtCursor })
</script>

<template>
  <div class="composer" :class="{ compact }">
    <div class="composer-box">
      <textarea
        ref="textareaRef"
        v-model="text"
        class="composer-textarea"
        :rows="rows"
        :placeholder="placeholder"
        :maxlength="maxLength"
        :disabled="submitting"
        aria-label="评论内容"
        @keydown="handleKeydown"
      ></textarea>
      <div class="composer-bar">
        <EmojiPicker :show-label="false" placement="top" align="left" @select="onEmojiSelect" />
        <span class="composer-tip">Ctrl + Enter 快速发送</span>
        <span class="composer-count" :class="{ near: nearLimit }">{{ count }}/{{ maxLength }}</span>
        <button
          v-if="showCancel"
          type="button"
          class="btn btn-ghost btn-sm"
          :disabled="submitting"
          @click="handleCancel"
        >
          取消
        </button>
        <button
          type="button"
          class="btn btn-primary btn-sm composer-submit"
          :disabled="!canSubmit"
          @click="handleSubmit"
        >
          <span v-if="submitting" class="spinner"></span>
          <AppIcon v-else name="send" :size="14" />
          <span>{{ submitting ? '发送中…' : submitLabel }}</span>
        </button>
      </div>
    </div>
  </div>
</template>

<style scoped>
.composer {
  position: relative;
  min-width: 0;
}

.composer-box {
  border: 1.5px solid var(--color-border);
  border-radius: 16px;
  background: #fff;
  transition: border-color var(--transition), box-shadow var(--transition);
}

.composer-box:focus-within {
  border-color: var(--color-primary);
  box-shadow: 0 0 0 4px rgba(79, 70, 229, 0.1);
}

.composer-textarea {
  display: block;
  width: 100%;
  min-height: 84px;
  padding: 13px 14px 6px;
  border: none;
  border-radius: 16px 16px 0 0;
  background: transparent;
  font-size: 0.93rem;
  line-height: 1.7;
  resize: vertical;
}

.composer.compact .composer-textarea {
  min-height: 64px;
  font-size: 0.9rem;
  padding: 10px 12px 4px;
}

.composer-textarea:focus {
  outline: none;
}

.composer-textarea::placeholder {
  color: #9aa7b8;
}

.composer-bar {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 6px 10px 10px;
}

.composer.compact .composer-bar {
  padding: 4px 8px 8px;
}

.composer-tip {
  color: var(--color-text-muted);
  font-size: 0.74rem;
  white-space: nowrap;
}

.composer-count {
  margin-left: auto;
  color: var(--color-text-muted);
  font-size: 0.76rem;
  white-space: nowrap;
}

.composer-count.near {
  color: #d97706;
  font-weight: 600;
}

.composer-submit {
  flex-shrink: 0;
}

@media (max-width: 560px) {
  .composer-tip {
    display: none;
  }

  .composer-bar {
    gap: 6px;
  }
}
</style>
