<script setup>
/**
 * 公开用户主页 /user/:id
 *
 * 该组件会被“从作者 A 跳到作者 B”复用，因此所有异步请求都带递增序号：
 * 路由参数变化后，旧请求的迟到响应一律丢弃，避免把 A 的资料或帖子渲染到 B 的页面。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AppIcon from '../components/AppIcon.vue'
import UserAvatar from '../components/UserAvatar.vue'
import PostCard from '../components/PostCard.vue'
import SkeletonCard from '../components/SkeletonCard.vue'
import { userApi } from '../api'
import { auth, isLoggedIn } from '../store/auth'
import { showToast } from '../store/toast'
import { formatCount, formatDate } from '../utils/format'

const route = useRoute()
const router = useRouter()

const PAGE_SIZE = 6

const profile = ref(null)
const loading = ref(true)
const error = ref('')
const notFound = ref(false)

const posts = ref([])
const postsLoading = ref(false)
const postsError = ref('')
const postsLoadingMore = ref(false)
const postsPage = ref(0)
const postsPages = ref(0)
const postsTotal = ref(0)

const followLoading = ref(false)

// 序号用于丢弃路由切换后迟到的旧响应；不要在 watcher 之外手动改写。
let profileSeq = 0
let postsSeq = 0

const userId = computed(() => {
  const raw = route.params.id
  return raw === undefined || raw === null ? '' : String(raw)
})

const user = computed(() => (profile.value && profile.value.user) || {})
const displayName = computed(() => user.value.nickname || user.value.username || '知享用户')
const isSelf = computed(() => {
  if (profile.value && typeof profile.value.self === 'boolean') return profile.value.self
  return Boolean(auth.user && user.value.id != null && String(auth.user.id) === String(user.value.id))
})

// 后端 UserVO 目前不含加入时间；若未来补充 joinedAt/createdAt，这里自动展示。
const joinedAt = computed(() => {
  const p = profile.value || {}
  const raw = user.value.joinedAt || user.value.createdAt || p.joinedAt || p.createdAt || ''
  return raw ? formatDate(raw) : ''
})

const stats = computed(() => {
  const p = profile.value || {}
  return [
    { key: 'posts', label: '发布', icon: 'edit', value: p.postCount },
    { key: 'likes', label: '被赞', icon: 'heart', value: p.receivedLikeCount },
    { key: 'followers', label: '粉丝', icon: 'user', value: p.followerCount },
    { key: 'following', label: '关注', icon: 'trending-up', value: p.followingCount },
  ]
})

const followBusy = computed(() => followLoading.value)
const hasMore = computed(() => {
  if (postsPages.value > 0) return postsPage.value < postsPages.value
  if (postsTotal.value > 0) return posts.value.length < postsTotal.value
  return false
})

function resetPageState() {
  profileSeq += 1
  postsSeq += 1
  profile.value = null
  loading.value = true
  error.value = ''
  notFound.value = false
  followLoading.value = false
  posts.value = []
  postsPage.value = 0
  postsPages.value = 0
  postsTotal.value = 0
  postsError.value = ''
  postsLoading.value = false
  postsLoadingMore.value = false
}

async function loadProfile() {
  const seq = profileSeq
  const id = userId.value
  loading.value = true
  error.value = ''
  notFound.value = false
  if (!id) {
    notFound.value = true
    loading.value = false
    return
  }
  try {
    const data = await userApi.profile(id, { silent: true })
    if (seq !== profileSeq) return
    if (!data || !data.user) {
      notFound.value = true
      return
    }
    profile.value = data
  } catch (e) {
    if (seq !== profileSeq) return
    if (e && e.status === 404) notFound.value = true
    else error.value = (e && e.message) || '用户资料加载失败，请稍后重试'
  } finally {
    if (seq === profileSeq) loading.value = false
  }
}

async function loadPosts(page = 1) {
  const seq = ++postsSeq
  const id = userId.value
  if (page === 1) {
    postsLoading.value = true
    postsError.value = ''
  } else {
    postsLoadingMore.value = true
  }
  try {
    const data = await userApi.posts(id, { page, size: PAGE_SIZE }, { silent: true })
    if (seq !== postsSeq) return
    const records = Array.isArray(data && data.records) ? data.records : []
    if (page === 1) {
      posts.value = records
    } else {
      // 偏移分页期间若有帖子新增/隐藏，可能返回重复项，按 id 去重再追加。
      const seen = new Set(posts.value.map((item) => String(item.id)))
      posts.value = posts.value.concat(records.filter((item) => !seen.has(String(item.id))))
    }
    postsPage.value = Number(data && data.page) || page
    postsPages.value = Number(data && data.pages) || 0
    postsTotal.value = Number(data && data.total) || 0
  } catch (e) {
    if (seq !== postsSeq) return
    if (page === 1) postsError.value = (e && e.message) || '帖子加载失败，请稍后重试'
    else showToast((e && e.message) || '加载更多失败，请稍后重试', 'error')
  } finally {
    if (seq === postsSeq) {
      postsLoading.value = false
      postsLoadingMore.value = false
    }
  }
}

function loadUser() {
  resetPageState()
  // 资料与帖子并行请求；任一方失败时由对应的错误/空状态兜底，不互相阻塞。
  loadProfile()
  loadPosts(1)
}

function retryAll() {
  loadUser()
}

function loadMore() {
  if (postsLoadingMore.value || postsLoading.value || !hasMore.value) return
  loadPosts(postsPage.value + 1)
}

async function toggleFollow() {
  if (!profile.value || followLoading.value || isSelf.value) return
  if (!isLoggedIn.value) {
    showToast('登录后才能关注用户', 'info')
    router.push({ path: '/login', query: { redirect: route.fullPath } })
    return
  }
  const seq = profileSeq
  const targetId = userId.value
  followLoading.value = true
  try {
    const data = await userApi.toggleFollow(targetId)
    if (seq !== profileSeq || !profile.value) return
    profile.value.following = Boolean(data && data.following)
    const nextCount = Number(data && data.followerCount)
    profile.value.followerCount = Number.isFinite(nextCount)
      ? nextCount
      : Math.max(0, (Number(profile.value.followerCount) || 0) + (profile.value.following ? 1 : 0))
    showToast(profile.value.following ? `已关注 ${displayName.value}` : '已取消关注', 'success')
  } catch (e) {
    showToast((e && e.message) || '操作失败，请稍后重试', 'error')
  } finally {
    if (seq === profileSeq) followLoading.value = false
  }
}

// 路由参数变化（复用同一实例）时重新加载；id 为空时忽略（例如离开本路由的过渡态）。
watch(
  userId,
  (id) => {
    if (!id) return
    loadUser()
  },
  { immediate: true }
)

// 登录态变化后重新拉取，确保 following / self 与当前访问者一致。
watch(
  () => auth.token,
  () => {
    if (userId.value) loadUser()
  }
)

onMounted(() => {
  // 无需额外注册事件：入口均在模板内。
})

onBeforeUnmount(() => {
  // 使所有在途响应失效，避免卸载后仍改写状态。
  profileSeq += 1
  postsSeq += 1
})
</script>

<template>
  <main class="profile-page">
    <div class="profile-container">
      <!-- 首屏骨架：结构与真实页面保持一致，避免加载完成时布局跳动 -->
      <template v-if="loading">
        <div class="hero-skeleton" aria-hidden="true">
          <div class="skeleton sk-avatar"></div>
          <div class="sk-lines">
            <div class="skeleton sk-line w-30"></div>
            <div class="skeleton sk-line w-20"></div>
            <div class="skeleton sk-line w-60"></div>
          </div>
        </div>
        <div class="stats-skeleton" aria-hidden="true">
          <div v-for="n in 4" :key="n" class="skeleton sk-stat"></div>
        </div>
        <p class="sr-only" role="status">正在加载用户资料…</p>
        <div class="posts-grid">
          <SkeletonCard v-for="n in 6" :key="n" />
        </div>
      </template>

      <!-- 404 用户不存在 -->
      <section v-else-if="notFound" class="state-card" role="alert">
        <span class="state-emoji" aria-hidden="true">👻</span>
        <h1>未找到这位用户</h1>
        <p>他可能已经注销，或者链接里的用户 ID 有误。</p>
        <div class="state-actions">
          <RouterLink to="/" class="btn btn-primary">
            <AppIcon name="home" :size="16" />
            回到首页
          </RouterLink>
          <button type="button" class="btn btn-ghost" @click="retryAll">重新加载</button>
        </div>
      </section>

      <!-- 非 404 错误 -->
      <section v-else-if="error" class="state-card" role="alert">
        <span class="state-icon"><AppIcon name="alert-circle" :size="34" /></span>
        <h1>用户资料加载失败</h1>
        <p>{{ error }}</p>
        <div class="state-actions">
          <button type="button" class="btn btn-primary" @click="retryAll">
            <AppIcon name="restore" :size="16" />
            重试
          </button>
          <RouterLink to="/" class="btn btn-ghost">回到首页</RouterLink>
        </div>
      </section>

      <template v-else-if="profile">
        <!-- 英雄区 -->
        <section class="profile-hero" aria-labelledby="profile-name">
          <div class="hero-decor" aria-hidden="true">
            <span class="blob blob-a"></span>
            <span class="blob blob-b"></span>
            <span class="blob blob-c"></span>
          </div>
          <div class="hero-inner">
            <div class="hero-avatar">
              <UserAvatar :user="user" :size="112" />
            </div>
            <div class="hero-main">
              <div class="hero-top">
                <div class="hero-names">
                  <h1 id="profile-name" class="hero-name">{{ displayName }}</h1>
                  <p class="hero-username">
                    <span aria-hidden="true">@</span>{{ user.username || 'user' }}
                  </p>
                </div>

                <div class="hero-actions">
                  <template v-if="isSelf">
                    <RouterLink to="/me?tab=posts" class="hero-btn hero-btn-light">
                      <AppIcon name="edit" :size="16" />
                      编辑资料
                    </RouterLink>
                    <RouterLink to="/me" class="hero-btn hero-btn-ghost">
                      进入个人中心
                      <AppIcon name="arrow-right" :size="15" />
                    </RouterLink>
                  </template>
                  <button
                    v-else
                    type="button"
                    class="hero-btn"
                    :class="profile.following ? 'hero-btn-ghost' : 'hero-btn-light'"
                    :disabled="followBusy"
                    :aria-pressed="Boolean(profile.following)"
                    :aria-label="profile.following ? `取消关注 ${displayName}` : `关注 ${displayName}`"
                    @click="toggleFollow"
                  >
                    <AppIcon :name="profile.following ? 'check' : 'plus'" :size="16" />
                    {{ followBusy ? '处理中…' : profile.following ? '已关注' : '关注' }}
                  </button>
                </div>
              </div>

              <p class="hero-bio" :class="{ 'hero-bio-empty': !user.bio }">
                {{ user.bio || '这位用户还没有填写个人简介，去他的帖子里认识一下吧。' }}
              </p>

              <div class="hero-meta">
                <span v-if="joinedAt" class="hero-meta-item">
                  <AppIcon name="clock" :size="15" />
                  {{ joinedAt }} 加入
                </span>
                <span class="hero-meta-item">
                  <span class="meta-dot" aria-hidden="true"></span>
                  {{ isSelf ? '这是你的公开主页' : '知享社区创作者' }}
                </span>
              </div>
            </div>
          </div>
        </section>

        <!-- 统计 -->
        <section class="stats-row" aria-label="用户数据统计">
          <div v-for="item in stats" :key="item.key" class="stat-card">
            <span class="stat-icon" :class="`icon-${item.key}`" aria-hidden="true">
              <AppIcon :name="item.icon" :size="18" />
            </span>
            <span class="stat-text">
              <span class="stat-value" :title="`${item.label} ${item.value}`">{{ formatCount(item.value) }}</span>
              <span class="stat-label">{{ item.label }}</span>
            </span>
          </div>
        </section>

        <!-- 帖子列表 -->
        <section class="posts-section" aria-labelledby="profile-posts-title">
          <header class="section-head">
            <div class="section-head-text">
              <h2 id="profile-posts-title">{{ isSelf ? '我发布的帖子' : 'TA 发布的帖子' }}</h2>
              <p>公开分享的每一篇内容，都值得被看见。</p>
            </div>
            <span v-if="!postsLoading && !postsError" class="section-count">共 {{ postsTotal || posts.length }} 篇</span>
          </header>

          <div v-if="postsLoading" class="posts-grid" aria-busy="true">
            <SkeletonCard v-for="n in PAGE_SIZE" :key="n" />
            <p class="sr-only" role="status">正在加载帖子…</p>
          </div>

          <div v-else-if="postsError" class="posts-state" role="alert">
            <span class="posts-state-emoji" aria-hidden="true">😵</span>
            <p class="posts-state-title">帖子加载失败</p>
            <p class="posts-state-desc">{{ postsError }}</p>
            <button type="button" class="btn btn-primary btn-sm" @click="loadPosts(1)">
              <AppIcon name="restore" :size="15" />
              重新加载
            </button>
          </div>

          <div v-else-if="!posts.length" class="posts-state">
            <span class="posts-state-emoji" aria-hidden="true">📝</span>
            <p class="posts-state-title">{{ isSelf ? '你还没有发布过帖子' : 'TA 还没有发布过帖子' }}</p>
            <p class="posts-state-desc">
              {{ isSelf ? '把最近学到的东西写下来，和社区里的伙伴一起交流吧。' : '可以先关注 TA，等第一篇分享发布后第一时间看到。' }}
            </p>
            <RouterLink v-if="isSelf" to="/editor" class="btn btn-primary btn-sm">
              <AppIcon name="edit" :size="15" />
              去发布第一篇帖子
            </RouterLink>
          </div>

          <template v-else>
            <div class="posts-grid">
              <PostCard v-for="post in posts" :key="post.id" :post="post" />
            </div>

            <div class="load-more">
              <button
                v-if="hasMore"
                type="button"
                class="load-more-btn"
                :disabled="postsLoadingMore"
                :aria-busy="postsLoadingMore"
                @click="loadMore"
              >
                <span v-if="postsLoadingMore" class="spinner" aria-hidden="true"></span>
                {{ postsLoadingMore ? '加载中…' : '加载更多' }}
              </button>
              <p v-else class="load-end">
                <span class="load-end-line" aria-hidden="true"></span>
                已经到底啦，共 {{ posts.length }} 篇
                <span class="load-end-line" aria-hidden="true"></span>
              </p>
            </div>
          </template>
        </section>
      </template>
    </div>
  </main>
</template>

<style scoped>
.profile-page {
  min-height: calc(100vh - 200px);
  padding: 28px 0 64px;
}

.profile-container {
  width: 100%;
  max-width: 1180px;
  margin: 0 auto;
  padding: 0 24px;
}

/* ===== 英雄区 ===== */
.profile-hero {
  position: relative;
  overflow: hidden;
  border-radius: 28px;
  background: linear-gradient(130deg, #4f46e5 0%, #7c3aed 46%, #a855f7 100%);
  box-shadow: 0 22px 44px -20px rgba(79, 70, 229, 0.55);
  color: #fff;
}

.hero-decor {
  position: absolute;
  inset: 0;
  pointer-events: none;
}

.blob {
  position: absolute;
  border-radius: 50%;
  filter: blur(2px);
}

.blob-a {
  top: -90px;
  right: -60px;
  width: 300px;
  height: 300px;
  background: radial-gradient(circle at 30% 30%, rgba(255, 255, 255, 0.34), rgba(255, 255, 255, 0));
}

.blob-b {
  bottom: -130px;
  left: 26%;
  width: 280px;
  height: 280px;
  background: radial-gradient(circle at 50% 50%, rgba(244, 114, 182, 0.32), rgba(244, 114, 182, 0));
}

.blob-c {
  top: 20px;
  left: 40%;
  width: 120px;
  height: 120px;
  background: radial-gradient(circle, rgba(125, 211, 252, 0.28), rgba(125, 211, 252, 0));
}

.hero-inner {
  position: relative;
  z-index: 1;
  display: flex;
  align-items: center;
  gap: 28px;
  padding: 38px 40px 42px;
}

.hero-avatar {
  flex-shrink: 0;
  padding: 5px;
  border-radius: 50%;
  background: linear-gradient(145deg, rgba(255, 255, 255, 0.78), rgba(255, 255, 255, 0.22));
  box-shadow: 0 18px 34px -12px rgba(30, 27, 75, 0.55);
}

.hero-avatar :deep(.user-avatar) {
  box-shadow: inset 0 0 0 3px rgba(255, 255, 255, 0.6);
}

.hero-main {
  flex: 1;
  min-width: 0;
}

.hero-top {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
}

.hero-names {
  min-width: 0;
  flex: 1 1 200px;
}

.hero-name {
  margin: 0;
  font-size: 1.9rem;
  font-weight: 800;
  letter-spacing: -0.015em;
  line-height: 1.25;
  overflow-wrap: anywhere;
}

.hero-username {
  margin: 6px 0 0;
  color: rgba(255, 255, 255, 0.78);
  font-size: 0.92rem;
  font-weight: 500;
  overflow-wrap: anywhere;
}

.hero-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.hero-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  min-height: 40px;
  padding: 8px 20px;
  border: 1.5px solid transparent;
  border-radius: 999px;
  font-size: 0.9rem;
  font-weight: 700;
  line-height: 1.3;
  white-space: nowrap;
  cursor: pointer;
  transition: transform var(--transition), background-color var(--transition),
    color var(--transition), border-color var(--transition), box-shadow var(--transition);
}

