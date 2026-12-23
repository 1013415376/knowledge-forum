<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AppIcon from '../components/AppIcon.vue'
import ConfirmModal from '../components/ConfirmModal.vue'
import UserAvatar from '../components/UserAvatar.vue'
import { adminApi } from '../api'
import { showToast } from '../store/toast'
import {
  categoryMeta,
  categoryOptions,
  loadCategories as loadCategoryRegistry,
} from '../utils/category'
import { formatCount, formatDateTime, timeAgo } from '../utils/format'

const PAGE_SIZE = 10

const STATUS_TABS = [
  { value: 'all', label: '全部', icon: 'layers' },
  { value: 'published', label: '已发布', icon: 'check-circle' },
  { value: 'pinned', label: '已置顶', icon: 'pin' },
  { value: 'hidden', label: '已下架', icon: 'eye-off' },
  { value: 'deleted', label: '回收站', icon: 'trash' },
]

const SORT_OPTIONS = [
  { value: 'latest', label: '最新发布' },
  { value: 'updated', label: '最近更新' },
  { value: 'hot', label: '互动最热' },
  { value: 'views', label: '浏览最多' },
]

const STATUS_META = {
  published: { label: '已发布', tone: 'green', icon: 'check-circle' },
  hidden: { label: '已下架', tone: 'amber', icon: 'eye-off' },
  deleted: { label: '回收站', tone: 'red', icon: 'trash' },
}

const BULK_ACTIONS = [
  { key: 'PIN', label: '置顶', icon: 'pin' },
  { key: 'UNPIN', label: '取消置顶', icon: 'pin' },
  { key: 'HIDE', label: '下架', icon: 'eye-off' },
  { key: 'UNHIDE', label: '重新上架', icon: 'eye' },
  { key: 'DELETE', label: '移入回收站', icon: 'trash' },
]

const BULK_SUCCESS_MESSAGE = {
  PIN: '已置顶',
  UNPIN: '已取消置顶',
  HIDE: '已下架',
  UNHIDE: '已重新上架',
  DELETE: '已移入回收站',
  RESTORE: '已恢复',
}

const route = useRoute()
const router = useRouter()

const stats = ref(null)
const statsError = ref('')
const posts = ref([])
const total = ref(0)
const pages = ref(0)
const loading = ref(true)
const listError = ref('')
const forbidden = ref(false)

const keywordInput = ref('')
const currentKeyword = ref('')
const currentCategory = ref('')
const currentStatus = ref('all')
const currentSort = ref('latest')
const currentPage = ref(1)

const selectedIds = ref([])
const busy = ref(false)
const busyKey = ref('')
const confirmState = ref({
  open: false,
  mode: 'single',
  postId: null,
  ids: [],
  title: '移入回收站？',
  message: '',
  text: '移入回收站',
  loading: false,
})

let requestId = 0

function asString(value) {
  if (Array.isArray(value)) return typeof value[0] === 'string' ? value[0] : ''
  return typeof value === 'string' ? value : ''
}

function parsePage(value) {
  const num = Number(asString(value))
  return Number.isInteger(num) && num >= 1 ? num : 1
}

function readStatus(value) {
  const status = asString(value)
  return STATUS_TABS.some((tab) => tab.value === status) ? status : 'all'
}

function readSort(value) {
  const sort = asString(value)
  return SORT_OPTIONS.some((item) => item.value === sort) ? sort : 'latest'
}

function syncFromRoute() {
  currentKeyword.value = asString(route.query.q).trim()
  const category = asString(route.query.category).trim()
  currentCategory.value = category && category !== '全部' ? category : ''
  currentStatus.value = readStatus(route.query.status)
  currentSort.value = readSort(route.query.sort)
  currentPage.value = parsePage(route.query.page)
  keywordInput.value = currentKeyword.value
}

function buildQuery(overrides = {}) {
  const next = {
    q: overrides.q !== undefined ? overrides.q : currentKeyword.value,
    category: overrides.category !== undefined ? overrides.category : currentCategory.value,
    status: overrides.status !== undefined ? overrides.status : currentStatus.value,
    sort: overrides.sort !== undefined ? overrides.sort : currentSort.value,
    page: overrides.page !== undefined ? overrides.page : currentPage.value,
  }
  const query = {}
  const q = String(next.q || '').trim()
  const category = String(next.category || '').trim()
  const page = Math.max(1, Number(next.page) || 1)
  if (q) query.q = q
  if (category && category !== '全部') query.category = category
  if (next.status && next.status !== 'all') query.status = next.status
  if (next.sort && next.sort !== 'latest') query.sort = next.sort
  if (page > 1) query.page = String(page)
  return query
}

function goQuery(overrides = {}) {
  router.push({ path: '/admin/posts', query: buildQuery(overrides) })
}

async function loadStats() {
  try {
    const data = await adminApi.stats()
    stats.value = data || null
    statsError.value = ''
  } catch (error) {
    if (error && error.status === 403) {
      forbidden.value = true
    } else {
      statsError.value = (error && error.message) || '概览加载失败'
    }
  }
}

async function loadCategories() {
  try {
    // 进入或重试治理台时刷新一次共享注册表，管理员在其他标签页调整分类后筛选项不会停留在旧名单。
    await loadCategoryRegistry({ force: true })
  } catch (e) {
    // 注册表保留上次成功的数据；加载失败不阻断帖子治理列表。
  }
}

async function loadPosts({ soft = false } = {}) {
  const id = ++requestId
  if (!soft) loading.value = true
  listError.value = ''
  try {
    const params = { page: currentPage.value, size: PAGE_SIZE }
    if (currentKeyword.value) params.keyword = currentKeyword.value
    if (currentCategory.value) params.category = currentCategory.value
    params.status = currentStatus.value
    params.sort = currentSort.value

    const data = await adminApi.list(params)
    if (id !== requestId) return
    const records = data && Array.isArray(data.records) ? data.records : []
    const totalCount = Number(data && data.total) || 0
    const totalPages = Number(data && data.pages) || 0
    posts.value = records
    total.value = totalCount
    pages.value = totalPages
    selectedIds.value = []
    forbidden.value = false
    // 删除最后一页的最后一条后回退到仍有数据的最后一页
    if (totalPages > 0 && currentPage.value > totalPages) {
      router.replace({ path: '/admin/posts', query: buildQuery({ page: totalPages }) })
    }
  } catch (error) {
    if (id !== requestId) return
    if (error && error.status === 403) {
      forbidden.value = true
    } else {
      listError.value = (error && error.message) || '帖子列表加载失败，请稍后重试'
      if (!soft) {
        posts.value = []
        total.value = 0
        pages.value = 0
        selectedIds.value = []
      }
    }
  } finally {
    if (id === requestId) loading.value = false
  }
}

