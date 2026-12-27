import { http } from '@/utils/http'

export type IdentityStatus = 'NONE' | 'PENDING' | 'APPROVED' | 'REJECTED'
export interface IdentitySummary {
  status: IdentityStatus
  tail?: string
  reason?: string
  history: Array<{
    id: number
    ticket: string
    status: IdentityStatus
    reason: string
    created_at: string
  }>
}
export const getIdentitySummary = () =>
  http<IdentitySummary>({ url: '/member/identity-demo', method: 'GET' })
export const submitIdentity = (data: Record<string, string>) =>
  http<string>({ url: '/member/identity-demo', method: 'POST', data, timeout: 45000 })
