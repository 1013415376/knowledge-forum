<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import AppIcon from '../components/AppIcon.vue'
import ConfirmModal from '../components/ConfirmModal.vue'
import { adminApi } from '../api'
import { showToast } from '../store/toast'
import {
  categoryGradient,
  categoryInk,
  categoryTextTone,
  loadCategories as refreshPublicCategories,
} from '../utils/category'
import { formatDateTime } from '../utils/format'

const EMOJI_PRESETS = ['⚙️', '🎨', '🤖', '🗄️', '🚀', '🧮', '📚', '🧪', '🧠', '☁️', '🔐', '📱', '🎮', '💡', '📈', '🏷️']
const COLOR_PRESETS = [
  // 八组配色都用白字在首尾色标上核算过对比度（均 ≥ 4.5:1），避免推荐“看起来漂亮但字看不清”的亮色渐变。
  { start: '#4338ca', end: '#7c3aed' },
  { start: '#0f766e', end: '#047857' },
  { start: '#1d4ed8', end: '#2563eb' },
  { start: '#7e22ce', end: '#a21caf' },
  { start: '#92400e', end: '#b45309' },
  { start: '#9a3412', end: '#c2410c' },
  { start: '#be123c', end: '#e11d48' },
  { start: '#0369a1', end: '#0e7490' },
]
const HEX_COLOR = /^#[0-9a-fA-F]{6}$/
const CATEGORY_VIEW_KEY = 'knowledge-forum:admin-category-view'

const items = ref([])
const loading = ref(true)
const refreshing = ref(false)
const listError = ref('')
const forbidden = ref(false)
const keyword = ref('')
const keywordInput = ref(null)
const viewMode = ref(readViewMode())

const formOpen = ref(false)
const editing = ref(null)
const saving = ref(false)
const nameInput = ref(null)
const form = reactive({
  name: '',
  emoji: '🏷️',
  colorStart: '#4338ca',
  colorEnd: '#7c3aed',
  sortOrder: 1,
})
const errors = reactive({ name: '', emoji: '', colorStart: '', colorEnd: '', sortOrder: '' })

const deleteState = reactive({ open: false, item: null, loading: false })

const totalPosts = computed(() =>
  items.value.reduce((sum, item) => sum + (Number(item.postCount) || 0), 0)
)
const emptyCount = computed(() => items.value.filter((item) => !Number(item.postCount)).length)
const nextSort = computed(() =>
  items.value.reduce((max, item) => Math.max(max, Number(item.sortOrder) || 0), 0) + 1
)
const previewName = computed(() => form.name.trim() || '分类名称预览')
const trimmedKeyword = computed(() => keyword.value.trim())
const filteredItems = computed(() => {
  const query = trimmedKeyword.value.toLowerCase()
  if (!query) return items.value
  return items.value.filter((item) =>
    `${item.name} ${item.emoji || ''} ${item.colorStart} ${item.colorEnd}`.toLowerCase().includes(query)
  )
})

const nameLength = computed(() => Array.from(form.name.trim()).length)
const nameFeedback = computed(() => {
  const length = nameLength.value
  if (!length) {
    return { tone: 'neutral', text: '建议 2–8 个字，简短、好记，也更容易在筛选栏完整显示；不能命名为“全部”，最多 50 个字符。' }
  }
  if (length === 1) {
    return { tone: 'warn', text: '名称只有 1 个字，建议补充到 2–8 个字，让领域含义更明确。' }
  }
  if (length <= 8) {
    return { tone: 'good', text: '长度适中，在筛选栏、发文页和帖子卡片中更容易完整显示。' }
  }
  if (length <= 12) {
    return { tone: 'warn', text: '略偏长，仍可保存；筛选栏空间不足时会省略显示，建议控制在 8 个字以内。' }
  }
  return { tone: 'warn', text: '名称较长，仍可保存；筛选栏会省略超出部分，建议精简到 8 个字以内。' }
})

/**
 * 实时计算任一自定义配色是否可读。无效的十六进制输入不冒充通过校验，而是提示先修正格式。
 * 对比度取渐变首尾两个色标中更差的一端，避免只测中间色导致实际文字仍不清晰。
 */
const contrastInfo = computed(() => {
  const start = String(form.colorStart || '').trim()
  const end = String(form.colorEnd || '').trim()
  if (!HEX_COLOR.test(start) || !HEX_COLOR.test(end)) return null
  const tone = categoryTextTone(start, end)
  if (tone.passesAA) return { ...tone, level: 'good', label: '清晰' }
  if (tone.ratio >= 3) return { ...tone, level: 'warn', label: '一般' }
  return { ...tone, level: 'low', label: '偏低' }
})
const previewInk = computed(() => (contrastInfo.value ? contrastInfo.value.ink : '#ffffff'))
const previewUsesDarkInk = computed(() => Boolean(contrastInfo.value && contrastInfo.value.usesDarkInk))

function gradientFor(item) {
  return categoryGradient(item.colorStart, item.colorEnd)
}

function readViewMode() {
  try {
    return typeof window !== 'undefined' && window.localStorage.getItem(CATEGORY_VIEW_KEY) === 'list' ? 'list' : 'grid'
  } catch (e) {
    return 'grid'
  }
}

function itemInk(item) {
  return categoryInk(item.colorStart, item.colorEnd)
}

function itemUsesDarkInk(item) {
  return categoryTextTone(item.colorStart, item.colorEnd).usesDarkInk
}

function categoryIndex(item) {
  return items.value.findIndex((entry) => entry.id === item.id) + 1
}

function clearKeyword() {
  keyword.value = ''
  nextTick(() => keywordInput.value && keywordInput.value.focus())
}

function clearErrors() {
  Object.keys(errors).forEach((key) => {
    errors[key] = ''
  })
}

async function loadList({ soft = false } = {}) {
  if (!soft) loading.value = true
  listError.value = ''
  try {
    const list = await adminApi.categories()
    items.value = Array.isArray(list) ? list : []
    forbidden.value = false
  } catch (error) {
    if (error && error.status === 403) {
      forbidden.value = true
    } else {
      listError.value = (error && error.message) || '分类列表加载失败，请稍后重试'
      if (!soft) items.value = []
    }
  } finally {
    if (!soft) loading.value = false
  }
}

async function syncPublicRegistry() {
  try {
    await refreshPublicCategories({ force: true })
  } catch (e) {
    // 管理页仍展示刚保存的数据；前台各页面的 categoryState.error 会提示重新加载。
  }
}

async function refreshAll() {
  if (refreshing.value) return
  refreshing.value = true
  try {
    await Promise.all([loadList({ soft: true }), syncPublicRegistry()])
  } finally {
    refreshing.value = false
  }
}

function openCreate() {
  editing.value = null
  clearErrors()
  form.name = ''
  form.emoji = '🏷️'
  // 新分类默认取一组有区分度的配色，管理员仍可修改首尾颜色；排序默认追加到末尾。
  const preset = COLOR_PRESETS[items.value.length % COLOR_PRESETS.length]
  form.colorStart = preset.start
  form.colorEnd = preset.end
  form.sortOrder = nextSort.value
  formOpen.value = true
  nextTick(() => nameInput.value && nameInput.value.focus())
}

function openEdit(item) {
  editing.value = item
  clearErrors()
  form.name = item.name
  form.emoji = item.emoji || '🏷️'
  form.colorStart = String(item.colorStart || '#64748b').toLowerCase()
  form.colorEnd = String(item.colorEnd || '#94a3b8').toLowerCase()
  form.sortOrder = Number(item.sortOrder) || 0
  formOpen.value = true
  nextTick(() => nameInput.value && nameInput.value.focus())
}

function closeEditor() {
  if (saving.value) return
  formOpen.value = false
}

function pickColors(preset) {
  form.colorStart = preset.start
  form.colorEnd = preset.end
  errors.colorStart = ''
  errors.colorEnd = ''
}

