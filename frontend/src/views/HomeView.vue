<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AppIcon from '../components/AppIcon.vue'
import PostCard from '../components/PostCard.vue'
import SkeletonCard from '../components/SkeletonCard.vue'
import { postApi } from '../api'
import { DEFAULT_CATEGORIES, categoryEmoji } from '../utils/category'

const PAGE_SIZE = 9

const SORT_OPTIONS = [
  { value: 'latest', label: '最新', icon: 'clock' },
  { value: 'hot', label: '最热', icon: 'flame' },
  { value: 'views', label: '最多浏览', icon: 'eye' },
]

const route = useRoute()
const router = useRouter()

const categories = ref([...DEFAULT_CATEGORIES])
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
    const list = await postApi.categories({ silent: true })
    if (Array.isArray(list) && list.length) {
      const merged = list.filter((item) => typeof item === 'string' && item)
      if (!merged.includes('全部')) merged.unshift('全部')
      categories.value = merged
    }
  } catch (e) {
    // 分类接口失败时沿用内置分类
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
  if (name === currentCategory.value) return
  router.push({ path: '/', query: buildQuery({ category: name, page: 1 }) })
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

watch(
  () => [route.query.q, route.query.category, route.query.sort, route.query.page],
  () => {
    if (route.path !== '/') return
    syncFromRoute()
    loadPosts()
  },
  { immediate: true }
)

onMounted(() => {
  loadCategories()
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
            v-for="name in categories.filter((item) => item !== '全部').slice(0, 6)"
            :key="name"
            type="button"
            class="hero-quick-chip"
            :class="{ active: currentCategory === name }"
            @click="selectCategory(name)"
          >
            <span aria-hidden="true">{{ categoryEmoji(name) }}</span>
            {{ name }}
          </button>
        </div>
      </div>
    </section>

    <section ref="listAnchor" class="container browse">
      <!-- 分类筛选 -->
      <div class="category-bar" role="tablist" aria-label="按分类筛选">
        <button
          v-for="name in categories"
          :key="name"
          type="button"
          role="tab"
          class="category-chip"
          :class="{ active: currentCategory === name }"
          :aria-selected="currentCategory === name"
          @click="selectCategory(name)"
        >
          <span class="category-emoji" aria-hidden="true">{{ categoryEmoji(name) }}</span>
          <span>{{ name }}</span>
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
