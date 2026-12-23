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
}