function validate() {
  clearErrors()
  const name = form.name.trim()
  const emoji = String(form.emoji || '').trim()
  if (!name) {
    errors.name = '请输入分类名称'
  } else if (name.length > 50) {
    errors.name = '分类名称最多 50 个字符'
  } else if (name === '全部') {
    errors.name = '“全部”是筛选状态，不能作为分类名称'
  } else if (items.value.some((item) => item.name === name && (!editing.value || item.id !== editing.value.id))) {
    errors.name = '分类名称已存在，请换一个名称'
  }
  if (!emoji) {
    errors.emoji = '请选择一个图标或输入 emoji'
  } else if (emoji.length > 16) {
    errors.emoji = '分类图标过长，请只填写一个 emoji'
  }
  if (!HEX_COLOR.test(String(form.colorStart || ''))) {
    errors.colorStart = '请输入 #RRGGBB 格式的颜色'
  }
  if (!HEX_COLOR.test(String(form.colorEnd || ''))) {
    errors.colorEnd = '请输入 #RRGGBB 格式的颜色'
  }
  const sortOrder = Number(form.sortOrder)
  if (form.sortOrder === '' || !Number.isInteger(sortOrder) || sortOrder < 0 || sortOrder > 9999) {
    errors.sortOrder = '排序值需为 0–9999 的整数'
  }
  return !Object.values(errors).some(Boolean)
}

async function saveCategory() {
  if (saving.value || !validate()) return
  saving.value = true
  const payload = {
    name: form.name.trim(),
    emoji: String(form.emoji).trim(),
    colorStart: String(form.colorStart).toUpperCase(),
    colorEnd: String(form.colorEnd).toUpperCase(),
    sortOrder: Number(form.sortOrder),
  }
  const current = editing.value
  try {
    if (current) {
      await adminApi.updateCategory(current.id, payload)
    } else {
      await adminApi.createCategory(payload)
    }
    formOpen.value = false
    showToast(current ? `已更新分类「${payload.name}」` : `已新增分类「${payload.name}」`, 'success')
    await Promise.all([loadList({ soft: true }), syncPublicRegistry()])
  } catch (error) {
    if (error && error.status === 403) {
      forbidden.value = true
      formOpen.value = false
    }
    showToast((error && error.message) || (current ? '保存分类失败，请稍后重试' : '新增分类失败，请稍后重试'), 'error')
  } finally {
    saving.value = false
  }
}

function deleteHint(item) {
  if (!item) return ''
  if (items.value.length <= 1) return '至少保留一个分类'
  const count = Number(item.postCount) || 0
  if (count > 0) return `仍有 ${count} 篇帖子引用，调整这些帖子的分类后才可删除`
  return ''
}

function canDelete(item) {
  return items.value.length > 1 && Number(item.postCount) === 0
}

function requestDelete(item) {
  if (!canDelete(item)) return
  deleteState.item = item
  deleteState.open = true
}

function closeDelete() {
  if (deleteState.loading) return
  deleteState.open = false
}

async function confirmDelete() {
  if (deleteState.loading || !deleteState.item) return
  deleteState.loading = true
  const target = deleteState.item
  try {
    await adminApi.removeCategory(target.id)
    deleteState.open = false
    showToast(`已删除分类「${target.name}」`, 'success')
    await Promise.all([loadList({ soft: true }), syncPublicRegistry()])
  } catch (error) {
    deleteState.open = false
    if (error && error.status === 403) forbidden.value = true
    showToast((error && error.message) || '删除分类失败，请稍后重试', 'error')
  } finally {
    deleteState.loading = false
  }
}

function onKeydown(event) {
  if (event.key === 'Escape' && formOpen.value) closeEditor()
}

watch(formOpen, (open) => {
  document.body.style.overflow = open ? 'hidden' : ''
})

watch(viewMode, (mode) => {
  try {
    window.localStorage.setItem(CATEGORY_VIEW_KEY, mode)
  } catch (e) {
    // 浏览器禁用本地存储时仅本次会话生效，展示偏好不是业务数据，不打断管理操作。
  }
})

onMounted(() => {
  document.addEventListener('keydown', onKeydown)
  loadList()
})

onBeforeUnmount(() => {
  document.removeEventListener('keydown', onKeydown)
  document.body.style.overflow = ''
})
</script>

