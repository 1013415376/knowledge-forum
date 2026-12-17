<script setup>
import { reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AuthShell from '../components/AuthShell.vue'
import AppIcon from '../components/AppIcon.vue'
import { authApi } from '../api'
import { setAuth } from '../store/auth'
import { showToast } from '../store/toast'
import { safeRedirect } from '../utils/redirect'

const route = useRoute()
const router = useRouter()

const DEMO_ACCOUNTS = [
  { username: 'admin', password: '123456', label: '管理员', emoji: '🛡️' },
  { username: 'demo', password: '123456', label: '演示用户', emoji: '👤' },
]

const form = reactive({
  username: '',
  password: '',
})
const errors = reactive({
  username: '',
  password: '',
})
const formError = ref('')
const submitting = ref(false)
const showPassword = ref(false)

function fillDemo(account) {
  form.username = account.username
  form.password = account.password
  errors.username = ''
  errors.password = ''
  formError.value = ''
}

function validate() {
  errors.username = ''
  errors.password = ''
  formError.value = ''
  const username = form.username.trim()
  if (!username) {
    errors.username = '请输入用户名'
  } else if (username.length < 3 || username.length > 20) {
    errors.username = '用户名长度需为 3-20 个字符'
  }
  if (!form.password) {
    errors.password = '请输入密码'
  } else if (form.password.length < 6 || form.password.length > 32) {
    errors.password = '密码长度需为 6-32 个字符'
  }
  return !errors.username && !errors.password
}

async function handleSubmit() {
  if (submitting.value) return
  if (!validate()) return
  submitting.value = true
  formError.value = ''
  try {
    const data = await authApi.login({
      username: form.username.trim(),
      password: form.password,
    })
    setAuth(data.token, data.user)
    showToast(`欢迎回来，${(data.user && (data.user.nickname || data.user.username)) || form.username.trim()}！`, 'success')
    const redirect = safeRedirect(route.query.redirect, '/')
    router.replace(redirect)
  } catch (error) {
    formError.value = (error && error.message) || '登录失败，请稍后重试'
    showToast(formError.value, 'error')
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <AuthShell title="欢迎回来" subtitle="登录知享，继续你的知识分享之旅">
    <form class="auth-form" novalidate @submit.prevent="handleSubmit">
      <div class="field">
        <label class="field-label" for="login-username">
          用户名
          <span class="required" aria-hidden="true">*</span>
        </label>
        <input
          id="login-username"
          v-model="form.username"
          type="text"
          class="input"
          :class="{ invalid: errors.username }"
          placeholder="请输入用户名"
          autocomplete="username"
          maxlength="20"
          :disabled="submitting"
          @input="errors.username = ''"
        />
        <span v-if="errors.username" class="field-error">{{ errors.username }}</span>
      </div>

      <div class="field">
        <label class="field-label" for="login-password">
          密码
          <span class="required" aria-hidden="true">*</span>
        </label>
        <div class="password-wrap">
          <input
            id="login-password"
            v-model="form.password"
            :type="showPassword ? 'text' : 'password'"
            class="input"
            :class="{ invalid: errors.password }"
            placeholder="请输入密码"
            autocomplete="current-password"
            maxlength="32"
            :disabled="submitting"
            @input="errors.password = ''"
          />
          <button
            type="button"
            class="password-toggle"
            :aria-label="showPassword ? '隐藏密码' : '显示密码'"
            :title="showPassword ? '隐藏密码' : '显示密码'"
            @click="showPassword = !showPassword"
          >
            <AppIcon :name="showPassword ? 'eye-off' : 'eye'" :size="17" />
            <span class="toggle-text">{{ showPassword ? '隐藏' : '显示' }}</span>
          </button>
        </div>
        <span v-if="errors.password" class="field-error">{{ errors.password }}</span>
      </div>

      <Transition name="fade">
        <div v-if="formError" class="form-error" role="alert">
          <AppIcon name="alert-circle" :size="16" />
          <span>{{ formError }}</span>
        </div>
      </Transition>

      <button type="submit" class="btn btn-primary btn-lg btn-block" :disabled="submitting">
        <span v-if="submitting" class="spinner"></span>
        <span>{{ submitting ? '登录中…' : '登录' }}</span>
      </button>

      <div class="demo-box">
        <div class="demo-head">
          <span class="demo-title">
            <AppIcon name="sparkles" :size="14" />
            演示账号（点击一键填充）
          </span>
        </div>
        <div class="demo-list">
          <button
            v-for="account in DEMO_ACCOUNTS"
            :key="account.username"
            type="button"
            class="demo-account"
            :disabled="submitting"
            @click="fillDemo(account)"
          >
            <span class="demo-emoji" aria-hidden="true">{{ account.emoji }}</span>
            <span class="demo-cred">
              <strong>{{ account.username }}</strong>
              <small>/ {{ account.password }}</small>
            </span>
            <span class="demo-label">{{ account.label }}</span>
          </button>
        </div>
      </div>
    </form>

    <template #footer>
      还没有账号？
      <RouterLink
        class="link"
        :to="{ path: '/register', query: route.query.redirect ? { redirect: route.query.redirect } : {} }"
      >
        立即注册
      </RouterLink>
    </template>
  </AuthShell>
</template>

<style scoped>
.auth-form {
  display: flex;
  flex-direction: column;
  gap: 16px;
  margin-top: 24px;
}

.password-wrap {
  position: relative;
}

.password-wrap .input {
  padding-right: 78px;
}

.password-toggle {
  position: absolute;
  top: 50%;
  right: 8px;
  display: inline-flex;
  align-items: center;
  gap: 3px;
  padding: 5px 8px;
  border: none;
  border-radius: 8px;
  background: transparent;
  color: var(--color-text-muted);
  font-size: 0.76rem;
  font-weight: 500;
  transform: translateY(-50%);
}

.password-toggle:hover {
  background: var(--color-primary-soft);
  color: var(--color-primary);
}

.form-error {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  padding: 9px 12px;
  border: 1px solid #fecaca;
  border-radius: 11px;
  background: #fff5f5;
  color: #dc2626;
  font-size: 0.84rem;
  font-weight: 500;
  line-height: 1.5;
}

.demo-box {
  margin-top: 4px;
  padding: 12px;
  border: 1px dashed #c7d2fe;
  border-radius: 14px;
  background: linear-gradient(135deg, #f5f3ff 0%, #eef2ff 100%);
}

.demo-head {
  display: flex;
  align-items: center;
  margin-bottom: 8px;
}

.demo-title {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  color: var(--color-primary-dark);
  font-size: 0.79rem;
  font-weight: 700;
}

.demo-list {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 8px;
}

.demo-account {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 7px 9px;
  border: 1px solid #dbe2ff;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.85);
  text-align: left;
  transition: border-color var(--transition), box-shadow var(--transition), transform var(--transition);
}

.demo-account:hover {
  border-color: var(--color-primary);
  box-shadow: 0 6px 14px rgba(79, 70, 229, 0.14);
  transform: translateY(-1px);
}

.demo-emoji {
  font-size: 1rem;
}

.demo-cred {
  display: flex;
  flex-direction: column;
  min-width: 0;
  line-height: 1.3;
}

.demo-cred strong {
  color: var(--color-text);
  font-size: 0.81rem;
  font-family: ui-monospace, 'SFMono-Regular', Consolas, monospace;
}

.demo-cred small {
  color: var(--color-text-muted);
  font-size: 0.72rem;
  font-family: ui-monospace, 'SFMono-Regular', Consolas, monospace;
}

.demo-label {
  margin-left: auto;
  flex-shrink: 0;
  color: var(--color-primary-dark);
  font-size: 0.68rem;
  font-weight: 600;
}

.fade-enter-active,
.fade-leave-active {
  transition: opacity 0.18s ease;
}

.fade-enter-from,
.fade-leave-to {
  opacity: 0;
}

@media (max-width: 420px) {
  .demo-list {
    grid-template-columns: 1fr;
  }
}
</style>
