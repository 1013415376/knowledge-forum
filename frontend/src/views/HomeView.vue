<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AppIcon from '../components/AppIcon.vue'
import PostCard from '../components/PostCard.vue'
import SkeletonCard from '../components/SkeletonCard.vue'
import { postApi } from '../api'
import {
  categories,
  categoryEmoji,
  categoryState,
  loadCategories as loadCategoryRegistry,
} from '../utils/category'

const PAGE_SIZE = 9
/** 分类数量超过上限时只展示常用项；多出的分类进入可搜索面板，避免筛选栏无限变长。 */
const VISIBLE_CATEGORY_LIMIT = 7
const COLLAPSED_CATEGORY_LIMIT = 6

const SORT_OPTIONS = [
  { value: 'latest', label: '最新', icon: 'clock' },
  { value: 'hot', label: '最热', icon: 'flame' },
  { value: 'views', label: '最多浏览', icon: 'eye' },
]

const route = useRoute()
const router = useRouter()

const posts = ref([])
const total = ref(0)
const pages = ref(0)
const currentPage = ref(1)
const currentSort = ref('latest')
const currentCategory = ref('全部')
const currentKeyword = ref('')
const loading = ref(true)
const errorMessage = ref('')

const keywordInput = ref('')
const listAnchor = ref(null)
const categoryFilterRef = ref(null)
const moreButtonRef = ref(null)
const moreSearchRef = ref(null)
const moreOpen = ref(false)
const moreQuery = ref('')

let requestId = 0

function asString(value) {
  if (Array.isArray(value)) return typeof value[0] === 'string' ? value[0] : ''
  return typeof value === 'string' ? value : ''
}

function parsePage(value) {
  const num = Number(asString(value))
  return Number.isInteger(num) && num >= 1 ? num : 1
}

function parseSort(value) {
  const sort = asString(value)
  return SORT_OPTIONS.some((item) => item.value === sort) ? sort : 'latest'
}

/** 构建简洁的首页 query（默认值不写入地址栏） */
function buildQuery(overrides = {}) {
  const next = {
    q: overrides.q !== undefined ? overrides.q : currentKeyword.value,
    category: overrides.category !== undefined ? overrides.category : currentCategory.value,
    sort: overrides.sort !== undefined ? overrides.sort : currentSort.value,
    page: overrides.page !== undefined ? overrides.page : 1,
  }
  const query = {}
  const q = String(next.q || '').trim()
  if (q) query.q = q
  if (next.category && next.category !== '全部') query.category = next.category
  if (next.sort && next.sort !== 'latest') query.sort = next.sort
  const page = Number(next.page) || 1
  if (page > 1) query.page = String(page)
  return query
}

function syncFromRoute() {
  const query = route.query
  currentKeyword.value = asString(query.q).trim()
  currentCategory.value = asString(query.category).trim() || '全部'
  currentSort.value = parseSort(query.sort)
  currentPage.value = parsePage(query.page)
  keywordInput.value = currentKeyword.value
}

async function loadPosts() {
  const id = ++requestId
  loading.value = true
  errorMessage.value = ''
  try {
    const params = {
      page: currentPage.value,
      size: PAGE_SIZE,
    }
    if (currentCategory.value && currentCategory.value !== '全部') {
      params.category = currentCategory.value
    }
    if (currentKeyword.value) params.keyword = currentKeyword.value
    if (currentSort.value) params.sort = currentSort.value

    const data = await postApi.list(params, { silent: true })
    if (id !== requestId) return
    const records = data && Array.isArray(data.records) ? data.records : []
    const totalCount = Number(data && data.total) || 0
    const totalPages = Number(data && data.pages) || 0
    posts.value = records
    total.value = totalCount
    pages.value = totalPages
    // 页码越界（例如手动修改地址栏）时回退到最后一页
    if (totalPages > 0 && currentPage.value > totalPages) {
      router.replace({ path: '/', query: buildQuery({ page: totalPages }) })
    }
  } catch (error) {
    if (id !== requestId) return
    posts.value = []
    total.value = 0
    pages.value = 0
    errorMessage.value = (error && error.message) || '加载失败，请稍后重试'
  } finally {
    if (id === requestId) loading.value = false
  }
}

async function loadCategories() {
  try {
    await loadCategoryRegistry()
  } catch (e) {
    // 失败原因保存在 categoryState.error，下面展示重试入口；不再退回写死的分类名单。
  }
}

