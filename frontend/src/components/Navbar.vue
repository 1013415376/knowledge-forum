<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AppIcon from './AppIcon.vue'
import UserAvatar from './UserAvatar.vue'
import { auth, isLoggedIn, isAdmin, clearAuth } from '../store/auth'
import { notificationState, refreshUnread, resetUnread } from '../store/notifications'
import { showToast } from '../store/toast'
import { authApi } from '../api'

const route = useRoute()
const router = useRouter()

const menuOpen = ref(false)
const userMenuOpen = ref(false)
const keyword = ref('')
const loggingOut = ref(false)

const userMenuRef = ref(null)

/** 未读数轮询间隔：通知是弱实时信息，30 秒足够及时，也能避免每个页面都各自发请求。 */
const UNREAD_POLL_MS = 30000
let unreadTimer = null

const hasUnread = computed(() => notificationState.unreadCount > 0)
const unreadBadge = computed(() => (notificationState.unreadCount > 99 ? '99+' : String(notificationState.unreadCount)))
const unreadLabel = computed(() => (hasUnread.value ? `通知中心，${notificationState.unreadCount} 条未读` : '通知中心'))

/** 通知中心在已读/删除后派发 notifications:refresh，由常驻的 Navbar 向服务端校准徽标。 */
function onNotificationsRefresh() {
  refreshUnread()
}

function closeMenus() {
  menuOpen.value = false
  userMenuOpen.value = false
}

function onDocumentClick(event) {
  if (userMenuRef.value && !userMenuRef.value.contains(event.target)) {
    userMenuOpen.value = false
  }
}

function onDocumentKeydown(event) {
  if (event.key === 'Escape') closeMenus()
}

function submitSearch() {
  const q = keyword.value.trim()
  router.push({ path: '/', query: q ? { q } : {} })
  closeMenus()
}

function goEditor() {
  closeMenus()
  router.push('/editor')
}

async function handleLogout() {
  if (loggingOut.value) return
  loggingOut.value = true
  try {
    await authApi.logout()
  } catch (e) {
    // 即使后端登出失败，也清理本地登录态
  } finally {
    loggingOut.value = false
    clearAuth()
    showToast('已退出登录', 'success')
    closeMenus()
    if (route.meta && route.meta.requiresAuth) {
      router.push('/')
    }
  }
}

watch(
  () => route.fullPath,
  () => {
    closeMenus()
    // 离开首页时清空导航搜索框
    if (route.path !== '/') keyword.value = ''
    // 路由变化顺手校准未读数（例如刚在通知中心操作完返回）。
    if (auth.token) refreshUnread()
  }
)

// 登录、退出或切换账号时，未读徽标必须跟随当前 token，不能沿用上一账号的数字。
watch(
  () => auth.token,
  (token) => {
    if (token) {
      refreshUnread()
    } else {
      resetUnread()
    }
  }
)

onMounted(() => {
  document.addEventListener('click', onDocumentClick)
  document.addEventListener('keydown', onDocumentKeydown)
  window.addEventListener('notifications:refresh', onNotificationsRefresh)
  if (auth.token) refreshUnread()
  unreadTimer = window.setInterval(() => {
    // 标签页不可见时不轮询，回到前台后由 visibilitychange 立即补一次。
    if (auth.token && !document.hidden) refreshUnread()
  }, UNREAD_POLL_MS)
  document.addEventListener('visibilitychange', onVisibilityChange)
})

function onVisibilityChange() {
  if (!document.hidden && auth.token) refreshUnread()
}

onBeforeUnmount(() => {
  document.removeEventListener('click', onDocumentClick)
  document.removeEventListener('keydown', onDocumentKeydown)
  document.removeEventListener('visibilitychange', onVisibilityChange)
  window.removeEventListener('notifications:refresh', onNotificationsRefresh)
  if (unreadTimer !== null) {
    window.clearInterval(unreadTimer)
    unreadTimer = null
  }
})
</script>

