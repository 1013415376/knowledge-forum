<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AppIcon from '../components/AppIcon.vue'
import { postApi, uploadApi } from '../api'
import { isOwnerOf } from '../store/auth'
import { showToast } from '../store/toast'
import {
  categoryOptions as registeredCategories,
  categoryState,
  loadCategories as loadCategoryRegistry,
} from '../utils/category'
import { formatFileSize } from '../utils/format'

const MAX_TITLE = 200
const MAX_SUMMARY = 500
const MAX_CONTENT = 50000
const MAX_URL = 500
const MAX_VIDEO_SIZE = 200 * 1024 * 1024
const MAX_IMAGE_SIZE = 5 * 1024 * 1024

const VIDEO_ACCEPT = 'video/mp4,video/webm,video/ogg,video/quicktime'
const IMAGE_ACCEPT = 'image/jpeg,image/png,image/gif,image/webp'
const VIDEO_TYPES = ['video/mp4', 'video/webm', 'video/ogg', 'video/quicktime']
const VIDEO_EXTS = ['mp4', 'webm', 'ogg', 'mov']
const IMAGE_TYPES = ['image/jpeg', 'image/png', 'image/gif', 'image/webp']
const IMAGE_EXTS = ['jpg', 'jpeg', 'png', 'gif', 'webp']

const route = useRoute()
const router = useRouter()

const isEdit = computed(() => Boolean(route.params.id))
const postId = computed(() => String(route.params.id || ''))

/* ---------------- 页面状态 ---------------- */
const loading = ref(isEdit.value)
const submitting = ref(false)
const notFound = ref(false)
const forbidden = ref(false)
const loadError = ref('')

/* ---------------- 表单 ---------------- */
const form = reactive({
  title: '',
  category: '',
  summary: '',
  content: '',
  videoUrl: '',
  coverUrl: '',
})

const errors = reactive({
  title: '',
  category: '',
  summary: '',
  content: '',
  videoUrl: '',
  coverUrl: '',
  form: '',
})

const categoryOptions = computed(() => {
  const list = registeredCategories.value.map((item) => ({ name: item.name, emoji: item.emoji }))
  // 编辑旧帖子时若历史分类已不在注册表中（例如升级瞬间），仍显示原值并交由后端做最终校验。
  if (form.category && !list.some((item) => item.name === form.category)) {
    list.push({ name: form.category, emoji: '🏷️' })
  }
  return list
})

/* ---------------- 上传状态 ---------------- */
const videoInputRef = ref(null)
const coverInputRef = ref(null)

const videoUploading = ref(false)
const videoProgress = ref(0)
const videoFileName = ref('')
const videoPreviewError = ref(false)
let videoController = null

const coverUploading = ref(false)
const coverProgress = ref(0)
const coverFileName = ref('')
const coverPreviewError = ref(false)
let coverController = null

watch(
  () => form.videoUrl,
  () => {
    videoPreviewError.value = false
  }
)

watch(
  () => form.coverUrl,
  () => {
    coverPreviewError.value = false
  }
)

/* ---------------- 未保存提醒 ---------------- */
let initialSnapshot = ''
let saved = false

function snapshot() {
  return JSON.stringify(form)
}

function isDirty() {
  return !saved && snapshot() !== initialSnapshot
}

function onBeforeUnload(event) {
  if (!isDirty()) return
  event.preventDefault()
  event.returnValue = ''
}

/* ---------------- 数据加载 ---------------- */
async function loadCategories() {
  try {
    await loadCategoryRegistry()
  } catch (e) {
    // 失败状态保存在共享注册表，表单内展示重试入口；不允许使用写死分类绕过后端校验。
  }
}

function fillForm(data) {
  form.title = data.title || ''
  form.category = data.category || ''
  form.summary = data.summary || ''
  form.content = data.content || ''
  form.videoUrl = data.videoUrl || ''
  form.coverUrl = data.coverUrl || ''
  initialSnapshot = snapshot()
}

async function loadPost() {
  if (!isEdit.value) {
    initialSnapshot = snapshot()
    loading.value = false
    return
  }
  loading.value = true
  notFound.value = false
  forbidden.value = false
  loadError.value = ''
  try {
    const data = await postApi.detail(postId.value, { silent: true })
    if (!data) {
      notFound.value = true
      return
    }
    if (!isOwnerOf(data)) {
      forbidden.value = true
      return
    }
    fillForm(data)
  } catch (error) {
    if (error && error.status === 404) {
      notFound.value = true
    } else if (error && error.status === 403) {
      forbidden.value = true
    } else if (error && error.status === 401) {
      // 拦截器已处理登录跳转
    } else {
      loadError.value = (error && error.message) || '帖子加载失败，请稍后重试'
    }
  } finally {
    loading.value = false
  }
}