function scrollToList() {
  if (listAnchor.value) {
    listAnchor.value.scrollIntoView({ behavior: 'smooth', block: 'start' })
  }
}

function submitSearch() {
  const q = keywordInput.value.trim()
  if (q === currentKeyword.value && currentPage.value === 1) return
  router.push({ path: '/', query: buildQuery({ q, page: 1 }) })
}

function selectCategory(name) {
  closeMoreMenu()
  if (name === currentCategory.value) return
  router.push({ path: '/', query: buildQuery({ category: name, page: 1 }) })
}

function closeMoreMenu(restoreFocus = false) {
  if (!moreOpen.value) return
  moreOpen.value = false
  moreQuery.value = ''
  if (restoreFocus) nextTick(() => moreButtonRef.value && moreButtonRef.value.focus())
}

function toggleMoreMenu() {
  if (moreOpen.value) {
    closeMoreMenu()
    return
  }
  moreOpen.value = true
  nextTick(() => moreSearchRef.value && moreSearchRef.value.focus())
}

function onDocumentPointerDown(event) {
  if (!moreOpen.value) return
  const root = categoryFilterRef.value
  if (root && !root.contains(event.target)) closeMoreMenu()
}

function onDocumentKeydown(event) {
  if (event.key !== 'Escape' || !moreOpen.value) return
  event.preventDefault()
  closeMoreMenu(true)
}

function selectSort(sort) {
  if (sort === currentSort.value) return
  router.push({ path: '/', query: buildQuery({ sort, page: 1 }) })
}

function goPage(page) {
  const target = Number(page)
  if (!Number.isInteger(target) || target < 1 || target > pages.value || target === currentPage.value) return
  router.push({ path: '/', query: buildQuery({ page: target }) })
  scrollToList()
}

function clearKeyword() {
  keywordInput.value = ''
  if (!currentKeyword.value) return
  router.push({ path: '/', query: buildQuery({ q: '', page: 1 }) })
}

function clearFilters() {
  keywordInput.value = ''
  router.push({ path: '/', query: {} })
}

/** 生成分页按钮：1 … 4 5 6 … 20 */
const pageItems = computed(() => {
  const totalPages = pages.value
  const current = currentPage.value
  if (totalPages <= 7) {
    return Array.from({ length: totalPages }, (_, index) => index + 1)
  }
  const items = [1]
  const start = Math.max(2, current - 1)
  const end = Math.min(totalPages - 1, current + 1)
  if (start > 2) items.push('prev-ellipsis')
  for (let i = start; i <= end; i += 1) items.push(i)
  if (end < totalPages - 1) items.push('next-ellipsis')
  items.push(totalPages)
  return items
})

const hasActiveFilter = computed(
  () => Boolean(currentKeyword.value) || currentCategory.value !== '全部' || currentSort.value !== 'latest'
)

const resultSummary = computed(() => {
  const label = currentCategory.value === '全部' ? '全部帖子' : `${categoryEmoji(currentCategory.value)} ${currentCategory.value}`
  return label
})

const persistentCategories = computed(() => categories.value.filter((item) => !item.isAll))

/**
 * 分类较多时只保留前六个位置，并把当前选中的长尾分类换入这一行。
 * 这样当前筛选始终可见，「更多分类」旁的数量也准确代表未直接展示的分类数。
 */
const visibleCategories = computed(() => {
  const list = persistentCategories.value
  const allItem = categories.value.find((item) => item.isAll)
  if (list.length <= VISIBLE_CATEGORY_LIMIT) return categories.value
  const visible = list.slice(0, COLLAPSED_CATEGORY_LIMIT)
  const selected = list.find((item) => item.name === currentCategory.value)
  if (selected && !visible.some((item) => item.name === selected.name)) {
    visible.splice(visible.length - 1, 1, selected)
  }
  return allItem ? [allItem, ...visible] : visible
})

const hiddenCategoryCount = computed(
  () => persistentCategories.value.length - visibleCategories.value.filter((item) => !item.isAll).length
)

const hasMoreCategories = computed(() => hiddenCategoryCount.value > 0)

const searchedCategories = computed(() => {
  const keyword = moreQuery.value.trim().toLowerCase()
  if (!keyword) return persistentCategories.value
  return persistentCategories.value.filter((item) =>
    `${item.name} ${item.emoji}`.toLowerCase().includes(keyword)
  )
})

watch(
  () => [route.query.q, route.query.category, route.query.sort, route.query.page],
  () => {
    if (route.path !== '/') return
    closeMoreMenu()
    syncFromRoute()
    loadPosts()
  },
  { immediate: true }
)