<template>
  <header class="navbar">
    <div class="container navbar-inner">
      <RouterLink to="/" class="brand" aria-label="知享 · 知识分享论坛 首页">
        <span class="brand-mark" aria-hidden="true">知</span>
        <span class="brand-text">
          <span class="brand-name">知享</span>
          <span class="brand-tagline">分享知识，连接思考</span>
        </span>
      </RouterLink>

      <nav class="nav-links" aria-label="主导航">
        <RouterLink to="/" class="nav-link" :class="{ active: route.path === '/' }">
          <AppIcon name="home" :size="17" />
          <span>首页</span>
        </RouterLink>
        <RouterLink
          :to="isLoggedIn ? '/editor' : { path: '/login', query: { redirect: '/editor' } }"
          class="nav-link"
          :class="{ active: route.path.startsWith('/editor') }"
        >
          <AppIcon name="edit" :size="16" />
          <span>发布</span>
        </RouterLink>
        <RouterLink
          v-if="isAdmin"
          to="/admin/posts"
          class="nav-link admin-entry"
          :class="{ active: route.path.startsWith('/admin') }"
        >
          <AppIcon name="shield" :size="16" />
          <span>管理后台</span>
        </RouterLink>
      </nav>

      <form class="nav-search" role="search" @submit.prevent="submitSearch">
        <AppIcon name="search" :size="16" class="nav-search-icon" />
        <input
          v-model="keyword"
          type="search"
          class="nav-search-input"
          placeholder="搜索帖子、知识…"
          aria-label="搜索帖子"
          maxlength="60"
        />
      </form>

      <div class="nav-actions">
        <template v-if="isLoggedIn">
          <RouterLink
            to="/notifications"
            class="nav-icon-btn notif-link"
            :class="{ active: route.path.startsWith('/notifications') }"
            :aria-label="unreadLabel"
            :title="unreadLabel"
          >
            <svg class="bell-icon" viewBox="0 0 24 24" width="19" height="19" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <path d="M18 8a6 6 0 1 0-12 0c0 7-3 9-3 9h18s-3-2-3-9" />
              <path d="M13.73 21a2 2 0 0 1-3.46 0" />
            </svg>
            <span v-if="hasUnread" class="notif-badge" aria-hidden="true">{{ unreadBadge }}</span>
          </RouterLink>
          <button type="button" class="btn btn-primary btn-sm nav-publish" @click="goEditor">
            <AppIcon name="plus" :size="15" :stroke-width="2.5" />
            <span>发布帖子</span>
          </button>
          <div ref="userMenuRef" class="user-menu">
            <button
              type="button"
              class="user-trigger"
              :aria-expanded="userMenuOpen"
              aria-haspopup="menu"
              @click="userMenuOpen = !userMenuOpen"
            >
              <UserAvatar :user="auth.user" :size="34" />
              <span class="user-name">{{ (auth.user && (auth.user.nickname || auth.user.username)) || '已登录' }}</span>
              <AppIcon name="chevron-down" :size="14" class="user-chevron" :class="{ open: userMenuOpen }" />
            </button>
            <Transition name="dropdown">
              <div v-if="userMenuOpen" class="user-dropdown" role="menu">
                <div class="user-dropdown-head">
                  <UserAvatar :user="auth.user" :size="40" />
                  <div class="user-dropdown-info">
                    <strong>{{ (auth.user && (auth.user.nickname || auth.user.username)) || '知享用户' }}</strong>
                    <span v-if="auth.user && auth.user.username">@{{ auth.user.username }}</span>
                  </div>
                </div>
                <RouterLink to="/me" class="dropdown-item" role="menuitem">
                  <AppIcon name="user" :size="16" />
                  <span>个人中心</span>
                </RouterLink>
                <RouterLink to="/notifications" class="dropdown-item" role="menuitem">
                  <svg class="dropdown-bell" viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                    <path d="M18 8a6 6 0 1 0-12 0c0 7-3 9-3 9h18s-3-2-3-9" />
                    <path d="M13.73 21a2 2 0 0 1-3.46 0" />
                  </svg>
                  <span>通知中心</span>
                  <span v-if="hasUnread" class="dropdown-badge" aria-hidden="true">{{ unreadBadge }}</span>
                </RouterLink>
                <button type="button" class="dropdown-item" role="menuitem" @click="goEditor">
                  <AppIcon name="edit" :size="16" />
                  <span>发布帖子</span>
                </button>
                <RouterLink v-if="isAdmin" to="/admin/posts" class="dropdown-item admin-dropdown-item" role="menuitem">
                  <AppIcon name="shield" :size="16" />
                  <span>帖子管理后台</span>
                </RouterLink>
                <RouterLink v-if="isAdmin" to="/admin/reports" class="dropdown-item admin-dropdown-item" role="menuitem">
                  <AppIcon name="alert-circle" :size="16" />
                  <span>举报处理</span>
                </RouterLink>
                <button type="button" class="dropdown-item danger" role="menuitem" :disabled="loggingOut" @click="handleLogout">
                  <AppIcon name="logout" :size="16" />
                  <span>{{ loggingOut ? '退出中…' : '退出登录' }}</span>
                </button>
              </div>
            </Transition>
          </div>
        </template>
        <template v-else>
          <RouterLink
            :to="{ path: '/login', query: route.path !== '/' ? { redirect: route.fullPath } : {} }"
            class="btn btn-ghost btn-sm nav-login"
          >
            登录
          </RouterLink>
          <RouterLink to="/register" class="btn btn-primary btn-sm nav-register">注册</RouterLink>
        </template>

        <button
          type="button"
          class="menu-toggle"
          :aria-expanded="menuOpen"
          aria-label="打开菜单"
          @click="menuOpen = !menuOpen"
        >
          <AppIcon :name="menuOpen ? 'close' : 'menu'" :size="22" />
        </button>
      </div>
    </div>

    <Transition name="mobile-menu">
      <div v-if="menuOpen" class="mobile-panel">
        <div class="container mobile-panel-inner">
          <form class="mobile-search" role="search" @submit.prevent="submitSearch">
            <AppIcon name="search" :size="17" class="nav-search-icon" />
            <input
              v-model="keyword"
              type="search"
              class="nav-search-input"
              placeholder="搜索帖子、知识…"
              aria-label="搜索帖子"
              maxlength="60"
            />
          </form>
          <RouterLink to="/" class="mobile-link" @click="closeMenus">
            <AppIcon name="home" :size="17" />
            <span>首页</span>
          </RouterLink>
          <RouterLink
            :to="isLoggedIn ? '/editor' : { path: '/login', query: { redirect: '/editor' } }"
            class="mobile-link"
            @click="closeMenus"
          >
            <AppIcon name="edit" :size="17" />
            <span>发布帖子</span>
          </RouterLink>
          <RouterLink v-if="isLoggedIn" to="/me" class="mobile-link" @click="closeMenus">
            <AppIcon name="user" :size="17" />
            <span>个人中心</span>
          </RouterLink>
          <RouterLink v-if="isLoggedIn" to="/notifications" class="mobile-link" @click="closeMenus">
            <svg class="mobile-bell" viewBox="0 0 24 24" width="17" height="17" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <path d="M18 8a6 6 0 1 0-12 0c0 7-3 9-3 9h18s-3-2-3-9" />
              <path d="M13.73 21a2 2 0 0 1-3.46 0" />
            </svg>
            <span>通知中心</span>
            <span v-if="hasUnread" class="mobile-badge" :aria-label="`${notificationState.unreadCount} 条未读`">{{ unreadBadge }}</span>
          </RouterLink>
          <RouterLink v-if="isAdmin" to="/admin/reports" class="mobile-link mobile-admin-link" @click="closeMenus">
            <AppIcon name="alert-circle" :size="17" />
            <span>举报处理</span>
          </RouterLink>
          <RouterLink v-if="isAdmin" to="/admin/posts" class="mobile-link mobile-admin-link" @click="closeMenus">
            <AppIcon name="shield" :size="17" />
            <span>帖子管理后台</span>
          </RouterLink>
          <template v-if="isLoggedIn">
            <div class="mobile-user">
              <UserAvatar :user="auth.user" :size="38" />
              <div class="mobile-user-info">
                <strong>{{ (auth.user && (auth.user.nickname || auth.user.username)) || '知享用户' }}</strong>
                <span v-if="auth.user && auth.user.username">@{{ auth.user.username }}</span>
              </div>
            </div>
            <button type="button" class="btn btn-outline btn-block" :disabled="loggingOut" @click="handleLogout">
              <AppIcon name="logout" :size="16" />
              <span>{{ loggingOut ? '退出中…' : '退出登录' }}</span>
            </button>
          </template>
          <div v-else class="mobile-auth">
            <RouterLink to="/login" class="btn btn-outline btn-block" @click="closeMenus">登录</RouterLink>
            <RouterLink to="/register" class="btn btn-primary btn-block" @click="closeMenus">注册</RouterLink>
          </div>
        </div>
      </div>
    </Transition>
  </header>