<template>
  <div class="categories-page">
    <section class="cat-hero">
      <div class="cat-hero-orb orb-a" aria-hidden="true"></div>
      <div class="cat-hero-orb orb-b" aria-hidden="true"></div>
      <div class="cat-hero-grid" aria-hidden="true"></div>
      <div class="container cat-hero-inner">
        <div class="cat-hero-copy">
          <span class="cat-eyebrow">
            <AppIcon name="shield" :size="15" />
            管理员工作台
          </span>
          <h1>分类管理</h1>
          <p>让每个知识领域都有自己的名字、图标和颜色。保存后首页筛选、发文页与帖子卡片会同步使用新配置。</p>
          <div class="cat-hero-actions">
            <RouterLink to="/admin/posts" class="hero-link">
              <AppIcon name="arrow-left" :size="15" />
              返回帖子管理
            </RouterLink>
            <button type="button" class="hero-add-btn" @click="openCreate">
              <AppIcon name="plus" :size="16" :stroke-width="2.5" />
              新增分类
            </button>
          </div>
        </div>
        <div v-if="items.length" class="cat-hero-art" aria-hidden="true">
          <span
            v-for="(item, index) in items.slice(0, 4)"
            :key="item.id"
            class="art-chip"
            :class="`art-chip-${index + 1}`"
            :style="{ background: gradientFor(item) }"
          >
            {{ item.emoji }}
          </span>
        </div>
      </div>
    </section>

    <div class="container cat-body">
      <div v-if="forbidden" class="cat-panel denied-panel">
        <div class="state-box">
          <div class="state-emoji" aria-hidden="true">🔒</div>
          <h2>需要管理员权限</h2>
          <p>当前账号没有分类管理权限。后台接口只允许 ROLE_ADMIN 调用，如需调整分类请联系管理员。</p>
          <div class="state-actions">
            <RouterLink to="/" class="btn btn-primary">
              <AppIcon name="home" :size="16" />
              返回首页
            </RouterLink>
          </div>
        </div>
      </div>

      <template v-else>
        <section class="overview-grid" aria-label="分类概览">
          <div class="overview-card tone-indigo">
            <span class="overview-icon"><AppIcon name="tag" :size="21" /></span>
            <div>
              <span class="overview-label">分类总数</span>
              <strong class="overview-number">{{ loading && !items.length ? '—' : items.length }}</strong>
              <span class="overview-hint">前台按排序值升序展示</span>
            </div>
          </div>
          <div class="overview-card tone-green">
            <span class="overview-icon"><AppIcon name="layers" :size="21" /></span>
            <div>
              <span class="overview-label">已关联帖子</span>
              <strong class="overview-number">{{ loading && !items.length ? '—' : totalPosts }}</strong>
              <span class="overview-hint">包含下架与回收站中的帖子</span>
            </div>
          </div>
          <div class="overview-card tone-amber">
            <span class="overview-icon"><AppIcon name="sparkles" :size="21" /></span>
            <div>
              <span class="overview-label">待使用分类</span>
              <strong class="overview-number">{{ loading && !items.length ? '—' : emptyCount }}</strong>
              <span class="overview-hint">暂无帖子引用，可按需调整或删除</span>
            </div>
          </div>
        </section>

        <section class="cat-panel">
          <header class="panel-head">
            <div class="panel-title">
              <span class="panel-title-icon"><AppIcon name="tag" :size="19" /></span>
              <div>
                <h2>全部分类</h2>
                <p v-if="!trimmedKeyword">共 <strong>{{ items.length }}</strong> 个分类，排序值越小越靠前</p>
                <p v-else>找到 <strong>{{ filteredItems.length }}</strong> 个匹配分类，共 {{ items.length }} 个</p>
              </div>
            </div>
            <div class="panel-tools">
              <button type="button" class="btn btn-outline btn-sm refresh-btn" :disabled="loading || refreshing" @click="refreshAll">
                <span v-if="refreshing" class="spinner"></span>
                <AppIcon v-else name="restore" :size="15" />
                刷新
              </button>
              <button type="button" class="btn btn-primary btn-sm add-btn" @click="openCreate">
                <AppIcon name="plus" :size="15" :stroke-width="2.5" />
                新增分类
              </button>
            </div>
          </header>

          <div v-if="items.length" class="category-controls">
            <div class="category-search">
              <AppIcon name="search" :size="16" />
              <input
                ref="keywordInput"
                v-model="keyword"
                type="search"
                placeholder="搜索分类名称、图标或色值…"
                aria-label="搜索分类名称、图标或色值"
                autocomplete="off"
                maxlength="50"
              />
              <button v-if="keyword" type="button" class="category-search-clear" aria-label="清空搜索" @click="clearKeyword">
                <AppIcon name="close" :size="14" />
              </button>
            </div>
            <div class="view-toggle" role="group" aria-label="分类展示方式">
              <button
                type="button"
                class="view-toggle-btn"
                :class="{ active: viewMode === 'grid' }"
                :aria-pressed="viewMode === 'grid'"
                title="卡片视图，适合浏览预览"
                @click="viewMode = 'grid'"
              >
                <AppIcon name="grid" :size="15" />
                卡片
              </button>
              <button
                type="button"
                class="view-toggle-btn"
                :class="{ active: viewMode === 'list' }"
                :aria-pressed="viewMode === 'list'"
                title="紧凑列表，适合快速查找与批量核对"
                @click="viewMode = 'list'"
              >
                <AppIcon name="list" :size="15" />
                列表
              </button>
            </div>
          </div>

          <div v-if="listError && !items.length" class="state-box list-state">
            <div class="state-emoji" aria-hidden="true">🏷️</div>
            <h3>分类列表加载失败</h3>
            <p>{{ listError }}</p>
            <div class="state-actions">
              <button type="button" class="btn btn-primary btn-sm" @click="refreshAll">
                <AppIcon name="restore" :size="15" />
                重新加载
              </button>
            </div>
          </div>

          <div v-else-if="loading && !items.length" class="category-grid" aria-label="正在加载分类">
            <div v-for="index in 3" :key="index" class="cat-skeleton">
              <div class="skeleton skeleton-cover"></div>
              <div class="skeleton-copy">
                <span class="skeleton skeleton-line wide"></span>
                <span class="skeleton skeleton-line"></span>
                <span class="skeleton skeleton-line short"></span>
              </div>
            </div>
          </div>

          <div v-else-if="!items.length" class="state-box list-state">
            <div class="state-emoji" aria-hidden="true">🏷️</div>
            <h3>还没有分类</h3>
            <p>创建第一个分类后，发布页就能选择它，首页也会显示对应的筛选项。</p>
            <div class="state-actions">
              <button type="button" class="btn btn-primary btn-sm" @click="openCreate">
                <AppIcon name="plus" :size="15" />
                新增分类
              </button>
            </div>
          </div>

          <div v-else-if="!filteredItems.length" class="state-box list-state search-empty">
            <div class="state-emoji" aria-hidden="true">🔎</div>
            <h3>没有找到匹配的分类</h3>
            <p>没有名称、图标或色值包含“{{ trimmedKeyword }}”的分类，换个关键词试试。</p>
            <div class="state-actions">
              <button type="button" class="btn btn-primary btn-sm" @click="clearKeyword">
                <AppIcon name="close" :size="15" />
                清空搜索
              </button>
            </div>
          </div>

          <div v-else-if="viewMode === 'grid'" class="category-grid">
            <article v-for="item in filteredItems" :key="item.id" class="cat-card">
              <div
                class="cat-preview"
                :class="{ 'ink-dark': itemUsesDarkInk(item) }"
                :style="{ background: gradientFor(item), color: itemInk(item) }"
              >
                <span class="preview-index">#{{ String(categoryIndex(item)).padStart(2, '0') }}</span>
                <span class="preview-emoji" aria-hidden="true">{{ item.emoji }}</span>
                <strong class="preview-name">{{ item.name }}</strong>
                <span class="preview-caption">封面效果预览</span>
              </div>
              <div class="cat-content">
                <div class="cat-title-row">
                  <div class="cat-title">
                    <h3>{{ item.name }}</h3>
                    <span class="sort-pill">排序 {{ item.sortOrder }}</span>
                  </div>
                  <span class="post-count-pill" :class="{ filled: Number(item.postCount) > 0 }">
                    {{ Number(item.postCount) || 0 }} 篇帖子
                  </span>
                </div>
                <div class="color-line" aria-label="渐变配色">
                  <span class="color-token"><i :style="{ background: item.colorStart }"></i>{{ item.colorStart }}</span>
                  <AppIcon name="arrow-right" :size="13" />
                  <span class="color-token"><i :style="{ background: item.colorEnd }"></i>{{ item.colorEnd }}</span>
                </div>
                <div class="cat-meta">
                  <span><AppIcon name="clock" :size="13" /> 最近更新 {{ formatDateTime(item.updatedAt) }}</span>
                </div>
                <div class="cat-actions">
                  <button type="button" class="btn btn-outline btn-sm" @click="openEdit(item)">
                    <AppIcon name="edit" :size="14" />
                    编辑
                  </button>
                  <button
                    type="button"
                    class="btn btn-ghost btn-sm delete-btn"
                    :disabled="!canDelete(item)"
                    :title="deleteHint(item)"
                    @click="requestDelete(item)"
                  >
                    <AppIcon name="trash" :size="14" />
                    删除
                  </button>
                  <span v-if="!canDelete(item)" class="delete-lock-note" :title="deleteHint(item)">
                    <AppIcon name="info" :size="13" />
                    {{ deleteHint(item) }}
                  </span>
                </div>
              </div>
            </article>
          </div>

          <div v-else class="category-list" role="list" aria-label="分类紧凑列表">
            <article v-for="item in filteredItems" :key="item.id" class="cat-list-row" role="listitem">
              <div
                class="list-swatch"
                :class="{ 'ink-dark': itemUsesDarkInk(item) }"
                :style="{ background: gradientFor(item), color: itemInk(item) }"
                aria-hidden="true"
              >
                {{ item.emoji }}
              </div>
              <div class="list-main">
                <div class="list-title-line">
                  <h3>{{ item.name }}</h3>
                  <span class="sort-pill">排序 {{ item.sortOrder }}</span>
                </div>
                <div class="color-line">
                  <span class="color-token"><i :style="{ background: item.colorStart }"></i>{{ item.colorStart }}</span>
                  <AppIcon name="arrow-right" :size="13" />
                  <span class="color-token"><i :style="{ background: item.colorEnd }"></i>{{ item.colorEnd }}</span>
                </div>
              </div>
              <span class="post-count-pill" :class="{ filled: Number(item.postCount) > 0 }">
                {{ Number(item.postCount) || 0 }} 篇帖子
              </span>
              <span class="list-updated">
                <AppIcon name="clock" :size="13" />
                {{ formatDateTime(item.updatedAt) }}
              </span>
              <div class="list-actions">
                <button type="button" class="btn btn-outline btn-sm" @click="openEdit(item)">
                  <AppIcon name="edit" :size="14" />
                  编辑
                </button>
                <button
                  type="button"
                  class="btn btn-ghost btn-sm delete-btn"
                  :disabled="!canDelete(item)"
                  :title="deleteHint(item)"
                  @click="requestDelete(item)"
                >
                  <AppIcon name="trash" :size="14" />
                  删除
                </button>
              </div>
              <span v-if="!canDelete(item)" class="delete-lock-note" :title="deleteHint(item)">
                <AppIcon name="info" :size="13" />
                {{ deleteHint(item) }}
              </span>
            </article>
          </div>
        </section>

        <div class="governance-tip">
          <AppIcon name="info" :size="16" />
          <p>
            <strong>操作说明：</strong>重命名分类会同步更新已发布、已下架及回收站中的历史帖子，并清理详情缓存；仍有帖子引用的分类不能删除，至少需要保留一个分类。图标与配色只接受后台校验后的值。
          </p>
        </div>
      </template>
    </div>

    <Teleport to="body">
      <Transition name="cat-modal">
        <div v-if="formOpen" class="cat-modal-backdrop" role="presentation" @click.self="closeEditor">
          <section class="cat-editor" role="dialog" aria-modal="true" aria-labelledby="cat-editor-title">
            <header class="editor-head">
              <div>
                <span class="editor-eyebrow">{{ editing ? '编辑分类' : '新建分类' }}</span>
                <h2 id="cat-editor-title">{{ editing ? `调整「${editing.name}」` : '添加新的知识领域' }}</h2>
                <p>{{ editing ? '修改名称会同步到所有历史帖子，保存后立即生效。' : '设置名称、图标、渐变配色与展示顺序，创建后即可在发布页选择。' }}</p>
              </div>
              <button type="button" class="editor-close" aria-label="关闭" :disabled="saving" @click="closeEditor">
                <AppIcon name="close" :size="18" />
              </button>
            </header>

            <form class="editor-form" novalidate @submit.prevent="saveCategory">
              <div
                class="editor-preview"
                :class="{ 'ink-dark': previewUsesDarkInk }"
                :style="{ background: categoryGradient(form.colorStart, form.colorEnd), color: previewInk }"
              >
                <span class="editor-preview-glow" aria-hidden="true"></span>
                <span class="editor-preview-emoji" aria-hidden="true">{{ form.emoji || '🏷️' }}</span>
                <strong>{{ previewName }}</strong>
                <span class="editor-preview-hint">帖子卡片渐变预览</span>
              </div>

              <div class="editor-fields">
                <div class="form-field">
                  <label for="category-name">分类名称 <span class="required-mark">*</span></label>
                  <input
                    id="category-name"
                    ref="nameInput"
                    v-model="form.name"
                    type="text"
                    class="input"
                    :class="{ invalid: errors.name }"
                    maxlength="50"
                    placeholder="例如：移动开发"
                    autocomplete="off"
                    :disabled="saving"
                    :aria-invalid="Boolean(errors.name)"
                    :aria-describedby="errors.name ? 'category-name-error' : 'category-name-guide'"
                    @input="errors.name = ''"
                  />
                  <span v-if="errors.name" id="category-name-error" class="form-error">{{ errors.name }}</span>
                  <div v-else id="category-name-guide" class="name-guide" :class="`tone-${nameFeedback.tone}`">
                    <span class="name-feedback">{{ nameFeedback.text }}</span>
                    <span class="name-length" aria-hidden="true">{{ nameLength }} / 8 推荐</span>
                  </div>
                </div>

                <div class="form-row">
                  <div class="form-field">
                    <label for="category-emoji">分类图标（emoji） <span class="required-mark">*</span></label>
                    <input
                      id="category-emoji"
                      v-model="form.emoji"
                      type="text"
                      class="input emoji-input"
                      :class="{ invalid: errors.emoji }"
                      maxlength="16"
                      placeholder="🏷️"
                      :disabled="saving"
                      @input="errors.emoji = ''"
                    />
                    <span v-if="errors.emoji" class="form-error">{{ errors.emoji }}</span>
                  </div>
                  <div class="form-field">
                    <label for="category-sort">排序值</label>
                    <input
                      id="category-sort"
                      v-model.number="form.sortOrder"
                      type="number"
                      min="0"
                      max="9999"
                      step="1"
                      class="input"
                      :class="{ invalid: errors.sortOrder }"
                      :disabled="saving"
                      @input="errors.sortOrder = ''"
                    />
                    <span v-if="errors.sortOrder" class="form-error">{{ errors.sortOrder }}</span>
                    <span v-else class="form-hint">0–9999，越小越靠前。</span>
                  </div>
                </div>

                <div class="emoji-presets" role="group" aria-label="常用分类图标">
                  <button
                    v-for="emoji in EMOJI_PRESETS"
                    :key="emoji"
                    type="button"
                    class="emoji-choice"
                    :class="{ active: form.emoji === emoji }"
                    :aria-label="`选择图标 ${emoji}`"
                    :aria-pressed="form.emoji === emoji"
                    :disabled="saving"
                    @click="form.emoji = emoji; errors.emoji = ''"
                  >
                    {{ emoji }}
                  </button>
                </div>

                <div class="color-fields">
                  <div class="form-field">
                    <label for="category-color-start">渐变起始色 <span class="required-mark">*</span></label>
                    <div class="color-control">
                      <input
                        id="category-color-start"
                        v-model="form.colorStart"
                        type="color"
                        class="color-native"
                        aria-label="选择起始颜色"
                        :disabled="saving"
                        @input="errors.colorStart = ''"
                      />
                      <input
                        v-model="form.colorStart"
                        type="text"
                        class="input color-text"
                        :class="{ invalid: errors.colorStart }"
                        maxlength="7"
                        aria-label="起始颜色十六进制值"
                        :disabled="saving"
                        @input="errors.colorStart = ''"
                      />
                    </div>
                    <span v-if="errors.colorStart" class="form-error">{{ errors.colorStart }}</span>
                  </div>
                  <div class="form-field">
                    <label for="category-color-end">渐变结束色 <span class="required-mark">*</span></label>
                    <div class="color-control">
                      <input
                        id="category-color-end"
                        v-model="form.colorEnd"
                        type="color"
                        class="color-native"
                        aria-label="选择结束颜色"
                        :disabled="saving"
                        @input="errors.colorEnd = ''"
                      />
                      <input
                        v-model="form.colorEnd"
                        type="text"
                        class="input color-text"
                        :class="{ invalid: errors.colorEnd }"
                        maxlength="7"
                        aria-label="结束颜色十六进制值"
                        :disabled="saving"
                        @input="errors.colorEnd = ''"
                      />
                    </div>
                    <span v-if="errors.colorEnd" class="form-error">{{ errors.colorEnd }}</span>
                  </div>
                </div>

                <div v-if="contrastInfo" class="contrast-guide" :class="`is-${contrastInfo.level}`" role="status" aria-live="polite">
                  <span class="contrast-icon">
                    <AppIcon :name="contrastInfo.passesAA ? 'check' : 'info'" :size="16" />
                  </span>
                  <div class="contrast-copy">
                    <strong>文字对比度 {{ contrastInfo.ratio.toFixed(2) }}:1 · {{ contrastInfo.label }}</strong>
                    <p v-if="contrastInfo.passesAA">
                      当前文字为{{ contrastInfo.usesDarkInk ? '深色' : '白色' }}，渐变首尾两个色标都达到 WCAG AA 小字 4.5:1 标准。
                    </p>
                    <p v-else-if="contrastInfo.level === 'warn'">未达到 4.5:1，建议压深背景色或换用下方推荐配色，让文字更清晰。</p>
                    <p v-else>当前文字会较难辨认，建议换用下方推荐配色，或把首尾两色都调深。</p>
                  </div>
                </div>
                <div v-else class="contrast-guide is-neutral">
                  <span class="contrast-icon"><AppIcon name="info" :size="16" /></span>
                  <div class="contrast-copy">
                    <strong>文字对比度将在颜色格式正确后计算</strong>
                    <p>请填写完整的 #RRGGBB 颜色；我们会按渐变首尾两个色标中更差的一端校验可读性。</p>
                  </div>
                </div>

                <div class="palette-row">
                  <span class="palette-label">推荐配色 <small>白字清晰</small></span>
                  <div class="palette-swatches">
                    <button
                      v-for="(preset, index) in COLOR_PRESETS"
                      :key="index"
                      type="button"
                      class="palette-swatch"
                      :class="{ active: form.colorStart === preset.start && form.colorEnd === preset.end }"
                      :style="{ background: categoryGradient(preset.start, preset.end) }"
                      :aria-label="`使用配色 ${preset.start} 到 ${preset.end}`"
                      :aria-pressed="form.colorStart === preset.start && form.colorEnd === preset.end"
                      :title="`${preset.start} → ${preset.end} · 白字对比度 ≥ 4.5:1`"
                      :disabled="saving"
                      @click="pickColors(preset)"
                    ></button>
                  </div>
                </div>
              </div>

              <footer class="editor-actions">
                <button type="button" class="btn btn-outline" :disabled="saving" @click="closeEditor">取消</button>
                <button type="submit" class="btn btn-primary" :disabled="saving">
                  <span v-if="saving" class="spinner"></span>
                  <AppIcon v-else :name="editing ? 'check' : 'plus'" :size="16" />
                  {{ saving ? '保存中…' : editing ? '保存修改' : '创建分类' }}
                </button>
              </footer>
            </form>
          </section>
        </div>
      </Transition>
    </Teleport>

    <ConfirmModal
      :open="deleteState.open"
      :title="deleteState.item ? `删除分类「${deleteState.item.name}」？` : '删除分类？'"
      :message="deleteState.item ? `该分类目前没有帖子引用。删除后将无法恢复，用户也不能再选择「${deleteState.item.name}」发布新帖。` : ''"
      confirm-text="确认删除"
      cancel-text="保留分类"
      :danger="true"
      :loading="deleteState.loading"
      @confirm="confirmDelete"
      @cancel="closeDelete"
    />
  </div>
