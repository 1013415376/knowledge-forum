<script setup>
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { marked } from 'marked'
import DOMPurify from 'dompurify'
import hljs from 'highlight.js/lib/common'
import 'highlight.js/styles/github-dark-dimmed.css'
import { showToast } from '../store/toast'

/**
 * MarkdownContent · 只读的 Markdown 渲染组件
 *
 * 安全边界：source 永远视为不可信内容（包括其中的原始 HTML）。
 * 渲染链路固定为 marked → DOMPurify 白名单 → v-html；
 * 任何绕过净化的渲染方式（v-html 原始 Markdown、innerHTML 未净化 HTML）都不允许出现。
 */
const props = defineProps({
  source: { type: String, default: '' },
})

const rootEl = ref(null)

const hasSource = computed(
  () => typeof props.source === 'string' && props.source.trim().length > 0
)

/* ---------------- 白名单与安全 URL ---------------- */

// 只开放排版需要的标签；script/iframe/style/svg/form 等危险容器一律不进入白名单。
const ALLOWED_TAGS = [
  'h1', 'h2', 'h3', 'h4', 'h5', 'h6',
  'p', 'br', 'hr', 'blockquote',
  'ul', 'ol', 'li',
  'strong', 'em', 'del', 's', 'code', 'pre',
  'a', 'img',
  'table', 'thead', 'tbody', 'tfoot', 'tr', 'th', 'td',
  'input', // 仅任务列表复选框，afterSanitizeAttributes 会移除其他 input
  'div', 'span', 'sub', 'sup', 'kbd', 'mark',
]

// 这里只列“可能出现在净化结果里”的属性；class / target / rel / loading 等由钩子按标签补回或收紧。
const ALLOWED_ATTR = [
  'href', 'title', 'alt', 'src', 'class',
  'colspan', 'rowspan', 'start', 'align',
  'type', 'checked', 'disabled',
]

const SANITIZE_CONFIG = {
  ALLOWED_TAGS,
  ALLOWED_ATTR,
  // data-* / aria-* 可能被用来伪造内部样式钩子，这里全部关闭
  ALLOW_DATA_ATTR: false,
  ALLOW_ARIA_ATTR: false,
}

function escapeHtml(value) {
  return String(value).replace(/[&<>"']/g, (ch) => {
    switch (ch) {
      case '&': return '&amp;'
      case '<': return '&lt;'
      case '>': return '&gt;'
      case '"': return '&quot;'
      default: return '&#39;'
    }
  })
}

/**
 * 用浏览器的 URL 解析器判定链接/图片地址，只允许 http(s) 以及站内相对地址。
 * 直接解析一次而不是用正则猜协议，可以兼容大小写、前导空白以及被制表符/换行拆开的
 * “java\tscript:” 等混淆写法：解析后协议不是 http(s) 就一律拒绝。
 */
function isSafeUrl(value, { allowContact = false } = {}) {
  const raw = String(value == null ? '' : value).trim()
  if (!raw) return false
  try {
    const base =
      typeof window !== 'undefined' && window.location
        ? window.location.href
        : 'https://localhost/'
    const url = new URL(raw, base)
    if (url.protocol === 'http:' || url.protocol === 'https:') return true
    if (allowContact && (url.protocol === 'mailto:' || url.protocol === 'tel:')) return true
    return false
  } catch (e) {
    return false
  }
}

function isExternalHref(href) {
  return /^(?:https?:)?\/\//i.test(String(href == null ? '' : href).trim())
}

/* ---------------- 隔离的 DOMPurify 实例与钩子 ---------------- */

let purifier = null
let hooksInstalled = false

