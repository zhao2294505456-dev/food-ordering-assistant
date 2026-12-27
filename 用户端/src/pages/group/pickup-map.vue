<script setup lang="ts">
import { ref, computed, nextTick, onUnmounted } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import { getMapConfig, geocodeAddress, reverseGeo } from '@/services/map'
import { getCurrentLocation, isValidCoord } from '@/utils/map'

const searchKeyword = ref('')
const address = ref('')
const lat = ref<number | null>(null)
const lng = ref<number | null>(null)
const centerLat = ref(0)
const centerLng = ref(0)
const hasCenter = ref(false)
const searchEnabled = ref(false)
const busy = ref(false)

type AddressState = 'empty' | 'resolving' | 'resolved' | 'failed' | 'manual'
const addressState = ref<AddressState>('empty')
const addressFor = ref<{ lat: number; lng: number } | null>(null)
let selectionSeq = 0
const reverseBusy = computed(() => addressState.value === 'resolving')
const addressHint = computed(() => {
  if (addressState.value === 'resolving') return '正在解析地址…'
  if (addressState.value === 'failed') return '地址解析失败，请手动填写或重新选点'
  if (addressState.value === 'manual') {
    return '地址为手动填写，未绑定地图坐标；如需距离排序请重新选点'
  }
  return ''
})

const userLat = ref<number | null>(null)
const userLng = ref<number | null>(null)

// #ifdef H5
// 手机通过 HTTP 局域网地址访问时不是安全上下文，浏览器会拒绝精确定位。
const isInsecureOrigin = ref(window.isSecureContext === false)
// #endif

const markers = computed(() => {
  if (!isValidCoord(lat.value, lng.value)) return [] as any[]
  return [{
    id: 1,
    latitude: lat.value as number,
    longitude: lng.value as number,
    width: 28,
    height: 28,
    callout: { content: address.value || '取餐点', fontSize: 12, color: '#ff6a00' },
  }] as any[]
})

// #ifdef H5
// uni-app 的 H5 map 组件 tap 事件不带经纬度，H5 端改为直接用高德 JS API 渲染并监听点击。
const H5_MAP_ELEMENT_ID = 'h5-amap-container'
let amapInstance: any = null
let amapMarker: any = null
let amapInitPromise: Promise<void> | null = null

function getH5MapKey() {
  const config = (window as any).__uniConfig || {}
  return { key: String(config.aMapKey || ''), securityJsCode: String(config.aMapSecurityJsCode || '') }
}

function loadAmapSdk(): Promise<any> {
  const win = window as any
  if (win.AMap) return Promise.resolve(win.AMap)
  const { key, securityJsCode } = getH5MapKey()
  if (!key) return Promise.reject(new Error('未配置地图 Key'))
  win._AMapSecurityConfig = { ...(win._AMapSecurityConfig || {}), securityJsCode }
  return new Promise((resolve, reject) => {
    const script = document.createElement('script')
    script.src = `https://webapi.amap.com/maps?v=2.0&key=${encodeURIComponent(key)}`
    script.async = true
    script.onload = () => (win.AMap ? resolve(win.AMap) : reject(new Error('地图脚本加载失败')))
    script.onerror = () => reject(new Error('地图脚本加载失败'))
    document.head.appendChild(script)
  })
}

function initH5Map(): Promise<void> {
  if (amapInstance) return Promise.resolve()
  if (amapInitPromise) return amapInitPromise
  amapInitPromise = (async () => {
    try {
      const AMap = await loadAmapSdk()
      await nextTick()
      const host = document.getElementById(H5_MAP_ELEMENT_ID)
      if (!host) return
      // 高德 JS API 只接受真实 div 作为容器，uni-app 的 view 渲染为 uni-view，需要内嵌一个 div。
      const container = document.createElement('div')
      container.style.width = '100%'
      container.style.height = '100%'
      host.appendChild(container)
      amapInstance = new AMap.Map(container, {
        center: [centerLng.value, centerLat.value],
        zoom: 16,
        viewMode: '2D',
      })
      amapInstance.on('click', (event: any) => {
        const point = event?.lnglat
        if (point) applyPoint(point.getLat(), point.getLng())
      })
      updateH5Marker()
    } catch (error) {
      console.log('[h5map] init failed', error)
      uni.showToast({ title: '地图加载失败，可手动填写取餐地址', icon: 'none' })
    } finally {
      amapInitPromise = null
    }
  })()
  return amapInitPromise
}

