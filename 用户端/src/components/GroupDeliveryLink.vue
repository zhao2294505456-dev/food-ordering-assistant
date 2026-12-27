<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { getDeliveryLink, saveDeliveryLink } from '@/services/group-order'
import { normalizeOrderShareLink } from '@/utils/checkout'
import type { GroupStatus } from '@/types/group-order'
import GroupDeliveryEta from './GroupDeliveryEta.vue'

const props = defineProps<{ groupId: string; owner: boolean; status: GroupStatus; platform?: string | null; shopName?: string; pickupPoint?: string }>()
const savedUrl = ref('')
const savedText = ref('')
const showShareText = ref(false)
const updatedAt = ref<string | null>(null)
const draft = ref('')
const dirty = ref(false)
const busy = ref(false)
const error = ref('')
const manualCopy = ref('')
const editable = computed(() => props.owner && ['READY', 'ORDERED'].includes(props.status))
let timer: ReturnType<typeof setInterval> | undefined
let generation = 0

function readError(reason: unknown, fallback: string) {
  if (reason instanceof Error && reason.message) return reason.message
  const msg = (reason as { data?: { msg?: string } })?.data?.msg
  return typeof msg === 'string' && msg.trim() ? msg.trim() : fallback
}

async function load(forceDraft = false) {
  if (!props.groupId || busy.value || props.platform === 'meituan') return
  const current = ++generation
  const id = props.groupId
  try {
    const res = await getDeliveryLink(id)
    if (current !== generation || id !== props.groupId) return
    savedUrl.value = res.data.shareUrl || ''
    savedText.value = res.data.shareText || savedUrl.value
    updatedAt.value = res.data.updatedAt
    if (forceDraft || !dirty.value) {
      draft.value = savedText.value
      dirty.value = false
    }
    error.value = ''
  } catch (reason) {
    if (current !== generation || id !== props.groupId) return
    error.value = readError(reason, '进度链接加载失败，请重试')
  }
}

watch(
  () => [props.groupId, props.platform],
  () => {
    generation++
    savedUrl.value = ''; savedText.value = ''; draft.value = ''; updatedAt.value = null
    manualCopy.value = ''; error.value = ''; showShareText.value = false
    dirty.value = false
    void load(true)
    if (timer) clearInterval(timer)
    timer = setInterval(() => {
      if (!dirty.value) void load(false)
    }, 10000)
  },
  { immediate: true },
)
onUnmounted(() => { generation++; if (timer) clearInterval(timer) })

async function submit(raw = draft.value) {
  if (busy.value || !editable.value) return
  try {
    normalizeOrderShareLink(raw)
  } catch (reason) {
    error.value = readError(reason, '链接格式无效')
    return
  }
  busy.value = true
  const id = props.groupId
  const current = ++generation
  error.value = ''
  try {
    // 同时保存完整分享文案，平台 App 可能需要其中的口令；跳转地址由后端独立校验。
    const res = await saveDeliveryLink(id, raw)
    if (current !== generation || id !== props.groupId) return
    savedUrl.value = res.data.shareUrl || ''
    savedText.value = res.data.shareText || savedUrl.value
    updatedAt.value = res.data.updatedAt
    draft.value = savedText.value
    dirty.value = false
    uni.showToast({ title: savedUrl.value ? '订单进度链接已保存' : '已清空进度链接', icon: 'success' })
  } catch (reason) {
    if (current !== generation || id !== props.groupId) return
    error.value = readError(reason, '保存失败，请重试')
  } finally {
    busy.value = false
    if (id !== props.groupId) void load(true)
  }
}

function copyLink(fullText = true) {
  if (!savedUrl.value) return
  const content = fullText ? savedText.value || savedUrl.value : savedUrl.value
  uni.setClipboardData({
    data: content,
    success: () => {
      manualCopy.value = ''
      uni.showToast({ title: fullText ? '已复制，请到对应平台App打开' : '链接已复制', icon: 'none' })
    },
    fail: () => { manualCopy.value = content },
  })
}
</script>