</template>

<style scoped>
.categories-page {
  min-height: 70vh;
  padding-bottom: 8px;
  background:
    radial-gradient(circle at 92% 22%, rgba(139, 92, 246, 0.07), transparent 28rem),
    var(--color-bg);
}

/* ---------------- Hero ---------------- */
.cat-hero {
  position: relative;
  overflow: hidden;
  padding: 34px 0 78px;
  background: linear-gradient(115deg, #111827 0%, #1e1b4b 48%, #4c1d95 100%);
  color: #fff;
}

.cat-hero-orb {
  position: absolute;
  border-radius: 50%;
  pointer-events: none;
  filter: blur(1px);
}

.orb-a {
  top: -150px;
  right: 6%;
  width: 430px;
  height: 430px;
  background: radial-gradient(circle, rgba(167, 139, 250, 0.34), transparent 68%);
}

.orb-b {
  bottom: -190px;
  left: -80px;
  width: 390px;
  height: 390px;
  background: radial-gradient(circle, rgba(56, 189, 248, 0.17), transparent 68%);
}

.cat-hero-grid {
  position: absolute;
  inset: 0;
  opacity: 0.15;
  background-image: linear-gradient(rgba(255, 255, 255, 0.08) 1px, transparent 1px),
    linear-gradient(90deg, rgba(255, 255, 255, 0.08) 1px, transparent 1px);
  background-size: 42px 42px;
  mask-image: linear-gradient(to right, transparent, black 35%, black 75%, transparent);
}

.cat-hero-inner {
  position: relative;
  z-index: 1;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 30px;
}

.cat-hero-copy {
  min-width: 0;
}

.cat-eyebrow {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 6px 12px;
  border: 1px solid rgba(196, 181, 253, 0.26);
  border-radius: 999px;
  background: rgba(139, 92, 246, 0.14);
  color: #ddd6fe;
  font-size: 0.76rem;
  font-weight: 700;
  letter-spacing: 0.04em;
}

.cat-hero h1 {
  margin-top: 13px;
  /* 全局标题色优先于继承色，深色 Hero 必须显式覆盖，否则标题会失去对比度。 */
  color: #fff;
  font-size: clamp(1.9rem, 3.6vw, 2.55rem);
  font-weight: 800;
  line-height: 1.2;
  letter-spacing: -0.025em;
}

.cat-hero-copy > p {
  max-width: 650px;
  margin-top: 10px;
  color: rgba(226, 232, 240, 0.8);
  font-size: 0.93rem;
  line-height: 1.8;
}

.cat-hero-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  margin-top: 20px;
}

