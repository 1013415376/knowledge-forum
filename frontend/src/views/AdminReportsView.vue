<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, useId } from 'vue'
import AppIcon from '../components/AppIcon.vue'
import UserAvatar from '../components/UserAvatar.vue'
import { adminApi } from '../api'
import { showToast } from '../store/toast'
import { formatDateTime } from '../utils/format'

/**
 * 管理员举报处理队列。
 *
 * 状态与筛选完全由本页管理（不写回 URL）：status 缺省/ALL 表示不限，
 * PENDING / RESOLVED / DISMISSED 精确过滤；targetType 仅 POST / COMMENT，ALL 时不传。
 * 列表请求与统计请求各自带请求序号，防止快速切换筛选或刷新时旧响应覆盖新状态。
 */
const PAGE_SIZE = 10
const NOTE_MAX = 500
const GONE_TITLE = '内容已删除'
const DEFAULT_DELETE_NOTE = '举报属实，内容已处理'
const DEFAULT_DISMISS_NOTE = '举报未成立'

const STATUS_TABS = [
  { key: 'PENDING', label: '待处理' },
  { key: 'RESOLVED', label: '已处理' },
  { key: 'DISMISSED', label: '已驳回' },
  { key: 'ALL', label: '全部' },
]
const VALID_STATUS = new Set(STATUS_TABS.map((tab) => tab.key))
const STATUS_TEXT = { PENDING: '待处理', RESOLVED: '已处理', DISMISSED: '已驳回' }
const TYPE_OPTIONS = [
  { value: 'ALL', label: '全部类型' },
  { value: 'POST', label: '帖子' },
  { value: 'COMMENT', label: '评论' },
]

const uid = useId()
const handleTitleId = `handle-report-title-${uid}`
const handleDescId = `handle-report-desc-${uid}`
const handleNoteId = `handle-report-note-${uid}`
const handleNoteHintId = `handle-report-note-hint-${uid}`

const forbidden = ref(false)

// ---------- 列表 ----------
const currentStatus = ref('PENDING')
const currentType = ref('ALL')
const currentPage = ref(1)
const reports = ref([])
const total = ref(0)
const totalPages = ref(1)
const listLoading = ref(false)
const listError = ref('')
let listSeq = 0

// ---------- 统计 ----------
const stats = ref(null)
const statsLoading = ref(false)
const statsError = ref('')
let statsSeq = 0

// ---------- 处理弹窗 ----------
const actionDialog = reactive({ open: false, action: '', report: null })
const note = ref('')
const dialogError = ref('')
const handling = ref(false)
const handleDialogRef = ref(null)
let dialogTrigger = null
let dialogOverlayPressed = false
let scrollLocked = false
let previousBodyOverflow = ''

function errorText(error, fallback) {
  const message = error && typeof error.message === 'string' ? error.message.trim() : ''
  return message || fallback
}

function formatTime(value) {
  if (!value) return '—'
  try {
    return formatDateTime(value) || '—'
  } catch (e) {
    return '—'
  }
}

function displayName(user, fallback = '未知用户') {
  if (!user) return fallback
  const nickname = typeof user.nickname === 'string' ? user.nickname.trim() : ''
  const username = typeof user.username === 'string' ? user.username.trim() : ''
  return nickname || username || fallback
}

function hasSeparateHandle(user) {
  if (!user) return false
  const nickname = typeof user.nickname === 'string' ? user.nickname.trim() : ''
  const username = typeof user.username === 'string' ? user.username.trim() : ''
  return Boolean(nickname && username)
}

function typeLabel(report) {
  return report && report.targetType === 'COMMENT' ? '评论' : '帖子'
}

function isGoneTarget(report) {
  if (!report) return true
  return report.targetTitle === GONE_TITLE || report.postId === null || report.postId === undefined
}

function canViewTarget(report) {
  return Boolean(report) && report.postId !== null && report.postId !== undefined && report.targetTitle !== GONE_TITLE
}

function statusText(status) {
  return STATUS_TEXT[status] || status || '待处理'
}

function statusTone(status) {
  if (status === 'RESOLVED') return 'resolved'
  if (status === 'DISMISSED') return 'dismissed'
  return 'pending'
}

function resolutionText(report) {
  const resolution = report && typeof report.resolution === 'string' ? report.resolution.trim() : ''
  return resolution || '管理员未填写处理备注'
}

function statDisplay(value) {
  if (value === null || value === undefined) return '—'
  const num = Number(value)
  return Number.isFinite(num) ? num.toLocaleString('zh-CN') : '—'
}

// ---------- 筛选与分页 ----------
function countForTab(key) {
  if (!stats.value) return null
  if (key === 'ALL') return stats.value.total
  if (key === 'PENDING') return stats.value.pending
  if (key === 'RESOLVED') return stats.value.resolved
  if (key === 'DISMISSED') return stats.value.dismissed
  return null
}

const statCards = computed(() => [
  { key: 'PENDING', label: '待处理', value: stats.value ? stats.value.pending : null, icon: 'alert-circle', tone: 'amber', hint: '等待核实与处置' },
  { key: 'RESOLVED', label: '已处理', value: stats.value ? stats.value.resolved : null, icon: 'check-circle', tone: 'green', hint: '确认违规并已处置' },
  { key: 'DISMISSED', label: '已驳回', value: stats.value ? stats.value.dismissed : null, icon: 'shield', tone: 'slate', hint: '经核实不成立' },
  { key: 'ALL', label: '总举报', value: stats.value ? stats.value.total : null, icon: 'layers', tone: 'indigo', hint: '全部治理记录' },
])

const pageItems = computed(() => {
  const count = totalPages.value
  const cur = currentPage.value
  if (count <= 7) {
    return Array.from({ length: count }, (_, index) => index + 1)
  }
  const items = [1]
  const start = Math.max(2, cur - 1)
  const end = Math.min(count - 1, cur + 1)
  if (start > 2) items.push('start-ellipsis')
  for (let i = start; i <= end; i += 1) items.push(i)
  if (end < count - 1) items.push('end-ellipsis')
  items.push(count)
  return items
})

const emptyState = computed(() => {
  const scope = currentType.value === 'POST' ? '帖子' : currentType.value === 'COMMENT' ? '评论' : '内容'
  if (currentStatus.value === 'PENDING') {
    return {
      emoji: '🎉',
      title: `当前没有待处理的${scope}举报`,
      desc:
        currentType.value === 'ALL'
          ? '社区秩序良好，所有举报都已处理完毕。可以稍后回来刷新，或切换状态查看历史处理记录。'
          : `在${scope}范围内暂时没有待处理举报，可以切换目标类型查看其他内容，或切换状态查看历史记录。`,
    }
  }
  if (currentStatus.value === 'RESOLVED') {
    return {
      emoji: '✅',
      title: `暂无已处理的${scope}举报`,
      desc: '确认违规并删除被举报内容的处理记录会归档在这里，保留备注、处理人与处理时间。',
    }
  }
  if (currentStatus.value === 'DISMISSED') {
    return {
      emoji: '🗂️',
      title: `暂无已驳回的${scope}举报`,
      desc: '经核实不成立的举报会归档在这里，方便后续追溯与查询。',
    }
  }
  return {
    emoji: '📭',
    title: currentType.value === 'ALL' ? '还没有举报记录' : `暂无${scope}相关举报记录`,
    desc: '当用户提交举报后，记录会出现在这里等待管理员核实处理。',
  }
})

function setStatus(key) {
  if (!VALID_STATUS.has(key) || currentStatus.value === key) return
  currentStatus.value = key
  currentPage.value = 1
  loadList()
}

function onTypeChange(event) {
  const value = event && event.target ? event.target.value : 'ALL'
  currentType.value = value === 'POST' || value === 'COMMENT' ? value : 'ALL'
  currentPage.value = 1
  loadList()
}

function clearTypeFilter() {
  if (currentType.value === 'ALL') return
  currentType.value = 'ALL'
  currentPage.value = 1
  loadList()
}

function goToPage(target) {
  const next = Math.min(Math.max(1, Number(target) || 1), totalPages.value)
  if (next === currentPage.value) return
  currentPage.value = next
  loadList()
}

