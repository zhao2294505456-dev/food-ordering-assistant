import type { ProfileDetail, ProfileParams } from '@/types/member'
import { http, resolveAvatarUrl } from '@/utils/http'

/**
 * 获取个人信息（/user/list）
 */
export const getMemberProfileAPI = () => {
  return http<ProfileDetail>({
    method: 'GET',
    url: '/user/info',
  }).then(result => {
    result.data.avatarUrl = resolveAvatarUrl(result.data.avatarUrl)
    return result
  })
}

/**
 * 修改个人信息（ /user/update）
 * @param data 请求体参数
 */
export const putMemberProfileAPI = (data: ProfileParams) => {
  return http<ProfileDetail>({
    method: 'PUT',
    url: '/user/AppUpdate',
    data,
  }).then(result => {
    result.data.avatarUrl = resolveAvatarUrl(result.data.avatarUrl)
    return result
  })
}
