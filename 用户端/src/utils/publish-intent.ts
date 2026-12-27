// 跨底部导航仅传递“打开发布表单”的一次性意图，不保存或伪造拼单数据。
export function createPublishIntent() {
  let pending: { token: string; expires: number } | null = null
  return {
    request(token: string, now = Date.now()) {
      pending = token ? { token, expires: now + 10000 } : null
    },
    take(token: string, now = Date.now()) {
      const value = pending
      pending = null
      return !!value && value.token === token && value.expires >= now
    },
    cancel() {
      pending = null
    },
  }
}
export const publishIntent = createPublishIntent()