.hero-link,
.hero-add-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 7px;
  min-height: 38px;
  padding: 8px 15px;
  border-radius: 11px;
  font-size: 0.84rem;
  font-weight: 700;
  transition: transform 0.2s ease, background 0.2s ease, box-shadow 0.2s ease;
}

.hero-link {
  border: 1px solid rgba(255, 255, 255, 0.18);
  background: rgba(255, 255, 255, 0.07);
  color: rgba(255, 255, 255, 0.88);
}

.hero-link:hover {
  background: rgba(255, 255, 255, 0.14);
  color: #fff;
}

.hero-add-btn {
  border: none;
  background: #fff;
  color: #4338ca;
  box-shadow: 0 10px 24px rgba(15, 23, 42, 0.24);
  cursor: pointer;
}

.hero-add-btn:hover {
  transform: translateY(-1px);
  box-shadow: 0 13px 28px rgba(15, 23, 42, 0.3);
}

.cat-hero-art {
  position: relative;
  flex: 0 0 260px;
  height: 172px;
}

.art-chip {
  position: absolute;
  display: grid;
  place-items: center;
  width: 76px;
  height: 76px;
  border: 1px solid rgba(255, 255, 255, 0.32);
  border-radius: 23px;
  color: #fff;
  font-family: 'Segoe UI Emoji', 'Apple Color Emoji', 'Noto Color Emoji', sans-serif;
  font-size: 2rem;
  box-shadow: 0 18px 36px rgba(15, 23, 42, 0.32), inset 0 1px 0 rgba(255, 255, 255, 0.3);
  backdrop-filter: blur(4px);
}

.art-chip-1 {
  top: 12px;
  left: 78px;
  width: 94px;
  height: 94px;
  z-index: 3;
  border-radius: 28px;
  font-size: 2.5rem;
  transform: rotate(-4deg);
}

.art-chip-2 {
  top: 44px;
  left: 6px;
  z-index: 2;
  transform: rotate(-14deg) scale(0.88);
}

.art-chip-3 {
  top: 48px;
  left: 153px;
  z-index: 4;
  transform: rotate(11deg) scale(0.88);
}

.art-chip-4 {
  top: 98px;
  left: 88px;
  z-index: 1;
  transform: rotate(5deg) scale(0.72);
  opacity: 0.75;
}

/* ---------------- 概览 ---------------- */
.cat-body {
  position: relative;
  z-index: 2;
  padding-bottom: 28px;
}

.overview-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 16px;
  margin-top: -44px;
}

.overview-card {
  display: flex;
  align-items: center;
  gap: 13px;
  min-width: 0;
  padding: 17px 19px;
  border: 1px solid rgba(226, 232, 240, 0.9);
  border-radius: 19px;
  background: #fff;
  box-shadow: 0 12px 30px rgba(15, 23, 42, 0.08);
}

.overview-icon {
  display: grid;
  place-items: center;
  width: 44px;
  height: 44px;
  flex-shrink: 0;
  border-radius: 13px;
}

.tone-indigo .overview-icon {
  background: #eef2ff;
  color: #4f46e5;
}

.tone-green .overview-icon {
  background: #ecfdf5;
  color: #059669;
}

.tone-amber .overview-icon {
  background: #fff7ed;
  color: #d97706;
}

.overview-label {
  display: block;
  color: var(--color-text-secondary);
  font-size: 0.78rem;
  font-weight: 600;
}

.overview-number {
  display: block;
  margin: 1px 0;
  color: var(--color-text);
  font-size: 1.42rem;
  font-weight: 800;
  line-height: 1.25;
}

.overview-hint {
  display: block;
  color: var(--color-text-muted);
  font-size: 0.7rem;
  line-height: 1.45;
}

/* ---------------- 列表 ---------------- */
.cat-panel {
  margin-top: 20px;
  overflow: hidden;
  border: 1px solid rgba(226, 232, 240, 0.9);
  border-radius: 23px;
  background: #fff;
  box-shadow: 0 12px 36px rgba(15, 23, 42, 0.07);
}

.panel-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
  padding: 21px 24px 17px;
}

.panel-title {
  display: flex;
  align-items: center;
  gap: 11px;
  min-width: 0;
}

.panel-title-icon {
  display: grid;
  place-items: center;
  width: 40px;
  height: 40px;
  flex-shrink: 0;
  border-radius: 12px;
  background: var(--gradient-brand);
  color: #fff;
  box-shadow: 0 7px 16px rgba(79, 70, 229, 0.25);
}