function installHooks(instance) {
  instance.addHook('afterSanitizeAttributes', (node) => {
    if (!node || node.nodeType !== 1) return
    const tag = String(node.tagName || '').toUpperCase()

    if (tag === 'A') {
      // DOMPurify 已移除 javascript: 等非法协议；这里再按解析后的协议兜底并把外链安全化。
      node.removeAttribute('target')
      node.removeAttribute('rel')
      node.removeAttribute('class')
      const href = node.getAttribute('href')
      if (href == null) {
        node.removeAttribute('title')
        return
      }
      if (!isSafeUrl(href, { allowContact: true })) {
        node.removeAttribute('href')
        node.removeAttribute('title')
        return
      }
      if (isExternalHref(href)) {
        node.setAttribute('target', '_blank')
        // noopener 防止 window.opener 反向操控；noreferrer 避免泄露来源页
        node.setAttribute('rel', 'noopener noreferrer nofollow')
      }
      return
    }

    if (tag === 'IMG') {
      const src = node.getAttribute('src')
      // 图片只允许 http(s) 或站内相对地址，禁止 data:/blob:/javascript: 等
      if (src == null || !isSafeUrl(src)) {
        node.remove()
        return
      }
      node.setAttribute('loading', 'lazy')
      node.setAttribute('decoding', 'async')
      node.setAttribute('referrerpolicy', 'no-referrer')
      node.setAttribute('class', 'md-image')
      return
    }

    if (tag === 'INPUT') {
      // 只保留 GFM 任务列表生成的只读复选框
      if (String(node.getAttribute('type') || '').toLowerCase() !== 'checkbox') {
        node.remove()
        return
      }
      node.setAttribute('type', 'checkbox')
      node.setAttribute('disabled', '')
      node.setAttribute('class', 'md-checkbox')
      return
    }

    if (tag === 'CODE') {
      // 只允许 marked 生成的 language-xxx，避免用户用 class 伪造组件内部节点
      const cls = node.getAttribute('class') || ''
      const match = cls.match(/(?:^|\s)language-([A-Za-z0-9_+#.-]+)/)
      if (match) node.setAttribute('class', `language-${match[1]}`)
      else node.removeAttribute('class')
      node.removeAttribute('align')
      return
    }

    // 其余标签清掉只属于特定标签的属性，防止伪造外链/控件/图片样式
    node.removeAttribute('class')
    node.removeAttribute('type')
    node.removeAttribute('checked')
    node.removeAttribute('disabled')
    node.removeAttribute('href')
    node.removeAttribute('src')
    node.removeAttribute('target')
    node.removeAttribute('rel')
    node.removeAttribute('loading')
    node.removeAttribute('decoding')
    node.removeAttribute('referrerpolicy')
  })
}

function getPurifier() {
  if (!purifier) {
    // 使用独立实例，避免污染应用里其他可能使用 DOMPurify 的调用方
    try {
      purifier = DOMPurify(window)
    } catch (e) {
      purifier = DOMPurify
    }
  }
  if (!hooksInstalled) {
    installHooks(purifier)
    hooksInstalled = true
  }
  return purifier
}

/* ---------------- marked 渲染 + 净化 ---------------- */

const rendered = computed(() => {
  const text = typeof props.source === 'string' ? props.source : ''
  if (!text.trim()) return ''

  let html = ''
  try {
    html = marked.parse(text, {
      async: false,
      gfm: true,
      // 允许单换行直接换行，贴近技术笔记用户对纯文本排版的直觉
      breaks: true,
    })
  } catch (e) {
    // 解析失败时降级为纯文本（已转义），不把异常内容直接交给 v-html
    return `<p>${escapeHtml(text)}</p>`
  }
  if (typeof html !== 'string') html = String(html || '')

  try {
    return getPurifier().sanitize(html, SANITIZE_CONFIG)
  } catch (e) {
    // 净化器异常时宁可显示转义后的纯文本，也绝不输出未净化 HTML
    return `<p>${escapeHtml(text)}</p>`
  }
})

/* ---------------- 渲染后增强：高亮、复制、表格滚动容器 ---------------- */

const LANGUAGE_LABELS = {
  js: 'JavaScript',
  javascript: 'JavaScript',
  jsx: 'JSX',
  mjs: 'JavaScript',
  cjs: 'JavaScript',
  ts: 'TypeScript',
  typescript: 'TypeScript',
  tsx: 'TSX',
  vue: 'Vue',
  html: 'HTML',
  xml: 'XML',
  svg: 'SVG',
  css: 'CSS',
  scss: 'SCSS',
  sass: 'Sass',
  less: 'Less',
  json: 'JSON',
  json5: 'JSON5',
  java: 'Java',
  kotlin: 'Kotlin',
  kt: 'Kotlin',
  py: 'Python',
  python: 'Python',
  go: 'Go',
  golang: 'Go',
  rust: 'Rust',
  rs: 'Rust',
  c: 'C',
  h: 'C',
  cpp: 'C++',
  'c++': 'C++',
  cc: 'C++',
  cs: 'C#',
  csharp: 'C#',
  php: 'PHP',
  ruby: 'Ruby',
  rb: 'Ruby',
  sql: 'SQL',
  mysql: 'MySQL',
  sh: 'Shell',
  bash: 'Bash',
  shell: 'Shell',
  zsh: 'Zsh',
  ps1: 'PowerShell',
  powershell: 'PowerShell',
  yaml: 'YAML',
  yml: 'YAML',
  toml: 'TOML',
  md: 'Markdown',
  markdown: 'Markdown',
  dockerfile: 'Dockerfile',
  docker: 'Dockerfile',
  ini: 'INI',
  http: 'HTTP',
  graphql: 'GraphQL',
  dart: 'Dart',
  swift: 'Swift',
  scala: 'Scala',
  lua: 'Lua',
  r: 'R',
  perl: 'Perl',
  diff: 'Diff',
  makefile: 'Makefile',
  proto: 'Protobuf',
  protobuf: 'Protobuf',
  nginx: 'Nginx',
  plaintext: '纯文本',
  text: '纯文本',
  txt: '纯文本',
}

// 少数常见写法不在 highlight.js common 的语言名里，映射到语义最接近的语法
const LANGUAGE_ALIASES = {
  vue: 'xml',
  html: 'xml',
  htm: 'xml',
  svg: 'xml',
  jsx: 'javascript',
  tsx: 'typescript',
  kt: 'kotlin',
  rs: 'rust',
  py: 'python',
  sh: 'bash',
  shell: 'bash',
  zsh: 'bash',
  ps1: 'powershell',
  yml: 'yaml',
  md: 'markdown',
  'c++': 'cpp',
  cs: 'csharp',
  golang: 'go',
  plaintext: 'plaintext',
  text: 'plaintext',
  txt: 'plaintext',
  docker: 'dockerfile',
  proto: 'protobuf',
}

// 无语言标记的代码块只在这些常用语言里自动识别，减少误判和耗时
const AUTO_DETECT_LANGUAGES = [
  'javascript', 'typescript', 'xml', 'css', 'scss', 'json', 'bash', 'shell',
  'java', 'python', 'go', 'rust', 'c', 'cpp', 'csharp', 'sql', 'yaml',
  'markdown', 'php', 'kotlin', 'swift', 'diff',
]

function labelForLanguage(lang) {
  if (!lang) return '纯文本'
  return LANGUAGE_LABELS[String(lang).toLowerCase()] || lang
}

function resolveLanguage(lang) {
  if (!lang) return ''
  const lower = String(lang).toLowerCase()
  const candidates = [LANGUAGE_ALIASES[lower], lower, lang].filter(Boolean)
  for (const candidate of candidates) {
    if (hljs.getLanguage(candidate)) return candidate
  }
  return ''
}

const copyTimers = new WeakMap()

function legacyCopy(text) {
  // 非安全上下文（http 内网地址）没有 navigator.clipboard，退回到隐藏 textarea + execCommand
  try {
    const area = document.createElement('textarea')
    area.value = text
    area.setAttribute('readonly', '')
    area.style.position = 'fixed'
    area.style.top = '-9999px'
    area.style.left = '-9999px'
    area.style.opacity = '0'
    document.body.appendChild(area)
    area.select()
    area.setSelectionRange(0, text.length)
    const ok = document.execCommand('copy')
    document.body.removeChild(area)
    return ok
  } catch (e) {
    return false
  }
}

async function copyCode(codeEl, button) {
  const text = codeEl ? codeEl.textContent || '' : ''
  let ok = false
  try {
    if (navigator.clipboard && typeof navigator.clipboard.writeText === 'function') {
      await navigator.clipboard.writeText(text)
      ok = true
    }
  } catch (e) {
    ok = false
  }
  if (!ok) ok = legacyCopy(text)

  if (!ok) {
    showToast('复制失败，请长按或手动选择代码复制', 'error')
    return
  }

  const oldTimer = copyTimers.get(button)
  if (oldTimer) clearTimeout(oldTimer)
  button.textContent = '已复制'
  button.classList.add('is-copied')
  button.setAttribute('aria-label', '代码已复制')
  const timer = setTimeout(() => {
    copyTimers.delete(button)
    // 重新渲染后旧按钮已脱离文档，不需要再改它的文字
    if (!button.isConnected) return
    button.textContent = '复制代码'
    button.classList.remove('is-copied')
    const label = button.getAttribute('data-code-label') || '代码'
    button.setAttribute('aria-label', `复制${label}代码`)
  }, 1800)
  copyTimers.set(button, timer)
}

function enhanceTaskLists(root) {
  root.querySelectorAll('li').forEach((li) => {
    const checkbox = li.querySelector('input.md-checkbox')
    if (!checkbox) return
    // 只标记“直属”当前 li 的复选框所属任务项（嵌套子列表的复选框由子 li 自己标记）
    if (checkbox.closest('li') !== li) return
    li.classList.add('md-task-item')
    if (li.parentElement) li.parentElement.classList.add('md-task-list')
  })
}

function enhanceCodeBlocks(root) {
  // 每个无语言代码块的自动识别预算，避免超长代码拖慢预览
  let autoBudget = 24000

  root.querySelectorAll('pre > code').forEach((code) => {
    const pre = code.parentElement
    if (!pre || !pre.parentElement) return
    if (pre.parentElement.classList.contains('code-block')) return

    const classMatch = String(code.getAttribute('class') || '').match(/(?:^|\s)language-([^\s]+)/)
    const rawLang = classMatch ? classMatch[1] : ''
    const rawText = code.textContent || ''
    const resolved = resolveLanguage(rawLang)
    let label = rawLang ? labelForLanguage(rawLang) : '纯文本'
    let highlighted = false

    try {
      if (resolved) {
        // 明确指定语言（含别名映射）：合法语言交给 highlight.js
        const result = hljs.highlight(rawText, { language: resolved, ignoreIllegals: true })
        code.innerHTML = result.value
        highlighted = true
      } else if (
        !rawLang &&
        rawText.trim().length > 0 &&
        rawText.length <= 6000 &&
        autoBudget > 0
      ) {
        // 无语言标记：只在常用语言里自动猜测，相关度过低时保持普通文本
        autoBudget -= rawText.length
        const result = hljs.highlightAuto(rawText, AUTO_DETECT_LANGUAGES)
        if (result && result.language && result.relevance >= 3) {
          code.innerHTML = result.value
          highlighted = true
          label = `自动识别 · ${labelForLanguage(result.language)}`
        }
      }
    } catch (e) {
      // 高亮失败（极少数畸形语言/输入）必须静默降级为普通文本，不影响正文渲染
      highlighted = false
      code.textContent = rawText
    }

    if (highlighted) code.classList.add('hljs')
    else code.classList.remove('hljs')

    const wrapper = document.createElement('div')
    wrapper.className = 'code-block'

    const head = document.createElement('div')
    head.className = 'code-block-head'

    const langEl = document.createElement('span')
    langEl.className = 'code-lang'
    langEl.textContent = label

    const button = document.createElement('button')
    button.type = 'button'
    button.className = 'code-copy-btn'
    button.textContent = '复制代码'
    button.setAttribute('data-code-label', label)
    button.setAttribute('aria-label', `复制${label}代码`)
    button.addEventListener('click', () => copyCode(code, button))

    head.appendChild(langEl)
    head.appendChild(button)
    pre.replaceWith(wrapper)
    wrapper.appendChild(head)
    wrapper.appendChild(pre)
  })
}

function enhanceTables(root) {
  root.querySelectorAll('table').forEach((table) => {
    if (table.parentElement && table.parentElement.classList.contains('table-scroll')) return
    // 用可横向滚动的容器包住表格，宽表不会把文章布局撑出屏幕
    const wrap = document.createElement('div')
    wrap.className = 'table-scroll'
    wrap.setAttribute('tabindex', '0')
    wrap.setAttribute('role', 'region')
    wrap.setAttribute('aria-label', '表格，可横向滚动查看')
    table.parentNode.insertBefore(wrap, table)
    wrap.appendChild(table)
  })
}

function enhanceImages(root) {
  root.querySelectorAll('img').forEach((img) => {
    const hideBroken = () => img.classList.add('is-broken')
    img.addEventListener('error', hideBroken, { once: true })
    // 浏览器可能命中已失败的缓存，此时 error 事件不会再触发
    if (img.complete && img.naturalWidth === 0) hideBroken()
  })
}

function enhance() {
  const root = rootEl.value
  if (!root) return
  enhanceTaskLists(root)
  enhanceCodeBlocks(root)
  enhanceTables(root)
  enhanceImages(root)
}

onMounted(() => {
  enhance()
})

// flush: 'post' 保证 v-html 已经把新 HTML 写入 DOM 后再做高亮/包裹等增强
watch(
  rendered,
  () => {
    enhance()
  },
  { flush: 'post' }
)

// 供外部（如需要测量）访问；不是必需 API
defineExpose({ rootEl })
</script>

<template>
  <div class="markdown-content">
    <!-- rendered 已经过 DOMPurify 白名单净化；禁止在这里再拼接任何未净化 HTML -->
    <div v-if="hasSource" ref="rootEl" class="markdown-body" v-html="rendered"></div>
    <p v-else class="md-empty">暂无内容</p>
  </div>
</template>

<style scoped>
.markdown-content {
  min-width: 0;
  max-width: 100%;
}

.markdown-body {
  min-width: 0;
  max-width: 100%;
  color: #1f2937;
  font-size: 0.97rem;
  line-height: 1.82;
  overflow-wrap: break-word;
  word-break: break-word;
  font-variant-numeric: tabular-nums;
}

.markdown-body :deep(> :first-child) {
  margin-top: 0;
}

.markdown-body :deep(> :last-child) {
  margin-bottom: 0;
}

/* ---------------- 标题 ---------------- */
.markdown-body :deep(h1),
.markdown-body :deep(h2),
.markdown-body :deep(h3),
.markdown-body :deep(h4),
.markdown-body :deep(h5),
.markdown-body :deep(h6) {
  margin: 1.55em 0 0.68em;
  color: #0f172a;
  font-weight: 800;
  line-height: 1.38;
  letter-spacing: 0.005em;
  scroll-margin-top: 84px;
}

.markdown-body :deep(h1) {
  padding-bottom: 0.38em;
  border-bottom: 1px solid #e5e7eb;
  font-size: 1.68em;
}

.markdown-body :deep(h2) {
  padding-left: 0.6em;
  border-left: 4px solid #7c3aed;
  font-size: 1.38em;
  line-height: 1.3;
}

.markdown-body :deep(h3) {
  font-size: 1.17em;
}

.markdown-body :deep(h4) {
  font-size: 1.04em;
  color: #1e293b;
}

.markdown-body :deep(h5),
.markdown-body :deep(h6) {
  font-size: 0.94em;
  color: #334155;
}

/* ---------------- 段落与行内元素 ---------------- */
.markdown-body :deep(p) {
  margin: 0.85em 0;
}

.markdown-body :deep(a) {
  color: #4f46e5;
  font-weight: 500;
  text-decoration: underline;
  text-decoration-color: rgba(79, 70, 229, 0.38);
  text-decoration-thickness: 1px;
  text-underline-offset: 3px;
  overflow-wrap: anywhere;
  transition: color 0.18s ease, text-decoration-color 0.18s ease;
}

.markdown-body :deep(a:hover) {
  color: #3730a3;
  text-decoration-color: currentColor;
}

.markdown-body :deep(strong) {
  color: #0f172a;
  font-weight: 700;
}

.markdown-body :deep(em) {
  font-style: italic;
}

.markdown-body :deep(del),
.markdown-body :deep(s) {
  color: #64748b;
  text-decoration: line-through;
}

.markdown-body :deep(sub),
.markdown-body :deep(sup) {
  font-size: 0.76em;
  line-height: 0;
}

.markdown-body :deep(mark) {
  padding: 0.05em 0.24em;
  border-radius: 4px;
  background: #fef3c7;
  color: #78350f;
}

.markdown-body :deep(kbd) {
  display: inline-block;
  padding: 0.08em 0.48em;
  border: 1px solid #cbd5e1;
  border-bottom-width: 2px;
  border-radius: 6px;
  background: #f8fafc;
  color: #334155;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 0.82em;
  line-height: 1.5;
}

/* 行内代码（排除代码块内部的 code） */
.markdown-body :deep(:not(pre) > code) {
  padding: 0.14em 0.42em;
  border: 1px solid #e2e8f0;
  border-radius: 6px;
  background: #f4f4fb;
  color: #6d28d9;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, 'Liberation Mono', monospace;
  font-size: 0.88em;
  overflow-wrap: anywhere;
}

/* ---------------- 引用 ---------------- */
.markdown-body :deep(blockquote) {
  margin: 1.1em 0;
  padding: 0.6em 1.05em;
  border-left: 4px solid #8b5cf6;
  border-radius: 0 12px 12px 0;
  background: linear-gradient(90deg, #f5f3ff 0%, #faf9ff 100%);
  color: #475569;
}

.markdown-body :deep(blockquote > :first-child) {
  margin-top: 0;
}

.markdown-body :deep(blockquote > :last-child) {
  margin-bottom: 0;
}

.markdown-body :deep(blockquote blockquote) {
  margin: 0.6em 0;
  border-left-color: #c4b5fd;
  background: #ede9fe66;
}

/* ---------------- 列表 / 任务列表 ---------------- */
.markdown-body :deep(ul),
.markdown-body :deep(ol) {
  margin: 0.82em 0;
  padding-left: 1.6em;
}

.markdown-body :deep(ul) {
  list-style: disc;
}

.markdown-body :deep(ol) {
  list-style: decimal;
}

.markdown-body :deep(ul ul) {
  list-style: circle;
}

.markdown-body :deep(ul ul ul) {
  list-style: square;
}

.markdown-body :deep(li) {
  margin: 0.32em 0;
  padding-left: 0.12em;
}

.markdown-body :deep(li::marker) {
  color: #6366f1;
  font-weight: 600;
}

.markdown-body :deep(li > p) {
  margin: 0.42em 0;
}

.markdown-body :deep(li > ul),
.markdown-body :deep(li > ol) {
  margin: 0.3em 0;
}

.markdown-body :deep(.md-task-list) {
  padding-left: 0.3em;
  list-style: none;
}

.markdown-body :deep(.md-task-item) {
  padding-left: 0;
  list-style: none;
}

.markdown-body :deep(input.md-checkbox) {
  width: 15px;
  height: 15px;
  margin: 0 0.5em 0 0;
  vertical-align: -2px;
  accent-color: #6d28d9;
  pointer-events: none;
}

/* ---------------- 代码块（渲染后由 enhanceCodeBlocks 包裹） ---------------- */
.markdown-body :deep(.code-block) {
  max-width: 100%;
  margin: 1.15em 0;
  overflow: hidden;
  border: 1px solid #2d333b;
  border-radius: 14px;
  background: #22272e;
  box-shadow: 0 10px 24px rgba(15, 23, 42, 0.14);
}

.markdown-body :deep(.code-block-head) {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 7px 11px 7px 16px;
  border-bottom: 1px solid #2d333b;
  background: #1c2128;
}

.markdown-body :deep(.code-lang) {
  min-width: 0;
  overflow: hidden;
  color: #9aa7b8;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 0.72rem;
  font-weight: 700;
  letter-spacing: 0.04em;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.markdown-body :deep(.code-copy-btn) {
  flex-shrink: 0;
  padding: 3px 10px;
  border: 1px solid rgba(173, 186, 199, 0.24);
  border-radius: 7px;
  background: transparent;
  color: #adbac7;
  font-family: inherit;
  font-size: 0.72rem;
  font-weight: 600;
  line-height: 1.55;
  white-space: nowrap;
  cursor: pointer;
  transition: color 0.18s ease, background-color 0.18s ease, border-color 0.18s ease;
}

.markdown-body :deep(.code-copy-btn:hover) {
  border-color: rgba(173, 186, 199, 0.42);
  background: rgba(173, 186, 199, 0.12);
  color: #ffffff;
}

.markdown-body :deep(.code-copy-btn.is-copied) {
  border-color: rgba(126, 231, 135, 0.45);
  background: rgba(126, 231, 135, 0.1);
  color: #7ee787;
}

.markdown-body :deep(.code-block pre) {
  margin: 0;
  padding: 14px 16px 16px;
  overflow-x: auto;
  background: #22272e;
  color: #adbac7;
  font-size: 0.85rem;
  line-height: 1.68;
  tab-size: 2;
  -webkit-overflow-scrolling: touch;
}

.markdown-body :deep(.code-block pre code) {
  display: block;
  padding: 0;
  border: 0;
  border-radius: 0;
  background: transparent !important;
  color: inherit;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, 'Liberation Mono', monospace;
  font-size: inherit;
  white-space: pre;
  word-break: normal;
  overflow-wrap: normal;
}

/* ---------------- 表格（宽表由 .table-scroll 横向滚动） ---------------- */
.markdown-body :deep(.table-scroll) {
  max-width: 100%;
  margin: 1.1em 0;
  overflow-x: auto;
  border: 1px solid #e2e8f0;
  border-radius: 12px;
  background: #ffffff;
  -webkit-overflow-scrolling: touch;
}

.markdown-body :deep(.table-scroll table) {
  width: 100%;
  margin: 0;
  border-collapse: collapse;
  border-spacing: 0;
  font-size: 0.9em;
}

.markdown-body :deep(th),
.markdown-body :deep(td) {
  padding: 9px 14px;
  border-right: 1px solid #eef2f7;
  border-bottom: 1px solid #e8edf5;
  text-align: left;
  vertical-align: top;
}

.markdown-body :deep(th) {
  background: #f8fafc;
  color: #0f172a;
  font-weight: 700;
  white-space: nowrap;
}

.markdown-body :deep(th[align='center']),
.markdown-body :deep(td[align='center']) {
  text-align: center;
}

.markdown-body :deep(th[align='right']),
.markdown-body :deep(td[align='right']) {
  text-align: right;
}

.markdown-body :deep(tr:last-child td) {
  border-bottom: none;
}

.markdown-body :deep(th:last-child),
.markdown-body :deep(td:last-child) {
  border-right: none;
}

.markdown-body :deep(tbody tr:nth-child(even) td) {
  background: #fafbff;
}

/* ---------------- 图片 / 分隔线 ---------------- */
.markdown-body :deep(img.md-image) {
  display: block;
  max-width: 100%;
  height: auto;
  margin: 1em auto;
  border-radius: 12px;
  background: #f1f5f9;
  box-shadow: 0 6px 20px rgba(15, 23, 42, 0.1);
}

.markdown-body :deep(img.md-image.is-broken) {
  display: none;
}

.markdown-body :deep(hr) {
  height: 1px;
  margin: 1.9em 0;
  border: none;
  background: linear-gradient(90deg, transparent, #cbd5e1 16%, #cbd5e1 84%, transparent);
}

.markdown-body :deep(br) {
  line-height: inherit;
}

/* ---------------- 空态 ---------------- */
.md-empty {
  margin: 0;
  padding: 30px 12px;
  color: var(--color-text-muted, #94a3b8);
  font-size: 0.88rem;
  line-height: 1.7;
  text-align: center;
}

/* ---------------- 响应式 ---------------- */
@media (max-width: 640px) {
  .markdown-body {
    font-size: 0.94rem;
    line-height: 1.78;
  }

  .markdown-body :deep(h1) {
    font-size: 1.46em;
  }

  .markdown-body :deep(h2) {
    font-size: 1.24em;
  }

  .markdown-body :deep(h3) {
    font-size: 1.1em;
  }

  .markdown-body :deep(.code-block pre) {
    padding: 12px 13px 14px;
    font-size: 0.8rem;
  }

  .markdown-body :deep(th),
  .markdown-body :deep(td) {
    padding: 8px 11px;
  }

  .markdown-body :deep(blockquote) {
    padding: 0.55em 0.85em;
  }
}
</style>