.hero-btn-light {
  background: #fff;
  color: #5b21b6;
  box-shadow: 0 10px 22px -10px rgba(30, 27, 75, 0.6);
}

.hero-btn-light:hover {
  transform: translateY(-1px);
  background: #f5f3ff;
}

.hero-btn-ghost {
  border-color: rgba(255, 255, 255, 0.55);
  background: rgba(255, 255, 255, 0.12);
  color: #fff;
}

.hero-btn-ghost:hover {
  transform: translateY(-1px);
  border-color: rgba(255, 255, 255, 0.9);
  background: rgba(255, 255, 255, 0.2);
}

.hero-btn:disabled {
  opacity: 0.7;
  cursor: default;
  transform: none;
}

.hero-btn:focus-visible {
  outline: 3px solid rgba(255, 255, 255, 0.85);
  outline-offset: 2px;
}

.hero-bio {
  margin: 18px 0 0;
  max-width: 640px;
  color: rgba(255, 255, 255, 0.94);
  font-size: 0.98rem;
  line-height: 1.75;
  white-space: pre-line;
  overflow-wrap: anywhere;
}

.hero-bio-empty {
  color: rgba(255, 255, 255, 0.68);
}

.hero-meta {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 20px;
  margin-top: 18px;
  color: rgba(255, 255, 255, 0.82);
  font-size: 0.83rem;
}