.panel-title h2 {
  font-size: 1.16rem;
  font-weight: 800;
}

.panel-title p {
  margin-top: 1px;
  color: var(--color-text-secondary);
  font-size: 0.8rem;
}

.panel-title p strong {
  color: var(--color-primary);
}

.panel-tools {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.category-controls {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
  padding: 0 24px 18px;
}

.category-search {
  display: flex;
  align-items: center;
  flex: 1 1 280px;
  gap: 8px;
  max-width: 460px;
  height: 42px;
  padding: 0 8px 0 12px;
  border: 1px solid var(--color-border);
  border-radius: 12px;
  background: var(--color-surface-soft);
  color: var(--color-text-muted);
  transition: border-color var(--transition), box-shadow var(--transition), background-color var(--transition);
}

.category-search:focus-within {
  border-color: #a5b4fc;
  background: #fff;
  box-shadow: 0 0 0 3px rgba(99, 102, 241, 0.12);
}

.category-search input {
  flex: 1;
  min-width: 0;
  border: none;
  outline: none;
  background: transparent;
  color: var(--color-text);
  font: inherit;
  font-size: 0.84rem;
}

.category-search input::-webkit-search-cancel-button {
  display: none;
}

.category-search-clear {
  display: grid;
  place-items: center;
  flex-shrink: 0;
  width: 28px;
  height: 28px;
  border: none;
  border-radius: 8px;
  background: #eef2ff;
  color: var(--color-primary-dark);
  cursor: pointer;
  transition: background-color var(--transition), color var(--transition);
}

.category-search-clear:hover {
  background: #e0e7ff;
}

.view-toggle {
  display: inline-flex;
  align-items: center;
  flex-shrink: 0;
  gap: 2px;
  padding: 3px;
  border: 1px solid var(--color-border);
  border-radius: 12px;
  background: #f8fafc;
}

.view-toggle-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 5px;
  height: 34px;
  padding: 0 12px;
  border: none;
  border-radius: 9px;
  background: transparent;
  color: var(--color-text-secondary);
  font: inherit;
  font-size: 0.8rem;
  font-weight: 700;
  cursor: pointer;
  transition: color var(--transition), background-color var(--transition), box-shadow var(--transition);
}

.view-toggle-btn:hover {
  color: var(--color-primary-dark);
}

.view-toggle-btn.active {
  background: #fff;
  color: var(--color-primary-dark);
  box-shadow: 0 2px 7px rgba(30, 27, 75, 0.12);
}

.refresh-btn .spinner {
  width: 14px;
  height: 14px;
}

.add-btn {
  gap: 5px;
}

.list-state {
  margin: 0 24px 24px;
  padding: 44px 16px;
}

.category-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(285px, 1fr));
  gap: 18px;
  padding: 5px 24px 26px;
}

.cat-card {
  min-width: 0;
  overflow: hidden;
  border: 1px solid var(--color-border);
  border-radius: 20px;
  background: #fff;
  box-shadow: 0 6px 18px rgba(15, 23, 42, 0.045);
  transition: transform 0.22s ease, box-shadow 0.22s ease, border-color 0.22s ease;
}

.cat-card:hover {
  transform: translateY(-3px);
  border-color: #c7d2fe;
  box-shadow: 0 16px 32px rgba(30, 27, 75, 0.11);
}

.cat-preview {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  height: 158px;
  padding: 18px 28px;
  overflow: hidden;
  color: #fff;
  isolation: isolate;
}

.cat-preview.ink-dark .preview-index {
  border-color: rgba(15, 23, 42, 0.22);
  background: rgba(255, 255, 255, 0.38);
  color: #0f172a;
}

.cat-preview.ink-dark .preview-name {
  text-shadow: none;
}

.cat-preview::before,
.editor-preview::before {
  content: '';
  position: absolute;
  inset: 0;
  z-index: -1;
  background:
    radial-gradient(circle at 86% 12%, rgba(255, 255, 255, 0.3), transparent 21%),
    radial-gradient(circle at 10% 100%, rgba(255, 255, 255, 0.16), transparent 30%);
}

.cat-preview::after {
  content: '';
  position: absolute;
  right: -36px;
  bottom: -62px;
  z-index: -1;
  width: 155px;
  height: 155px;
  border: 24px solid rgba(255, 255, 255, 0.1);
  border-radius: 50%;
}

.preview-index {
  position: absolute;
  top: 12px;
  left: 13px;
  padding: 4px 8px;
  border: 1px solid rgba(255, 255, 255, 0.24);
  border-radius: 999px;
  background: rgba(15, 23, 42, 0.16);
  color: rgba(255, 255, 255, 0.92);
  font-size: 0.68rem;
  font-weight: 800;
  letter-spacing: 0.04em;
  backdrop-filter: blur(4px);
}

.preview-emoji {
  font-family: 'Segoe UI Emoji', 'Apple Color Emoji', 'Noto Color Emoji', sans-serif;
  font-size: 2.7rem;
  line-height: 1.2;
  filter: drop-shadow(0 8px 10px rgba(15, 23, 42, 0.2));
}

.preview-name {
  display: -webkit-box;
  max-width: 100%;
  margin-top: 5px;
  overflow: hidden;
  font-size: 1.2rem;
  font-weight: 800;
  line-height: 1.35;
  letter-spacing: 0.01em;
  text-align: center;
  text-shadow: 0 2px 10px rgba(15, 23, 42, 0.18);
  overflow-wrap: anywhere;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
}

.preview-caption {
  position: absolute;
  right: 12px;
  bottom: 9px;
  color: inherit;
  font-size: 0.66rem;
  letter-spacing: 0.04em;
  opacity: 0.72;
}

.cat-content {
  padding: 16px 17px 17px;
}

.cat-title-row {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
}

.cat-title {
  min-width: 0;
}

.cat-title h3 {
  color: var(--color-text);
  font-size: 1.03rem;
  font-weight: 800;
  line-height: 1.45;
  overflow-wrap: anywhere;
}

.sort-pill {
  display: inline-block;
  margin-top: 3px;
  color: var(--color-text-muted);
  font-size: 0.71rem;
  font-weight: 600;
}

.post-count-pill {
  flex-shrink: 0;
  padding: 4px 8px;
  border-radius: 999px;
  background: #f1f5f9;
  color: var(--color-text-secondary);
  font-size: 0.71rem;
  font-weight: 700;
  white-space: nowrap;
}

.post-count-pill.filled {
  background: #ecfdf5;
  color: #047857;
}

.color-line {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 7px;
  margin-top: 11px;
  color: var(--color-text-muted);
}

.color-token {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 3px 7px 3px 5px;
  border: 1px solid var(--color-border);
  border-radius: 7px;
  background: var(--color-surface-soft);
  color: var(--color-text-secondary);
  font-family: Consolas, 'Courier New', monospace;
  font-size: 0.7rem;
  text-transform: uppercase;
}

.color-token i {
  width: 13px;
  height: 13px;
  border: 1px solid rgba(15, 23, 42, 0.12);
  border-radius: 4px;
}

.cat-meta {
  margin-top: 9px;
  color: var(--color-text-muted);
  font-size: 0.72rem;
}

.cat-meta span {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.cat-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 7px;
  margin-top: 13px;
  padding-top: 13px;
  border-top: 1px dashed var(--color-border);
}

.cat-actions .btn {
  gap: 5px;
}

.delete-btn:not(:disabled) {
  color: #dc2626;
}

.delete-btn:not(:disabled):hover {
  background: #fef2f2;
  color: #b91c1c;
}

.delete-btn:disabled {
  cursor: not-allowed;
  opacity: 0.45;
}

.delete-lock-note {
  display: inline-flex;
  align-items: flex-start;
  gap: 4px;
  flex: 1 1 130px;
  min-width: 0;
  color: var(--color-text-muted);
  font-size: 0.68rem;
  line-height: 1.55;
}

.delete-lock-note .app-icon {
  margin-top: 1px;
}