</template>

<style scoped>
.navbar {
  position: sticky;
  top: 0;
  z-index: 50;
  height: var(--navbar-height);
  border-bottom: 1px solid rgba(226, 232, 240, 0.8);
  background: rgba(255, 255, 255, 0.86);
  backdrop-filter: blur(16px);
  -webkit-backdrop-filter: blur(16px);
}

.navbar-inner {
  display: flex;
  align-items: center;
  gap: 18px;
  height: var(--navbar-height);
}

.brand {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
  min-width: 0;
}

.brand-mark {
  display: grid;
  place-items: center;
  width: 40px;
  height: 40px;
  border-radius: 13px;
  background: var(--gradient-brand);
  color: #fff;
  font-size: 1.2rem;
  font-weight: 800;
  box-shadow: 0 8px 18px rgba(79, 70, 229, 0.3);
}

.brand-text {
  display: flex;
  flex-direction: column;
  line-height: 1.15;
}

.brand-name {
  font-size: 1.18rem;
  font-weight: 800;
  letter-spacing: 0.02em;
  color: var(--color-text);
}

.brand-tagline {
  margin-top: 2px;
  color: var(--color-text-muted);
  font-size: 0.66rem;
  letter-spacing: 0.04em;
  white-space: nowrap;
}

.nav-links {
  display: flex;
  align-items: center;
  gap: 4px;
}