// ---------- 数据加载 ----------
async function loadList({ soft = false } = {}) {
  const seq = ++listSeq
  listLoading.value = true
  listError.value = ''
  // 非保留式加载（首次进入 / 切换筛选 / 重试）先清空，让用户看到骨架屏而不是上一组筛选的数据
  if (!soft) {
    reports.value = []
    total.value = 0
    totalPages.value = 1
  }

  const params = { page: currentPage.value, size: PAGE_SIZE }
  // 各状态页签都显式传 status；只有「全部」使用 ALL 表示不限
  params.status = currentStatus.value
  if (currentType.value !== 'ALL') params.targetType = currentType.value

  try {
    const data = await adminApi.reports(params)
    if (seq !== listSeq) return
    const records = data && Array.isArray(data.records) ? data.records : []
    const totalCount = Math.max(0, Number(data && data.total) || 0)
    let pageCount = Number(data && data.pages)
    if (!Number.isFinite(pageCount) || pageCount < 1) {
      pageCount = Math.max(1, Math.ceil(totalCount / PAGE_SIZE))
    }
    reports.value = records
    total.value = totalCount
    totalPages.value = Math.max(1, pageCount)

    // 当前页的最后一条被处理、或其他人并发处理后，页码可能越界：自动回到最后一页重取
    if (!records.length && totalCount > 0 && currentPage.value > totalPages.value) {
      currentPage.value = totalPages.value
      await loadList({ soft: true })
      return
    }
  } catch (error) {
    if (seq !== listSeq) return
    if (error && error.status === 403) {
      forbidden.value = true
      return
    }
    listError.value = errorText(error, '举报列表加载失败，请稍后重试')
    if (!soft) {
      reports.value = []
      total.value = 0
      totalPages.value = 1
    }
  } finally {
    if (seq === listSeq) listLoading.value = false
  }
}

async function loadStats() {
  const seq = ++statsSeq
  statsLoading.value = true
  statsError.value = ''
  try {
    const data = await adminApi.reportStats()
    if (seq !== statsSeq) return
    const toCount = (value) => {
      const num = Number(value)
      return Number.isFinite(num) && num >= 0 ? num : 0
    }
    stats.value = {
      pending: toCount(data && data.pending),
      resolved: toCount(data && data.resolved),
      dismissed: toCount(data && data.dismissed),
      total: toCount(data && data.total),
    }
  } catch (error) {
    if (seq !== statsSeq) return
    if (error && error.status === 403) {
      forbidden.value = true
      return
    }
    // 保留上一次成功的数据（若有），在统计卡片下方提示错误并提供重试
    statsError.value = errorText(error, '举报统计加载失败')
  } finally {
    if (seq === statsSeq) statsLoading.value = false
  }
}

async function refreshAll() {
  if (handling.value) return
  // 已有列表数据时做「软刷新」：保留当前卡片直到新数据回来，避免页面闪烁；失败也保留旧数据并提示
  const soft = reports.value.length > 0
  await Promise.all([loadList({ soft }), loadStats()])
}

async function refreshAfterHandle() {
  await Promise.all([loadList({ soft: true }), loadStats()])
}

// ---------- 处理弹窗：状态与副作用 ----------
const isDeleteAction = computed(() => actionDialog.action === 'DELETE')
const dialogTargetType = computed(() => (actionDialog.report && actionDialog.report.targetType === 'COMMENT' ? 'COMMENT' : 'POST'))
const dialogTargetTitle = computed(() => {
  const report = actionDialog.report
  if (!report) return ''
  return typeof report.targetTitle === 'string' && report.targetTitle.trim() ? report.targetTitle : '（无标题内容）'
})
const handleTitle = computed(() => (isDeleteAction.value ? '确认违规并删除内容？' : '驳回这条举报？'))
const handleDesc = computed(() => {
  if (isDeleteAction.value) {
    return dialogTargetType.value === 'COMMENT'
      ? '此操作会立即删除该评论，其他用户将无法再看到。请确认已核实举报属实。'
      : '此操作会立即下架该帖子并移入回收站，普通用户将无法再访问。请确认已核实举报属实。'
  }
  return '此操作会把举报标记为「已驳回」，被举报内容保持原状；处理记录会完整保留，方便后续追溯。'
})
const deleteWarning = computed(() =>
  dialogTargetType.value === 'COMMENT'
    ? '删除后评论将从帖子中移除，其他用户无法再看到。举报记录、处理人与备注仍会保留在治理记录中。'
    : '删除后帖子将从社区下架并移入回收站。举报记录、处理人与备注仍会完整保留在治理记录中。'
)
const noteHint = computed(() =>
  isDeleteAction.value
    ? '备注会展示在治理记录中；留空时系统会记录默认结论「举报属实，内容已处理」。'
    : '备注会展示在治理记录中，便于后续追溯；留空时处理结果不会附带说明。'
)

function lockPageScroll() {
  if (scrollLocked) return
  previousBodyOverflow = document.body.style.overflow
  document.body.style.overflow = 'hidden'
  scrollLocked = true
}

function unlockPageScroll() {
  if (!scrollLocked) return
  document.body.style.overflow = previousBodyOverflow || ''
  previousBodyOverflow = ''
  scrollLocked = false
}

function openActionDialog(report, action) {
  if (handling.value || !report || report.status !== 'PENDING') return
  if (action !== 'DELETE' && action !== 'DISMISS') return
  const active = document.activeElement
  dialogTrigger = active && typeof active.focus === 'function' ? active : null
  actionDialog.report = report
  actionDialog.action = action
  actionDialog.open = true
  dialogError.value = ''
  dialogOverlayPressed = false
  // 备注给一个明确的默认结论，管理员仍可改写或清空
  note.value = action === 'DELETE' ? DEFAULT_DELETE_NOTE : DEFAULT_DISMISS_NOTE
  lockPageScroll()
  nextTick(() => {
    if (handleDialogRef.value) handleDialogRef.value.focus()
  })
}

function closeActionDialog() {
  if (!actionDialog.open) return
  actionDialog.open = false
  actionDialog.report = null
  actionDialog.action = ''
  dialogError.value = ''
  note.value = ''
  dialogOverlayPressed = false
  unlockPageScroll()
  const target = dialogTrigger
  dialogTrigger = null
  if (target && document.contains(target)) {
    nextTick(() => {
      try {
        target.focus({ preventScroll: true })
      } catch (e) {
        target.focus()
      }
    })
  }
}

function requestCloseActionDialog() {
  // 请求在途时禁止任何方式关闭，避免用户误判操作已取消或重复提交
  if (handling.value) return
  closeActionDialog()
}

function onDialogOverlayClick() {
  // 只有按下与抬起都发生在遮罩本身时才关闭，防止在备注框内拖选文本时误关弹窗
  const pressed = dialogOverlayPressed
  dialogOverlayPressed = false
  if (!pressed) return
  requestCloseActionDialog()
}

function onDialogOverlayMousedown(event) {
  dialogOverlayPressed = event.target === event.currentTarget
}

function onDocumentKeydown(event) {
  if (!actionDialog.open || event.key !== 'Escape') return
  event.stopPropagation()
  if (handling.value) return
  event.preventDefault()
  closeActionDialog()
}

function onDialogKeydown(event) {
  if (event.key !== 'Tab') return
  const panel = handleDialogRef.value
  if (!panel) return
  const nodes = Array.from(
    panel.querySelectorAll('button:not([disabled]), textarea:not([disabled]), [href], [tabindex]:not([tabindex="-1"])')
  ).filter((el) => el.getClientRects().length > 0)
  if (!nodes.length) {
    event.preventDefault()
    panel.focus()
    return
  }
  const first = nodes[0]
  const last = nodes[nodes.length - 1]
  const active = document.activeElement
  if (event.shiftKey) {
    if (active === first || active === panel || !panel.contains(active)) {
      event.preventDefault()
      last.focus()
    }
  } else if (active === last || !panel.contains(active)) {
    event.preventDefault()
    first.focus()
  }
}

async function confirmHandle() {
  if (handling.value) return
  const report = actionDialog.report
  const action = actionDialog.action
  if (!report || (action !== 'DELETE' && action !== 'DISMISS')) return
  if (note.value.length > NOTE_MAX) {
    dialogError.value = `处理备注不能超过 ${NOTE_MAX} 字`
    return
  }
  // 先同步置位 handling，保证双击或快速连点不会发出两次处理请求
  handling.value = true
  dialogError.value = ''
  try {
    await adminApi.handleReport(report.id, { action, note: note.value.trim() })
    closeActionDialog()
    showToast(action === 'DELETE' ? '已确认违规，被举报内容已处理' : '已驳回该举报', 'success')
    // 处理后刷新列表与统计：当前筛选为 PENDING 时该条会自然消失
    await refreshAfterHandle()
  } catch (error) {
    if (error && error.status === 409) {
      // 已被其他管理员处理：提示、关闭并刷新，让管理员看到最新状态而不是继续操作陈旧记录
      const message = errorText(error, '该举报已被其他管理员处理')
      closeActionDialog()
      showToast(`${message}，已为你刷新最新数据`, 'warning')
      await refreshAfterHandle()
    } else if (error && error.status === 404) {
      dialogError.value = errorText(error, '举报记录不存在，可能已被删除')
    } else if (error && error.status === 403) {
      dialogError.value = errorText(error, '当前账号没有处理举报的权限')
    } else {
      dialogError.value = errorText(error, '处理失败，请稍后重试')
    }
  } finally {
    handling.value = false
  }
}