/* 紧凑列表：一屏能看到更多分类，搜索、核对色值和增删改入口与卡片视图保持一致。 */
.category-list {
  display: flex;
  flex-direction: column;
  gap: 9px;
  padding: 4px 24px 26px;
}

.cat-list-row {
  display: grid;
  grid-template-columns: 58px minmax(150px, 1fr) auto auto auto;
  align-items: center;
  gap: 10px 16px;
  padding: 14px 16px;
  border: 1px solid var(--color-border);
  border-radius: 16px;
  background: #fff;
  box-shadow: 0 4px 12px rgba(15, 23, 42, 0.035);
  transition: transform var(--transition), border-color var(--transition), box-shadow var(--transition);
}

.cat-list-row:hover {
  border-color: #c7d2fe;
  box-shadow: 0 10px 24px rgba(30, 27, 75, 0.08);
  transform: translateY(-1px);
}

.list-swatch {
  display: grid;
  place-items: center;
  width: 58px;
  height: 58px;
  border-radius: 15px;
  font-family: 'Segoe UI Emoji', 'Apple Color Emoji', 'Noto Color Emoji', sans-serif;
  font-size: 1.75rem;
  line-height: 1;
  box-shadow: inset 0 0 0 1px rgba(255, 255, 255, 0.2), 0 6px 14px rgba(30, 27, 75, 0.13);
}

.list-main {
  min-width: 0;
}

.list-title-line {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px 8px;
}

.list-title-line h3 {
  color: var(--color-text);
  font-size: 0.96rem;
  font-weight: 800;
  line-height: 1.45;
  overflow-wrap: anywhere;
}

.list-title-line .sort-pill {
  margin-top: 0;
  padding: 1px 7px;
  border: 1px solid #e2e8f0;
  border-radius: 999px;
  background: #f8fafc;
  font-size: 0.67rem;
  line-height: 1.55;
}

.list-main .color-line {
  gap: 5px;
  margin-top: 6px;
}

.list-updated {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  color: var(--color-text-muted);
  font-size: 0.72rem;
  white-space: nowrap;
}

.list-actions {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  flex-wrap: wrap;
  gap: 6px;
}

.list-actions .btn {
  gap: 4px;
}

.cat-list-row .delete-lock-note {
  grid-column: 2 / -1;
  flex: none;
  justify-self: start;
  margin-top: -3px;
}

.governance-tip {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  margin: 17px 4px 0;
  color: var(--color-text-secondary);
  font-size: 0.78rem;
  line-height: 1.75;
}

.governance-tip .app-icon {
  flex-shrink: 0;
  margin-top: 3px;
}

.governance-tip strong {
  color: var(--color-text);
  font-weight: 700;
}

.denied-panel {
  margin-top: -44px;
  padding: 30px 16px;
}

/* ---------------- 加载骨架 ---------------- */
.cat-skeleton {
  overflow: hidden;
  border: 1px solid var(--color-border);
  border-radius: 20px;
  background: #fff;
}

.skeleton-cover {
  height: 158px;
  border-radius: 0;
}

.skeleton-copy {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 18px;
}

.skeleton-line {
  display: block;
  width: 100%;
  height: 12px;
  border-radius: 999px;
}

.skeleton-line.wide {
  width: 58%;
  height: 16px;
}

.skeleton-line.short {
  width: 38%;
}

/* ---------------- 编辑弹层 ---------------- */
.cat-modal-backdrop {
  position: fixed;
  inset: 0;
  z-index: 280;
  display: grid;
  place-items: center;
  padding: 24px 18px;
  overflow-y: auto;
  background: rgba(15, 23, 42, 0.56);
  backdrop-filter: blur(6px);
  -webkit-backdrop-filter: blur(6px);
}

.cat-editor {
  width: min(100%, 680px);
  max-height: calc(100vh - 48px);
  overflow-y: auto;
  border: 1px solid rgba(255, 255, 255, 0.6);
  border-radius: 24px;
  background: #fff;
  box-shadow: 0 30px 80px rgba(15, 23, 42, 0.32);
}

.editor-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 18px;
  padding: 24px 26px 18px;
  border-bottom: 1px solid #eef2f7;
}

.editor-eyebrow {
  color: var(--color-primary);
  font-size: 0.73rem;
  font-weight: 800;
  letter-spacing: 0.08em;
}

.editor-head h2 {
  margin-top: 4px;
  color: var(--color-text);
  font-size: 1.33rem;
  font-weight: 800;
  line-height: 1.45;
  overflow-wrap: anywhere;
}

.editor-head p {
  margin-top: 5px;
  color: var(--color-text-secondary);
  font-size: 0.81rem;
  line-height: 1.7;
}

.editor-close {
  display: grid;
  place-items: center;
  width: 34px;
  height: 34px;
  flex-shrink: 0;
  border: none;
  border-radius: 10px;
  background: #f1f5f9;
  color: var(--color-text-secondary);
  cursor: pointer;
  transition: background 0.18s ease, color 0.18s ease;
}

.editor-close:hover:not(:disabled) {
  background: #e2e8f0;
  color: var(--color-text);
}

.editor-close:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

.editor-form {
  padding: 18px 26px 0;
}

.editor-preview {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  min-height: 148px;
  padding: 18px 28px;
  overflow: hidden;
  border-radius: 18px;
  color: #fff;
  isolation: isolate;
  box-shadow: inset 0 0 0 1px rgba(255, 255, 255, 0.16), 0 12px 26px rgba(30, 27, 75, 0.14);
}

.editor-preview-glow {
  position: absolute;
  top: -50px;
  right: -30px;
  z-index: -1;
  width: 180px;
  height: 180px;
  border: 28px solid rgba(255, 255, 255, 0.11);
  border-radius: 50%;
}

.editor-preview-emoji {
  font-family: 'Segoe UI Emoji', 'Apple Color Emoji', 'Noto Color Emoji', sans-serif;
  font-size: 2.8rem;
  line-height: 1.2;
  filter: drop-shadow(0 8px 10px rgba(15, 23, 42, 0.18));
}

.editor-preview strong {
  max-width: 100%;
  margin-top: 5px;
  font-size: 1.24rem;
  font-weight: 800;
  line-height: 1.35;
  text-align: center;
  overflow-wrap: anywhere;
  text-shadow: 0 2px 10px rgba(15, 23, 42, 0.18);
}

.editor-preview-hint {
  position: absolute;
  right: 14px;
  bottom: 10px;
  color: inherit;
  font-size: 0.68rem;
  letter-spacing: 0.04em;
  opacity: 0.72;
}

.editor-preview.ink-dark strong {
  text-shadow: none;
}

.editor-preview.ink-dark .editor-preview-glow {
  border-color: rgba(255, 255, 255, 0.22);
}

.editor-fields {
  padding-top: 17px;
}

