<script setup>
import { computed, nextTick, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AppIcon from '../components/AppIcon.vue'
import UserAvatar from '../components/UserAvatar.vue'
import CommentComposer from '../components/CommentComposer.vue'
import ConfirmModal from '../components/ConfirmModal.vue'
import MarkdownContent from '../components/MarkdownContent.vue'
import ReportDialog from '../components/ReportDialog.vue'
import { postApi, commentApi, userApi } from '../api'
import { auth, isAdmin, isOwnerOf } from '../store/auth'
import { showToast } from '../store/toast'
import { categoryInk, categoryMeta } from '../utils/category'
import { formatCount, formatDateTime, parseDate, timeAgo } from '../utils/format'

const route = useRoute()
const router = useRouter()

const postId = computed(() => String(route.params.id || ''))

/* ---------------- 帖子状态 ---------------- */
const post = ref(null)
const loading = ref(true)
const notFound = ref(false)
const loadError = ref('')
const liking = ref(false)
const deleteModalOpen = ref(false)
const deletingPost = ref(false)
const favoriting = ref(false)

/* ---------------- 关注 / 举报状态 ---------------- */
const followLoading = ref(false)
const followLoaded = ref(false)
const following = ref(false)
const followerCount = ref(0)
// 每次重新加载帖子都递增，确保上一轮的资料请求不会把旧作者的关注状态写回来。
let followRequestSeq = 0

const reportOpen = ref(false)
const reportType = ref('POST')
const reportId = ref('')
const reportTitle = ref('')

/* ---------------- 评论状态 ---------------- */
const comments = ref([])
const commentsLoading = ref(true)
const commentsError = ref('')
const commentSubmitting = ref(false)
const replyingTo = ref(null)
const replySubmitting = ref(false)
const deleteCommentModalOpen = ref(false)
const commentToDelete = ref(null)
const deletingComment = ref(false)

const mainComposerRef = ref(null)
let replyComposerEl = null

function setReplyComposer(el) {
  if (el) replyComposerEl = el
}

/* ---------------- 展示数据 ---------------- */
const meta = computed(() => categoryMeta(post.value && post.value.category))
const categoryTextColor = computed(() => categoryInk(meta.value.colorStart, meta.value.colorEnd))
const author = computed(() => (post.value && post.value.author) || {})
const authorName = computed(() => author.value.nickname || author.value.username || '匿名用户')
const isOwner = computed(() => isOwnerOf(post.value || {}))
const hasVideo = computed(() => Boolean(post.value && post.value.videoUrl))
const hasImage = computed(() => Boolean(post.value && post.value.coverUrl))
const isLiked = computed(() => Boolean(post.value && post.value.liked))
const isFavorited = computed(() => Boolean(post.value && post.value.favorited))
const favoriteCount = computed(() => Number(post.value && post.value.favoriteCount) || 0)
const isMarkdown = computed(() => {
  const format = post.value && post.value.contentFormat
  return typeof format === 'string' && format.toUpperCase() === 'MARKDOWN'
})
const commentCount = computed(() => Number(post.value && post.value.commentCount) || 0)

const authorIdOfPost = computed(() => {
  const a = post.value && post.value.author
  return a && a.id !== null && a.id !== undefined && a.id !== '' ? String(a.id) : ''
})
const authorLink = computed(() => (authorIdOfPost.value ? `/user/${authorIdOfPost.value}` : ''))

/** 统一的用户主页地址；匿名或缺少 id 的作者返回空串，调用方回退为纯文本。 */
function userLink(user) {
  return user && user.id !== null && user.id !== undefined && user.id !== '' ? `/user/${user.id}` : ''
}

function ts(value) {
  const date = parseDate(value)
  return date ? date.getTime() : 0
}

/**
 * 评论树：顶级评论按时间倒序（最新在前），一级回复按时间正序。
 * 若某条回复的父评论已被删除（或父级本身是回复），按顶级评论展示，避免内容丢失。
 */
const commentTree = computed(() => {
  const list = Array.isArray(comments.value) ? comments.value : []
  const byId = new Map()
  list.forEach((item) => {
    if (item && item.id != null) byId.set(String(item.id), item)
  })

  const tops = []
  const promoted = []
  const repliesMap = new Map()

  const isTopLevel = (item) => item.parentId === null || item.parentId === undefined || item.parentId === ''

  // 找到回复所属的顶级评论；找不到时返回 null（提升为顶级展示）
  function findRootId(item) {
    let cursor = item
    const seen = new Set()
    while (cursor && !isTopLevel(cursor)) {
      const key = String(cursor.id)
      if (seen.has(key)) return null
      seen.add(key)
      const parent = byId.get(String(cursor.parentId))
      if (!parent) return null
      if (isTopLevel(parent)) return String(parent.id)
      cursor = parent
    }
    return null
  }

  list.forEach((item) => {
    if (isTopLevel(item)) {
      tops.push(item)
      return
    }
    const rootId = findRootId(item)
    if (rootId && byId.has(rootId)) {
      if (!repliesMap.has(rootId)) repliesMap.set(rootId, [])
      repliesMap.get(rootId).push(item)
    } else {
      promoted.push(item)
    }
  })

  tops.push(...promoted)

  tops.sort((a, b) => {
    const diff = ts(b.createdAt) - ts(a.createdAt)
    if (diff !== 0) return diff
    return Number(b.id) - Number(a.id)
  })

  return tops.map((item) => {
    const replies = (repliesMap.get(String(item.id)) || []).slice()
    replies.sort((a, b) => {
      const diff = ts(a.createdAt) - ts(b.createdAt)
      if (diff !== 0) return diff
      return Number(a.id) - Number(b.id)
    })
    return { comment: item, replies }
  })
})

/* ---------------- 数据加载 ---------------- */
function resetFollowState() {
  followRequestSeq += 1
  followLoaded.value = false
  following.value = false
  followerCount.value = 0
  return followRequestSeq
}

/**
 * 关注状态是独立于帖子详情的附加信息：失败不阻塞正文与评论。
 * 按钮仍可点击，toggleFollow 会由后端重新校验并返回真实的 following / followerCount。
 */
async function loadAuthorFollow(authorId, seq) {
  if (!authorId) return
  try {
    const profile = await userApi.profile(authorId, { silent: true })
    if (seq !== followRequestSeq || !profile) return
    following.value = Boolean(profile.following)
    followerCount.value = Number(profile.followerCount) || 0
    followLoaded.value = true
  } catch (e) {
    // 非关键信息静默失败：不过期也不覆盖其他请求已写入的状态
    if (seq === followRequestSeq) followLoaded.value = false
  }
}

async function loadPost() {
  const seq = resetFollowState()
  loading.value = true
  loadError.value = ''
  notFound.value = false
  try {
    const data = await postApi.detail(postId.value, { silent: true })
    post.value = data || null
    if (!post.value) {
      notFound.value = true
    } else {
      // 与正文分开加载：资料接口慢或失败都不影响阅读，也不阻塞评论区。
      loadAuthorFollow(authorIdOfPost.value, seq)
    }
  } catch (error) {
    if (error && error.status === 404) {
      notFound.value = true
    } else {
      loadError.value = (error && error.message) || '帖子加载失败，请稍后重试'
    }
  } finally {
    loading.value = false
  }
}

async function loadComments() {
  commentsLoading.value = true
  commentsError.value = ''
  try {
    const list = await commentApi.list(postId.value, { silent: true })
    comments.value = Array.isArray(list) ? list : []
  } catch (error) {
    commentsError.value = (error && error.message) || '评论加载失败，请稍后重试'
  } finally {
    commentsLoading.value = false
  }
}

function retryAll() {
  loadPost()
  loadComments()
}

/* ---------------- 点赞 / 复制 ---------------- */
function requireLogin(message) {
  if (auth.token) return true
  showToast(message || '请先登录后再进行操作', 'info')
  router.push({ path: '/login', query: { redirect: route.fullPath } })
  return false
}

async function toggleLike() {
  if (!post.value || liking.value) return
  if (!requireLogin('请先登录后再点赞')) return
  liking.value = true
  try {
    const data = await postApi.toggleLike(post.value.id)
    post.value.liked = Boolean(data && data.liked)
    post.value.likeCount = Number(data && data.likeCount) || 0
    showToast(post.value.liked ? '点赞成功，感谢你的认可' : '已取消点赞', 'success')
  } catch (error) {
    showToast((error && error.message) || '操作失败，请稍后重试', 'error')
  } finally {
    liking.value = false
  }
}

async function toggleFavorite() {
  if (!post.value || favoriting.value) return
  if (!requireLogin('请先登录后再收藏')) return
  const targetId = post.value.id
  favoriting.value = true
  try {
    const data = await postApi.toggleFavorite(targetId)
    if (!post.value || post.value.id !== targetId) return
    post.value.favorited = Boolean(data && data.favorited)
    post.value.favoriteCount = Number(data && data.favoriteCount) || 0
    showToast(post.value.favorited ? '已收藏，可在个人中心的“我的收藏”查看' : '已取消收藏', 'success')
  } catch (error) {
    showToast((error && error.message) || '操作失败，请稍后重试', 'error')
  } finally {
    favoriting.value = false
  }
}

/* ---------------- 关注作者 ---------------- */
async function toggleFollow() {
  const targetId = authorIdOfPost.value
  if (!targetId || followLoading.value || isOwner.value) return
  if (!requireLogin('登录后才能关注作者')) return
  followLoading.value = true
  try {
    const data = await userApi.toggleFollow(targetId)
    // 请求期间若帖子已重新加载（作者变化），丢弃旧响应
    if (targetId !== authorIdOfPost.value) return
    following.value = Boolean(data && data.following)
    followerCount.value = Number(data && data.followerCount) || 0
    followLoaded.value = true
    showToast(following.value ? `已关注 ${authorName.value}` : '已取消关注', 'success')
  } catch (error) {
    showToast((error && error.message) || (following.value ? '取消关注失败，请稍后重试' : '关注失败，请稍后重试'), 'error')
  } finally {
    followLoading.value = false
  }
}

/* ---------------- 举报入口 ---------------- */
/**
 * 自己的内容不显示举报入口（未登录时无法判断归属，先显示，点击后再引导登录）。
 * 这里只控制入口显隐，真正的权限与重复举报校验由后端负责。
 */
function canReport(authorInfo) {
  if (auth.user && authorInfo && authorInfo.id !== null && authorInfo.id !== undefined) {
    return String(authorInfo.id) !== String(auth.user.id)
  }
  return true
}

function openReport(type, target, title) {
  if (!target || target.id === null || target.id === undefined) return
  if (!requireLogin('请先登录后再举报')) return
  reportType.value = type
  reportId.value = target.id
  reportTitle.value = title || ''
  reportOpen.value = true
}

function reportPost() {
  if (!post.value) return
  openReport('POST', post.value, String(post.value.title || '帖子').slice(0, 80))
}

function reportComment(comment) {
  if (!comment) return
  const label = (comment.author && (comment.author.nickname || comment.author.username)) || '用户'
  const raw = String(comment.content || '').replace(/\s+/g, ' ').trim()
  openReport('COMMENT', comment, `评论（${label}）：${raw.slice(0, 40)}${raw.length > 40 ? '…' : ''}`)
}

function fallbackCopy(text) {
  const textarea = document.createElement('textarea')
  textarea.value = text
  textarea.setAttribute('readonly', '')
  textarea.style.position = 'fixed'
  textarea.style.top = '-1000px'
  textarea.style.opacity = '0'
  document.body.appendChild(textarea)
  textarea.select()
  let ok = false
  try {
    ok = document.execCommand('copy')
  } catch (e) {
    ok = false
  }
  document.body.removeChild(textarea)
  if (!ok) throw new Error('copy failed')
}

async function copyLink() {
  if (!post.value) return
  const url = `${window.location.origin}/post/${post.value.id}`
  try {
    if (navigator.clipboard && window.isSecureContext) {
      await navigator.clipboard.writeText(url)
    } else {
      fallbackCopy(url)
    }
    showToast('链接已复制，快去分享吧', 'success')
  } catch (e) {
    try {
      fallbackCopy(url)
      showToast('链接已复制，快去分享吧', 'success')
    } catch (err) {
      showToast('复制失败，请手动复制地址栏链接', 'error')
    }
  }
}

/* ---------------- 帖子编辑 / 删除 ---------------- */
function goEdit() {
  if (!isOwner.value) return
  router.push(`/editor/${post.value.id}`)
}

function openDeletePost() {
  deleteModalOpen.value = true
}

async function confirmDeletePost() {
  if (!post.value || deletingPost.value) return
  deletingPost.value = true
  try {
    await postApi.remove(post.value.id)
    deleteModalOpen.value = false
    showToast('帖子已删除', 'success')
    router.replace('/')
  } catch (error) {
    showToast((error && error.message) || '删除失败，请稍后重试', 'error')
  } finally {
    deletingPost.value = false
  }
}

/* ---------------- 评论相关 ---------------- */
function scrollToComments() {
  const el = document.getElementById('comments')
  if (el) el.scrollIntoView({ behavior: 'smooth', block: 'start' })
}

async function submitComment(content) {
  if (commentSubmitting.value || !post.value) return
  commentSubmitting.value = true
  try {
    const created = await commentApi.create(post.value.id, { content })
    if (created && created.id != null) {
      comments.value.push(created)
    } else {
      await loadComments()
    }
    post.value.commentCount = commentCount.value + 1
    if (mainComposerRef.value && mainComposerRef.value.clear) mainComposerRef.value.clear()
    showToast('评论发表成功', 'success')
  } catch (error) {
    showToast((error && error.message) || '评论发表失败，请稍后重试', 'error')
  } finally {
    commentSubmitting.value = false
  }
}

function startReply(comment) {
  if (!requireLogin('登录后才能回复评论')) return
  if (replyingTo.value === comment.id) {
    cancelReply()
    return
  }
  replyingTo.value = comment.id
  nextTick(() => {
    if (replyComposerEl && replyComposerEl.focus) replyComposerEl.focus()
  })
}

function cancelReply() {
  replyingTo.value = null
  replyComposerEl = null
}

async function submitReply(content) {
  if (!replyingTo.value || replySubmitting.value || !post.value) return
  const parentId = replyingTo.value
  replySubmitting.value = true
  try {
    const created = await commentApi.create(post.value.id, { content, parentId })
    if (created && created.id != null) {
      comments.value.push(created)
    } else {
      await loadComments()
    }
    post.value.commentCount = commentCount.value + 1
    cancelReply()
    showToast('回复成功', 'success')
  } catch (error) {
    showToast((error && error.message) || '回复失败，请稍后重试', 'error')
  } finally {
    replySubmitting.value = false
  }
}

/**
 * 评论删除入口的显示条件：管理员可以清理任意评论，普通用户只能删除自己的评论。
 * 这里只决定是否渲染按钮；真正是否允许删除由后端根据当前用户和评论归属再次校验。
 */
function canDeleteComment(comment) {
  if (!auth.user || !comment || !comment.author) return false
  return isAdmin.value || String(comment.author.id) === String(auth.user.id)
}

function openDeleteComment(comment) {
  commentToDelete.value = comment
  deleteCommentModalOpen.value = true
}

function cancelDeleteComment() {
  if (deletingComment.value) return
  deleteCommentModalOpen.value = false
  commentToDelete.value = null
}

async function confirmDeleteComment() {
  const target = commentToDelete.value
  if (!target || deletingComment.value) return
  deletingComment.value = true
  try {
    await commentApi.remove(target.id)
    comments.value = comments.value.filter((item) => String(item.id) !== String(target.id))
    if (post.value) post.value.commentCount = Math.max(0, commentCount.value - 1)
    if (replyingTo.value === target.id) cancelReply()
    deleteCommentModalOpen.value = false
    commentToDelete.value = null
    showToast('评论已删除', 'success')
  } catch (error) {
    showToast((error && error.message) || '删除评论失败，请稍后重试', 'error')
  } finally {
    deletingComment.value = false
  }
}

function isPostAuthorComment(comment) {
  return Boolean(comment && comment.author && String(comment.author.id) === authorIdOfPost.value)
}

onMounted(() => {
  const tasks = [loadPost(), loadComments()]
  // 通知中心会跳到 /post/:id#comments；路由的 scrollBehavior 在数据回来前找不到评论区，
  // 所以等内容渲染完成后再滚动一次。
  if (route.hash === '#comments') {
    Promise.all(tasks).then(async () => {
      await nextTick()
      if (loading.value || !post.value) return
      const el = document.getElementById('comments')
      if (el) el.scrollIntoView({ behavior: 'smooth', block: 'start' })
    })
  }
})
</script>

<template>
  <div class="detail-page container">
    <!-- 顶部返回 -->
    <div class="detail-topbar">
      <button type="button" class="back-btn" @click="router.push('/')">
        <AppIcon name="arrow-left" :size="17" />
        <span>返回首页</span>
      </button>
      <span class="topbar-crumb">知享 / {{ post ? post.category || '帖子' : '帖子详情' }}</span>
    </div>

    <!-- 加载中 -->
    <div v-if="loading" class="article-card card loading-card" aria-live="polite">
      <div class="skeleton sk-line sk-w-30"></div>
      <div class="skeleton sk-line sk-title"></div>
      <div class="skeleton sk-line sk-w-60"></div>
      <div class="sk-meta">
        <div class="skeleton sk-avatar"></div>
        <div class="sk-meta-text">
          <div class="skeleton sk-line sk-w-30"></div>
          <div class="skeleton sk-line sk-w-20"></div>
        </div>
      </div>
      <div class="skeleton sk-media"></div>
      <div class="skeleton sk-line sk-w-100"></div>
      <div class="skeleton sk-line sk-w-100"></div>
      <div class="skeleton sk-line sk-w-80"></div>
      <div class="skeleton sk-line sk-w-60"></div>
    </div>

    <!-- 不存在 -->
    <div v-else-if="notFound" class="state-box card article-card">
      <span class="state-emoji">🕳️</span>
      <h2>帖子不存在或已被删除</h2>
      <p>它可能被作者删除了，或者链接有误。回到首页，看看其他精彩的分享吧。</p>
      <div class="state-actions">
        <RouterLink to="/" class="btn btn-primary">
          <AppIcon name="home" :size="16" />
          返回首页
        </RouterLink>
      </div>
    </div>

    <!-- 加载错误 -->
    <div v-else-if="loadError" class="state-box card article-card">
      <span class="state-emoji">😵</span>
      <h2>内容加载失败</h2>
      <p>{{ loadError }}</p>
      <div class="state-actions">
        <button type="button" class="btn btn-primary" @click="retryAll">
          <AppIcon name="sparkles" :size="16" />
          重新加载
        </button>
        <RouterLink to="/" class="btn btn-outline">返回首页</RouterLink>
      </div>
    </div>

    <!-- 帖子详情 -->
    <template v-else-if="post">
      <article class="article-card card">
        <header class="article-head">
          <div class="article-tags">
            <RouterLink
              :to="{ path: '/', query: post.category && post.category !== '全部' ? { category: post.category } : {} }"
              class="article-category"
              :style="{ background: meta.gradient, color: categoryTextColor }"
            >
              <span aria-hidden="true">{{ meta.emoji }}</span>
              {{ post.category || '其他' }}
            </RouterLink>
            <span v-if="hasVideo" class="article-flag">
              <AppIcon name="video" :size="14" />
              视频分享
            </span>
          </div>

          <h1 class="article-title">{{ post.title }}</h1>

          <p v-if="post.summary" class="article-summary">{{ post.summary }}</p>

          <div class="article-meta">
            <div class="meta-author">
              <RouterLink
                v-if="authorLink"
                :to="authorLink"
                class="meta-author-avatar"
                :aria-label="`查看 ${authorName} 的主页`"
              >
                <UserAvatar :user="author" :size="42" />
              </RouterLink>
              <UserAvatar v-else :user="author" :size="42" />
              <div class="meta-author-info">
                <RouterLink v-if="authorLink" :to="authorLink" class="meta-author-name meta-author-link">
                  {{ authorName }}
                </RouterLink>
                <span v-else class="meta-author-name">{{ authorName }}</span>
                <span class="meta-author-sub">
                  <AppIcon name="clock" :size="12" />
                  <span :title="formatDateTime(post.createdAt)">{{ timeAgo(post.createdAt) }}</span>
                  <span class="meta-dot" aria-hidden="true">·</span>
                  <span>{{ formatDateTime(post.createdAt) }}</span>
                </span>
              </div>
              <!-- 自己的帖子不显示关注按钮；未登录时保留入口，点击后引导登录。 -->
              <button
                v-if="!isOwner && authorLink"
                type="button"
                class="follow-btn"
                :class="{ following }"
                :disabled="followLoading"
                :aria-pressed="following"
                @click="toggleFollow"
              >
                <AppIcon :name="following ? 'check' : 'plus'" :size="13" :stroke-width="2.5" />
                <span>{{ followLoading ? '处理中…' : following ? '已关注' : '关注' }}</span>
              </button>
            </div>

            <div class="meta-stats">
              <span class="meta-stat" title="浏览量">
                <AppIcon name="eye" :size="15" />
                <span>{{ formatCount(post.viewCount) }}</span>
              </span>
              <span v-if="followLoaded && authorIdOfPost" class="meta-stat" title="作者粉丝数">
                <AppIcon name="user" :size="15" />
                <span>{{ formatCount(followerCount) }}</span>
              </span>
              <button type="button" class="meta-stat clickable" title="查看评论" @click="scrollToComments">
                <AppIcon name="comment" :size="15" />
                <span>{{ formatCount(commentCount) }}</span>
              </button>
            </div>
          </div>

          <div class="article-actions">
            <button
              type="button"
              class="like-btn"
              :class="{ liked: isLiked, loading: liking }"
              :disabled="liking"
              :aria-pressed="isLiked"
              @click="toggleLike"
            >
              <AppIcon :name="isLiked ? 'heart-filled' : 'heart'" :size="17" />
              <span>{{ isLiked ? '已点赞' : '点赞' }}</span>
              <span class="like-count">{{ formatCount(post.likeCount) }}</span>
            </button>
            <button
              type="button"
              class="like-btn favorite-btn"
              :class="{ favorited: isFavorited }"
              :disabled="favoriting"
              :aria-pressed="isFavorited"
              :aria-label="isFavorited ? '取消收藏' : '收藏帖子'"
              @click="toggleFavorite"
            >
              <svg viewBox="0 0 24 24" width="17" height="17" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                <path :fill="isFavorited ? 'currentColor' : 'none'" d="M12 2.6l2.92 5.92 6.53.95-4.72 4.6 1.11 6.5L12 17.5l-5.84 3.07 1.11-6.5-4.72-4.6 6.53-.95L12 2.6z" />
              </svg>
              <span>{{ isFavorited ? '已收藏' : '收藏' }}</span>
              <span class="like-count">{{ formatCount(favoriteCount) }}</span>
            </button>
            <button type="button" class="btn btn-outline btn-sm" @click="copyLink">
              <AppIcon name="link" :size="15" />
              <span>复制链接</span>
            </button>
            <template v-if="isOwner">
              <button type="button" class="btn btn-outline btn-sm" @click="goEdit">
                <AppIcon name="edit" :size="15" />
                <span>编辑</span>
              </button>
            </template>
            <!-- 编辑权仅属于作者；删除额外允许管理员，因此两个入口各自判断，管理员不会看到编辑按钮。 -->
            <template v-if="isOwner || isAdmin">
              <button type="button" class="btn btn-danger btn-sm" @click="openDeletePost">
                <AppIcon name="trash" :size="15" />
                <span>{{ isOwner ? '删除' : '删除（管理员）' }}</span>
              </button>
            </template>
            <button
              v-if="canReport(author)"
              type="button"
              class="btn btn-ghost btn-sm report-btn"
              @click="reportPost"
            >
              <AppIcon name="alert-circle" :size="15" />
              <span>举报</span>
            </button>
          </div>
        </header>

        <!-- 视频 / 封面 -->
        <div v-if="hasVideo" class="article-media">
          <video
            class="article-video"
            :src="post.videoUrl"
            :poster="post.coverUrl || undefined"
            controls
            preload="metadata"
            playsinline
          >
            你的浏览器不支持视频播放。
          </video>
        </div>
        <div v-else-if="hasImage" class="article-media">
          <img class="article-cover" :src="post.coverUrl" :alt="`${post.title} 的封面图`" />
        </div>

        <!-- 正文 -->
        <!-- MARKDOWN 由统一的渲染组件做安全过滤；其余格式保留纯文本换行排版 -->
        <div v-if="isMarkdown" class="article-markdown">
          <MarkdownContent :source="post.content || ''" />
        </div>
        <div v-else class="article-content">{{ post.content }}</div>

        <footer class="article-foot">
          <span class="article-foot-tip">
            <AppIcon name="sparkles" :size="14" />
            如果这篇文章对你有帮助，别忘了点个赞
          </span>
          <button
            type="button"
            class="btn btn-sm"
            :class="isLiked ? 'btn-outline like-active' : 'btn-primary'"
            :disabled="liking"
            @click="toggleLike"
          >
            <AppIcon :name="isLiked ? 'heart-filled' : 'heart'" :size="15" />
            <span>{{ isLiked ? `已点赞 ${formatCount(post.likeCount)}` : `点赞 ${formatCount(post.likeCount)}` }}</span>
          </button>
        </footer>
      </article>

      <!-- 评论区 -->
      <section id="comments" class="comments-card card" aria-label="评论区">
        <div class="comments-head">
          <h2 class="comments-title">
            <AppIcon name="comment" :size="19" />
            评论
            <span class="comments-count">{{ commentCount }}</span>
          </h2>
          <span class="comments-hint">友善交流，理性讨论</span>
        </div>

        <!-- 主评论输入 -->
        <div v-if="auth.token" class="main-composer">
          <CommentComposer
            ref="mainComposerRef"
            :submitting="commentSubmitting"
            submit-label="发表评论"
            placeholder="写下你的评论，分享你的见解…（支持插入表情）"
            @submit="submitComment"
          />
        </div>
        <div v-else class="login-prompt">
          <div class="login-prompt-icon" aria-hidden="true">💬</div>
          <div class="login-prompt-text">
            <strong>登录后参与讨论</strong>
            <span>发表评论、回复他人，和作者一起交流想法</span>
          </div>
          <RouterLink
            :to="{ path: '/login', query: { redirect: route.fullPath } }"
            class="btn btn-primary btn-sm"
          >
            去登录
          </RouterLink>
        </div>

        <!-- 评论加载 -->
        <div v-if="commentsLoading" class="comment-skeletons" aria-hidden="true">
          <div v-for="index in 3" :key="index" class="comment-skeleton">
            <div class="skeleton skeleton-avatar-sm"></div>
            <div class="comment-skeleton-body">
              <div class="skeleton sk-line sk-w-30"></div>
              <div class="skeleton sk-line sk-w-100"></div>
              <div class="skeleton sk-line sk-w-60"></div>
            </div>
          </div>
        </div>

        <!-- 评论错误 -->
        <div v-else-if="commentsError" class="state-box comments-state">
          <span class="state-emoji">😢</span>
          <h3>评论加载失败</h3>
          <p>{{ commentsError }}</p>
          <div class="state-actions">
            <button type="button" class="btn btn-outline btn-sm" @click="loadComments">重新加载评论</button>
          </div>
        </div>

        <!-- 评论空状态 -->
        <div v-else-if="commentTree.length === 0" class="state-box comments-state">
          <span class="state-emoji">🌱</span>
          <h3>还没有评论</h3>
          <p>{{ auth.token ? '来抢占第一个沙发，说说你的想法吧。' : '登录后成为第一个评论的人吧。' }}</p>
        </div>

        <!-- 评论列表 -->
        <ul v-else class="comment-list">
          <li v-for="group in commentTree" :key="group.comment.id" class="comment-item">
            <div class="comment-main">
              <RouterLink
                v-if="userLink(group.comment.author)"
                :to="userLink(group.comment.author)"
                class="comment-avatar-link"
                :aria-label="`查看 ${(group.comment.author && (group.comment.author.nickname || group.comment.author.username)) || '匿名用户'} 的主页`"
              >
                <UserAvatar :user="group.comment.author" :size="40" />
              </RouterLink>
              <UserAvatar v-else :user="group.comment.author" :size="40" />
              <div class="comment-body">
                <div class="comment-head">
                  <RouterLink
                    v-if="userLink(group.comment.author)"
                    :to="userLink(group.comment.author)"
                    class="comment-author comment-author-link"
                  >
                    {{ (group.comment.author && (group.comment.author.nickname || group.comment.author.username)) || '匿名用户' }}
                  </RouterLink>
                  <span v-else class="comment-author">{{ (group.comment.author && (group.comment.author.nickname || group.comment.author.username)) || '匿名用户' }}</span>
                  <span v-if="isPostAuthorComment(group.comment)" class="comment-badge">作者</span>
                  <span
                    class="comment-time"
                    :title="formatDateTime(group.comment.createdAt)"
                  >{{ timeAgo(group.comment.createdAt) }}</span>
                </div>
                <p class="comment-content">{{ group.comment.content }}</p>
                <div class="comment-actions">
                  <button
                    type="button"
                    class="text-btn"
                    :class="{ active: replyingTo === group.comment.id }"
                    @click="startReply(group.comment)"
                  >
                    <AppIcon name="reply" :size="13" />
                    <span>{{ replyingTo === group.comment.id ? '取消回复' : '回复' }}</span>
                  </button>
                  <button
                    v-if="canDeleteComment(group.comment)"
                    type="button"
                    class="text-btn danger"
                    @click="openDeleteComment(group.comment)"
                  >
                    <AppIcon name="trash" :size="13" />
                    <span>删除</span>
                  </button>
                  <button
                    v-if="canReport(group.comment.author)"
                    type="button"
                    class="text-btn"
                    @click="reportComment(group.comment)"
                  >
                    <AppIcon name="alert-circle" :size="13" />
                    <span>举报</span>
                  </button>
                </div>

                <!-- 回复输入框（一级回复） -->
                <div v-if="replyingTo === group.comment.id" class="reply-composer">
                  <CommentComposer
                    :ref="setReplyComposer"
                    compact
                    autofocus
                    :rows="2"
                    :submitting="replySubmitting"
                    submit-label="回复"
                    :placeholder="`回复 @${(group.comment.author && (group.comment.author.nickname || group.comment.author.username)) || '匿名用户'}：`"
                    :show-cancel="true"
                    @submit="submitReply"
                    @cancel="cancelReply"
                  />
                </div>

                <!-- 一级回复列表 -->
                <ul v-if="group.replies.length" class="reply-list">
                  <li v-for="reply in group.replies" :key="reply.id" class="reply-item">
                    <RouterLink
                      v-if="userLink(reply.author)"
                      :to="userLink(reply.author)"
                      class="comment-avatar-link"
                      :aria-label="`查看 ${(reply.author && (reply.author.nickname || reply.author.username)) || '匿名用户'} 的主页`"
                    >
                      <UserAvatar :user="reply.author" :size="30" />
                    </RouterLink>
                    <UserAvatar v-else :user="reply.author" :size="30" />
                    <div class="reply-body">
                      <div class="comment-head">
                        <RouterLink
                          v-if="userLink(reply.author)"
                          :to="userLink(reply.author)"
                          class="comment-author comment-author-link"
                        >
                          {{ (reply.author && (reply.author.nickname || reply.author.username)) || '匿名用户' }}
                        </RouterLink>
                        <span v-else class="comment-author">{{ (reply.author && (reply.author.nickname || reply.author.username)) || '匿名用户' }}</span>
                        <span v-if="isPostAuthorComment(reply)" class="comment-badge">作者</span>
                        <span class="comment-time" :title="formatDateTime(reply.createdAt)">{{ timeAgo(reply.createdAt) }}</span>
                      </div>
                      <p class="comment-content reply-content">{{ reply.content }}</p>
                      <div class="comment-actions">
                        <button
                          v-if="canDeleteComment(reply)"
                          type="button"
                          class="text-btn danger"
                          @click="openDeleteComment(reply)"
                        >
                          <AppIcon name="trash" :size="13" />
                          <span>删除</span>
                        </button>
                        <button
                          v-if="canReport(reply.author)"
                          type="button"
                          class="text-btn"
                          @click="reportComment(reply)"
                        >
                          <AppIcon name="alert-circle" :size="13" />
                          <span>举报</span>
                        </button>
                      </div>
                    </div>
                  </li>
                </ul>
              </div>
            </div>
          </li>
        </ul>
      </section>
    </template>

    <!-- 删除帖子确认 -->
    <ConfirmModal
      :open="deleteModalOpen"
      title="删除这篇帖子？"
      message="删除后无法恢复，帖子下的评论也将一并清除。"
      confirm-text="删除帖子"
      :loading="deletingPost"
      @confirm="confirmDeletePost"
      @cancel="deleteModalOpen = false"
    />

    <!-- 删除评论确认 -->
    <ConfirmModal
      :open="deleteCommentModalOpen"
      title="删除这条评论？"
      message="删除后无法恢复，确定要删除这条评论吗？"
      confirm-text="删除评论"
      :loading="deletingComment"
      @confirm="confirmDeleteComment"
      @cancel="cancelDeleteComment"
    />

    <!-- 举报弹窗：成功提示与提交逻辑由 ReportDialog 自己负责，这里只提供目标 -->
    <ReportDialog
      v-model:open="reportOpen"
      :target-type="reportType"
      :target-id="reportId"
      :target-title="reportTitle"
    />
  </div>
</template>

<style scoped>
.detail-page {
  max-width: 920px;
  padding-top: 22px;
  padding-bottom: 30px;
}

.detail-topbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 14px;
}