onMounted(() => {
  document.addEventListener('keydown', onDocumentKeydown, true)
  loadList()
  loadStats()
})

onBeforeUnmount(() => {
  // 卸载时让在途请求失效并确保滚动锁被释放
  listSeq += 1
  statsSeq += 1
  document.removeEventListener('keydown', onDocumentKeydown, true)
  unlockPageScroll()
})
</script>

<template>
  <div class="admin-page reports-page">
    <section class="admin-hero">
      <div class="admin-hero-orb orb-one" aria-hidden="true"></div>
      <div class="admin-hero-orb orb-two" aria-hidden="true"></div>
      <div class="container admin-hero-inner">
        <div class="admin-hero-copy">
          <span class="admin-eyebrow">
            <AppIcon name="shield" :size="15" />
            管理员工作台 · 内容治理
          </span>
          <h1>举报处理</h1>
          <p>集中核实用户举报：属实内容及时下架或删除，不成立的举报规范驳回。每一次处理都会留下完整记录，让社区治理有据可查。</p>
        </div>
        <nav class="hero-links" aria-label="管理后台快捷入口">
          <RouterLink to="/admin/posts" class="hero-link">
            <span class="hero-link-icon"><AppIcon name="layers" :size="19" /></span>
            <span class="hero-link-text">
              <strong>帖子管理</strong>
              <small>检索、置顶与回收站</small>
            </span>
            <AppIcon name="arrow-right" :size="15" class="hero-link-arrow" />
          </RouterLink>
          <RouterLink to="/admin/categories" class="hero-link">
            <span class="hero-link-icon"><AppIcon name="tag" :size="19" /></span>
            <span class="hero-link-text">
              <strong>分类管理</strong>
              <small>维护社区内容分类</small>
            </span>
            <AppIcon name="arrow-right" :size="15" class="hero-link-arrow" />
          </RouterLink>
        </nav>
      </div>
    </section>

    <div class="container admin-body">
      <div v-if="forbidden" class="denied-panel">
        <div class="state-box">
          <div class="state-emoji" aria-hidden="true">🔒</div>
          <h2>需要管理员权限</h2>
          <p>当前账号没有举报处理权限。后台每次请求都会重新校验角色，如需访问请联系管理员授予 ROLE_ADMIN。</p>
          <div class="state-actions">
            <RouterLink to="/" class="btn btn-primary">
              <AppIcon name="home" :size="16" />
              返回首页
            </RouterLink>
          </div>
        </div>
      </div>

      <template v-else>
        <div class="stats-grid" aria-label="举报数据概览">
          <button
            v-for="card in statCards"
            :key="card.key"
            type="button"
            class="stat-card"
            :class="[`tone-${card.tone}`, { active: currentStatus === card.key }]"
            :aria-pressed="currentStatus === card.key"
            :aria-label="`${card.label}：${statDisplay(card.value)} 条，${card.hint}`"
            @click="setStatus(card.key)"
          >
            <span class="stat-icon"><AppIcon :name="card.icon" :size="21" /></span>
            <span class="stat-copy">
              <span class="stat-label">{{ card.label }}</span>
              <span v-if="statsLoading && !stats" class="stat-number-skeleton" aria-hidden="true"></span>
              <strong v-else class="stat-number">{{ statDisplay(card.value) }}</strong>
              <span class="stat-hint">{{ card.hint }}</span>
            </span>
            <span class="stat-arrow" aria-hidden="true"><AppIcon name="arrow-right" :size="15" /></span>
          </button>
        </div>
        <p v-if="statsError" class="stats-error" role="status">
          <AppIcon name="alert-circle" :size="14" />
          <span>概览暂时加载失败：{{ statsError }}</span>
          <button type="button" class="text-btn" :disabled="statsLoading" @click="loadStats()">重试</button>
        </p>

        <section class="queue-panel" aria-labelledby="queue-heading">
          <div class="panel-head">
            <div class="panel-title">
              <span class="panel-title-icon"><AppIcon name="shield" :size="19" /></span>
              <div>
                <h2 id="queue-heading">举报队列</h2>
                <p v-if="!listError || reports.length">
                  共 <strong>{{ total }}</strong> 条{{ currentStatus === 'ALL' ? '' : STATUS_TEXT[currentStatus] }}举报{{
                    currentType === 'ALL' ? '' : `（${currentType === 'COMMENT' ? '评论' : '帖子'}）`
                  }}
                </p>
                <p v-else>暂时无法读取举报列表</p>
              </div>
            </div>
            <div class="panel-head-actions">
              <button
                type="button"
                class="btn btn-outline btn-sm refresh-btn"
                :disabled="listLoading || statsLoading || handling"
                @click="refreshAll"
              >
                <span v-if="listLoading || statsLoading" class="spinner"></span>
                <AppIcon v-else name="restore" :size="15" />
                {{ listLoading || statsLoading ? '刷新中…' : '刷新' }}
              </button>
            </div>
          </div>

          <div class="toolbar">
            <div class="status-tabs" role="group" aria-label="按处理状态筛选">
              <button
                v-for="tab in STATUS_TABS"
                :key="tab.key"
                type="button"
                class="status-tab"
                :class="{ active: currentStatus === tab.key }"
                :aria-pressed="currentStatus === tab.key"
                :aria-label="countForTab(tab.key) === null ? tab.label : `${tab.label}，${countForTab(tab.key)} 条`"
                @click="setStatus(tab.key)"
              >
                <span class="tab-dot" :class="`dot-${tab.key.toLowerCase()}`" aria-hidden="true"></span>
                <span>{{ tab.label }}</span>
                <span v-if="countForTab(tab.key) !== null" class="tab-count" aria-hidden="true">{{ countForTab(tab.key) }}</span>
              </button>
            </div>
            <label class="type-filter">
              <span class="type-filter-label">目标类型</span>
              <select class="select type-select" :value="currentType" aria-label="按目标类型筛选" @change="onTypeChange">
                <option v-for="option in TYPE_OPTIONS" :key="option.value" :value="option.value">{{ option.label }}</option>
              </select>
            </label>
          </div>

          <div v-if="handling && !actionDialog.open" class="refreshing-note" role="status">
            <span class="spinner"></span>
            正在同步最新举报列表…
          </div>

          <div v-if="listError && reports.length" class="list-error" role="alert">
            <AppIcon name="alert-circle" :size="16" />
            <span>刷新失败：{{ listError }}。当前显示的可能不是最新数据。</span>
            <button type="button" class="text-btn" :disabled="listLoading" @click="refreshAll">重试</button>
          </div>

          <div v-if="listLoading && !reports.length" class="skeleton-list" role="status" aria-live="polite">
            <span class="sr-only">正在加载举报列表…</span>
            <div v-for="n in 3" :key="n" class="skeleton-card" aria-hidden="true">
              <div class="sk-row">
                <span class="sk-block sk-pill tiny"></span>
                <span class="sk-block sk-pill"></span>
                <span class="sk-block sk-pill short"></span>
              </div>
              <div class="sk-block sk-title"></div>
              <div class="sk-block sk-line"></div>
              <div class="sk-block sk-line w-70"></div>
              <div class="sk-row sk-footer">
                <span class="sk-block sk-pill short"></span>
                <span class="sk-block sk-btn"></span>
              </div>
            </div>
          </div>

          <div v-else-if="listError && !reports.length" class="state-box list-state" role="alert">
            <div class="state-emoji" aria-hidden="true">📡</div>
            <h2>举报列表加载失败</h2>
            <p>{{ listError }}</p>
            <div class="state-actions">
              <button type="button" class="btn btn-primary" :disabled="listLoading || statsLoading" @click="refreshAll">
                <AppIcon name="restore" :size="16" />
                重新加载
              </button>
            </div>
          </div>

          <div v-else-if="!reports.length" class="state-box list-state">
            <div class="state-emoji" aria-hidden="true">{{ emptyState.emoji }}</div>
            <h2>{{ emptyState.title }}</h2>
            <p>{{ emptyState.desc }}</p>
            <div class="state-actions">
              <button v-if="currentType !== 'ALL'" type="button" class="btn btn-outline btn-sm" @click="clearTypeFilter">
                查看全部类型
              </button>
              <button v-if="currentStatus !== 'PENDING'" type="button" class="btn btn-primary btn-sm" @click="setStatus('PENDING')">
                <AppIcon name="shield" :size="15" />
                查看待处理举报
              </button>
            </div>
          </div>

          <template v-else>
            <ul class="report-list" :class="{ 'is-refreshing': listLoading }" :aria-busy="listLoading">
              <li
                v-for="report in reports"
                :key="report.id"
                class="report-card"
                :class="`status-${statusTone(report.status)}`"
              >
                <header class="card-top">
                  <div class="card-tags">
                    <span class="report-id">举报 #{{ report.id }}</span>
                    <span class="status-pill" :class="`status-${statusTone(report.status)}`">
                      <span class="status-dot" aria-hidden="true"></span>
                      {{ statusText(report.status) }}
                    </span>
                    <span class="type-tag" :class="report.targetType === 'COMMENT' ? 'type-comment' : 'type-post'">
                      <AppIcon :name="report.targetType === 'COMMENT' ? 'comment' : 'book'" :size="13" />
                      {{ typeLabel(report) }}
                    </span>
                    <span class="reason-tag">
                      <AppIcon name="alert-circle" :size="13" />
                      {{ report.reason || '未填写原因' }}
                    </span>
                  </div>
                  <time class="report-time" :datetime="report.createdAt || undefined">
                    <AppIcon name="clock" :size="14" />
                    {{ formatTime(report.createdAt) }}
                  </time>
                </header>

                <div class="card-main">
                  <div class="target-box" :class="{ 'is-gone': isGoneTarget(report) }">
                    <div class="target-box-head">
                      <span class="box-eyebrow">
                        <AppIcon :name="report.targetType === 'COMMENT' ? 'comment' : 'book'" :size="14" />
                        {{ report.targetType === 'COMMENT' ? '被举报评论快照' : '被举报帖子快照' }}
                      </span>
                    </div>
                    <h3 class="target-title" :title="report.targetTitle || ''">{{ report.targetTitle || '（无标题内容）' }}</h3>
                    <p class="target-snippet" :title="report.targetSnippet || ''">
                      {{ report.targetSnippet || '（内容没有可展示的摘要）' }}
                    </p>
                    <div class="target-meta">
                      <div class="author-chip">
                        <template v-if="report.targetAuthor">
                          <UserAvatar :user="report.targetAuthor" :size="28" />
                          <span class="author-name">{{ displayName(report.targetAuthor) }}</span>
                          <span v-if="hasSeparateHandle(report.targetAuthor)" class="author-handle">@{{ report.targetAuthor.username }}</span>
                        </template>
                        <template v-else>
                          <span class="author-avatar-fallback" aria-hidden="true"><AppIcon name="user" :size="15" /></span>
                          <span class="author-name muted">作者信息不可用</span>
                        </template>
                        <span class="meta-sep" aria-hidden="true">·</span>
                        <span class="meta-role">被举报作者</span>
                      </div>
                      <RouterLink
                        v-if="canViewTarget(report)"
                        :to="`/post/${report.postId}`"
                        target="_blank"
                        rel="noopener noreferrer"
                        class="view-link"
                        :aria-label="`在新窗口查看被举报的${typeLabel(report)}`"
                      >
                        查看被举报内容
                        <AppIcon name="external-link" :size="14" />
                      </RouterLink>
                      <span v-else class="view-gone">
                        <AppIcon name="alert-circle" :size="14" />
                        目标已删除，无法查看
                      </span>
                    </div>
                  </div>

                  <div class="report-info">
                    <div class="info-block">
                      <span class="info-label">举报详情</span>
                      <p v-if="report.detail" class="report-detail">{{ report.detail }}</p>
                      <p v-else class="report-detail is-empty">举报人未填写补充说明</p>
                    </div>
                    <div class="reporter-row">
                      <span class="reporter-avatar">
                        <UserAvatar v-if="report.reporter" :user="report.reporter" :size="24" />
                        <AppIcon v-else name="user" :size="14" />
                      </span>
                      <span class="reporter-text">
                        <span class="info-label">举报人</span>
                        <span class="reporter-name">{{ displayName(report.reporter) }}</span>
                        <span v-if="hasSeparateHandle(report.reporter)" class="reporter-handle">@{{ report.reporter.username }}</span>
                      </span>
                    </div>
                  </div>
                </div>

                <footer class="card-footer">
                  <template v-if="report.status === 'PENDING'">
                    <p class="pending-hint">
                      <AppIcon name="info" :size="15" />
                      核实内容后请选择处理方式；每次处理都会留下处理人、时间与备注。
                    </p>
                    <div class="card-actions">
                      <button
                        type="button"
                        class="btn btn-outline btn-sm action-btn"
                        :disabled="listLoading || handling"
                        @click="openActionDialog(report, 'DISMISS')"
                      >
                        <AppIcon name="shield" :size="15" />
                        驳回举报
                      </button>
                      <button
                        type="button"
                        class="btn btn-danger-solid btn-sm action-btn"
                        :disabled="listLoading || handling"
                        @click="openActionDialog(report, 'DELETE')"
                      >
                        <AppIcon name="trash" :size="15" />
                        确认违规并删除
                      </button>
                    </div>
                  </template>

                  <div
                    v-else
                    class="resolution-box"
                    :class="report.status === 'DISMISSED' ? 'res-dismissed' : 'res-resolved'"
                  >
                    <div class="resolution-head">
                      <span class="resolution-icon" aria-hidden="true">
                        <AppIcon :name="report.status === 'DISMISSED' ? 'shield' : 'check-circle'" :size="17" />
                      </span>
                      <div class="resolution-copy">
                        <p class="resolution-title">
                          {{ report.status === 'DISMISSED' ? '举报已驳回 · 维持内容原状' : '已确认违规 · 内容已处置' }}
                        </p>
                        <p class="resolution-note">{{ resolutionText(report) }}</p>
                      </div>
                    </div>
                    <dl class="resolution-meta">
                      <div>
                        <dt>处理结果</dt>
                        <dd>{{ report.status === 'DISMISSED' ? '驳回举报' : '删除被举报内容' }}</dd>
                      </div>
                      <div>
                        <dt>处理人</dt>
                        <dd>{{ displayName(report.handledBy, '管理员') }}</dd>
                      </div>
                      <div>
                        <dt>处理时间</dt>
                        <dd>
                          <time v-if="report.handledAt" :datetime="report.handledAt">{{ formatTime(report.handledAt) }}</time>
                          <span v-else>—</span>
                        </dd>
                      </div>
                    </dl>
                  </div>
                </footer>
              </li>
            </ul>

            <nav v-if="total > 0" class="admin-pagination" aria-label="举报列表分页">
              <span class="pagination-info">
                共 {{ total }} 条 · 第 {{ currentPage }} / {{ totalPages }} 页
              </span>
              <div class="pager">
                <button
                  type="button"
                  class="pager-btn pager-arrow"
                  aria-label="上一页"
                  :disabled="currentPage <= 1 || listLoading"
                  @click="goToPage(currentPage - 1)"
                >
                  <AppIcon name="chevron-left" :size="16" />
                </button>
                <template v-for="item in pageItems" :key="item">
                  <span v-if="typeof item === 'string'" class="pager-ellipsis" aria-hidden="true">…</span>
                  <button
                    v-else
                    type="button"
                    class="pager-btn"
                    :class="{ active: item === currentPage }"
                    :aria-current="item === currentPage ? 'page' : undefined"
                    :aria-label="`第 ${item} 页`"
                    :disabled="listLoading"
                    @click="goToPage(item)"
                  >
                    {{ item }}
                  </button>
                </template>
                <button
                  type="button"
                  class="pager-btn pager-arrow"
                  aria-label="下一页"
                  :disabled="currentPage >= totalPages || listLoading"
                  @click="goToPage(currentPage + 1)"
                >
                  <AppIcon name="chevron-right" :size="16" />
                </button>
              </div>
            </nav>
          </template>
        </section>
      </template>
    </div>

    <Teleport to="body">
      <Transition name="handle-modal">
        <div
          v-if="actionDialog.open"
          class="handle-overlay"
          role="presentation"
          @mousedown="onDialogOverlayMousedown"
          @click.self="onDialogOverlayClick"
        >
          <div
            ref="handleDialogRef"
            class="handle-dialog"
            role="dialog"
            aria-modal="true"
            :aria-labelledby="handleTitleId"
            :aria-describedby="handleDescId"
            tabindex="-1"
            @keydown="onDialogKeydown"
          >
            <div class="handle-accent" :class="{ 'is-danger': isDeleteAction }" aria-hidden="true"></div>

            <header class="handle-head">
              <span class="handle-icon" :class="isDeleteAction ? 'is-danger' : 'is-indigo'" aria-hidden="true">
                <AppIcon :name="isDeleteAction ? 'trash' : 'shield'" :size="21" />
              </span>
              <div class="handle-heading">
                <p class="handle-eyebrow">处理举报 #{{ actionDialog.report ? actionDialog.report.id : '' }}</p>
                <h2 :id="handleTitleId" class="handle-title">{{ handleTitle }}</h2>
              </div>
              <button
                type="button"
                class="handle-close"
                aria-label="关闭处理弹窗"
                :disabled="handling"
                @click="requestCloseActionDialog"
              >
                <AppIcon name="close" :size="18" />
              </button>
            </header>

            <div class="handle-body">
              <p :id="handleDescId" class="handle-desc">{{ handleDesc }}</p>

              <div class="handle-target">
                <span class="type-tag" :class="dialogTargetType === 'COMMENT' ? 'type-comment' : 'type-post'">
                  <AppIcon :name="dialogTargetType === 'COMMENT' ? 'comment' : 'book'" :size="13" />
                  {{ dialogTargetType === 'COMMENT' ? '评论' : '帖子' }}
                </span>
                <span class="handle-target-title" :title="dialogTargetTitle">{{ dialogTargetTitle }}</span>
              </div>

              <p v-if="isDeleteAction" class="delete-warning" role="note">
                <AppIcon name="alert-circle" :size="16" />
                <span>{{ deleteWarning }}</span>
              </p>
              <p v-else class="dismiss-note" role="note">
                <AppIcon name="info" :size="16" />
                <span>驳回不会改变被举报内容，但会留下处理记录。请确认已核实举报不成立。</span>
              </p>

              <div class="note-field">
                <div class="note-head">
                  <label :for="handleNoteId" class="field-label">
                    处理备注
                    <span class="optional">选填</span>
                  </label>
                  <span class="field-count" :class="{ 'is-limit': note.length >= NOTE_MAX }" aria-hidden="true">
                    {{ note.length }}/{{ NOTE_MAX }}
                  </span>
                </div>
                <textarea
                  :id="handleNoteId"
                  v-model="note"
                  class="textarea handle-textarea"
                  rows="4"
                  :maxlength="NOTE_MAX"
                  :disabled="handling"
                  :placeholder="isDeleteAction ? DEFAULT_DELETE_NOTE : DEFAULT_DISMISS_NOTE"
                  :aria-describedby="handleNoteHintId"
                ></textarea>
                <p :id="handleNoteHintId" class="field-hint">{{ noteHint }}</p>
              </div>

              <p v-if="dialogError" class="handle-error" role="alert" aria-live="assertive">
                <AppIcon name="alert-circle" :size="16" />
                <span>{{ dialogError }}</span>
              </p>
            </div>

            <footer class="handle-actions">
              <button type="button" class="btn btn-outline" :disabled="handling" @click="requestCloseActionDialog">
                取消
              </button>
              <button
                type="button"
                class="btn handle-confirm"
                :class="isDeleteAction ? 'btn-danger-solid' : 'btn-primary'"
                :disabled="handling || note.length > NOTE_MAX"
                @click="confirmHandle"
              >
                <span v-if="handling" class="spinner"></span>
                <AppIcon v-else :name="isDeleteAction ? 'trash' : 'check'" :size="16" />
                {{ handling ? '处理中…' : isDeleteAction ? '确认删除内容' : '确认驳回举报' }}
              </button>
            </footer>
          </div>
        </div>
      </Transition>
    </Teleport>
  </div>
