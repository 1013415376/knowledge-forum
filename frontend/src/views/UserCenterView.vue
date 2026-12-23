<script setup>
/**
 * 登录个人中心 /me?tab=posts|comments|likes|favorites|history|drafts
 *
 * - 每个 tab 独立维护加载/错误/分页状态，切换 tab 时保留已加载内容，避免重复请求；
 * - tab 与 URL query 双向同步，刷新页面或分享链接可以直达指定 tab；
 * - 资料保存后同步 auth.user，Navbar 上的昵称/头像无需刷新即可更新，同时保留 roles。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AppIcon from '../components/AppIcon.vue'
import UserAvatar from '../components/UserAvatar.vue'
import PostCard from '../components/PostCard.vue'
import CompactPostCard from '../components/CompactPostCard.vue'
import ConfirmModal from '../components/ConfirmModal.vue'
import { draftApi, uploadApi, userApi } from '../api'
import { auth, setUser } from '../store/auth'
import { showToast } from '../store/toast'
import { formatCount, formatDateTime } from '../utils/format'

const route = useRoute()
const router = useRouter()

const TABS = [
  {
    key: 'posts',
    label: '我的帖子',
    icon: 'layers',
    size: 6,
    emoji: '📝',
    emptyTitle: '你还没有发布过帖子',
    emptyDesc: '把最近学到的东西写下来，和社区里的伙伴一起交流吧。',
    actionTo: '/editor',
    actionLabel: '写一篇帖子',
    actionIcon: 'edit',
  },
  {
    key: 'comments',
    label: '我的评论',
    icon: 'comment',
    size: 8,
    emoji: '💬',
    emptyTitle: '你还没有发表过评论',
    emptyDesc: '读到有共鸣的内容时，留下你的想法吧。',
    actionTo: '/',
    actionLabel: '去首页逛逛',
    actionIcon: 'home',
  },
  {
    key: 'likes',
    label: '我的点赞',
    icon: 'heart',
    size: 8,
    emoji: '❤️',
    emptyTitle: '还没有点赞过帖子',
    emptyDesc: '看到喜欢的帖子，点个赞让作者知道。',
    actionTo: '/',
    actionLabel: '去首页逛逛',
    actionIcon: 'home',
  },
  {
    key: 'favorites',
    label: '我的收藏',
    icon: 'book',
    size: 8,
    emoji: '⭐',
    emptyTitle: '收藏夹还是空的',
    emptyDesc: '把想反复阅读的帖子收藏起来，随时回来看。',
    actionTo: '/',
    actionLabel: '去首页逛逛',
    actionIcon: 'home',
  },
  {
    key: 'history',
    label: '阅读历史',
    icon: 'clock',
    size: 8,
    emoji: '🕘',
    emptyTitle: '还没有阅读记录',
    emptyDesc: '打开一篇帖子后，阅读记录会自动出现在这里。',
    actionTo: '/',
    actionLabel: '去首页逛逛',
    actionIcon: 'home',
  },
  {
    key: 'drafts',
    label: '草稿箱',
    icon: 'edit',
    size: 0,
    emoji: '🗂️',
    emptyTitle: '草稿箱是空的',
    emptyDesc: '编辑帖子时保存的草稿会出现在这里，方便下次继续。',
    actionTo: '/editor',
    actionLabel: '开始写作',
    actionIcon: 'edit',
  },
]
const TAB_KEYS = TABS.map((tab) => tab.key)

const NICKNAME_MAX = 50
const BIO_MAX = 255
const AVATAR_MAX = 255
const AVATAR_TYPES = ['image/jpeg', 'image/png', 'image/gif', 'image/webp']
const AVATAR_MAX_SIZE = 5 * 1024 * 1024

function normalizeTab(raw) {
  const value = Array.isArray(raw) ? raw[0] : raw
  return TAB_KEYS.includes(value) ? value : 'posts'
}

/* ============================ 资料卡 ============================ */
const profile = ref(null)
const profileLoading = ref(true)
const profileError = ref('')
let profileSeq = 0

const displayName = computed(() => {
  const user = (profile.value && profile.value.user) || {}
  return user.nickname || user.username || '知享用户'
})
const centerStats = computed(() => {
  const p = profile.value || {}
  return [
    { key: 'posts', label: '发布', icon: 'edit', value: p.postCount },
    { key: 'likes', label: '被赞', icon: 'heart', value: p.receivedLikeCount },
    { key: 'followers', label: '粉丝', icon: 'user', value: p.followerCount },
    { key: 'following', label: '关注', icon: 'trending-up', value: p.followingCount },
  ]
})

function syncAuthUser(serverUser) {
  if (!serverUser) return
  const prev = auth.user || {}
  setUser({
    ...prev,
    ...serverUser,
    // 角色以本次服务端返回为准；万一返回体没有 roles，则保留原值，避免误清管理员入口提示。
    roles: Array.isArray(serverUser.roles) ? serverUser.roles : Array.isArray(prev.roles) ? prev.roles : [],
  })
}

async function loadProfile() {
  const seq = ++profileSeq
  profileLoading.value = true
  profileError.value = ''
  try {
    const data = await userApi.me({ silent: true })
    if (seq !== profileSeq) return
    if (!data || !data.user) throw new Error('个人资料数据异常，请稍后重试')
    profile.value = data
    syncAuthUser(data.user)
  } catch (error) {
    if (seq !== profileSeq) return
    profileError.value = (error && error.message) || '个人资料加载失败，请稍后重试'
  } finally {
    if (seq === profileSeq) profileLoading.value = false
  }
}

/* ============================ 标签页与分页列表 ============================ */
const activeTab = ref(normalizeTab(route.query.tab))
const currentTab = computed(() => TABS.find((tab) => tab.key === activeTab.value) || TABS[0])

function createTabState() {
  return {
    items: [],
    page: 0,
    pages: 0,
    total: 0,
    loading: false,
    loadingMore: false,
    error: '',
    loaded: false,
    // seq 在每次请求前自增；只有最后一次请求的响应允许写回状态
    seq: 0,
  }
}

// 用 reactive 包一层普通对象：每个 tab 的状态互相隔离，切换 tab 不会丢已加载的分页进度
const tabStates = reactive(Object.fromEntries(TAB_KEYS.map((key) => [key, createTabState()])))
const currentState = computed(() => tabStates[activeTab.value])

const tabLoaders = {
  posts: (params) => userApi.myPosts(params, { silent: true }),
  comments: (params) => userApi.myComments(params, { silent: true }),
  likes: (params) => userApi.myLikes(params, { silent: true }),
  favorites: (params) => userApi.myFavorites(params, { silent: true }),
  history: (params) => userApi.myHistory(params, { silent: true }),
}

function tabItemKey(tab, item) {
  if (tab === 'history') return String(item && item.post ? item.post.id : '')
  return String(item && item.id)
}

function canLoadMore(tab) {
  const state = tabStates[tab]
  if (!state || !state.loaded || tab === 'drafts') return false
  if (state.pages > 0) return state.page < state.pages
  if (state.total > 0) return state.items.length < state.total
  return false
}

/**
 * 加载某个 tab。
 * @param {string} tab tab key
 * @param {boolean} more true 表示“加载更多”（追加下一页）；草稿箱不分页，始终整体刷新
 */
