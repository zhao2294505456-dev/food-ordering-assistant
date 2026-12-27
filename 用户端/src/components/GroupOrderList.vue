<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref } from 'vue'
import { useMemberStore } from '@/stores'
import { createGroup, joinGroup, listGroups, listManagedGroups } from '@/services/group-order'
import { groupStatusText, normalizeCheckoutLink } from '@/utils/checkout'
import { getCurrentLocation, formatDistance, isValidCoord } from '@/utils/map'
import type { GroupSummary } from '@/types/group-order'
import AccessibleAction from './AccessibleAction.vue'
import { petAsset } from '@/utils/twin-pets'

const props = defineProps<{ mine?: boolean }>()
const member = useMemberStore()
const loggedIn = computed(() => !!member.profile?.token)
const groups = ref<GroupSummary[]>([])
const scope = ref<'created' | 'joined' | 'hidden'>('created')
const nextCursor = ref<string | null>(null)
const pageExtended = ref(false)
const busy = ref(false)
const error = ref('')
const showForm = ref(false)
const composerVisible = computed(() => {
  // 网站统一从底部加号发布；其他端保留原有入口。
  let visible = !props.mine
  // #ifdef H5
  visible = visible && showForm.value
  // #endif
  return visible
})
const emptyForm = () => ({
  shopName: '', demand: '', pickupPoint: '',
  pickupLat: null as number | null, pickupLng: null as number | null,
  platform: 'meituan' as 'meituan' | 'taobao', link: '', date: '', time: '',
})
const form = ref(emptyForm())
const pickupManual = ref(false)
let applyingPickupSelection = false
const pickupHint = computed(() => {
  if (!form.value.pickupPoint.trim()) return '请填写取餐点地址'
  if (pickupManual.value) {
    return '已改为手动地址，未绑定地图坐标；如需距离排序请重新地图选点'
  }
  if (isValidCoord(form.value.pickupLat, form.value.pickupLng)) {
    return '已绑定地图坐标，大厅将按距离排序'
  }
  return '未选点，将仅保存文字地址'
})
const today = new Date().toLocaleDateString('sv-SE')

const userLat = ref<number | null>(null)
const userLng = ref<number | null>(null)
const locationNote = ref('')
const radius = ref<number | null>(null)
const radiusOptions = [
  { label: '全部', value: null as number | null },
  { label: '500米', value: 500 as number | null },
  { label: '1公里', value: 1000 as number | null },
  { label: '2公里', value: 2000 as number | null },
]
const PAGE_SIZE = 20
const page = ref(1)
const hasMore = ref(true)
const loadingMore = ref(false)
const refreshing = ref(false)

let timer: ReturnType<typeof setInterval> | undefined
let generation = 0
let locationPromise: Promise<void> | null = null

async function refresh() {
  if (!loggedIn.value || busy.value) return
  const current = ++generation
  page.value = 1
  hasMore.value = true
  refreshing.value = true
  const query = {
    ...(props.mine ? {} : {
      lat: userLat.value,
      lng: userLng.value,
      radius: radius.value,
    }),
    page: 1,
    size: PAGE_SIZE,
  }
  try {
    if (props.mine) {
      const selected = scope.value
      const result = await listManagedGroups(selected)
      if (current !== generation) return
      const pageResult = result.data as import('@/types/group-order').GroupPage
      groups.value = pageResult.items
      nextCursor.value = pageResult.nextCursor
      pageExtended.value = false
    } else {
      const result = await listGroups('pool', query)
      if (current !== generation) return
      groups.value = result.data
      hasMore.value = result.data.length === PAGE_SIZE
    }
    error.value = ''
  } catch {
    if (current === generation) error.value = '暂时无法加载，请确认后端服务与数据库已启动，然后重试。'
  } finally {
    if (current === generation) refreshing.value = false
  }
}

