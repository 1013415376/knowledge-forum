<script setup>
import { onMounted } from 'vue'
import Navbar from './components/Navbar.vue'
import ToastHost from './components/ToastHost.vue'
import { auth, setUser, clearAuth } from './store/auth'
import { authApi } from './api'
import { loadCategories } from './utils/category'

onMounted(async () => {
  // 分类注册表供首页、帖子卡片和详情共用。提前预热，直接打开详情页也能取得后台配置的图标/渐变。
  // 页面会读取 categoryState.error 并允许重试，所以这里不让分类请求失败阻断登录态刷新。
  loadCategories().catch(() => {})
  // 刷新页面后，用本地 token 静默刷新一次用户信息；token 失效则由拦截器清理并跳转登录
  if (!auth.token) return
  try {
    const user = await authApi.me({ skipAuthRedirect: true })
    if (user) setUser(user)
  } catch (e) {
    if (e && e.status === 401) clearAuth()
  }
})
</script>

<template>
  <div class="app-shell">
    <Navbar />
    <main class="app-main">
      <RouterView v-slot="{ Component }">
        <Transition name="page" mode="out-in">
          <component :is="Component" :key="$route.path" />
        </Transition>
      </RouterView>
    </main>
    <footer class="app-footer">
      <div class="container app-footer-inner">
        <span class="app-footer-brand">
          <span class="footer-mark" aria-hidden="true">知</span>
          知享 · 知识分享论坛
        </span>
        <span class="app-footer-tech">分享知识，连接思考 · Vue 3 + Vite 构建</span>
      </div>
    </footer>
    <ToastHost />
  </div>
</template>
