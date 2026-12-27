import { reactive } from 'vue'
export type PetRole = 'count' | 'track'
export const petPositions = reactive<Record<PetRole, { x: number; y: number }>>({
  count: { x: -1, y: -1 }, track: { x: -1, y: -1 },
})
export const petAnchors = reactive<Record<PetRole, { x: number; y: number }>>({
  count: { x: -1, y: -1 }, track: { x: -1, y: -1 },
})
export const petAsset = (role: PetRole) => `/static/images/${role === 'count' ? 'coucou' : 'dingding'}-egg.webp`