function refreshAll(options = {}) {
  return Promise.all([loadPosts(options), loadStats()])
}

function retryAll() {
  refreshAll()
  loadCategories()
}

function applyFilters() {
  goQuery({ q: keywordInput.value.trim(), page: 1 })
}

function clearKeyword() {
  keywordInput.value = ''
  if (!currentKeyword.value) return
  goQuery({ q: '', page: 1 })
}

function selectStatus(status) {
  if (status === currentStatus.value && currentPage.value === 1) return
  goQuery({ status, page: 1 })
}

function selectCategory() {
  goQuery({ page: 1 })
}

function selectSort() {
  goQuery({ page: 1 })
}

function clearFilters() {
  keywordInput.value = ''
  router.push({ path: '/admin/posts', query: {} })
}

function goPage(page) {
  const target = Number(page)
  if (!Number.isInteger(target) || target < 1 || target > pages.value || target === currentPage.value) return
  goQuery({ page: target })
}

const hasActiveFilter = computed(
  () =>
    Boolean(currentKeyword.value) ||
    Boolean(currentCategory.value) ||
    currentStatus.value !== 'all' ||
    currentSort.value !== 'latest'
)

const pageItems = computed(() => {
  const totalPages = pages.value
  const current = currentPage.value
  if (totalPages <= 7) return Array.from({ length: totalPages }, (_, index) => index + 1)
  const items = [1]
  const start = Math.max(2, current - 1)
  const end = Math.min(totalPages - 1, current + 1)
  if (start > 2) items.push('prev-ellipsis')
  for (let i = start; i <= end; i += 1) items.push(i)
  if (end < totalPages - 1) items.push('next-ellipsis')
  items.push(totalPages)
  return items
})

const statCards = computed(() => {
  const data = stats.value || {}
  return [
    { key: 'all', label: '有效帖子', hint: '未进入回收站', icon: 'book', tone: 'indigo', value: data.total },
    { key: 'published', label: '已发布', hint: '前台可见', icon: 'check-circle', tone: 'green', value: data.published },
    { key: 'pinned', label: '已置顶', hint: '列表优先展示', icon: 'pin', tone: 'amber', value: data.pinned },
    { key: 'hidden', label: '已下架', hint: '仅管理员可见', icon: 'eye-off', tone: 'slate', value: data.hidden },
    { key: 'deleted', label: '回收站', hint: '逻辑删除可恢复', icon: 'trash', tone: 'rose', value: data.deleted },
  ]
})

const selectedPosts = computed(() => posts.value.filter((post) => selectedIds.value.includes(post.id)))
const selectedCount = computed(() => selectedPosts.value.length)
const selectedMode = computed(() => {
  if (!selectedCount.value) return 'none'
  const deleted = selectedPosts.value.filter((post) => post.status === 'deleted').length
  if (deleted === selectedCount.value) return 'deleted'
  if (deleted > 0) return 'mixed'
  return 'active'
})
const allSelected = computed(() => posts.value.length > 0 && selectedCount.value === posts.value.length)

function toggleSelectAll(event) {
  selectedIds.value = event.target.checked ? posts.value.map((post) => post.id) : []
}

function postStatus(post) {
  return STATUS_META[post.status] || STATUS_META.published
}

function authorName(post) {
  const author = post.author || {}
  return author.nickname || author.username || '未知用户'
}

function statValue(value) {
  return value === undefined || value === null ? '—' : formatCount(value)
}

async function runAction(key, action, successMessage) {
  if (busy.value) return false
  busy.value = true
  busyKey.value = key
  try {
    await action()
    showToast(successMessage, 'success')
    await refreshAll({ soft: true })
    return true
  } catch (error) {
    if (error && error.status === 403) forbidden.value = true
    showToast((error && error.message) || '操作失败，请稍后重试', 'error')
    return false
  } finally {
    busy.value = false
    busyKey.value = ''
  }
}

function setFlag(post, field, value) {
  const payload = { [field]: value }
  const message =
    field === 'pinned'
      ? value
        ? '已置顶该帖子'
        : '已取消置顶'
      : value
        ? '帖子已下架，前台不再展示'
        : '帖子已重新上架'
  return runAction(`flag-${field}-${post.id}`, () => adminApi.updateFlags(post.id, payload), message)
}

function restorePost(post) {
  const message = post.hidden ? '帖子已恢复，仍保持下架状态' : '帖子已恢复并重新上架'
  return runAction(`restore-${post.id}`, () => adminApi.restore(post.id), message)
}

function requestDelete(post) {
  confirmState.value = {
    open: true,
    mode: 'single',
    postId: post.id,
    ids: [post.id],
    title: '移入回收站？',
    message: `《${post.title}》将从前台移除并进入回收站，之后可以随时恢复。若原为已下架状态，恢复后仍保持下架。`,
    text: '移入回收站',
    loading: false,
  }
}

function requestBulkDelete() {
  const ids = selectedPosts.value.map((post) => post.id)
  if (!ids.length) return
  confirmState.value = {
    open: true,
    mode: 'batch',
    postId: null,
    ids,
    title: `移入回收站（${ids.length} 篇）？`,
    message: '这些帖子将从前台移除并进入回收站，之后可以逐篇或批量恢复；原有的下架状态会被保留。',
    text: '全部移入回收站',
    loading: false,
  }
}

function closeConfirm() {
  if (confirmState.value.loading) return
  confirmState.value.open = false
}

async function confirmBulkDelete() {
  if (confirmState.value.loading) return
  confirmState.value.loading = true
  try {
    if (confirmState.value.mode === 'single') {
      await adminApi.remove(confirmState.value.postId)
      showToast('帖子已移入回收站', 'success')
    } else {
      await adminApi.batch(confirmState.value.ids, 'DELETE')
      showToast(`已将 ${confirmState.value.ids.length} 篇帖子移入回收站`, 'success')
    }
    confirmState.value.open = false
    await refreshAll({ soft: true })
  } catch (error) {
    if (error && error.status === 403) forbidden.value = true
    showToast((error && error.message) || '移入回收站失败，请稍后重试', 'error')
  } finally {
    confirmState.value.loading = false
  }
}

function runBulk(action) {
  const ids = selectedPosts.value.map((post) => post.id)
  if (!ids.length || busy.value) return
  if (action === 'DELETE') {
    requestBulkDelete()
    return
  }
  if (action === 'RESTORE') {
    runAction('bulk-RESTORE', () => adminApi.batch(ids, 'RESTORE'), `已恢复 ${ids.length} 篇帖子（原下架状态会保留）`)
    return
  }
  runAction(`bulk-${action}`, () => adminApi.batch(ids, action), `已${BULK_SUCCESS_MESSAGE[action]} ${ids.length} 篇帖子`)
}