function retryLoad() {
  loadPost()
}

/* ---------------- 校验 ---------------- */
function extOf(name) {
  const index = String(name).lastIndexOf('.')
  return index === -1 ? '' : String(name).slice(index + 1).toLowerCase()
}

function isAllowedUrl(value) {
  if (!value) return true
  if (/^https?:\/\//i.test(value)) return true
  if (value.startsWith('/') && !value.startsWith('//')) return true
  return false
}

function validate() {
  errors.title = ''
  errors.category = ''
  errors.summary = ''
  errors.content = ''
  errors.videoUrl = ''
  errors.coverUrl = ''
  errors.form = ''

  const title = form.title.trim()
  if (!title) {
    errors.title = '请输入帖子标题'
  } else if (title.length > MAX_TITLE) {
    errors.title = `标题不能超过 ${MAX_TITLE} 个字符`
  }

  if (!form.category || form.category === '全部') {
    errors.category = '请选择帖子分类'
  }

  if (form.summary.length > MAX_SUMMARY) {
    errors.summary = `摘要不能超过 ${MAX_SUMMARY} 个字符`
  }

  if (!form.content.trim()) {
    errors.content = '请输入正文内容'
  } else if (form.content.length > MAX_CONTENT) {
    errors.content = `正文内容不能超过 ${MAX_CONTENT} 个字符`
  }

  const videoUrl = form.videoUrl.trim()
  if (videoUrl.length > MAX_URL) {
    errors.videoUrl = `视频链接不能超过 ${MAX_URL} 个字符`
  } else if (videoUrl && !isAllowedUrl(videoUrl)) {
    errors.videoUrl = '视频链接需以 http(s):// 或 / 开头'
  }

  const coverUrl = form.coverUrl.trim()
  if (coverUrl.length > MAX_URL) {
    errors.coverUrl = `封面链接不能超过 ${MAX_URL} 个字符`
  } else if (coverUrl && !isAllowedUrl(coverUrl)) {
    errors.coverUrl = '封面链接需以 http(s):// 或 / 开头'
  }

  return (
    !errors.title &&
    !errors.category &&
    !errors.summary &&
    !errors.content &&
    !errors.videoUrl &&
    !errors.coverUrl
  )
}

/* ---------------- 视频上传 ---------------- */
function triggerVideoPick() {
  if (videoUploading.value) return
  if (videoInputRef.value) videoInputRef.value.click()
}

function validateVideoFile(file) {
  const ext = extOf(file.name)
  const typeOk = VIDEO_TYPES.includes(file.type)
  const extOk = VIDEO_EXTS.includes(ext)
  if (!typeOk && !extOk) {
    showToast('仅支持 MP4、WebM、OGG、MOV 格式的视频', 'error')
    return false
  }
  if (file.size > MAX_VIDEO_SIZE) {
    showToast(`视频大小不能超过 200MB（当前 ${formatFileSize(file.size)}）`, 'error')
    return false
  }
  if (file.size === 0) {
    showToast('选择的视频文件为空，请重新选择', 'error')
    return false
  }
  return true
}

async function handleVideoFile(file) {
  if (!validateVideoFile(file)) return
  errors.videoUrl = ''
  if (videoController) {
    try {
      videoController.abort()
    } catch (e) {
      // 忽略
    }
  }
  videoController = new AbortController()
  videoUploading.value = true
  videoProgress.value = 0
  videoFileName.value = file.name
  try {
    const data = await uploadApi.upload(
      file,
      'video',
      (percent) => {
        videoProgress.value = percent
      },
      videoController.signal
    )
    if (!data || !data.url) {
      throw new Error('上传返回数据异常，请重试')
    }
    form.videoUrl = data.url
    showToast('视频上传成功', 'success')
  } catch (error) {
    if (error && (error.isCanceled || error.code === 'ERR_CANCELED' || error.name === 'CanceledError')) {
      showToast('已取消视频上传', 'info')
    } else if (error) {
      showToast(error.message || '视频上传失败，请稍后重试', 'error')
    }
  } finally {
    videoUploading.value = false
    videoProgress.value = 0
    videoFileName.value = ''
    videoController = null
  }
}

function onVideoChange(event) {
  const input = event.target
  const file = input.files && input.files[0]
  input.value = ''
  if (file) handleVideoFile(file)
}

function cancelVideoUpload() {
  if (videoController) {
    try {
      videoController.abort()
    } catch (e) {
      // 忽略
    }
  }
}

function removeVideo() {
  form.videoUrl = ''
  errors.videoUrl = ''
}

/* ---------------- 封面上传 ---------------- */
function triggerCoverPick() {
  if (coverUploading.value) return
  if (coverInputRef.value) coverInputRef.value.click()
}

function validateCoverFile(file) {
  const ext = extOf(file.name)
  const typeOk = IMAGE_TYPES.includes(file.type)
  const extOk = IMAGE_EXTS.includes(ext)
  if (!typeOk && !extOk) {
    showToast('封面仅支持 JPG、PNG、GIF、WebP 格式的图片', 'error')
    return false
  }
  if (file.size > MAX_IMAGE_SIZE) {
    showToast(`封面图片大小不能超过 5MB（当前 ${formatFileSize(file.size)}）`, 'error')
    return false
  }
  if (file.size === 0) {
    showToast('选择的图片文件为空，请重新选择', 'error')
    return false
  }
  return true
}

async function handleCoverFile(file) {
  if (!validateCoverFile(file)) return
  errors.coverUrl = ''
  if (coverController) {
    try {
      coverController.abort()
    } catch (e) {
      // 忽略
    }
  }
  coverController = new AbortController()
  coverUploading.value = true
  coverProgress.value = 0
  coverFileName.value = file.name
  try {
    const data = await uploadApi.upload(
      file,
      'image',
      (percent) => {
        coverProgress.value = percent
      },
      coverController.signal
    )
    if (!data || !data.url) {
      throw new Error('上传返回数据异常，请重试')
    }
    form.coverUrl = data.url
    showToast('封面图片上传成功', 'success')
  } catch (error) {
    if (error && (error.isCanceled || error.code === 'ERR_CANCELED' || error.name === 'CanceledError')) {
      showToast('已取消封面上传', 'info')
    } else if (error) {
      showToast(error.message || '封面图片上传失败，请稍后重试', 'error')
    }
  } finally {
    coverUploading.value = false
    coverProgress.value = 0
    coverFileName.value = ''
    coverController = null
  }
}

function onCoverChange(event) {
  const input = event.target
  const file = input.files && input.files[0]
  input.value = ''
  if (file) handleCoverFile(file)
}

function cancelCoverUpload() {
  if (coverController) {
    try {
      coverController.abort()
    } catch (e) {
      // 忽略
    }
  }
}

function removeCover() {
  form.coverUrl = ''
  errors.coverUrl = ''
}

/* ---------------- 提交 ---------------- */
async function handleSubmit() {
  if (submitting.value) return
  if (!validate()) {
    errors.form = '请先修正表单中标红的问题'
    return
  }
  submitting.value = true
  errors.form = ''
  const payload = {
    title: form.title.trim(),
    category: form.category,
    content: form.content,
    summary: form.summary.trim(),
    videoUrl: form.videoUrl.trim(),
    coverUrl: form.coverUrl.trim(),
  }
  try {
    const data = isEdit.value
      ? await postApi.update(postId.value, payload)
      : await postApi.create(payload)
    saved = true
    showToast(isEdit.value ? '修改已保存' : '帖子发布成功', 'success')
    const targetId = data && data.id != null ? data.id : postId.value
    router.replace(`/post/${targetId}`)
  } catch (error) {
    const message = (error && error.message) || (isEdit.value ? '保存失败，请稍后重试' : '发布失败，请稍后重试')
    errors.form = message
    showToast(message, 'error')
  } finally {
    submitting.value = false
  }
}

/* ---------------- 取消 / 返回 ---------------- */
function confirmLeave() {
  if (!isDirty()) return true
  return window.confirm('当前内容尚未保存，确定要离开吗？')
}

function handleCancel() {
  if (submitting.value) return
  if (!confirmLeave()) return
  if (isEdit.value) {
    router.push(`/post/${postId.value}`)
  } else {
    router.push('/')
  }
}

onMounted(() => {
  window.addEventListener('beforeunload', onBeforeUnload)
  loadCategories()
  if (isEdit.value) {
    loadPost()
  } else {
    initialSnapshot = snapshot()
    loading.value = false
  }
})

onBeforeUnmount(() => {
  window.removeEventListener('beforeunload', onBeforeUnload)
  if (videoController) {
    try {
      videoController.abort()
    } catch (e) {
      // 忽略
    }
  }
  if (coverController) {
    try {
      coverController.abort()
    } catch (e) {
      // 忽略
    }
  }
})
</script>

<template>
  <div class="editor-page container">
    <div class="editor-head">
      <div>
        <span class="editor-eyebrow">
          <AppIcon :name="isEdit ? 'edit' : 'sparkles'" :size="14" />
          {{ isEdit ? '编辑分享' : '知识分享' }}
        </span>
        <h1 class="editor-title">{{ isEdit ? '编辑帖子' : '发布新帖子' }}</h1>
        <p class="editor-subtitle">
          {{ isEdit ? '修改完成后保存，帖子会立即更新展示。' : '把你的经验与思考写下来，分享给更多正在学习的人。' }}
        </p>
      </div>
    </div>

    <!-- 加载编辑数据 -->
    <div v-if="loading" class="state-box card editor-state">
      <span class="spinner spinner-lg"></span>
      <h3>正在加载帖子内容…</h3>
      <p>请稍候，马上就好</p>
    </div>

    <!-- 帖子不存在 -->
    <div v-else-if="notFound" class="state-box card editor-state">
      <span class="state-emoji">🕳️</span>
      <h3>帖子不存在或已被删除</h3>
      <p>无法编辑这篇帖子，它可能已经被作者删除了。</p>
      <div class="state-actions">
        <RouterLink to="/" class="btn btn-primary">返回首页</RouterLink>
      </div>
    </div>

    <!-- 无权限 -->
    <div v-else-if="forbidden" class="state-box card editor-state">
      <span class="state-emoji">🔒</span>
      <h3>你没有权限编辑这篇帖子</h3>
      <p>只有帖子的作者本人才能编辑内容。</p>
      <div class="state-actions">
        <RouterLink :to="`/post/${postId}`" class="btn btn-primary">查看帖子</RouterLink>
        <RouterLink to="/" class="btn btn-outline">返回首页</RouterLink>
      </div>
    </div>

    <!-- 加载失败 -->
    <div v-else-if="loadError" class="state-box card editor-state">
      <span class="state-emoji">😵</span>
      <h3>内容加载失败</h3>
      <p>{{ loadError }}</p>
      <div class="state-actions">
        <button type="button" class="btn btn-primary" @click="retryLoad">重新加载</button>
        <RouterLink to="/" class="btn btn-outline">返回首页</RouterLink>
      </div>
    </div>

    <!-- 编辑表单 -->
    <form v-else class="editor-form" novalidate @submit.prevent="handleSubmit">
      <!-- 基本信息 -->
      <section class="card editor-section">
        <h2 class="section-title">
          <span class="section-num">01</span>
          基本信息
        </h2>

        <div class="field">
          <label class="field-label" for="post-title">
            标题
            <span class="required" aria-hidden="true">*</span>
            <span class="field-count" :class="{ near: form.title.length >= MAX_TITLE * 0.9 }">
              {{ form.title.length }}/{{ MAX_TITLE }}
            </span>
          </label>
          <input
            id="post-title"
            v-model="form.title"
            type="text"
            class="input input-lg"
            :class="{ invalid: errors.title }"
            placeholder="一句话概括你的分享，例如：Vue 3 组合式 API 实战笔记"
            :maxlength="MAX_TITLE"
            :disabled="submitting"
            @input="errors.title = ''"
          />
          <span v-if="errors.title" class="field-error">{{ errors.title }}</span>
        </div>

        <div class="field-row">
          <div class="field">
            <label class="field-label" for="post-category">
              分类
              <span class="required" aria-hidden="true">*</span>
            </label>
            <select
              id="post-category"
              v-model="form.category"
              class="select"
              :class="{ invalid: errors.category }"
              :disabled="submitting"
              @change="errors.category = ''"
            >
              <option value="" disabled>
                {{ categoryState.loading ? '正在加载分类…' : '请选择帖子分类' }}
              </option>
              <option v-for="item in categoryOptions" :key="item.name" :value="item.name">
                {{ item.emoji }} {{ item.name }}
              </option>
            </select>
            <span v-if="errors.category" class="field-error">{{ errors.category }}</span>
            <span v-else-if="categoryState.error" class="category-load-error" role="alert">
              {{ categoryState.error }}
              <button type="button" :disabled="categoryState.loading" @click="loadCategories">
                {{ categoryState.loading ? '重新加载中…' : '重新加载分类' }}
              </button>
            </span>
            <span v-else class="field-hint">选择最贴近内容主题的领域，让更多人看到它</span>
          </div>

          <div class="field">
            <label class="field-label" for="post-summary">
              摘要
              <span class="optional">可选</span>
              <span class="field-count" :class="{ near: form.summary.length >= MAX_SUMMARY * 0.9 }">
                {{ form.summary.length }}/{{ MAX_SUMMARY }}
              </span>
            </label>
            <textarea
              id="post-summary"
              v-model="form.summary"
              class="textarea summary-textarea"
              :class="{ invalid: errors.summary }"
              rows="3"
              placeholder="用一两句话介绍这篇分享的亮点，展示在帖子卡片上"
              :maxlength="MAX_SUMMARY"
              :disabled="submitting"
              @input="errors.summary = ''"
            ></textarea>
            <span v-if="errors.summary" class="field-error">{{ errors.summary }}</span>
          </div>
        </div>
      </section>

      <!-- 正文 -->
      <section class="card editor-section">
        <h2 class="section-title">
          <span class="section-num">02</span>
          正文内容
          <span class="field-count content-count" :class="{ near: form.content.length >= MAX_CONTENT * 0.9 }">
            {{ form.content.length }}/{{ MAX_CONTENT }}
          </span>
        </h2>
        <textarea
          id="post-content"
          v-model="form.content"
          class="textarea content-textarea"
          :class="{ invalid: errors.content }"
          rows="16"
          placeholder="在这里写下你的正文内容……&#10;&#10;支持换行排版，正文会按你输入的原样展示。"
          :maxlength="MAX_CONTENT"
          :disabled="submitting"
          aria-label="正文内容"
          @input="errors.content = ''"
        ></textarea>
        <div class="content-foot">
          <span v-if="errors.content" class="field-error">{{ errors.content }}</span>
          <span v-else class="field-hint">
            <AppIcon name="info" :size="13" />
            换行与空格会被完整保留，可以直接粘贴代码片段与笔记
          </span>
        </div>
      </section>

      <!-- 多媒体 -->
      <section class="card editor-section">
        <h2 class="section-title">
          <span class="section-num">03</span>
          多媒体
          <span class="section-optional">可选 · 图文与视频让分享更生动</span>
        </h2>

        <div class="media-grid">
          <!-- 视频 -->
          <div class="media-block">
            <div class="media-block-head">
              <span class="media-label">
                <AppIcon name="video" :size="16" />
                视频
              </span>
              <button
                v-if="form.videoUrl && !videoUploading"
                type="button"
                class="text-btn danger"
                @click="removeVideo"
              >
                <AppIcon name="trash" :size="13" />
                <span>移除视频</span>
              </button>
            </div>

            <input
              ref="videoInputRef"
              type="file"
              class="sr-only"
              :accept="VIDEO_ACCEPT"
              aria-label="选择要上传的视频"
              @change="onVideoChange"
            />

            <!-- 上传进度 -->
            <div v-if="videoUploading" class="upload-progress">
              <div class="upload-progress-head">
                <span class="upload-name" :title="videoFileName">{{ videoFileName || '视频上传中…' }}</span>
                <span class="upload-percent">
                  {{ videoProgress >= 0 ? `${videoProgress}%` : '上传中…' }}
                </span>
              </div>
              <div class="progress-track" role="progressbar" :aria-valuenow="videoProgress >= 0 ? videoProgress : undefined" aria-valuemin="0" aria-valuemax="100">
                <div
                  class="progress-bar"
                  :class="{ indeterminate: videoProgress < 0 }"
                  :style="{ width: videoProgress >= 0 ? `${videoProgress}%` : '100%' }"
                ></div>
              </div>
              <div class="upload-progress-foot">
                <span class="field-hint">上传完成后会自动填入视频地址</span>
                <button type="button" class="text-btn danger" @click="cancelVideoUpload">取消上传</button>
              </div>
            </div>

            <!-- 视频预览 -->
            <div v-else-if="form.videoUrl" class="media-preview">
              <div v-if="videoPreviewError" class="preview-error">
                <span aria-hidden="true">🎬</span>
                <span>视频无法预览，请检查链接是否有效</span>
              </div>
              <video
                v-else
                class="video-preview"
                :src="form.videoUrl"
                :poster="form.coverUrl || undefined"
                controls
                preload="metadata"
                playsinline
                @error="videoPreviewError = true"
              >
                你的浏览器不支持视频播放。
              </video>
            </div>

            <button
              v-if="!videoUploading"
              type="button"
              class="btn btn-outline btn-sm upload-btn"
              :disabled="submitting"
              @click="triggerVideoPick"
            >
              <AppIcon name="upload" :size="15" />
              <span>{{ form.videoUrl ? '重新上传视频' : '上传视频文件' }}</span>
            </button>
            <span class="field-hint upload-hint">支持 MP4 / WebM / OGG / MOV，单个视频不超过 200MB</span>

            <div class="field url-field">
              <label class="field-label" for="post-video-url">或粘贴视频链接</label>
              <input
                id="post-video-url"
                v-model="form.videoUrl"
                type="url"
                class="input"
                :class="{ invalid: errors.videoUrl }"
                placeholder="https://… 或上传后自动填入的站内地址"
                :maxlength="MAX_URL"
                :disabled="submitting || videoUploading"
                @input="errors.videoUrl = ''"
              />
              <span v-if="errors.videoUrl" class="field-error">{{ errors.videoUrl }}</span>
            </div>
          </div>

          <!-- 封面 -->
          <div class="media-block">
            <div class="media-block-head">
              <span class="media-label">
                <AppIcon name="image" :size="16" />
                封面图
              </span>
              <button
                v-if="form.coverUrl && !coverUploading"
                type="button"
                class="text-btn danger"
                @click="removeCover"
              >
                <AppIcon name="trash" :size="13" />
                <span>移除封面</span>
              </button>
            </div>

            <input
              ref="coverInputRef"
              type="file"
              class="sr-only"
              :accept="IMAGE_ACCEPT"
              aria-label="选择要上传的封面图片"
              @change="onCoverChange"
            />

            <!-- 上传进度 -->
            <div v-if="coverUploading" class="upload-progress">
              <div class="upload-progress-head">
                <span class="upload-name" :title="coverFileName">{{ coverFileName || '封面上传中…' }}</span>
                <span class="upload-percent">
                  {{ coverProgress >= 0 ? `${coverProgress}%` : '上传中…' }}
                </span>
              </div>
              <div class="progress-track" role="progressbar" :aria-valuenow="coverProgress >= 0 ? coverProgress : undefined" aria-valuemin="0" aria-valuemax="100">
                <div
                  class="progress-bar"
                  :class="{ indeterminate: coverProgress < 0 }"
                  :style="{ width: coverProgress >= 0 ? `${coverProgress}%` : '100%' }"
                ></div>
              </div>
              <div class="upload-progress-foot">
                <span class="field-hint">上传完成后会自动填入封面地址</span>
                <button type="button" class="text-btn danger" @click="cancelCoverUpload">取消上传</button>
              </div>
            </div>

            <!-- 封面预览 -->
            <div v-else-if="form.coverUrl" class="media-preview">
              <div v-if="coverPreviewError" class="preview-error">
                <span aria-hidden="true">🖼️</span>
                <span>封面图片无法加载，请检查链接是否有效</span>
              </div>
              <img
                v-else
                class="cover-preview"
                :src="form.coverUrl"
                alt="封面预览"
                @error="coverPreviewError = true"
              />
            </div>

            <button
              v-if="!coverUploading"
              type="button"
              class="btn btn-outline btn-sm upload-btn"
              :disabled="submitting"
              @click="triggerCoverPick"
            >
              <AppIcon name="upload" :size="15" />
              <span>{{ form.coverUrl ? '重新上传封面' : '上传封面图片' }}</span>
            </button>
            <span class="field-hint upload-hint">支持 JPG / PNG / GIF / WebP，不超过 5MB；不设置封面时使用分类渐变封面</span>

            <div class="field url-field">
              <label class="field-label" for="post-cover-url">或粘贴封面链接</label>
              <input
                id="post-cover-url"
                v-model="form.coverUrl"
                type="url"
                class="input"
                :class="{ invalid: errors.coverUrl }"
                placeholder="https://… 或上传后自动填入的站内地址"
                :maxlength="MAX_URL"
                :disabled="submitting || coverUploading"
                @input="errors.coverUrl = ''"
              />
              <span v-if="errors.coverUrl" class="field-error">{{ errors.coverUrl }}</span>
            </div>
          </div>
        </div>
      </section>

      <Transition name="fade">
        <div v-if="errors.form" class="form-error" role="alert">
          <AppIcon name="alert-circle" :size="16" />
          <span>{{ errors.form }}</span>
        </div>
      </Transition>

      <!-- 操作栏 -->
      <div class="editor-actions">
        <span class="actions-tip">
          <AppIcon name="sparkles" :size="14" />
          {{ isEdit ? '保存后立即生效' : '发布后所有人都能看到你的分享' }}
        </span>
        <div class="actions-buttons">
          <button type="button" class="btn btn-outline" :disabled="submitting" @click="handleCancel">
            取消
          </button>
          <button type="submit" class="btn btn-primary" :disabled="submitting">
            <span v-if="submitting" class="spinner"></span>
            <AppIcon v-else :name="isEdit ? 'check' : 'send'" :size="16" />
            <span>{{ submitting ? (isEdit ? '保存中…' : '发布中…') : isEdit ? '保存修改' : '发布帖子' }}</span>
          </button>
        </div>
      </div>
    </form>
  </div>
</template>

<style scoped>
.editor-page {
  max-width: 940px;
  padding-top: 26px;
  padding-bottom: 30px;
}

.editor-head {
  margin-bottom: 18px;
}

.editor-eyebrow {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 4px 11px;
  border-radius: 999px;
  background: var(--color-primary-soft);
  color: var(--color-primary-dark);
  font-size: 0.76rem;
  font-weight: 700;
  letter-spacing: 0.03em;
}

.editor-title {
  margin-top: 10px;
  font-size: clamp(1.5rem, 3.2vw, 1.95rem);
  font-weight: 800;
  letter-spacing: 0.01em;
}

.editor-subtitle {
  margin-top: 6px;
  color: var(--color-text-secondary);
  font-size: 0.9rem;
  line-height: 1.7;
}

.editor-state {
  margin-top: 10px;
}

.editor-form {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.editor-section {
  display: flex;
  flex-direction: column;
  gap: 18px;
  padding: 24px 28px 26px;
}

.section-title {
  display: flex;
  align-items: center;
  gap: 9px;
  font-size: 1.03rem;
  font-weight: 800;
}

.section-num {
  display: inline-grid;
  place-items: center;
  width: 28px;
  height: 28px;
  border-radius: 9px;
  background: var(--gradient-brand);
  color: #fff;
  font-size: 0.72rem;
  font-weight: 800;
  letter-spacing: 0.02em;
  box-shadow: 0 5px 12px rgba(79, 70, 229, 0.25);
}

.section-optional {
  margin-left: auto;
  color: var(--color-text-muted);
  font-size: 0.76rem;
  font-weight: 400;
}

.field-row {
  display: grid;
  grid-template-columns: minmax(0, 0.85fr) minmax(0, 1.15fr);
  gap: 18px;
  align-items: start;
}

.summary-textarea {
  min-height: 96px;
}

.content-count {
  margin-left: auto;
  font-size: 0.76rem;
}

.field-count.near {
  color: #d97706;
  font-weight: 600;
}

.content-textarea {
  min-height: 360px;
  padding: 16px 18px;
  font-size: 0.96rem;
  line-height: 1.85;
  border-radius: 14px;
}

.content-foot {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-top: -8px;
}

.content-foot .field-hint {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

/* ---------------- 多媒体 ---------------- */
.media-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 18px;
  align-items: start;
}

.media-block {
  display: flex;
  flex-direction: column;
  gap: 10px;
  min-width: 0;
  padding: 16px;
  border: 1px dashed #cbd5e1;
  border-radius: 16px;
  background: linear-gradient(180deg, #fbfcff 0%, #f8fafc 100%);
}

.media-block-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  min-height: 26px;
}

.media-label {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--color-text);
  font-size: 0.9rem;
  font-weight: 700;
}

.upload-btn {
  align-self: flex-start;
}

.upload-hint {
  font-size: 0.76rem;
  line-height: 1.65;
}

.url-field {
  margin-top: 4px;
  gap: 6px;
}

.url-field .field-label {
  font-size: 0.79rem;
  font-weight: 600;
  color: var(--color-text-secondary);
}

.url-field .input {
  padding: 9px 12px;
  font-size: 0.84rem;
  border-radius: 10px;
}

.media-preview {
  overflow: hidden;
  border-radius: 13px;
  background: #0f172a;
  box-shadow: var(--shadow-sm);
}

.video-preview {
  display: block;
  width: 100%;
  max-height: 240px;
  background: #000;
  outline: none;
}

.cover-preview {
  display: block;
  width: 100%;
  max-height: 220px;
  object-fit: cover;
  background: #e2e8f0;
}

.preview-error {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 6px;
  min-height: 120px;
  padding: 16px;
  background: #f8fafc;
  color: var(--color-text-secondary);
  font-size: 0.8rem;
  text-align: center;
}

.preview-error span:first-child {
  font-size: 1.6rem;
}

/* ---------------- 上传进度 ---------------- */
.upload-progress {
  display: flex;
  flex-direction: column;
  gap: 7px;
  padding: 11px 12px;
  border: 1px solid #dbe2ff;
  border-radius: 12px;
  background: #fff;
}

.upload-progress-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  font-size: 0.8rem;
}