onMounted(() => {
  loadCategories()
  document.addEventListener('pointerdown', onDocumentPointerDown)
  document.addEventListener('keydown', onDocumentKeydown)
})

onBeforeUnmount(() => {
  document.removeEventListener('pointerdown', onDocumentPointerDown)
  document.removeEventListener('keydown', onDocumentKeydown)
})
</script>

<template>
  <div class="home">
    <!-- 渐变 Hero -->
    <section class="hero">
      <div class="hero-decor hero-decor-a" aria-hidden="true"></div>
      <div class="hero-decor hero-decor-b" aria-hidden="true"></div>
      <div class="hero-grid-bg" aria-hidden="true"></div>
      <div class="container hero-inner">
        <span class="hero-badge">
          <AppIcon name="sparkles" :size="14" />
          知享 · 知识分享论坛
        </span>
        <h1 class="hero-title">
          分享知识，<span class="hero-highlight">连接思考</span>
        </h1>
        <p class="hero-subtitle">
          技术笔记、实战经验、学习心得——在这里记录每一次思考，也遇见同路的伙伴。
        </p>

        <form class="hero-search" role="search" @submit.prevent="submitSearch">
          <AppIcon name="search" :size="19" class="hero-search-icon" />
          <input
            v-model="keywordInput"
            type="search"
            class="hero-search-input"
            placeholder="搜索标题、摘要或正文内容…"
            aria-label="搜索帖子"
            maxlength="60"
          />
          <button v-if="keywordInput" type="button" class="hero-search-clear" aria-label="清空搜索词" @click="clearKeyword">
            <AppIcon name="close" :size="15" />
          </button>
          <button type="submit" class="btn btn-primary hero-search-btn">
            <AppIcon name="search" :size="16" />
            <span>搜索</span>
          </button>
        </form>

        <div class="hero-quick">
          <span class="hero-quick-label">热门领域</span>
          <button
            v-for="item in categories.filter((entry) => !entry.isAll).slice(0, 6)"
            :key="item.id"
            type="button"
            class="hero-quick-chip"
            :class="{ active: currentCategory === item.name }"
            @click="selectCategory(item.name)"
          >
            <span aria-hidden="true">{{ item.emoji }}</span>
            <span class="hero-quick-name" :title="item.name">{{ item.name }}</span>
          </button>
        </div>
      </div>
    </section>

    <section ref="listAnchor" class="container browse">
      <!-- 分类筛选：常用项直出，长尾分类进入可搜索面板 -->
      <div ref="categoryFilterRef" class="category-filter">
        <div class="category-bar" role="tablist" aria-label="按分类筛选">
          <button
            v-for="item in visibleCategories"
            :key="item.id"
            type="button"
            role="tab"
            class="category-chip"
            :class="{ active: currentCategory === item.name }"
            :aria-selected="currentCategory === item.name"
            :title="item.name"
            @click="selectCategory(item.name)"
          >
            <span class="category-emoji" aria-hidden="true">{{ item.emoji }}</span>
            <span class="category-chip-name">{{ item.name }}</span>
          </button>
          <button
            v-if="hasMoreCategories"
            ref="moreButtonRef"
            type="button"
            class="category-chip category-more-trigger"
            :class="{ 'is-open': moreOpen }"
            aria-haspopup="dialog"
            :aria-expanded="moreOpen"
            aria-controls="category-more-panel"
            @click="toggleMoreMenu"
          >
            <AppIcon name="grid" :size="15" />
            <span>更多分类</span>
            <span class="category-more-count">{{ hiddenCategoryCount }}</span>
            <AppIcon name="chevron-down" :size="14" class="category-more-chevron" />
          </button>
        </div>

        <Transition name="category-pop">
          <section
            v-if="moreOpen"
            id="category-more-panel"
            class="category-more-panel"
            role="dialog"
            aria-modal="false"
            aria-label="全部分类"
          >
            <header class="category-more-head">
              <div>
                <span class="category-more-eyebrow">分类导航</span>
                <h3>全部分类</h3>
              </div>
              <button type="button" class="category-more-close" aria-label="关闭分类面板" @click="closeMoreMenu(true)">
                <AppIcon name="close" :size="16" />
              </button>
            </header>
            <div class="category-more-search">
              <AppIcon name="search" :size="16" />
              <input
                ref="moreSearchRef"
                v-model="moreQuery"
                type="search"
                placeholder="搜索分类名称或 emoji…"
                aria-label="搜索分类"
                autocomplete="off"
                maxlength="30"
              />
              <button
                v-if="moreQuery"
                type="button"
                class="category-more-clear"
                aria-label="清空分类搜索"
                @click="moreQuery = ''; moreSearchRef && moreSearchRef.focus()"
              >
                <AppIcon name="close" :size="14" />
              </button>
            </div>
            <div v-if="searchedCategories.length" class="category-more-grid">
              <button
                v-for="item in searchedCategories"
                :key="item.id"
                type="button"
                class="category-more-option"
                :class="{ active: currentCategory === item.name }"
                :style="currentCategory === item.name ? { background: item.gradient, color: item.ink } : undefined"
                :aria-pressed="currentCategory === item.name"
                :title="item.name"
                @click="selectCategory(item.name)"
              >
                <span class="category-more-emoji" aria-hidden="true">{{ item.emoji }}</span>
                <span class="category-more-name">{{ item.name }}</span>
                <AppIcon v-if="currentCategory === item.name" name="check" :size="15" />
              </button>
            </div>
            <div v-else class="category-more-empty">
              <span class="category-more-empty-icon" aria-hidden="true">🔎</span>
              <p>没有找到“{{ moreQuery.trim() }}”相关的分类</p>
              <button type="button" @click="moreQuery = ''; moreSearchRef && moreSearchRef.focus()">查看全部分类</button>
            </div>
            <footer class="category-more-foot">
              <AppIcon name="info" :size="14" />
              共 {{ persistentCategories.length }} 个领域，按后台排序展示
            </footer>
          </section>
        </Transition>
      </div>
      <div v-if="categoryState.error" class="category-load-alert" role="status">
        <AppIcon name="alert-circle" :size="15" />
        <span>分类暂时加载失败，当前仅显示全部帖子。</span>
        <button type="button" class="category-retry" :disabled="categoryState.loading" @click="loadCategories">
          {{ categoryState.loading ? '重试中…' : '重新加载' }}
        </button>
      </div>

      <!-- 结果工具栏 -->
      <div class="toolbar">
        <div class="toolbar-info">
          <h2 class="toolbar-title">{{ resultSummary }}</h2>
          <span class="toolbar-count">
            <template v-if="loading">正在加载…</template>
            <template v-else>共 {{ total }} 篇分享</template>
          </span>
          <span v-if="currentKeyword" class="keyword-pill">
            关键词：{{ currentKeyword }}
            <button type="button" class="keyword-remove" aria-label="清除关键词" @click="clearKeyword">
              <AppIcon name="close" :size="12" />
            </button>
          </span>
        </div>
        <div class="sort-group" role="group" aria-label="排序方式">
          <button
            v-for="option in SORT_OPTIONS"
            :key="option.value"
            type="button"
            class="sort-btn"
            :class="{ active: currentSort === option.value }"
            :aria-pressed="currentSort === option.value"
            @click="selectSort(option.value)"
          >
            <AppIcon :name="option.icon" :size="15" />
            <span>{{ option.label }}</span>
          </button>
        </div>
      </div>

      <!-- 加载骨架 -->
      <div v-if="loading" class="post-grid" aria-hidden="true">
        <SkeletonCard v-for="index in PAGE_SIZE" :key="`skeleton-${index}`" />
      </div>

      <!-- 错误状态 -->
      <div v-else-if="errorMessage" class="state-box card">
        <span class="state-emoji">😵</span>
        <h3>内容加载失败</h3>
        <p>{{ errorMessage }}</p>
        <div class="state-actions">
          <button type="button" class="btn btn-primary" @click="loadPosts">
            <AppIcon name="sparkles" :size="16" />
            重新加载
          </button>
        </div>
      </div>

      <!-- 空状态 -->
      <div v-else-if="posts.length === 0" class="state-box card">
        <span class="state-emoji">{{ currentKeyword ? '🔍' : '🌱' }}</span>
        <h3>{{ currentKeyword ? '没有找到相关的帖子' : '这里还是一片知识荒原' }}</h3>
        <p v-if="currentKeyword">
          没有找到包含「{{ currentKeyword }}」的内容，换个关键词试试，或者清除筛选看看全部帖子。
        </p>
        <p v-else>
          还没有人分享内容，成为第一个点亮这里的人吧。
        </p>
        <div class="state-actions">
          <button v-if="hasActiveFilter" type="button" class="btn btn-outline" @click="clearFilters">
            查看全部帖子
          </button>
          <RouterLink to="/editor" class="btn btn-primary">
            <AppIcon name="plus" :size="16" />
            发布第一篇帖子
          </RouterLink>
        </div>
      </div>

      <!-- 帖子网格 -->
      <template v-else>
        <TransitionGroup name="post-grid" tag="div" class="post-grid">
          <PostCard v-for="post in posts" :key="post.id" :post="post" />
        </TransitionGroup>

        <!-- 分页 -->
        <nav v-if="pages > 1" class="pagination" aria-label="分页导航">
          <button
            type="button"
            class="page-btn page-arrow"
            :disabled="currentPage <= 1"
            aria-label="上一页"
            @click="goPage(currentPage - 1)"
          >
            <AppIcon name="chevron-left" :size="17" />
          </button>
          <template v-for="item in pageItems" :key="item">
            <span v-if="typeof item === 'string'" class="page-ellipsis" aria-hidden="true">…</span>
            <button
              v-else
              type="button"
              class="page-btn"
              :class="{ active: item === currentPage }"
              :aria-current="item === currentPage ? 'page' : undefined"
              @click="goPage(item)"
            >
              {{ item }}
            </button>
          </template>
          <button
            type="button"
            class="page-btn page-arrow"
            :disabled="currentPage >= pages"
            aria-label="下一页"
            @click="goPage(currentPage + 1)"
          >
            <AppIcon name="chevron-right" :size="17" />
          </button>
          <span class="page-info">第 {{ currentPage }} / {{ pages }} 页</span>
        </nav>
      </template>
    </section>
  </div>