</template>

<style scoped>
.admin-page {
  min-height: calc(100vh - var(--navbar-height));
  padding-bottom: 28px;
}

/* ---------- 深紫 / 深蓝渐变 Hero（沿用管理员工作台视觉） ---------- */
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
  max-width: 620px;
  min-width: 0;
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
  margin: 13px 0 0;
  color: #fff;
  font-size: clamp(1.8rem, 3vw, 2.45rem);
  font-weight: 800;
  letter-spacing: 0.01em;
  line-height: 1.3;
}

.admin-hero-copy p {
  margin: 9px 0 0;
  color: rgba(224, 231, 255, 0.78);
  font-size: 0.94rem;
  line-height: 1.85;
}

.hero-links {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 242px;
  max-width: 100%;
  padding: 12px;
  border: 1px solid rgba(255, 255, 255, 0.13);
  border-radius: 20px;
  background: rgba(255, 255, 255, 0.075);
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.1);
  backdrop-filter: blur(12px);
}

.hero-link {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
  padding: 10px 12px;
  border-radius: 13px;
  background: rgba(15, 23, 42, 0.22);
  color: #fff;
  text-decoration: none;
  transition: background var(--transition), transform var(--transition);
}

.hero-link:hover {
  background: rgba(99, 102, 241, 0.34);
  color: #fff;
  text-decoration: none;
  transform: translateX(2px);
}

