export interface GroupNotification {
  id: number
  groupId: string
  type: string
  shopName: string
  message: string
  target: 'BILL' | 'DETAIL'
  billVersion: number | null
  createdAt: string
  readAt: string | null
}
export interface NotificationSummary {
  unreadCount: number
  latestId: number
  latest: GroupNotification | null
}
export interface NotificationPage {
  items: GroupNotification[]
  nextCursor: number | null
  unreadCount: number
  latestId: number
}
export interface DingdingSource {
  ref: string
  kind: string
  text: string
  occurredAt: string | null
  unread: boolean
  groupId: string | null
  target: 'BILL' | 'DETAIL'
  billVersion: number | null
}
export interface DingdingReply {
  text: string
  mode: 'DEEPSEEK' | 'BASIC'
  notice: string
  sources: DingdingSource[]
  asOf: string
}
