/** 分类默认数据（接口不可用时的兜底，与后端 /api/posts/categories 保持一致） */
export const DEFAULT_CATEGORIES = [
  '全部',
  '后端开发',
  '前端开发',
  '人工智能',
  '数据库',
  '运维部署',
  '算法',
  '其他',
]

const CATEGORY_META = {
  全部: { emoji: '✨', gradient: 'linear-gradient(135deg, #6366f1 0%, #a855f7 100%)' },
  后端开发: { emoji: '⚙️', gradient: 'linear-gradient(135deg, #0f766e 0%, #14b8a6 100%)' },
  前端开发: { emoji: '🎨', gradient: 'linear-gradient(135deg, #2563eb 0%, #38bdf8 100%)' },
  人工智能: { emoji: '🤖', gradient: 'linear-gradient(135deg, #7c3aed 0%, #d946ef 100%)' },
  数据库: { emoji: '🗄️', gradient: 'linear-gradient(135deg, #b45309 0%, #f59e0b 100%)' },
  运维部署: { emoji: '🚀', gradient: 'linear-gradient(135deg, #ea580c 0%, #fb923c 100%)' },
  算法: { emoji: '🧮', gradient: 'linear-gradient(135deg, #4f46e5 0%, #818cf8 100%)' },
  其他: { emoji: '📚', gradient: 'linear-gradient(135deg, #64748b 0%, #94a3b8 100%)' },
}

const EXTRA_GRADIENTS = [
  'linear-gradient(135deg, #6366f1 0%, #8b5cf6 100%)',
  'linear-gradient(135deg, #0ea5e9 0%, #22d3ee 100%)',
  'linear-gradient(135deg, #f97316 0%, #fbbf24 100%)',
  'linear-gradient(135deg, #14b8a6 0%, #34d399 100%)',
  'linear-gradient(135deg, #ec4899 0%, #f472b6 100%)',
  'linear-gradient(135deg, #ef4444 0%, #fb7185 100%)',
]

/** 获取分类对应的 emoji 与封面渐变（未知分类也能得到稳定的样式） */
export function categoryMeta(category) {
  if (category && CATEGORY_META[category]) return CATEGORY_META[category]
  if (!category) return CATEGORY_META['其他']
  const key = String(category)
  let hash = 0
  for (let i = 0; i < key.length; i += 1) {
    hash = (hash * 31 + key.charCodeAt(i)) >>> 0
  }
  return {
    emoji: '🏷️',
    gradient: EXTRA_GRADIENTS[hash % EXTRA_GRADIENTS.length],
  }
}

/** 仅取分类 emoji */
export function categoryEmoji(category) {
  return categoryMeta(category).emoji
}
