<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { clearDeliveryEta, getDeliveryEta, recognizeDeliveryEta, saveDeliveryEta } from '@/services/delivery-eta'
import type { DeliveryEta } from '@/services/delivery-eta'
import type { GroupStatus } from '@/types/group-order'
import { etaCountdown, etaTimestamp } from '@/utils/delivery-eta'

const props = defineProps<{ groupId: string; owner: boolean; status: GroupStatus; shopName: string; pickupPoint: string }>()
const state = ref<DeliveryEta>()
const busy = ref(false), dirty = ref(false), editing = ref(false)
const error = ref(''), warning = ref(''), recognitionId = ref('')
const form = ref({ date: '', start: '', endDate: '', end: '' })
const now = ref(Date.now()), offset = ref(0)
const editingVersion = ref(0)
const editable = computed(() => props.owner && props.status === 'ORDERED')
const countdown = computed(() => etaCountdown(state.value?.etaStart || null, state.value?.etaEnd || null, now.value + offset.value, ['COMPLETED', 'CANCELLED'].includes(props.status)))
let timer: ReturnType<typeof setInterval> | undefined
let generation = 0, ticks = 0
function readError(reason: unknown) {
  return reason instanceof Error ? reason.message : (reason as { data?: { msg?: string } })?.data?.msg || '操作失败，请重试'
}
function hydrate(value: DeliveryEta) {
  state.value = value
  const server = etaTimestamp(value.serverNow)
  if (Number.isFinite(server)) offset.value = server - Date.now()
}
async function load() {
  if (busy.value) return
  const id = props.groupId, current = ++generation
  try {
    const result = await getDeliveryEta(id)
    if (current === generation && id === props.groupId) { hydrate(result.data); error.value = '' }
  } catch (reason) { if (current === generation) error.value = readError(reason) }
}
function setFields(start?: string | null, end?: string | null) {
  const first = (start || '').replace(' ', 'T'), last = (end || start || '').replace(' ', 'T')
  form.value = { date: first.slice(0, 10), start: first.slice(11, 16), endDate: last.slice(0, 10), end: last.slice(11, 16) }
}
function manual() { setFields(state.value?.etaStart, state.value?.etaEnd); editingVersion.value = state.value?.version || 0; recognitionId.value = ''; warning.value = ''; editing.value = true; dirty.value = true }
function upload() {
  if (!editable.value || busy.value) return
  const requestedId = props.groupId
  uni.chooseImage({ count: 1, sizeType: ['original'], sourceType: ['album'], success: async (choice) => {
    if (requestedId !== props.groupId || !editable.value) return
    const id = props.groupId, current = ++generation
    const version = state.value?.version || 0
    busy.value = true; error.value = ''
    try {
      const result = await recognizeDeliveryEta(id, choice.tempFilePaths[0])
      if (current !== generation || id !== props.groupId) return
      recognitionId.value = result.recognitionId; warning.value = result.warning
      editingVersion.value = version
      setFields(result.etaStart, result.etaEnd); editing.value = true; dirty.value = true
    } catch (reason) { if (current === generation) error.value = readError(reason) }
    finally { busy.value = false; if (id !== props.groupId) void load() }
  } })
}
async function save() {
  if (!editable.value || busy.value || !state.value) return
  if (!form.value.date || !form.value.start || !form.value.endDate || !form.value.end) { error.value = '请核对开始及结束的日期、时间'; return }
  const id = props.groupId, current = ++generation
  busy.value = true; error.value = ''
  try {
    const result = await saveDeliveryEta(id, { expectedVersion: editingVersion.value,
      etaStart: `${form.value.date}T${form.value.start}:00`, etaEnd: `${form.value.endDate}T${form.value.end}:00`, recognitionId: recognitionId.value || undefined })
    if (current !== generation || id !== props.groupId) return
    hydrate(result.data); editing.value = false; dirty.value = false; recognitionId.value = ''; warning.value = ''
    uni.showToast({ title: '预计时间已共享给成员', icon: 'none' })
  } catch (reason) { if (current === generation) error.value = readError(reason) }
  finally { busy.value = false; if (id !== props.groupId) void load() }
}
async function clear() {
  if (!editable.value || busy.value || !state.value) return
  const id = props.groupId, current = ++generation
  busy.value = true
  try {
    const result = await clearDeliveryEta(id, state.value.version)
    if (current !== generation || id !== props.groupId) return
    hydrate(result.data); editing.value = false; dirty.value = false; recognitionId.value = ''
  } catch (reason) { if (current === generation) error.value = readError(reason) }
  finally { busy.value = false; if (id !== props.groupId) void load() }
}
watch(() => props.groupId, () => {
  generation++; state.value = undefined; editing.value = false; dirty.value = false; recognitionId.value = ''; error.value = ''; warning.value = ''
  if (timer) clearInterval(timer)
  void load()
  timer = setInterval(() => { now.value = Date.now(); if (++ticks % 10 === 0) void load() }, 1000)
}, { immediate: true })
onUnmounted(() => { generation++; if (timer) clearInterval(timer) })
</script>

