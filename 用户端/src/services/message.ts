import { http } from '@/utils/http'
import type { BlockedPeer, ConversationSummary, MessageItem } from '@/types/message'

const root = '/member/messages'

export const listConversations = () =>
  http<ConversationSummary[]>({ url: `${root}/conversations`, method: 'GET' })

export const getHistory = (conversationId: string, beforeId?: number) =>
  http<MessageItem[]>({ url: `${root}/conversations/${conversationId}/messages`, method: 'GET', data: { beforeId } })

export const pollMessages = (conversationId: string, afterId: number) =>
  http<MessageItem[]>({ url: `${root}/conversations/${conversationId}/messages`, method: 'GET', data: { afterId } })

export const createConversation = (peerId: number) =>
  http<ConversationSummary>({ url: `${root}/conversations`, method: 'POST', data: { peerId } })

export const sendMessage = (conversationId: string, content: string) =>
  http<MessageItem>({ url: `${root}/conversations/${conversationId}/messages`, method: 'POST', data: { content } })

export const suggestReply = (conversationId: string) =>
  http<string[]>({ url: `${root}/conversations/${conversationId}/suggest`, method: 'POST', timeout: 45000 })

export const recallMessage = (messageId: number) =>
  http<null>({ url: `${root}/messages/${messageId}/recall`, method: 'POST' })

export const markRead = (conversationId: string) =>
  http<null>({ url: `${root}/conversations/${conversationId}/read`, method: 'POST' })

export const getUnreadCount = () =>
  http<number>({ url: `${root}/unread-count`, method: 'GET' })

export const listBlocked = () =>
  http<BlockedPeer[]>({ url: `${root}/blocked`, method: 'GET' })

export const blockUser = (peerId: number) =>
  http<null>({ url: `${root}/blocked`, method: 'POST', data: { peerId } })

export const unblockUser = (userId: number) =>
  http<null>({ url: `${root}/blocked/${userId}`, method: 'DELETE' })