async function loadTab(tab, more = false) {
  const meta = TABS.find((item) => item.key === tab)
  const state = tabStates[tab]
  if (!meta || !state) return

  const isMore = more && tab !== 'drafts'
  if (isMore && (state.loading || state.loadingMore || !state.loaded || !canLoadMore(tab))) return
  // 刷新已有内容时不叠加多个并发请求
  if (!isMore && state.loading) return

  const seq = ++state.seq
  const nextPage = isMore ? state.page + 1 : 1
  if (isMore) {
    state.loadingMore = true
  } else {
    state.loading = true
    state.error = ''
  }

  try {
    if (tab === 'drafts') {
      const list = await draftApi.list()
      if (seq !== state.seq) return
      const records = Array.isArray(list) ? list : []
      state.items = records
      state.page = 1
      state.pages = 1
      state.total = records.length
    } else {
      const data = await tabLoaders[tab]({ page: nextPage, size: meta.size }, { silent: true })
      if (seq !== state.seq) return
      let records = []
      if (tab === 'history') {
        // 兼容后端返回 {post, viewedAt}，同时过滤掉防御性空项
        records = (data && Array.isArray(data.records) ? data.records : []).filter((item) => item && item.post)
      } else {
        records = data && Array.isArray(data.records) ? data.records : []
      }
      if (isMore) {
        const seen = new Set(state.items.map((item) => tabItemKey(tab, item)))
        state.items = state.items.concat(records.filter((item) => !seen.has(tabItemKey(tab, item))))
      } else {
        state.items = records
      }
      state.page = Number(data && data.page) || nextPage
      state.pages = Number(data && data.pages) || 0
      state.total = Number(data && data.total) || 0
    }
    state.loaded = true
  } catch (error) {
    if (seq !== state.seq) return
    const message = (error && error.message) || '加载失败，请稍后重试'
    if (isMore || (state.loaded && state.items.length)) {
      // 已有内容时刷新失败不清空列表，保留旧数据并轻提示
      showToast(message, 'error')
    } else {
      state.error = message
    }
  } finally {
    if (seq === state.seq) {
      state.loading = false
      state.loadingMore = false
    }
  }
}

function selectTab(key) {
  if (!TAB_KEYS.includes(key)) return
  if (key === activeTab.value) {
    // 再次点击当前 tab：草稿箱做一次刷新（从编辑页返回等情况），其他 tab 不重复请求
    if (key === 'drafts' && !tabStates.drafts.loading) loadTab('drafts')
    return
  }
  activeTab.value = key
  if (route.query.tab !== key) {
    router.replace({ path: '/me', query: { ...route.query, tab: key } }).catch(() => {})
  }
}

// 键盘操作：← → 切换 / Home End 跳转两端，符合 tablist 的交互习惯
function onTabKeydown(event, index) {
  const handled = ['ArrowLeft', 'ArrowRight', 'Home', 'End']
  if (!handled.includes(event.key)) return
  event.preventDefault()
  let nextIndex = index
  if (event.key === 'ArrowRight') nextIndex = (index + 1) % TABS.length
  else if (event.key === 'ArrowLeft') nextIndex = (index - 1 + TABS.length) % TABS.length
  else if (event.key === 'Home') nextIndex = 0
  else nextIndex = TABS.length - 1
  const nextKey = TABS[nextIndex].key
  selectTab(nextKey)
  nextTick(() => {
    const el = document.getElementById(`uc-tab-${nextKey}`)
    if (el && typeof el.focus === 'function') el.focus()
  })
}

// 首次进入 activeTab 时按需加载；切回已加载的 tab 直接用缓存
watch(
  activeTab,
  (key) => {
    const state = tabStates[key]
    if (state && !state.loaded) loadTab(key)
  },
  { immediate: true }
)

// 浏览器前进/后退改变 ?tab 时同步；离开 /me 的过渡态不处理
watch(
  () => route.query.tab,
  (raw) => {
    if (route.path !== '/me') return
    const key = normalizeTab(raw)
    if (key !== activeTab.value) activeTab.value = key
  }
)

/* ============================ 草稿删除 ============================ */
const draftToDelete = ref(null)
const deleteOpen = ref(false)
const deleting = ref(false)

const deleteMessage = computed(() => {
  if (!draftToDelete.value) return ''
  const title = draftToDelete.value.title || '未命名草稿'
  return `删除后无法恢复，确定要删除草稿「${title}」吗？`
})

function askDeleteDraft(draft) {
  if (!draft || deleting.value) return
  draftToDelete.value = draft
  deleteOpen.value = true
}

function cancelDeleteDraft() {
  if (deleting.value) return
  deleteOpen.value = false
  draftToDelete.value = null
}

async function confirmDeleteDraft() {
  if (deleting.value || !draftToDelete.value) return
  const draft = draftToDelete.value
  const state = tabStates.drafts
  deleting.value = true
  try {
    await draftApi.remove(draft.id)
    state.items = state.items.filter((item) => String(item.id) !== String(draft.id))
    state.total = state.items.length
    deleteOpen.value = false
    draftToDelete.value = null
    showToast('草稿已删除', 'success')
  } catch (error) {
    showToast((error && error.message) || '删除失败，请稍后重试', 'error')
  } finally {
    deleting.value = false
  }
}

/* ============================ 编辑资料 ============================ */
const editOpen = ref(false)
const saving = ref(false)
const uploading = ref(false)
const uploadProgress = ref(0)
const nicknameInput = ref(null)
const modalRef = ref(null)
const avatarFileInput = ref(null)
const form = reactive({ nickname: '', bio: '', avatar: '' })
const errors = reactive({ nickname: '', bio: '', avatar: '' })

let uploadController = null
let focusBeforeEdit = null
let overflowBeforeEdit = ''

const avatarPreviewUser = computed(() => ({
  id: (profile.value && profile.value.user && profile.value.user.id) || 0,
  nickname: form.nickname.trim() || '我',
  avatar: form.avatar.trim(),
}))

function clearEditErrors() {
  errors.nickname = ''
  errors.bio = ''
  errors.avatar = ''
}

function openEdit() {
  if (!profile.value) return
  const user = profile.value.user || {}
  form.nickname = user.nickname || ''
  form.bio = user.bio || ''
  form.avatar = user.avatar || ''
  clearEditErrors()
  focusBeforeEdit = document.activeElement instanceof HTMLElement ? document.activeElement : null
  editOpen.value = true
  nextTick(() => {
    window.requestAnimationFrame(() => {
      if (nicknameInput.value) nicknameInput.value.focus()
    })
  })
}

function abortAvatarUpload() {
  if (uploadController) {
    try {
      uploadController.abort()
    } catch (e) {
      // 忽略取消异常
    }
  }
}

function closeEdit() {
  if (saving.value) return
  if (uploading.value) abortAvatarUpload()
  editOpen.value = false
}

// 弹窗打开期间锁定背景滚动并监听键盘；关闭/卸载时恢复现场
function onEditKeydown(event) {
  if (!editOpen.value) return
  if (event.key === 'Escape') {
    event.preventDefault()
    closeEdit()
    return
  }
  if (event.key !== 'Tab') return
  const root = modalRef.value
  if (!root) return
  const nodes = Array.from(
    root.querySelectorAll(
      'button:not([disabled]), input:not([disabled]):not([tabindex="-1"]), textarea:not([disabled]), a[href], [tabindex]:not([tabindex="-1"])'
    )
  ).filter((el) => el.offsetParent !== null)
  if (!nodes.length) return
  const first = nodes[0]
  const last = nodes[nodes.length - 1]
  const active = document.activeElement
  if (event.shiftKey) {
    if (active === first || !root.contains(active)) {
      event.preventDefault()
      last.focus()
    }
  } else if (active === last || !root.contains(active)) {
    event.preventDefault()
    first.focus()
  }
}

watch(editOpen, (open) => {
  document.removeEventListener('keydown', onEditKeydown)
  if (open) {
    overflowBeforeEdit = document.body.style.overflow
    document.body.style.overflow = 'hidden'
    document.addEventListener('keydown', onEditKeydown)
  } else {
    document.body.style.overflow = overflowBeforeEdit
    nextTick(() => {
      if (focusBeforeEdit && document.contains(focusBeforeEdit)) focusBeforeEdit.focus()
      focusBeforeEdit = null
    })
  }
})