function changeScope(value: 'created' | 'joined' | 'hidden') {
  if (busy.value) return
  scope.value = value; groups.value = []; nextCursor.value = null; pageExtended.value = false; generation++; void refresh()
}
async function loadMore() {
  if (busy.value) return
  if (props.mine) {
    if (!nextCursor.value) return
    const selected = scope.value; const cursor = nextCursor.value; generation++; busy.value = true
    try {
      const pageResult = (await listManagedGroups(selected, cursor)).data
      if (selected !== scope.value) return
      const seen = new Set(groups.value.map((item) => item.id))
      groups.value.push(...pageResult.items.filter((item) => !seen.has(item.id)))
      nextCursor.value = pageResult.nextCursor
      pageExtended.value = true
      error.value = ''
    } catch { error.value = '加载更多失败，请检查网络后重试。' }
    finally { busy.value = false }
    return
  }
  if (refreshing.value || loadingMore.value || !hasMore.value) return
  loadingMore.value = true
  const current = generation
  const nextPage = page.value + 1
  try {
    const result = await listGroups('pool', {
      lat: userLat.value,
      lng: userLng.value,
      radius: radius.value,
      page: nextPage,
      size: PAGE_SIZE,
    })
    if (current !== generation) return
    const seen = new Set(groups.value.map(group => group.id))
    groups.value = [...groups.value, ...result.data.filter(group => !seen.has(group.id))]
    page.value = nextPage
    hasMore.value = result.data.length === PAGE_SIZE
  } catch {
    // http 层已提示，保留当前列表
  } finally {
    loadingMore.value = false
  }
}

function initLocation(): Promise<void> {
  if (props.mine) return Promise.resolve()
  if (locationPromise) return locationPromise
  locationPromise = (async () => {
    try {
      const point = await getCurrentLocation()
      userLat.value = point.lat
      userLng.value = point.lng
      locationNote.value = '已按你的位置估算直线距离'
      void refresh()
    } catch {
      userLat.value = null
      userLng.value = null
      radius.value = null
      locationNote.value = '定位未开启，暂不显示距离，可在发布时手动选点'
      void refresh()
    } finally {
      locationPromise = null
    }
  })()
  return locationPromise
}

function setRadius(value: number | null) {
  radius.value = value
  void refresh()
}

function onPickupSelected(payload: { address: string; lat: number | null; lng: number | null }) {
  applyingPickupSelection = true
  form.value.pickupPoint = payload.address
  form.value.pickupLat = payload.lat
  form.value.pickupLng = payload.lng
  pickupManual.value = !isValidCoord(payload.lat, payload.lng) && !!payload.address.trim()
  nextTick(() => { applyingPickupSelection = false })
}

function onPickupInput() {
  if (applyingPickupSelection) return
  if (!isValidCoord(form.value.pickupLat, form.value.pickupLng)) return
  form.value.pickupLat = null
  form.value.pickupLng = null
  pickupManual.value = true
}

function choosePickup() {
  const hasCoords = isValidCoord(form.value.pickupLat, form.value.pickupLng)
  const parts = [
    hasCoords ? `lat=${form.value.pickupLat}` : '',
    hasCoords ? `lng=${form.value.pickupLng}` : '',
    form.value.pickupPoint ? `address=${encodeURIComponent(form.value.pickupPoint)}` : '',
  ].filter(Boolean)
  uni.navigateTo({ url: `/pages/group/pickup-map${parts.length ? '?' + parts.join('&') : ''}` })
}

function start() {
  if (!loggedIn.value) {
    groups.value = []
    uni.reLaunch({ url: '/pages/login/login' })
    return
  }
  void refresh()
  void initLocation()
  if (timer) clearInterval(timer)
  timer = setInterval(() => {
    if (props.mine) {
      if (!pageExtended.value) void refresh()
    } else if (page.value === 1 && !loadingMore.value && !refreshing.value) void refresh()
  }, 10000)
}
function stop() {
  generation++
  if (timer) clearInterval(timer)
}
// 选点页是“先 emit 再 navigateBack”，页面 onHide 时不能移除监听，否则返回后收不到回填事件。
onMounted(() => {
  uni.$off('campus-pickup-selected', onPickupSelected)
  uni.$on('campus-pickup-selected', onPickupSelected)
  start()
})
onUnmounted(() => {
  uni.$off('campus-pickup-selected', onPickupSelected)
  stop()
})
const importantForm = computed(() => showForm.value || busy.value)
function openComposer() {
  if (!loggedIn.value) { uni.reLaunch({ url: '/pages/login/login' }); return }
  if (busy.value || props.mine) return
  showForm.value = true
  void nextTick(() => {
    // #ifdef H5
    document.getElementById('group-composer')?.scrollIntoView({ block: 'start', behavior: 'smooth' })
    // #endif
  })
}
defineExpose({ start, stop, importantForm, openComposer })

