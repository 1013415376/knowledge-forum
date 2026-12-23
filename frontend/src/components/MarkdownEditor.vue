<script setup>
import { nextTick, ref } from 'vue'
import AppIcon from './AppIcon.vue'
import MarkdownContent from './MarkdownContent.vue'
import { uploadApi } from '../api'
import { showToast } from '../store/toast'

/**
 * MarkdownEditor · 受控的 Markdown 正文编辑器
 *
 * - 真正的数据源永远是父级传入的 modelValue（纯 Markdown 字符串），本组件不保存额外正文副本。
 * - 工具栏操作只计算“新文本 + 新选区”，通过 update:modelValue 交回父级，父级更新后在 nextTick
 *   恢复焦点与选区；因此撤销栈、表单校验、草稿保存识别到的都是同一份文本。
 * - plain=true 时用于纯文本帖子：隐藏 Markdown 工具栏，预览按原始纯文本展示，不做任何语法解释。
 */
const props = defineProps({
  modelValue: { type: String, default: '' },
  placeholder: { type: String, default: '在这里写下正文内容…' },
  disabled: { type: Boolean, default: false },
  /** 纯文本模式：不显示 Markdown 工具栏，预览按原样显示 */
  plain: { type: Boolean, default: false },
  /** 传入后限制正文字符数（与发布校验的 MAX_CONTENT 保持一致，避免写超后才发现） */
  maxlength: { type: [Number, String], default: undefined },
})

const emit = defineEmits(['update:modelValue'])

const MAX_IMAGE_BYTES = 5 * 1024 * 1024

const mode = ref('edit')
const uploading = ref(false)
const textareaRef = ref(null)
const fileInputRef = ref(null)
let pendingSelection = null

const TOOLS = [
  { key: 'heading', glyph: 'H', label: '标题', title: '插入标题（## 二级标题）' },
  { key: 'bold', glyph: 'B', label: '加粗', title: '加粗（Ctrl+B）', strong: true },
  { key: 'italic', glyph: 'I', label: '斜体', title: '斜体（Ctrl+I）', italic: true },
  { key: 'quote', glyph: '❝', label: '引用', title: '插入引用' },
  { key: 'inlineCode', glyph: '`', label: '行内代码', title: '行内代码' },
  { key: 'codeBlock', glyph: '{ }', label: '代码块', title: '插入代码块' },
  { key: 'ul', glyph: '•', label: '无序列表', title: '无序列表' },
  { key: 'ol', glyph: '1.', label: '有序列表', title: '有序列表' },
  { key: 'link', icon: 'link', label: '链接', title: '插入链接（Ctrl+K）' },
  { key: 'table', glyph: '▦', label: '表格', title: '插入表格' },
  { key: 'image', icon: 'image', label: '图片', title: '上传并插入图片' },
]

function currentValue() {
  return typeof props.modelValue === 'string' ? props.modelValue : ''
}

/** 读取 textarea 当前选区；极端情况下（未挂载/异常）退化为在末尾追加 */
function getSelection() {
  const value = currentValue()
  const el = textareaRef.value
  if (!el) return { start: value.length, end: value.length }
  let start = typeof el.selectionStart === 'number' ? el.selectionStart : value.length
  let end = typeof el.selectionEnd === 'number' ? el.selectionEnd : start
  start = Math.max(0, Math.min(start, value.length))
  end = Math.max(start, Math.min(end, value.length))
  return { start, end }
}

/**
 * 统一出口：emit 新文本，并在父级回写后恢复焦点与光标。
 * pendingSelection 保存的是“新文本里的偏移量”。回写后若 textarea 的实际值与本次结果不一致
 * （例如父级截断/拒绝更新），则不动光标，避免把光标设到错误位置。
 */
function emitChange(nextValue, selStart, selEnd) {
  emit('update:modelValue', nextValue)
  pendingSelection = { start: selStart, end: selEnd, value: nextValue }
  nextTick(() => {
    const pending = pendingSelection
    pendingSelection = null
    if (!pending || mode.value !== 'edit' || props.disabled) return
    const el = textareaRef.value
    if (!el || el.value !== pending.value) return
    el.focus({ preventScroll: true })
    const max = el.value.length
    const start = Math.max(0, Math.min(pending.start, max))
    const end = Math.max(start, Math.min(pending.end, max))
    try {
      el.setSelectionRange(start, end)
    } catch (e) {
      /* 极少数环境（如 type=email）不支持 setSelectionRange，忽略即可 */
    }
  })
}