function validateAvatarUrl(value) {
  if (!value) return ''
  if (/\s/.test(value)) return '头像地址不能包含空格'
  if (/^https?:\/\//i.test(value)) {
    try {
      const parsed = new URL(value)
      if (parsed.protocol === 'http:' || parsed.protocol === 'https:') return ''
    } catch (e) {
      // 落入下方统一错误
    }
    return '头像地址不是有效的链接，请检查后重试'
  }
  // 与后端校验保持一致：仅允许 http(s) 或本站 /uploads/ 路径，拒绝 javascript: 等协议
  if (value.startsWith('/uploads/')) return ''
  return '头像仅支持 http(s):// 链接或站内 /uploads/ 地址'
}

function validateForm() {
  clearEditErrors()
  const nickname = form.nickname.trim()
  const bio = form.bio.trim()
  const avatar = form.avatar.trim()
  let ok = true

  if (!nickname) {
    errors.nickname = '昵称不能为空'
    ok = false
  } else if (nickname.length > NICKNAME_MAX) {
    errors.nickname = `昵称不能超过 ${NICKNAME_MAX} 个字符`
    ok = false
  }
  if (bio.length > BIO_MAX) {
    errors.bio = `简介不能超过 ${BIO_MAX} 个字符`
    ok = false
  }
  if (avatar.length > AVATAR_MAX) {
    errors.avatar = `头像地址不能超过 ${AVATAR_MAX} 个字符`
    ok = false
  } else {
    const avatarError = validateAvatarUrl(avatar)
    if (avatarError) {
      errors.avatar = avatarError
      ok = false
    }
  }

  if (!ok) {
    nextTick(() => {
      const ids = { nickname: 'profile-nickname', bio: 'profile-bio', avatar: 'profile-avatar' }
      const firstKey = ['nickname', 'bio', 'avatar'].find((key) => errors[key])
      const target = firstKey && document.getElementById(ids[firstKey])
      if (target && typeof target.focus === 'function') target.focus()
    })
    return null
  }
  return { nickname, bio, avatar }
}

async function saveProfile() {
  if (saving.value) return
  if (uploading.value) {
    showToast('头像正在上传，请稍候再保存', 'info')
    return
  }
  const payload = validateForm()
  if (!payload) return
  saving.value = true
  try {
    const data = await userApi.updateMe(payload)
    if (!data || !data.user) throw new Error('保存返回数据异常，请稍后重试')
    // 保留本地资料中后端未返回的字段（例如统计），并用返回的用户覆盖待更新字段
    profile.value = { ...(profile.value || {}), ...data, user: data.user }
    syncAuthUser(data.user)
    showToast('个人资料已保存', 'success')
    editOpen.value = false
  } catch (error) {
    const message = (error && error.message) || '保存失败，请稍后重试'
    showToast(message, 'error')
    // 后端的字段级校验错误同时显示在对应输入框下，方便直接修改
    if (error && error.status === 400) {
      if (/昵称/.test(message)) errors.nickname = message
      else if (/简介/.test(message)) errors.bio = message
      else if (/头像/.test(message)) errors.avatar = message
    }
  } finally {
    saving.value = false
  }
}

/* ---------------- 头像上传 ---------------- */
function triggerAvatarUpload() {
  if (uploading.value || saving.value) return
  const input = avatarFileInput.value
  if (!input) return
  input.value = ''
  input.click()
}

function clearAvatar() {
  if (uploading.value || saving.value) return
  form.avatar = ''
  errors.avatar = ''
}

async function uploadAvatar(file) {
  abortAvatarUpload()
  const controller = new AbortController()
  uploadController = controller
  uploading.value = true
  uploadProgress.value = 0
  try {
    const data = await uploadApi.upload(
      file,
      'image',
      (percent) => {
        if (uploadController === controller) uploadProgress.value = percent
      },
      controller.signal
    )
    if (uploadController !== controller) return
    if (!data || !data.url) throw new Error('上传返回数据异常，请重试')
    form.avatar = data.url
    errors.avatar = ''
    showToast('头像上传成功，点击“保存修改”后生效', 'success')
  } catch (error) {
    if (uploadController !== controller) return
    if (error && (error.isCanceled || error.name === 'CanceledError' || error.code === 'ERR_CANCELED')) {
      // 用户取消/关闭弹窗，不提示错误
    } else {
      showToast((error && error.message) || '头像上传失败，请稍后重试', 'error')
    }
  } finally {
    if (uploadController === controller) {
      uploading.value = false
      uploadProgress.value = 0
      uploadController = null
    }
  }
}

function onAvatarFileChange(event) {
  const input = event.target
  const file = input && input.files && input.files[0]
  if (input) input.value = ''
  if (!file) return
  if (!AVATAR_TYPES.includes(file.type)) {
    errors.avatar = '头像仅支持 JPG、PNG、GIF、WebP 格式的图片'
    showToast(errors.avatar, 'error')
    return
  }
  if (file.size > AVATAR_MAX_SIZE) {
    errors.avatar = '头像图片大小不能超过 5MB'
    showToast(errors.avatar, 'error')
    return
  }
  if (file.size === 0) {
    errors.avatar = '图片内容为空，请重新选择'
    showToast(errors.avatar, 'error')
    return
  }
  errors.avatar = ''
  uploadAvatar(file)
}

/* ============================ 生命周期 ============================ */
function retryProfile() {
  loadProfile()
}

// 资料卡不是标签页状态的一部分：进入个人中心就必须主动加载一次，切标签不会重新触发。
onMounted(() => {
  loadProfile()
})

onBeforeUnmount(() => {
  profileSeq += 1
  TAB_KEYS.forEach((key) => {
    tabStates[key].seq += 1
  })
  abortAvatarUpload()
  document.removeEventListener('keydown', onEditKeydown)
  if (editOpen.value) document.body.style.overflow = overflowBeforeEdit
})
</script>