async function submit() {
  if (!form.value.shopName.trim() || !form.value.demand.trim() || !form.value.pickupPoint.trim()) {
    uni.showToast({ title: '请填写店名、需求和取餐地点', icon: 'none' }); return
  }
  busy.value = true
  try {
    if (!!form.value.date !== !!form.value.time) throw new Error('请选择完整的截止日期和时间')
    const link = normalizeCheckoutLink(form.value.link, form.value.platform)
    const result = await createGroup({
      shopName: form.value.shopName,
      demand: form.value.demand,
      pickupPoint: form.value.pickupPoint,
      pickupLat: form.value.pickupLat,
      pickupLng: form.value.pickupLng,
      meituanUrl: form.value.platform === 'meituan' ? link : '',
      taobaoUrl: form.value.platform === 'taobao' ? link : '',
      deadline: form.value.date ? `${form.value.date}T${form.value.time}:00` : null,
    })
    showForm.value = false
    form.value = emptyForm()
    pickupManual.value = false
    uni.navigateTo({ url: `/pages/group/detail?id=${result.data.order.id}` })
  } catch (reason) { if (reason instanceof Error) uni.showToast({ title: reason.message, icon: 'none' }) } finally { busy.value = false }
}

async function enter(group: GroupSummary) {
  if (busy.value) return
  busy.value = true
  try {
    if (!props.mine && group.ownerId !== member.profile?.id) await joinGroup(group.id)
    uni.navigateTo({ url: `/pages/group/detail?id=${group.id}` })
  } catch { /* 请求工具显示具体原因 */ } finally { busy.value = false }
}
</script>

<template>
  <view class="group-list" :class="{ 'mine-list': mine }">
    <view class="hero" :class="{ 'lobby-hero': !mine }">
      <view class="hero-copy">
        <view v-if="!mine" class="lobby-brand"><view class="lobby-brand-mark">拼</view><text class="eyebrow">校园拼单助手</text></view>
        <text v-else class="eyebrow">校园拼单助手</text>
        <view class="headline">{{ mine ? '和搭子一起，省一点' : '凑够起送，一起分配送费' }}</view>
        <view class="intro">同一家店 · 同一时间 · 同一个取餐点</view>
      </view>
      <view v-if="!mine" class="lobby-mascots">
        <view class="lobby-mascot">
          <image class="lobby-mascot-image" :src="petAsset('count')" mode="aspectFit" aria-hidden="true" />
          <text class="lobby-mascot-name">凑凑</text>
        </view>
        <view class="lobby-mascot">
          <image class="lobby-mascot-image" :src="petAsset('track')" mode="aspectFit" aria-hidden="true" />
          <text class="lobby-mascot-name">盯盯</text>
        </view>
      </view>
    </view>
    <view v-if="!loggedIn" class="panel empty">
      <view>登录后发布需求，或加入同学的拼单。</view>
      <navigator url="/pages/login/login" class="primary login">登录 / 注册</navigator>
    </view>
    <template v-else>
      <view v-if="!mine" class="filter-row">
        <text class="meta">{{ locationNote }}</text>
        <view class="chips">
          <button
            v-for="opt in radiusOptions"
            :key="opt.label"
            class="chip"
            :class="{ active: radius === opt.value }"
            :disabled="!userLat && opt.value !== null"
            @tap="setRadius(opt.value)"
          >{{ opt.label }}</button>
        </view>
      </view>
      <view v-if="composerVisible" id="group-composer" class="panel">
        <view class="between"><text class="section-title">发布拼单</text><button class="text-button" @tap="showForm = !showForm">{{ showForm ? '收起' : '发布拼单' }}</button></view>
        <view class="meta" style="margin-top: 16rpx;">有一位搭子加入就能确认下单，也可以继续等更多人一起拼，人数不设上限。</view>
        <view v-if="showForm" class="form">
          <text class="label">店铺名称</text><input v-model="form.shopName" maxlength="80" placeholder="例如：学校东门张亮麻辣烫" />
          <text class="label">你想怎么拼</text><textarea v-model="form.demand" maxlength="1000" placeholder="例如：美团还差8元起送，今晚6点吃，不要香菜。请写明平台与需求。" />
          <text class="label">共同取餐地点</text>
          <view class="between pickup-row">
            <input v-model="form.pickupPoint" maxlength="120" placeholder="例如：杏苑1栋楼下" @input="onPickupInput" />
            <button class="text-button map-pick" @tap="choosePickup">地图选点</button>
          </view>
          <view class="meta">{{ pickupHint }}</view>
          <text class="label">店铺链接（可选，成员可打开看菜单）</text>
          <view class="between"><button class="text-button" @tap="form.platform = 'meituan'">{{ form.platform === 'meituan' ? '✓ ' : '' }}美团外卖</button><button class="text-button" @tap="form.platform = 'taobao'">{{ form.platform === 'taobao' ? '✓ ' : '' }}淘宝闪购</button></view>
          <textarea v-model="form.link" maxlength="6000" placeholder="粘贴店铺分享链接或含链接的文案；也可在发布后补充" />
          <text class="label">截止选餐时间（可选）</text>
          <view class="deadline-pickers"><picker mode="date" :start="today" @change="form.date = $event.detail.value"><view>{{ form.date || '选择日期' }}</view></picker><picker mode="time" @change="form.time = $event.detail.value"><view>{{ form.time || '选择时间' }}</view></picker><button v-if="form.date || form.time" class="text-button" @tap="form.date = ''; form.time = ''">清除</button></view>
          <button class="primary submit" :disabled="busy" @tap="submit">发布并等待搭子</button>
        </view>
      </view>
      <view v-if="mine" class="scope-tabs">
        <AccessibleAction v-for="item in [{key:'created',label:'我发起'}, {key:'joined',label:'我参与'}, {key:'hidden',label:'已移除'}]" :key="item.key" class="scope-tab" :class="{ active: scope === item.key }" :disabled="busy" :aria-pressed="scope === item.key" @activate="changeScope(item.key as 'created' | 'joined' | 'hidden')">{{ item.label }}</AccessibleAction>
      </view>
      <view class="list-heading between"><text class="section-title">{{ mine ? (scope === 'created' ? '我发起的拼单' : scope === 'joined' ? '我参与的拼单' : '已移除的拼单') : '正在找搭子' }}</text><AccessibleAction class="text-button" @activate="refresh">刷新</AccessibleAction></view>
      <view v-if="error" class="notice">{{ error }}</view>
      <view v-else-if="!groups.length" class="panel empty">{{ mine ? '这个列表暂时没有拼单。' : '暂时没有拼单，发布你的第一条需求吧。' }}</view>
      <view v-for="group in groups" :key="group.id" class="panel order-card">
        <view class="between"><text class="shop">{{ group.shopName }}</text><text class="status">{{ group.expired ? '已截止' : groupStatusText[group.status] }}</text></view>
        <view class="demand">{{ group.demand }}</view>
        <view class="meta">取餐点：{{ group.pickupPoint }}<text v-if="!mine && userLat != null && userLng != null"> · {{ formatDistance(group.distanceMeters) }}</text></view>
        <view v-if="group.deadline" class="meta">截止（北京时间）：{{ group.deadline.replace('T', ' ') }}</view>
        <view class="between bottom"><text class="meta">{{ group.ownerName }}发起 · {{ group.memberCount }}人参与</text><AccessibleAction class="primary small" :disabled="busy" :aria-label="`${mine || group.ownerId === member.profile?.id ? '查看拼单' : '加入并查看'}：${group.shopName}`" @activate="enter(group)">{{ mine || group.ownerId === member.profile?.id ? '查看拼单' : '加入并查看' }}</AccessibleAction></view>
      </view>
      <AccessibleAction v-if="mine && nextCursor" class="secondary" :disabled="busy" @activate="loadMore">加载更多</AccessibleAction>
      <view v-else-if="!mine && groups.length" class="load-more">
        <button v-if="hasMore" class="primary small" :disabled="busy || loadingMore || refreshing" @tap="loadMore">
          {{ loadingMore ? '加载中…' : '加载更多' }}
        </button>
        <text v-else class="meta">没有更多了</text>
      </view>
    </template>
  </view>