watch(
  () => route.query,
  () => {
    if (route.name !== 'admin-posts') return
    syncFromRoute()
    loadPosts()
  },
  { immediate: true }
)

onMounted(() => {
  loadStats()
  loadCategories()
})
</script>

<template>
  <div class="admin-page">
    <section class="admin-hero">
      <div class="admin-hero-orb orb-one" aria-hidden="true"></div>
      <div class="admin-hero-orb orb-two" aria-hidden="true"></div>
      <div class="container admin-hero-inner">
        <div class="admin-hero-copy">
          <span class="admin-eyebrow">
            <AppIcon name="shield" :size="15" />
            管理员工作台
          </span>
          <h1>帖子管理</h1>
          <p>快速检索、置顶优质帖子、下架不合适内容、恢复误删内容——常用治理动作都在这里。</p>
        </div>
        <div class="admin-hero-insights" aria-label="社区互动累计">
          <div class="insight-item">
            <span class="insight-icon"><AppIcon name="eye" :size="17" /></span>
            <div>
              <strong>{{ statValue(stats && stats.totalViews) }}</strong>
              <span>累计浏览</span>
            </div>
          </div>
          <div class="insight-item">
            <span class="insight-icon"><AppIcon name="heart" :size="17" /></span>
            <div>
              <strong>{{ statValue(stats && stats.totalLikes) }}</strong>
              <span>累计点赞</span>
            </div>
          </div>
          <div class="insight-item">
            <span class="insight-icon"><AppIcon name="comment" :size="17" /></span>
            <div>
              <strong>{{ statValue(stats && stats.totalComments) }}</strong>
              <span>累计评论</span>
            </div>
          </div>
        </div>
      </div>
    </section>

    <div class="container admin-body">
      <div v-if="forbidden" class="admin-panel denied-panel">
        <div class="state-box">
          <div class="state-emoji" aria-hidden="true">🔒</div>
          <h2>需要管理员权限</h2>
          <p>当前账号没有帖子治理权限。后台每次请求都会重新校验角色，如需访问请联系管理员授予 ROLE_ADMIN。</p>
          <div class="state-actions">
            <RouterLink to="/" class="btn btn-primary">
              <AppIcon name="home" :size="16" />
              返回首页
            </RouterLink>
          </div>
        </div>
      </div>

      <template v-else>
        <div class="stats-grid" aria-label="帖子概览">
          <button
            v-for="card in statCards"
            :key="card.key"
            type="button"
            class="stat-card"
            :class="[`tone-${card.tone}`, { active: currentStatus === card.key }]"
            :aria-pressed="currentStatus === card.key"
            @click="selectStatus(card.key)"
          >
            <span class="stat-icon"><AppIcon :name="card.icon" :size="21" /></span>
            <span class="stat-copy">
              <span class="stat-label">{{ card.label }}</span>
              <strong class="stat-number">{{ card.value ?? '—' }}</strong>
              <span class="stat-hint">{{ card.hint }}</span>
            </span>
            <span class="stat-arrow" aria-hidden="true"><AppIcon name="arrow-right" :size="15" /></span>
          </button>
        </div>
        <p v-if="statsError" class="stats-error">
          <AppIcon name="alert-circle" :size="14" />
          概览暂时加载失败：{{ statsError }}
          <button type="button" class="text-btn" @click="loadStats">重试</button>
        </p>

        <section class="admin-panel list-panel">
          <div class="panel-head">
            <div class="panel-title">
              <span class="panel-title-icon"><AppIcon name="layers" :size="19" /></span>
              <div>
                <h2>帖子列表</h2>
                <p>共找到 <strong>{{ total }}</strong> 篇符合条件的帖子</p>
              </div>
            </div>
            <div class="panel-head-actions">
              <RouterLink to="/admin/categories" class="btn btn-primary btn-sm manage-category-btn">
                <AppIcon name="tag" :size="15" />
                分类管理
              </RouterLink>
              <button type="button" class="btn btn-outline btn-sm refresh-btn" :disabled="loading || busy" @click="refreshAll()">
                <span v-if="loading" class="spinner"></span>
                <AppIcon v-else name="restore" :size="15" />
                刷新
              </button>
            </div>
          </div>

          <div class="filter-area">
            <form class="filter-form" role="search" @submit.prevent="applyFilters">
              <label class="filter-search">
                <AppIcon name="search" :size="17" class="filter-search-icon" />
                <input
                  v-model="keywordInput"
                  type="search"
                  class="input"
                  maxlength="60"
                  placeholder="搜索标题、内容或作者…"
                  aria-label="搜索帖子"
                />
                <button v-if="keywordInput" type="button" class="clear-keyword" aria-label="清空搜索词" @click="clearKeyword">
                  <AppIcon name="close" :size="14" />
                </button>
              </label>
              <select v-model="currentCategory" class="select filter-select" aria-label="按分类筛选" @change="selectCategory">
                <option value="">全部分类</option>
                <option v-for="item in categoryOptions" :key="item.name" :value="item.name">{{ item.name }}</option>
              </select>
              <select v-model="currentSort" class="select filter-select" aria-label="排序方式" @change="selectSort">
                <option v-for="item in SORT_OPTIONS" :key="item.value" :value="item.value">{{ item.label }}</option>
              </select>
              <button type="submit" class="btn btn-primary filter-submit">
                <AppIcon name="search" :size="15" />
                搜索
              </button>
              <button v-if="hasActiveFilter" type="button" class="btn btn-ghost filter-reset" @click="clearFilters">
                重置筛选
              </button>
            </form>

            <div class="status-tabs" role="tablist" aria-label="按治理状态筛选">
              <button
                v-for="tab in STATUS_TABS"
                :key="tab.value"
                type="button"
                role="tab"
                class="status-tab"
                :class="{ active: currentStatus === tab.value }"
                :aria-selected="currentStatus === tab.value"
                @click="selectStatus(tab.value)"
              >
                <AppIcon :name="tab.icon" :size="15" />
                {{ tab.label }}
              </button>
            </div>
          </div>

          <Transition name="bulk-slide">
            <div v-if="selectedCount > 0" class="bulk-bar">
              <div class="bulk-info">
                <span class="bulk-count">{{ selectedCount }}</span>
                <span>已选择</span>
                <button type="button" class="text-btn" :disabled="busy" @click="selectedIds = []">取消选择</button>
              </div>
              <div v-if="selectedMode === 'mixed'" class="bulk-mixed">
                <AppIcon name="info" :size="15" />
                回收站帖子不能与普通帖子混合批量操作，请分开选择
              </div>
              <div v-else class="bulk-actions">
                <button
                  v-if="selectedMode === 'deleted'"
                  type="button"
                  class="bulk-btn success"
                  :disabled="busy"
                  @click="runBulk('RESTORE')"
                >
                  <span v-if="busyKey === 'bulk-RESTORE'" class="spinner spinner-light"></span>
                  <AppIcon v-else name="restore" :size="15" />
                  恢复所选
                </button>
                <template v-else>
                  <button
                    v-for="action in BULK_ACTIONS"
                    :key="action.key"
                    type="button"
                    class="bulk-btn"
                    :class="{ danger: action.key === 'DELETE' }"
                    :disabled="busy"
                    @click="runBulk(action.key)"
                  >
                    <span v-if="busyKey === `bulk-${action.key}`" class="spinner spinner-xs"></span>
                    <AppIcon v-else :name="action.icon" :size="15" />
                    {{ action.label }}
                  </button>
                </template>
              </div>
            </div>
          </Transition>

          <div v-if="listError && !posts.length" class="state-box list-state">
            <div class="state-emoji" aria-hidden="true">🫠</div>
            <h3>列表加载失败</h3>
            <p>{{ listError }}</p>
            <div class="state-actions">
              <button type="button" class="btn btn-primary btn-sm" @click="retryAll">
                <AppIcon name="restore" :size="15" />
                重新加载
              </button>
            </div>
          </div>

          <template v-else>
            <div class="list-head" aria-hidden="true">
              <span class="col-check">
                <input
                  type="checkbox"
                  class="row-check"
                  :checked="allSelected"
                  :indeterminate="selectedCount > 0 && !allSelected"
                  :disabled="!posts.length || busy"
                  aria-label="选择本页全部帖子"
                  @change="toggleSelectAll"
                />
              </span>
              <span>帖子内容</span>
              <span class="col-data">互动数据</span>
              <span>当前状态</span>
              <span>最近更新</span>
              <span class="col-actions-title">快捷操作</span>
            </div>

            <div v-if="loading && !posts.length" class="skeleton-rows" aria-label="正在加载帖子">
              <div v-for="index in 4" :key="index" class="skeleton-row">
                <span class="skeleton skeleton-check"></span>
                <div class="skeleton-copy">
                  <span class="skeleton skeleton-line title-line"></span>
                  <span class="skeleton skeleton-line meta-line"></span>
                </div>
                <span class="skeleton skeleton-pill"></span>
                <span class="skeleton skeleton-pill short"></span>
                <span class="skeleton skeleton-pill wide"></span>
              </div>
            </div>

            <div v-else-if="!posts.length" class="state-box list-state">
              <div class="state-emoji" aria-hidden="true">🗂️</div>
              <h3>{{ hasActiveFilter ? '没有符合条件的帖子' : '还没有帖子' }}</h3>
              <p v-if="hasActiveFilter">换一个关键词或状态试试，也可以清空筛选查看全部帖子。</p>
              <p v-else>社区暂时没有内容，发布新帖子后会出现在这里。</p>
              <div v-if="hasActiveFilter" class="state-actions">
                <button type="button" class="btn btn-outline btn-sm" @click="clearFilters">查看全部帖子</button>
              </div>
            </div>

            <div v-else class="post-list" :class="{ refreshing: loading && busy }">
              <article v-for="post in posts" :key="post.id" class="post-row" :class="`row-${post.status}`">
                <div class="row-check-wrap">
                  <input
                    v-model="selectedIds"
                    type="checkbox"
                    class="row-check"
                    :value="post.id"
                    :disabled="busy"
                    :aria-label="`选择帖子：${post.title}`"
                  />
                </div>

                <div class="post-main">
                  <div class="post-title-line">
                    <RouterLink
                      v-if="post.status === 'published'"
                      :to="`/post/${post.id}`"
                      target="_blank"
                      rel="noopener"
                      class="post-title-link"
                      title="在新标签页打开前台详情"
                    >
                      {{ post.title }}
                      <AppIcon name="external-link" :size="13" />
                    </RouterLink>
                    <span v-else class="post-title-text">{{ post.title }}</span>
                  </div>
                  <p class="post-summary">{{ post.summary || '暂无摘要' }}</p>
                  <div class="post-meta">
                    <span class="post-author">
                      <UserAvatar :user="post.author" :size="22" />
                      {{ authorName(post) }}
                    </span>
                    <span class="meta-dot" aria-hidden="true">·</span>
                    <span class="post-category">
                      <span aria-hidden="true">{{ categoryMeta(post.category).emoji }}</span>
                      {{ post.category || '未分类' }}
                    </span>
                    <span class="post-id">#{{ post.id }}</span>
                  </div>
                </div>

                <div class="post-data">
                  <span class="data-item" title="浏览"><AppIcon name="eye" :size="14" />{{ formatCount(post.viewCount) }}</span>
                  <span class="data-item" title="点赞"><AppIcon name="heart" :size="14" />{{ formatCount(post.likeCount) }}</span>
                  <span class="data-item" title="评论"><AppIcon name="comment" :size="14" />{{ formatCount(post.commentCount) }}</span>
                </div>

                <div class="post-status">
                  <span class="status-badge" :class="`badge-${postStatus(post).tone}`">
                    <AppIcon :name="postStatus(post).icon" :size="13" />
                    {{ postStatus(post).label }}
                  </span>
                  <span v-if="post.pinned && post.status !== 'deleted'" class="status-badge badge-pinned">
                    <AppIcon name="pin" :size="13" />
                    {{ post.status === 'hidden' ? '置顶标记' : '置顶' }}
                  </span>
                </div>

                <div class="post-updated" :title="`创建于 ${formatDateTime(post.createdAt)}&#10;更新于 ${formatDateTime(post.updatedAt || post.createdAt)}`">
                  <strong>{{ timeAgo(post.updatedAt || post.createdAt) }}</strong>
                  <span>{{ formatDateTime(post.updatedAt || post.createdAt) }}</span>
                </div>

                <div class="row-actions">
                  <template v-if="post.status === 'deleted'">
                    <button
                      type="button"
                      class="row-action success"
                      :disabled="busy"
                      @click="restorePost(post)"
                    >
                      <span v-if="busyKey === `restore-${post.id}`" class="spinner spinner-xs"></span>
                      <AppIcon v-else name="restore" :size="14" />
                      恢复
                    </button>
                  </template>
                  <template v-else>
                    <button
                      type="button"
                      class="row-action"
                      :class="{ active: post.pinned }"
                      :disabled="busy"
                      :title="post.pinned ? '取消置顶' : '置顶到列表优先位置'"
                      @click="setFlag(post, 'pinned', !post.pinned)"
                    >
                      <span v-if="busyKey === `flag-pinned-${post.id}`" class="spinner spinner-xs"></span>
                      <AppIcon v-else name="pin" :size="14" />
                      {{ post.pinned ? '取消置顶' : '置顶' }}
                    </button>
                    <button
                      type="button"
                      class="row-action"
                      :class="{ warning: !post.hidden, active: post.hidden }"
                      :disabled="busy"
                      :title="post.hidden ? '重新上架，让前台恢复可见' : '下架后前台不可见，但不会删除帖子'"
                      @click="setFlag(post, 'hidden', !post.hidden)"
                    >
                      <span v-if="busyKey === `flag-hidden-${post.id}`" class="spinner spinner-xs"></span>
                      <AppIcon v-else :name="post.hidden ? 'eye' : 'eye-off'" :size="14" />
                      {{ post.hidden ? '上架' : '下架' }}
                    </button>
                    <button
                      type="button"
                      class="row-action danger"
                      :disabled="busy"
                      title="移入回收站，之后可以恢复"
                      @click="requestDelete(post)"
                    >
                      <AppIcon name="trash" :size="14" />
                      删除
                    </button>
                  </template>
                </div>
              </article>
            </div>

            <div v-if="pages > 1" class="admin-pagination">
              <span class="page-summary">第 {{ currentPage }} / {{ pages }} 页</span>
              <div class="page-buttons">
                <button type="button" class="page-btn" :disabled="currentPage <= 1 || loading" aria-label="上一页" @click="goPage(currentPage - 1)">
                  <AppIcon name="chevron-left" :size="16" />
                </button>
                <template v-for="item in pageItems" :key="item">
                  <span v-if="typeof item === 'string'" class="page-ellipsis">…</span>
                  <button
                    v-else
                    type="button"
                    class="page-btn"
                    :class="{ active: item === currentPage }"
                    :disabled="loading"
                    :aria-current="item === currentPage ? 'page' : undefined"
                    @click="goPage(item)"
                  >
                    {{ item }}
                  </button>
                </template>
                <button type="button" class="page-btn" :disabled="currentPage >= pages || loading" aria-label="下一页" @click="goPage(currentPage + 1)">
                  <AppIcon name="chevron-right" :size="16" />
                </button>
              </div>
            </div>
          </template>
        </section>

        <div class="admin-tip">
          <AppIcon name="info" :size="16" />
          <p><strong>操作说明：</strong>置顶会让帖子排在正常列表前面；“下架”后游客与普通用户无法打开详情，重新上架即可恢复。移入回收站是逻辑删除，不会丢失点赞和评论数据。</p>
        </div>
      </template>
    </div>

    <ConfirmModal
      :open="confirmState.open"
      :title="confirmState.title"
      :message="confirmState.message"
      :confirm-text="confirmState.text"
      cancel-text="先留着"
      danger
      :loading="confirmState.loading"
      @cancel="closeConfirm"
      @confirm="confirmBulkDelete"
    />
  </div>