.back-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 7px 12px;
  border: 1px solid var(--color-border);
  border-radius: 10px;
  background: #fff;
  color: var(--color-text-secondary);
  font-size: 0.84rem;
  font-weight: 600;
  box-shadow: var(--shadow-xs);
  transition: color var(--transition), border-color var(--transition), background-color var(--transition);
}

.back-btn:hover {
  border-color: #c7d2fe;
  background: var(--color-primary-soft);
  color: var(--color-primary);
}

.topbar-crumb {
  overflow: hidden;
  color: var(--color-text-muted);
  font-size: 0.8rem;
  white-space: nowrap;
  text-overflow: ellipsis;
}

/* ---------------- 文章卡片 ---------------- */
.article-card {
  padding: 34px 38px 30px;
}

.article-tags {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.article-category {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 5px 13px;
  border-radius: 999px;
  color: #fff;
  font-size: 0.8rem;
  font-weight: 700;
  box-shadow: 0 6px 16px rgba(15, 23, 42, 0.16);
  transition: transform var(--transition), box-shadow var(--transition);
}

.article-category:hover {
  transform: translateY(-1px);
  box-shadow: 0 9px 20px rgba(15, 23, 42, 0.22);
}

.article-flag {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 5px 11px;
  border-radius: 999px;
  background: #f1f5f9;
  color: var(--color-text-secondary);
  font-size: 0.76rem;
  font-weight: 600;
}

.article-title {
  margin-top: 16px;
  font-size: clamp(1.45rem, 3vw, 2rem);
  font-weight: 800;
  line-height: 1.4;
  letter-spacing: 0.01em;
  word-break: break-word;
}

.article-summary {
  margin-top: 12px;
  padding: 12px 16px;
  border-left: 4px solid #a5b4fc;
  border-radius: 0 12px 12px 0;
  background: linear-gradient(90deg, #f5f3ff 0%, #f8fafc 100%);
  color: var(--color-text-secondary);
  font-size: 0.92rem;
  line-height: 1.8;
  white-space: pre-wrap;
  word-break: break-word;
}

.article-meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
  margin-top: 20px;
  padding-top: 18px;
  border-top: 1px solid var(--color-border);
}

.meta-author {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
  flex-wrap: wrap;
}

.meta-author-info {
  display: flex;
  flex-direction: column;
  min-width: 0;
  flex: 1 1 auto;
  line-height: 1.4;
}

.meta-author-avatar {
  display: inline-flex;
  flex-shrink: 0;
  border-radius: 50%;
  transition: transform var(--transition);
}

.meta-author-avatar:hover {
  transform: translateY(-1px);
}

.meta-author-name {
  color: var(--color-text);
  font-size: 0.92rem;
  font-weight: 700;
}

.meta-author-link {
  display: inline-block;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  transition: color var(--transition);
}

.meta-author-link:hover {
  color: var(--color-primary);
  text-decoration: underline;
}

/* 关注按钮沿用页面胶囊形操作按钮的语言，状态颜色与品牌紫/已点赞区分。 */
.follow-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  flex-shrink: 0;
  padding: 5px 13px;
  border: 1.5px solid #c7d2fe;
  border-radius: 999px;
  background: #eef2ff;
  color: var(--color-primary-dark);
  font-size: 0.78rem;
  font-weight: 700;
  line-height: 1.45;
  white-space: nowrap;
  transition: color var(--transition), background-color var(--transition),
    border-color var(--transition), transform var(--transition);
}