<template>
  <GroupDeliveryEta v-if="platform === 'meituan'" :group-id="groupId" :owner="owner" :status="status" :shop-name="shopName || ''" :pickup-point="pickupPoint || ''" />
  <view v-else class="delivery-panel">
    <view class="between">
      <text class="section-title">外卖订单进度（成员共享）</text>
      <button class="plain" :disabled="busy" @tap="load(false)">刷新</button>
    </view>
    <view class="meta">有分享链接时，发起人可粘贴完整文案并保存，搭子打开原平台页面查看。此处保存的内容仅本单成员可见。</view>

    <view class="miniapp-help">
      <view class="help-title">美团只能分享微信小程序卡片？</view>
      <view v-if="owner" class="meta">请在美团订单页选择“分享 → 微信”，把“查看订单进度”小程序卡片发到本单微信群，或发给搭子的微信。成员在微信里点开卡片查看即可，此处不用填写链接。</view>
      <view v-else class="meta">请在本单微信群或发起人的微信消息里，点开美团“查看订单进度”小程序卡片。还没收到时，可请发起人通过微信转发。</view>
      <view class="meta">小程序卡片无法粘贴到本网页，卡片截图也不能打开订单；是否允许其他账号查看，以美团页面提示为准。</view>
    </view>

    <view v-if="savedUrl" class="saved-box">
      <text class="url-text" selectable>{{ savedUrl }}</text>
      <view v-if="updatedAt" class="meta">更新于 {{ updatedAt.replace('T', ' ') }}</view>
      <view class="row">
        <button class="primary" @tap="copyLink(true)">复制完整分享文案</button>
        <button class="plain" @tap="copyLink(false)">仅复制链接</button>
        <!-- #ifdef H5 -->
        <a class="external-link" :href="savedUrl" target="_blank" rel="noopener noreferrer">打开订单进度页面 →</a>
        <!-- #endif -->
      </view>
      <button class="plain" @tap="showShareText = !showShareText">{{ showShareText ? '收起分享文案' : '查看完整分享文案' }}</button>
      <view v-if="showShareText" class="url-text" selectable>{{ savedText }}</view>
      <view class="meta">网页打不开时，请复制完整文案到对应平台 App。能否查看位置、预计送达等信息取决于平台分享权限、登录状态和链接有效期；本页刷新只同步发起人保存的分享内容。</view>
    </view>
    <view v-else class="empty-tip">{{ owner ? '下单后可把外部平台的订单/配送进度分享文案粘贴到下方，方便搭子一起看送到哪了。' : '发起人暂未填写订单进度链接，下单后可请发起人粘贴分享链接，或点上方刷新。' }}</view>

    <view v-if="manualCopy" class="manual-box">
      <view class="meta">自动复制受限，请长按下方链接手动复制：</view>
      <textarea class="manual-input" :value="manualCopy" readonly auto-height />
      <button class="plain" @tap="manualCopy = ''">收起</button>
    </view>

    <view v-if="editable" class="editor">
      <textarea
        v-model="draft"
        class="link-input"
        maxlength="6000"
        :disabled="busy"
        placeholder="粘贴完整订单进度分享文案，保留口令和链接；支持美团、淘宝闪购、京东"
        @input="dirty = true"
      />
      <view class="row">
        <button class="primary" :disabled="busy" @tap="submit()">{{ savedUrl ? '更新进度链接' : '保存进度链接' }}</button>
        <button v-if="savedUrl" class="plain" :disabled="busy" @tap="submit('')">清空链接</button>
      </view>
    </view>
    <view v-else-if="status === 'COMPLETED' && savedUrl" class="meta">拼单已结束，链接仅保留只读查看。</view>

    <view v-if="error" class="error">{{ error }}</view>
  </view>
</template>

<style scoped lang="scss">
.delivery-panel { background: #fff; padding: 28rpx; border: 1rpx solid #EEEEEE; border-radius: 24rpx; margin-bottom: 24rpx; color: #242424; }
.between { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; }
.row { display: flex; align-items: center; gap: 14rpx; flex-wrap: wrap; margin-top: 16rpx; }
.section-title { font-size: 31rpx; font-weight: 600; }
.meta { font-size: 24rpx; color: #757575; line-height: 1.8; margin-top: 10rpx; word-break: break-word; }
.saved-box { background: #FFFFFF; border: 1rpx solid #EEEEEE; border-radius: 16rpx; padding: 20rpx; margin-top: 18rpx; }
.miniapp-help { background: #FFFFFF; border-radius: 14rpx; padding: 20rpx; margin-top: 16rpx; }
.help-title { font-size: 26rpx; font-weight: 600; color: #555555; }
.url-text { display: block; font-size: 24rpx; color: #555555; word-break: break-all; line-height: 1.6; }
.empty-tip { background: #FFFFFF; border-radius: 14rpx; padding: 20rpx; margin-top: 16rpx; font-size: 24rpx; color: #757575; line-height: 1.8; }
.editor { margin-top: 20rpx; padding-top: 18rpx; border-top: 1rpx solid #EEEEEE; }
.link-input, .manual-input { width: 100%; box-sizing: border-box; background: #FFFFFF; border-radius: 12rpx; font-size: 25rpx; padding: 18rpx; min-height: 120rpx; }
button { font-size: 25rpx; border-radius: 12rpx; margin: 0; }
button::after { border: 0; }
.primary { background: #F4C542; color: #242424; padding: 0 24rpx; }
.plain { background: transparent; color: #555555; padding: 0 12rpx; }
.external-link { background: #FFF7D8; color: #555555; padding: 14rpx 22rpx; border-radius: 12rpx; font-size: 25rpx; text-decoration: none; }
.manual-box { margin-top: 14rpx; }
.error { margin-top: 14rpx; font-size: 24rpx; color: #B23832; word-break: break-word; }
</style>