</template>

<style scoped>
.admin-page {
  min-height: calc(100vh - var(--navbar-height));
  padding-bottom: 20px;
}

.admin-hero {
  position: relative;
  overflow: hidden;
  padding: 42px 0 82px;
  background: radial-gradient(circle at 82% 10%, rgba(129, 140, 248, 0.38), transparent 38%),
    linear-gradient(122deg, #111827 0%, #1e1b4b 48%, #312e81 100%);
  color: #fff;
}

.admin-hero-orb {
  position: absolute;
  border-radius: 50%;
  pointer-events: none;
  filter: blur(2px);
}

.orb-one {
  top: -120px;
  right: 12%;
  width: 280px;
  height: 280px;
  border: 1px solid rgba(255, 255, 255, 0.12);
  background: radial-gradient(circle at 35% 35%, rgba(96, 165, 250, 0.3), transparent 65%);
}

.orb-two {
  right: -70px;
  bottom: -160px;
  width: 360px;
  height: 360px;
  border: 1px solid rgba(255, 255, 255, 0.08);
  background: radial-gradient(circle at 50% 40%, rgba(192, 132, 252, 0.25), transparent 65%);
}

.admin-hero-inner {
  position: relative;
  z-index: 1;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 32px;
}

.admin-hero-copy {
  max-width: 600px;
}

.admin-eyebrow {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  padding: 5px 12px;
  border: 1px solid rgba(199, 210, 254, 0.28);
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.08);
  color: #c7d2fe;
  font-size: 0.8rem;
  font-weight: 600;
  letter-spacing: 0.04em;
  backdrop-filter: blur(10px);
}

