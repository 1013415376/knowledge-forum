import { createRouter, createWebHistory } from 'vue-router'
import { auth, isAdmin } from '../store/auth'
import { showToast } from '../store/toast'
import HomeView from '../views/HomeView.vue'

const routes = [
  {
    path: '/',
    name: 'home',
    component: HomeView,
    meta: { title: '首页' },
  },
  {
    path: '/post/:id',
    name: 'post-detail',
    component: () => import('../views/PostDetailView.vue'),
    meta: { title: '帖子详情' },
  },
  {
    path: '/editor',
    name: 'post-create',
    component: () => import('../views/PostEditorView.vue'),
    meta: { title: '发布帖子', requiresAuth: true },
  },
  {
    path: '/editor/:id',
    name: 'post-edit',
    component: () => import('../views/PostEditorView.vue'),
    meta: { title: '编辑帖子', requiresAuth: true },
  },
  {
    path: '/user/:id',
    name: 'user-profile',
    component: () => import('../views/UserProfileView.vue'),
    meta: { title: '用户主页' },
  },
  {
    path: '/me',
    name: 'user-center',
    component: () => import('../views/UserCenterView.vue'),
    meta: { title: '个人中心', requiresAuth: true },
  },
  {
    path: '/notifications',
    name: 'notifications',
    component: () => import('../views/NotificationsView.vue'),
    meta: { title: '通知中心', requiresAuth: true },
  },
  {
    path: '/login',
    name: 'login',
    component: () => import('../views/LoginView.vue'),
    meta: { title: '登录' },
  },
  {
    path: '/register',
    name: 'register',
    component: () => import('../views/RegisterView.vue'),
    meta: { title: '注册' },
  },
  {
    path: '/admin/posts',
    name: 'admin-posts',
    component: () => import('../views/AdminPostsView.vue'),
    meta: { title: '帖子管理', requiresAuth: true, requiresAdmin: true },
  },
  {
    path: '/admin/categories',
    name: 'admin-categories',
    component: () => import('../views/AdminCategoriesView.vue'),
    meta: { title: '分类管理', requiresAuth: true, requiresAdmin: true },
  },
  {
    path: '/admin/reports',
    name: 'admin-reports',
    component: () => import('../views/AdminReportsView.vue'),
    meta: { title: '举报处理', requiresAuth: true, requiresAdmin: true },
  },
  {
    path: '/:pathMatch(.*)*',
    name: 'not-found',
    component: () => import('../views/NotFoundView.vue'),
    meta: { title: '页面未找到' },
  },
]

const router = createRouter({
  history: createWebHistory(),
  routes,
  scrollBehavior(to, from, savedPosition) {
    if (savedPosition) return savedPosition
    return { top: 0 }
  },
})

router.beforeEach((to) => {
  // 需要登录的页面
  if (to.meta.requiresAuth && !auth.token) {
    showToast('请先登录后再进行操作', 'info')
    return { path: '/login', query: { redirect: to.fullPath } }
  }
  // 管理员入口的界面守卫；接口层由 Spring Security 与 Service 再次校验 ROLE_ADMIN
  if (to.meta.requiresAdmin && !isAdmin.value) {
    showToast('仅管理员可访问管理后台', 'warning')
    return { path: '/' }
  }
  // 已登录用户访问登录/注册页，回首页
  if ((to.path === '/login' || to.path === '/register') && auth.token) {
    const redirect = typeof to.query.redirect === 'string' ? to.query.redirect : '/'
    if (redirect.startsWith('/') && !redirect.startsWith('//')) {
      return redirect
    }
    return '/'
  }
  return true
})

router.afterEach((to) => {
  const base = '知享 · 知识分享论坛'
  const title = to.meta && to.meta.title
  document.title = title ? `${title} · ${base}` : base
})

export default router