</template>

<style scoped>
.home {
  padding-bottom: 30px;
}

/* ---------------- Hero ---------------- */
.hero {
  position: relative;
  overflow: hidden;
  padding: 54px 0 46px;
  background: linear-gradient(135deg, #4338ca 0%, #5b21b6 48%, #7c3aed 100%);
  color: #fff;
}

.hero-grid-bg {
  position: absolute;
  inset: 0;
  background-image: linear-gradient(rgba(255, 255, 255, 0.06) 1px, transparent 1px),
    linear-gradient(90deg, rgba(255, 255, 255, 0.06) 1px, transparent 1px);
  background-size: 44px 44px;
  mask-image: radial-gradient(ellipse at 50% 10%, #000 20%, transparent 80%);
  -webkit-mask-image: radial-gradient(ellipse at 50% 10%, #000 20%, transparent 80%);
  pointer-events: none;
}

.hero-decor {
  position: absolute;
  border-radius: 50%;
  pointer-events: none;
}

.hero-decor-a {
  top: -130px;
  right: -80px;
  width: 380px;
  height: 380px;
  background: radial-gradient(circle at 35% 35%, rgba(56, 189, 248, 0.4), transparent 66%);
}

.hero-decor-b {
  bottom: -180px;
  left: -100px;
  width: 420px;
  height: 420px;
  background: radial-gradient(circle at 60% 40%, rgba(244, 114, 182, 0.35), transparent 68%);
}

.hero-inner {
  position: relative;
  z-index: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  text-align: center;
}

.hero-badge {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 6px 14px;
  border: 1px solid rgba(255, 255, 255, 0.24);
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.12);
  color: rgba(255, 255, 255, 0.94);
  font-size: 0.8rem;
  font-weight: 600;
  letter-spacing: 0.04em;
  backdrop-filter: blur(6px);
}

.hero-title {
  margin-top: 18px;
  color: #fff;
  font-size: clamp(1.9rem, 4.4vw, 3rem);
  font-weight: 800;
  letter-spacing: 0.03em;
  line-height: 1.25;
  text-shadow: 0 8px 26px rgba(15, 23, 42, 0.28);
}

.hero-highlight {
  background: linear-gradient(100deg, #fde68a 0%, #fca5a5 45%, #c4b5fd 100%);
  -webkit-background-clip: text;
  background-clip: text;
  color: transparent;
}

.hero-subtitle {
  max-width: 560px;
  margin-top: 14px;
  color: rgba(255, 255, 255, 0.84);
  font-size: 0.98rem;
  line-height: 1.8;
}

.hero-search {
  position: relative;
  display: flex;
  align-items: center;
  gap: 6px;
  width: 100%;
  max-width: 600px;
  margin-top: 26px;
  padding: 6px 6px 6px 18px;
  border: 1px solid rgba(255, 255, 255, 0.45);
  border-radius: 18px;
  background: rgba(255, 255, 255, 0.97);
  box-shadow: 0 18px 40px rgba(15, 23, 42, 0.25);
}

.hero-search-icon {
  flex-shrink: 0;
  color: #8b5cf6;
}

.hero-search-input {
  flex: 1;
  min-width: 0;
  height: 44px;
  border: none;
  background: transparent;
  color: var(--color-text);
  font-size: 0.98rem;
}

.hero-search-input:focus {
  outline: none;
}

.hero-search-input::placeholder {
  color: #94a3b8;
}

.hero-search-clear {
  display: inline-grid;
  place-items: center;
  flex-shrink: 0;
  width: 28px;
  height: 28px;
  border: none;
  border-radius: 50%;
  background: #eef2f7;
  color: #64748b;
}

.hero-search-clear:hover {
  background: #e2e8f0;
  color: #334155;
}

.hero-search-btn {
  flex-shrink: 0;
  height: 44px;
  padding: 0 20px;
  border-radius: 13px;
}

.hero-quick {
  display: flex;
  align-items: center;
  justify-content: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 20px;
}

.hero-quick-label {
  color: rgba(255, 255, 255, 0.7);
  font-size: 0.8rem;
  margin-right: 2px;
}

.hero-quick-chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 5px 12px;
  border: 1px solid rgba(255, 255, 255, 0.22);
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.1);
  color: rgba(255, 255, 255, 0.92);
  font-size: 0.79rem;
  font-weight: 500;
  transition: background-color var(--transition), border-color var(--transition), transform var(--transition);
}

.hero-quick-chip:hover {
  background: rgba(255, 255, 255, 0.22);
  transform: translateY(-1px);
}

.hero-quick-chip.active {
  border-color: transparent;
  background: #fff;
  color: var(--color-primary-dark);
  font-weight: 700;
}

/* ---------------- 列表区 ---------------- */
.browse {
  padding-top: 26px;
  scroll-margin-top: 84px;
}

.category-bar {
  display: flex;
  gap: 9px;
  overflow-x: auto;
  padding: 4px 2px 10px;
  scrollbar-width: none;
}

.category-bar::-webkit-scrollbar {
  display: none;
}

.category-chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  flex-shrink: 0;
  padding: 8px 15px;
  border: 1px solid var(--color-border);
  border-radius: 999px;
  background: #fff;
  color: var(--color-text-secondary);
  font-size: 0.86rem;
  font-weight: 600;
  white-space: nowrap;
  box-shadow: var(--shadow-xs);
  transition: color var(--transition), background-color var(--transition),
    border-color var(--transition), box-shadow var(--transition), transform var(--transition);
}

