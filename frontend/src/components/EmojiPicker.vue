<script setup>
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import AppIcon from './AppIcon.vue'

const props = defineProps({
  /** 触发器是否显示文字 */
  showLabel: { type: Boolean, default: true },
  /** 弹出层位置：触发器上方或下方 */
  placement: { type: String, default: 'top' },
  /** 弹出层水平对齐 */
  align: { type: String, default: 'left' },
  disabled: { type: Boolean, default: false },
  title: { type: String, default: '插入表情' },
})

const emit = defineEmits(['select'])

// 约 110 个高频 emoji，全部为 Unicode 字符，不依赖任何外部图片
const GROUPS = [
  {
    name: '表情',
    emojis: [
      '😀', '😃', '😄', '😁', '😆', '😅', '😂', '🤣', '😊', '😇', '🙂', '🙃', '😉', '😌',
      '😍', '🥰', '😘', '😗', '😋', '😛', '😜', '🤪', '🤨', '🧐', '🤓', '😎', '🥳', '😏',
      '😒', '😞', '😔', '😟', '😕', '🙁', '😣', '😖', '😫', '😩', '🥺', '😢', '😭', '😤',
      '😠', '😡', '🤯', '😳', '🥵', '🥶', '😱', '😨', '😰', '😥', '😓', '🤗', '🤔', '🤭',
      '🤫', '😶', '😐', '😑', '😬', '🙄', '😯', '😲', '🥱', '😴', '🤤', '😪', '😵', '🤐',
      '🤢', '🤮', '🤧', '😷', '🤒', '🤕',
    ],
  },
  {
    name: '手势',
    emojis: [
      '👍', '👎', '👏', '🙌', '🤝', '🙏', '💪', '👌', '✌️', '🤞', '🤟', '🤘', '👋', '👊',
      '✊', '👏', '🫶', '👀', '🧠', '🙇', '🤷', '🤦', '💁', '🙋',
    ],
  },
  {
    name: '符号与知识',
    emojis: [
      '💡', '🔥', '⭐', '✨', '✅', '❌', '❤️', '🧡', '💛', '💚', '💙', '💜', '🖤', '🤍',
      '💯', '🎉', '🎯', '🚀', '📌', '📎', '🔗', '📝', '📚', '📖', '💻', '🖥️', '⌨️', '💾',
      '📊', '📈', '📉', '🗂️', '📁', '🔒', '🔑', '🌐', '☁️', '⚡', '🛡️', '🐛', '🧩', '🎨',
      '📷', '🎬', '🎵', '🤖', '⚙️', '🔧', '🧪', '🔬', '🧮', '🏆', '💎', '🌟',
    ],
  },
]

const open = ref(false)
const rootRef = ref(null)

function toggle() {
  if (props.disabled) return
  open.value = !open.value
}

function close() {
  open.value = false
}

function pick(emoji) {
  emit('select', emoji)
  // 选择后保持面板打开，方便连续插入多个表情
}

function onDocumentClick(event) {
  if (rootRef.value && !rootRef.value.contains(event.target)) {
    close()
  }
}

function onDocumentKeydown(event) {
  if (event.key === 'Escape') close()
}

watch(
  () => props.disabled,
  (value) => {
    if (value) close()
  }
)

onMounted(() => {
  document.addEventListener('click', onDocumentClick)
  document.addEventListener('keydown', onDocumentKeydown)
})

onBeforeUnmount(() => {
  document.removeEventListener('click', onDocumentClick)
  document.removeEventListener('keydown', onDocumentKeydown)
})
</script>