.upload-name {
  overflow: hidden;
  min-width: 0;
  color: var(--color-text);
  font-weight: 600;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.upload-percent {
  flex-shrink: 0;
  color: var(--color-primary-dark);
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}

.progress-track {
  position: relative;
  height: 8px;
  overflow: hidden;
  border-radius: 999px;
  background: #e8edf7;
}

.progress-bar {
  height: 100%;
  border-radius: inherit;
  background: var(--gradient-brand);
  transition: width 0.2s ease;
}

.progress-bar.indeterminate {
  background-image: linear-gradient(
    110deg,
    #6366f1 20%,
    #a855f7 40%,
    #6366f1 60%
  );
  background-size: 200% 100%;
  animation: upload-stripes 1.2s linear infinite;
}

@keyframes upload-stripes {
  from {
    background-position: 200% 0;
  }
  to {
    background-position: -200% 0;
  }
}

.upload-progress-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.upload-progress-foot .field-hint {
  font-size: 0.72rem;
}

/* ---------------- 提交 ---------------- */
.form-error {
  display: flex;
  align-items: flex-start;
  gap: 7px;
  padding: 11px 14px;
  border: 1px solid #fecaca;
  border-radius: 13px;
  background: #fff5f5;
  color: #dc2626;
  font-size: 0.86rem;
  font-weight: 500;
  line-height: 1.55;
}

.editor-actions {
  position: sticky;
  bottom: 14px;
  z-index: 10;
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px;
  padding: 12px 16px;
  border: 1px solid rgba(226, 232, 240, 0.9);
  border-radius: 18px;
  background: rgba(255, 255, 255, 0.9);
  box-shadow: var(--shadow-md);
  backdrop-filter: blur(14px);
  -webkit-backdrop-filter: blur(14px);
}

.actions-tip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  color: var(--color-text-muted);
  font-size: 0.8rem;
}