.hero-link-icon {
  display: grid;
  place-items: center;
  width: 34px;
  height: 34px;
  flex-shrink: 0;
  border-radius: 10px;
  background: rgba(129, 140, 248, 0.22);
  color: #c7d2fe;
}

.hero-link-text {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-width: 0;
  line-height: 1.4;
}

.hero-link-text strong {
  color: #fff;
  font-size: 0.9rem;
  font-weight: 700;
}

.hero-link-text small {
  color: rgba(224, 231, 255, 0.62);
  font-size: 0.72rem;
  white-space: nowrap;
}

.hero-link-arrow {
  flex-shrink: 0;
  color: rgba(199, 210, 254, 0.65);
  transition: transform var(--transition);
}

.hero-link:hover .hero-link-arrow {
  transform: translateX(3px);
}

.admin-body {
  position: relative;
  z-index: 2;
  margin-top: -46px;
}

.denied-panel {
  padding: 28px 20px;
  border: 1px solid rgba(226, 232, 240, 0.9);
  border-radius: 22px;
  background: #fff;
  box-shadow: 0 18px 40px rgba(30, 27, 75, 0.14);
}

/* ---------- 统计卡片 ---------- */
.stats-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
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
  font-family: inherit;
  text-align: left;
  cursor: pointer;
  box-shadow: 0 12px 30px rgba(30, 27, 75, 0.1);
  transition: transform var(--transition), box-shadow var(--transition), border-color var(--transition);
}

.stat-card:hover {
  transform: translateY(-2px);
  border-color: #c7d2fe;
  box-shadow: 0 15px 34px rgba(30, 27, 75, 0.14);
}

.stat-card:focus-visible {
  outline: 3px solid rgba(79, 70, 229, 0.4);
  outline-offset: 2px;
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
  font-variant-numeric: tabular-nums;
}

.stat-number-skeleton {
  display: inline-block;
  width: 44px;
  height: 22px;
  margin: 4px 0 3px;
  border-radius: 6px;
  background: linear-gradient(90deg, #eef2f7 25%, #f8fafc 37%, #eef2f7 63%);
  background-size: 400% 100%;
  animation: sk-shimmer 1.4s ease infinite;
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
.stat-card:focus-visible .stat-arrow,
.stat-card.active .stat-arrow {
  opacity: 0.75;
  transform: translateX(0);
}

.tone-amber .stat-icon {
  background: #fff7ed;
  color: #d97706;
}

.tone-green .stat-icon {
  background: #ecfdf5;
  color: #059669;
}

.tone-slate .stat-icon {
  background: #f1f5f9;
  color: #64748b;
}

.tone-indigo .stat-icon {
  background: #eef2ff;
  color: #4f46e5;
}

.tone-amber.active .stat-icon {
  background: #fef3c7;
  color: #b45309;
}

.stats-error {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  margin: 12px 2px 0;
  padding: 8px 12px;
  border: 1px solid #fde68a;
  border-radius: 11px;
  background: #fffbeb;
  color: #92400e;
  font-size: 0.8rem;
  line-height: 1.6;
}

.stats-error .text-btn {
  margin-left: auto;
  color: #92400e;
  text-decoration: underline;
}

/* ---------- 队列面板 ---------- */
.queue-panel {
  margin-top: 16px;
  overflow: hidden;
  border: 1px solid rgba(226, 232, 240, 0.9);
  border-radius: 22px;
  background: #fff;
  box-shadow: 0 14px 36px rgba(30, 27, 75, 0.08);
}

.panel-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
  padding: 20px 22px 14px;
}

.panel-title {
  display: flex;
  align-items: flex-start;
  gap: 11px;
  min-width: 0;
}

.panel-title-icon {
  display: inline-grid;
  place-items: center;
  width: 40px;
  height: 40px;
  flex-shrink: 0;
  border-radius: 13px;
  background: var(--color-primary-soft);
  color: var(--color-primary);
}

.panel-title h2 {
  margin: 1px 0 0;
  color: var(--color-text);
  font-size: 1.08rem;
  font-weight: 800;
  line-height: 1.4;
}

.panel-title p {
  margin: 3px 0 0;
  color: var(--color-text-secondary);
  font-size: 0.8rem;
  line-height: 1.5;
}

.panel-title p strong {
  color: var(--color-primary-dark);
  font-weight: 800;
  font-variant-numeric: tabular-nums;
}

.panel-head-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.refresh-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  white-space: nowrap;
}

