<script setup>
import { computed } from 'vue'
import AppIcon from './AppIcon.vue'
import { categoryInk, categoryMeta } from '../utils/category'
import { formatCount, timeAgo } from '../utils/format'

/**
 * 个人中心（点赞 / 收藏 / 阅读历史）用的紧凑帖子行。
 * 整行是一个 RouterLink，内部不再嵌套链接或按钮，避免点击目标冲突。
 * metaText 用于附加业务信息（例如“最近阅读于 …”），没有时只显示帖子自身的时间。
 */
const props = defineProps({
  post: { type: Object, required: true },
  metaText: { type: String, default: '' },
})

const meta = computed(() => categoryMeta(props.post.category))
const coverInk = computed(() => categoryInk(meta.value.colorStart, meta.value.colorEnd))
const categoryName = computed(() => {
  const category = props.post.category
  if (category && typeof category === 'object') return category.name || '未分类'
  return category || '未分类'
})
const title = computed(() => props.post.title || '未命名帖子')
const hasCover = computed(() => Boolean(props.post.coverUrl))
const hasVideo = computed(() => Boolean(props.post.videoUrl))
</script>

<template>
  <RouterLink :to="`/post/${post.id}`" class="compact-post" :aria-label="`阅读帖子：${title}`">
    <div class="compact-cover" :style="{ background: meta.gradient }">
      <img v-if="hasCover" :src="post.coverUrl" :alt="title" loading="lazy" />
      <span v-else class="compact-emoji" :style="{ color: coverInk }" aria-hidden="true">{{ meta.emoji }}</span>
      <span v-if="hasVideo" class="compact-video" aria-label="包含视频">
        <AppIcon name="play" :size="11" />
      </span>
    </div>

    <div class="compact-body">
      <div class="compact-tags">
        <span class="compact-cat">{{ meta.emoji }} {{ categoryName }}</span>
        <span v-if="post.pinned" class="compact-pin">
          <AppIcon name="pin" :size="11" />
          置顶
        </span>
      </div>
      <h3 class="compact-title">{{ title }}</h3>
      <p v-if="post.summary" class="compact-summary">{{ post.summary }}</p>
      <div class="compact-foot">
        <span v-if="metaText" class="compact-extra">
          <AppIcon name="clock" :size="13" />
          {{ metaText }}
        </span>
        <span class="compact-stat" :title="`浏览 ${formatCount(post.viewCount)}`">
          <AppIcon name="eye" :size="13" />
          {{ formatCount(post.viewCount || 0) }}
        </span>
        <span class="compact-stat" :title="`点赞 ${formatCount(post.likeCount)}`">
          <AppIcon name="heart" :size="13" />
          {{ formatCount(post.likeCount || 0) }}
        </span>
        <span class="compact-stat" :title="`评论 ${formatCount(post.commentCount)}`">
          <AppIcon name="comment" :size="13" />
          {{ formatCount(post.commentCount || 0) }}
        </span>
        <span v-if="!metaText && post.createdAt" class="compact-time">{{ timeAgo(post.createdAt) }}</span>
      </div>
    </div>
  </RouterLink>
</template>

<style scoped>
.compact-post {
  display: flex;
  align-items: stretch;
  gap: 16px;
  padding: 14px;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: #fff;
  color: inherit;
  transition: border-color var(--transition), box-shadow var(--transition), transform var(--transition);
}

.compact-post:hover {
  border-color: #c7d2fe;
  box-shadow: var(--shadow-sm);
  transform: translateY(-2px);
}

.compact-post:hover .compact-title {
  color: var(--color-primary-dark);
}

.compact-cover {
  position: relative;
  flex-shrink: 0;
  display: grid;
  place-items: center;
  width: 112px;
  min-height: 84px;
  overflow: hidden;
  border-radius: 12px;
}

.compact-cover img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.compact-emoji {
  font-size: 2rem;
  line-height: 1;
}

.compact-video {
  position: absolute;
  right: 6px;
  bottom: 6px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 20px;
  height: 20px;
  border-radius: 50%;
  background: rgba(15, 23, 42, 0.6);
  color: #fff;
}

.compact-body {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-width: 0;
  gap: 4px;
}

.compact-tags {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.compact-cat {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  max-width: 100%;
  padding: 1px 8px;
  border-radius: 999px;
  background: var(--color-primary-soft);
  color: var(--color-primary-dark);
  font-size: 0.74rem;
  font-weight: 600;
  line-height: 1.6;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.compact-pin {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  color: #b45309;
  font-size: 0.72rem;
  font-weight: 600;
}

.compact-title {
  margin: 0;
  color: var(--color-text);
  font-size: 1rem;
  font-weight: 700;
  line-height: 1.45;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  overflow-wrap: anywhere;
  transition: color var(--transition);
}

.compact-summary {
  margin: 0;
  color: var(--color-text-secondary);
  font-size: 0.84rem;
  line-height: 1.6;
  display: -webkit-box;
  -webkit-line-clamp: 1;
  -webkit-box-orient: vertical;
  overflow: hidden;
  overflow-wrap: anywhere;
}

.compact-foot {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px 12px;
  margin-top: auto;
  padding-top: 4px;
  color: var(--color-text-muted);
  font-size: 0.78rem;
}

.compact-stat,
.compact-extra {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  white-space: nowrap;
}

.compact-extra {
  color: var(--color-primary-dark);
  font-weight: 600;
}

.compact-time {
  margin-left: auto;
  white-space: nowrap;
}

@media (max-width: 560px) {
  .compact-post {
    gap: 12px;
    padding: 12px;
  }

  .compact-cover {
    width: 84px;
    min-height: 72px;
    border-radius: 10px;
  }

  .compact-title {
    font-size: 0.94rem;
  }

  .compact-summary {
    display: none;
  }

  .compact-time {
    margin-left: 0;
  }
}
</style>
