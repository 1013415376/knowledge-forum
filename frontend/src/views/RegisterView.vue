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

const form = reactive({
  username: '',
  nickname: '',
  password: '',
  confirmPassword: '',
})
const errors = reactive({
  username: '',
  nickname: '',
  password: '',
  confirmPassword: '',
})
const formError = ref('')
const submitting = ref(false)
const showPassword = ref(false)

const USERNAME_RE = /^[A-Za-z0-9_]+$/

function validate() {
  errors.username = ''
  errors.nickname = ''
  errors.password = ''
  errors.confirmPassword = ''
  formError.value = ''

  const username = form.username.trim()
  if (!username) {
    errors.username = '请输入用户名'
  } else if (username.length < 3 || username.length > 20) {
    errors.username = '用户名长度需为 3-20 个字符'
  } else if (!USERNAME_RE.test(username)) {
    errors.username = '用户名只能包含字母、数字和下划线'
  }

  const nickname = form.nickname.trim()
  if (!nickname) {
    errors.nickname = '请输入昵称'
  } else if (nickname.length > 20) {
    errors.nickname = '昵称长度不能超过 20 个字符'
  }

  if (!form.password) {
    errors.password = '请输入密码'
  } else if (form.password.length < 6 || form.password.length > 32) {
    errors.password = '密码长度需为 6-32 个字符'
  }

  if (!form.confirmPassword) {
    errors.confirmPassword = '请再次输入密码'
  } else if (form.confirmPassword !== form.password) {
    errors.confirmPassword = '两次输入的密码不一致'
  }

  return !errors.username && !errors.nickname && !errors.password && !errors.confirmPassword
}

async function handleSubmit() {
  if (submitting.value) return
  if (!validate()) return
  submitting.value = true
  formError.value = ''
  try {
    const data = await authApi.register({
      username: form.username.trim(),
      nickname: form.nickname.trim(),
      password: form.password,
    })
    setAuth(data.token, data.user)
    showToast('注册成功，欢迎加入知享！', 'success')
    const redirect = safeRedirect(route.query.redirect, '/')
    router.replace(redirect)
  } catch (error) {
    const message = (error && error.message) || '注册失败，请稍后重试'
    if (error && error.status === 409) {
      errors.username = message
    } else {
      formError.value = message
    }
    showToast(message, 'error')
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <AuthShell title="加入知享" subtitle="创建账号，开启你的知识分享之旅">
    <form class="auth-form" novalidate @submit.prevent="handleSubmit">
      <div class="field">
        <label class="field-label" for="reg-username">
          用户名
          <span class="required" aria-hidden="true">*</span>
          <span class="field-count">{{ form.username.length }}/20</span>
        </label>
        <input
          id="reg-username"
          v-model="form.username"
          type="text"
          class="input"
          :class="{ invalid: errors.username }"
          placeholder="3-20 位字母、数字或下划线"
          autocomplete="username"
          maxlength="20"
          :disabled="submitting"
          @input="errors.username = ''"
        />
        <span v-if="errors.username" class="field-error">{{ errors.username }}</span>
        <span v-else class="field-hint">登录时使用，注册后不可修改</span>
      </div>

      <div class="field">
        <label class="field-label" for="reg-nickname">
          昵称
          <span class="required" aria-hidden="true">*</span>
          <span class="field-count">{{ form.nickname.length }}/20</span>
        </label>
        <input
          id="reg-nickname"
          v-model="form.nickname"
          type="text"
          class="input"
          :class="{ invalid: errors.nickname }"
          placeholder="展示在帖子和评论中的名字"
          autocomplete="nickname"
          maxlength="20"
          :disabled="submitting"
          @input="errors.nickname = ''"
        />
        <span v-if="errors.nickname" class="field-error">{{ errors.nickname }}</span>
      </div>

      <div class="field">
        <label class="field-label" for="reg-password">
          密码
          <span class="required" aria-hidden="true">*</span>
        </label>
        <div class="password-wrap">
          <input
            id="reg-password"
            v-model="form.password"
            :type="showPassword ? 'text' : 'password'"
            class="input"
            :class="{ invalid: errors.password }"
            placeholder="6-32 位密码"
            autocomplete="new-password"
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
          </button>
        </div>
        <span v-if="errors.password" class="field-error">{{ errors.password }}</span>
        <span v-else class="field-hint">6-32 个字符，建议混合字母与数字</span>
      </div>

      <div class="field">
        <label class="field-label" for="reg-confirm">
          确认密码
          <span class="required" aria-hidden="true">*</span>
        </label>
        <input
          id="reg-confirm"
          v-model="form.confirmPassword"
          :type="showPassword ? 'text' : 'password'"
          class="input"
          :class="{ invalid: errors.confirmPassword }"
          placeholder="请再次输入密码"
          autocomplete="new-password"
          maxlength="32"
          :disabled="submitting"
          @input="errors.confirmPassword = ''"
        />
        <span v-if="errors.confirmPassword" class="field-error">{{ errors.confirmPassword }}</span>
      </div>

      <Transition name="fade">
        <div v-if="formError" class="form-error" role="alert">
          <AppIcon name="alert-circle" :size="16" />
          <span>{{ formError }}</span>
        </div>
      </Transition>

      <button type="submit" class="btn btn-primary btn-lg btn-block" :disabled="submitting">
        <span v-if="submitting" class="spinner"></span>
        <span>{{ submitting ? '注册中…' : '注册并登录' }}</span>
      </button>
    </form>

    <template #footer>
      已经有账号了？
      <RouterLink
        class="link"
        :to="{ path: '/login', query: route.query.redirect ? { redirect: route.query.redirect } : {} }"
      >
        去登录
      </RouterLink>
    </template>
  </AuthShell>
</template>

<style scoped>
.auth-form {
  display: flex;
  flex-direction: column;
  gap: 14px;
  margin-top: 22px;
}

.password-wrap {
  position: relative;
}

.password-wrap .input {
  padding-right: 46px;
}

.password-toggle {
  position: absolute;
  top: 50%;
  right: 7px;
  display: inline-grid;
  place-items: center;
  width: 32px;
  height: 32px;
  border: none;
  border-radius: 9px;
  background: transparent;
  color: var(--color-text-muted);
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

.fade-enter-active,
.fade-leave-active {
  transition: opacity 0.18s ease;
}

.fade-enter-from,
.fade-leave-to {
  opacity: 0;
}

@media (max-width: 520px) {
  .auth-form {
    gap: 12px;
  }
}
</style>