.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
  padding: 0 22px 16px;
  border-bottom: 1px solid #eef2f7;
}

.status-tabs {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px;
  padding: 4px;
  border-radius: 14px;
  background: #f1f5f9;
}

.status-tab {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  padding: 7px 12px;
  border: none;
  border-radius: 10px;
  background: transparent;
  color: var(--color-text-secondary);
  font-family: inherit;
  font-size: 0.83rem;
  font-weight: 600;
  line-height: 1.4;
  white-space: nowrap;
  cursor: pointer;
  transition: background var(--transition), color var(--transition), box-shadow var(--transition);
}

.status-tab:hover {
  color: var(--color-text);
  background: rgba(255, 255, 255, 0.7);
}

.status-tab:focus-visible {
  outline: 2px solid var(--color-primary);
  outline-offset: 2px;
}

.status-tab.active {
  color: var(--color-primary-dark);
  background: #fff;
  box-shadow: 0 2px 6px rgba(30, 27, 75, 0.1);
}

.tab-dot {
  width: 7px;
  height: 7px;
  flex-shrink: 0;
  border-radius: 50%;
  background: currentColor;
  opacity: 0.75;
}

.dot-pending {
  background: #f59e0b;
}

.dot-resolved {
  background: #10b981;
}

.dot-dismissed {
  background: #94a3b8;
}

.dot-all {
  background: #6366f1;
}

.tab-count {
  min-width: 20px;
  padding: 1px 6px;
  border-radius: 999px;
  background: rgba(100, 116, 139, 0.12);
  color: inherit;
  font-size: 0.69rem;
  font-weight: 700;
  line-height: 1.5;
  text-align: center;
  font-variant-numeric: tabular-nums;
}

.status-tab.active .tab-count {
  background: var(--color-primary-soft);
}