<template>
  <main class="center-page">
    <div class="center-container">
      <!-- 资料卡骨架 -->
      <section v-if="profileLoading" class="profile-card profile-card-skeleton" aria-busy="true">
        <div class="profile-banner"></div>
        <div class="profile-main">
          <div class="skeleton sk-avatar"></div>
          <div class="sk-lines">
            <div class="skeleton sk-line w-30"></div>
            <div class="skeleton sk-line w-20"></div>
            <div class="skeleton sk-line w-55"></div>
          </div>
        </div>
        <p class="sr-only" role="status">正在加载个人资料…</p>
      </section>

      <!-- 资料加载失败 -->
      <section v-else-if="profileError" class="state-card" role="alert">
        <span class="state-emoji" aria-hidden="true">😵</span>
        <h1>个人资料加载失败</h1>
        <p>{{ profileError }}</p>
        <div class="state-actions">
          <button type="button" class="btn btn-primary" @click="retryProfile">
            <AppIcon name="restore" :size="16" />
            重试
          </button>
          <RouterLink to="/" class="btn btn-ghost">回到首页</RouterLink>
        </div>
      </section>

      <template v-else-if="profile">
        <!-- 资料卡 -->
        <section class="profile-card" aria-labelledby="uc-name">
          <div class="profile-banner" aria-hidden="true">
            <span class="banner-orb orb-a"></span>
            <span class="banner-orb orb-b"></span>
            <span class="banner-grid"></span>
          </div>
          <div class="profile-main">
            <div class="profile-avatar">
              <UserAvatar :user="profile.user" :size="96" />
            </div>
            <div class="profile-text">
              <div class="profile-name-line">
                <h1 id="uc-name" class="profile-name">{{ displayName }}</h1>
                <span class="profile-badge">个人中心</span>
              </div>
              <p class="profile-handle">
                <span>@{{ profile.user.username || 'user' }}</span>
                <span v-if="profile.user.id != null" class="handle-sep" aria-hidden="true">·</span>
                <span v-if="profile.user.id != null">UID {{ profile.user.id }}</span>
              </p>
              <p class="profile-bio" :class="{ 'profile-bio-empty': !profile.user.bio }">
                {{ profile.user.bio || '还没有填写个人简介，点击“编辑资料”介绍一下自己吧。' }}
              </p>
              <div class="profile-buttons">
                <button type="button" class="btn btn-primary btn-sm" @click="openEdit">
                  <AppIcon name="edit" :size="15" />
                  编辑资料
                </button>
                <RouterLink to="/notifications" class="btn btn-outline btn-sm">
                  <svg class="inline-bell" width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                    <path d="M18 8a6 6 0 0 0-12 0c0 7-3 9-3 9h18s-3-2-3-9" />
                    <path d="M13.7 21a2 2 0 0 1-3.4 0" />
                  </svg>
                  通知中心
                </RouterLink>
                <RouterLink :to="`/user/${profile.user.id}`" class="btn btn-outline btn-sm">
                  <AppIcon name="user" :size="15" />
                  查看公开主页
                </RouterLink>
              </div>
            </div>
            <div class="profile-stats" aria-label="我的数据统计">
              <div v-for="stat in centerStats" :key="stat.key" class="pstat">
                <span class="pstat-icon" :class="`pstat-${stat.key}`" aria-hidden="true">
                  <AppIcon :name="stat.icon" :size="17" />
                </span>
                <span class="pstat-value" :title="`${stat.label} ${stat.value}`">{{ formatCount(stat.value) }}</span>
                <span class="pstat-label">{{ stat.label }}</span>
              </div>
            </div>
          </div>
        </section>

        <!-- 标签栏 -->
        <div class="tabs-bar" role="tablist" aria-label="个人中心内容分类">
          <button
            v-for="(tab, index) in TABS"
            :id="`uc-tab-${tab.key}`"
            :key="tab.key"
            type="button"
            role="tab"
            class="tab-btn"
            :class="{ active: activeTab === tab.key }"
            :aria-selected="activeTab === tab.key"
            :aria-controls="`uc-panel-${tab.key}`"
            :tabindex="activeTab === tab.key ? 0 : -1"
            @click="selectTab(tab.key)"
            @keydown="onTabKeydown($event, index)"
          >
            <AppIcon :name="tab.icon" :size="16" />
            <span>{{ tab.label }}</span>
          </button>
        </div>

        <!-- 面板 -->
        <section
          :id="`uc-panel-${activeTab}`"
          class="tab-panel"
          role="tabpanel"
          :aria-labelledby="`uc-tab-${activeTab}`"
        >
          <div class="panel-head">
            <div class="panel-title-wrap">
              <h2 class="panel-title">{{ currentTab.label }}</h2>
              <span v-if="currentState.loaded && !currentState.loading && !currentState.error" class="panel-total">
                共 {{ currentState.total }} 条
              </span>
            </div>
            <div class="panel-tools">
              <RouterLink v-if="activeTab === 'drafts'" to="/editor" class="btn btn-primary btn-sm panel-new">
                <AppIcon name="plus" :size="15" />
                新建草稿
              </RouterLink>
              <button
                type="button"
                class="panel-refresh"
                :disabled="currentState.loading || currentState.loadingMore"
                :aria-label="`刷新${currentTab.label}`"
                @click="loadTab(activeTab)"
              >
                <AppIcon name="restore" :size="15" :class="{ spinning: currentState.loading }" />
                {{ currentState.loading ? '加载中…' : '刷新' }}
              </button>
            </div>
          </div>

          <!-- 首次加载 / 刷新中的骨架 -->
          <div v-if="currentState.loading" class="panel-skeleton" aria-busy="true">
            <div v-for="n in 4" :key="n" class="skeleton sk-row"></div>
            <p class="sr-only" role="status">正在加载{{ currentTab.label }}…</p>
          </div>

          <!-- 错误态 -->
          <div v-else-if="currentState.error" class="panel-state" role="alert">
            <span class="state-emoji" aria-hidden="true">😵</span>
            <h3>内容加载失败</h3>
            <p>{{ currentState.error }}</p>
            <button type="button" class="btn btn-primary btn-sm" @click="loadTab(activeTab)">
              <AppIcon name="restore" :size="15" />
              重试
            </button>
          </div>

          <!-- 空态 -->
          <div v-else-if="!currentState.items.length" class="panel-state">
            <span class="state-emoji" aria-hidden="true">{{ currentTab.emoji }}</span>
            <h3>{{ currentTab.emptyTitle }}</h3>
            <p>{{ currentTab.emptyDesc }}</p>
            <RouterLink :to="currentTab.actionTo" class="btn btn-primary btn-sm">
              <AppIcon :name="currentTab.actionIcon" :size="15" />
              {{ currentTab.actionLabel }}
            </RouterLink>
          </div>

          <template v-else>
            <!-- 我的帖子：复用首页文章卡片 -->
            <div v-if="activeTab === 'posts'" class="posts-grid">
              <PostCard v-for="post in currentState.items" :key="post.id" :post="post" />
            </div>

            <!-- 我的评论 -->
            <ul v-else-if="activeTab === 'comments'" class="comment-list">
              <li v-for="comment in currentState.items" :key="comment.id" class="comment-row">
                <RouterLink
                  :to="{ path: `/post/${comment.postId}`, hash: '#comments' }"
                  class="comment-card"
                  :aria-label="`查看评论所在帖子：${comment.postTitle || '未命名帖子'}`"
                >
                  <div class="comment-head">
                    <span class="comment-type">
                      <AppIcon :name="comment.parentId ? 'reply' : 'comment'" :size="13" />
                      {{ comment.parentId ? '回复' : '评论' }}
                    </span>
                    <span class="comment-on">评论于《{{ comment.postTitle || '未命名帖子' }}》</span>
                    <span class="comment-time">{{ formatDateTime(comment.createdAt) }}</span>
                  </div>
                  <p class="comment-text">{{ comment.content }}</p>
                  <span class="comment-more">
                    查看原帖
                    <AppIcon name="arrow-right" :size="14" />
                  </span>
                </RouterLink>
              </li>
            </ul>

            <!-- 我的点赞 / 我的收藏 -->
            <div v-else-if="activeTab === 'likes' || activeTab === 'favorites'" class="compact-list">
              <CompactPostCard v-for="post in currentState.items" :key="post.id" :post="post" />
            </div>

            <!-- 阅读历史 -->
            <div v-else-if="activeTab === 'history'" class="compact-list">
              <CompactPostCard
                v-for="item in currentState.items"
                :key="`${item.post.id}-${item.viewedAt}`"
                :post="item.post"
                :meta-text="`阅读于 ${formatDateTime(item.viewedAt)}`"
              />
            </div>

            <!-- 草稿箱 -->
            <ul v-else-if="activeTab === 'drafts'" class="draft-list">
              <li v-for="draft in currentState.items" :key="draft.id" class="draft-row">
                <div class="draft-main">
                  <div class="draft-head">
                    <h3 class="draft-title">{{ draft.title || '未命名草稿' }}</h3>
                    <span v-if="draft.category" class="draft-chip draft-cat">{{ draft.category }}</span>
                    <span v-if="draft.contentFormat === 'MARKDOWN'" class="draft-chip draft-format">Markdown</span>
                  </div>
                  <p class="draft-summary" :class="{ 'draft-summary-empty': !draft.summary }">
                    {{ draft.summary || '正文还没有摘要，继续编辑把它写完吧。' }}
                  </p>
                  <p class="draft-meta">
                    <AppIcon name="clock" :size="14" />
                    最近保存于 {{ formatDateTime(draft.updatedAt) || '未知时间' }}
                  </p>
                </div>
                <div class="draft-actions">
                  <RouterLink :to="{ path: '/editor', query: { draft: draft.id } }" class="btn btn-primary btn-sm">
                    <AppIcon name="edit" :size="15" />
                    继续编辑
                  </RouterLink>
                  <button
                    type="button"
                    class="btn btn-ghost btn-sm draft-del"
                    :disabled="deleting && draftToDelete && String(draftToDelete.id) === String(draft.id)"
                    :aria-label="`删除草稿：${draft.title || '未命名草稿'}`"
                    @click="askDeleteDraft(draft)"
                  >
                    <AppIcon name="trash" :size="15" />
                    删除
                  </button>
                </div>
              </li>
            </ul>

            <!-- 加载更多（草稿箱不分页） -->
            <div v-if="activeTab !== 'drafts'" class="load-more">
              <button
                v-if="canLoadMore(activeTab)"
                type="button"
                class="load-more-btn"
                :disabled="currentState.loadingMore"
                :aria-busy="currentState.loadingMore"
                @click="loadTab(activeTab, true)"
              >
                <span v-if="currentState.loadingMore" class="spinner" aria-hidden="true"></span>
                {{ currentState.loadingMore ? '加载中…' : '加载更多' }}
              </button>
              <p v-else class="load-end">已经到底啦 · 共 {{ currentState.items.length }} 条</p>
            </div>
          </template>
        </section>
      </template>
    </div>

    <!-- 编辑资料弹窗（Teleport 到 body，避免父级 overflow 裁剪） -->
    <Teleport to="body">
      <Transition name="edit-modal">
        <div v-if="editOpen" class="edit-backdrop" @mousedown.self="closeEdit">
          <div
            ref="modalRef"
            class="edit-card"
            role="dialog"
            aria-modal="true"
            aria-labelledby="edit-profile-title"
          >
            <header class="edit-head">
              <div class="edit-head-text">
                <h2 id="edit-profile-title">编辑个人资料</h2>
                <p>修改后你的昵称、头像和简介会立即展示在社区中。</p>
              </div>
              <button
                type="button"
                class="edit-close"
                aria-label="关闭编辑资料弹窗"
                :disabled="saving"
                @click="closeEdit"
              >
                <AppIcon name="close" :size="18" />
              </button>
            </header>

            <form class="edit-form" novalidate @submit.prevent="saveProfile">
              <!-- 头像预览与上传 -->
              <div class="avatar-editor">
                <div class="avatar-preview">
                  <UserAvatar :user="avatarPreviewUser" :size="76" />
                </div>
                <div class="avatar-editor-actions">
                  <div class="avatar-buttons">
                    <button
                      type="button"
                      class="btn btn-outline btn-sm avatar-upload-btn"
                      :disabled="uploading || saving"
                      @click="triggerAvatarUpload"
                    >
                      <AppIcon name="upload" :size="15" />
                      {{ uploading ? `上传中 ${uploadProgress > 0 ? uploadProgress + '%' : '…'}` : '上传头像图片' }}
                    </button>
                    <button
                      v-if="form.avatar"
                      type="button"
                      class="avatar-clear"
                      :disabled="uploading || saving"
                      @click="clearAvatar"
                    >
                      移除头像
                    </button>
                  </div>
                  <input
                    ref="avatarFileInput"
                    class="file-input"
                    type="file"
                    accept="image/jpeg,image/png,image/gif,image/webp"
                    tabindex="-1"
                    aria-hidden="true"
                    @change="onAvatarFileChange"
                  />
                  <p class="field-hint">支持 JPG / PNG / GIF / WebP，最大 5MB；上传后请点击“保存修改”才会生效。</p>
                </div>
              </div>

              <!-- 昵称 -->
              <div class="field">
                <div class="field-label-row">
                  <label for="profile-nickname">
                    昵称
                    <span class="required" aria-hidden="true">*</span>
                  </label>
                  <span class="field-counter" :class="{ over: form.nickname.trim().length > NICKNAME_MAX }">
                    {{ form.nickname.trim().length }}/{{ NICKNAME_MAX }}
                  </span>
                </div>
                <input
                  id="profile-nickname"
                  ref="nicknameInput"
                  v-model="form.nickname"
                  type="text"
                  class="field-input"
                  :class="{ invalid: Boolean(errors.nickname) }"
                  placeholder="给自己起个好记的昵称"
                  autocomplete="nickname"
                  :disabled="saving"
                  :aria-invalid="Boolean(errors.nickname)"
                  aria-describedby="profile-nickname-error"
                  @input="errors.nickname = ''"
                />
                <p v-if="errors.nickname" id="profile-nickname-error" class="field-error" role="alert">
                  {{ errors.nickname }}
                </p>
              </div>

              <!-- 简介 -->
              <div class="field">
                <div class="field-label-row">
                  <label for="profile-bio">个人简介</label>
                  <span class="field-counter" :class="{ over: form.bio.trim().length > BIO_MAX }">
                    {{ form.bio.trim().length }}/{{ BIO_MAX }}
                  </span>
                </div>
                <textarea
                  id="profile-bio"
                  v-model="form.bio"
                  class="field-input field-textarea"
                  :class="{ invalid: Boolean(errors.bio) }"
                  rows="4"
                  placeholder="介绍一下你自己，比如你关注的技术方向、正在学习的内容…"
                  :disabled="saving"
                  :aria-invalid="Boolean(errors.bio)"
                  aria-describedby="profile-bio-error"
                  @input="errors.bio = ''"
                ></textarea>
                <p v-if="errors.bio" id="profile-bio-error" class="field-error" role="alert">
                  {{ errors.bio }}
                </p>
              </div>

              <!-- 头像 URL -->
              <div class="field">
                <div class="field-label-row">
                  <label for="profile-avatar">头像地址</label>
                  <span class="field-counter" :class="{ over: form.avatar.trim().length > AVATAR_MAX }">
                    {{ form.avatar.trim().length }}/{{ AVATAR_MAX }}
                  </span>
                </div>
                <input
                  id="profile-avatar"
                  v-model="form.avatar"
                  type="url"
                  class="field-input"
                  :class="{ invalid: Boolean(errors.avatar) }"
                  placeholder="可留空；支持 https:// 图片链接或上传后的 /uploads/ 地址"
                  inputmode="url"
                  autocomplete="off"
                  spellcheck="false"
                  :disabled="saving"
                  :aria-invalid="Boolean(errors.avatar)"
                  aria-describedby="profile-avatar-hint profile-avatar-error"
                  @input="errors.avatar = ''"
                />
                <p id="profile-avatar-hint" class="field-hint">
                  留空将使用昵称首字母生成默认头像；外部链接仅支持 http(s) 协议。
                </p>
                <p v-if="errors.avatar" id="profile-avatar-error" class="field-error" role="alert">
                  {{ errors.avatar }}
                </p>
              </div>

              <div class="edit-actions">
                <button type="button" class="btn btn-ghost" :disabled="saving" @click="closeEdit">取消</button>
                <button type="submit" class="btn btn-primary" :disabled="saving || uploading">
                  <span v-if="saving" class="spinner" aria-hidden="true"></span>
                  {{ saving ? '保存中…' : '保存修改' }}
                </button>
              </div>
            </form>
          </div>
        </div>
      </Transition>
    </Teleport>

    <!-- 删除草稿确认 -->
    <ConfirmModal
      :open="deleteOpen"
      title="删除草稿"
      :message="deleteMessage"
      confirm-text="确认删除"
      :loading="deleting"
      @confirm="confirmDeleteDraft"
      @cancel="cancelDeleteDraft"
    />
  </main>
