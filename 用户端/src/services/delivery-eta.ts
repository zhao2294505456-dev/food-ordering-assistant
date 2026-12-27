import { http } from '@/utils/http'

export interface DeliveryEta {
  available: boolean
  etaStart: string | null
  etaEnd: string | null
  source: string
  screenshotAt: string | null
  version: number
  updatedAt: string | null
  serverNow: string
}
export interface EtaRecognition {
  recognitionId: string
  etaStart: string | null
  etaEnd: string | null
  warning: string
  method: string
}
const root = (id: string) => `/member/group-orders/${id}/delivery-eta`
export const getDeliveryEta = (id: string) => http<DeliveryEta>({ url: root(id), method: 'GET' })
export const saveDeliveryEta = (id: string, data: { expectedVersion: number; etaStart: string; etaEnd: string; recognitionId?: string }) =>
  http<DeliveryEta>({ url: root(id), method: 'PUT', data })
export const clearDeliveryEta = (id: string, version: number) => http<DeliveryEta>({ url: `${root(id)}?version=${version}`, method: 'DELETE' })
export const recognizeDeliveryEta = (id: string, filePath: string) => new Promise<EtaRecognition>((resolve, reject) => {
  uni.uploadFile({
    url: `${root(id)}/recognize`, filePath, name: 'file', timeout: 90000,
    success(response) {
      try {
        const result = JSON.parse(response.data)
        if (result.code === '200') resolve(result.data)
        else reject(new Error(result.msg || '识别失败，请对照截图手动填写'))
      } catch { reject(new Error('无法读取识别结果，请重试或手动填写')) }
    },
    fail() { reject(new Error('上传失败，请检查连接后重试')) },
  })
})
