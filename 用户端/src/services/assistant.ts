import { http } from '@/utils/http'
import type { AssistantOffer, AssistantReply, AssistantTurn } from '@/types/assistant'

const root = '/member/group-orders'
export const chatWithAssistant = (data: {
  message: string; groupId?: string; shopName: string; pickupPoint: string
  gapCents: number | null; history: AssistantTurn[]
}) => http<AssistantReply>({ url: `${root}/assistant/chat`, method: 'POST', data, timeout: 30000 })
export const getAssistantOffer = (id: string) =>
  http<AssistantOffer>({ url: `${root}/${id}/assistant-offer`, method: 'GET' })
export const saveAssistantOffer = (id: string, data: { amount: number | null; enabled: boolean; version: number }) =>
  http<AssistantOffer>({ url: `${root}/${id}/assistant-offer`, method: 'PUT', data })
