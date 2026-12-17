<script setup>
defineProps({
  title: { type: String, default: '' },
  subtitle: { type: String, default: '' },
})

const HIGHLIGHTS = [
  { emoji: '📚', title: '沉淀知识', desc: '把零散的经验整理成可复用的内容' },
  { emoji: '💬', title: '连接思考', desc: '评论、点赞、回复，与同好交流碰撞' },
  { emoji: '🚀', title: '轻松分享', desc: '支持图文与视频，让表达更生动' },
]
</script>

<template>
  <div class="auth-page">
    <div class="container auth-container">
      <div class="auth-card">
        <aside class="auth-visual" aria-hidden="true">
          <div class="visual-orb orb-a"></div>
          <div class="visual-orb orb-b"></div>
          <div class="visual-content">
            <div class="visual-brand">
              <span class="visual-mark">知</span>
              <span class="visual-name">知享</span>
            </div>
            <h2 class="visual-slogan">分享知识<br />连接思考</h2>
            <p class="visual-desc">一个专注技术沉淀与交流分享的知识社区，记录每一次成长。</p>
            <ul class="visual-list">
              <li v-for="item in HIGHLIGHTS" :key="item.title" class="visual-item">
                <span class="visual-emoji">{{ item.emoji }}</span>
                <span class="visual-item-text">
                  <strong>{{ item.title }}</strong>
                  <small>{{ item.desc }}</small>
                </span>
              </li>
            </ul>
          </div>
          <div class="visual-footnote">知享 · 知识分享论坛</div>
        </aside>

        <section class="auth-form-panel">
          <div class="auth-form-inner">
            <h1 class="auth-title">{{ title }}</h1>
            <p v-if="subtitle" class="auth-subtitle">{{ subtitle }}</p>
            <slot />
            <div v-if="$slots.footer" class="auth-footer">
              <slot name="footer" />
            </div>
          </div>
        </section>
      </div>
    </div>
  </div>
</template>

<style scoped>
.auth-page {
  padding: 34px 0 12px;
}

.auth-container {
  max-width: 1000px;
}

.auth-card {
  display: grid;
  grid-template-columns: minmax(0, 0.92fr) minmax(0, 1.08fr);
  overflow: hidden;
  border: 1px solid rgba(226, 232, 240, 0.85);
  border-radius: var(--radius-xl);
  background: #fff;
  box-shadow: var(--shadow-lg);
  min-height: 560px;
}

.auth-visual {
  position: relative;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  padding: 36px 32px 26px;
  background: linear-gradient(150deg, #4338ca 0%, #6d28d9 52%, #9333ea 100%);
  color: #fff;
}

.visual-orb {
  position: absolute;
  border-radius: 50%;
  filter: blur(2px);
  pointer-events: none;
}

.orb-a {
  top: -70px;
  right: -60px;
  width: 220px;
  height: 220px;
  background: radial-gradient(circle at 30% 30%, rgba(255, 255, 255, 0.28), transparent 68%);
}

.orb-b {
  bottom: -90px;
  left: -70px;
  width: 260px;
  height: 260px;
  background: radial-gradient(circle at 60% 40%, rgba(56, 189, 248, 0.35), transparent 70%);
}

.visual-content {
  position: relative;
  z-index: 1;
  flex: 1;
  display: flex;
  flex-direction: column;
}

.visual-brand {
  display: inline-flex;
  align-items: center;
  gap: 10px;
}

.visual-mark {
  display: grid;
  place-items: center;
  width: 38px;
  height: 38px;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.18);
  border: 1px solid rgba(255, 255, 255, 0.32);
  font-size: 1.1rem;
  font-weight: 800;
}

.visual-name {
  font-size: 1.1rem;
  font-weight: 800;
  letter-spacing: 0.08em;
}

.visual-slogan {
  margin-top: 30px;
  color: #fff;
  font-size: 2.05rem;
  font-weight: 800;
  line-height: 1.3;
  letter-spacing: 0.04em;
}

.visual-desc {
  margin-top: 12px;
  color: rgba(255, 255, 255, 0.82);
  font-size: 0.88rem;
  line-height: 1.85;
}

.visual-list {
  display: flex;
  flex-direction: column;
  gap: 13px;
  margin-top: 28px;
}

.visual-item {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 10px 12px;
  border: 1px solid rgba(255, 255, 255, 0.16);
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.1);
  backdrop-filter: blur(4px);
}

.visual-emoji {
  font-size: 1.15rem;
  line-height: 1.4;
}

.visual-item-text {
  display: flex;
  flex-direction: column;
  line-height: 1.4;
  min-width: 0;
}

.visual-item-text strong {
  font-size: 0.86rem;
}

.visual-item-text small {
  margin-top: 2px;
  color: rgba(255, 255, 255, 0.76);
  font-size: 0.74rem;
}

.visual-footnote {
  position: relative;
  z-index: 1;
  margin-top: 22px;
  color: rgba(255, 255, 255, 0.6);
  font-size: 0.72rem;
  letter-spacing: 0.1em;
}

.auth-form-panel {
  display: flex;
  align-items: center;
  padding: 38px 40px;
}

.auth-form-inner {
  width: 100%;
  max-width: 380px;
  margin: 0 auto;
}

.auth-title {
  font-size: 1.55rem;
  font-weight: 800;
  letter-spacing: 0.01em;
}

.auth-subtitle {
  margin-top: 6px;
  color: var(--color-text-secondary);
  font-size: 0.88rem;
  line-height: 1.7;
}

.auth-footer {
  margin-top: 22px;
  padding-top: 18px;
  border-top: 1px dashed var(--color-border);
  color: var(--color-text-secondary);
  font-size: 0.87rem;
  text-align: center;
}

@media (max-width: 860px) {
  .auth-card {
    grid-template-columns: 1fr;
    min-height: 0;
  }

  .auth-visual {
    padding: 24px 24px 20px;
  }

  .visual-slogan {
    margin-top: 14px;
    font-size: 1.5rem;
  }

  .visual-desc,
  .visual-list,
  .visual-footnote {
    display: none;
  }

  .auth-form-panel {
    padding: 28px 22px 30px;
  }
}

@media (max-width: 520px) {
  .auth-page {
    padding-top: 18px;
  }

  .auth-card {
    border-radius: 22px;
  }

  .auth-form-panel {
    padding: 24px 18px 26px;
  }

  .auth-title {
    font-size: 1.35rem;
  }
}
</style>
