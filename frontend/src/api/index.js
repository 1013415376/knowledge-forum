import http from './http'

export { default as http } from './http'

/* ---------------- 认证 ---------------- */
export const authApi = {
  /** 注册并自动登录 */
  register: (payload) => http.post('/auth/register', payload, { silent: true }),
  /** 登录 */
  login: (payload) => http.post('/auth/login', payload, { silent: true }),
  /** 退出登录（失败也不影响本地清理） */
  logout: () => http.post('/auth/logout', null, { silent: true }),
  /** 获取当前登录用户信息 */
  me: (config = {}) => http.get('/auth/me', { silent: true, ...config }),
}

/* ---------------- 帖子 ---------------- */
export const postApi = {
  /**
   * 帖子列表
   * @param {{page?:number,size?:number,category?:string,keyword?:string,sort?:string}} params
   */
  list: (params = {}, config = {}) => http.get('/posts', { params, ...config }),
  /**
   * 关注动态：当前登录用户所关注的创作者发布的公开帖子（需要登录）
   * 返回结构与 list 完全相同；参数支持 page/size/sort(latest|hot|views)/category，不支持关键词。
   * @param {{page?:number,size?:number,category?:string,sort?:string}} params
   */
  following: (params = {}, config = {}) => http.get('/posts/following', { params, ...config }),
  /** 分类列表 */
  categories: (config = {}) => http.get('/posts/categories', { silent: true, ...config }),
  /** 帖子详情（带登录态时返回 liked） */
  detail: (id, config = {}) => http.get(`/posts/${id}`, config),
  /** 发布帖子 */
  create: (payload) => http.post('/posts', payload, { silent: true }),
  /** 编辑帖子（仅作者） */
  update: (id, payload) => http.put(`/posts/${id}`, payload, { silent: true }),
  /** 删除帖子（仅作者） */
  remove: (id) => http.delete(`/posts/${id}`),
  /** 点赞 / 取消点赞（切换） */
  toggleLike: (id) => http.post(`/posts/${id}/like`, null, { silent: true }),
  /** 收藏 / 取消收藏（切换），返回最新状态与收藏数 */
  toggleFavorite: (id) => http.post(`/posts/${id}/favorite`, null, { silent: true }),
}

/* ---------------- 用户主页与个人中心 ---------------- */
export const userApi = {
  /** 公开用户资料、内容统计及当前用户是否已关注 */
  profile: (id, config = {}) => http.get(`/users/${id}`, config),
  /** 该用户已发布且未下架的帖子 */
  posts: (id, params = {}, config = {}) => http.get(`/users/${id}/posts`, { params, ...config }),
  followers: (id, params = {}) => http.get(`/users/${id}/followers`, { params }),
  following: (id, params = {}) => http.get(`/users/${id}/following`, { params }),
  /** 关注 / 取消关注（切换） */
  toggleFollow: (id) => http.post(`/users/${id}/follow`, null, { silent: true }),
  me: (config = {}) => http.get('/me/profile', config),
  updateMe: (payload) => http.put('/me/profile', payload, { silent: true }),
  myPosts: (params = {}, config = {}) => http.get('/me/posts', { params, ...config }),
  myComments: (params = {}, config = {}) => http.get('/me/comments', { params, ...config }),
  myLikes: (params = {}, config = {}) => http.get('/me/likes', { params, ...config }),
  myFavorites: (params = {}, config = {}) => http.get('/me/favorites', { params, ...config }),
  myHistory: (params = {}, config = {}) => http.get('/me/history', { params, ...config }),
}

/* ---------------- 草稿箱 ---------------- */
export const draftApi = {
  list: (config = {}) => http.get('/drafts', { silent: true, ...config }),
  get: (id) => http.get(`/drafts/${id}`, { silent: true }),
  create: (payload) => http.post('/drafts', payload, { silent: true }),
  update: (id, payload) => http.put(`/drafts/${id}`, payload, { silent: true }),
  remove: (id) => http.delete(`/drafts/${id}`, { silent: true }),
}