.type-filter {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.type-filter-label {
  color: var(--color-text-secondary);
  font-size: 0.8rem;
  font-weight: 600;
  white-space: nowrap;
}

.type-select {
  width: auto;
  min-width: 112px;
  padding-top: 7px;
  padding-bottom: 7px;
  font-size: 0.84rem;
}

.refreshing-note {
  display: flex;
  align-items: center;
  gap: 7px;
  padding: 9px 22px 0;
  color: var(--color-text-secondary);
  font-size: 0.78rem;
}

.list-error {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin: 14px 22px 0;
  padding: 10px 12px;
  border: 1px solid #fecaca;
  border-radius: 12px;
  background: #fef2f2;
  color: #b91c1c;
  font-size: 0.82rem;
  line-height: 1.6;
}

.list-error .text-btn {
  margin-left: auto;
  color: #b91c1c;
  text-decoration: underline;
}

/* ---------- 加载骨架 ---------- */
.skeleton-list {
  display: flex;
  flex-direction: column;
  gap: 14px;
  padding: 16px 22px 18px;
}

.skeleton-card {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 16px;
  border: 1px solid #eef2f7;
  border-radius: 18px;
  background: #fff;
}

.sk-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.sk-footer {
  justify-content: flex-end;
  margin-top: 4px;
}

.sk-block {
  display: block;
  border-radius: 8px;
  background: linear-gradient(90deg, #eef2f7 25%, #f8fafc 37%, #eef2f7 63%);
  background-size: 400% 100%;
  animation: sk-shimmer 1.4s ease infinite;
}

.sk-pill {
  width: 68px;
  height: 22px;
  border-radius: 999px;
}

.sk-pill.short {
  width: 52px;
}

.sk-pill.tiny {
  width: 34px;
}

.sk-title {
  width: 42%;
  height: 20px;
  margin-top: 6px;
}

.sk-line {
  width: 100%;
  height: 12px;
}

.sk-line.w-70 {
  width: 70%;
}

.sk-btn {
  width: 124px;
  height: 32px;
  border-radius: 10px;
}

@keyframes sk-shimmer {
  0% {
    background-position: 100% 50%;
  }
  100% {
    background-position: 0 50%;
  }
}

/* ---------- 空态 / 错误态 ---------- */
.list-state {
  margin: 20px 22px 24px;
  padding: 40px 20px;
  border: 1px dashed #dbe3f5;
  border-radius: 16px;
  background: linear-gradient(180deg, #fbfcff, #f8f9ff);
}

.list-state h2 {
  color: var(--color-text);
  font-size: 1.05rem;
  font-weight: 800;
}

.list-state p {
  max-width: 480px;
  margin-left: auto;
  margin-right: auto;
  color: var(--color-text-secondary);
  font-size: 0.84rem;
  line-height: 1.75;
}

/* ---------- 举报卡片 ---------- */
.report-list {
  display: flex;
  flex-direction: column;
  gap: 14px;
  margin: 0;
  padding: 16px 22px 6px;
  list-style: none;
  transition: opacity var(--transition);
}

.report-list.is-refreshing {
  opacity: 0.72;
}

.report-card {
  position: relative;
  min-width: 0;
  overflow: hidden;
  border: 1px solid #e8ecf5;
  border-left: 4px solid #f59e0b;
  border-radius: 18px;
  background: linear-gradient(180deg, #ffffff 0%, #fcfdff 100%);
  box-shadow: 0 4px 14px rgba(30, 27, 75, 0.05);
  transition: border-color var(--transition), box-shadow var(--transition);
}

.report-card:hover {
  box-shadow: 0 10px 26px rgba(30, 27, 75, 0.09);
}

.report-card.status-resolved {
  border-left-color: #10b981;
}

.report-card.status-dismissed {
  border-left-color: #94a3b8;
}

.card-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 10px;
  padding: 12px 16px 0;
}

.card-tags {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  min-width: 0;
}

.report-id {
  color: var(--color-text-muted);
  font-size: 0.74rem;
  font-weight: 700;
  letter-spacing: 0.02em;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

.status-pill,
.type-tag,
.reason-tag {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  max-width: 100%;
  padding: 3px 9px;
  border-radius: 999px;
  font-size: 0.73rem;
  font-weight: 700;
  line-height: 1.5;
}

.status-pill {
  white-space: nowrap;
}

.status-pill.status-pending {
  background: #fff7ed;
  color: #c2410c;
  box-shadow: inset 0 0 0 1px #fed7aa;
}

.status-pill.status-resolved {
  background: #ecfdf5;
  color: #047857;
  box-shadow: inset 0 0 0 1px #a7f3d0;
}

.status-pill.status-dismissed {
  background: #f1f5f9;
  color: #475569;
  box-shadow: inset 0 0 0 1px #cbd5e1;
}

.status-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: currentColor;
}

.type-tag {
  white-space: nowrap;
}

.type-tag.type-post {
  background: #eef2ff;
  color: #4338ca;
}

.type-tag.type-comment {
  background: #f5f3ff;
  color: #7c3aed;
  box-shadow: inset 0 0 0 1px #ddd6fe;
}

.reason-tag {
  min-width: 0;
  border-radius: 9px;
  background: #fff1f2;
  color: #be123c;
  box-shadow: inset 0 0 0 1px #fecdd3;
  white-space: normal;
  overflow-wrap: anywhere;
}

.reason-tag .app-icon {
  flex-shrink: 0;
}

.report-time {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  color: var(--color-text-muted);
  font-size: 0.75rem;
  white-space: nowrap;
}

.card-main {
  display: grid;
  grid-template-columns: minmax(0, 1.05fr) minmax(0, 0.95fr);
  gap: 14px;
  padding: 10px 16px 14px;
}

.target-box {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
  padding: 12px 14px;
  border: 1px solid #e0e7ff;
  border-radius: 14px;
  background: linear-gradient(135deg, #f8f9ff 0%, #f5f3ff 100%);
}

.target-box.is-gone {
  border-color: #e2e8f0;
  background: linear-gradient(135deg, #f8fafc, #f1f5f9);
}

.target-box-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.box-eyebrow {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  color: var(--color-primary-dark);
  font-size: 0.71rem;
  font-weight: 700;
  letter-spacing: 0.03em;
}

.target-box.is-gone .box-eyebrow {
  color: var(--color-text-secondary);
}

.target-title {
  display: -webkit-box;
  margin: 0;
  overflow: hidden;
  color: var(--color-text);
  font-size: 0.98rem;
  font-weight: 800;
  line-height: 1.5;
  overflow-wrap: anywhere;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
}

.target-box.is-gone .target-title {
  color: var(--color-text-secondary);
}

.target-snippet {
  display: -webkit-box;
  margin: 0;
  overflow: hidden;
  color: var(--color-text-secondary);
  font-size: 0.82rem;
  line-height: 1.75;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  -webkit-line-clamp: 3;
  -webkit-box-orient: vertical;
}

.target-meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 2px;
  padding-top: 8px;
  border-top: 1px dashed #dbe3f5;
}

.author-chip {
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  min-width: 0;
  color: var(--color-text-secondary);
  font-size: 0.76rem;
  line-height: 1.5;
}

.author-name {
  max-width: 160px;
  overflow: hidden;
  color: var(--color-text);
  font-weight: 600;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.author-name.muted {
  color: var(--color-text-muted);
  font-weight: 500;
}

.author-handle,
.reporter-handle {
  color: var(--color-text-muted);
  font-size: 0.73rem;
  overflow-wrap: anywhere;
}

.meta-sep {
  color: #cbd5e1;
}

.meta-role {
  color: var(--color-text-muted);
  font-size: 0.71rem;
  white-space: nowrap;
}

.author-avatar-fallback {
  display: inline-grid;
  place-items: center;
  width: 28px;
  height: 28px;
  flex-shrink: 0;
  border-radius: 50%;
  background: #e2e8f0;
  color: #64748b;
}

.view-link {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 4px 8px;
  border-radius: 8px;
  background: rgba(255, 255, 255, 0.75);
  color: var(--color-primary);
  font-size: 0.77rem;
  font-weight: 700;
  text-decoration: none;
  white-space: nowrap;
  transition: background var(--transition), color var(--transition);
}

.view-link:hover {
  background: #fff;
  color: var(--color-primary-dark);
  text-decoration: none;
}

.view-link:focus-visible {
  outline: 2px solid var(--color-primary);
  outline-offset: 2px;
}

.view-gone {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  color: var(--color-text-muted);
  font-size: 0.75rem;
  white-space: nowrap;
}

.report-info {
  display: flex;
  flex-direction: column;
  gap: 10px;
  min-width: 0;
  padding: 2px 2px 0;
}

.info-label {
  display: inline-block;
  color: var(--color-text-muted);
  font-size: 0.71rem;
  font-weight: 700;
  letter-spacing: 0.04em;
}

.report-detail {
  margin: 4px 0 0;
  color: var(--color-text);
  font-size: 0.87rem;
  line-height: 1.75;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.report-detail.is-empty {
  color: var(--color-text-muted);
}

.reporter-row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: auto;
  padding-top: 8px;
  border-top: 1px dashed #e8ecf5;
}

.reporter-avatar {
  display: inline-grid;
  place-items: center;
  width: 24px;
  height: 24px;
  flex-shrink: 0;
  overflow: hidden;
  border-radius: 50%;
  background: #f1f5f9;
  color: var(--color-text-muted);
}

.reporter-text {
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 4px 6px;
  min-width: 0;
  font-size: 0.77rem;
}

.reporter-name {
  color: var(--color-text);
  font-weight: 600;
  overflow-wrap: anywhere;
}

.card-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px 12px;
  padding: 11px 16px 13px;
  border-top: 1px solid #f1f5f9;
  background: #fbfcff;
}

.pending-hint {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  flex: 1 1 220px;
  min-width: 0;
  margin: 0;
  color: var(--color-text-secondary);
  font-size: 0.77rem;
  line-height: 1.6;
}

.pending-hint .app-icon {
  flex-shrink: 0;
  margin-top: 2px;
  color: var(--color-text-muted);
}

.card-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-left: auto;
}

.action-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 5px;
  white-space: nowrap;
}

.action-btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

/* ---------- 只读处理结论 ---------- */
.resolution-box {
  display: flex;
  flex: 1 1 100%;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
  padding: 11px 13px;
  border: 1px solid;
  border-radius: 13px;
}

.resolution-box.res-resolved {
  border-color: #a7f3d0;
  background: linear-gradient(135deg, #f0fdf9, #ecfdf5);
}

.resolution-box.res-dismissed {
  border-color: #e2e8f0;
  background: linear-gradient(135deg, #f8fafc, #f1f5f9);
}

.resolution-head {
  display: flex;
  align-items: flex-start;
  gap: 8px;
}

.resolution-icon {
  display: inline-grid;
  place-items: center;
  width: 28px;
  height: 28px;
  flex-shrink: 0;
  border-radius: 9px;
}

.res-resolved .resolution-icon {
  background: #d1fae5;
  color: #047857;
}

.res-dismissed .resolution-icon {
  background: #e2e8f0;
  color: #475569;
}

.resolution-copy {
  flex: 1;
  min-width: 0;
}

.resolution-title {
  margin: 0;
  color: #065f46;
  font-size: 0.79rem;
  font-weight: 700;
  line-height: 1.55;
}

.res-dismissed .resolution-title {
  color: #334155;
}

.resolution-note {
  margin: 3px 0 0;
  color: var(--color-text);
  font-size: 0.84rem;
  line-height: 1.7;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.resolution-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 18px;
  margin: 0;
  padding: 7px 0 0 36px;
  border-top: 1px dashed rgba(100, 116, 139, 0.2);
}

.resolution-meta > div {
  display: flex;
  align-items: baseline;
  gap: 6px;
  min-width: 0;
  font-size: 0.74rem;
  line-height: 1.6;
}

.resolution-meta dt {
  flex-shrink: 0;
  color: var(--color-text-muted);
}

.resolution-meta dd {
  margin: 0;
  color: var(--color-text-secondary);
  font-weight: 600;
  overflow-wrap: anywhere;
}

/* ---------- 分页 ---------- */
.admin-pagination {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px 12px;
  padding: 14px 22px 18px;
}

.pagination-info {
  color: var(--color-text-secondary);
  font-size: 0.76rem;
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}

.pager {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 5px;
}

.pager-btn {
  display: inline-grid;
  place-items: center;
  min-width: 32px;
  height: 32px;
  padding: 0 8px;
  border: 1px solid var(--color-border);
  border-radius: 9px;
  background: #fff;
  color: var(--color-text-secondary);
  font-family: inherit;
  font-size: 0.8rem;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  cursor: pointer;
  transition: border-color var(--transition), background var(--transition), color var(--transition),
    box-shadow var(--transition);
}

.pager-btn:hover:not(:disabled):not(.active) {
  border-color: #c7d2fe;
  background: #f8f9ff;
  color: var(--color-primary-dark);
}

.pager-btn.active {
  border-color: var(--color-primary);
  background: var(--color-primary);
  color: #fff;
  box-shadow: 0 4px 10px rgba(79, 70, 229, 0.25);
}

.pager-btn:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}

.pager-btn:focus-visible {
  outline: 2px solid var(--color-primary);
  outline-offset: 2px;
}

.pager-arrow {
  padding: 0;
}

.pager-ellipsis {
  display: inline-grid;
  place-items: center;
  width: 20px;
  height: 32px;
  color: var(--color-text-muted);
  font-size: 0.8rem;
}

/* ---------- 统一处理弹窗 ---------- */
.handle-overlay {
  position: fixed;
  inset: 0;
  z-index: 340;
  display: flex;
  align-items: flex-start;
  justify-content: center;
  padding: 24px 16px;
  overflow-y: auto;
  overscroll-behavior: contain;
  background: rgba(15, 23, 42, 0.58);
  backdrop-filter: blur(6px);
  -webkit-backdrop-filter: blur(6px);
}

.handle-dialog {
  position: relative;
  width: 100%;
  max-width: 524px;
  min-width: 0;
  margin: auto;
  overflow: hidden;
  border: 1px solid rgba(226, 232, 240, 0.9);
  border-radius: 24px;
  background: #fff;
  box-shadow: 0 30px 80px rgba(30, 27, 75, 0.38);
  outline: none;
}

.handle-accent {
  height: 5px;
  background: var(--gradient-brand);
}

.handle-accent.is-danger {
  background: linear-gradient(90deg, #f97316 0%, #ef4444 55%, #be123c 100%);
}

.handle-head {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  padding: 20px 20px 0 22px;
}

.handle-icon {
  display: grid;
  place-items: center;
  width: 44px;
  height: 44px;
  flex-shrink: 0;
  border-radius: 14px;
}

.handle-icon.is-danger {
  background: #fef2f2;
  color: #dc2626;
  box-shadow: inset 0 0 0 1px #fecaca;
}

.handle-icon.is-indigo {
  background: #eef2ff;
  color: #4f46e5;
  box-shadow: inset 0 0 0 1px #c7d2fe;
}

.handle-heading {
  flex: 1;
  min-width: 0;
  padding-top: 1px;
}

.handle-eyebrow {
  margin: 0;
  color: var(--color-primary);
  font-size: 0.72rem;
  font-weight: 700;
  letter-spacing: 0.05em;
}

.handle-title {
  margin: 3px 0 0;
  color: var(--color-text);
  font-size: 1.16rem;
  font-weight: 800;
  line-height: 1.4;
  overflow-wrap: anywhere;
}

.handle-close {
  display: inline-grid;
  place-items: center;
  width: 32px;
  height: 32px;
  flex-shrink: 0;
  margin-top: -2px;
  margin-right: -4px;
  border: none;
  border-radius: 10px;
  background: transparent;
  color: var(--color-text-muted);
  cursor: pointer;
  transition: background var(--transition), color var(--transition);
}

.handle-close:hover:not(:disabled) {
  background: #f1f5f9;
  color: var(--color-text);
}

.handle-close:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}

.handle-body {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 12px 22px 18px;
}

.handle-desc {
  margin: 0;
  color: var(--color-text-secondary);
  font-size: 0.86rem;
  line-height: 1.8;
}

.handle-target {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  padding: 8px 10px;
  border: 1px solid #e8ecf5;
  border-radius: 11px;
  background: #f8fafc;
}

.handle-target-title {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  color: var(--color-text);
  font-size: 0.82rem;
  font-weight: 600;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.delete-warning,
.dismiss-note {
  display: flex;
  align-items: flex-start;
  gap: 7px;
  margin: 0;
  padding: 9px 11px;
  border: 1px solid;
  border-radius: 11px;
  font-size: 0.8rem;
  line-height: 1.7;
  overflow-wrap: anywhere;
}

.delete-warning {
  border-color: #fecaca;
  background: #fef2f2;
  color: #b91c1c;
}

.dismiss-note {
  border-color: #e0e7ff;
  background: #f8f9ff;
  color: #4338ca;
}

.delete-warning .app-icon,
.dismiss-note .app-icon {
  flex-shrink: 0;
  margin-top: 2px;
}

.note-field {
  min-width: 0;
}

.note-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 6px;
}

.note-head .field-label {
  color: var(--color-text);
  font-size: 0.86rem;
}

.note-head .optional {
  color: var(--color-text-muted);
  font-size: 0.73rem;
  font-weight: 400;
}

.note-head .field-count {
  color: var(--color-text-muted);
  font-size: 0.74rem;
  font-variant-numeric: tabular-nums;
}

.note-head .field-count.is-limit {
  color: #d97706;
  font-weight: 700;
}

.handle-textarea {
  min-height: 96px;
  font-size: 0.88rem;
  line-height: 1.7;
  resize: vertical;
}

.handle-textarea:disabled {
  background: #f8fafc;
  color: var(--color-text-secondary);
}

.handle-error {
  display: flex;
  align-items: flex-start;
  gap: 7px;
  margin: 0;
  padding: 9px 11px;
  border: 1px solid #fecaca;
  border-radius: 11px;
  background: #fef2f2;
  color: #b91c1c;
  font-size: 0.81rem;
  line-height: 1.6;
  overflow-wrap: anywhere;
}

.handle-error .app-icon {
  flex-shrink: 0;
  margin-top: 2px;
}

.handle-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  padding: 0 22px 20px;
}

.handle-actions .btn {
  min-width: 112px;
}

.handle-confirm {
  min-width: 148px;
}

.handle-modal-enter-active,
.handle-modal-leave-active {
  transition: opacity 0.2s ease;
}

.handle-modal-enter-active .handle-dialog,
.handle-modal-leave-active .handle-dialog {
  transition: transform 0.22s cubic-bezier(0.2, 0.8, 0.2, 1), opacity 0.22s ease;
}

.handle-modal-enter-from,
.handle-modal-leave-to {
  opacity: 0;
}

.handle-modal-enter-from .handle-dialog,
.handle-modal-leave-to .handle-dialog {
  opacity: 0;
  transform: translateY(14px) scale(0.97);
}

/* ---------- 响应式 ---------- */
@media (max-width: 1020px) {
  .admin-hero-inner {
    flex-direction: column;
    align-items: flex-start;
    gap: 20px;
  }

  .hero-links {
    flex-direction: row;
    flex-wrap: wrap;
    width: 100%;
    min-width: 0;
  }

  .hero-link {
    flex: 1 1 220px;
  }

  .card-main {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 860px) {
  .stats-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 12px;
  }

  .panel-head {
    padding: 18px 16px 12px;
  }

  .toolbar {
    padding: 0 16px 14px;
  }

  .refreshing-note {
    padding: 9px 16px 0;
  }

  .report-list {
    padding: 14px 16px 6px;
  }

  .skeleton-list {
    padding: 14px 16px 16px;
  }

  .list-error {
    margin: 12px 16px 0;
  }

  .list-state {
    margin: 16px;
    padding: 32px 16px;
  }

  .admin-pagination {
    padding: 12px 16px 16px;
  }

  .resolution-meta {
    padding-left: 0;
  }
}

@media (max-width: 720px) {
  .admin-hero {
    padding: 30px 0 76px;
  }

  .admin-hero-copy p {
    font-size: 0.88rem;
  }

  .hero-links {
    gap: 6px;
    padding: 8px;
  }

  .hero-link {
    padding: 9px 10px;
  }

  .hero-link-text small {
    display: none;
  }

  .admin-body {
    margin-top: -50px;
  }

  .stat-card {
    gap: 9px;
    padding: 13px 12px 12px;
    border-radius: 15px;
  }

  .stat-icon {
    width: 34px;
    height: 34px;
    border-radius: 10px;
  }

  .stat-number {
    font-size: 1.28rem;
  }

  .stat-hint {
    display: none;
  }

  .stat-number-skeleton {
    margin-bottom: 0;
  }

  .card-top {
    padding: 11px 12px 0;
  }

  .card-main {
    padding: 9px 12px 12px;
  }

  .card-footer {
    padding: 10px 12px 12px;
  }

  .report-time {
    font-size: 0.71rem;
  }

  .pending-hint {
    flex-basis: 100%;
  }

  .card-actions {
    width: 100%;
    margin-left: 0;
  }

  .card-actions .action-btn {
    flex: 1 1 0;
    min-width: 0;
    padding-left: 8px;
    padding-right: 8px;
    white-space: normal;
    line-height: 1.35;
  }

  .toolbar {
    align-items: stretch;
  }

  .status-tabs {
    width: 100%;
    justify-content: space-between;
  }

  .status-tab {
    flex: 1 1 auto;
    padding: 7px 8px;
  }

  .type-filter {
    width: 100%;
  }

  .type-select {
    flex: 1;
    min-width: 0;
  }

  .author-name {
    max-width: 130px;
  }

  .handle-overlay {
    padding: 14px 12px;
  }

  .handle-dialog {
    border-radius: 20px;
  }

  .handle-head {
    gap: 10px;
    padding: 17px 14px 0 16px;
  }

  .handle-title {
    font-size: 1.06rem;
  }

  .handle-body {
    padding: 11px 16px 16px;
  }

  .handle-actions {
    padding: 0 16px 18px;
  }

  .handle-actions .btn {
    flex: 1;
    min-width: 0;
  }

  .handle-confirm {
    min-width: 0;
  }

  .pagination-info {
    width: 100%;
    text-align: center;
    white-space: normal;
  }

  .pager {
    width: 100%;
    justify-content: center;
  }
}

@media (max-width: 420px) {
  .status-tab {
    gap: 4px;
    padding: 6px 6px;
    font-size: 0.78rem;
  }

  .tab-dot {
    display: none;
  }

  .tab-count {
    min-width: 18px;
    padding: 1px 5px;
    font-size: 0.66rem;
  }

  .hero-link-text strong {
    font-size: 0.86rem;
  }

  .status-pill,
  .type-tag,
  .reason-tag {
    font-size: 0.7rem;
    padding: 2px 7px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .sk-block,
  .stat-number-skeleton {
    animation: none;
  }

  .stat-card:hover {
    transform: none;
  }

  .hero-link:hover {
    transform: none;
  }

  .handle-modal-enter-from .handle-dialog,
  .handle-modal-leave-to .handle-dialog {
    transform: none;
  }
}
</style>