.hero-meta-item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.meta-dot {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: #a7f3d0;
  box-shadow: 0 0 0 3px rgba(167, 243, 208, 0.22);
}

/* ===== 数据统计 ===== */
.stats-row {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 14px;
  margin-top: 18px;
}

.stat-card {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
  padding: 16px 18px;
  border: 1px solid rgba(226, 232, 240, 0.9);
  border-radius: 18px;
  background: var(--color-surface, #fff);
  box-shadow: var(--shadow-sm, 0 1px 3px rgba(15, 23, 42, 0.06));
  transition: transform var(--transition), box-shadow var(--transition);
}

.stat-card:hover {
  transform: translateY(-2px);
  box-shadow: var(--shadow-md, 0 10px 24px -12px rgba(15, 23, 42, 0.16));
}

.stat-icon {
  display: inline-grid;
  place-items: center;
  flex-shrink: 0;
  width: 40px;
  height: 40px;
  border-radius: 13px;
}

.icon-posts {
  background: #eef2ff;
  color: #4f46e5;
}

.icon-likes {
  background: #fff1f2;
  color: #e11d48;
}

.icon-followers {
  background: #ecfeff;
  color: #0891b2;
}

.icon-following {
  background: #f5f3ff;
  color: #7c3aed;
}

.stat-text {
  display: flex;
  flex-direction: column;
  min-width: 0;
  line-height: 1.3;
}

.stat-value {
  color: var(--color-text, #0f172a);
  font-size: 1.32rem;
  font-weight: 800;
  letter-spacing: -0.01em;
}

.stat-label {
  margin-top: 2px;
  color: var(--color-text-secondary, #64748b);
  font-size: 0.8rem;
}

/* ===== 帖子区 ===== */
.posts-section {
  margin-top: 38px;
}

.section-head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 14px;
  flex-wrap: wrap;
  margin-bottom: 20px;
}

.section-head-text {
  min-width: 0;
}

.section-head h2 {
  margin: 0;
  color: var(--color-text, #0f172a);
  font-size: 1.3rem;
  font-weight: 800;
  letter-spacing: -0.01em;
}

.section-head p {
  margin: 6px 0 0;
  color: var(--color-text-secondary, #64748b);
  font-size: 0.88rem;
}

.section-count {
  flex-shrink: 0;
  padding: 5px 12px;
  border-radius: 999px;
  background: #f1f5f9;
  color: #475569;
  font-size: 0.8rem;
  font-weight: 600;
}

.posts-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(300px, 1fr));
  gap: 20px;
}

.posts-grid > * {
  min-width: 0;
}

.posts-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 52px 24px;
  border: 1px dashed #c7d2fe;
  border-radius: 22px;
  background: linear-gradient(180deg, #fafaff 0%, #ffffff 100%);
  text-align: center;
}

.posts-state-emoji {
  font-size: 2.6rem;
  line-height: 1;
}

.posts-state-title {
  margin: 14px 0 0;
  color: var(--color-text, #0f172a);
  font-size: 1rem;
  font-weight: 700;
}

.posts-state-desc {
  max-width: 380px;
  margin: 6px 0 18px;
  color: var(--color-text-secondary, #64748b);
  font-size: 0.88rem;
  line-height: 1.7;
}

/* ===== 加载更多 ===== */
.load-more {
  display: flex;
  justify-content: center;
  padding: 30px 0 4px;
}

.load-more-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  min-width: 150px;
  min-height: 42px;
  padding: 9px 26px;
  border: 1.5px solid #c7d2fe;
  border-radius: 999px;
  background: #fff;
  color: var(--color-primary, #6366f1);
  font-size: 0.9rem;
  font-weight: 700;
  cursor: pointer;
  transition: background-color var(--transition), border-color var(--transition),
    box-shadow var(--transition), transform var(--transition);
}

.load-more-btn:hover:not(:disabled) {
  transform: translateY(-1px);
  border-color: #a5b4fc;
  background: #eef2ff;
  box-shadow: 0 10px 20px -12px rgba(99, 102, 241, 0.55);
}

.load-more-btn:disabled {
  opacity: 0.7;
  cursor: default;
}

.spinner {
  width: 14px;
  height: 14px;
  border: 2px solid rgba(99, 102, 241, 0.25);
  border-top-color: var(--color-primary, #6366f1);
  border-radius: 50%;
  animation: profile-spin 0.7s linear infinite;
}

@keyframes profile-spin {
  to {
    transform: rotate(360deg);
  }
}

.load-end {
  display: inline-flex;
  align-items: center;
  gap: 12px;
  margin: 0;
  color: var(--color-text-muted, #94a3b8);
  font-size: 0.82rem;
}

.load-end-line {
  width: 36px;
  height: 1px;
  background: linear-gradient(90deg, transparent, #cbd5e1);
}

.load-end-line:last-child {
  background: linear-gradient(90deg, #cbd5e1, transparent);
}

/* ===== 状态卡片 ===== */
.state-card {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
  padding: 64px 24px;
  border: 1px solid rgba(226, 232, 240, 0.9);
  border-radius: 26px;
  background: #fff;
  box-shadow: var(--shadow-sm);
  text-align: center;
}

.state-emoji {
  font-size: 3.2rem;
  line-height: 1;
}

.state-icon {
  display: inline-grid;
  place-items: center;
  width: 72px;
  height: 72px;
  border-radius: 50%;
  background: #fef2f2;
  color: #dc2626;
}

.state-card h1 {
  margin: 16px 0 0;
  color: var(--color-text, #0f172a);
  font-size: 1.3rem;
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
  margin-top: 22px;
}

.state-actions .btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  text-decoration: none;
}

/* ===== 骨架 ===== */
.hero-skeleton {
  display: flex;
  align-items: center;
  gap: 26px;
  padding: 44px 40px;
  border-radius: 28px;
  background: linear-gradient(130deg, #e0e7ff 0%, #ede9fe 55%, #f3e8ff 100%);
}

.sk-avatar {
  flex-shrink: 0;
  width: 112px;
  height: 112px;
  border-radius: 50%;
  background: rgba(255, 255, 255, 0.6);
}

.sk-lines {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.sk-line {
  height: 14px;
  border-radius: 7px;
  background: rgba(255, 255, 255, 0.65);
}

.sk-line.w-30 {
  width: 30%;
  height: 22px;
}

.sk-line.w-20 {
  width: 20%;
}

.sk-line.w-60 {
  width: 60%;
}

.stats-skeleton {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 14px;
  margin: 18px 0 38px;
}

.sk-stat {
  height: 74px;
  border-radius: 18px;
}

/* ===== 响应式 ===== */
@media (max-width: 900px) {
  .hero-inner {
    gap: 20px;
    padding: 30px 26px 32px;
  }

  .hero-avatar {
    padding: 4px;
  }

  .hero-avatar :deep(.user-avatar) {
    width: 88px !important;
    height: 88px !important;
    font-size: 36px !important;
  }

  .hero-name {
    font-size: 1.55rem;
  }

  .posts-grid {
    grid-template-columns: repeat(auto-fill, minmax(260px, 1fr));
    gap: 16px;
  }
}

@media (max-width: 640px) {
  .profile-page {
    padding: 16px 0 44px;
  }

  .profile-container {
    padding: 0 16px;
  }

  .profile-hero {
    border-radius: 22px;
  }

  .hero-inner {
    flex-direction: column;
    align-items: flex-start;
    gap: 14px;
    padding: 24px 20px 26px;
  }

  .hero-avatar :deep(.user-avatar) {
    width: 76px !important;
    height: 76px !important;
    font-size: 31px !important;
  }

  .hero-main {
    width: 100%;
  }

  .hero-top {
    flex-direction: column;
    align-items: stretch;
    gap: 12px;
  }

  .hero-name {
    font-size: 1.4rem;
  }

  .hero-actions {
    width: 100%;
  }

  .hero-btn {
    min-height: 38px;
    padding: 7px 16px;
    font-size: 0.85rem;
    flex: 1 1 auto;
  }

  .hero-bio {
    margin-top: 12px;
    font-size: 0.92rem;
  }

  .hero-meta {
    margin-top: 14px;
    gap: 6px 14px;
    font-size: 0.78rem;
  }

  .stats-row {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 10px;
    margin-top: 12px;
  }

  .stat-card {
    padding: 12px 14px;
    gap: 10px;
    border-radius: 16px;
  }

  .stat-icon {
    width: 36px;
    height: 36px;
    border-radius: 11px;
  }

  .stat-value {
    font-size: 1.15rem;
  }

  .posts-section {
    margin-top: 28px;
  }

  .section-head h2 {
    font-size: 1.15rem;
  }

  .posts-grid {
    grid-template-columns: minmax(0, 1fr);
    gap: 14px;
  }

  .posts-state {
    padding: 40px 18px;
    border-radius: 18px;
  }

  .hero-skeleton {
    flex-direction: column;
    align-items: flex-start;
    gap: 16px;
    padding: 26px 20px;
    border-radius: 22px;
  }

  .sk-avatar {
    width: 76px;
    height: 76px;
  }

  .sk-lines {
    width: 100%;
  }

  .stats-skeleton {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 10px;
    margin: 12px 0 28px;
  }

  .sk-stat {
    height: 60px;
    border-radius: 16px;
  }

  .state-card {
    padding: 44px 18px;
    border-radius: 20px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .spinner {
    animation: none;
  }
}
</style>
