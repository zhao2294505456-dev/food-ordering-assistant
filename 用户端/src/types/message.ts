/** 私信消息 */
export type MessageItem = {
  id: number
  senderId: number
  content: string
  status: 'SENT' | 'RECALLED'
  createdAt: string
}

/** 会话摘要（收件箱列表项） */
export type ConversationSummary = {
  conversationId: string
  peerId: number
  peerName: string
  peerAvatar: string
  lastContent: string
  lastStatus: 'SENT' | 'RECALLED' | ''
  lastMessageAt: string
  unread: number
}

/** 拉黑对象 */
export type BlockedPeer = {
  userId: number
  displayName: string
  createdAt: string
}
