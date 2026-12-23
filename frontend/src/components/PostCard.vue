<script setup>
import { computed } from 'vue'
import AppIcon from './AppIcon.vue'
import UserAvatar from './UserAvatar.vue'
import { categoryInk, categoryMeta } from '../utils/category'
import { formatCount, timeAgo } from '../utils/format'

const props = defineProps({
  post: { type: Object, required: true },
})

const meta = computed(() => categoryMeta(props.post.category))
const coverInk = computed(() => categoryInk(meta.value.colorStart, meta.value.colorEnd))
const author = computed(() => props.post.author || {})
const authorName = computed(() => author.value.nickname || author.value.username || '匿名用户')
const hasCover = computed(() => Boolean(props.post.coverUrl))
const hasVideo = computed(() => Boolean(props.post.videoUrl))
const stats = computed(() => [
  { icon: 'eye', label: '浏览', value: formatCount(props.post.viewCount) },
  { icon: 'heart', label: '点赞', value: formatCount(props.post.likeCount) },
  { icon: 'comment', label: '评论', value: formatCount(props.post.commentCount) },
])
</script>

<template>
  <RouterLink :to="`/post/${post.id}`" class="post-card" :aria-label="`阅读帖子：${post.title}`">
    <div class="post-cover" :style="{ background: meta.gradient }">
      <img v-if="hasCover" :src="post.coverUrl" :alt="post.title" loading="lazy" />
      <div v-else class="cover-placeholder" :style="{ color: coverInk }" aria-hidden="true">
        <span class="cover-emoji">{{ meta.emoji }}</span>
        <span class="cover-title">{{ post.category || '知识分享' }}</span>
      </div>
      <span class="cover-category" :style="{ background: meta.gradient, color: coverInk }">
        <span aria-hidden="true">{{ meta.emoji }}</span>
        {{ post.category || '其他' }}
      </span>
      <span v-if="post.pinned" class="cover-pinned">
        <AppIcon name="pin" :size="12" />
        置顶
      </span>
      <span v-if="hasVideo" class="cover-video">
        <AppIcon name="play" :size="13" />
        视频
      </span>
    </div>

    <div class="post-body">
      <h3 class="post-title">{{ post.title }}</h3>
      <p v-if="post.summary" class="post-summary">{{ post.summary }}</p>
      <p v-else class="post-summary post-summary-empty">作者很神秘，点击查看完整内容 →</p>

      <div class="post-footer">
        <div class="post-author">
          <UserAvatar :user="author" :size="28" />
          <span class="author-name">{{ authorName }}</span>
          <span class="dot" aria-hidden="true">·</span>
          <span class="post-time">{{ timeAgo(post.createdAt) }}</span>
        </div>
        <div class="post-stats">
          <span
            v-for="item in stats"
            :key="item.icon"
            class="stat"
            :title="`${item.label} ${item.value}`"
          >
            <AppIcon :name="item.icon" :size="14" />
            <span>{{ item.value }}</span>
          </span>
        </div>
      </div>
    </div>
  </RouterLink>
</template>

<style scoped>
.post-card {
  display: flex;
  flex-direction: column;
  height: 100%;
  overflow: hidden;
  border: 1px solid rgba(226, 232, 240, 0.85);
  border-radius: var(--radius-lg);
  background: var(--color-surface);
  box-shadow: var(--shadow-sm);
  transition: transform var(--transition), box-shadow var(--transition), border-color var(--transition);
}

.post-card:hover {
  transform: translateY(-4px);
  border-color: #c7d2fe;
  box-shadow: var(--shadow-md);
}

.post-cover {
  position: relative;
  aspect-ratio: 16 / 9;
  overflow: hidden;
  background: #e2e8f0;
}

.post-cover > img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  transition: transform 0.45s ease;
}

.post-card:hover .post-cover > img {
  transform: scale(1.04);
}

.cover-placeholder {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 4px;
  width: 100%;
  height: 100%;
  color: #fff;
  text-align: center;
}

.cover-emoji {
  font-size: 2.4rem;
  line-height: 1;
  filter: drop-shadow(0 6px 10px rgba(15, 23, 42, 0.25));
}

.cover-title {
  font-size: 0.8rem;
  font-weight: 700;
  letter-spacing: 0.12em;
}

.post-cover::after {
  content: '';
  position: absolute;
  inset: 0;
  background: linear-gradient(180deg, rgba(15, 23, 42, 0.02) 40%, rgba(15, 23, 42, 0.28) 100%);
  pointer-events: none;
}

.cover-category {
  position: absolute;
  top: 12px;
  left: 12px;
  z-index: 1;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 4px 10px;
  border-radius: 999px;
  color: #fff;
  font-size: 0.74rem;
  font-weight: 700;
  line-height: 1.5;
  box-shadow: 0 4px 12px rgba(15, 23, 42, 0.2);
}

.cover-video {
  position: absolute;
  right: 12px;
  bottom: 12px;
  z-index: 1;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 4px 9px;
  border-radius: 999px;
  background: rgba(15, 23, 42, 0.72);
  color: #fff;
  font-size: 0.72rem;
  font-weight: 600;
  backdrop-filter: blur(6px);
}

.cover-pinned {
  position: absolute;
  left: 12px;
  bottom: 12px;
  z-index: 1;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 4px 9px;
  border-radius: 999px;
  background: linear-gradient(135deg, #f59e0b, #f97316);
  color: #fff;
  font-size: 0.72rem;
  font-weight: 700;
  box-shadow: 0 4px 12px rgba(234, 88, 12, 0.35);
}

.post-body {
  display: flex;
  flex: 1;
  flex-direction: column;
  padding: 16px 18px 14px;
}

.post-title {
  display: -webkit-box;
  overflow: hidden;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  color: var(--color-text);
  font-size: 1.04rem;
  font-weight: 700;
  line-height: 1.5;
  transition: color var(--transition);
}

.post-card:hover .post-title {
  color: var(--color-primary);
}

.post-summary {
  display: -webkit-box;
  flex: 1;
  overflow: hidden;
  margin-top: 8px;
  color: var(--color-text-secondary);
  font-size: 0.87rem;
  line-height: 1.7;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  min-height: calc(1.7em * 2);
}

.post-summary-empty {
  color: var(--color-text-muted);
}

.post-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px dashed var(--color-border);
}

.post-author {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  color: var(--color-text-secondary);
  font-size: 0.8rem;
}

.author-name {
  max-width: 80px;
  overflow: hidden;
  color: var(--color-text);
  font-weight: 600;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.dot {
  color: var(--color-text-muted);
}

.post-time {
  color: var(--color-text-muted);
  white-space: nowrap;
}

.post-stats {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
  color: var(--color-text-muted);
  font-size: 0.78rem;
}

.stat {
  display: inline-flex;
  align-items: center;
  gap: 3px;
}

@media (max-width: 720px) {
  .post-body {
    padding: 14px 14px 12px;
  }

  .post-title {
    font-size: 0.98rem;
  }
}
</style>