.admin-hero h1 {
  margin-top: 13px;
  color: #fff;
  font-size: clamp(1.8rem, 3vw, 2.45rem);
  font-weight: 800;
  letter-spacing: 0.01em;
}

.admin-hero-copy p {
  margin-top: 9px;
  color: rgba(224, 231, 255, 0.78);
  font-size: 0.94rem;
  line-height: 1.85;
}

.admin-hero-insights {
  display: flex;
  gap: 8px;
  padding: 12px;
  border: 1px solid rgba(255, 255, 255, 0.13);
  border-radius: 20px;
  background: rgba(255, 255, 255, 0.075);
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.1);
  backdrop-filter: blur(12px);
}

.insight-item {
  display: flex;
  align-items: center;
  gap: 9px;
  min-width: 112px;
  padding: 9px 11px;
  border-radius: 13px;
  background: rgba(15, 23, 42, 0.22);
}

.insight-icon {
  display: grid;
  place-items: center;
  width: 32px;
  height: 32px;
  flex-shrink: 0;
  border-radius: 10px;
  background: rgba(129, 140, 248, 0.22);
  color: #c7d2fe;
}

.insight-item div {
  display: flex;
  flex-direction: column;
  line-height: 1.35;
}

.insight-item strong {
  color: #fff;
  font-size: 1.08rem;
  font-weight: 700;
}

.insight-item div span {
  color: rgba(224, 231, 255, 0.62);
  font-size: 0.72rem;
  white-space: nowrap;
}

.admin-body {
  position: relative;
  z-index: 2;
  margin-top: -46px;
}

.stats-grid {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 14px;
}

.stat-card {
  position: relative;
  display: flex;
  align-items: flex-start;
  gap: 11px;
  min-width: 0;
  padding: 17px 14px 15px;
  border: 1px solid rgba(226, 232, 240, 0.9);
  border-radius: 18px;
  background: #fff;
  color: var(--color-text);
  text-align: left;
  box-shadow: 0 12px 30px rgba(30, 27, 75, 0.1);
  transition: transform var(--transition), box-shadow var(--transition), border-color var(--transition);
}

