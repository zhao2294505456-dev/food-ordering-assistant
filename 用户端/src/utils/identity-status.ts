import type { IdentityStatus } from '@/services/identity'

export function identityStatusLabel(status: IdentityStatus | null) {
  switch (status) {
    case 'NONE':
      return '待提交'
    case 'PENDING':
      return '审核中'
    case 'APPROVED':
      return '材料审核通过'
    case 'REJECTED':
      return '未通过，待修改'
    default:
      return '状态暂不可用'
  }
}
export const identityNeedsAttention = (status: IdentityStatus | null) =>
  status === 'NONE' || status === 'REJECTED'