/* ---------------- 包裹型操作 ---------------- */

function wrapSelection(before, after, placeholderText) {
  if (props.disabled) return
  const value = currentValue()
  const { start, end } = getSelection()
  const selected = value.slice(start, end)
  const content = selected || placeholderText
  const insert = before + content + after
  const nextValue = value.slice(0, start) + insert + value.slice(end)
  // 选中占位文字，用户可以直接输入覆盖；已有选区时仍选中原文便于继续调整
  const selStart = start + before.length
  emitChange(nextValue, selStart, selStart + content.length)
}

function applyBold() {
  wrapSelection('**', '**', '加粗文本')
}

function applyItalic() {
  wrapSelection('*', '*', '斜体文本')
}

function applyInlineCode() {
  wrapSelection('`', '`', '代码')
}

function insertLink() {
  if (props.disabled) return
  const value = currentValue()
  const { start, end } = getSelection()
  const selected = value.slice(start, end)
  let insert = ''
  let selStart = start
  let selEnd = start

  if (/^https?:\/\/[^\s]+$/i.test(selected.trim())) {
    // 选中的已经是 URL：把它放到地址位，并选中待填写的链接文字
    const url = selected.trim()
    insert = `[链接文字](${url})`
    selStart = start + 1
    selEnd = selStart + '链接文字'.length
  } else if (selected) {
    // 已有文字：把它作为链接文字，把地址占位符选中方便直接粘贴覆盖
    const prefix = `[${selected}](`
    insert = `${prefix}https://)`
    selStart = start + prefix.length
    selEnd = selStart + 'https://'.length
  } else {
    insert = '[链接文字](https://)'
    selStart = start + 1
    selEnd = selStart + '链接文字'.length
  }

  emitChange(value.slice(0, start) + insert + value.slice(end), selStart, selEnd)
}

/* ---------------- 行级操作（标题 / 引用 / 列表） ---------------- */

/**
 * 把“当前选区覆盖到的整行”交给 transform 处理。
 * - 无选区时：只要光标在行内就处理该行，光标按行内长度变化平移；
 * - 有选区时：选区结尾恰好落在换行符上时不把下一行算进来，处理完选中所有被修改的行。
 */
function transformSelectedLines(transform) {
  if (props.disabled) return
  const value = currentValue()
  const { start, end } = getSelection()
  const from = value.lastIndexOf('\n', start - 1) + 1
  let endProbe = end
  if (end > start && value[end - 1] === '\n') endProbe = end - 1
  const nextNewline = value.indexOf('\n', endProbe)
  const to = nextNewline === -1 ? value.length : nextNewline

  const lines = value.slice(from, to).split('\n')
  const nextLines = transform(lines)
  const inserted = nextLines.join('\n')
  // 整段替换 from..to；即使 transform 返回了不同行数这里的选区仍然有效
  const nextValue = value.slice(0, from) + inserted + value.slice(to)

  if (start === end) {
    const lineIndex = value.slice(from, start).split('\n').length - 1
    const oldLen = lines[lineIndex] != null ? lines[lineIndex].length : 0
    const newLen = nextLines[lineIndex] != null ? nextLines[lineIndex].length : oldLen
    const delta = newLen - oldLen
    const caret = Math.max(from, Math.min(start + delta, from + inserted.length))
    emitChange(nextValue, caret, caret)
  } else {
    emitChange(nextValue, from, from + inserted.length)
  }
}