.nav-link {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 8px 12px;
  border-radius: 10px;
  color: var(--color-text-secondary);
  font-size: 0.92rem;
  font-weight: 600;
  transition: color var(--transition), background-color var(--transition);
  white-space: nowrap;
}

.nav-link:hover {
  color: var(--color-primary);
  background: var(--color-primary-soft);
}

.nav-link.active {
  color: var(--color-primary-dark);
  background: var(--color-primary-soft);
}

.nav-search {
  position: relative;
  flex: 1;
  max-width: 300px;
  margin-left: auto;
  min-width: 0;
}

.nav-search-icon {
  position: absolute;
  top: 50%;
  left: 12px;
  transform: translateY(-50%);
  color: var(--color-text-muted);
  pointer-events: none;
}

.nav-search-input {
  width: 100%;
  height: 38px;
  padding: 0 14px 0 36px;
  border: 1.5px solid transparent;
  border-radius: 999px;
  background: #f1f5f9;
  font-size: 0.88rem;
  transition: border-color var(--transition), background-color var(--transition), box-shadow var(--transition);
}

.nav-search-input::placeholder {
  color: #94a3b8;
}

.nav-search-input:focus {
  outline: none;
  border-color: #c7d2fe;
  background: #fff;
  box-shadow: 0 0 0 4px rgba(79, 70, 229, 0.1);
}

.nav-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}

.nav-icon-btn {
  position: relative;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
  width: 38px;
  height: 38px;
  border-radius: 11px;
  color: var(--color-text-secondary);
  transition: color var(--transition), background-color var(--transition);
}

.nav-icon-btn:hover,
.nav-icon-btn.active {
  color: var(--color-primary-dark);
  background: var(--color-primary-soft);
}

.bell-icon {
  display: block;
}

.notif-badge {
  position: absolute;
  top: -3px;
  right: -6px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 17px;
  height: 17px;
  padding: 0 5px;
  border: 2px solid #fff;
  border-radius: 999px;
  background: #ef4444;
  color: #fff;
  font-size: 0.62rem;
  font-weight: 700;
  line-height: 1;
  white-space: nowrap;
  pointer-events: none;
}

.dropdown-bell,
.mobile-bell {
  flex-shrink: 0;
}

.dropdown-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 20px;
  margin-left: auto;
  padding: 1px 7px;
  border-radius: 999px;
  background: #ef4444;
  color: #fff;
  font-size: 0.7rem;
  font-weight: 700;
  line-height: 1.55;
  text-align: center;
}

.mobile-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 22px;
  margin-left: auto;
  padding: 1px 8px;
  border-radius: 999px;
  background: #ef4444;
  color: #fff;
  font-size: 0.72rem;
  font-weight: 700;
  line-height: 1.6;
}

.user-menu {
  position: relative;
}

.user-trigger {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  max-width: 190px;
  padding: 4px 8px 4px 5px;
  border: 1.5px solid transparent;
  border-radius: 999px;
  background: transparent;
  transition: background-color var(--transition), border-color var(--transition);
}

.user-trigger:hover {
  background: var(--color-primary-soft);
}

