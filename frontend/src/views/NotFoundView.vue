<script setup>
import { useRouter } from 'vue-router'
import AppIcon from '../components/AppIcon.vue'

const router = useRouter()

function goBack() {
  if (window.history.length > 1) {
    router.back()
  } else {
    router.push('/')
  }
}
</script>

<template>
  <div class="not-found container">
    <div class="not-found-card card">
      <div class="nf-emoji" aria-hidden="true">🧭</div>
      <div class="nf-code" aria-hidden="true">404</div>
      <h1 class="nf-title">这片知识还没被写下</h1>
      <p class="nf-desc">
        你访问的页面不存在，或者已经被作者删除了。不妨回到首页，看看大家最近分享了什么。
      </p>
      <div class="nf-actions">
        <RouterLink to="/" class="btn btn-primary btn-lg">
          <AppIcon name="home" :size="17" />
          返回首页
        </RouterLink>
        <button type="button" class="btn btn-outline btn-lg" @click="goBack">
          <AppIcon name="arrow-left" :size="17" />
          返回上一页
        </button>
      </div>
    </div>
  </div>
</template>

<style scoped>
.not-found {
  display: flex;
  align-items: center;
  justify-content: center;
  padding-top: 56px;
  padding-bottom: 40px;
}

.not-found-card {
  position: relative;
  width: 100%;
  max-width: 620px;
  overflow: hidden;
  padding: 46px 32px 44px;
  text-align: center;
  background: radial-gradient(120% 100% at 50% 0%, #eef2ff 0%, #ffffff 58%);
}

.not-found-card::before {
  content: '';
  position: absolute;
  top: -120px;
  left: 50%;
  width: 320px;
  height: 240px;
  background: radial-gradient(closest-side, rgba(124, 58, 237, 0.18), transparent);
  transform: translateX(-50%);
  pointer-events: none;
}

.nf-emoji {
  position: relative;
  font-size: 2.6rem;
  line-height: 1;
  filter: drop-shadow(0 10px 16px rgba(79, 70, 229, 0.25));
}

.nf-code {
  position: relative;
  margin-top: 6px;
  font-size: clamp(4.2rem, 14vw, 7rem);
  font-weight: 900;
  line-height: 1;
  letter-spacing: 0.06em;
  background: linear-gradient(135deg, #4f46e5 0%, #7c3aed 48%, #ec4899 100%);
  -webkit-background-clip: text;
  background-clip: text;
  color: transparent;
}

.nf-title {
  position: relative;
  margin-top: 14px;
  font-size: 1.42rem;
  font-weight: 800;
}

.nf-desc {
  position: relative;
  max-width: 420px;
  margin: 10px auto 0;
  color: var(--color-text-secondary);
  font-size: 0.92rem;
  line-height: 1.85;
}

.nf-actions {
  position: relative;
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 12px;
  margin-top: 26px;
}

@media (max-width: 520px) {
  .not-found {
    padding-top: 30px;
  }

  .not-found-card {
    padding: 34px 20px 32px;
  }

  .nf-actions {
    flex-direction: column;
  }

  .nf-actions .btn {
    width: 100%;
  }
}
</style>
