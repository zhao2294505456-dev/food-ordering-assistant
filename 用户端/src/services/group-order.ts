import { http } from '@/utils/http'
import type { CheckoutDraft, CheckoutPlatform, GroupDetail, GroupSummary, GroupManagement, GroupPage } from '@/types/group-order'

const root = '/member/group-orders'

export interface GroupListQuery {
  lat?: number | null
  lng?: number | null
  radius?: number | null
  page?: number
  size?: number
}

export interface CreateGroupPayload {
  shopName: string
  demand: string
  pickupPoint: string
  pickupLat?: number | null
  pickupLng?: number | null
  meituanUrl?: string
  taobaoUrl?: string
  deadline?: string | null
}

export const listGroups = (scope: 'pool' | 'mine', query?: GroupListQuery) => {
  const data: Record<string, unknown> = { scope }
  if (query) {
    if (query.lat != null) data.lat = query.lat
    if (query.lng != null) data.lng = query.lng
    if (query.radius != null) data.radius = query.radius
    if (query.page != null) data.page = query.page
    if (query.size != null) data.size = query.size
  }
  return http<GroupSummary[]>({ url: root, method: 'GET', data })
}
export const listManagedGroups = (scope: 'created' | 'joined' | 'hidden', cursor?: string) =>
  http<GroupPage>({ url: root, method: 'GET', data: { scope, limit: 20, ...(cursor ? { cursor } : {}) } })
export const leaveGroup = (id: string, expectedVersion: number, key: string) =>
  http<{ groupId: string; left: boolean; version: number }>({
    url: `${root}/${id}/leave`, method: 'POST', data: { expectedVersion }, header: { 'Idempotency-Key': key },
  })
export const getGroupManagement = (id: string) => http<GroupManagement>({ url: `${root}/${id}/management`, method: 'GET' })
export const updatePublication = (id: string, data: Record<string, unknown>, key: string) =>
  http<GroupManagement>({ url: `${root}/${id}/publication`, method: 'PUT', data, header: { 'Idempotency-Key': key } })
export const manageGroup = (id: string, action: 'pause' | 'resume' | 'cancel' | 'hide' | 'restore' | 'confirm', data: Record<string, unknown>, key: string) =>
  http<GroupManagement>({ url: `${root}/${id}/management/${action}`, method: 'POST', data, header: { 'Idempotency-Key': key } })
export const createGroup = (data: CreateGroupPayload) =>
  http<GroupDetail>({ url: root, method: 'POST', data })
export const getGroup = (id: string) => http<GroupDetail>({ url: `${root}/${id}`, method: 'GET' })
export const joinGroup = (id: string) => http<GroupDetail>({ url: `${root}/${id}/join`, method: 'POST' })
export const readyGroup = (id: string) => http<GroupDetail>({ url: `${root}/${id}/ready`, method: 'POST' })
export const saveGroupCheckout = (id: string, data: CheckoutDraft) =>
  http<GroupDetail>({ url: `${root}/${id}/checkout`, method: 'PUT', data })
export const markGroupOrdered = (
  id: string, data: { platform: CheckoutPlatform; actualAmount: number; orderTail: string },
) => http<GroupDetail>({ url: `${root}/${id}/ordered`, method: 'POST', data })
export const getDeliveryLink = (id: string) =>
  http<{ shareUrl: string; updatedAt: string | null; shareText?: string }>({ url: `${root}/${id}/delivery-link`, method: 'GET' })
export const saveDeliveryLink = (id: string, shareUrl: string) =>
  http<{ shareUrl: string; updatedAt: string | null; shareText?: string }>({ url: `${root}/${id}/delivery-link`, method: 'PUT', data: { shareUrl } })