.category-chip:hover {
  color: var(--color-primary);
  border-color: #c7d2fe;
  transform: translateY(-1px);
}

.category-chip.active {
  border-color: transparent;
  background: var(--gradient-brand);
  color: #fff;
  box-shadow: 0 8px 18px rgba(79, 70, 229, 0.26);
}

.category-emoji {
  font-size: 0.95rem;
  line-height: 1;
}

.hero-quick-name {
  display: inline-block;
  max-width: 8.5em;
  overflow: hidden;
  text-overflow: ellipsis;
  vertical-align: bottom;
}

.category-filter {
  position: relative;
}

.category-chip-name {
  display: inline-block;
  max-width: 8em;
  overflow: hidden;
  text-overflow: ellipsis;
  vertical-align: bottom;
}

.category-more-trigger {
  border-style: dashed;
  border-color: #c7d2fe;
  background: #f5f3ff;
  color: var(--color-primary-dark);
}

.category-more-trigger:hover,
.category-more-trigger.is-open {
  border-color: transparent;
  border-style: solid;
  background: var(--gradient-brand);
  color: #fff;
}

.category-more-count {
  display: inline-grid;
  place-items: center;
  min-width: 20px;
  height: 20px;
  padding: 0 5px;
  border-radius: 999px;
  background: #ede9fe;
  color: var(--color-primary-dark);
  font-size: 0.7rem;
  font-weight: 800;
  line-height: 1;
}