.user-name {
  overflow: hidden;
  color: var(--color-text);
  font-size: 0.88rem;
  font-weight: 600;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.user-chevron {
  color: var(--color-text-muted);
  transition: transform var(--transition);
}

.user-chevron.open {
  transform: rotate(180deg);
}

.user-dropdown {
  position: absolute;
  top: calc(100% + 10px);
  right: 0;
  width: 232px;
  padding: 8px;
  border: 1px solid var(--color-border);
  border-radius: 16px;
  background: #fff;
  box-shadow: var(--shadow-md);
  z-index: 60;
}

.user-dropdown-head {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 8px 12px;
  margin-bottom: 6px;
  border-bottom: 1px solid var(--color-border);
}

.user-dropdown-info {
  display: flex;
  flex-direction: column;
  min-width: 0;
  line-height: 1.35;
}

.user-dropdown-info strong {
  overflow: hidden;
  font-size: 0.92rem;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.user-dropdown-info span {
  color: var(--color-text-muted);
  font-size: 0.78rem;
}

.dropdown-item {
  display: flex;
  align-items: center;
  gap: 9px;
  width: 100%;
  padding: 9px 10px;
  border: none;
  border-radius: 10px;
  background: transparent;
  color: var(--color-text);
  font-size: 0.88rem;
  font-weight: 500;
  text-align: left;
  transition: background-color var(--transition), color var(--transition);
}

.dropdown-item:hover {
  background: var(--color-primary-soft);
  color: var(--color-primary-dark);
}

.dropdown-item.danger:hover {
  background: #fef2f2;
  color: #dc2626;
}

.dropdown-item:disabled {
  opacity: 0.6;
}

.menu-toggle {
  display: none;
  align-items: center;
  justify-content: center;
  width: 38px;
  height: 38px;
  border: none;
  border-radius: 10px;
  background: transparent;
  color: var(--color-text);
}

.menu-toggle:hover {
  background: var(--color-primary-soft);
}

.mobile-panel {
  display: none;
  position: absolute;
  top: 100%;
  left: 0;
  right: 0;
  border-bottom: 1px solid var(--color-border);
  background: #fff;
  box-shadow: var(--shadow-md);
}

.mobile-panel-inner {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding-top: 14px;
  padding-bottom: 18px;
}

.mobile-search {
  position: relative;
  margin-bottom: 6px;
}

.mobile-search .nav-search-input {
  height: 42px;
  background: #f1f5f9;
}

.mobile-link {
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 11px 10px;
  border-radius: 10px;
  color: var(--color-text);
  font-size: 0.95rem;
  font-weight: 600;
}

.mobile-link:hover {
  background: var(--color-primary-soft);
  color: var(--color-primary-dark);
}

.mobile-user {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 12px 10px;
  margin-top: 4px;
  border-top: 1px solid var(--color-border);
}

.mobile-user-info {
  display: flex;
  flex-direction: column;
  line-height: 1.35;
}

.mobile-user-info span {
  color: var(--color-text-muted);
  font-size: 0.8rem;
}

.mobile-auth {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 10px;
  margin-top: 8px;
}

.dropdown-enter-active,
.dropdown-leave-active {
  transition: opacity 0.16s ease, transform 0.16s ease;
}

.dropdown-enter-from,
.dropdown-leave-to {
  opacity: 0;
  transform: translateY(-6px) scale(0.98);
}

.mobile-menu-enter-active,
.mobile-menu-leave-active {
  transition: opacity 0.18s ease, transform 0.18s ease;
}

.mobile-menu-enter-from,
.mobile-menu-leave-to {
  opacity: 0;
  transform: translateY(-8px);
}

@media (max-width: 960px) {
  .nav-search {
    display: none;
  }

  .nav-links {
    margin-left: auto;
  }
}

/* 781–920px 是窄平板：桌面导航仍然显示，但没有搜索框的空间。
   这里收紧用户名并把铃铛收进头像菜单，避免管理员多一个入口后横向溢出。 */
@media (max-width: 920px) {
  .nav-icon-btn {
    display: none;
  }

  .user-trigger {
    max-width: 150px;
  }
}

@media (max-width: 780px) {
  .navbar-inner {
    gap: 10px;
  }

  .brand-tagline {
    display: none;
  }

  .brand-mark {
    width: 36px;
    height: 36px;
    border-radius: 11px;
    font-size: 1.05rem;
  }

  .nav-links,
  .nav-publish,
  .user-name,
  .user-chevron,
  .nav-login,
  .nav-register {
    display: none;
  }

  .nav-actions {
    margin-left: auto;
  }

  .user-trigger {
    padding: 0;
  }

  .user-dropdown {
    display: none;
  }

  .menu-toggle {
    display: inline-flex;
  }

  .mobile-panel {
    display: block;
  }
}
</style>
