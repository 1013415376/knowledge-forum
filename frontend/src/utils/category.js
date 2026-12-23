import { computed, reactive } from 'vue'
import { postApi } from '../api'

/**
 * 分类是数据库驱动的运行时数据。这里只保存接口返回的分类与展示样式，不再按名称内置任何分类。
 * 模块级响应式状态让首页、发文页、帖子卡片/详情共用同一份注册表：管理员改颜色或重命名后，
 * 只需刷新这份列表，已渲染的卡片会通过 categoryMeta 中的响应式依赖自动更新。
 */
const categoryState = reactive({
  items: [],
  loading: false,
  loaded: false,
  error: '',
})

let pendingRequest = null

const FALLBACK_EMOJI = '🏷️'
const FALLBACK_START = '#64748b'
const FALLBACK_END = '#94a3b8'
const HEX_COLOR = /^#[0-9a-fA-F]{6}$/
const INK_LIGHT = '#ffffff'
const INK_DARK = '#0f172a'
const MIN_READABLE_CONTRAST = 4.5

/** “全部”是前端筛选状态而不是数据库分类，样式固定且不会提交给后端。 */
const ALL_CATEGORY = Object.freeze({
  id: 'all',
  name: '全部',
  emoji: '✨',
  colorStart: '#6366f1',
  colorEnd: '#a855f7',
  gradient: 'linear-gradient(135deg, #6366f1 0%, #a855f7 100%)',
  ink: INK_LIGHT,
  isAll: true,
})

function safeColor(value, fallback) {
  return typeof value === 'string' && HEX_COLOR.test(value) ? value : fallback
}

function toGradient(start, end) {
  return `linear-gradient(135deg, ${start} 0%, ${end} 100%)`
}

function channelLuminance(channel) {
  const ratio = channel / 255
  return ratio <= 0.04045 ? ratio / 12.92 : ((ratio + 0.055) / 1.055) ** 2.4
}

function relativeLuminance(color) {
  const channels = [1, 3, 5].map((offset) => Number.parseInt(color.slice(offset, offset + 2), 16))
  return 0.2126 * channelLuminance(channels[0])
    + 0.7152 * channelLuminance(channels[1])
    + 0.0722 * channelLuminance(channels[2])
}

/** WCAG 相对对比度，返回值范围为 1（同色）到 21（纯黑与纯白）。 */
function contrastRatio(foreground, background) {
  const lighter = Math.max(relativeLuminance(foreground), relativeLuminance(background))
  const darker = Math.min(relativeLuminance(foreground), relativeLuminance(background))
  return (lighter + 0.05) / (darker + 0.05)
}

/**
 * 分类渐变的文字色与最低对比度。
 *
 * 文字会跨越两个色标，因此分别计算首尾色标的对比度并取更差值，而不是只看平均色。
 * 只有深色字在两端都达到 WCAG AA 小字标准（4.5:1）时才自动切换为深色墨字；
 * 其余仍沿用白字，由编辑弹窗提示管理员压深颜色，避免在深色端出现黑字反而不清楚。
 */
export function categoryTextTone(start, end) {
  const from = safeColor(start, FALLBACK_START)
  const to = safeColor(end, FALLBACK_END)
  const lightRatio = Math.min(contrastRatio(INK_LIGHT, from), contrastRatio(INK_LIGHT, to))
  const darkRatio = Math.min(contrastRatio(INK_DARK, from), contrastRatio(INK_DARK, to))
  const useDarkInk = darkRatio >= MIN_READABLE_CONTRAST && darkRatio > lightRatio
  const ink = useDarkInk ? INK_DARK : INK_LIGHT
  const ratio = useDarkInk ? darkRatio : lightRatio
  return {
    ink,
    ratio: Math.round(ratio * 100) / 100,
    passesAA: ratio >= MIN_READABLE_CONTRAST,
    usesDarkInk: useDarkInk,
  }
}

