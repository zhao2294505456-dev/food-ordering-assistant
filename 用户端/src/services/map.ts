import { http } from '@/utils/http'
import type { GeoPoint } from '@/utils/map'

export interface MapConfig {
  provider: string
  coordinate: string
  searchEnabled: boolean
  webKey: string
  defaultCenter: { lat: number; lng: number } | null
}

export interface GeoResult extends GeoPoint {
  address: string
}

export interface MapBias {
  lat: number
  lng: number
}

export const getMapConfig = () => http<MapConfig>({ url: '/member/map/config', method: 'GET' })

export const geocodeAddress = (address: string, bias?: MapBias | null) =>
  http<GeoResult>({
    url: '/member/map/geocode',
    method: 'GET',
    data: { address, ...(bias ? { lat: bias.lat, lng: bias.lng } : {}) },
  })

export const reverseGeo = (lat: number, lng: number) =>
  http<GeoResult>({ url: '/member/map/reverse', method: 'GET', data: { lat, lng } })