function updateH5Marker() {
  const AMap = (window as any).AMap
  if (!amapInstance || !AMap || !isValidCoord(lat.value, lng.value)) return
  const position = [lng.value as number, lat.value as number]
  if (!amapMarker) {
    amapMarker = new AMap.Marker({ position, anchor: 'bottom-center' })
    amapInstance.add(amapMarker)
  } else {
    amapMarker.setPosition(position)
  }
  amapInstance.setCenter(position)
}

function clearH5Marker() {
  if (amapInstance && amapMarker) {
    amapInstance.remove(amapMarker)
    amapMarker = null
  }
}

async function ensureH5Map() {
  if (!hasCenter.value) return
  if (amapInstance) {
    updateH5Marker()
    amapInstance.setCenter([centerLng.value, centerLat.value])
    return
  }
  await initH5Map()
  if (amapInstance) {
    updateH5Marker()
    amapInstance.setCenter([centerLng.value, centerLat.value])
  }
}

onUnmounted(() => {
  selectionSeq++
  if (amapInstance) {
    amapInstance.destroy()
    amapInstance = null
    amapMarker = null
  }
})
// #endif

onLoad((options) => {
  const initLat = options?.lat ? Number(options.lat) : null
  const initLng = options?.lng ? Number(options.lng) : null
  if (options?.address) address.value = decodeURIComponent(options.address)
  addressState.value = address.value.trim() ? 'manual' : 'empty'
  loadConfig(initLat, initLng)
})

async function loadConfig(initLat: number | null, initLng: number | null) {
  try {
    const res = await getMapConfig()
    searchEnabled.value = res.data.searchEnabled
    const center = res.data.defaultCenter
    if (isValidCoord(initLat, initLng)) {
      const nextLat = initLat as number
      const nextLng = initLng as number
      lat.value = nextLat
      lng.value = nextLng
      centerLat.value = nextLat
      centerLng.value = nextLng
      hasCenter.value = true
      if (address.value.trim()) {
        // 已有文字和坐标视为一对，进入选点页时不重新逆地址覆盖用户文字。
        addressFor.value = { lat: nextLat, lng: nextLng }
        addressState.value = 'resolved'
        // #ifdef H5
        ensureH5Map()
        // #endif
      } else {
        applyPoint(nextLat, nextLng)
      }
    } else if (center && isValidCoord(center.lat, center.lng)) {
      centerLat.value = center.lat
      centerLng.value = center.lng
      hasCenter.value = true
      // #ifdef H5
      ensureH5Map()
      // 有默认中心时也尝试定位，成功则把地图移到用户真实位置（失败不打扰用户）。
      locate(false)
      // #endif
    } else {
      locate(false)
    }
  } catch {
    if (isValidCoord(initLat, initLng)) {
      const nextLat = initLat as number
      const nextLng = initLng as number
      lat.value = nextLat
      lng.value = nextLng
      centerLat.value = nextLat
      centerLng.value = nextLng
      hasCenter.value = true
      if (address.value.trim()) {
        addressFor.value = { lat: nextLat, lng: nextLng }
        addressState.value = 'resolved'
      } else {
        addressFor.value = null
        addressState.value = 'empty'
      }
      // #ifdef H5
      ensureH5Map()
      // #endif
    }
    locate(false)
  }
}

async function locate(select = true) {
  try {
    const point = await getCurrentLocation()
    centerLat.value = point.lat
    centerLng.value = point.lng
    hasCenter.value = true
    userLat.value = point.lat
    userLng.value = point.lng
    // #ifdef H5
    ensureH5Map()
    // #endif
    if (select) applyPoint(point.lat, point.lng)
  } catch {
    // #ifdef H5
    if (select) {
      uni.showToast({
        title: isInsecureOrigin.value ? 'HTTP 访问无法定位，请手动选点' : '定位失败，可手动选点或填写地址',
        icon: 'none',
      })
    }
    ensureH5Map()
    // #endif
    // #ifndef H5
    if (select) uni.showToast({ title: '定位失败，可手动选点或填写地址', icon: 'none' })
    // #endif
  }
}

function onMapTap(event: any) {
  const { latitude, longitude } = event.detail
  if (isValidCoord(latitude, longitude)) applyPoint(latitude, longitude)
}

function applyPoint(nextLat: number, nextLng: number) {
  if (!isValidCoord(nextLat, nextLng)) return
  const seq = ++selectionSeq
  lat.value = nextLat
  lng.value = nextLng
  centerLat.value = nextLat
  centerLng.value = nextLng
  hasCenter.value = true
  // 新坐标立即生效，旧文字立即失效，等待最新一次逆地址结果回填。
  address.value = ''
  addressFor.value = null
  addressState.value = 'resolving'
  // #ifdef H5
  ensureH5Map()
  // #endif
  void reverseAddress(nextLat, nextLng, seq)
}