/** 返回可以直接用于分类封面文字的墨色，供帖子卡片与详情页保持与后台预览一致。 */
export function categoryInk(start, end) {
  return categoryTextTone(start, end).ink
}

function normalizeCategory(item) {
  if (!item || typeof item !== 'object') return null
  const name = typeof item.name === 'string' ? item.name.trim() : ''
  if (!name || name === '全部') return null
  const start = safeColor(item.colorStart, FALLBACK_START)
  const end = safeColor(item.colorEnd, FALLBACK_END)
  const emoji = typeof item.emoji === 'string' && item.emoji.trim() ? item.emoji.trim() : FALLBACK_EMOJI
  return Object.freeze({
    id: item.id,
    name,
    emoji,
    colorStart: start,
    colorEnd: end,
    gradient: toGradient(start, end),
    ink: categoryInk(start, end),
    sortOrder: item.sortOrder,
  })
}

/** 供首页筛选栏使用：第一项为虚拟的“全部”，其余严格按接口给出的顺序。 */
export const categories = computed(() => [ALL_CATEGORY, ...categoryState.items])

/** 供发文/编辑页使用：只有可实际提交的持久化分类。 */
export const categoryOptions = computed(() => categoryState.items)

export { categoryState, ALL_CATEGORY }

/** 用接口返回的列表整体替换注册表；过滤重复名称和保留名“全部”，不改动后端数据。 */
export function setCategories(list) {
  const seen = new Set()
  const normalized = []
  if (Array.isArray(list)) {
    list.forEach((raw) => {
      const item = normalizeCategory(raw)
      if (!item || seen.has(item.name)) return
      seen.add(item.name)
      normalized.push(item)
    })
  }
  categoryState.items = normalized
  categoryState.loaded = true
  categoryState.error = ''
  return categoryState.items
}

/**
 * 加载并缓存分类。并发调用复用同一个请求；force=true 用于后台增删改后让前台立即拿到新数据。
 * 加载失败不会清空上次成功的列表，调用方通过返回的 Promise 或 categoryState.error 得知失败。
 */
export function loadCategories({ force = false } = {}) {
  if (categoryState.loaded && !force) return Promise.resolve(categoryState.items)
  if (pendingRequest) return pendingRequest
  categoryState.loading = true
  categoryState.error = ''
  pendingRequest = postApi
    .categories({ silent: true })
    .then((list) => {
      if (!Array.isArray(list)) throw new Error('分类数据格式异常')
      return setCategories(list)
    })
    .catch((error) => {
      categoryState.error = (error && error.message) || '分类加载失败'
      throw error
    })
    .finally(() => {
      categoryState.loading = false
      pendingRequest = null
    })
  return pendingRequest
}

/** 由两个数据库颜色生成封面渐变，避免把潜在不可信的 CSS 字符串直接拼进样式。 */
export function categoryGradient(start, end) {
  return toGradient(safeColor(start, FALLBACK_START), safeColor(end, FALLBACK_END))
}

/**
 * 接受帖子里的分类名称、分类对象或虚拟“全部”。
 * 名称未命中时返回稳定的中性样式，而不是推测某个写死分类的图标/颜色；在注册表尚未加载完成时
 * 读取了 categoryState.items，加载完成后依赖它的 computed 会重算为数据库配置的元数据。
 */
export function categoryMeta(input) {
  if (input && typeof input === 'object') {
    if (input.isAll || input.name === '全部') return ALL_CATEGORY
    if (typeof input.gradient === 'string') return input
    const byObject = categoryState.items.find((item) => item.name === input.name)
    return byObject || normalizeCategory(input) || categoryMeta(input.name)
  }
  if (input === '全部') return ALL_CATEGORY
  if (!input) return normalizeCategory({ name: '未分类' })
  const name = String(input)
  return categoryState.items.find((item) => item.name === name) || normalizeCategory({ name })
}

/** 仅取分类 emoji（如用于“后端开发”结果标题）。 */
export function categoryEmoji(category) {
  return categoryMeta(category).emoji
}