function toggleHeading() {
  transformSelectedLines((lines) =>
    lines.map((line) => {
      const match = line.match(/^(\s*)(#{1,6})\s+(.*)$/)
      if (match) {
        // 已经是二级标题再点一次就取消，其他级别统一提升/改为二级标题
        if (match[2] === '##') return match[1] + match[3]
        return match[1] + '## ' + match[3]
      }
      return '## ' + line
    })
  )
}

function toggleQuote() {
  transformSelectedLines((lines) => {
    const nonEmpty = lines.filter((line) => line.trim() !== '')
    const allQuoted = nonEmpty.length > 0 && nonEmpty.every((line) => /^\s*>\s?/.test(line))
    return lines.map((line) => {
      if (allQuoted) return line.replace(/^(\s*)>\s?/, '$1')
      return /^\s*>\s?/.test(line) ? line : '> ' + line
    })
  })
}

const LIST_PREFIX_RE = /^(\s*)(?:[-*+]|\d+\.)\s+/

function toggleUnorderedList() {
  transformSelectedLines((lines) => {
    const nonEmpty = lines.filter((line) => line.trim() !== '')
    if (nonEmpty.length === 0) return lines.map(() => '- ')
    const allBulleted = nonEmpty.every((line) => /^\s*[-*+]\s+/.test(line))
    if (allBulleted) return lines.map((line) => line.replace(/^(\s*)[-*+]\s+/, '$1'))
    return lines.map((line) => {
      if (line.trim() === '') return line
      const stripped = line.replace(LIST_PREFIX_RE, '$1')
      return stripped.replace(/^(\s*)/, '$1- ')
    })
  })
}

function toggleOrderedList() {
  transformSelectedLines((lines) => {
    const nonEmpty = lines.filter((line) => line.trim() !== '')
    if (nonEmpty.length === 0) return lines.map(() => '1. ')
    const allNumbered = nonEmpty.every((line) => /^\s*\d+\.\s+/.test(line))
    if (allNumbered) return lines.map((line) => line.replace(/^(\s*)\d+\.\s+/, '$1'))
    let index = 0
    return lines.map((line) => {
      if (line.trim() === '') return line
      index += 1
      const stripped = line.replace(LIST_PREFIX_RE, '$1')
      return stripped.replace(/^(\s*)/, `$1${index}. `)
    })
  })
}

/* ---------------- 块级插入（代码块 / 表格 / 图片） ---------------- */

function insertCodeBlock() {
  if (props.disabled) return
  const value = currentValue()
  const { start, end } = getSelection()
  const selected = value.slice(start, end)
  const body = selected || '在这里输入代码'
  const block = '```\n' + body + '\n```'
  // 选区被整块替换为围栏代码块，并选中代码正文方便直接输入
  const before = value.slice(0, start)
  const after = value.slice(end)
  let prefix = ''
  if (before.length > 0 && !before.endsWith('\n\n')) prefix = before.endsWith('\n') ? '\n' : '\n\n'
  let suffix = ''
  if (after.length === 0) suffix = '\n'
  else if (!after.startsWith('\n\n')) suffix = after.startsWith('\n') ? '\n' : '\n\n'
  const nextValue = before + prefix + block + suffix + after
  const bodyStart = start + prefix.length + '```\n'.length
  emitChange(nextValue, bodyStart, bodyStart + body.length)
}

const TABLE_TEMPLATE = [
  '| 列 1 | 列 2 | 列 3 |',
  '| --- | --- | --- |',
  '| 内容 | 内容 | 内容 |',
].join('\n')

function insertTable() {
  if (props.disabled) return
  const value = currentValue()
  const { start, end } = getSelection()
  const before = value.slice(0, start)
  const after = value.slice(end)
  let prefix = ''
  if (before.length > 0 && !before.endsWith('\n\n')) prefix = before.endsWith('\n') ? '\n' : '\n\n'
  let suffix = ''
  if (after.length === 0) suffix = '\n'
  else if (!after.startsWith('\n\n')) suffix = after.startsWith('\n') ? '\n' : '\n\n'
  const nextValue = before + prefix + TABLE_TEMPLATE + suffix + after
  // 选中第一行表头里的“列 1”，方便直接改名
  const firstStart = start + prefix.length + TABLE_TEMPLATE.indexOf('列 1')
  emitChange(nextValue, firstStart, firstStart + '列 1'.length)
}

/** 只取文件名主干作为默认 alt，并清掉会破坏 Markdown 图片语法的字符 */
function buildAlt(fileName) {
  const base = String(fileName || '')
    .replace(/\.[^.]+$/, '')
    .replace(/[[\]\\()<>]/g, '')
    .replace(/\s+/g, ' ')
    .trim()
  return (base || '图片').slice(0, 40)
}

function insertImageMarkdown(url, fileName) {
  const markdown = `![${buildAlt(fileName)}](${url})`
  const value = currentValue()
  const { start, end } = getSelection()
  const before = value.slice(0, start)
  const after = value.slice(end)
  // 图片单独占一段：必要时在前后补换行，避免与相邻文字拼坏 Markdown 或外链文本
  const prefix = before.length > 0 && !before.endsWith('\n') ? '\n' : ''
  const suffix = after.length > 0 && !after.startsWith('\n') ? '\n' : ''
  const nextValue = before + prefix + markdown + suffix + after
  const caret = start + prefix.length + markdown.length
  emitChange(nextValue, caret, caret)
}

/* ---------------- 图片上传 ---------------- */

function triggerImagePick() {
  if (props.disabled || uploading.value) return
  const input = fileInputRef.value
  if (!input) return
  input.click()
}

async function onImageChange(event) {
  const input = event.target
  const file = input && input.files && input.files[0] ? input.files[0] : null
  // 立刻清空，保证再次选择同一个文件也能触发 change
  if (input) input.value = ''
  if (!file) return

  if (uploading.value) {
    showToast('图片正在上传，请稍候', 'info')
    return
  }
  const looksLikeImage =
    /^image\//i.test(file.type || '') || /\.(png|jpe?g|gif|webp)$/i.test(file.name || '')
  if (!looksLikeImage) {
    showToast('请选择图片文件（支持 JPG、PNG、GIF、WebP）', 'error')
    return
  }
  if (file.size === 0) {
    showToast('选择的图片文件为空，请重新选择', 'error')
    return
  }
  if (file.size > MAX_IMAGE_BYTES) {
    showToast('图片不能超过 5MB，请压缩后再上传', 'error')
    return
  }

  uploading.value = true
  try {
    const data = await uploadApi.upload(file, 'image')
    if (!data || !data.url) throw new Error('上传返回数据异常，请重试')
    insertImageMarkdown(data.url, file.name)
    showToast('图片上传成功，已插入正文', 'success')
  } catch (error) {
    showToast((error && error.message) || '图片上传失败，请稍后重试', 'error')
  } finally {
    uploading.value = false
  }
}

/* ---------------- 视图切换 / 输入 / 快捷键 ---------------- */

function switchMode(next) {
  if (next !== 'edit' && next !== 'preview') return
  if (mode.value === next) return
  mode.value = next
  if (next === 'edit') {
    nextTick(() => {
      const el = textareaRef.value
      // textarea 用 v-show 保留在 DOM 中，切回编辑时原选区仍在，只需恢复焦点
      if (el && !props.disabled) el.focus({ preventScroll: true })
    })
  }
}

function onInput(event) {
  // 保持受控：只上抛原始纯文本，不在这里做任何格式化
  emit('update:modelValue', event.target.value)
}

function onKeydown(event) {
  if (props.disabled || props.plain || event.isComposing) return
  const modifier = event.ctrlKey || event.metaKey
  if (!modifier || event.altKey) return
  const key = String(event.key || '').toLowerCase()
  if (key === 'b') {
    event.preventDefault()
    applyBold()
  } else if (key === 'i') {
    event.preventDefault()
    applyItalic()
  } else if (key === 'k') {
    event.preventDefault()
    insertLink()
  }
}

const toolHandlers = {
  heading: toggleHeading,
  bold: applyBold,
  italic: applyItalic,
  quote: toggleQuote,
  inlineCode: applyInlineCode,
  codeBlock: insertCodeBlock,
  ul: toggleUnorderedList,
  ol: toggleOrderedList,
  link: insertLink,
  table: insertTable,
  image: triggerImagePick,
}

function runTool(key) {
  if (props.disabled) return
  if (key === 'image' && uploading.value) return
  const handler = toolHandlers[key]
  if (handler) handler()
}

defineExpose({ switchMode, triggerImagePick, isUploading: uploading })
</script>

<template>
  <div class="md-editor" :class="{ 'is-disabled': disabled, 'is-plain': plain }">
    <!-- 顶栏：编辑 / 预览切换 -->
    <div class="md-topbar">
      <div class="md-tabs" role="tablist" aria-label="正文视图">
        <button
          type="button"
          role="tab"
          class="md-tab"
          :class="{ active: mode === 'edit' }"
          :aria-selected="mode === 'edit'"
          @click="switchMode('edit')"
        >
          <AppIcon name="edit" :size="14" />
          <span>编辑</span>
        </button>
        <button
          type="button"
          role="tab"
          class="md-tab"
          :class="{ active: mode === 'preview' }"
          :aria-selected="mode === 'preview'"
          @click="switchMode('preview')"
        >
          <AppIcon name="eye" :size="14" />
          <span>预览</span>
        </button>
      </div>

      <div class="md-topbar-side">
        <span v-if="uploading" class="md-uploading" role="status">
          <span class="spinner md-spinner" aria-hidden="true"></span>
          图片上传中…
        </span>
        <span v-else class="md-mode-hint">
          {{ plain ? '纯文本模式 · 换行与空格原样保留' : mode === 'preview' ? '预览效果 · 发布前仅自己可见' : 'Markdown 语法 · 支持标题、表格与代码块' }}
        </span>
      </div>
    </div>

    <!-- 编辑态：textarea 用 v-show，切去预览再切回时保留原选区 -->
    <div v-show="mode === 'edit'" class="md-edit-panel">
      <div v-if="!plain" class="md-toolbar" role="toolbar" aria-label="Markdown 格式工具栏">
        <button
          v-for="tool in TOOLS"
          :key="tool.key"
          type="button"
          class="md-tool"
          :class="{ 'tool-image': tool.key === 'image' }"
          :title="tool.title"
          :aria-label="tool.title"
          :disabled="disabled || (tool.key === 'image' && uploading)"
          @mousedown.prevent
          @click="runTool(tool.key)"
        >
          <span
            class="tool-glyph"
            :class="{ 'is-strong': tool.strong, 'is-italic': tool.italic }"
            aria-hidden="true"
          >
            <AppIcon v-if="tool.icon" :name="tool.icon" :size="14" />
            <template v-else>{{ tool.glyph }}</template>
          </span>
          <span class="tool-text">{{ tool.label }}</span>
        </button>
        <span class="tool-spacer" aria-hidden="true"></span>
        <span class="tool-tip" aria-hidden="true">选中文字后点击按钮可包裹格式</span>
      </div>

      <textarea
        ref="textareaRef"
        class="md-textarea"
        :value="modelValue"
        :placeholder="placeholder"
        :disabled="disabled"
        :maxlength="maxlength"
        spellcheck="false"
        autocapitalize="off"
        autocomplete="off"
        aria-label="正文编辑区"
        @input="onInput"
        @keydown="onKeydown"
      ></textarea>
    </div>

    <!-- 预览态：按需挂载，编辑时不为每个按键重复渲染/高亮整篇正文 -->
    <div v-if="mode === 'preview'" class="md-preview-panel" role="tabpanel" aria-label="正文预览">
      <div v-if="plain" class="md-plain-preview">{{ modelValue || '暂无内容' }}</div>
      <MarkdownContent v-else :source="modelValue" />
    </div>

    <!-- 隐藏的图片选择器：只接受图片，真正的类型/大小校验在 onImageChange 中 -->
    <input
      ref="fileInputRef"
      class="md-file-input"
      type="file"
      accept="image/*"
      tabindex="-1"
      aria-hidden="true"
      @change="onImageChange"
    />
  </div>
</template>

<style scoped>
.md-editor {
  min-width: 0;
  max-width: 100%;
  overflow: hidden;
  border: 1.5px solid #e2e8f0;
  border-radius: 14px;
  background: #ffffff;
  transition: border-color 0.2s ease, box-shadow 0.2s ease;
}

.md-editor:focus-within {
  border-color: #a5b4fc;
  box-shadow: 0 0 0 4px rgba(79, 70, 229, 0.1);
}

.md-editor.is-disabled {
  background: #f8fafc;
}

.md-topbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 8px 11px;
  border-bottom: 1px solid #eef2f7;
  background: #ffffff;
}

.md-tabs {
  display: inline-flex;
  flex-shrink: 0;
  gap: 2px;
  padding: 3px;
  border-radius: 10px;
  background: #f1f5f9;
}

.md-tab {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 5px 13px;
  border: none;
  border-radius: 8px;
  background: transparent;
  color: #64748b;
  font-family: inherit;
  font-size: 0.8rem;
  font-weight: 600;
  line-height: 1.4;
  white-space: nowrap;
  cursor: pointer;
  transition: color 0.18s ease, background-color 0.18s ease, box-shadow 0.18s ease;
}

.md-tab:hover:not(.active) {
  color: #4338ca;
}

.md-tab.active {
  background: #ffffff;
  color: #4338ca;
  box-shadow: 0 1px 4px rgba(15, 23, 42, 0.1);
}

.md-tab:focus-visible {
  outline: 2px solid #6366f1;
  outline-offset: 1px;
}

.md-topbar-side {
  display: flex;
  flex: 1 1 160px;
  align-items: center;
  justify-content: flex-end;
  min-width: 0;
}

.md-mode-hint {
  overflow: hidden;
  color: #94a3b8;
  font-size: 0.76rem;
  font-weight: 500;
  line-height: 1.5;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.md-uploading {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: #4338ca;
  font-size: 0.78rem;
  font-weight: 600;
  white-space: nowrap;
}

.md-spinner {
  width: 13px;
  height: 13px;
  border-width: 2px;
}

/* ---------------- 工具栏 ---------------- */
.md-toolbar {
  display: flex;
  flex-wrap: nowrap;
  align-items: center;
  gap: 3px;
  padding: 7px 10px;
  overflow-x: auto;
  border-bottom: 1px solid #edeaf9;
  background: linear-gradient(180deg, #fbfbff 0%, #f8f7ff 100%);
  scrollbar-width: thin;
  -webkit-overflow-scrolling: touch;
}

.md-tool {
  display: inline-flex;
  flex-shrink: 0;
  align-items: center;
  gap: 4px;
  padding: 5px 8px;
  border: 1px solid transparent;
  border-radius: 8px;
  background: transparent;
  color: #475569;
  font-family: inherit;
  font-size: 0.77rem;
  font-weight: 600;
  line-height: 1.4;
  white-space: nowrap;
  cursor: pointer;
  transition: color 0.16s ease, background-color 0.16s ease, border-color 0.16s ease;
}

.md-tool:hover:not(:disabled) {
  border-color: #e0e7ff;
  background: #eef2ff;
  color: #4338ca;
}

.md-tool:active:not(:disabled) {
  background: #e0e7ff;
}

.md-tool:focus-visible {
  outline: 2px solid #6366f1;
  outline-offset: 1px;
}

.md-tool:disabled {
  color: #94a3b8;
  cursor: not-allowed;
  opacity: 0.6;
}

.tool-glyph {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 15px;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, 'Liberation Mono', monospace;
  font-size: 0.82rem;
  font-weight: 800;
  line-height: 1;
}

.tool-glyph.is-strong {
  font-weight: 900;
}

.tool-glyph.is-italic {
  font-family: Georgia, 'Times New Roman', serif;
  font-style: italic;
  font-weight: 700;
}

.md-tool[class~='tool-image']:hover:not(:disabled) {
  border-color: #ddd6fe;
  background: #f5f3ff;
  color: #6d28d9;
}

.tool-spacer {
  flex: 1 1 auto;
  min-width: 10px;
}

.tool-tip {
  flex-shrink: 0;
  padding-right: 4px;
  color: #a5aec0;
  font-size: 0.72rem;
  white-space: nowrap;
}

/* ---------------- 文本域 ---------------- */
.md-edit-panel {
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.md-textarea {
  display: block;
  width: 100%;
  min-height: 480px;
  max-height: 75vh;
  margin: 0;
  padding: 16px 18px 18px;
  border: none;
  border-radius: 0;
  outline: none;
  background: #ffffff;
  color: #1e293b;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, 'Liberation Mono', 'Courier New', monospace;
  font-size: 0.92rem;
  line-height: 1.78;
  letter-spacing: 0;
  tab-size: 2;
  resize: vertical;
  overflow-y: auto;
  overflow-x: hidden;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  box-shadow: none;
}

.md-textarea::placeholder {
  color: #a8b1c2;
}

.md-textarea:focus {
  outline: none;
  box-shadow: none;
}

.md-textarea:disabled {
  color: #64748b;
  cursor: not-allowed;
}

/* ---------------- 预览 ---------------- */
.md-preview-panel {
  min-height: 480px;
  padding: 20px 24px 26px;
  background: #ffffff;
}

.md-plain-preview {
  min-height: 440px;
  color: #1f2937;
  font-size: 0.96rem;
  line-height: 1.86;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  word-break: break-word;
}

.md-file-input {
  position: absolute;
  width: 1px;
  height: 1px;
  padding: 0;
  margin: -1px;
  overflow: hidden;
  clip: rect(0, 0, 0, 0);
  white-space: nowrap;
  border: 0;
  opacity: 0;
  pointer-events: none;
}

/* ---------------- 响应式 ---------------- */
@media (max-width: 640px) {
  .md-topbar {
    padding: 7px 9px;
  }

  .md-mode-hint {
    display: none;
  }

  .md-toolbar {
    padding: 6px 8px;
    gap: 2px;
  }

  .md-tool {
    padding: 5px 7px;
    font-size: 0.75rem;
  }

  .tool-tip {
    display: none;
  }

  .tool-spacer {
    display: none;
  }

  .md-textarea {
    min-height: 340px;
    max-height: 70vh;
    padding: 13px 14px 15px;
    font-size: 0.88rem;
    line-height: 1.72;
  }

  .md-preview-panel {
    min-height: 340px;
    padding: 15px 14px 18px;
  }

  .md-plain-preview {
    min-height: 300px;
    font-size: 0.92rem;
  }
}
</style>
