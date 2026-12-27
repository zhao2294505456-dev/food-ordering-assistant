export interface AssistantCandidate {
  id: string
  shopName: string
  demand: string
  pickupPoint: string
  memberCount: number
  deadline: string | null
  availableCents: number | null
  amountUpdatedAt: string | null
}
export interface AssistantTurn { role: 'user' | 'assistant'; content: string }
export interface AssistantReply {
  text: string
  mode: 'DEEPSEEK' | 'BASIC'
  notice: string
  shopName: string
  pickupPoint: string
  gapCents: number | null
  candidates: AssistantCandidate[]
}
export interface AssistantOffer { availableCents: number | null; enabled: boolean; version: number }