/* ---------------- 通知中心 ---------------- */
export const notificationApi = {
  list: (params = {}) => http.get('/notifications', { params, silent: true }),
  unreadCount: (config = {}) => http.get('/notifications/unread-count', { silent: true, ...config }),
  markRead: (id) => http.put(`/notifications/${id}/read`, null, { silent: true }),
  markAllRead: () => http.put('/notifications/read-all', null, { silent: true }),
  remove: (id) => http.delete(`/notifications/${id}`, { silent: true }),
}

/* ---------------- 举报 ---------------- */
export const reportApi = {
  create: (payload) => http.post('/reports', payload, { silent: true }),
  mine: (params = {}) => http.get('/reports/mine', { params, silent: true }),
}

/* ---------------- 评论 ---------------- */
export const commentApi = {
  /** 某帖子的全部评论（created_at 升序） */
  list: (postId, config = {}) => http.get(`/posts/${postId}/comments`, config),
  /** 发表评论 / 回复（parentId 可空） */
  create: (postId, payload) => http.post(`/posts/${postId}/comments`, payload, { silent: true }),
  /** 删除自己的评论 */
  remove: (commentId) => http.delete(`/comments/${commentId}`),
}

/* ---------------- 上传 ---------------- */
export const uploadApi = {
  /**
   * 上传图片或视频
   * @param {File} file 文件
   * @param {'image'|'video'} type 文件类型
   * @param {(percent:number)=>void} onProgress 上传进度回调
   * @param {AbortSignal} signal 取消信号
   */
  upload(file, type, onProgress, signal) {
    const form = new FormData()
    form.append('file', file)
    if (type) form.append('type', type)
    return http.post('/upload', form, {
      silent: true,
      timeout: 0,
      signal,
      onUploadProgress: (event) => {
        if (!onProgress) return
        if (event.total) {
          onProgress(Math.min(100, Math.round((event.loaded / event.total) * 100)))
        } else if (event.loaded) {
          onProgress(-1) // 无法获取总大小时显示不确定进度
        }
      },
    })
  },
}

/* ---------------- 管理后台：帖子治理 ---------------- */
export const adminApi = {
  /** 管理概览：有效帖子、发布/下架/置顶/回收站及互动累计 */
  stats: (config = {}) => http.get('/admin/posts/stats', { silent: true, ...config }),
  /**
   * 跨状态检索帖子
   * @param {{page?:number,size?:number,keyword?:string,category?:string,status?:string,sort?:string}} params
   */
  list: (params = {}, config = {}) => http.get('/admin/posts', { params, silent: true, ...config }),
  /** 修改置顶/下架标记；只传需要修改的字段 */
  updateFlags: (id, payload) => http.put(`/admin/posts/${id}/flags`, payload, { silent: true }),
  /** 管理员移入回收站（逻辑删除） */
  remove: (id) => http.delete(`/admin/posts/${id}`, { silent: true }),
  /** 从回收站恢复，保留原来的下架与置顶标记 */
  restore: (id) => http.post(`/admin/posts/${id}/restore`, null, { silent: true }),
  /** 批量执行同一治理动作，任一帖子不合法时后端整体回滚 */
  batch: (ids, action) => http.post('/admin/posts/batch', { ids, action }, { silent: true }),
  /** 分类管理列表，含各分类下全部未物理删除的帖子数量 */
  categories: (config = {}) => http.get('/admin/categories', { silent: true, ...config }),
  /** 新增分类；名称、emoji、首尾颜色和排序由后端校验 */
  createCategory: (payload) => http.post('/admin/categories', payload, { silent: true }),
  /** 编辑分类；重命名会同步所有历史帖子的 category 并清理详情缓存 */
  updateCategory: (id, payload) => http.put(`/admin/categories/${id}`, payload, { silent: true }),
  /** 删除未被任何帖子引用的分类；存在帖子或仅剩最后一个分类时后端拒绝 */
  removeCategory: (id) => http.delete(`/admin/categories/${id}`, { silent: true }),
  /** 举报处理队列，status 默认 PENDING，可传 ALL 查看全部 */
  reports: (params = {}, config = {}) => http.get('/admin/reports', { params, silent: true, ...config }),
  reportStats: (config = {}) => http.get('/admin/reports/stats', { silent: true, ...config }),
  /** action: DELETE 下架/删除被举报内容；DISMISS 驳回举报 */
  handleReport: (id, payload) => http.put(`/admin/reports/${id}/handle`, payload, { silent: true }),
}