.follow-btn:hover {
  border-color: #a5b4fc;
  background: #e0e7ff;
  transform: translateY(-1px);
}

.follow-btn.following {
  border-color: var(--color-border);
  background: #fff;
  color: var(--color-text-secondary);
}

.follow-btn.following:hover {
  border-color: #fecaca;
  background: #fef2f2;
  color: #dc2626;
}

.follow-btn:disabled {
  opacity: 0.65;
  cursor: default;
  transform: none;
}

.meta-author-sub {
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px;
  color: var(--color-text-muted);
  font-size: 0.76rem;
}

.meta-dot {
  margin: 0 1px;
}

.meta-stats {
  display: flex;
  align-items: center;
  gap: 14px;
  color: var(--color-text-secondary);
  font-size: 0.82rem;
}

.meta-stat {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 4px 6px;
  border: none;
  border-radius: 8px;
  background: transparent;
  color: inherit;
  font-size: inherit;
}

.meta-stat.clickable:hover {
  background: var(--color-primary-soft);
  color: var(--color-primary);
}

.article-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 14px;
}

.like-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 8px 14px;
  border: 1.5px solid var(--color-border);
  border-radius: 999px;
  background: #fff;
  color: var(--color-text-secondary);
  font-size: 0.85rem;
  font-weight: 600;
  transition: color var(--transition), background-color var(--transition),
    border-color var(--transition), transform var(--transition), box-shadow var(--transition);
}

