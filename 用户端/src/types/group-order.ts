export type GroupStatus = 'OPEN' | 'READY' | 'ORDERED' | 'COMPLETED' | 'CANCELLED'
export type CheckoutPlatform = 'meituan' | 'taobao'

export interface GroupSummary {
  expired?: boolean
  id: string
  ownerId: number
  ownerName: string
  shopName: string
  demand: string
  pickupPoint: string
  pickupLat: number | null
  pickupLng: number | null
  distanceMeters: number | null
  status: GroupStatus
  memberCount: number
  createdAt: string
  deadline: string | null
}

export interface GroupOrder {
  id: string
  ownerId: number
  shopName: string
  demand: string
  pickupPoint: string
  pickupLat: number | null
  pickupLng: number | null
  status: GroupStatus
  meituanUrl: string
  taobaoUrl: string
  draftActualAmount: number | null
  draftOrderTail: string | null
  orderedPlatform: CheckoutPlatform | null
  actualAmount: number | null
  orderTail: string | null
  deadline: string | null
  managementVersion: number
}

export interface GroupSelection {
  id: string
  groupId: string
  userId: number
  displayName: string
  name: string
  specification: string
  quantity: number
  unitPrice: number
  version: number
}

export interface SelectionDraft {
  name: string
  specification: string
  quantity: number
  unitPrice: number
  version?: number
}

export interface GroupMember {
  userId: number
  displayName: string
  joinedAt: string
  avatarUrl?: string | null
}

export interface GroupDetail {
  order: GroupOrder
  members: GroupMember[]
  items: GroupSelection[]
}

export interface CheckoutDraft {
  meituanUrl: string
  taobaoUrl: string
  draftActualAmount: number | null
  draftOrderTail: string
  expectedVersion: number
}

export interface GroupManagement {
  expired?: boolean
  version: number
  revision: number
  recruitmentPaused: boolean
  hiddenForOwner: boolean
  pendingConfirmations: number
  confirmedByMe: boolean
  cancelReason: string | null
  canceledAt: string | null
  publication: { shopName: string; demand: string; pickupPoint: string; deadline: string | null; meituanUrl: string; taobaoUrl: string }
  availableActions: string[]
}

export interface GroupPage { items: GroupSummary[]; nextCursor: string | null; hasMore: boolean }