.category-more-trigger:hover .category-more-count,
.category-more-trigger.is-open .category-more-count {
  background: rgba(255, 255, 255, 0.22);
  color: #fff;
}

.category-more-chevron {
  transition: transform var(--transition);
}

.category-more-trigger.is-open .category-more-chevron {
  transform: rotate(180deg);
}

.category-more-panel {
  position: absolute;
  z-index: 30;
  top: calc(100% + 6px);
  left: 2px;
  width: min(560px, calc(100vw - 32px));
  padding: 20px;
  border: 1px solid #e7e9f5;
  border-radius: 20px;
  background: #fff;
  box-shadow: 0 24px 56px rgba(49, 46, 129, 0.2), 0 6px 16px rgba(30, 41, 59, 0.08);
}

.category-more-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
}

.category-more-eyebrow {
  display: block;
  color: var(--color-primary);
  font-size: 0.68rem;
  font-weight: 800;
  letter-spacing: 0.14em;
}

.category-more-head h3 {
  margin: 4px 0 0;
  color: var(--color-text);
  font-size: 1.08rem;
  font-weight: 800;
}

.category-more-close,
.category-more-clear {
  display: grid;
  place-items: center;
  flex-shrink: 0;
  border: none;
  background: #f8fafc;
  color: var(--color-text-muted);
  transition: background-color var(--transition), color var(--transition);
}