async function reverseAddress(nextLat: number, nextLng: number, seq: number) {
  if (seq !== selectionSeq) return
  if (!searchEnabled.value) {
    addressState.value = 'failed'
    addressFor.value = null
    return
  }
  try {
    const res = await reverseGeo(nextLat, nextLng)
    if (seq !== selectionSeq) return
    const text = (res.data?.address || '').trim()
    if (!text) {
      address.value = ''
      addressFor.value = null
      addressState.value = 'failed'
      return
    }
    address.value = text
    addressFor.value = { lat: nextLat, lng: nextLng }
    addressState.value = 'resolved'
  } catch {
    if (seq !== selectionSeq) return
    address.value = ''
    addressFor.value = null
    addressState.value = 'failed'
  }
}

function onAddressInput(event: any) {
  const value = String(event?.detail?.value ?? address.value ?? '')
  // 手动输入后，文字和地图坐标不再绑定；未返回的逆地址结果也不能覆盖。
  selectionSeq++
  lat.value = null
  lng.value = null
  addressFor.value = null
  addressState.value = value.trim() ? 'manual' : 'empty'
  // #ifdef H5
  clearH5Marker()
  // #endif
}

async function search() {
  const keyword = searchKeyword.value.trim()
  if (!keyword) return
  if (!searchEnabled.value) {
    uni.showToast({ title: '地图搜索未开启，可手动选点', icon: 'none' })
    return
  }
  busy.value = true
  try {
    const bias = isValidCoord(userLat.value, userLng.value)
      ? { lat: userLat.value as number, lng: userLng.value as number }
      : hasCenter.value
        ? { lat: centerLat.value, lng: centerLng.value }
        : null
    const res = await geocodeAddress(keyword, bias)
    const nextLat = Number(res.data.lat)
    const nextLng = Number(res.data.lng)
    if (!isValidCoord(nextLat, nextLng)) {
      uni.showToast({ title: '未找到该地点，请换个关键词或手动选点', icon: 'none' })
      return
    }
    // 搜索结果一次性写入坐标和文字，并让之前的逆地址请求失效。
    selectionSeq++
    lat.value = nextLat
    lng.value = nextLng
    centerLat.value = nextLat
    centerLng.value = nextLng
    hasCenter.value = true
    address.value = (res.data.address || keyword).trim()
    addressFor.value = { lat: nextLat, lng: nextLng }
    addressState.value = 'resolved'
    // #ifdef H5
    ensureH5Map()
    // #endif
    searchKeyword.value = ''
  } catch {
    // 接口异常提示已由 http 层弹出，保留手动选点。
  } finally {
    busy.value = false
  }
}

function confirm() {
  if (reverseBusy.value) {
    uni.showToast({ title: '地址解析中，请稍候', icon: 'none' })
    return
  }
  const text = address.value.trim()
  if (!text) {
    uni.showToast({ title: '请填写取餐点地址', icon: 'none' })
    return
  }
  if ((lat.value == null) !== (lng.value == null)) {
    uni.showToast({ title: '坐标不完整，请重新选点', icon: 'none' })
    return
  }
  if (isValidCoord(lat.value, lng.value)
    && (!addressFor.value
      || addressFor.value.lat !== lat.value
      || addressFor.value.lng !== lng.value)) {
    uni.showToast({ title: '地址与当前坐标不匹配，请重新选点或稍候', icon: 'none' })
    return
  }
  selectionSeq++
  uni.$emit('campus-pickup-selected', { address: text, lat: lat.value, lng: lng.value })
  uni.navigateBack()
}
</script>