<template>
  <view class="eta-panel">
    <view class="row"><text class="title">美团外卖 · 配送进度</text><button :disabled="busy" @tap="load">刷新</button></view>
    <view class="shop">{{ shopName }}</view>
    <template v-if="state?.available">
      <view class="arrival">预计送达 {{ state.etaStart?.replace('T', ' ').slice(0, 16) }}{{ state.etaStart !== state.etaEnd ? ' ～ ' + state.etaEnd?.replace('T', ' ').slice(0, 16) : '' }}</view>
      <view :class="['countdown', { near: countdown.near, overdue: countdown.overdue }]" aria-live="polite">{{ countdown.text }}</view>
      <view v-if="countdown.near" class="notice">临近预计时间，请准备取餐；以美团实际通知为准。</view>
      <view>取餐地点：{{ pickupPoint }}</view>
      <view class="meta">{{ state.source === 'SCREENSHOT_CONFIRMED' ? '预计时间来自订单截图，由发起人核对' : '预计时间由发起人手动填写' }} · {{ state.updatedAt?.replace('T', ' ').slice(0, 16) }} 更新</view>
    </template>
    <view v-else class="meta">{{ owner ? '下单后上传含“预计送达时间”的截图，核对后共享给成员。' : '等待发起人上传并核对预计送达时间。' }}</view>
    <view class="meta">这是截图预计时间的倒计时，不能获取真实骑手位置，也不能自动判断实际送达或延误。提醒仅在打开本页时显示，不会发送后台推送。</view>
    <template v-if="editable">
      <view class="row"><button :disabled="busy || !state" @tap="upload">{{ busy ? '处理中…' : '上传截图识别预计送达' }}</button><button :disabled="busy || !state" @tap="manual">手动填写 / 修正</button></view>
      <view class="meta">请裁剪为预计送达区域，避免包含手机号和地址。使用现有视觉识别配置，失败回退本地OCR；截图不公开展示、不持久保存。</view>
      <view v-if="editing" class="editor">
        <view v-if="state && state.version !== editingVersion" class="error">预计时间已在其他页面更新，当前输入仍保留。请核对后点“手动填写 / 修正”重新编辑最新版本。</view>
        <view class="notice">{{ warning || '请对照平台核对预计时间；这是估计值，不代表实际送达。' }}</view>
        <view class="row"><text>开始日期</text><picker mode="date" :value="form.date" @change="form.date = $event.detail.value"><view class="field">{{ form.date || '选择日期' }}</view></picker><picker mode="time" :value="form.start" @change="form.start = $event.detail.value"><view class="field">{{ form.start || '选择时间' }}</view></picker></view>
        <view class="row"><text>结束日期</text><picker mode="date" :value="form.endDate" @change="form.endDate = $event.detail.value"><view class="field">{{ form.endDate || '选择日期' }}</view></picker><picker mode="time" :value="form.end" @change="form.end = $event.detail.value"><view class="field">{{ form.end || '选择时间' }}</view></picker></view>
        <view class="meta">单个预计时刻可将开始、结束设为相同时间。日期和时间均为北京时间。</view>
        <view class="row"><button :disabled="busy || state?.version !== editingVersion" @tap="save">核对并共享预计时间</button><button :disabled="busy" @tap="editing = false; dirty = false; recognitionId = ''">取消</button></view>
      </view>
      <button v-if="state?.available" :disabled="busy" @tap="clear">撤回预计时间</button>
    </template>
    <view v-if="error" class="error">{{ error }}<button :disabled="busy" @tap="load">刷新当前版本后重试</button></view>
  </view>
</template>

<style scoped lang="scss">
.eta-panel { margin-top: 18rpx; padding: 24rpx; border-radius: 16rpx; background: #FFFFFF; color: #242424; }
.row { display: flex; gap: 14rpx; flex-wrap: wrap; align-items: center; margin: 14rpx 0; }.title { font-size: 30rpx; font-weight: 600; }.shop { font-size: 28rpx; margin: 14rpx 0; }
.arrival { font-size: 28rpx; }.countdown { font-size: 30rpx; margin: 18rpx 0; font-weight: 600; }.near { color: #9b650a; }.overdue,.error { color: #B23832; }.meta { font-size: 24rpx; color: #757575; line-height: 1.8; margin: 14rpx 0; }
.notice { font-size: 25rpx; padding: 14rpx; background: #fff; border-radius: 10rpx; }.editor { border-top: 1rpx solid #EEEEEE; padding-top: 18rpx; }.field { padding: 16rpx; background: white; border-radius: 10rpx; font-size: 26rpx; }
button { font-size: 25rpx; margin: 0; background: #F4C542; color: #242424; border-radius: 12rpx; }button::after { border: 0; }
</style>
