import { reactive } from 'vue'
import { auth } from './auth'
import { notificationApi } from '../api'

/**
 * 未读通知数在 Navbar 徽标与通知中心之间共用。
 * 这里只保存全局未读数；通知列表属于页面数据，由通知中心自己维护，
 * 避免切换账号或离开页面后残留过期列表。
 */
export const notificationState = reactive({
  unreadCount: 0,
  loading: false,
})

// pending：当前有效的未读请求（{ promise, version }）。version 是发起请求时的本地变更代数，
// 用来判断这个请求是否早于一次已读/删除操作——早于变更的响应不能覆盖乐观更新的结果。
let pending = null
// requestSeq：请求序号。只有最新请求可以写入未读数、清理 loading / pending，
// 这样 resetUnread 或后发请求之后，旧响应不会污染新状态。
let requestSeq = 0
// mutationVersion：每次本地变更（已读/删除/退出）自增，让变更前发出的请求失效。
let mutationVersion = 0

function normalizeCount(value) {
  const count = Number(value)
  if (!Number.isFinite(count) || count <= 0) return 0
  return Math.floor(count)
}

/** 通知中心在本地标记已读/删除后，立即同步徽标（随后再由 refreshUnread 与服务端校准）。 */
export function setUnreadCount(value) {
  notificationState.unreadCount = normalizeCount(value)
}

/** 退出登录、切换账号时必须立刻清掉上一账号的未读数，并让仍在途的旧请求全部失效。 */
export function resetUnread() {
  requestSeq += 1
  mutationVersion += 1
  pending = null
  notificationState.unreadCount = 0
  notificationState.loading = false
}

/**
 * 拉取当前用户未读数。
 * Navbar 定时器、路由变化与 window 的 notifications:refresh 事件可能同时触发：
 * - 没有新的本地变更时复用进行中的请求，避免并发响应互相覆盖；
 * - 若当前请求早于一次已读/删除操作，不复用它，而是重新向服务端要最新数字。
 * 未登录直接清零；接口失败时保留现有值（后台刷新不弹 toast，不打断用户）。
 */
export function refreshUnread() {
  const token = auth.token
  if (!token) {
    resetUnread()
    return Promise.resolve(0)
  }
  if (pending && pending.version === mutationVersion) return pending.promise

  const seq = ++requestSeq
  const version = mutationVersion
  notificationState.loading = true
  const promise = notificationApi
    .unreadCount({ silent: true })
    .then((data) => {
      // 请求期间可能已经退出、换了账号、又发起了新请求或发生了新的本地变更；
      // 只要上述任一情况成立，这个响应就不能写入，以后发请求的结果为准。
      if (seq !== requestSeq || auth.token !== token || version !== mutationVersion) {
        return notificationState.unreadCount
      }
      const count = data && typeof data === 'object' ? data.count : data
      setUnreadCount(count)
      return notificationState.unreadCount
    })
    .catch(() => notificationState.unreadCount)
    .finally(() => {
      if (seq !== requestSeq) return
      pending = null
      notificationState.loading = false
    })
  pending = { promise, version }
  return promise
}

/**
 * 已读/删除操作完成后调用：让旧请求失效，并通知 Navbar 立即向服务端校准未读数。
 * 页面自己已经先做了本地扣减，这样徽标没有等待接口的延迟，最终仍以服务端为准。
 */
export function notifyUnreadChanged() {
  mutationVersion += 1
  if (typeof window !== 'undefined') {
    window.dispatchEvent(new Event('notifications:refresh'))
  }
}
