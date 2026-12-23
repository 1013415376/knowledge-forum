<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute, useRouter } from 'vue-router'
import AppIcon from '../components/AppIcon.vue'
import MarkdownEditor from '../components/MarkdownEditor.vue'
import { draftApi, postApi, uploadApi } from '../api'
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

// 内容变更后静置 25 秒再自动保存草稿，避免每个按键都发请求
const DRAFT_AUTOSAVE_DELAY = 25 * 1000

const route = useRoute()
const router = useRouter()

const isEdit = computed(() => Boolean(route.params.id))
const postId = computed(() => String(route.params.id || ''))

/**
 * /editor 与 /editor/:id 共用同一个组件实例：仅 query（?draft=）或 params 变化时
 * 组件不会重新挂载，所以用「编辑目标 id + 草稿 id」标识当前表单对应的数据源。
 * 草稿首次保存后地址栏会补上 ?draft=新 id，那属于当前目标自身的同步，不应重新加载。
 */
function draftQueryOf(target) {
  return target && typeof target.query.draft === 'string' ? target.query.draft.trim() : ''
}

function editorKey(editId, draft) {
  return `${editId || ''}|${draft || ''}`
}

function editorKeyOf(target) {
  return editorKey(target && target.params && target.params.id, draftQueryOf(target))
}

const routeKey = computed(() => editorKeyOf(route))

/* ---------------- 页面状态 ---------------- */
const loading = ref(true)
const submitting = ref(false)
const notFound = ref(false)
const forbidden = ref(false)
const loadError = ref('')
// 草稿不存在/已删除（404）单独标记，用于给出“新建空白帖子”的出口
const draftUnavailable = ref(false)