<template>
  <div ref="rootRef" class="emoji-picker">
    <button
      type="button"
      class="emoji-trigger"
      :class="{ active: open }"
      :title="title"
      :aria-label="title"
      :aria-expanded="open"
      :disabled="disabled"
      @click="toggle"
    >
      <AppIcon name="smile" :size="16" />
      <span v-if="showLabel">表情</span>
    </button>

    <Transition name="emoji-pop">
      <div
        v-if="open"
        class="emoji-panel"
        :class="[`placement-${placement}`, `align-${align}`]"
        role="dialog"
        aria-label="选择表情"
      >
        <div class="emoji-panel-head">
          <span>选择表情</span>
          <button type="button" class="emoji-close" aria-label="关闭表情面板" @click="close">
            <AppIcon name="close" :size="14" />
          </button>
        </div>
        <div class="emoji-scroll">
          <div v-for="group in GROUPS" :key="group.name" class="emoji-group">
            <span class="emoji-group-name">{{ group.name }}</span>
            <div class="emoji-grid">
              <button
                v-for="emoji in group.emojis"
                :key="emoji"
                type="button"
                class="emoji-item"
                :title="emoji"
                @click="pick(emoji)"
              >
                {{ emoji }}
              </button>
            </div>
          </div>
        </div>
      </div>
    </Transition>
  </div>
</template>

<style scoped>
.emoji-picker {
  position: relative;
  display: inline-block;
}

.emoji-trigger {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 6px 10px;
  border: none;
  border-radius: 9px;
  background: transparent;
  color: var(--color-text-secondary);
  font-size: 0.83rem;
  font-weight: 500;
  transition: background-color var(--transition), color var(--transition);
}

.emoji-trigger:hover,
.emoji-trigger.active {
  background: var(--color-primary-soft);
  color: var(--color-primary);
}

.emoji-trigger:disabled {
  opacity: 0.5;
}

.emoji-panel {
  position: absolute;
  z-index: 40;
  width: 326px;
  max-width: calc(100vw - 32px);
  overflow: hidden;
  border: 1px solid var(--color-border);
  border-radius: 16px;
  background: #fff;
  box-shadow: var(--shadow-lg);
}

.emoji-panel.placement-top {
  bottom: calc(100% + 10px);
}

.emoji-panel.placement-bottom {
  top: calc(100% + 10px);
}

.emoji-panel.align-left {
  left: 0;
}

.emoji-panel.align-right {
  right: 0;
}

.emoji-panel-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 11px 12px 9px 14px;
  border-bottom: 1px solid var(--color-border);
  color: var(--color-text);
  font-size: 0.84rem;
  font-weight: 700;
}

.emoji-close {
  display: inline-grid;
  place-items: center;
  width: 26px;
  height: 26px;
  border: none;
  border-radius: 8px;
  background: transparent;
  color: var(--color-text-muted);
}

.emoji-close:hover {
  background: var(--color-primary-soft);
  color: var(--color-primary);
}

.emoji-scroll {
  max-height: 268px;
  overflow-y: auto;
  padding: 8px 10px 12px;
}

.emoji-group + .emoji-group {
  margin-top: 10px;
  padding-top: 10px;
  border-top: 1px dashed var(--color-border);
}

.emoji-group-name {
  display: block;
  margin-bottom: 6px;
  color: var(--color-text-muted);
  font-size: 0.72rem;
  font-weight: 600;
  letter-spacing: 0.04em;
}

.emoji-grid {
  display: grid;
  grid-template-columns: repeat(8, 1fr);
  gap: 2px;
}

.emoji-item {
  display: grid;
  place-items: center;
  width: 100%;
  aspect-ratio: 1;
  border: none;
  border-radius: 9px;
  background: transparent;
  font-size: 1.28rem;
  line-height: 1;
  transition: background-color 0.12s ease, transform 0.12s ease;
}

.emoji-item:hover {
  background: var(--color-primary-soft);
  transform: scale(1.18);
}

.emoji-pop-enter-active,
.emoji-pop-leave-active {
  transition: opacity 0.16s ease, transform 0.16s ease;
}

.emoji-pop-enter-from,
.emoji-pop-leave-to {
  opacity: 0;
  transform: translateY(6px) scale(0.97);
}

@media (max-width: 480px) {
  .emoji-panel {
    width: 286px;
  }

  .emoji-grid {
    grid-template-columns: repeat(7, 1fr);
  }
}
</style>