</template>

<style scoped>
.center-page {
  min-height: calc(100vh - 200px);
  padding: 28px 0 64px;
}

.center-container {
  width: 100%;
  max-width: 1040px;
  margin: 0 auto;
  padding: 0 24px;
}

/* ===================== 资料卡 ===================== */
.profile-card {
  overflow: hidden;
  border: 1px solid rgba(226, 232, 240, 0.9);
  border-radius: 26px;
  background: var(--color-surface, #fff);
  box-shadow: var(--shadow-sm);
}

.profile-banner {
  position: relative;
  height: 108px;
  overflow: hidden;
  background: linear-gradient(120deg, #4338ca 0%, #6d28d9 45%, #a855f7 78%, #d8b4fe 100%);
}

.banner-orb {
  position: absolute;
  border-radius: 50%;
  pointer-events: none;
}

.orb-a {
  top: -90px;
  right: -40px;
  width: 260px;
  height: 260px;
  background: radial-gradient(circle at 35% 35%, rgba(255, 255, 255, 0.32), rgba(255, 255, 255, 0));
}

.orb-b {
  bottom: -110px;
  left: 18%;
  width: 240px;
  height: 240px;
  background: radial-gradient(circle, rgba(244, 114, 182, 0.3), rgba(244, 114, 182, 0));
}

.banner-grid {
  position: absolute;
  inset: 0;
  opacity: 0.16;
  background-image: radial-gradient(rgba(255, 255, 255, 0.9) 1px, transparent 1px);
  background-size: 18px 18px;
  mask-image: linear-gradient(90deg, transparent 0%, #000 40%, #000 100%);
  -webkit-mask-image: linear-gradient(90deg, transparent 0%, #000 40%, #000 100%);
}

.profile-main {
  display: flex;
  align-items: flex-start;
  flex-wrap: wrap;
  gap: 8px 20px;
  padding: 0 28px 24px;
}

.profile-avatar {
  flex-shrink: 0;
  margin-top: -42px;
  padding: 4px;
  border-radius: 50%;
  background: #fff;
  box-shadow: 0 12px 26px -12px rgba(15, 23, 42, 0.4);
}

.profile-text {
  flex: 1 1 260px;
  min-width: 0;
  padding-top: 14px;
}

.profile-name-line {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 10px;
}

.profile-name {
  margin: 0;
  color: var(--color-text, #0f172a);
  font-size: 1.5rem;
  font-weight: 800;
  line-height: 1.3;
  letter-spacing: -0.01em;
  overflow-wrap: anywhere;
}

.profile-badge {
  flex-shrink: 0;
  padding: 2px 9px;
  border-radius: 999px;
  background: #eef2ff;
  color: #4f46e5;
  font-size: 0.72rem;
  font-weight: 700;
  letter-spacing: 0.02em;
}

.profile-handle {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px 8px;
  margin: 5px 0 0;
  color: var(--color-text-secondary, #64748b);
  font-size: 0.85rem;
  overflow-wrap: anywhere;
}

.handle-sep {
  color: #cbd5e1;
}

.profile-bio {
  margin: 12px 0 0;
  max-width: 560px;
  color: #334155;
  font-size: 0.92rem;
  line-height: 1.75;
  white-space: pre-line;
  overflow-wrap: anywhere;
}

.profile-bio-empty {
  color: var(--color-text-muted, #94a3b8);
}

.profile-buttons {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 16px;
}

.profile-buttons .btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 5px;
  min-height: 34px;
  padding: 6px 13px;
  font-size: 0.82rem;
  text-decoration: none;
  white-space: nowrap;
}

.inline-bell {
  flex-shrink: 0;
}

/* 右侧数据 */
.profile-stats {
  display: flex;
  align-items: stretch;
  gap: 8px;
  flex: 0 1 auto;
  padding-top: 18px;
}

.pstat {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  min-width: 68px;
  padding: 8px 10px;
  border-radius: 15px;
  background: #f8fafc;
  border: 1px solid #eef2f7;
  text-align: center;
}

.pstat-icon {
  display: inline-grid;
  place-items: center;
  width: 28px;
  height: 28px;
  border-radius: 9px;
  margin-bottom: 4px;
}

.pstat-posts {
  background: #eef2ff;
  color: #4f46e5;
}

.pstat-likes {
  background: #fff1f2;
  color: #e11d48;
}

.pstat-followers {
  background: #ecfeff;
  color: #0891b2;
}

.pstat-following {
  background: #f5f3ff;
  color: #7c3aed;
}

.pstat-value {
  color: var(--color-text, #0f172a);
  font-size: 1.05rem;
  font-weight: 800;
  line-height: 1.25;
}

.pstat-label {
  margin-top: 1px;
  color: var(--color-text-secondary, #64748b);
  font-size: 0.74rem;
  white-space: nowrap;
}

/* 骨架 */
.profile-card-skeleton .profile-main {
  padding-top: 0;
}

.sk-avatar {
  flex-shrink: 0;
  width: 96px;
  height: 96px;
  margin-top: -42px;
  border-radius: 50%;
  border: 4px solid #fff;
  background: #e2e8f0;
}

.sk-lines {
  flex: 1 1 240px;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding-top: 22px;
}

.sk-line {
  height: 12px;
  border-radius: 6px;
}

.sk-line.w-30 {
  width: 30%;
  height: 20px;
}

.sk-line.w-20 {
  width: 20%;
}

.sk-line.w-55 {
  width: 55%;
}

/* ===================== 标签栏 ===================== */
.tabs-bar {
  display: flex;
  gap: 4px;
  margin-top: 20px;
  padding: 6px;
  border: 1px solid rgba(226, 232, 240, 0.9);
  border-radius: 18px;
  background: var(--color-surface, #fff);
  box-shadow: var(--shadow-sm);
  overflow-x: auto;
  overscroll-behavior-x: contain;
  -webkit-overflow-scrolling: touch;
  scrollbar-width: thin;
}

.tab-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  flex: 1 0 auto;
  min-height: 42px;
  padding: 9px 12px;
  border: none;
  border-radius: 13px;
  background: transparent;
  color: #64748b;
  font: inherit;
  font-size: 0.88rem;
  font-weight: 600;
  white-space: nowrap;
  cursor: pointer;
  transition: background-color var(--transition), color var(--transition), box-shadow var(--transition);
}

.tab-btn:hover {
  background: #f5f3ff;
  color: #4f46e5;
}

.tab-btn.active {
  background: linear-gradient(135deg, #4f46e5 0%, #7c3aed 100%);
  color: #fff;
  box-shadow: 0 8px 18px -8px rgba(79, 70, 229, 0.6);
}

.tab-btn:focus-visible {
  outline: 2px solid #6366f1;
  outline-offset: 1px;
}

/* ===================== 面板 ===================== */
.tab-panel {
  margin-top: 16px;
  padding: 20px 24px 26px;
  border: 1px solid rgba(226, 232, 240, 0.9);
  border-radius: 22px;
  background: var(--color-surface, #fff);
  box-shadow: var(--shadow-sm);
}

.panel-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 18px;
}

.panel-title-wrap {
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 4px 10px;
  min-width: 0;
}

.panel-title {
  margin: 0;
  color: var(--color-text, #0f172a);
  font-size: 1.12rem;
  font-weight: 800;
  letter-spacing: -0.01em;
}

.panel-total {
  color: var(--color-text-secondary, #64748b);
  font-size: 0.8rem;
}

.panel-tools {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.panel-new {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  text-decoration: none;
}

.panel-refresh {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 32px;
  padding: 5px 11px;
  border: 1px solid var(--color-border, #e2e8f0);
  border-radius: 10px;
  background: #fff;
  color: #64748b;
  font: inherit;
  font-size: 0.8rem;
  font-weight: 600;
  cursor: pointer;
  transition: color var(--transition), border-color var(--transition), background-color var(--transition);
}

.panel-refresh:hover:not(:disabled) {
  border-color: #c7d2fe;
  background: #f5f3ff;
  color: #4f46e5;
}

.panel-refresh:disabled {
  opacity: 0.6;
  cursor: default;
}

.spinning {
  animation: uc-spin 0.9s linear infinite;
}

@keyframes uc-spin {
  to {
    transform: rotate(360deg);
  }
}

/* 面板骨架 */
.panel-skeleton {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.sk-row {
  height: 78px;
  border-radius: 16px;
}

/* 空态 / 错误态 */
.panel-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 44px 18px 42px;
  border: 1px dashed #d7dcf8;
  border-radius: 18px;
  background: linear-gradient(180deg, #fafaff 0%, #ffffff 100%);
  text-align: center;
}

.state-emoji {
  font-size: 2.5rem;
  line-height: 1;
}

.panel-state h3 {
  margin: 14px 0 0;
  color: var(--color-text, #0f172a);
  font-size: 1rem;
  font-weight: 700;
}

.panel-state p {
  max-width: 380px;
  margin: 6px 0 18px;
  color: var(--color-text-secondary, #64748b);
  font-size: 0.88rem;
  line-height: 1.7;
  overflow-wrap: anywhere;
}

.panel-state .btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  text-decoration: none;
}

/* ===================== 列表：我的帖子 ===================== */
.posts-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(260px, 1fr));
  gap: 18px;
}

.posts-grid > * {
  min-width: 0;
}

/* ===================== 列表：我的评论 ===================== */
.comment-list,
.draft-list {
  list-style: none;
  margin: 0;
  padding: 0;
}

.comment-list {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.comment-row {
  min-width: 0;
}

.comment-card {
  display: block;
  padding: 15px 18px;
  border: 1px solid var(--color-border, #e2e8f0);
  border-radius: 16px;
  background: linear-gradient(180deg, #ffffff 0%, #fbfbff 100%);
  color: inherit;
  text-decoration: none;
  transition: border-color var(--transition), box-shadow var(--transition), transform var(--transition);
}

.comment-card:hover {
  transform: translateY(-2px);
  border-color: #c7d2fe;
  box-shadow: 0 12px 24px -16px rgba(79, 70, 229, 0.45);
}

.comment-head {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px 10px;
  min-width: 0;
}

.comment-type {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  flex-shrink: 0;
  padding: 2px 8px;
  border-radius: 999px;
  background: #eef2ff;
  color: #4f46e5;
  font-size: 0.72rem;
  font-weight: 700;
}

.comment-on {
  flex: 1 1 160px;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: #475569;
  font-size: 0.82rem;
  font-weight: 600;
}

.comment-time {
  flex-shrink: 0;
  margin-left: auto;
  color: var(--color-text-muted, #94a3b8);
  font-size: 0.76rem;
  white-space: nowrap;
}

.comment-text {
  display: -webkit-box;
  -webkit-line-clamp: 4;
  line-clamp: 4;
  -webkit-box-orient: vertical;
  overflow: hidden;
  margin: 10px 0 0;
  color: #1e293b;
  font-size: 0.94rem;
  line-height: 1.75;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.comment-more {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  margin-top: 10px;
  color: var(--color-primary, #4f46e5);
  font-size: 0.8rem;
  font-weight: 600;
}

/* ===================== 列表：点赞 / 收藏 / 历史 ===================== */
.compact-list {
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-width: 0;
}

.compact-list > * {
  min-width: 0;
}

/* ===================== 列表：草稿箱 ===================== */
.draft-list {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.draft-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px 18px;
  padding: 16px 18px;
  border: 1px solid var(--color-border, #e2e8f0);
  border-radius: 16px;
  background: #fff;
  transition: border-color var(--transition), box-shadow var(--transition);
}

.draft-row:hover {
  border-color: #c7d2fe;
  box-shadow: var(--shadow-sm);
}

.draft-main {
  flex: 1 1 280px;
  min-width: 0;
}

.draft-head {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px 8px;
  min-width: 0;
}

.draft-title {
  margin: 0;
  max-width: 100%;
  color: var(--color-text, #0f172a);
  font-size: 1rem;
  font-weight: 700;
  line-height: 1.5;
  overflow-wrap: anywhere;
}

.draft-chip {
  flex-shrink: 0;
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 0.7rem;
  font-weight: 700;
  line-height: 1.5;
}

.draft-cat {
  background: #eef2ff;
  color: #4f46e5;
}

.draft-format {
  background: #f1f5f9;
  color: #475569;
}

.draft-summary {
  display: -webkit-box;
  -webkit-line-clamp: 2;
  line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  margin: 7px 0 0;
  color: #64748b;
  font-size: 0.86rem;
  line-height: 1.7;
  overflow-wrap: anywhere;
}

.draft-summary-empty {
  color: #94a3b8;
}

.draft-meta {
  display: flex;
  align-items: center;
  gap: 5px;
  margin: 9px 0 0;
  color: var(--color-text-muted, #94a3b8);
  font-size: 0.77rem;
}

.draft-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  flex-shrink: 0;
}

.draft-actions .btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 5px;
  min-height: 34px;
  padding: 6px 13px;
  font-size: 0.82rem;
  text-decoration: none;
  white-space: nowrap;
}

.draft-del:not(:disabled):hover {
  background: #fef2f2;
  color: #dc2626;
}

/* ===================== 加载更多 ===================== */
.load-more {
  display: flex;
  justify-content: center;
  padding: 24px 0 2px;
}

.load-more-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  min-width: 150px;
  min-height: 40px;
  padding: 8px 26px;
  border: 1.5px solid #c7d2fe;
  border-radius: 999px;
  background: #fff;
  color: var(--color-primary, #4f46e5);
  font: inherit;
  font-size: 0.88rem;
  font-weight: 700;
  cursor: pointer;
  transition: background-color var(--transition), border-color var(--transition),
    box-shadow var(--transition), transform var(--transition);
}

.load-more-btn:hover:not(:disabled) {
  transform: translateY(-1px);
  border-color: #a5b4fc;
  background: #eef2ff;
  box-shadow: 0 10px 20px -12px rgba(79, 70, 229, 0.55);
}

.load-more-btn:disabled {
  opacity: 0.7;
  cursor: default;
}

.spinner {
  width: 14px;
  height: 14px;
  border: 2px solid rgba(79, 70, 229, 0.25);
  border-top-color: var(--color-primary, #4f46e5);
  border-radius: 50%;
  animation: uc-spin 0.7s linear infinite;
}

.load-end {
  margin: 0;
  color: var(--color-text-muted, #94a3b8);
  font-size: 0.82rem;
}

/* ===================== 资料错误卡片 ===================== */
.state-card {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
  padding: 56px 24px;
  border: 1px solid rgba(226, 232, 240, 0.9);
  border-radius: 24px;
  background: #fff;
  box-shadow: var(--shadow-sm);
  text-align: center;
}

.state-card h1 {
  margin: 16px 0 0;
  color: var(--color-text, #0f172a);
  font-size: 1.25rem;
  font-weight: 800;
}

.state-card p {
  max-width: 400px;
  margin: 8px 0 0;
  color: var(--color-text-secondary, #64748b);
  font-size: 0.9rem;
  line-height: 1.7;
  overflow-wrap: anywhere;
}

.state-actions {
  display: flex;
  justify-content: center;
  flex-wrap: wrap;
  gap: 10px;
  margin-top: 20px;
}

.state-actions .btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  text-decoration: none;
}

/* ===================== 编辑资料弹窗 ===================== */
.edit-backdrop {
  position: fixed;
  inset: 0;
  z-index: 320;
  display: flex;
  align-items: flex-start;
  justify-content: center;
  padding: 28px 16px;
  overflow-y: auto;
  overscroll-behavior: contain;
  background: rgba(15, 23, 42, 0.52);
  backdrop-filter: blur(4px);
  -webkit-backdrop-filter: blur(4px);
}

.edit-card {
  width: 100%;
  max-width: 540px;
  margin: auto 0;
  padding: 24px 26px 22px;
  border-radius: 24px;
  background: #fff;
  box-shadow: 0 30px 70px -22px rgba(15, 23, 42, 0.5);
}

.edit-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.edit-head-text {
  min-width: 0;
}

.edit-head h2 {
  margin: 0;
  color: var(--color-text, #0f172a);
  font-size: 1.2rem;
  font-weight: 800;
  letter-spacing: -0.01em;
}

.edit-head p {
  margin: 6px 0 0;
  color: var(--color-text-secondary, #64748b);
  font-size: 0.83rem;
  line-height: 1.65;
}

.edit-close {
  display: inline-grid;
  place-items: center;
  flex-shrink: 0;
  width: 34px;
  height: 34px;
  border: none;
  border-radius: 10px;
  background: transparent;
  color: #64748b;
  cursor: pointer;
  transition: background-color var(--transition), color var(--transition);
}

.edit-close:hover:not(:disabled) {
  background: #f1f5f9;
  color: #0f172a;
}

.edit-close:disabled {
  opacity: 0.5;
  cursor: default;
}

.edit-form {
  margin-top: 16px;
}

.avatar-editor {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 14px;
  padding: 14px;
  border: 1px solid #eef2f7;
  border-radius: 16px;
  background: #f8fafc;
}

.avatar-preview {
  flex-shrink: 0;
  padding: 3px;
  border-radius: 50%;
  background: #fff;
  box-shadow: 0 8px 18px -10px rgba(15, 23, 42, 0.35);
}

.avatar-editor-actions {
  flex: 1 1 200px;
  min-width: 0;
}

.avatar-buttons {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px 10px;
}

.avatar-upload-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}

.avatar-clear {
  padding: 4px 2px;
  border: none;
  background: transparent;
  color: #94a3b8;
  font: inherit;
  font-size: 0.78rem;
  text-decoration: underline;
  text-underline-offset: 2px;
  cursor: pointer;
}

.avatar-clear:hover:not(:disabled) {
  color: #dc2626;
}

.avatar-clear:disabled {
  opacity: 0.5;
  cursor: default;
}

.file-input {
  display: none;
}

.field {
  margin-top: 15px;
}

.field-label-row {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 6px;
}

.field-label-row label {
  color: #334155;
  font-size: 0.85rem;
  font-weight: 700;
}

.required {
  color: #ef4444;
}

.field-counter {
  flex-shrink: 0;
  color: #94a3b8;
  font-size: 0.75rem;
  font-variant-numeric: tabular-nums;
}

.field-counter.over {
  color: #dc2626;
  font-weight: 700;
}

.field-input {
  display: block;
  width: 100%;
  padding: 10px 12px;
  border: 1.5px solid #e2e8f0;
  border-radius: 12px;
  background: #fff;
  color: var(--color-text, #0f172a);
  font: inherit;
  font-size: 0.9rem;
  line-height: 1.55;
  transition: border-color var(--transition), box-shadow var(--transition);
}

.field-input::placeholder {
  color: #a3aec0;
}

.field-input:hover:not(:disabled) {
  border-color: #cbd5e1;
}

.field-input:focus {
  outline: none;
  border-color: #6366f1;
  box-shadow: 0 0 0 3px rgba(99, 102, 241, 0.16);
}

.field-input.invalid {
  border-color: #ef4444;
}

.field-input.invalid:focus {
  box-shadow: 0 0 0 3px rgba(239, 68, 68, 0.15);
}

.field-input:disabled {
  background: #f8fafc;
  opacity: 0.75;
}

.field-textarea {
  min-height: 96px;
  resize: vertical;
}

.field-hint {
  margin: 6px 0 0;
  color: #94a3b8;
  font-size: 0.76rem;
  line-height: 1.65;
}

.field-error {
  margin: 6px 0 0;
  color: #dc2626;
  font-size: 0.8rem;
  line-height: 1.55;
  overflow-wrap: anywhere;
}

.edit-actions {
  display: flex;
  justify-content: flex-end;
  flex-wrap: wrap;
  gap: 10px;
  margin-top: 20px;
  padding-top: 16px;
  border-top: 1px dashed var(--color-border, #e2e8f0);
}

.edit-actions .btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  min-width: 96px;
}

.edit-modal-enter-active,
.edit-modal-leave-active {
  transition: opacity 0.2s ease;
}

.edit-modal-enter-active .edit-card,
.edit-modal-leave-active .edit-card {
  transition: transform 0.2s ease;
}

.edit-modal-enter-from,
.edit-modal-leave-to {
  opacity: 0;
}

.edit-modal-enter-from .edit-card,
.edit-modal-leave-to .edit-card {
  transform: translateY(14px) scale(0.97);
}

/* ===================== 响应式 ===================== */
@media (max-width: 860px) {
  .profile-stats {
    width: 100%;
    flex: 1 1 100%;
    display: grid;
    grid-template-columns: repeat(4, minmax(0, 1fr));
    gap: 8px;
    padding-top: 12px;
    margin-top: 4px;
    border-top: 1px dashed var(--color-border, #e2e8f0);
  }

  .pstat {
    flex-direction: row;
    gap: 6px;
    min-width: 0;
    padding: 8px 6px;
  }

  .pstat-icon {
    margin-bottom: 0;
    width: 24px;
    height: 24px;
    border-radius: 8px;
  }
}

@media (max-width: 640px) {
  .center-page {
    padding: 16px 0 44px;
  }

  .center-container {
    padding: 0 14px;
  }

  .profile-card {
    border-radius: 22px;
  }

  .profile-banner {
    height: 86px;
  }

  .profile-main {
    gap: 6px 12px;
    padding: 0 16px 16px;
  }

  .profile-avatar {
    margin-top: -34px;
    padding: 3px;
  }

  .profile-avatar :deep(.user-avatar) {
    width: 76px !important;
    height: 76px !important;
    font-size: 31px !important;
  }

  .profile-text {
    flex: 1 1 100%;
    padding-top: 2px;
  }

  .profile-name {
    font-size: 1.3rem;
  }

  .profile-bio {
    margin-top: 10px;
    font-size: 0.88rem;
  }

  .profile-buttons {
    margin-top: 13px;
  }

  .profile-buttons .btn {
    flex: 1 1 auto;
    padding: 6px 10px;
  }

  .profile-stats {
    grid-template-columns: repeat(4, minmax(0, 1fr));
    gap: 6px;
  }

  .pstat {
    flex-direction: column;
    gap: 0;
    padding: 8px 4px;
    border-radius: 12px;
  }

  .pstat-icon {
    margin-bottom: 3px;
  }

  .pstat-value {
    font-size: 0.98rem;
  }

  .pstat-label {
    font-size: 0.7rem;
  }

  .sk-avatar {
    width: 76px;
    height: 76px;
    margin-top: -34px;
  }

  .sk-lines {
    flex-basis: 100%;
    padding-top: 4px;
  }

  .tabs-bar {
    margin-top: 14px;
    border-radius: 15px;
    padding: 5px;
  }

  .tab-btn {
    flex: 0 0 auto;
    min-height: 40px;
    padding: 8px 12px;
    font-size: 0.85rem;
  }

  .tab-panel {
    margin-top: 12px;
    padding: 16px 14px 20px;
    border-radius: 18px;
  }

  .panel-head {
    margin-bottom: 14px;
  }

  .panel-state {
    padding: 34px 14px 32px;
  }

  .posts-grid {
    grid-template-columns: minmax(0, 1fr);
    gap: 14px;
  }

  .comment-card {
    padding: 13px 14px;
  }

  .comment-time {
    flex: 1 1 100%;
    margin-left: 0;
  }

  .draft-row {
    padding: 14px;
    gap: 12px;
  }

  .draft-actions {
    width: 100%;
  }

  .draft-actions .btn {
    flex: 1 1 auto;
  }

  .state-card {
    padding: 42px 18px;
    border-radius: 20px;
  }

  .edit-backdrop {
    padding: 14px 10px;
  }

  .edit-card {
    padding: 18px 16px 16px;
    border-radius: 20px;
  }

  .avatar-editor {
    padding: 12px;
    gap: 10px;
  }

  .edit-actions .btn {
    flex: 1 1 auto;
  }
}

@media (prefers-reduced-motion: reduce) {
  .spinning,
  .spinner {
    animation: none;
  }

  .edit-modal-enter-active,
  .edit-modal-leave-active,
  .edit-modal-enter-active .edit-card,
  .edit-modal-leave-active .edit-card {
    transition: none;
  }
}
</style>