.like-btn:hover {
  border-color: #fda4af;
  color: #e11d48;
  background: #fff1f2;
  transform: translateY(-1px);
}

.like-btn.liked {
  border-color: transparent;
  background: linear-gradient(135deg, #fb7185 0%, #e11d48 100%);
  color: #fff;
  box-shadow: 0 8px 18px rgba(225, 29, 72, 0.26);
}

.like-btn.liked:hover {
  color: #fff;
  background: linear-gradient(135deg, #fb7185 0%, #e11d48 100%);
}

.like-btn:disabled {
  opacity: 0.7;
}

.like-count {
  padding: 1px 7px;
  border-radius: 999px;
  background: rgba(15, 23, 42, 0.06);
  font-size: 0.76rem;
}

.like-btn.liked .like-count {
  background: rgba(255, 255, 255, 0.24);
}

/* 收藏按钮与点赞按钮同形，用琥珀色区分两种操作，避免误触。 */
.favorite-btn:hover {
  border-color: #fcd34d;
  color: #b45309;
  background: #fffbeb;
}

.favorite-btn.favorited {
  border-color: transparent;
  background: linear-gradient(135deg, #fbbf24 0%, #f59e0b 100%);
  color: #fff;
  box-shadow: 0 8px 18px rgba(245, 158, 11, 0.28);
}

.favorite-btn.favorited:hover {
  border-color: transparent;
  color: #fff;
  background: linear-gradient(135deg, #fbbf24 0%, #f59e0b 100%);
}

.favorite-btn.favorited .like-count {
  background: rgba(255, 255, 255, 0.26);
}

.report-btn {
  margin-left: auto;
  color: var(--color-text-muted);
}

.report-btn:hover {
  background: #fef2f2;
  color: #dc2626;
}

.article-media {
  margin-top: 24px;
  overflow: hidden;
  border-radius: 18px;
  background: #0f172a;
  box-shadow: var(--shadow-md);
}

.article-video {
  display: block;
  width: 100%;
  max-height: 560px;
  background: #000;
  outline: none;
}

.article-cover {
  display: block;
  width: 100%;
  max-height: 520px;
  object-fit: cover;
  background: #e2e8f0;
}

.article-content {
  margin-top: 26px;
  color: #334155;
  font-size: 1rem;
  line-height: 1.95;
  letter-spacing: 0.01em;
  white-space: pre-wrap;
  word-break: break-word;
  overflow-wrap: anywhere;
}

/* Markdown 正文由 MarkdownContent 提供排版，这里只负责外边距与溢出兜底。 */
.article-markdown {
  margin-top: 26px;
  min-width: 0;
  color: #334155;
  font-size: 1rem;
  line-height: 1.9;
  overflow-wrap: anywhere;
}

.article-markdown :deep(pre) {
  max-width: 100%;
  overflow-x: auto;
}

.article-markdown :deep(img),
.article-markdown :deep(video) {
  max-width: 100%;
  height: auto;
}

.article-markdown :deep(table) {
  display: block;
  max-width: 100%;
  overflow-x: auto;
}

.article-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
  margin-top: 30px;
  padding-top: 18px;
  border-top: 1px dashed var(--color-border);
}

.article-foot-tip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  color: var(--color-text-muted);
  font-size: 0.82rem;
}

.like-active {
  border-color: #fecdd3;
  background: #fff1f2;
  color: #e11d48;
}

/* ---------------- 评论 ---------------- */
.comments-card {
  margin-top: 20px;
  padding: 26px 30px 22px;
  scroll-margin-top: 86px;
}

.comments-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 16px;
}

.comments-title {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  font-size: 1.12rem;
  font-weight: 800;
}

.comments-count {
  display: inline-grid;
  place-items: center;
  min-width: 26px;
  height: 24px;
  padding: 0 8px;
  border-radius: 999px;
  background: var(--color-primary-soft);
  color: var(--color-primary-dark);
  font-size: 0.78rem;
  font-weight: 700;
}

.comments-hint {
  color: var(--color-text-muted);
  font-size: 0.78rem;
}

.main-composer {
  margin-bottom: 18px;
}

.login-prompt {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 18px;
  padding: 14px 16px;
  border: 1px dashed #c7d2fe;
  border-radius: 16px;
  background: linear-gradient(135deg, #f5f3ff 0%, #eef2ff 100%);
}

.login-prompt-icon {
  display: grid;
  place-items: center;
  flex-shrink: 0;
  width: 42px;
  height: 42px;
  border-radius: 13px;
  background: #fff;
  font-size: 1.2rem;
  box-shadow: var(--shadow-xs);
}

.login-prompt-text {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-width: 0;
  line-height: 1.45;
}

.login-prompt-text strong {
  font-size: 0.9rem;
}

.login-prompt-text span {
  color: var(--color-text-secondary);
  font-size: 0.79rem;
}

.comments-state {
  padding: 34px 16px;
}

.comment-list {
  display: flex;
  flex-direction: column;
}

.comment-item {
  padding: 18px 0;
  border-top: 1px solid var(--color-border);
}

.comment-item:first-child {
  border-top: none;
}

.comment-main {
  display: flex;
  align-items: flex-start;
  gap: 12px;
}

.comment-body {
  flex: 1;
  min-width: 0;
}

.comment-head {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 7px;
  line-height: 1.4;
}

.comment-author {
  color: var(--color-text);
  font-size: 0.9rem;
  font-weight: 700;
}

.comment-author-link {
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  transition: color var(--transition);
}

.comment-author-link:hover {
  color: var(--color-primary);
  text-decoration: underline;
}

.comment-avatar-link {
  display: inline-flex;
  flex-shrink: 0;
  align-self: flex-start;
  border-radius: 50%;
  transition: transform var(--transition);
}

.comment-avatar-link:hover {
  transform: translateY(-1px);
}

.comment-badge {
  padding: 1px 7px;
  border-radius: 999px;
  background: linear-gradient(135deg, #eef2ff 0%, #f5f3ff 100%);
  border: 1px solid #c7d2fe;
  color: var(--color-primary-dark);
  font-size: 0.68rem;
  font-weight: 700;
}

.comment-time {
  color: var(--color-text-muted);
  font-size: 0.76rem;
}

.comment-content {
  margin-top: 6px;
  color: #334155;
  font-size: 0.92rem;
  line-height: 1.8;
  white-space: pre-wrap;
  word-break: break-word;
  overflow-wrap: anywhere;
}

.reply-content {
  font-size: 0.89rem;
}

.comment-actions {
  display: flex;
  align-items: center;
  gap: 2px;
  margin-top: 4px;
  margin-left: -6px;
}

.comment-actions .text-btn.active {
  color: var(--color-primary);
  background: var(--color-primary-soft);
}

.reply-composer {
  margin-top: 10px;
}

.reply-list {
  display: flex;
  flex-direction: column;
  gap: 12px;
  margin-top: 12px;
  padding: 14px 16px;
  border-radius: 16px;
  background: var(--color-surface-soft);
  border: 1px solid rgba(226, 232, 240, 0.7);
}

.reply-item {
  display: flex;
  align-items: flex-start;
  gap: 9px;
}

.reply-item + .reply-item {
  padding-top: 12px;
  border-top: 1px dashed var(--color-border);
}

.reply-body {
  flex: 1;
  min-width: 0;
}

.reply-body .comment-author {
  font-size: 0.85rem;
}

/* ---------------- 加载骨架 ---------------- */
.loading-card {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.sk-line {
  height: 14px;
  border-radius: 7px;
}

.sk-w-100 {
  width: 100%;
}
.sk-w-80 {
  width: 80%;
}
.sk-w-60 {
  width: 60%;
}
.sk-w-30 {
  width: 30%;
}
.sk-w-20 {
  width: 20%;
}

.sk-title {
  width: 72%;
  height: 30px;
  margin-top: 6px;
}

.sk-meta {
  display: flex;
  align-items: center;
  gap: 10px;
  margin: 10px 0 4px;
}

.sk-avatar {
  width: 42px;
  height: 42px;
  border-radius: 50%;
  flex-shrink: 0;
}

.sk-meta-text {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 7px;
}

.sk-media {
  width: 100%;
  aspect-ratio: 16 / 7;
  border-radius: 16px;
}

.comment-skeletons {
  display: flex;
  flex-direction: column;
  gap: 20px;
  padding: 8px 0 4px;
}

.comment-skeleton {
  display: flex;
  gap: 12px;
}

.skeleton-avatar-sm {
  width: 40px;
  height: 40px;
  border-radius: 50%;
  flex-shrink: 0;
}

.comment-skeleton-body {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 9px;
}

@media (max-width: 720px) {
  .detail-page {
    padding-top: 14px;
  }

  .article-card {
    padding: 22px 18px 20px;
  }

  .article-meta {
    align-items: flex-start;
    flex-direction: column;
  }

  .article-content {
    font-size: 0.96rem;
    line-height: 1.9;
  }

  .article-markdown {
    font-size: 0.96rem;
    line-height: 1.85;
  }

  .report-btn {
    margin-left: 0;
  }

  .comments-card {
    padding: 20px 16px 16px;
  }

  .comments-hint {
    display: none;
  }

  .login-prompt {
    flex-wrap: wrap;
  }

  .login-prompt-text {
    flex-basis: calc(100% - 60px);
  }

  .login-prompt .btn {
    width: 100%;
  }

  .reply-list {
    padding: 12px;
  }
}
</style>
