import { defineStore } from 'pinia'
import { ref } from 'vue'
import { getNotifications, getNotificationSummary, readAllNotifications, readNotification } from '@/services/group-notification'
import type { GroupNotification, NotificationSummary } from '@/types/group-notification'

// 仅缓存当前会话的显示状态；未读和历史始终来自后端，不持久化业务副本。
export const useGroupNotifications = defineStore('group-notifications', () => {
  const summary = ref<NotificationSummary>({ unreadCount: 0, latestId: 0, latest: null })
  const items = ref<GroupNotification[]>([])
  const nextCursor = ref<number | null>(null)
  const listLatestId = ref(0)
  const loading = ref(false)
  const error = ref('')
  const bubble = ref<{ message: string; shopName: string; id: number } | null>(null)
  let token = ''
  let active = false
  let generation = 0
  let mutation = 0
  let baseline = false
  let fetching = false
  let poll: ReturnType<typeof setTimeout> | undefined
  let expiry: ReturnType<typeof setTimeout> | undefined
  function dismissBubble() { bubble.value = null; if (expiry) clearTimeout(expiry) }
  function stopTimer() { if (poll) clearTimeout(poll); poll = undefined }
  function session(value: string) {
    if (value === token) return
    token = value; generation++; fetching = false; baseline = false; stopTimer(); dismissBubble()
    summary.value = { unreadCount: 0, latestId: 0, latest: null }
    items.value = []; nextCursor.value = null; listLatestId.value = 0; loading.value = false; error.value = ''
    if (active && token) void refresh()
  }
  async function refresh() {
    if (!active || !token || fetching) return
    stopTimer(); fetching = true
    const current = generation
    const revision = mutation
    try {
      const result = (await getNotificationSummary()).data
      if (current !== generation || revision !== mutation || !active) return
      const previous = summary.value
      if (baseline && result.latestId > previous.latestId && result.latest && !result.latest.readAt) {
        dismissBubble()
        bubble.value = { id: result.latestId, shopName: result.latest.shopName,
          message: result.unreadCount > previous.unreadCount + 1 ? '你有多条新拼单动态，点开盯盯查看吧！' : result.latest.message }
        expiry = setTimeout(dismissBubble, 6500)
      }
      summary.value = result; baseline = true
    } catch { /* 断网保留已有显示，下一轮重试，不抢输入焦点。 */ }
    finally {
      if (current === generation) {
        fetching = false
        if (active && token) poll = setTimeout(() => void refresh(), revision === mutation ? 10000 : 0)
      }
    }
  }
  function resume() {
    // #ifdef H5
    if (document.hidden) { pause(); return }
    // #endif
    active = true; void refresh()
  }
  function pause() { active = false; generation++; fetching = false; loading.value = false; stopTimer(); dismissBubble() }
  async function load(more = false) {
    if (!token || loading.value || (more && !nextCursor.value)) return
    const current = generation
    loading.value = true; error.value = ''
    try {
      const page = (await getNotifications(more ? nextCursor.value! : undefined)).data
      if (current !== generation) return
      const combined = more ? [...items.value, ...page.items] : page.items
      items.value = combined.filter((item, index) => combined.findIndex((other) => other.id === item.id) === index)
      nextCursor.value = page.nextCursor
      if (!more) listLatestId.value = page.latestId
      // 摘要轮询负责最新 ID，列表翻页不能把新摘要覆盖为旧快照。
      void refresh()
    } catch { if (current === generation) error.value = '消息暂时无法加载，已保留列表，请重试。' }
    finally { if (current === generation) loading.value = false }
  }
  async function markRead(id: number) {
    const current = generation
    await readNotification(id)
    if (current !== generation) return false
    mutation++
    const wasUnread = items.value.some((item) => item.id === id && !item.readAt)
    items.value = items.value.map((item) => item.id === id ? { ...item, readAt: new Date().toISOString() } : item)
    if (wasUnread) summary.value = { ...summary.value, unreadCount: Math.max(0, summary.value.unreadCount - 1) }
    void refresh()
    return true
  }
  async function markAll() {
    const current = generation
    const through = listLatestId.value
    await readAllNotifications(through)
    if (current !== generation) return
    mutation++
    items.value = items.value.map((item) => item.id <= through ? { ...item, readAt: item.readAt || new Date().toISOString() } : item)
    if (summary.value.latestId <= through) summary.value = { ...summary.value, unreadCount: 0 }
    void refresh()
  }
  return { summary, items, nextCursor, listLatestId, loading, error, bubble, session, refresh, resume, pause, load, markRead, markAll, dismissBubble }
})