.actions-buttons {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-left: auto;
}

.actions-buttons .btn {
  min-width: 96px;
}

.fade-enter-active,
.fade-leave-active {
  transition: opacity 0.18s ease;
}

.fade-enter-from,
.fade-leave-to {
  opacity: 0;
}

@media (max-width: 820px) {
  .field-row,
  .media-grid {
    grid-template-columns: minmax(0, 1fr);
  }

  .editor-section {
    padding: 20px 18px 22px;
  }

  .content-textarea {
    min-height: 300px;
    padding: 13px 14px;
  }
}

@media (max-width: 560px) {
  .editor-page {
    padding-top: 16px;
  }

  .section-optional {
    display: none;
  }

  .editor-actions {
    position: static;
    padding: 12px;
  }

  .actions-tip {
    display: none;
  }

  .actions-buttons {
    width: 100%;
  }

  .actions-buttons .btn {
    flex: 1;
  }
}

.category-load-error {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  color: #b45309;
  font-size: 0.79rem;
  line-height: 1.6;
}

.category-load-error button {
  border: none;
  padding: 0;
  background: transparent;
  color: var(--color-primary);
  font: inherit;
  font-weight: 700;
  text-decoration: underline;
  text-underline-offset: 3px;
}

.category-load-error button:disabled {
  opacity: 0.6;
}
</style>