.category-more-close {
  width: 32px;
  height: 32px;
  border-radius: 10px;
}

.category-more-close:hover,
.category-more-clear:hover {
  background: #eef2ff;
  color: var(--color-primary);
}

.category-more-search {
  display: flex;
  align-items: center;
  gap: 8px;
  height: 44px;
  margin-top: 14px;
  padding: 0 8px 0 12px;
  border: 1px solid var(--color-border);
  border-radius: 12px;
  background: #f8fafc;
  color: var(--color-text-muted);
  transition: border-color var(--transition), box-shadow var(--transition), background-color var(--transition);
}

.category-more-search:focus-within {
  border-color: #a5b4fc;
  background: #fff;
  box-shadow: 0 0 0 3px rgba(99, 102, 241, 0.12);
}

.category-more-search input {
  flex: 1;
  min-width: 0;
  border: none;
  outline: none;
  background: transparent;
  color: var(--color-text);
  font: inherit;
  font-size: 0.86rem;
}

.category-more-search input::-webkit-search-cancel-button {
  display: none;
}

.category-more-clear {
  width: 28px;
  height: 28px;
  border-radius: 8px;
}

.category-more-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
  max-height: 260px;
  margin-top: 12px;
  padding: 2px;
  overflow-y: auto;
}

.category-more-option {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  padding: 10px 11px;
  border: 1px solid #eef2f7;
  border-radius: 12px;
  background: #f8fafc;
  color: #475569;
  font: inherit;
  font-size: 0.84rem;
  font-weight: 650;
  text-align: left;
  transition: border-color var(--transition), background-color var(--transition),
    box-shadow var(--transition), transform var(--transition);
}

.category-more-option:hover {
  border-color: #c7d2fe;
  background: #eef2ff;
  transform: translateY(-1px);
}

.category-more-option.active {
  border-color: transparent;
  box-shadow: 0 6px 14px rgba(79, 70, 229, 0.2);
}

.category-more-emoji {
  flex-shrink: 0;
  font-size: 1.06rem;
  line-height: 1;
}

.category-more-name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.category-more-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
  padding: 26px 12px 20px;
  color: var(--color-text-muted);
  text-align: center;
}

.category-more-empty-icon {
  font-size: 1.7rem;
}

.category-more-empty p {
  max-width: 100%;
  margin: 0;
  overflow-wrap: anywhere;
  font-size: 0.86rem;
}

.category-more-empty button {
  margin-top: 6px;
  padding: 6px 12px;
  border: 1px solid #dbe1ff;
  border-radius: 999px;
  background: #f5f3ff;
  color: var(--color-primary-dark);
  font: inherit;
  font-size: 0.78rem;
  font-weight: 700;
}

.category-more-foot {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-top: 12px;
  padding-top: 12px;
  border-top: 1px dashed #e7e9f5;
  color: var(--color-text-muted);
  font-size: 0.76rem;
}

.category-pop-enter-active,
.category-pop-leave-active {
  transition: opacity 0.16s ease, transform 0.16s ease;
  transform-origin: top left;
}

.category-pop-enter-from,
.category-pop-leave-to {
  opacity: 0;
  transform: translateY(-6px) scale(0.985);
}

.category-load-alert {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  width: fit-content;
  margin: -2px 0 8px;
  padding: 8px 12px;
  border: 1px solid #fde68a;
  border-radius: 12px;
  background: #fffbeb;
  color: #92400e;
  font-size: 0.82rem;
}

.category-retry {
  border: none;
  padding: 0;
  background: transparent;
  color: #b45309;
  font: inherit;
  font-weight: 700;
  text-decoration: underline;
  text-underline-offset: 3px;
}