.form-field {
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.form-field label {
  margin-bottom: 6px;
  color: var(--color-text);
  font-size: 0.82rem;
  font-weight: 700;
}

.required-mark {
  color: #ef4444;
}

.form-row,
.color-fields {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 14px;
}

.form-row {
  margin-top: 14px;
}

.color-fields {
  margin-top: 15px;
}

.form-field .input {
  min-height: 42px;
  font-size: 0.86rem;
}

.emoji-input {
  font-family: 'Segoe UI Emoji', 'Apple Color Emoji', 'Noto Color Emoji', sans-serif;
  font-size: 1.08rem !important;
}

.form-hint,
.form-error {
  margin-top: 5px;
  font-size: 0.72rem;
  line-height: 1.55;
}

.form-hint {
  color: var(--color-text-muted);
}

.form-error {
  color: #dc2626;
}

.name-guide {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
  margin-top: 5px;
  color: var(--color-text-muted);
  font-size: 0.72rem;
  line-height: 1.55;
}

.name-feedback {
  min-width: 0;
}

.name-length {
  flex-shrink: 0;
  padding: 1px 6px;
  border-radius: 999px;
  background: #f1f5f9;
  color: var(--color-text-secondary);
  font-size: 0.66rem;
  font-weight: 700;
  white-space: nowrap;
}

.name-guide.tone-good .name-feedback {
  color: #047857;
}

.name-guide.tone-good .name-length {
  background: #ecfdf5;
  color: #047857;
}

.name-guide.tone-warn .name-feedback {
  color: #b45309;
}

.name-guide.tone-warn .name-length {
  background: #fef3c7;
  color: #92400e;
}

.contrast-guide {
  display: flex;
  align-items: flex-start;
  gap: 9px;
  margin-top: 14px;
  padding: 11px 12px;
  border: 1px solid #e2e8f0;
  border-radius: 12px;
  background: #f8fafc;
  color: #475569;
}

.contrast-guide.is-good {
  border-color: #a7f3d0;
  background: #ecfdf5;
  color: #065f46;
}

.contrast-guide.is-warn {
  border-color: #fde68a;
  background: #fffbeb;
  color: #92400e;
}

.contrast-guide.is-low {
  border-color: #fecaca;
  background: #fef2f2;
  color: #991b1b;
}

.contrast-guide.is-neutral {
  color: #64748b;
}

.contrast-icon {
  display: grid;
  place-items: center;
  flex-shrink: 0;
  width: 28px;
  height: 28px;
  border-radius: 9px;
  background: rgba(255, 255, 255, 0.55);
}

.contrast-copy {
  min-width: 0;
}

.contrast-copy strong {
  display: block;
  font-size: 0.78rem;
  font-weight: 800;
  line-height: 1.5;
}

.contrast-copy p {
  margin: 2px 0 0;
  color: inherit;
  font-size: 0.72rem;
  line-height: 1.6;
  opacity: 0.88;
}

.emoji-presets {
  display: flex;
  flex-wrap: wrap;
  gap: 7px;
  margin-top: 10px;
}

.emoji-choice {
  display: grid;
  place-items: center;
  width: 37px;
  height: 37px;
  border: 1px solid var(--color-border);
  border-radius: 11px;
  background: #fff;
  font-family: 'Segoe UI Emoji', 'Apple Color Emoji', 'Noto Color Emoji', sans-serif;
  font-size: 1.13rem;
  cursor: pointer;
  transition: border-color 0.16s ease, background 0.16s ease, transform 0.16s ease;
}

.emoji-choice:hover:not(:disabled) {
  border-color: #a5b4fc;
  background: #f5f3ff;
  transform: translateY(-1px);
}

.emoji-choice.active {
  border-color: var(--color-primary);
  background: var(--color-primary-soft);
  box-shadow: 0 0 0 2px rgba(79, 70, 229, 0.11);
}

.emoji-choice:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.color-control {
  display: flex;
  align-items: center;
  gap: 8px;
}

.color-native {
  width: 43px;
  height: 42px;
  flex-shrink: 0;
  padding: 3px;
  border: 1.5px solid var(--color-border);
  border-radius: 10px;
  background: #fff;
  cursor: pointer;
}

.color-native::-webkit-color-swatch-wrapper {
  padding: 0;
}

.color-native::-webkit-color-swatch {
  border: none;
  border-radius: 6px;
}

.color-native::-moz-color-swatch {
  border: none;
  border-radius: 6px;
}

.color-text {
  flex: 1;
  min-width: 0;
  font-family: Consolas, 'Courier New', monospace;
  text-transform: uppercase;
}

.palette-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 11px;
  margin-top: 15px;
}

.palette-label {
  color: var(--color-text-secondary);
  font-size: 0.76rem;
  font-weight: 600;
}

.palette-label small {
  margin-left: 3px;
  color: var(--color-text-muted);
  font-size: 0.68rem;
  font-weight: 500;
}

.palette-swatches {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.palette-swatch {
  width: 31px;
  height: 31px;
  padding: 0;
  border: 2px solid #fff;
  border-radius: 10px;
  box-shadow: 0 0 0 1px var(--color-border);
  cursor: pointer;
  transition: transform 0.15s ease, box-shadow 0.15s ease;
}

.palette-swatch:hover:not(:disabled) {
  transform: translateY(-2px);
}

.palette-swatch.active {
  box-shadow: 0 0 0 2px var(--color-primary), 0 0 0 4px rgba(79, 70, 229, 0.14);
}

.palette-swatch:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.editor-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin: 20px -26px 0;
  padding: 16px 26px;
  border-top: 1px solid #eef2f7;
  background: #fafbff;
}

.editor-actions .btn {
  min-width: 112px;
  gap: 6px;
}

.editor-actions .spinner {
  width: 15px;
  height: 15px;
}

.cat-modal-enter-active,
.cat-modal-leave-active {
  transition: opacity 0.2s ease;
}

.cat-modal-enter-active .cat-editor,
.cat-modal-leave-active .cat-editor {
  transition: transform 0.2s ease, opacity 0.2s ease;
}

.cat-modal-enter-from,
.cat-modal-leave-to {
  opacity: 0;
}

.cat-modal-enter-from .cat-editor,
.cat-modal-leave-to .cat-editor {
  opacity: 0;
  transform: translateY(14px) scale(0.975);
}

@media (max-width: 1050px) {
  .cat-list-row {
    grid-template-columns: 58px minmax(0, 1fr) auto auto;
  }

  .list-updated {
    display: none;
  }
}

@media (max-width: 880px) {
  .cat-hero-art {
    display: none;
  }

  .overview-grid {
    grid-template-columns: 1fr;
    gap: 10px;
    margin-top: -28px;
  }

  .overview-card {
    padding: 14px 16px;
  }
}

@media (max-width: 640px) {
  .cat-hero {
    padding: 26px 0 62px;
  }

  .cat-hero-copy > p {
    font-size: 0.86rem;
  }

  .overview-grid {
    margin-top: -38px;
  }

  .panel-head {
    padding: 18px 16px 14px;
  }

  .panel-tools {
    width: 100%;
  }

  .panel-tools .btn {
    flex: 1;
    justify-content: center;
  }

  .category-controls {
    gap: 10px;
    padding: 0 15px 16px;
  }

  .category-search {
    flex-basis: 100%;
    max-width: none;
  }

  .view-toggle {
    margin-left: auto;
  }

  .category-grid {
    grid-template-columns: minmax(0, 1fr);
    gap: 14px;
    padding: 4px 15px 20px;
  }

  .category-list {
    gap: 10px;
    padding: 4px 15px 20px;
  }

  .cat-list-row {
    grid-template-columns: 48px minmax(0, 1fr) auto;
    gap: 9px 10px;
    padding: 13px 12px;
  }

  .list-swatch {
    grid-column: 1;
    grid-row: 1;
    width: 48px;
    height: 48px;
    border-radius: 13px;
    font-size: 1.45rem;
  }

  .list-main {
    grid-column: 2 / 4;
    grid-row: 1;
  }

  .list-updated {
    display: inline-flex;
    grid-column: 2;
    grid-row: 2;
    font-size: 0.7rem;
  }

  .cat-list-row .post-count-pill {
    grid-column: 3;
    grid-row: 2;
    justify-self: end;
  }

  .list-actions {
    grid-column: 1 / -1;
    grid-row: 3;
    justify-content: flex-start;
    padding-top: 9px;
    border-top: 1px dashed var(--color-border);
  }

  .cat-list-row .delete-lock-note {
    grid-column: 1 / -1;
    grid-row: 4;
    margin-top: 0;
  }

  .list-state {
    margin: 0 15px 20px;
  }

  .cat-modal-backdrop {
    padding: 12px;
    place-items: start center;
  }

  .cat-editor {
    max-height: calc(100vh - 24px);
    border-radius: 20px;
  }

  .editor-head {
    padding: 20px 18px 15px;
  }

  .editor-form {
    padding: 15px 18px 0;
  }

  .form-row,
  .color-fields {
    gap: 10px;
  }

  .editor-actions {
    margin: 18px -18px 0;
    padding: 14px 18px;
  }

  .editor-actions .btn {
    flex: 1;
    min-width: 0;
  }

  .governance-tip {
    margin: 14px 2px 0;
    font-size: 0.75rem;
  }
}

@media (max-width: 400px) {
  .form-row,
  .color-fields {
    grid-template-columns: 1fr;
  }
}
</style>