<template>
  <view class="page">
    <view class="search-row">
      <input v-model="searchKeyword" class="search-input" placeholder="搜索楼栋、校门或店铺" confirm-type="search" @confirm="search" />
      <button class="search-btn" :disabled="busy" @tap="search">搜索</button>
    </view>

    <!-- #ifdef H5 -->
    <view v-if="hasCenter" class="map-box">
      <view id="h5-amap-container" class="map"></view>
      <view class="map-tip">点击地图选择共同取餐点</view>
    </view>
    <view v-else class="map-off">暂无法加载地图，可在下方手动填写取餐地址</view>
    <view v-if="isInsecureOrigin" class="map-note">
      当前为 HTTP 局域网访问，手机浏览器无法精确定位；请点击地图手动选点，或改用 HTTPS 访问。
    </view>
    <!-- #endif -->
    <!-- #ifndef H5 -->
    <view v-if="hasCenter" class="map-box">
      <map
        class="map"
        :latitude="centerLat"
        :longitude="centerLng"
        :scale="16"
        :markers="markers"
        show-location
        @tap="onMapTap"
      />
      <view class="map-tip">点击地图选择共同取餐点</view>
    </view>
    <view v-else class="map-off">暂无法加载地图，可在下方手动填写取餐地址</view>
    <!-- #endif -->

    <view class="actions">
      <button class="ghost" @tap="locate(true)">重新定位到我</button>
    </view>

    <view class="form">
      <text class="label">取餐点地址</text>
      <input
        v-model="address"
        class="text-input"
        maxlength="120"
        :placeholder="reverseBusy ? '正在解析地址…' : '例如：杏苑1栋楼下'"
        @input="onAddressInput"
      />
      <view class="coord">
        坐标：{{ isValidCoord(lat, lng) ? `${lat?.toFixed(6)}, ${lng?.toFixed(6)}` : '未选点，将仅保存文字地址' }}
      </view>
      <view v-if="addressHint" class="coord hint">{{ addressHint }}</view>
    </view>

    <button class="primary" :disabled="reverseBusy" @tap="confirm">
      {{ reverseBusy ? '地址解析中…' : '确认取餐点' }}
    </button>
  </view>
</template>

<style scoped>
.page {
  min-height: 100vh;
  max-width: 960rpx;
  margin: 0 auto;
  padding: 48rpx 36rpx 60rpx;
  box-sizing: border-box;
  background: #FAF8F4;
  color: #292520;
}
.search-row {
  display: flex;
  gap: 16rpx;
  margin-bottom: 20rpx;
}
.search-input {
  flex: 1;
  height: 88rpx;
  padding: 0 22rpx;
  background: #fff;
  border: 1rpx solid #eee8dc;
  border-radius: 14rpx;
  box-sizing: border-box;
  font-size: 27rpx;
  color: #292520;
}
.search-btn {
  width: 160rpx;
  height: 88rpx;
  line-height: 88rpx;
  padding: 0;
  border-radius: 16rpx;
  background: #B84F20;
  color: #FFFFFF;
  font-size: 27rpx;
  font-weight: 600;
}
.map-box {
  position: relative;
  width: 100%;
  height: 480rpx;
  background: #fff;
  border: 1rpx solid #E9E4DD;
  border-radius: 28rpx;
  overflow: hidden;
}
.map {
  width: 100%;
  height: 100%;
}
.map-tip {
  position: absolute;
  left: 24rpx;
  bottom: 20rpx;
  padding: 10rpx 20rpx;
  background: rgba(48, 42, 30, 0.72);
  color: #fff;
  border-radius: 12rpx;
  font-size: 24rpx;
}
.map-off {
  padding: 40rpx 24rpx;
  text-align: center;
  color: #6F6962;
  background: #fff;
  border: 1rpx solid #E9E4DD;
  border-radius: 28rpx;
  font-size: 26rpx;
}
.map-note {
  margin-top: 16rpx;
  padding: 16rpx 20rpx;
  background: #fff3ce;
  color: #85621d;
  border: 1rpx solid #f1e6be;
  border-radius: 14rpx;
  font-size: 24rpx;
  line-height: 1.6;
}
.actions {
  margin: 20rpx 0;
}
.ghost {
  background: #fff;
  color: #A3471C;
  border: 1rpx solid #E9E4DD;
  border-radius: 16rpx;
  font-size: 28rpx;
  line-height: 76rpx;
}
.form {
  background: #fff;
  border: 1rpx solid #E9E4DD;
  border-radius: 28rpx;
  padding: 32rpx;
  margin-bottom: 24rpx;
}
.label {
  display: block;
  font-size: 26rpx;
  color: #292520;
  margin-bottom: 12rpx;
}
.text-input {
  width: 100%;
  height: 88rpx;
  padding: 0 22rpx;
  background: #FAF8F4;
  border: 1rpx solid #eee8dc;
  border-radius: 14rpx;
  box-sizing: border-box;
  font-size: 27rpx;
  color: #292520;
}
.coord {
  margin-top: 16rpx;
  font-size: 24rpx;
  color: #918977;
}
.hint {
  color: #a86a00;
}
.primary {
  margin-top: 8rpx;
  background: #B84F20;
  color: #FFFFFF;
  border-radius: 16rpx;
  font-size: 29rpx;
  line-height: 90rpx;
}
button::after { border: 0; }
</style>
<style>
page { min-height: 100%; background: #FAF8F4; }
</style>
