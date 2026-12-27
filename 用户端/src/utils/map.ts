export interface GeoPoint {
  lat: number
  lng: number
  address?: string
}

export function isValidCoord(lat?: number | null, lng?: number | null): boolean {
  return typeof lat === 'number' && typeof lng === 'number' &&
    Number.isFinite(lat) && Number.isFinite(lng) &&
    lat >= -90 && lat <= 90 && lng >= -180 && lng <= 180
}

export function formatDistance(meters?: number | null): string {
  if (meters == null || !Number.isFinite(meters)) return '距离未知'
  if (meters < 1000) return `${Math.round(meters)} 米`
  return `${(meters / 1000).toFixed(1)} 公里`
}

export function buildWalkNavigationUrl(lat: number, lng: number, name?: string): string {
  const label = encodeURIComponent(name || '取餐点')
  return `https://uri.amap.com/navigation?to=${lng},${lat},${label}&mode=walk&coordinate=gaode&callnative=0`
}

export function buildMarkerUrl(lat: number, lng: number, name?: string): string {
  const label = encodeURIComponent(name || '取餐点')
  return `https://uri.amap.com/marker?position=${lng},${lat}&name=${label}&coordinate=gaode`
}

export function getCurrentLocation(): Promise<GeoPoint> {
  return new Promise((resolve, reject) => {
    uni.getLocation({
      type: 'gcj02',
      success: (res) => resolve({ lat: res.latitude, lng: res.longitude }),
      fail: () => reject(new Error('定位失败，请检查定位权限或手动选择取餐点')),
    })
  })
}
