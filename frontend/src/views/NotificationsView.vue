<script setup>
import { computed, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import AppIcon from '../components/AppIcon.vue'
import UserAvatar from '../components/UserAvatar.vue'
import { notificationApi } from '../api'
import { notificationState, notifyUnreadChanged, setUnreadCount } from '../store/notifications'
import { showToast } from '../store/toast'
import { timeAgo } from '../utils/format'

// 后端默认每页 20 条，这里用更小的页尺寸配合底部“加载更多”，让首屏在手机上更快出现。
const PAGE_SIZE = 12

// 通知类型 → 图标/色系/文案。未知类型走默认配置，避免后端新增枚举时整条渲染报错。
const TYPE_META = {
  COMMENT: { label: '评论', icon: 'comment', tone: 'indigo' },
  REPLY: { label: '回复', icon: 'reply', tone: 'violet' },
  LIKE: { label: '点赞', icon: 'heart', tone: 'rose' },
  FOLLOW: { label: '关注', icon: 'user', tone: 'cyan' },
  SYSTEM: { label: '系统', icon: 'info', tone: 'amber' },
}
const TYPE_META_DEFAULT = { label: '通知', icon: 'info', tone: 'slate' }
const FALLBACK_TEXT = {
  COMMENT: '评论了你的帖子',
  REPLY: '回复了你的评论',
  LIKE: '赞了你的帖子',
  FOLLOW: '关注了你',
  SYSTEM: '你有一条新的系统消息',
}

const router = useRouter()

const items = ref([])
const page = ref(0)
const pages = ref(0)
const total = ref(0)
const loading = ref(true)
const loadingMore = ref(false)
const error = ref('')
const loaded = ref(false)
const unreadOnly = ref(false)
const markingAll = ref(false)
// 正在请求“已读/删除”的通知 id（字符串化后存储，避免后端 id 数字/字符串类型不一致）。
const markingIds = reactive(new Set())
const deletingIds = reactive(new Set())
let listSeq = 0

const totalUnread = computed(() => Math.max(0, Number(notificationState.unreadCount) || 0))
const badgeCount = computed(() => (totalUnread.value > 99 ? '99+' : String(totalUnread.value)))
// 未读数以全局状态为准，但列表本身可能已经拿到了未读项；两者取并集避免按钮误禁用。
const hasUnread = computed(() => totalUnread.value > 0 || items.value.some((item) => !item.read))
const hasMore = computed(() => {
  if (pages.value > 0) return page.value < pages.value
  if (total.value > 0) return items.value.length < total.value
  return false
})

function typeKey(item) {
  return String((item && item.type) || '').toUpperCase()
}
function typeMeta(type) {
  return TYPE_META[String(type || '').toUpperCase()] || TYPE_META_DEFAULT
}
function actorName(item) {
  const actor = item && item.actor
  return (actor && (actor.nickname || actor.username)) || '一位用户'
}
function actorText(item) {
  if (!item.actor) return typeKey(item) === 'SYSTEM' ? '知享社区' : '系统消息'
  return actorName(item)
}
function fallbackText(item) {
  return FALLBACK_TEXT[typeKey(item)] || '你有一条新的通知'
}
/**
 * 通知正文。后端生成的 content 自带 actor 昵称（如“小明 评论了你的帖子《…》”），
 * 而列表顶部已经单独展示 actor 昵称；这里去掉重复的昵称前缀，避免同一条通知里昵称出现两次。
 * 文案不是以昵称开头时原样展示，不做其他改写。
 */
function bodyText(item) {
  const raw = typeof item.content === 'string' ? item.content.trim() : ''
  if (!raw) return fallbackText(item)
  const name = item.actor ? actorName(item) : ''
  if (name && raw.startsWith(name)) {
    const rest = raw.slice(name.length).replace(/^[\s:：,，]+/, '').trim()
    if (rest) return rest
  }
  return raw
}

/**
 * 通知点击后的去向：
 * - 关注类通知回到 actor 的主页；
 * - 评论/回复/点赞回到帖子（评论类带 #comments，由帖子详情页滚动到评论区）；
 * - 系统通知若关联了帖子（如举报处理结果）也回到该帖子，否则只做已读；
 * - 帖子已被删除等场景 postId 为空时，退回 actor 主页。
 */
function destinationOf(item) {
  if (!item) return ''
  const type = typeKey(item)
  const actorId = item.actor && item.actor.id
  if (type === 'FOLLOW') return actorId != null ? `/user/${actorId}` : ''
  if (item.postId != null) {
    const suffix = type === 'COMMENT' || type === 'REPLY' ? '#comments' : ''
    return `/post/${item.postId}${suffix}`
  }
  if (type === 'SYSTEM') return ''
  return actorId != null ? `/user/${actorId}` : ''
}
function destinationLabel(item) {
  const type = typeKey(item)
  if (type === 'FOLLOW') return '查看用户主页'
  if (item.postId != null) {
    if (type === 'COMMENT' || type === 'REPLY') return '查看原帖与评论'
    return type === 'SYSTEM' ? '查看相关帖子' : '查看帖子'
  }
  return type === 'SYSTEM' ? '' : '查看用户主页'
}
function isClickable(item) {
  return Boolean(destinationOf(item)) || !item.read
}
function ariaLabel(item) {
  const meta = typeMeta(item.type)
  const parts = [`${meta.label}通知`, actorText(item), bodyText(item), item.read ? '已读' : '未读']
  if (destinationOf(item)) parts.push(`点击${destinationLabel(item)}`)
  else if (!item.read) parts.push('点击标为已读')
  return parts.join('，')
}

// 载入列表；more=true 追加下一页，否则从第一页重载（筛选切换/刷新/重试都走这里）。
// 用递增序号丢弃过期响应：快速连点“仅看未读”或刷新时，只有最后一次请求能写状态。
async function loadList({ more = false } = {}) {
  const isMore = Boolean(more)
  if (isMore) {
    if (loading.value || loadingMore.value || !loaded.value || !hasMore.value) return
  }
  const seq = ++listSeq
  const nextPage = isMore ? page.value + 1 : 1
  if (isMore) {
    loadingMore.value = true
  } else {
    loading.value = true
    loadingMore.value = false
    error.value = ''
  }
  try {
    const data = await notificationApi.list({ page: nextPage, size: PAGE_SIZE, unreadOnly: unreadOnly.value })
    if (seq !== listSeq) return
    const records = data && Array.isArray(data.records) ? data.records.filter(Boolean) : []
    if (isMore) {
      const seen = new Set(items.value.map((item) => String(item.id)))
      items.value = items.value.concat(records.filter((item) => !seen.has(String(item.id))))
    } else {
      items.value = records
    }
    page.value = Number(data && data.page) || nextPage
    pages.value = Number(data && data.pages) || 0
    total.value = Number(data && data.total) || 0
    loaded.value = true
  } catch (e) {
    if (seq !== listSeq) return
    const message = (e && e.message) || '通知加载失败，请稍后重试'
    // 已有内容时（加载更多/手动刷新失败）保留旧列表并提示；首屏失败才整块报错重试。
    if (isMore || (loaded.value && items.value.length > 0)) showToast(message, 'error')
    else error.value = message
  } finally {
    if (seq === listSeq) {
      loading.value = false
      loadingMore.value = false
    }
  }
}

function refreshList() {
  loadList()
}
function loadMore() {
  loadList({ more: true })
}
function toggleUnreadOnly() {
  unreadOnly.value = !unreadOnly.value
  loadList()
}
function showAll() {
  if (!unreadOnly.value) return
  unreadOnly.value = false
  loadList()
}

/**
 * 乐观地把单条通知标为已读：先更新本地与徽标，请求失败时回滚并触发一次全局未读数校准。
 * 不向外抛错，调用方（点击通知跳转）无需等待网络完成。
 */
async function markOneRead(item) {
  if (!item || item.read) return true
  const key = String(item.id)
  if (markingIds.has(key)) return false
  item.read = true
  setUnreadCount(Math.max(0, totalUnread.value - 1))
  markingIds.add(key)
  try {
    await notificationApi.markRead(item.id)
    notifyUnreadChanged()
    return true
  } catch (e) {
    item.read = false
    setUnreadCount(totalUnread.value + 1)
    showToast((e && e.message) || '标记已读失败，请稍后重试', 'error')
    notifyUnreadChanged()
    return false
  } finally {
    markingIds.delete(key)
  }
}

function openNotification(item) {
  const dest = destinationOf(item)
  // 未读时先乐观标记再跳转，不阻塞页面切换；失败提示由全局 toast 在当前页继续展示。
  if (!item.read) markOneRead(item)
  if (dest) router.push(dest)
}

async function markAllRead() {
  if (markingAll.value) return
  if (!hasUnread.value) {
    showToast('没有未读通知', 'info')
    return
  }
  markingAll.value = true
  try {
    const affected = await notificationApi.markAllRead()
    const marked = Number.isFinite(Number(affected)) ? Math.max(0, Number(affected)) : totalUnread.value
    items.value.forEach((item) => {
      item.read = true
    })
    setUnreadCount(Math.max(0, totalUnread.value - marked))
    notifyUnreadChanged()
    showToast(
      marked > 0 ? `已将 ${marked} 条通知标为已读` : '没有需要标记的未读通知',
      marked > 0 ? 'success' : 'info',
    )
  } catch (e) {
    showToast((e && e.message) || '操作失败，请稍后重试', 'error')
  } finally {
    markingAll.value = false
  }
}

async function removeNotification(item) {
  if (!item) return
  const key = String(item.id)
  if (deletingIds.has(key)) return
  deletingIds.add(key)
  try {
    await notificationApi.remove(item.id)
    const wasUnread = !item.read
    items.value = items.value.filter((it) => String(it.id) !== key)
    total.value = Math.max(0, total.value - 1)
    if (wasUnread) setUnreadCount(Math.max(0, totalUnread.value - 1))
    notifyUnreadChanged()
    showToast('通知已删除', 'success')
  } catch (e) {
    showToast((e && e.message) || '删除失败，请稍后重试', 'error')
  } finally {
    deletingIds.delete(key)
  }
}

loadList()
</script>

<template>
  <main class="notif-page">
    <div class="notif-container">
      <header class="notif-hero">
        <div class="hero-icon" aria-hidden="true">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="M18 8a6 6 0 0 0-12 0c0 7-3 8-3 8h18s-3-1-3-8" />
            <path d="M13.73 21a2 2 0 0 1-3.46 0" />
          </svg>
        </div>
        <div class="hero-text">
          <h1>通知中心</h1>
          <p>有人评论、回复、点赞你的帖子或关注你时，会第一时间出现在这里。</p>
        </div>
        <div class="hero-count" :class="{ clear: totalUnread === 0 }">
          <span class="hero-count-num">{{ totalUnread }}</span>
          <span class="hero-count-label">{{ totalUnread > 0 ? '条未读通知' : '全部已读' }}</span>
        </div>
      </header>

      <section class="notif-toolbar" aria-label="通知筛选与操作">
        <button
          type="button"
          class="filter-switch"
          role="switch"
          :aria-checked="unreadOnly"
          aria-label="仅看未读通知"
          @click="toggleUnreadOnly"
        >
          <span class="switch-track" :class="{ on: unreadOnly }" aria-hidden="true">
            <span class="switch-thumb"></span>
          </span>
          <span class="switch-label">仅看未读</span>
          <span v-if="totalUnread > 0" class="switch-count">{{ badgeCount }}</span>
        </button>
        <div class="toolbar-actions">
          <button
            type="button"
            class="tool-btn tool-btn-primary"
            :disabled="markingAll || !hasUnread"
            @click="markAllRead"
          >
            <span v-if="markingAll" class="spinner" aria-hidden="true"></span>
            <AppIcon v-else name="check" :size="15" />
            {{ markingAll ? '正在标记…' : '全部标为已读' }}
          </button>
          <button type="button" class="tool-btn" :disabled="loading" @click="refreshList">
            <AppIcon name="restore" :size="15" :class="{ spinning: loading }" />
            刷新
          </button>
        </div>
      </section>

      <section class="notif-panel" aria-label="通知列表" :aria-busy="loading">
        <template v-if="loading">
          <div class="notif-skeleton" aria-hidden="true">
            <div v-for="n in 4" :key="n" class="sk-row">
              <div class="skeleton sk-avatar"></div>
              <div class="sk-body">
                <div class="skeleton sk-line sk-w-a"></div>
                <div class="skeleton sk-line sk-line-lg sk-w-b"></div>
                <div class="skeleton sk-line sk-w-c"></div>
              </div>
            </div>
          </div>
          <p class="sr-only" role="status">正在加载通知…</p>
        </template>

        <div v-else-if="error" class="notif-state" role="alert">
          <div class="state-emoji" aria-hidden="true">📭</div>
          <h2>通知加载失败</h2>
          <p>{{ error }}</p>
          <button type="button" class="btn btn-primary btn-sm" @click="refreshList">
            <AppIcon name="restore" :size="14" /> 重新加载
          </button>
        </div>

        <div v-else-if="items.length === 0" class="notif-state">
          <div class="state-emoji" aria-hidden="true">{{ unreadOnly ? '📮' : '🔔' }}</div>
          <h2>{{ unreadOnly ? '没有未读通知' : '暂时没有通知' }}</h2>
          <p v-if="unreadOnly">所有通知都已读完，去看看全部通知吧。</p>
          <p v-else>当有人评论、回复、点赞你的帖子或关注你时，会第一时间通知你。</p>
          <button v-if="unreadOnly" type="button" class="btn btn-primary btn-sm" @click="showAll">
            查看全部通知
          </button>
          <RouterLink v-else to="/" class="btn btn-primary btn-sm">
            <AppIcon name="home" :size="14" /> 去首页逛逛
          </RouterLink>
        </div>

        <template v-else>
          <ul class="notif-list">
            <li v-for="item in items" :key="item.id" class="notif-item" :class="{ unread: !item.read }">
              <button
                type="button"
                class="notif-main"
                :class="{ clickable: isClickable(item) }"
                :aria-label="ariaLabel(item)"
                @click="openNotification(item)"
              >
                <span class="notif-avatar-wrap">
                  <UserAvatar v-if="item.actor" :user="item.actor" :size="44" />
                  <span v-else class="notif-system-avatar" :class="`tone-${typeMeta(item.type).tone}`">
                    <AppIcon :name="typeMeta(item.type).icon" :size="20" />
                  </span>
                  <span v-if="!item.read" class="unread-dot" aria-hidden="true"></span>
                </span>
                <span class="notif-body">
                  <span class="notif-top">
                    <span class="notif-type" :class="`tone-${typeMeta(item.type).tone}`">
                      <AppIcon :name="typeMeta(item.type).icon" :size="12" />{{ typeMeta(item.type).label }}
                    </span>
                    <span class="notif-actor">{{ actorText(item) }}</span>
                    <span class="notif-time">{{ timeAgo(item.createdAt) }}</span>
                  </span>
                  <span class="notif-text">{{ bodyText(item) }}</span>
                  <span class="notif-bottom">
                    <span v-if="!item.read" class="notif-status notif-status-unread">
                      <span class="mini-dot" aria-hidden="true"></span>未读
                    </span>
                    <span v-else class="notif-status">已读</span>
                    <span v-if="destinationOf(item)" class="notif-go">
                      {{ destinationLabel(item) }}<AppIcon name="arrow-right" :size="13" />
                    </span>
                  </span>
                </span>
              </button>
              <button
                type="button"
                class="notif-delete"
                :disabled="deletingIds.has(String(item.id))"
                :aria-label="`删除这条${typeMeta(item.type).label}通知`"
                title="删除通知"
                @click="removeNotification(item)"
              >
                <span v-if="deletingIds.has(String(item.id))" class="mini-spinner" aria-hidden="true"></span>
                <AppIcon v-else name="trash" :size="16" />
              </button>
            </li>
          </ul>

          <div class="notif-foot">
            <button
              v-if="hasMore"
              type="button"
              class="load-more-btn"
              :disabled="loadingMore"
              @click="loadMore"
            >
              <span v-if="loadingMore" class="spinner" aria-hidden="true"></span>
              {{ loadingMore ? '加载中…' : '加载更多通知' }}
            </button>
            <p v-else class="load-end">
              <span class="load-end-line"></span>
              已经到底啦 · 共 {{ items.length }} 条{{ unreadOnly ? '未读' : '' }}通知
              <span class="load-end-line"></span>
            </p>
          </div>
        </template>
      </section>
    </div>
  </main>
</template>

<style scoped>
.notif-page {
  padding: 28px 0 64px;
  min-height: 60vh;
}
.notif-container {
  max-width: 860px;
  margin: 0 auto;
  padding: 0 24px;
}

/* ---------- 顶部渐变标题区 ---------- */
.notif-hero {
  position: relative;
  display: flex;
  align-items: center;
  gap: 18px;
  padding: 26px 28px;
  border-radius: 22px;
  background: linear-gradient(120deg, #312e81 0%, #4f46e5 52%, #7c3aed 100%);
  color: #fff;
  box-shadow: 0 18px 40px -24px rgba(79, 70, 229, 0.7);
  overflow: hidden;
}
.notif-hero::after {
  content: '';
  position: absolute;
  right: -40px;
  top: -70px;
  width: 220px;
  height: 220px;
  border-radius: 50%;
  background: radial-gradient(circle, rgba(255, 255, 255, 0.18) 0%, rgba(255, 255, 255, 0) 68%);
  pointer-events: none;
}
.hero-icon {
  position: relative;
  z-index: 1;
  flex-shrink: 0;
  width: 56px;
  height: 56px;
  border-radius: 18px;
  display: grid;
  place-items: center;
  background: rgba(255, 255, 255, 0.16);
  border: 1px solid rgba(255, 255, 255, 0.22);
  color: #fff;
}
.hero-icon svg {
  width: 28px;
  height: 28px;
  display: block;
}
.hero-text {
  position: relative;
  z-index: 1;
  flex: 1 1 auto;
  min-width: 0;
}
.hero-text h1 {
  margin: 0;
  font-size: 1.5rem;
  font-weight: 800;
  letter-spacing: 0.01em;
  line-height: 1.25;
}
.hero-text p {
  margin: 6px 0 0;
  font-size: 0.86rem;
  line-height: 1.6;
  color: rgba(255, 255, 255, 0.8);
  overflow-wrap: anywhere;
}
.hero-count {
  position: relative;
  z-index: 1;
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  min-width: 112px;
  padding: 12px 16px;
  border-radius: 16px;
  background: rgba(255, 255, 255, 0.14);
  border: 1px solid rgba(255, 255, 255, 0.2);
}
.hero-count-num {
  font-size: 1.6rem;
  font-weight: 800;
  line-height: 1.1;
  font-variant-numeric: tabular-nums;
}
.hero-count-label {
  margin-top: 2px;
  font-size: 0.74rem;
  color: rgba(255, 255, 255, 0.82);
  white-space: nowrap;
}
.hero-count.clear .hero-count-num {
  opacity: 0.55;
}

/* ---------- 筛选与操作条 ---------- */
.notif-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  margin-top: 16px;
  padding: 12px 16px;
  background: var(--color-surface, #fff);
  border: 1px solid #eceafb;
  border-radius: 16px;
  box-shadow: 0 6px 18px -12px rgba(49, 46, 129, 0.25);
}
.filter-switch {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 4px 2px;
  border: 0;
  border-radius: 10px;
  background: transparent;
  color: #334155;
  font: inherit;
  font-size: 0.88rem;
  font-weight: 600;
  cursor: pointer;
}
.filter-switch:focus-visible {
  outline: 2px solid #6366f1;
  outline-offset: 2px;
}
.switch-track {
  position: relative;
  flex-shrink: 0;
  width: 38px;
  height: 22px;
  border-radius: 999px;
  background: #cbd5e1;
  transition: background 0.18s ease;
}
.switch-thumb {
  position: absolute;
  top: 3px;
  left: 3px;
  width: 16px;
  height: 16px;
  border-radius: 50%;
  background: #fff;
  box-shadow: 0 1px 3px rgba(15, 23, 42, 0.25);
  transition: transform 0.18s ease;
}
.switch-track.on {
  background: linear-gradient(135deg, #6366f1, #8b5cf6);
}
.switch-track.on .switch-thumb {
  transform: translateX(16px);
}
.switch-label {
  white-space: nowrap;
}
.switch-count {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 22px;
  height: 20px;
  padding: 0 6px;
  border-radius: 999px;
  background: #eef2ff;
  color: #4338ca;
  font-size: 0.72rem;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}
.toolbar-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-left: auto;
}
.tool-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  height: 36px;
  padding: 0 14px;
  border-radius: 10px;
  border: 1px solid #e2e8f0;
  background: #fff;
  color: #475569;
  font: inherit;
  font-size: 0.82rem;
  font-weight: 600;
  white-space: nowrap;
  cursor: pointer;
  transition: background 0.18s ease, border-color 0.18s ease, color 0.18s ease;
}
.tool-btn:hover:not(:disabled) {
  border-color: #c7d2fe;
  color: #4338ca;
  background: #f5f3ff;
}
.tool-btn:focus-visible {
  outline: 2px solid #6366f1;
  outline-offset: 2px;
}
.tool-btn:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
.tool-btn-primary {
  border-color: #c7d2fe;
  color: #4338ca;
  background: #eef2ff;
}
.tool-btn-primary:hover:not(:disabled) {
  background: #e0e7ff;
}
.tool-btn .spinner,
.load-more-btn .spinner {
  width: 14px;
  height: 14px;
  border: 2px solid rgba(79, 70, 229, 0.25);
  border-top-color: #4f46e5;
  border-radius: 50%;
  animation: notif-spin 0.8s linear infinite;
}
.spinning {
  animation: notif-spin 0.9s linear infinite;
}

/* ---------- 列表容器 ---------- */
.notif-panel {
  margin-top: 16px;
  background: var(--color-surface, #fff);
  border: 1px solid #eceafb;
  border-radius: 20px;
  box-shadow: 0 14px 34px -28px rgba(49, 46, 129, 0.5);
  overflow: hidden;
}
.notif-list {
  list-style: none;
  margin: 0;
  padding: 0;
}
.notif-item {
  position: relative;
  display: flex;
  align-items: center;
  gap: 4px;
  padding-right: 10px;
  border-bottom: 1px solid #f1f0fb;
  transition: background 0.18s ease;
}
.notif-item:last-child {
  border-bottom: 0;
}
.notif-item.unread {
  background: linear-gradient(90deg, #f1efff 0%, #f7f5ff 48%, #fdfcff 100%);
}
.notif-item.unread::before {
  content: '';
  position: absolute;
  left: 0;
  top: 14px;
  bottom: 14px;
  width: 3px;
  border-radius: 0 3px 3px 0;
  background: linear-gradient(180deg, #6366f1, #8b5cf6);
}
.notif-item:hover {
  background: #fafaff;
}
.notif-item.unread:hover {
  background: linear-gradient(90deg, #ece9ff 0%, #f3f1ff 48%, #faf9ff 100%);
}
.notif-main {
  flex: 1 1 auto;
  min-width: 0;
  display: flex;
  align-items: flex-start;
  gap: 13px;
  padding: 16px 8px 16px 20px;
  border: 0;
  border-radius: 12px;
  background: transparent;
  color: inherit;
  font: inherit;
  text-align: left;
  cursor: default;
}
.notif-main.clickable {
  cursor: pointer;
}
.notif-main:focus-visible {
  outline: 2px solid #6366f1;
  outline-offset: -3px;
}
.notif-avatar-wrap {
  position: relative;
  flex-shrink: 0;
  width: 44px;
  height: 44px;
  margin-top: 1px;
}
.notif-system-avatar {
  width: 44px;
  height: 44px;
  border-radius: 50%;
  display: grid;
  place-items: center;
  flex-shrink: 0;
}
.unread-dot {
  position: absolute;
  top: -2px;
  right: -2px;
  width: 12px;
  height: 12px;
  border-radius: 50%;
  background: #7c3aed;
  border: 2px solid #fff;
  box-sizing: border-box;
  box-shadow: 0 0 0 1px rgba(124, 58, 237, 0.25);
}
.notif-body {
  flex: 1 1 auto;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 5px;
}
.notif-top {
  display: flex;
  align-items: center;
  gap: 4px 8px;
  flex-wrap: wrap;
  min-width: 0;
}
.notif-type {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  flex-shrink: 0;
  height: 20px;
  padding: 0 7px;
  border-radius: 6px;
  font-size: 0.7rem;
  font-weight: 700;
  line-height: 1;
}
.tone-indigo {
  background: #eef2ff;
  color: #4338ca;
}
.tone-violet {
  background: #f3e8ff;
  color: #7e22ce;
}
.tone-rose {
  background: #ffe4e6;
  color: #be123c;
}
.tone-cyan {
  background: #cffafe;
  color: #0e7490;
}
.tone-amber {
  background: #fef3c7;
  color: #b45309;
}
.tone-slate {
  background: #f1f5f9;
  color: #475569;
}
.notif-system-avatar.tone-indigo {
  background: #e0e7ff;
  color: #4338ca;
}
.notif-system-avatar.tone-rose {
  background: #ffe4e6;
  color: #be123c;
}
.notif-system-avatar.tone-amber {
  background: #fef3c7;
  color: #b45309;
}
.notif-actor {
  min-width: 0;
  font-size: 0.84rem;
  font-weight: 700;
  color: #1e293b;
  overflow-wrap: anywhere;
}
.notif-time {
  margin-left: auto;
  flex-shrink: 0;
  font-size: 0.74rem;
  color: #94a3b8;
  white-space: nowrap;
}
.notif-text {
  font-size: 0.9rem;
  line-height: 1.65;
  color: #475569;
  overflow-wrap: anywhere;
  word-break: break-word;
}
.notif-item.unread .notif-text {
  color: #1e1b4b;
  font-weight: 500;
}
.notif-bottom {
  display: flex;
  align-items: center;
  gap: 4px 10px;
  flex-wrap: wrap;
  font-size: 0.74rem;
  color: #94a3b8;
}
.notif-status {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}
.notif-status-unread {
  color: #6d28d9;
  font-weight: 700;
}
.mini-dot {
  display: inline-block;
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #7c3aed;
}
.notif-go {
  margin-left: auto;
  display: inline-flex;
  align-items: center;
  gap: 3px;
  color: #4f46e5;
  font-weight: 600;
  white-space: nowrap;
}
.notif-delete {
  flex-shrink: 0;
  width: 36px;
  height: 36px;
  display: grid;
  place-items: center;
  border: 0;
  border-radius: 10px;
  background: transparent;
  color: #94a3b8;
  cursor: pointer;
  transition: color 0.18s ease, background 0.18s ease;
}
.notif-delete:hover:not(:disabled) {
  color: #dc2626;
  background: #fef2f2;
}
.notif-delete:focus-visible {
  outline: 2px solid #6366f1;
  outline-offset: 1px;
}
.notif-delete:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}
.mini-spinner {
  width: 14px;
  height: 14px;
  border: 2px solid #e2e8f0;
  border-top-color: #6366f1;
  border-radius: 50%;
  animation: notif-spin 0.8s linear infinite;
}

/* ---------- 首屏骨架 ---------- */
.notif-skeleton {
  padding: 6px 0;
}
.sk-row {
  display: flex;
  gap: 13px;
  padding: 16px 20px;
  border-bottom: 1px solid #f4f3fb;
}
.sk-row:last-child {
  border-bottom: 0;
}
.sk-avatar {
  flex-shrink: 0;
  width: 44px;
  height: 44px;
  border-radius: 50%;
}
.sk-body {
  flex: 1 1 auto;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding-top: 2px;
}
.sk-line {
  height: 12px;
  border-radius: 6px;
}
.sk-line-lg {
  height: 14px;
  border-radius: 7px;
}
.sk-w-a {
  width: 42%;
}
.sk-w-b {
  width: 86%;
}
.sk-w-c {
  width: 26%;
}

/* ---------- 空态 / 错误态 ---------- */
.notif-state {
  padding: 58px 24px 62px;
  text-align: center;
}
.state-emoji {
  font-size: 2.6rem;
  line-height: 1;
  margin-bottom: 14px;
}
.notif-state h2 {
  margin: 0;
  font-size: 1.08rem;
  font-weight: 700;
  color: #1e293b;
}
.notif-state p {
  max-width: 360px;
  margin: 8px auto 20px;
  font-size: 0.86rem;
  line-height: 1.7;
  color: #64748b;
  overflow-wrap: anywhere;
}

/* ---------- 底部加载更多 ---------- */
.notif-foot {
  display: flex;
  justify-content: center;
  padding: 18px 20px 22px;
}
.load-more-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  height: 40px;
  padding: 0 24px;
  border-radius: 999px;
  border: 1px solid #dcd9fb;
  background: #fff;
  color: #4338ca;
  font: inherit;
  font-size: 0.85rem;
  font-weight: 600;
  cursor: pointer;
  transition: background 0.18s ease, border-color 0.18s ease;
}
.load-more-btn:hover:not(:disabled) {
  background: #f5f3ff;
  border-color: #c4b5fd;
}
.load-more-btn:focus-visible {
  outline: 2px solid #6366f1;
  outline-offset: 2px;
}
.load-more-btn:disabled {
  opacity: 0.65;
  cursor: not-allowed;
}
.load-end {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 12px;
  width: 100%;
  margin: 0;
  font-size: 0.78rem;
  color: #94a3b8;
  text-align: center;
}
.load-end-line {
  flex: 1 1 auto;
  max-width: 80px;
  height: 1px;
  background: #ece9fb;
}

@keyframes notif-spin {
  to {
    transform: rotate(360deg);
  }
}

/* ---------- 响应式 ---------- */
@media (max-width: 640px) {
  .notif-page {
    padding: 16px 0 44px;
  }
  .notif-container {
    padding: 0 14px;
  }
  .notif-hero {
    flex-wrap: wrap;
    gap: 12px;
    padding: 18px 16px;
    border-radius: 18px;
  }
  .hero-icon {
    width: 46px;
    height: 46px;
    border-radius: 14px;
  }
  .hero-icon svg {
    width: 24px;
    height: 24px;
  }
  .hero-text {
    flex: 1 1 150px;
  }
  .hero-text h1 {
    font-size: 1.25rem;
  }
  .hero-text p {
    font-size: 0.8rem;
  }
  .hero-count {
    flex: 1 1 100%;
    flex-direction: row;
    align-items: baseline;
    justify-content: flex-start;
    gap: 6px;
    min-width: 0;
    padding: 9px 12px;
  }
  .hero-count-num {
    font-size: 1.25rem;
  }
  .hero-count-label {
    font-size: 0.76rem;
  }
  .notif-toolbar {
    margin-top: 12px;
    padding: 10px 12px;
    gap: 8px;
  }
  .toolbar-actions {
    width: 100%;
    margin-left: 0;
    flex-wrap: nowrap;
  }
  .tool-btn {
    flex: 1 1 0;
    height: 38px;
    padding: 0 10px;
  }
  .notif-panel {
    margin-top: 12px;
    border-radius: 16px;
  }
  .notif-item {
    padding-right: 4px;
  }
  .notif-main {
    gap: 10px;
    padding: 13px 4px 13px 12px;
  }
  .notif-type {
    height: 19px;
    padding: 0 6px;
    font-size: 0.68rem;
  }
  .notif-actor {
    font-size: 0.82rem;
  }
  .notif-text {
    font-size: 0.86rem;
  }
  .notif-delete {
    width: 34px;
    height: 34px;
  }
  .notif-state {
    padding: 44px 18px 48px;
  }
  .sk-row {
    gap: 10px;
    padding: 14px 12px;
  }
  .notif-skeleton {
    padding: 2px 0;
  }
  .notif-foot {
    padding: 16px 12px 18px;
  }
  .load-more-btn {
    width: 100%;
  }
  .load-end {
    gap: 8px;
    font-size: 0.74rem;
  }
  .load-end-line {
    max-width: 28px;
  }
}
@media (max-width: 380px) {
  .tool-btn {
    padding: 0 8px;
    font-size: 0.78rem;
  }
  .notif-main {
    gap: 8px;
    padding-left: 10px;
  }
}
@media (prefers-reduced-motion: reduce) {
  .notif-container *,
  .notif-container *::before {
    animation: none !important;
    transition-duration: 0.01ms !important;
  }
}
</style>
