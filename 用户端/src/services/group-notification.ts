import { http } from '@/utils/http'
import type { NotificationPage, NotificationSummary, DingdingReply } from '@/types/group-notification'

const root = '/member/group-notifications'
export const getNotificationSummary = () => http<NotificationSummary>({ url: `${root}/summary`, method: 'GET' })
export const getNotifications = (beforeId?: number) => http<NotificationPage>({ url: root, method: 'GET', data: { limit: 20, ...(beforeId ? { beforeId } : {}) } })
export const readNotification = (id: number) => http({ url: `${root}/${id}/read`, method: 'POST' })
export const readAllNotifications = (throughId: number) => http({ url: `${root}/read-all`, method: 'POST', data: { throughId } })
export const askDingding = (data: { message: string; groupId?: string; history: { role: 'user' | 'assistant'; content: string }[] }) =>
  http<DingdingReply>({ url: `${root}/chat`, method: 'POST', data, timeout: 30000 })