.stat-card:hover {
  transform: translateY(-2px);
  border-color: #c7d2fe;
  box-shadow: 0 15px 34px rgba(30, 27, 75, 0.14);
}

.stat-card.active {
  border-color: var(--color-primary);
  box-shadow: 0 0 0 3px rgba(79, 70, 229, 0.12), 0 12px 30px rgba(30, 27, 75, 0.11);
}

.stat-icon {
  display: inline-grid;
  place-items: center;
  width: 38px;
  height: 38px;
  flex-shrink: 0;
  border-radius: 12px;
}

.stat-copy {
  display: flex;
  flex-direction: column;
  min-width: 0;
  line-height: 1.35;
}

.stat-label {
  color: var(--color-text-secondary);
  font-size: 0.79rem;
  font-weight: 600;
  white-space: nowrap;
}

.stat-number {
  margin-top: 1px;
  color: var(--color-text);
  font-size: 1.5rem;
  font-weight: 800;
  letter-spacing: -0.02em;
}

.stat-hint {
  overflow: hidden;
  color: var(--color-text-muted);
  font-size: 0.7rem;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.stat-arrow {
  position: absolute;
  top: 15px;
  right: 11px;
  opacity: 0;
  color: var(--color-primary);
  transform: translateX(-4px);
  transition: opacity var(--transition), transform var(--transition);
}

.stat-card:hover .stat-arrow,
.stat-card.active .stat-arrow {
  opacity: 0.75;
  transform: translateX(0);
}

.tone-indigo .stat-icon {
  background: #eef2ff;
  color: #4f46e5;
}

.tone-green .stat-icon {
  background: #ecfdf5;
  color: #059669;
}

.tone-amber .stat-icon {
  background: #fff7ed;
  color: #ea580c;
}

.tone-slate .stat-icon {
  background: #f1f5f9;
  color: #475569;
}

.tone-rose .stat-icon {
  background: #fff1f2;
  color: #e11d48;
}

.stats-error {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-top: 10px;
  padding: 7px 12px;
  border-radius: 10px;
  background: #fff7ed;
  color: #c2410c;
  font-size: 0.8rem;
}

.admin-panel {
  overflow: hidden;
  border: 1px solid rgba(226, 232, 240, 0.9);
  border-radius: 22px;
  background: #fff;
  box-shadow: 0 10px 34px rgba(15, 23, 42, 0.065);
}

.denied-panel {
  margin-top: 0;
}

.list-panel {
  margin-top: 20px;
}

.panel-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 21px 24px 17px;
}

.panel-title {
  display: flex;
  align-items: center;
  gap: 11px;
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
  font-size: 1.18rem;
  font-weight: 800;
}

.panel-title p {
  margin-top: 1px;
  color: var(--color-text-secondary);
  font-size: 0.8rem;
}

.panel-title p strong {
  color: var(--color-primary);
  font-weight: 700;
}

.refresh-btn .spinner {
  width: 14px;
  height: 14px;
}

.panel-head-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 9px;
}

.manage-category-btn {
  gap: 6px;
  white-space: nowrap;
}

.filter-area {
  padding: 0 24px 17px;
}

.filter-form {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 9px;
}

.filter-search {
  position: relative;
  flex: 1 1 250px;
  min-width: 200px;
}

.filter-search .input {
  height: 42px;
  padding-left: 37px;
  padding-right: 35px;
  background: #f8fafc;
  font-size: 0.88rem;
}

.filter-search .input:focus {
  background: #fff;
}

.filter-search-icon {
  position: absolute;
  top: 50%;
  left: 12px;
  color: var(--color-text-muted);
  pointer-events: none;
  transform: translateY(-50%);
}

.clear-keyword {
  position: absolute;
  top: 50%;
  right: 8px;
  display: grid;
  place-items: center;
  width: 26px;
  height: 26px;
  border: none;
  border-radius: 8px;
  background: #e2e8f0;
  color: var(--color-text-secondary);
  transform: translateY(-50%);
}

.clear-keyword:hover {
  background: #cbd5e1;
  color: var(--color-text);
}

.filter-select {
  width: auto;
  min-width: 128px;
  height: 42px;
  padding-top: 8px;
  padding-bottom: 8px;
  background-color: #f8fafc;
  font-size: 0.86rem;
  font-weight: 500;
}

.filter-submit {
  height: 42px;
  padding-top: 9px;
  padding-bottom: 9px;
  font-size: 0.88rem;
}

.filter-reset {
  height: 42px;
  padding-top: 9px;
  padding-bottom: 9px;
  font-size: 0.84rem;
}

.status-tabs {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 7px;
  margin-top: 15px;
  padding-top: 14px;
  border-top: 1px dashed var(--color-border);
}

.status-tab {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 7px 12px;
  border: 1px solid var(--color-border);
  border-radius: 10px;
  background: #fff;
  color: var(--color-text-secondary);
  font-size: 0.82rem;
  font-weight: 600;
  white-space: nowrap;
  transition: all var(--transition);
}

.status-tab:hover {
  border-color: #c7d2fe;
  background: var(--color-primary-soft);
  color: var(--color-primary-dark);
}

.status-tab.active {
  border-color: transparent;
  background: var(--gradient-brand);
  color: #fff;
  box-shadow: 0 5px 13px rgba(79, 70, 229, 0.23);
}

.bulk-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px 16px;
  margin: 0 24px 14px;
  padding: 10px 13px;
  border: 1px solid #c7d2fe;
  border-radius: 14px;
  background: linear-gradient(100deg, #eef2ff, #f5f3ff);
  color: #3730a3;
}

.bulk-info {
  display: flex;
  align-items: center;
  gap: 7px;
  font-size: 0.84rem;
  font-weight: 600;
  white-space: nowrap;
}

.bulk-count {
  display: inline-grid;
  place-items: center;
  min-width: 26px;
  height: 26px;
  padding: 0 6px;
  border-radius: 8px;
  background: #4f46e5;
  color: #fff;
  font-size: 0.8rem;
  font-weight: 700;
}

.bulk-info .text-btn {
  color: #6366f1;
}

.bulk-mixed {
  display: flex;
  align-items: center;
  gap: 6px;
  color: #92400e;
  font-size: 0.8rem;
}

.bulk-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.bulk-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 6px 10px;
  border: 1px solid rgba(99, 102, 241, 0.2);
  border-radius: 9px;
  background: #fff;
  color: #4338ca;
  font-size: 0.78rem;
  font-weight: 600;
  white-space: nowrap;
  transition: all var(--transition);
}

.bulk-btn:hover:not(:disabled) {
  border-color: #818cf8;
  background: #fff;
  box-shadow: 0 3px 10px rgba(79, 70, 229, 0.13);
}