.category-retry:disabled {
  opacity: 0.6;
}

.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  flex-wrap: wrap;
  margin: 10px 0 18px;
  padding: 12px 16px;
  border: 1px solid rgba(226, 232, 240, 0.85);
  border-radius: 16px;
  background: rgba(255, 255, 255, 0.78);
  backdrop-filter: blur(8px);
}

.toolbar-info {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  min-width: 0;
}

.toolbar-title {
  font-size: 1.02rem;
  font-weight: 800;
}

.toolbar-count {
  color: var(--color-text-muted);
  font-size: 0.8rem;
  white-space: nowrap;
}

.keyword-pill {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  padding: 3px 5px 3px 10px;
  border-radius: 999px;
  background: var(--color-primary-soft);
  color: var(--color-primary-dark);
  font-size: 0.78rem;
  font-weight: 600;
}

.keyword-remove {
  display: inline-grid;
  place-items: center;
  width: 18px;
  height: 18px;
  border: none;
  border-radius: 50%;
  background: transparent;
  color: var(--color-primary);
}

.keyword-remove:hover {
  background: rgba(79, 70, 229, 0.15);
}

.sort-group {
  display: inline-flex;
  gap: 3px;
  padding: 3px;
  border-radius: 12px;
  background: #eef1f7;
}

.sort-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 6px 12px;
  border: none;
  border-radius: 9px;
  background: transparent;
  color: var(--color-text-secondary);
  font-size: 0.82rem;
  font-weight: 600;
  white-space: nowrap;
  transition: background-color var(--transition), color var(--transition), box-shadow var(--transition);
}

.sort-btn:hover {
  color: var(--color-primary);
}

.sort-btn.active {
  background: #fff;
  color: var(--color-primary-dark);
  box-shadow: 0 3px 10px rgba(15, 23, 42, 0.1);
}

.post-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 20px;
}

.post-grid-enter-active,
.post-grid-leave-active {
  transition: opacity 0.22s ease, transform 0.22s ease;
}

.post-grid-enter-from,
.post-grid-leave-to {
  opacity: 0;
  transform: translateY(10px);
}

/* ---------------- 分页 ---------------- */
.pagination {
  display: flex;
  align-items: center;
  justify-content: center;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 28px;
}

.page-btn {
  display: inline-grid;
  place-items: center;
  min-width: 38px;
  height: 38px;
  padding: 0 11px;
  border: 1px solid var(--color-border);
  border-radius: 11px;
  background: #fff;
  color: var(--color-text-secondary);
  font-size: 0.87rem;
  font-weight: 600;
  box-shadow: var(--shadow-xs);
  transition: color var(--transition), background-color var(--transition),
    border-color var(--transition), box-shadow var(--transition), transform var(--transition);
}

.page-btn:not(:disabled):hover {
  border-color: #c7d2fe;
  color: var(--color-primary);
  transform: translateY(-1px);
}

.page-btn.active {
  border-color: transparent;
  background: var(--gradient-brand);
  color: #fff;
  box-shadow: 0 8px 18px rgba(79, 70, 229, 0.26);
}

.page-btn:disabled {
  opacity: 0.4;
  cursor: not-allowed;
}

.page-arrow {
  padding: 0;
}

.page-ellipsis {
  padding: 0 4px;
  color: var(--color-text-muted);
  user-select: none;
}

.page-info {
  margin-left: 8px;
  color: var(--color-text-muted);
  font-size: 0.8rem;
  white-space: nowrap;
}

@media (max-width: 1000px) {
  .post-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 680px) {
  .hero {
    padding: 36px 0 32px;
  }

  .hero-subtitle {
    font-size: 0.9rem;
  }

  .hero-search {
    margin-top: 20px;
    padding: 5px 5px 5px 14px;
    border-radius: 16px;
  }

  .hero-search-btn {
    padding: 0 14px;
  }

  .hero-search-btn span {
    display: none;
  }

  .hero-quick {
    display: none;
  }

  .category-more-panel {
    left: 0;
    width: 100%;
    padding: 16px;
    border-radius: 16px;
  }

  .category-more-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .post-grid {
    grid-template-columns: minmax(0, 1fr);
    gap: 16px;
  }

  .toolbar {
    padding: 10px 12px;
    gap: 10px;
  }

  .sort-group {
    width: 100%;
  }

  .sort-btn {
    flex: 1;
    justify-content: center;
  }

  .page-info {
    width: 100%;
    margin: 4px 0 0;
    text-align: center;
  }
}
</style>
