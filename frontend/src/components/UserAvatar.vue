<script setup>
import { computed, ref, watch } from 'vue'

const props = defineProps({
  user: { type: Object, default: null },
  size: { type: [Number, String], default: 36 },
  clickable: { type: Boolean, default: false },
})

const failed = ref(false)

watch(
  () => props.user && props.user.avatar,
  () => {
    failed.value = false
  }
)

const AVATAR_GRADIENTS = [
  'linear-gradient(135deg, #6366f1 0%, #a855f7 100%)',
  'linear-gradient(135deg, #0ea5e9 0%, #22d3ee 100%)',
  'linear-gradient(135deg, #f97316 0%, #fbbf24 100%)',
  'linear-gradient(135deg, #14b8a6 0%, #34d399 100%)',
  'linear-gradient(135deg, #ec4899 0%, #f472b6 100%)',
  'linear-gradient(135deg, #8b5cf6 0%, #6366f1 100%)',
  'linear-gradient(135deg, #ef4444 0%, #fb7185 100%)',
]

const displayName = computed(() => {
  const user = props.user || {}
  return String(user.nickname || user.username || '访客')
})

const initial = computed(() => displayName.value.trim().charAt(0).toUpperCase() || '知')

const avatarUrl = computed(() => {
  const url = props.user && props.user.avatar
  if (!url || failed.value) return ''
  return String(url)
})

const gradient = computed(() => {
  const key = String((props.user && (props.user.id || props.user.username)) || displayName.value)
  let hash = 0
  for (let i = 0; i < key.length; i += 1) {
    hash = (hash * 31 + key.charCodeAt(i)) >>> 0
  }
  return AVATAR_GRADIENTS[hash % AVATAR_GRADIENTS.length]
})

const pixelSize = computed(() => {
  const value = Number(props.size)
  return Number.isFinite(value) && value > 0 ? value : 36
})
</script>

<template>
  <span
    class="user-avatar"
    :class="{ clickable }"
    :style="{
      width: `${pixelSize}px`,
      height: `${pixelSize}px`,
      fontSize: `${Math.max(12, Math.round(pixelSize * 0.42))}px`,
      background: avatarUrl ? '#e2e8f0' : gradient,
    }"
    :title="displayName"
  >
    <img
      v-if="avatarUrl"
      :src="avatarUrl"
      :alt="`${displayName} 的头像`"
      loading="lazy"
      @error="failed = true"
    />
    <span v-else aria-hidden="true">{{ initial }}</span>
  </span>
</template>

<style scoped>
.user-avatar {
  display: inline-grid;
  place-items: center;
  flex-shrink: 0;
  overflow: hidden;
  border-radius: 50%;
  color: #fff;
  font-weight: 700;
  line-height: 1;
  user-select: none;
  box-shadow: inset 0 0 0 2px rgba(255, 255, 255, 0.35);
}

.user-avatar img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.user-avatar.clickable {
  cursor: pointer;
}
</style>