</template>

<style scoped lang="scss">
.group-list { padding: 28rpx; padding-bottom: 180rpx; color: #292520; }
.scope-tabs { display: flex; gap: 8px; flex-wrap: wrap; margin: 16px 0 20px; }
.scope-tab { box-sizing: border-box; display: flex; align-items: center; justify-content: center; min-height: 44px; padding: 0 18px; margin: 0; border: 1px solid #EEEEEE; border-radius: 10px; background: #FFFFFF; color: #555555; font-size: 14px; line-height: 1.4; }
.scope-tab::after { border: 0; }
.scope-tab.active { background: #F4C542; border-color: #F4C542; color: #242424; font-weight: 600; }
.scope-tab:focus-visible { outline: 2px solid #242424; outline-offset: 3px; }
.scope-tab[disabled] { opacity: .55; }
.hero { padding: 20rpx 4rpx 38rpx; }
.eyebrow { font-size: 24rpx; color: #A3471C; }
.headline { font-size: 42rpx; font-weight: 700; margin: 12rpx 0; line-height: 1.35; }
.intro, .meta { font-size: 24rpx; color: #6F6962; }
.panel { padding: 28rpx; background: #fff; border: 1rpx solid #E9E4DD; border-radius: 24rpx; margin-bottom: 22rpx; }
.between { display: flex; align-items: center; justify-content: space-between; gap: 18rpx; }
.section-title, .shop { font-size: 30rpx; font-weight: 600; }
.primary { background: #B84F20; color: #FFFFFF; border-radius: 16rpx; font-size: 28rpx; margin: 0; }
.primary::after, .text-button::after { border: 0; }
.small { padding: 0 22rpx; line-height: 68rpx; font-size: 25rpx; flex-shrink: 0; }
.form { margin-top: 24rpx; }
.deadline-pickers { display: flex; gap: 16rpx; align-items: center; flex-wrap: wrap; }.deadline-pickers picker { background: #FAF8F4; border-radius: 14rpx; padding: 20rpx; font-size: 26rpx; }
.label { display: block; font-size: 25rpx; margin: 22rpx 0 12rpx; }
input, textarea { box-sizing: border-box; width: 100%; background: #FAF8F4; border-radius: 14rpx; padding: 22rpx; font-size: 27rpx; }
input { height: 84rpx; } textarea { height: 150rpx; }
.submit { margin-top: 26rpx; }
.list-heading { margin: 30rpx 4rpx 22rpx; }
.text-button { font-size: 25rpx; margin: 0; background: transparent; color: #A3471C; padding: 0 12rpx; }
.map-pick { flex-shrink: 0; color: #B84F20; }
.demand { font-size: 28rpx; white-space: pre-wrap; word-break: break-word; margin: 22rpx 0; }
.shop { word-break: break-word; flex: 1; }
.status { background: #FFF0E5; color: #A3471C; font-size: 22rpx; padding: 8rpx 14rpx; border-radius: 10rpx; flex-shrink: 0; }
.bottom { margin-top: 24rpx; }
.notice { padding: 24rpx; background: #fff0e8; font-size: 25rpx; border-radius: 16rpx; }
.empty { color: #6F6962; text-align: center; font-size: 27rpx; line-height: 1.8; }
.login { display: block; margin-top: 22rpx; padding: 14rpx; }
.load-more { padding: 10rpx 0 30rpx; text-align: center; }
.load-more .primary { display: inline-block; padding: 0 32rpx; }
.filter-row { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; flex-wrap: wrap; margin-bottom: 22rpx; }
.chips { display: flex; gap: 12rpx; flex-wrap: wrap; }
.chip { font-size: 24rpx; padding: 0 20rpx; line-height: 60rpx; border-radius: 14rpx; background: #fff; color: #A3471C; margin: 0; }
.chip.active { background: #B84F20; color: #FFFFFF; }
.chip:disabled { opacity: 0.5; }
.pickup-row { gap: 16rpx; }
.pickup-row input { flex: 1; }
.mine-list { padding: 24px 20px 40px; color: #242424; }
.mine-list .hero { padding: 8px 0 28px; }
.mine-list .eyebrow { color: #757575; font-size: 13px; }
.mine-list .headline { font-size: clamp(24px, 3vw, 32px); line-height: 1.4; margin: 8px 0 10px; }
.mine-list .intro, .mine-list .meta { color: #757575; font-size: 13px; line-height: 1.8; }
.mine-list .panel { border-color: #EEEEEE; border-radius: 16px; padding: 20px; margin-bottom: 16px; }
.mine-list .section-title, .mine-list .shop { font-size: 18px; }
.mine-list .list-heading { margin: 24px 0 16px; }
.mine-list .text-button { color: #555555; font-size: 13px; min-height: 44px; display: flex; align-items: center; padding: 0 12px; }
.mine-list .primary { background: #F4C542; color: #242424; font-size: 14px; border-radius: 10px; font-weight: 600; }
.mine-list .small { min-height: 44px; line-height: 44px; padding: 0 18px; }
.mine-list .demand { font-size: 15px; line-height: 1.8; margin: 16px 0; }
.mine-list .status { background: #FFF7D8; color: #5C4A13; font-size: 12px; padding: 5px 9px; border-radius: 7px; }
.mine-list .empty { font-size: 14px; line-height: 1.8; color: #757575; }
.mine-list .secondary { min-height: 44px; font-size: 14px; color: #555555; border: 1px solid #EEEEEE; background: #FFFFFF; border-radius: 10px; }
@media (max-width: 480px) {
  .mine-list { padding: 20px 16px 32px; }
  .mine-list .panel { padding: 16px; }
  .mine-list .bottom .meta { flex: 1; min-width: 0; }
  .scope-tab { flex: 1; padding: 0 12px; }
}
</style>