.bulk-btn.danger {
  color: #dc2626;
  border-color: #fecaca;
}

.bulk-btn.danger:hover:not(:disabled) {
  background: #fef2f2;
  border-color: #fca5a5;
}

.bulk-btn.success {
  border-color: #86efac;
  background: #16a34a;
  color: #fff;
}

.bulk-btn.success:hover:not(:disabled) {
  background: #15803d;
}

.bulk-btn:disabled {
  opacity: 0.55;
}

.list-head,
.post-row {
  display: grid;
  grid-template-columns: 32px minmax(220px, 1fr) 126px 132px 118px 252px;
  align-items: center;
  column-gap: 12px;
}

.list-head {
  padding: 10px 24px;
  border-top: 1px solid var(--color-border);
  border-bottom: 1px solid var(--color-border);
  background: #f8fafc;
  color: var(--color-text-muted);
  font-size: 0.73rem;
  font-weight: 700;
  letter-spacing: 0.03em;
}

.col-check {
  display: flex;
  align-items: center;
  justify-content: center;
}

.row-check {
  width: 16px;
  height: 16px;
  margin: 0;
  accent-color: var(--color-primary);
  cursor: pointer;
}

.row-check:disabled {
  cursor: not-allowed;
  opacity: 0.5;
}

.col-actions-title {
  text-align: center;
}

.post-row {
  position: relative;
  padding: 16px 24px;
  border-bottom: 1px solid #eef2f7;
  background: #fff;
  transition: background-color var(--transition);
}

.post-row:last-child {
  border-bottom: none;
}

.post-row:hover {
  background: #fbfcff;
}

.post-row.row-hidden {
  background: #fffcf7;
}

.post-row.row-hidden:hover {
  background: #fffaf2;
}

.post-row.row-deleted {
  background: #fffafa;
}

.post-row.row-deleted:hover {
  background: #fff6f6;
}

.row-check-wrap {
  display: flex;
  align-items: flex-start;
  justify-content: center;
  align-self: start;
  padding-top: 3px;
}

.post-main {
  min-width: 0;
}

.post-title-line {
  min-width: 0;
}

.post-title-link,
.post-title-text {
  display: inline;
  color: var(--color-text);
  font-size: 0.96rem;
  font-weight: 700;
  line-height: 1.55;
  word-break: break-word;
}

.post-title-link .app-icon {
  margin-left: 3px;
  color: var(--color-text-muted);
  vertical-align: -1px;
  transition: color var(--transition);
}

.post-title-link:hover {
  color: var(--color-primary);
}

.post-title-link:hover .app-icon {
  color: var(--color-primary);
}

.row-hidden .post-title-text,
.row-deleted .post-title-text {
  color: #64748b;
}

.post-summary {
  display: -webkit-box;
  overflow: hidden;
  margin-top: 3px;
  color: var(--color-text-secondary);
  font-size: 0.81rem;
  line-height: 1.65;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 1;
  word-break: break-word;
}

.post-meta {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 5px 7px;
  margin-top: 7px;
  color: var(--color-text-muted);
  font-size: 0.75rem;
}

.post-author {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  color: var(--color-text-secondary);
  font-weight: 500;
}

.post-author :deep(.user-avatar),
.post-author :deep(.avatar) {
  width: 22px;
  height: 22px;
}

.meta-dot {
  color: #cbd5e1;
}

.post-category {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  color: var(--color-text-secondary);
}

.post-id {
  margin-left: 2px;
  padding: 1px 6px;
  border-radius: 5px;
  background: #f1f5f9;
  color: #94a3b8;
  font-size: 0.68rem;
  font-variant-numeric: tabular-nums;
}

.post-data {
  display: flex;
  flex-wrap: wrap;
  gap: 5px 9px;
  color: var(--color-text-secondary);
  font-size: 0.77rem;
  font-variant-numeric: tabular-nums;
}

.data-item {
  display: inline-flex;
  align-items: center;
  gap: 3px;
}

.post-status {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 5px;
}

.status-badge {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 4px 8px;
  border-radius: 7px;
  font-size: 0.72rem;
  font-weight: 700;
  line-height: 1.3;
  white-space: nowrap;
}

.badge-green {
  background: #ecfdf5;
  color: #047857;
}

.badge-amber {
  background: #fff7ed;
  color: #c2410c;
}

.badge-red {
  background: #fff1f2;
  color: #be123c;
}

.badge-pinned {
  background: #fef3c7;
  color: #b45309;
}

.post-updated {
  display: flex;
  flex-direction: column;
  line-height: 1.5;
  white-space: nowrap;
}

.post-updated strong {
  color: var(--color-text-secondary);
  font-size: 0.78rem;
  font-weight: 600;
}

.post-updated span {
  color: var(--color-text-muted);
  font-size: 0.7rem;
  font-variant-numeric: tabular-nums;
}

.row-actions {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  flex-wrap: wrap;
  gap: 5px;
}

.row-action {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
  min-width: 54px;
  height: 31px;
  padding: 0 8px;
  border: 1px solid var(--color-border);
  border-radius: 8px;
  background: #fff;
  color: var(--color-text-secondary);
  font-size: 0.75rem;
  font-weight: 600;
  white-space: nowrap;
  transition: all var(--transition);
}

.row-action:hover:not(:disabled) {
  border-color: #c7d2fe;
  background: var(--color-primary-soft);
  color: var(--color-primary-dark);
}

.row-action.active {
  border-color: #fde68a;
  background: #fffbeb;
  color: #b45309;
}

.row-action.warning:hover:not(:disabled) {
  border-color: #fed7aa;
  background: #fff7ed;
  color: #c2410c;
}

.row-action.success {
  border-color: #a7f3d0;
  background: #ecfdf5;
  color: #047857;
}

.row-action.success:hover:not(:disabled) {
  border-color: #6ee7b7;
  background: #d1fae5;
  color: #065f46;
}

.row-action.danger:hover:not(:disabled) {
  border-color: #fecaca;
  background: #fef2f2;
  color: #dc2626;
}

.row-action:disabled {
  opacity: 0.55;
}

.spinner-xs {
  width: 12px;
  height: 12px;
  border-width: 2px;
}

.spinner-light {
  width: 13px;
  height: 13px;
  border-width: 2px;
  border-color: rgba(255, 255, 255, 0.35);
  border-top-color: #fff;
}

.list-state {
  border-top: 1px solid var(--color-border);
}

.skeleton-rows {
  padding: 4px 24px;
  border-top: 1px solid var(--color-border);
}

.skeleton-row {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 23px 0;
  border-bottom: 1px solid #f1f5f9;
}

