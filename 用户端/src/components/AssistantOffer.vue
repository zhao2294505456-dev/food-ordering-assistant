<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { getAssistantOffer, saveAssistantOffer } from '@/services/assistant'
import type { AssistantOffer } from '@/types/assistant'

const props = defineProps<{ groupId: string; status: string; deadline?: string | null }>()
const offer = ref<AssistantOffer>()
const amount = ref('')
const busy = ref(false)
const error = ref('')
const expired = computed(() => {
  if (!props.deadline) return false
  const time = new Date(props.deadline.replace(' ', 'T')).getTime()
  return !Number.isNaN(time) && time <= Date.now()
})
const canPublish = computed(() => props.status === 'OPEN' && !expired.value)
function readError(reason: unknown, fallback: string) {
  const msg = (reason as { data?: { msg?: string } })?.data?.msg
  return typeof msg === 'string' && msg.trim() ? msg.trim() : fallback
}
async function load() {
  try {
    offer.value = (await getAssistantOffer(props.groupId)).data
    amount.value = offer.value.availableCents == null ? '' : (offer.value.availableCents / 100).toFixed(2)
    error.value = ''
  } catch (reason) { error.value = readError(reason, '推荐设置未加载，请重试。') }
}
watch(() => props.groupId, () => { void load() }, { immediate: true })
async function save(enabled: boolean) {
  if (busy.value || !offer.value) return
  const trimmed = amount.value.trim()
  if (enabled && (!/^\d{1,4}(\.\d{1,2})?$/.test(trimmed) || Number(trimmed) <= 0)) {
    error.value = '参考金额请填0.01至9999.99元，最多两位小数'; return
  }
  if (enabled) {
    const confirmed = await new Promise<boolean>((resolve) => uni.showModal({ title: '公开可凑参考金额',
      content: `将向其他登录用户公开本单可凑参考金额 ¥${Number(trimmed).toFixed(2)}，用于凑凑推荐排序。这是你手动填写的意向金额，不是成员餐品合计，也不代表实付或承诺付款。请先与成员商量。`,
      success: (r) => resolve(r.confirm), fail: () => resolve(false) }))
    if (!confirmed) return
  }
  busy.value = true
  try {
    offer.value = (await saveAssistantOffer(props.groupId, { enabled, amount: enabled ? Number(trimmed) : null, version: offer.value.version })).data
    amount.value = offer.value.availableCents == null ? '' : (offer.value.availableCents / 100).toFixed(2)
    error.value = ''; uni.showToast({ title: enabled ? '已公开参考金额' : '已停止公开', icon: 'none' })
  } catch (reason) { error.value = readError(reason, '保存失败。设置可能已在其他页面更新，请刷新设置后重试。') }
  finally { busy.value = false }
}
</script>

<template>
  <view class="offer-panel">
    <view class="offer-title">让凑凑帮本单找搭子（可选）</view>
    <view class="offer-note">填写本单愿意一起凑的参考金额，仅用于凑凑按缺口推荐排序；不是成员餐品合计，也不代表实付或承诺付款。选餐明细、收款码和账单仍按原权限保密，金额变化需手动更新。</view>
    <view v-if="offer?.enabled" class="offer-status">当前公开：¥{{ ((offer.availableCents || 0) / 100).toFixed(2) }}（仅作凑单意向参考）</view>
    <template v-if="canPublish && offer">
      <input v-model="amount" type="digit" maxlength="7" placeholder="可凑参考金额（元）" :disabled="busy" />
      <button :disabled="busy" @tap="save(true)">{{ offer.enabled ? '更新公开金额' : '公开参考金额，参与推荐' }}</button>
    </template>
    <button v-if="offer?.enabled" class="withdraw" :disabled="busy" @tap="save(false)">停止公开参考金额</button>
    <view v-if="!canPublish" class="offer-note">{{ status !== 'OPEN' ? '本单已停止招募，不会出现在新推荐中。' : '本单已过截止时间，不会出现在新推荐中。' }}</view>
    <view v-if="error" class="offer-error">{{ error }} <text @tap="load">刷新设置</text></view>
  </view>
</template>

<style scoped>
.offer-panel { background: #FFFFFF; border: 1rpx solid #EEEEEE; padding: 26rpx; border-radius: 24rpx; margin-bottom: 24rpx; color: #242424; }.offer-title { font-size: 29rpx; font-weight: 600; }.offer-note { font-size: 23rpx; line-height: 1.8; margin: 14rpx 0; color: #757575; }.offer-status { font-size: 25rpx; margin: 16rpx 0; }input { background: #FFFFFF; height: 76rpx; padding: 0 18rpx; border-radius: 12rpx; font-size: 26rpx; }button { font-size: 25rpx; margin-top: 16rpx; background: #F4C542; border-radius: 12rpx; }button::after { border: 0; }.withdraw { background: #FFFFFF; color: #555555; }.offer-error { color: #B23832; font-size: 24rpx; margin-top: 12rpx; }.offer-error text { text-decoration: underline; }
</style>