/* ---------------- 表单 ---------------- */
const form = reactive({
  title: '',
  category: '',
  summary: '',
  content: '',
  videoUrl: '',
  coverUrl: '',
  // 后端只接受 PLAIN | MARKDOWN；新建默认 MARKDOWN，编辑旧帖缺省按 PLAIN 处理
  contentFormat: 'MARKDOWN',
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

const isPlainText = computed(() => form.contentFormat === 'PLAIN')

const contentPlaceholder = computed(() =>
  isPlainText.value
    ? '在这里写下正文内容……\n\n纯文本会按原样保留换行与空格。'
    : '在这里用 Markdown 写下正文内容……\n\n支持 # 标题、列表、引用、表格与代码块，也可以点击工具栏或直接上传图片。'
)

const categoryOptions = computed(() => {
  const list = registeredCategories.value.map((item) => ({ name: item.name, emoji: item.emoji }))
  // 编辑旧帖或恢复草稿时若分类已不在注册表中，仍显示原值并交由后端做最终校验。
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
let videoUploadSeq = 0

const coverUploading = ref(false)
const coverProgress = ref(0)
const coverFileName = ref('')
const coverPreviewError = ref(false)
let coverController = null
let coverUploadSeq = 0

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

/* ---------------- 未保存提醒 / 草稿状态 ---------------- */
let initialSnapshot = ''
let saved = false
// 发布成功后置 true：在途的草稿保存返回时据此清理自己，不再把页面标记为有草稿
let published = false
let hydrating = false
let unmounted = false

const draftId = ref('')
const draftSaving = ref(false)
const draftDirty = ref(false)
const draftSavedAt = ref(0)

// 只认最近一次成功落库（或刚加载完）的表单快照，用它判断草稿是否有未保存的修改
let draftBaseline = ''
let draftTimer = null
let draftSavePromise = null

// 当前表单实际对应的路由目标；与 routeKey 相等说明只是同一目标的内部同步（如补 ?draft=）
let activeRouteKey = ''
// 每次按路由目标重新初始化都会自增：在途的加载、草稿保存、上传据此判断自己是否已过期
let initSeq = 0
// 已确认要离开或切到别的目标：此期间旧草稿保存成功不得再 replace 地址栏，否则会抢走用户的外部导航
let suppressDraftQuerySync = false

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

/* ---------------- 草稿 ---------------- */
function hasDraftContent() {
  return Boolean(
    form.title.trim() ||
      form.summary.trim() ||
      form.content.trim() ||
      form.category.trim() ||
      form.videoUrl.trim() ||
      form.coverUrl.trim()
  )
}

function clearDraftTimer() {
  if (draftTimer) {
    clearTimeout(draftTimer)
    draftTimer = null
  }
}

function scheduleDraftTimer() {
  clearDraftTimer()
  if (isEdit.value || published) return
  // 空白的新建表单不自动创建草稿，避免个人中心堆满空草稿
  if (!draftId.value && !hasDraftContent()) return
  draftTimer = setTimeout(() => {
    draftTimer = null
    saveDraft({ auto: true })
  }, DRAFT_AUTOSAVE_DELAY)
}

/**
 * 草稿接口的字段契约：contentFormat 只能是 MARKDOWN / PLAIN，不能传空串；
 * 其余文本字段原样提交，后端负责 trim（content 保持原样）。
 */
function draftPayload() {
  return {
    title: form.title,
    summary: form.summary,
    content: form.content,
    category: form.category,
    videoUrl: form.videoUrl,
    coverUrl: form.coverUrl,
    contentFormat: form.contentFormat === 'PLAIN' ? 'PLAIN' : 'MARKDOWN',
  }
}

// 新建草稿成功后把 id 写进地址栏，刷新/复制链接后仍能打开同一条草稿；不丢其他 query
function syncDraftQuery(id) {
  if (unmounted || isEdit.value || suppressDraftQuerySync) return
  if (draftQueryOf(route) === String(id)) return
  router
    .replace({
      path: route.path,
      query: { ...route.query, draft: String(id) },
      hash: route.hash,
    })
    .catch(() => {})
}

/**
 * 保存草稿（手动 / 自动 / 离开前共用）。
 * - 有 draftId 走 PUT，没有则 POST 创建后回填 draftId 和地址栏；
 * - 同一时刻只允许一个保存请求（draftSavePromise），重复点击复用同一个 Promise；
 * - 保存期间用户继续输入时，完成后仍标记为 dirty 并重新排定时器，不丢新改动；
 * - 草稿保存只是保存进度，绝不把 saved 置为 true，正式发布仍必须通过 validate()。
 */
function saveDraft({ auto = false } = {}) {
  if (isEdit.value || published) return Promise.resolve(false)
  if (draftSavePromise) return draftSavePromise
  if (!draftId.value && !hasDraftContent()) {
    if (!auto) showToast('先填写一些内容，再保存草稿吧', 'info')
    return Promise.resolve(false)
  }
  clearDraftTimer()

  // 记下发起时的页面目标：若等待期间目标已被切走，旧响应不得再改写新表单的草稿状态
  const epoch = initSeq
  const payload = draftPayload()
  const payloadSnapshot = snapshot()
  const existingId = draftId.value
  draftSaving.value = true

  const run = (async () => {
    try {
      let result = null
      if (existingId) {
        try {
          result = await draftApi.update(existingId, payload)
        } catch (error) {
          if (error && error.status === 404) {
            // 草稿可能在别处被删除：回退为新建，避免本地一直保存失败
            if (draftId.value === existingId) draftId.value = ''
            result = await draftApi.create(payload)
          } else {
            throw error
          }
        }
      } else {
        result = await draftApi.create(payload)
      }

      const newId = result && result.id != null ? String(result.id) : existingId || draftId.value

      if (published.value) {
        // 发布成功之后才返回的保存请求：清理它刚生成/更新的草稿，别在个人中心留下已发布内容
        if (newId) draftApi.remove(newId).catch(() => {})
        return false
      }
      // 目标已切走：草稿留在服务器（属于旧目标），但不再触碰新目标的 draftId / 提示 / dirty 状态
      if (epoch !== initSeq) return false

      if (newId) {
        draftId.value = newId
        // 提前把表单归属到「带新草稿 id 的地址」：紧随其后的 replace 会触发 beforeRouteUpdate 与 watch，
        // 它们据此识别为内部同步，不弹确认、不重新加载表单
        activeRouteKey = editorKey('', newId)
        syncDraftQuery(newId)
      }
      draftSavedAt.value = Date.now()

      if (snapshot() === payloadSnapshot) {
        draftBaseline = payloadSnapshot
        draftDirty.value = false
        // 草稿已落库，离开时不再提醒“未保存”；此时并未发布，和发布成功的 saved 标志无关
        if (!saved) initialSnapshot = payloadSnapshot
      } else {
        draftDirty.value = true
        scheduleDraftTimer()
      }
      if (!auto) showToast('草稿已保存', 'success')
      return true
    } catch (error) {
      const message = (error && error.message) || '草稿保存失败，请稍后重试'
      // 401 由 http 拦截器统一处理并跳登录，不再重复提示
      if (!(error && error.status === 401)) showToast(message, 'error')
      return false
    }
  })()

  draftSavePromise = run
  const settle = () => {
    // 身份比较防止旧请求结束时误清新请求的状态
    if (draftSavePromise === run) {
      draftSavePromise = null
      draftSaving.value = false
    }
  }
  run.then(settle, settle)
  return run
}

async function handleSaveDraft() {
  if (isEdit.value || submitting.value || published) return
  await saveDraft({ auto: false })
}

/**
 * 离开页面前把尚未落库的草稿改动补存掉（手动保存过或刚加载完的不会重复发请求）。
 * 保存失败不阻塞离开：saveDraft 已 toast，用户此前也已被提示未保存。
 */
async function flushDraftOnLeave() {
  if (isEdit.value || published) return
  clearDraftTimer()
  if (!draftDirty.value && !draftSavePromise) return
  if (!draftId.value && !hasDraftContent()) return
  try {
    const ok = await saveDraft({ auto: true })
    // 首次保存期间若又有新改动，补存一次；仍失败则不再重试，交给调用方继续离开
    if (ok && draftDirty.value) await saveDraft({ auto: true })
  } catch (e) {
    // saveDraft 内部已处理错误提示
  }
}

const draftStatusText = computed(() => {
  if (draftSaving.value) return '正在保存草稿…'
  if (draftDirty.value) {
    return draftId.value ? '草稿有未保存的修改，稍后将自动保存' : '内容尚未保存为草稿，可点击「保存草稿」'
  }
  if (draftId.value) {
    if (draftSavedAt.value) {
      const time = new Date(draftSavedAt.value)
      const hh = String(time.getHours()).padStart(2, '0')
      const mm = String(time.getMinutes()).padStart(2, '0')
      return `草稿已保存 ${hh}:${mm}`
    }
    return '草稿已保存'
  }
  return '可先保存草稿，之后在「个人中心」继续编辑'
})

// 表单任何变化（输入、上传回填、移除媒体、切换格式）都同步更新草稿状态。
// flush: 'sync' 让批量程序化填充时 hydrating 守卫立即生效，不会被误判为用户修改。
watch(
  form,
  () => {
    if (hydrating || isEdit.value || published) return
    draftDirty.value = snapshot() !== draftBaseline
    if (!draftDirty.value) {
      clearDraftTimer()
      return
    }
    if (!draftId.value && !hasDraftContent()) {
      clearDraftTimer()
      return
    }
    scheduleDraftTimer()
  },
  { flush: 'sync' }
)

function onFormatChange(format) {
  const target = format === 'PLAIN' ? 'PLAIN' : 'MARKDOWN'
  if (form.contentFormat !== target) form.contentFormat = target
  errors.form = ''
  if (target === 'PLAIN' && form.content.trim() && looksLikeMarkdown(form.content)) {
    showToast('已切换为纯文本：原有的 Markdown 标记会按普通文本显示', 'info')
  }
}

function looksLikeMarkdown(text) {
  return /(^|\n)\s*(?:#{1,6}\s|[-*+]\s|\d+\.\s|```|>\s)|\*\*[^*\n]+\*\*|`[^`\n]+`|\[[^\]\n]+\]\([^)\n]+\)/.test(
    text
  )
}

/* ---------------- 数据加载 ---------------- */
async function loadCategories() {
  try {
    await loadCategoryRegistry()
  } catch (e) {
    // 失败状态保存在共享注册表，表单内展示重试入口；不允许使用写死分类绕过后端校验。
  }
}

function resetLoadState() {
  notFound.value = false
  forbidden.value = false
  loadError.value = ''
  draftUnavailable.value = false
}

/**
 * 用接口数据填充表单。defaultFormat 决定 contentFormat 缺省时的语义：
 * 旧帖缺省 → PLAIN（保持原格式，不强行转 Markdown）；草稿缺省 → MARKDOWN（与后端草稿缺省一致）。
 */
function fillForm(data, defaultFormat = 'PLAIN') {
  hydrating = true
  try {
    form.title = data.title || ''
    form.category = data.category || ''
    form.summary = data.summary || ''
    form.content = data.content || ''
    form.videoUrl = data.videoUrl || ''
    form.coverUrl = data.coverUrl || ''
    const format = data.contentFormat
    form.contentFormat = format === 'MARKDOWN' || format === 'PLAIN' ? format : defaultFormat
  } finally {
    hydrating = false
  }
  initialSnapshot = snapshot()
  draftBaseline = initialSnapshot
  draftDirty.value = false
}

// 加载结果只允许落在「发起它的那个目标」上；过期响应（用户已后退/切到别的草稿或帖子）直接丢弃
function isCurrentInit(token, key) {
  return token === initSeq && key === routeKey.value && !unmounted
}

async function loadPost(token, key) {
  try {
    const data = await postApi.detail(postId.value, { silent: true })
    if (!isCurrentInit(token, key)) return
    if (!data) {
      notFound.value = true
      return
    }
    if (!isOwnerOf(data)) {
      forbidden.value = true
      return
    }
    fillForm(data, 'PLAIN')
  } catch (error) {
    if (!isCurrentInit(token, key)) return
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
    if (token === initSeq) loading.value = false
  }
}

async function loadDraft(id, token, key) {
  try {
    const data = await draftApi.get(id)
    if (!isCurrentInit(token, key)) return
    if (!data) {
      draftUnavailable.value = true
      loadError.value = '草稿不存在或已被删除'
      return
    }
    draftId.value = String(data.id != null ? data.id : id)
    fillForm(data, 'MARKDOWN')
    draftSavedAt.value = 0
  } catch (error) {
    if (!isCurrentInit(token, key)) return
    if (error && error.status === 404) {
      draftUnavailable.value = true
      loadError.value = '草稿不存在或已被删除，可能已在其他设备上被清理。'
    } else if (error && error.status === 401) {
      // 拦截器已处理登录跳转
    } else if (error && error.isCanceled) {
      // 请求被取消，无需提示
    } else {
      loadError.value = (error && error.message) || '草稿加载失败，请稍后重试'
    }
  } finally {
    if (token === initSeq) loading.value = false
  }
}

function resetFormErrors() {
  for (const field of Object.keys(errors)) errors[field] = ''
}

/**
 * 按当前路由目标初始化编辑器。首次挂载、加载失败重试、以及同一组件实例内的
 * params/query 切换（前进后退、从一条草稿地址切到另一条、草稿地址与 /editor/:id 互切）都走这里。
 * 调用前若为外部切换，已经过 onBeforeRouteUpdate 的未保存确认与旧草稿补存。
 */
async function initPage() {
  const token = ++initSeq
  const key = routeKey.value
  activeRouteKey = key
  suppressDraftQuerySync = false
  // 目标切换时立刻隐藏旧表单：加载期间旧内容既不应与新地址同屏，也不能被编辑后写进新目标
  loading.value = true

  // 旧目标的状态一律不带到新目标：定时器、提示、草稿 id/基线、发布提交标记
  clearDraftTimer()
  resetFormErrors()
  resetLoadState()
  saved = false
  published = false
  draftId.value = ''
  draftSavedAt.value = 0
  draftDirty.value = false
  draftSaving.value = false
  draftSavePromise = null

  // 在途上传属于旧目标：中止请求并立即清空上传 UI。旧请求收尾时按 controller 身份判断，
  // 不会清掉新目标后来发起的上传；它的响应也会因 initSeq 已变化被丢弃。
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
  videoUploading.value = false
  videoProgress.value = 0
  videoFileName.value = ''
  coverUploading.value = false
  coverProgress.value = 0
  coverFileName.value = ''

  // loading 期间表单不可见也不可编辑：把基线对齐到当前表单，
  // 这样在加载途中再次后退时不会被误判为“有未保存修改”而重复弹确认框。
  initialSnapshot = snapshot()
  draftBaseline = initialSnapshot

  // 编辑已发布帖子优先于草稿：/editor/:id 始终走帖子加载与 update 链路
  if (isEdit.value) {
    await loadPost(token, key)
    return
  }
  const queryDraft = draftQueryOf(route)
  if (queryDraft) {
    await loadDraft(queryDraft, token, key)
    return
  }
  loading.value = true
  fillForm({}, 'MARKDOWN')
  if (token === initSeq) loading.value = false
}

// 同一组件实例内的目标变化（含浏览器前进/后退）。内部同步 ?draft= 时 newKey === activeRouteKey，
// 直接跳过；真正的外部切换此时已通过 onBeforeRouteUpdate，这里按新目标重新加载。
watch(routeKey, (newKey) => {
  if (unmounted || newKey === activeRouteKey) return
  initPage()
})

function retryLoad() {
  initPage()
}

// 草稿打不开时给一个干净的出口：清掉 draft 查询参数并回到空白新建表单（同一路由复用组件）
function startBlankPost() {
  // 作废在途加载/上传；目标改为无草稿的新建地址，后面的 replace 才不会被当成外部切换
  ++initSeq
  clearDraftTimer()
  draftSavePromise = null
  draftSaving.value = false
  saved = false
  published = false
  activeRouteKey = editorKey('', '')
  suppressDraftQuerySync = false
  draftId.value = ''
  draftSavedAt.value = 0
  resetFormErrors()
  resetLoadState()
  fillForm({}, 'MARKDOWN')
  loading.value = false
  const nextQuery = { ...route.query }
  delete nextQuery.draft
  router.replace({ path: route.path, query: nextQuery, hash: route.hash }).catch(() => {})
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

function onContentUpdate() {
  if (errors.content) errors.content = ''
  if (errors.form) errors.form = ''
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
  const controller = new AbortController()
  // 上传只属于发起时的页面目标与这一次选择：切走目标或重新选择文件后，旧进度/旧响应不得回填到表单
  const scope = initSeq
  const seq = ++videoUploadSeq
  const isCurrentUpload = () => scope === initSeq && seq === videoUploadSeq
  videoController = controller
  videoUploading.value = true
  videoProgress.value = 0
  videoFileName.value = file.name
  try {
    const data = await uploadApi.upload(
      file,
      'video',
      (percent) => {
        if (isCurrentUpload() && videoController === controller) videoProgress.value = percent
      },
      controller.signal
    )
    if (!isCurrentUpload()) return
    if (!data || !data.url) {
      throw new Error('上传返回数据异常，请重试')
    }
    form.videoUrl = data.url
    showToast('视频上传成功', 'success')
  } catch (error) {
    // 已被新目标或新的选择取代：旧请求的取消/失败不再弹提示
    if (!isCurrentUpload()) return
    if (error && (error.isCanceled || error.code === 'ERR_CANCELED' || error.name === 'CanceledError')) {
      showToast('已取消视频上传', 'info')
    } else if (error) {
      showToast(error.message || '视频上传失败，请稍后重试', 'error')
    }
  } finally {
    // 身份比较：若新目标已发起另一条上传，旧请求的收尾不能清掉它的上传中状态
    if (videoController === controller) {
      videoUploading.value = false
      videoProgress.value = 0
      videoFileName.value = ''
      videoController = null
    }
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
  const controller = new AbortController()
  // 同视频上传：按页面目标与本次选择做归属校验，避免旧封面上传污染切换后的新表单
  const scope = initSeq
  const seq = ++coverUploadSeq
  const isCurrentUpload = () => scope === initSeq && seq === coverUploadSeq
  coverController = controller
  coverUploading.value = true
  coverProgress.value = 0
  coverFileName.value = file.name
  try {
    const data = await uploadApi.upload(
      file,
      'image',
      (percent) => {
        if (isCurrentUpload() && coverController === controller) coverProgress.value = percent
      },
      controller.signal
    )
    if (!isCurrentUpload()) return
    if (!data || !data.url) {
      throw new Error('上传返回数据异常，请重试')
    }
    form.coverUrl = data.url
    showToast('封面图片上传成功', 'success')
  } catch (error) {
    if (!isCurrentUpload()) return
    if (error && (error.isCanceled || error.code === 'ERR_CANCELED' || error.name === 'CanceledError')) {
      showToast('已取消封面上传', 'info')
    } else if (error) {
      showToast(error.message || '封面图片上传失败，请稍后重试', 'error')
    }
  } finally {
    if (coverController === controller) {
      coverUploading.value = false
      coverProgress.value = 0
      coverFileName.value = ''
      coverController = null
    }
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
  // “保存草稿”不经过 validate；正式发布/保存修改仍然必须全部字段合法
  if (!validate()) {
    errors.form = '请先修正表单中标红的问题'
    return
  }
  submitting.value = true
  errors.form = ''
  clearDraftTimer()
  try {
    // 若草稿正在保存，先等它落地，确保发布成功后能拿到最新 draftId 执行清理
    if (draftSavePromise) {
      try {
        await draftSavePromise
      } catch (e) {
        // 草稿保存失败不影响正式发布
      }
    }

    const payload = {
      title: form.title.trim(),
      category: form.category,
      content: form.content,
      summary: form.summary.trim(),
      videoUrl: form.videoUrl.trim(),
      coverUrl: form.coverUrl.trim(),
      // 必须显式携带：发布接口缺省为 PLAIN（兼容旧客户端），不能让 Markdown 新帖丢失格式
      contentFormat: form.contentFormat === 'PLAIN' ? 'PLAIN' : 'MARKDOWN',
    }

    const data = isEdit.value
      ? await postApi.update(postId.value, payload)
      : await postApi.create(payload)

    saved = true
    published = true
    showToast(isEdit.value ? '修改已保存' : '帖子发布成功', 'success')

    // 发布成功后再尝试删除当前草稿；删除失败只留下一条草稿，不能影响已成功的发布与跳转
    if (!isEdit.value) {
      const draftToRemove = draftId.value
      draftId.value = ''
      if (draftToRemove) draftApi.remove(draftToRemove).catch(() => {})
    }

    const targetId = data && data.id != null ? data.id : postId.value
    router.replace(`/post/${targetId}`)
  } catch (error) {
    const message = (error && error.message) || (isEdit.value ? '保存失败，请稍后重试' : '发布失败，请稍后重试')
    errors.form = message
    showToast(message, 'error')
    // 发布失败回到编辑态：若还有未保存到草稿的修改，重新安排自动保存
    if (!isEdit.value && draftDirty.value) scheduleDraftTimer()
  } finally {
    submitting.value = false
  }
}

/* ---------------- 取消 / 离开 ---------------- */
function handleCancel() {
  if (submitting.value) return
  if (isEdit.value) {
    router.push(`/post/${postId.value}`)
  } else {
    router.push('/')
  }
}

/**
 * 离开当前内容目标前的保护：未保存先确认，确认后把草稿改动补存到「旧的」草稿 id 再放行。
 * 返回 false 时调用方负责恢复 suppressDraftQuerySync，路由与表单保持原样。
 */
async function prepareToSwitchTarget() {
  if (saved) return true
  if (submitting.value) {
    showToast('正在发布，请稍候完成后再离开', 'info')
    return false
  }
  if (isDirty()) {
    const ok = window.confirm('当前内容尚未保存，确定要离开吗？')
    if (!ok) return false
  }
  await flushDraftOnLeave()
  return true
}

// 离开编辑器路由（切换为其他页面）：未保存先确认；确认后补存草稿再放行。
// 此期间抑制 ?draft= 的 replace，否则旧草稿保存成功后的 URL 同步会顶掉用户这次离开的导航。
onBeforeRouteLeave(async () => {
  if (saved) return true
  suppressDraftQuerySync = true
  const ok = await prepareToSwitchTarget()
  if (!ok) suppressDraftQuerySync = false
  return ok
})

// 同一路由记录内 params/query 变化（浏览器前进后退、个人中心切换到另一条草稿、/editor/:id 换帖子）
// 会复用本组件而不会触发 onBeforeRouteLeave。这里必须先拦截确认并补存旧草稿，放行后由
// watch(routeKey) 调 initPage 按新目标重新初始化。内部补 ?draft= 的 replace 已提前登记 activeRouteKey，
// 视为同一目标直接放行：不弹确认、不重新加载、不打断正在输入的草稿。
onBeforeRouteUpdate(async (to) => {
  if (editorKeyOf(to) === activeRouteKey) return true
  suppressDraftQuerySync = true
  const ok = await prepareToSwitchTarget()
  if (!ok) suppressDraftQuerySync = false
  return ok
})

onMounted(() => {
  window.addEventListener('beforeunload', onBeforeUnload)
  loadCategories()
  initPage()
})

onBeforeUnmount(() => {
  unmounted = true
  // 卸载后在途的加载/上传结果一律作废，避免取消上传的提示或进度在下一个页面弹出/回填
  initSeq += 1
  clearDraftTimer()
  window.removeEventListener('beforeunload', onBeforeUnload)
  // 兜底：路由守卫之外被卸载时，尽力把未落库的草稿改动发出去（不等待）
  if (!isEdit.value && !published && draftDirty.value) {
    flushDraftOnLeave()
  }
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
          {{ isEdit ? '编辑分享' : draftId ? '草稿编辑' : '知识分享' }}
        </span>
        <h1 class="editor-title">{{ isEdit ? '编辑帖子' : draftId ? '继续编辑草稿' : '发布新帖子' }}</h1>
        <p class="editor-subtitle">
          {{
            isEdit
              ? '修改完成后保存，帖子会立即更新展示。'
              : draftId || draftDirty
                ? '草稿会自动保存，发布前请确认标题、分类与正文都已完善。'
                : '把你的经验与思考写下来，支持 Markdown 排版、表格与代码高亮。'
          }}
        </p>
      </div>
    </div>

    <!-- 加载编辑数据 / 草稿 -->
    <div v-if="loading" class="state-box card editor-state">
      <span class="spinner spinner-lg"></span>
      <h3>{{ isEdit ? '正在加载帖子内容…' : '正在加载内容…' }}</h3>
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

    <!-- 加载失败 / 草稿不可用 -->
    <div v-else-if="loadError" class="state-box card editor-state">
      <span class="state-emoji">{{ draftUnavailable ? '📝' : '😵' }}</span>
      <h3>{{ draftUnavailable ? '草稿无法打开' : '内容加载失败' }}</h3>
      <p>{{ loadError }}</p>
      <div class="state-actions">
        <button type="button" class="btn btn-primary" @click="retryLoad">重新加载</button>
        <button v-if="draftUnavailable" type="button" class="btn btn-outline" @click="startBlankPost">
          新建空白帖子
        </button>
        <RouterLink v-else to="/" class="btn btn-outline">返回首页</RouterLink>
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
      <section class="card editor-section content-section">
        <h2 class="section-title">
          <span class="section-num">02</span>
          正文内容
          <span class="field-count content-count" :class="{ near: form.content.length >= MAX_CONTENT * 0.9 }">
            {{ form.content.length }}/{{ MAX_CONTENT }}
          </span>
        </h2>

        <!-- 正文格式选择：草稿与发布都会显式携带该值，编辑旧帖默认沿用原格式 -->
        <div class="format-bar">
          <div class="format-info">
            <span class="format-label">正文格式</span>
            <span class="format-hint">
              {{ isPlainText ? '按输入的换行与空格原样展示，不解析 Markdown' : '支持标题、列表、引用、表格与代码高亮，发布后按渲染效果展示' }}
            </span>
          </div>
          <div class="format-tabs" role="radiogroup" aria-label="正文格式">
            <label class="format-tab" :class="{ active: form.contentFormat === 'MARKDOWN', disabled: submitting }">
              <input
                v-model="form.contentFormat"
                class="sr-only"
                type="radio"
                name="content-format"
                value="MARKDOWN"
                :disabled="submitting"
                @change="onFormatChange('MARKDOWN')"
              />
              <span class="format-tab-name">
                <AppIcon name="sparkles" :size="13" />
                Markdown
              </span>
            </label>
            <label class="format-tab" :class="{ active: form.contentFormat === 'PLAIN', disabled: submitting }">
              <input
                v-model="form.contentFormat"
                class="sr-only"
                type="radio"
                name="content-format"
                value="PLAIN"
                :disabled="submitting"
                @change="onFormatChange('PLAIN')"
              />
              <span class="format-tab-name">纯文本</span>
            </label>
          </div>
        </div>

        <div class="markdown-shell" :class="{ invalid: errors.content }">
          <MarkdownEditor
            v-model="form.content"
            :plain="isPlainText"
            :placeholder="contentPlaceholder"
            :disabled="submitting"
            :maxlength="MAX_CONTENT"
            @update:model-value="onContentUpdate"
          />
        </div>

        <div class="content-foot">
          <span v-if="errors.content" class="field-error">{{ errors.content }}</span>
          <span v-else class="field-hint content-hint">
            <AppIcon name="info" :size="13" />
            <span v-if="isPlainText">纯文本模式会原样保留换行与空格，适合记录命令行输出或原始代码片段</span>
            <span v-else>支持 GFM：标题、表格、任务列表、删除线；点击「预览」查看最终排版，代码块带语言标签与复制按钮</span>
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
        <div class="actions-status">
          <span class="actions-tip">
            <AppIcon :name="isEdit ? 'check-circle' : 'sparkles'" :size="14" />
            {{ isEdit ? '保存后立即生效' : '发布后所有人都能看到你的分享' }}
          </span>
          <span
            v-if="!isEdit"
            class="draft-status"
            :class="{ dirty: draftDirty, clean: draftId && !draftDirty && !draftSaving }"
            role="status"
            aria-live="polite"
          >
            <span v-if="draftSaving" class="spinner draft-spinner" aria-hidden="true"></span>
            <AppIcon v-else-if="draftDirty" name="clock" :size="13" />
            <AppIcon v-else :name="draftId ? 'check-circle' : 'clock'" :size="13" />
            <span>{{ draftStatusText }}</span>
          </span>
        </div>
        <div class="actions-buttons">
          <button type="button" class="btn btn-outline" :disabled="submitting" @click="handleCancel">
            取消
          </button>
          <button
            v-if="!isEdit"
            type="button"
            class="btn btn-outline draft-btn"
            :disabled="submitting || draftSaving"
            @click="handleSaveDraft"
          >
            <span v-if="draftSaving" class="spinner"></span>
            <AppIcon v-else name="edit" :size="15" />
            <span>{{ draftSaving ? '保存中…' : '保存草稿' }}</span>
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
  /* 较宽的内容区让 Markdown 编辑器与工具栏有充足的横向空间 */
  max-width: 1120px;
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
  min-width: 0;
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
  flex-shrink: 0;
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

/* ---------------- 正文格式切换 ---------------- */
.format-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px 14px;
  padding: 10px 12px 10px 14px;
  border: 1px solid #ede9fe;
  border-radius: 12px;
  background: linear-gradient(90deg, #faf9ff 0%, #f5f3ff 100%);
}

.format-info {
  display: flex;
  flex: 1 1 220px;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.format-label {
  color: #4c1d95;
  font-size: 0.82rem;
  font-weight: 800;
  letter-spacing: 0.02em;
}

.format-hint {
  color: #6d6a8a;
  font-size: 0.76rem;
  line-height: 1.55;
}

.format-tabs {
  display: inline-flex;
  flex-shrink: 0;
  gap: 2px;
  padding: 3px;
  border: 1px solid #e4defc;
  border-radius: 10px;
  background: #ffffff;
}

.format-tab {
  display: inline-flex;
  align-items: center;
  border-radius: 8px;
  color: #64748b;
  cursor: pointer;
  user-select: none;
  transition: color 0.18s ease, background-color 0.18s ease, box-shadow 0.18s ease;
}

.format-tab:hover:not(.disabled) {
  color: #4338ca;
}

.format-tab.active {
  background: var(--gradient-brand);
  color: #ffffff;
  box-shadow: 0 4px 10px rgba(79, 70, 229, 0.22);
}

.format-tab.active:hover {
  color: #ffffff;
}

.format-tab.disabled {
  cursor: not-allowed;
  opacity: 0.6;
}

.format-tab:focus-within {
  outline: 2px solid #6366f1;
  outline-offset: 2px;
}

.format-tab-name {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 5px 12px;
  border-radius: 8px;
  font-size: 0.78rem;
  font-weight: 700;
  line-height: 1.5;
  white-space: nowrap;
}

/* ---------------- Markdown 编辑区 ---------------- */
.markdown-shell {
  min-width: 0;
}

.markdown-shell.invalid :deep(.md-editor) {
  border-color: #f87171;
}

.markdown-shell.invalid :deep(.md-editor:focus-within) {
  border-color: #f87171;
  box-shadow: 0 0 0 4px rgba(248, 113, 113, 0.12);
}

.content-foot {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin-top: -8px;
  min-width: 0;
}

.content-foot .field-hint {
  display: flex;
  align-items: flex-start;
  gap: 5px;
  margin: 0;
  font-size: 0.78rem;
  line-height: 1.65;
}

.content-foot .field-hint svg {
  flex-shrink: 0;
  margin-top: 3px;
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
  gap: 10px 14px;
  padding: 12px 16px;
  border: 1px solid rgba(226, 232, 240, 0.9);
  border-radius: 18px;
  background: rgba(255, 255, 255, 0.9);
  box-shadow: var(--shadow-md);
  backdrop-filter: blur(14px);
  -webkit-backdrop-filter: blur(14px);
}

.actions-status {
  display: flex;
  flex: 1 1 240px;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}

.actions-tip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  color: var(--color-text-muted);
  font-size: 0.8rem;
  line-height: 1.5;
}

.draft-status {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 5px;
  color: var(--color-text-muted);
  font-size: 0.76rem;
  line-height: 1.5;
}

.draft-status.dirty {
  color: #b45309;
}

.draft-status.clean {
  color: #15803d;
}

.draft-spinner {
  width: 12px;
  height: 12px;
  border-width: 2px;
}

.actions-buttons {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  margin-left: auto;
}

.actions-buttons .btn {
  min-width: 96px;
}

.actions-buttons .draft-btn {
  min-width: 112px;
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
}

@media (max-width: 640px) {
  .format-bar {
    align-items: flex-start;
    padding: 10px 12px;
  }

  .format-tabs {
    width: 100%;
  }

  .format-tab {
    flex: 1;
    justify-content: center;
  }

  .format-tab-name {
    flex: 1;
    justify-content: center;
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
    flex: 1 1 auto;
    min-width: 88px;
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
