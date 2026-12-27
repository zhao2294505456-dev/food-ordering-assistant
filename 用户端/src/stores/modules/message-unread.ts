import { ref } from 'vue'
import { defineStore } from 'pinia'
import { getUnreadCount } from '@/services/message'

export const useMessageUnread = defineStore('message-unread', () => {
  const count = ref<number | null>(null)
  let token = '',
    generation = 0,
    request = 0
  let timer: ReturnType<typeof setInterval> | undefined
  function badge() {
    if (count.value && count.value > 0)
      uni.setTabBarBadge({
        index: 2,
        text: count.value > 99 ? '99+' : String(count.value),
        fail: () => {},
      })
    else uni.removeTabBarBadge({ index: 2, fail: () => {} })
  }
  function pause() {
    if (timer) clearInterval(timer)
    timer = undefined
  }
  async function refresh() {
    if (!token) return
    const session = generation,
      current = ++request
    try {
      const result = await getUnreadCount()
      if (session !== generation || current !== request) return
      if (Number.isSafeInteger(result.data) && result.data >= 0) {
        count.value = result.data
        badge()
      }
    } catch {
      /* 保留最近一次真实计数；不把请求失败当成新的未读消息。 */
    }
  }
  function resume() {
    pause()
    if (!token) return
    badge()
    void refresh()
    timer = setInterval(() => void refresh(), 15000)
  }
  function session(value: string) {
    if (value === token) return
    pause()
    generation++
    request++
    token = value
    count.value = null
    badge()
    if (token) resume()
  }
  return { count, session, pause, resume, refresh }
})