.skeleton-row:last-child {
  border-bottom: none;
}

.skeleton-check {
  width: 16px;
  height: 16px;
  flex-shrink: 0;
  border-radius: 4px;
}

.skeleton-copy {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 9px;
}

.skeleton-line {
  height: 12px;
  border-radius: 5px;
}

.title-line {
  width: 42%;
  height: 14px;
}

.meta-line {
  width: 27%;
  height: 10px;
}

.skeleton-pill {
  width: 80px;
  height: 24px;
  flex-shrink: 0;
  border-radius: 8px;
}

.skeleton-pill.short {
  width: 56px;
}

.skeleton-pill.wide {
  width: 180px;
}

.admin-pagination {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px;
  padding: 16px 24px 19px;
  border-top: 1px solid var(--color-border);
}

.page-summary {
  color: var(--color-text-secondary);
  font-size: 0.8rem;
}

.page-buttons {
  display: flex;
  align-items: center;
  gap: 5px;
}

.page-btn {
  display: inline-grid;
  place-items: center;
  min-width: 32px;
  height: 32px;
  padding: 0 8px;
  border: 1px solid var(--color-border);
  border-radius: 9px;
  background: #fff;
  color: var(--color-text-secondary);
  font-size: 0.8rem;
  font-weight: 600;
  transition: all var(--transition);
}

.page-btn:hover:not(:disabled) {
  border-color: #c7d2fe;
  background: var(--color-primary-soft);
  color: var(--color-primary-dark);
}

.page-btn.active {
  border-color: transparent;
  background: var(--gradient-brand);
  color: #fff;
  box-shadow: 0 4px 10px rgba(79, 70, 229, 0.2);
}

.page-btn:disabled {
  opacity: 0.42;
}

.page-ellipsis {
  padding: 0 2px;
  color: var(--color-text-muted);
  font-size: 0.8rem;
}

.admin-tip {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  margin-top: 15px;
  padding: 2px 6px;
  color: var(--color-text-muted);
  font-size: 0.78rem;
  line-height: 1.75;
}

.admin-tip .app-icon {
  margin-top: 3px;
  flex-shrink: 0;
}

.admin-tip strong {
  color: var(--color-text-secondary);
  font-weight: 600;
}

.bulk-slide-enter-active,
.bulk-slide-leave-active {
  transition: opacity 0.18s ease, transform 0.18s ease;
}

.bulk-slide-enter-from,
.bulk-slide-leave-to {
  opacity: 0;
  transform: translateY(-5px);
}

@media (max-width: 1180px) {
  .admin-hero-inner {
    align-items: flex-start;
    flex-direction: column;
    gap: 20px;
  }

  .admin-hero-insights {
    align-self: stretch;
    justify-content: flex-start;
  }

  .insight-item {
    flex: 1;
    max-width: 180px;
  }

  .list-head,
  .post-row {
    grid-template-columns: 32px minmax(180px, 1fr) 132px 118px 244px;
  }

  .col-data,
  .post-data {
    display: none;
  }
}

@media (max-width: 980px) {
  .stats-grid {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }

  .list-head {
    display: none;
  }

  .post-row {
    grid-template-columns: 28px minmax(0, 1fr) auto;
    row-gap: 11px;
    padding: 17px 20px;
  }

  .row-check-wrap {
    grid-column: 1;
    grid-row: 1;
  }

  .post-main {
    grid-column: 2 / -1;
    grid-row: 1;
  }

  .post-data {
    display: flex;
    grid-column: 2;
    grid-row: 2;
    align-self: center;
  }

  .post-status {
    grid-column: 2;
    grid-row: 3;
    flex-direction: row;
    flex-wrap: wrap;
  }

  .post-updated {
    grid-column: 3;
    grid-row: 2;
    text-align: right;
  }

  .row-actions {
    grid-column: 2 / -1;
    grid-row: 4;
    justify-content: flex-start;
    padding-top: 2px;
  }

  .bulk-bar {
    margin-left: 20px;
    margin-right: 20px;
  }
}

@media (max-width: 720px) {
  .admin-hero {
    padding: 28px 0 70px;
  }

  .admin-hero-copy p {
    font-size: 0.87rem;
  }

  .admin-hero-insights {
    display: grid;
    grid-template-columns: repeat(3, 1fr);
    padding: 7px;
    border-radius: 16px;
  }

  .insight-item {
    flex-direction: column;
    align-items: flex-start;
    gap: 4px;
    min-width: 0;
    padding: 8px;
  }

  .insight-icon {
    width: 27px;
    height: 27px;
    border-radius: 8px;
  }

  .insight-item strong {
    font-size: 0.98rem;
  }

  .admin-body {
    margin-top: -38px;
  }

  .stats-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 9px;
  }

  .stat-card {
    padding: 13px 11px;
    border-radius: 15px;
  }

  .stat-card:first-child {
    grid-column: span 2;
  }

  .stat-icon {
    width: 34px;
    height: 34px;
    border-radius: 10px;
  }

  .stat-arrow {
    display: none;
  }

  .list-panel {
    margin-top: 14px;
    border-radius: 18px;
  }

  .panel-head {
    padding: 17px 15px 13px;
  }

  .filter-area {
    padding: 0 15px 14px;
  }

  .filter-search {
    flex-basis: 100%;
  }

  .filter-select {
    flex: 1 1 120px;
    min-width: 0;
  }

  .filter-submit {
    flex: 0 0 auto;
  }

  .filter-reset {
    padding-left: 8px;
    padding-right: 8px;
  }

  .status-tabs {
    flex-wrap: nowrap;
    margin-right: -15px;
    padding-right: 15px;
    overflow-x: auto;
    scrollbar-width: none;
  }

  .status-tabs::-webkit-scrollbar {
    display: none;
  }

  .bulk-bar {
    margin: 0 15px 12px;
    padding: 9px 10px;
  }

  .bulk-actions {
    width: 100%;
  }

  .post-row {
    grid-template-columns: 22px minmax(0, 1fr);
    padding: 15px;
  }

  .post-main {
    grid-column: 2;
  }

  .post-data {
    grid-column: 2;
    grid-row: 2;
  }

  .post-updated {
    grid-column: 2;
    grid-row: 3;
    flex-direction: row;
    align-items: center;
    gap: 7px;
    text-align: left;
  }

  .post-status {
    grid-column: 2;
    grid-row: 3;
    align-self: end;
    justify-content: flex-end;
  }

  .row-actions {
    grid-column: 2;
    grid-row: 4;
  }

  .admin-pagination {
    padding: 14px 15px 16px;
  }

  .skeleton-rows {
    padding: 4px 15px;
  }

  .skeleton-pill.wide {
    display: none;
  }
}
</style>
