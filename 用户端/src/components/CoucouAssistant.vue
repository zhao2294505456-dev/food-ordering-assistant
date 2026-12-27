<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import { onHide } from '@dcloudio/uni-app'
import TwinPetDock from './TwinPetDock.vue'
import { useMemberStore } from '@/stores'
import { chatWithAssistant } from '@/services/assistant'
import { joinGroup } from '@/services/group-order'
import type { AssistantCandidate, AssistantReply, AssistantTurn } from '@/types/assistant'

const props = defineProps<{ groupId?: string; quiet?: boolean }>()
const member = useMemberStore()
const loggedIn = computed(() => !!member.profile?.token)
const petSrc = '/static/images/coucou-egg.webp'
const avatarAnimKey = ref(0)
function openPanel() {
  open.value = true
  avatarAnimKey.value++
}
type Message = AssistantTurn & { id: number; response?: AssistantReply; sent?: boolean }
const welcome = (): Message => ({ id: 0, role: 'assistant', content: '嗨，我是凑凑！可以陪你聊聊、解答拼单问题，也可以帮你找搭子。试着告诉我：“东门饭店，杏苑1栋楼下，还差12元”。' })
const messages = ref<Message[]>([welcome()])
const open = ref(false)
const busy = ref(false)
const joining = ref(false)
const input = ref('')
const error = ref('')
const shop = ref('')
const pickup = ref('')
const gap = ref('')
const showFilters = ref(false)
const scrollTarget = ref('')
let sequence = 0
let generation = 0
const modeLabel = computed(() => {
  const reply = [...messages.value].reverse().find((m) => m.response)?.response
  return reply ? (reply.mode === 'DEEPSEEK' ? 'DeepSeek' : '基础模式') : '聊天 · 答疑 · 找搭子'
})
function close() { open.value = false }
onHide(close)
watch(() => [member.profile?.token, props.groupId], () => {
  generation++; busy.value = false; joining.value = false; open.value = false
  messages.value = [welcome()]; shop.value = ''; pickup.value = ''; gap.value = ''; error.value = ''
})
async function scroll() {
  await nextTick(); scrollTarget.value = ''
  await nextTick(); scrollTarget.value = 'assistant-bottom'
}
function yuan(cents: number) { return (cents / 100).toFixed(2) }
function readError(reason: unknown, fallback: string) {
  const msg = (reason as { data?: { msg?: string } })?.data?.msg
  return typeof msg === 'string' && msg.trim() ? msg.trim() : fallback
}
function clearFilters() {
  if (!props.groupId) { shop.value = ''; pickup.value = '' }
  gap.value = ''
  error.value = ''
}
function readGap() {
  if (!gap.value.trim()) return null
  if (!/^\d{1,4}(\.\d{1,2})?$/.test(gap.value.trim()) || Number(gap.value) <= 0) throw new Error('缺口请填0.01至9999.99元，最多两位小数')
  const [whole, decimal = ''] = gap.value.trim().split('.')
  return Number(whole) * 100 + Number(decimal.padEnd(2, '0'))
}
async function send(text = input.value) {
  const message = text.trim()
  if (busy.value || !message || !loggedIn.value) return
  let cents: number | null
  try { cents = readGap() } catch (reason) { error.value = (reason as Error).message; return }
  const history = messages.value.filter((m) => m.sent).slice(-6).map((m) => ({ role: m.role, content: m.content.slice(0, 1000) }))
  const current = ++generation
  const userMessage: Message = { id: ++sequence, role: 'user', content: message, sent: false }
  busy.value = true; error.value = ''; input.value = ''
  messages.value.push(userMessage)
  void scroll()
  try {
    const result = await chatWithAssistant({ message, groupId: props.groupId, shopName: shop.value,
      pickupPoint: pickup.value, gapCents: cents, history })
    if (current !== generation) return
    userMessage.sent = true
    const reply = result.data
    messages.value.push({ id: ++sequence, role: 'assistant', content: reply.text, response: reply, sent: true })
    // 显示本次实际采用的条件，便于用户纠正模型理解。
    shop.value = reply.shopName; pickup.value = reply.pickupPoint
    gap.value = reply.gapCents == null ? '' : yuan(reply.gapCents)
    if (reply.mode === 'BASIC' || (!reply.candidates.length && (!reply.shopName || !reply.pickupPoint))) showFilters.value = true
    // 对话仅保存在当前页面内存，避免长会话累积。
    if (messages.value.length > 30) messages.value.splice(1, messages.value.length - 30)
  } catch (reason) {
    if (current === generation) {
      const index = messages.value.findIndex((m) => m.id === userMessage.id)
      if (index !== -1) messages.value.splice(index, 1)
      error.value = readError(reason, '这次没有收到回复，请检查连接后重新发送。')
      input.value = message
    }
  } finally {
    if (current === generation) { busy.value = false; void scroll() }
  }
}
async function enter(candidate: AssistantCandidate) {
  if (joining.value) return
  joining.value = true
  const token = member.profile?.token
  try {
    const confirm = await new Promise<boolean>((resolve) => uni.showModal({ title: '加入这个拼单？',
      content: '请核对具体门店、平台和用餐时间。加入后可查看共同清单；原拼单不会自动合并，请先与发起人商量统一下单。',
      success: (r) => resolve(r.confirm), fail: () => resolve(false) }))
    if (!confirm || token !== member.profile?.token) return
    await joinGroup(candidate.id)
    if (token !== member.profile?.token) return
    close(); uni.navigateTo({ url: `/pages/group/detail?id=${encodeURIComponent(candidate.id)}` })
  } catch (reason) {
    error.value = `${readError(reason, '未能加入，帖子可能已截止或锁定')}。可以重新找搭子。`
  } finally { joining.value = false }
}
</script>

<template>
  <view v-if="loggedIn" class="coucou-root">
    <TwinPetDock :assistant-open="open" :group-id="groupId" :quiet="quiet" @ask="openPanel" @notifications-open="close" />
    <view v-if="open" class="assistant-shade" @tap="close" />
    <view v-if="open" class="assistant-panel" role="dialog" aria-label="凑凑拼单助手">
      <view class="assistant-header">
        <view class="header-brand">
          <view class="header-avatar-wrap" @tap="avatarAnimKey++">
            <image :key="avatarAnimKey" class="header-avatar greet" :src="petSrc" mode="aspectFit" />
          </view>
          <view class="header-copy">
            <view class="assistant-title">凑凑 <text class="online-dot">●</text></view>
            <view class="assistant-subtitle">{{ modeLabel }}</view>
          </view>
        </view>
        <view class="header-actions">
          <button class="quiet" aria-label="关闭凑凑" @tap="close">收起 ×</button>
        </view>
      </view>
      <scroll-view class="chat-scroll" scroll-y :scroll-into-view="scrollTarget" scroll-with-animation>
        <view v-for="message in messages" :key="message.id" class="message" :class="message.role">
          <view class="bubble">{{ message.content }}</view>
          <template v-if="message.response">
            <view v-if="message.response.notice" class="service-notice">{{ message.response.notice }}</view>
            <view v-if="message.response.candidates.length" class="match-criteria">按店名、取餐点精确匹配 · 最多两条</view>
            <view v-for="card in message.response.candidates" :key="card.id" class="recommendation">
              <view class="card-title">{{ card.shopName }}</view>
              <view class="card-demand">{{ card.demand }}</view>
              <view class="card-meta">{{ card.pickupPoint }} · {{ card.memberCount }}人参与</view>
              <view class="card-meta">{{ card.deadline ? `截止 ${card.deadline.replace('T', ' ')}` : '未设置截止时间' }}</view>
              <view class="card-amount">{{ card.availableCents == null ? '可凑金额待确认' : `公开可凑参考金额 ¥${yuan(card.availableCents)}` }}</view>
              <view v-if="card.amountUpdatedAt" class="card-meta">发起人填写于 {{ card.amountUpdatedAt.replace('T', ' ') }}，金额需再次确认</view>
              <view v-if="card.availableCents != null && message.response.gapCents != null" class="card-meta">{{ card.availableCents >= message.response.gapCents ? '按公开意向可覆盖所填缺口，需商量是否一起拼' : '公开意向不足以覆盖所填缺口，可先沟通' }}</view>
              <button class="join-button" :disabled="joining" @tap="enter(card)">加入并查看</button>
            </view>
          </template>
        </view>
        <view v-if="busy" class="thinking">
          <image class="thinking-avatar" :src="petSrc" mode="aspectFit" />
          <text>凑凑正在想一想…</text>
        </view>
        <view id="assistant-bottom" style="height: 16px" />
      </scroll-view>
      <view class="assistant-controls">
        <view class="shortcuts">
          <button :disabled="busy" @tap="showFilters = true; send('帮我找拼单搭子')">找搭子</button>
          <button :disabled="busy" @tap="send('下一步怎么拼单？')">下一步怎么做</button>
          <button :disabled="busy" @tap="send('你好凑凑，介绍一下你自己吧')">聊一聊</button>
          <button @tap="showFilters = !showFilters">{{ showFilters ? '收起条件' : '推荐条件' }}</button>
        </view>
        <view v-if="showFilters" class="filters">
          <input v-model="shop" maxlength="80" placeholder="具体门店名称（与帖子一致）" :disabled="busy || !!groupId" />
          <input v-model="pickup" maxlength="120" placeholder="共同取餐点（与帖子一致）" :disabled="busy || !!groupId" />
          <view class="filter-row">
            <input v-model="gap" type="digit" maxlength="7" placeholder="还差多少元（可选）" :disabled="busy" />
            <button v-if="shop || pickup || gap" class="clear-btn" :disabled="busy" @tap="clearFilters">清空条件</button>
          </view>
          <text v-if="groupId" class="filter-hint">门店、取餐点以当前拼单为准</text>
        </view>
        <view v-if="error" class="error" role="alert">{{ error }}</view>
        <view class="composer">
          <input v-model="input" maxlength="1000" placeholder="想问什么，和凑凑说说…" :disabled="busy" confirm-type="send" @confirm="send()" />
          <button :disabled="busy || !input.trim()" @tap="send()">发送</button>
        </view>
        <view class="assistant-footnote">回答供参考，重要信息请核对；凑凑不会自动下单或付款。</view>
      </view>
    </view>
  </view>
</template>

<style scoped lang="scss">
.coucou-root { color: #352908; font-size: 14px; }
button { margin: 0; font-size: 13px; line-height: 2.6; } button::after { border: 0; }
.pet-launcher { position: fixed; right: 12px; bottom: calc(64px + env(safe-area-inset-bottom)); z-index: 50; overflow: visible; padding: 0; line-height: normal; background: transparent; display: flex; flex-direction: column; align-items: center; }
.pet-launcher.no-tabbar { bottom: calc(18px + env(safe-area-inset-bottom)); }
.pet-frame { position: relative; width: 76px; height: 72px; display: flex; align-items: center; justify-content: center; }
.pet-shadow { position: absolute; left: 17%; right: 17%; bottom: 3%; height: 10%; border-radius: 50%; background: #714b2928; filter: blur(3px); pointer-events: none; }
.pet-art { position: relative; z-index: 1; width: 100%; height: 100%; display: block; filter: drop-shadow(0 5px 4px #70432238); transform-origin: 50% 92%; animation: soft-idle 4.8s ease-in-out infinite; }
.pet-label { margin-top: 2px; line-height: 20px; background: #fffdf5; border: 1px solid #decaad; border-radius: 12px; padding: 0 9px; font-size: 11px; font-weight: 600; color: #62412a; box-shadow: 0 2px 6px #7043221a; }
@media (min-width: 760px) { .pet-frame { width: 92px; height: 86px; } }
@keyframes soft-idle { 0%, 100% { transform: translateY(0) scale(1, 1); } 45%, 55% { transform: translateY(-3px) rotate(1.5deg) scale(0.98, 1.025); } }
@keyframes greet { 0%, 100% { transform: scale(1); } 18% { transform: scale(1.12, 0.88); } 46% { transform: translateY(-10px) rotate(-7deg) scale(0.94, 1.1); } 75% { transform: scale(1.06, 0.95); } }
@keyframes waddle { 0%, 100% { transform: rotate(-7deg) translateY(0); } 50% { transform: rotate(7deg) translateY(-3px) scale(0.97, 1.04); } }
@media (prefers-reduced-motion: reduce) { .pet-art, .header-avatar.greet, .thinking-avatar { animation: none; } }
.assistant-shade { position: fixed; inset: 0; background: #2d251e55; z-index: 1000; }
.assistant-panel { position: fixed; z-index: 1001; right: 12px; bottom: calc(12px + env(safe-area-inset-bottom)); width: calc(100vw - 24px); max-width: 440px; height: min(82vh, 720px); height: min(82dvh, 720px); max-height: calc(100vh - 24px); max-height: calc(100dvh - 24px); display: flex; flex-direction: column; box-sizing: border-box; background: #faf8f1; border: 1px solid #e6d6bc; border-radius: 22px; overflow: hidden; box-shadow: 0 12px 50px #35290833; }
.assistant-header { display: flex; align-items: center; justify-content: space-between; gap: 8px; padding: 12px 14px; background: linear-gradient(135deg, #fff6dd, #fce8bf); border-bottom: 1px solid #ead7b7; flex-shrink: 0; }
.header-brand { display: flex; align-items: center; gap: 10px; min-width: 0; }
.header-avatar-wrap { width: 46px; height: 46px; border-radius: 50%; background: #fffdf5; border: 1px solid #e2c598; box-shadow: 0 2px 6px #7043221a; display: flex; align-items: center; justify-content: center; flex-shrink: 0; }
.header-avatar { width: 42px; height: 42px; display: block; filter: drop-shadow(0 3px 2px #7043222e); transform-origin: 50% 90%; }
.header-avatar.greet { animation: greet 0.5s cubic-bezier(0.2, 0.75, 0.28, 1); }
.header-copy { min-width: 0; }
.assistant-title { font-size: 18px; font-weight: 700; color: #432b22; line-height: 1.2; }.online-dot { font-size: 10px; color: #5b8759; margin-left: 4px; }.assistant-subtitle { font-size: 11px; color: #7e6340; margin-top: 3px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.header-actions { display: flex; align-items: center; gap: 4px; flex-shrink: 0; }
.quiet { background: transparent; color: #6f5737; padding: 0 6px; line-height: 28px; }
.chat-scroll { flex: 1; height: 0; min-height: 80px; box-sizing: border-box; padding: 0 14px; overflow-y: auto; -webkit-overflow-scrolling: touch; }
.assistant-footnote { font-size: 10px; color: #91856e; line-height: 1.6; }
.message { margin: 12px 0; }.bubble { display: inline-block; max-width: 92%; box-sizing: border-box; padding: 12px 14px; background: #fff; border: 1px solid #eee9de; border-radius: 16px 16px 16px 4px; line-height: 1.7; white-space: pre-wrap; word-break: break-word; font-size: 14px; }.user { text-align: right; }.user .bubble { background: #ffeaaa; border-color: #ffe295; border-radius: 16px 16px 4px 16px; text-align: left; }
.service-notice, .match-criteria { font-size: 11px; color: #93732d; margin: 8px 4px; line-height: 1.6; }.recommendation { padding: 14px; margin-top: 10px; border: 1px solid #e8dbaa; border-radius: 16px; background: #fffdf6; }.card-title { font-size: 16px; font-weight: 700; word-break: break-word; }.card-demand { font-size: 12px; line-height: 1.6; margin: 8px 0; white-space: pre-wrap; word-break: break-word; }.card-meta { font-size: 11px; color: #887c64; line-height: 1.7; word-break: break-word; }.card-amount { font-size: 13px; font-weight: 600; margin: 8px 0 4px; }.join-button { background: #ffcb42; margin-top: 12px; border-radius: 10px; }
.thinking { display: flex; align-items: center; gap: 8px; color: #7e6b52; font-size: 12px; padding: 12px 0; }
.thinking-avatar { width: 26px; height: 26px; display: block; flex-shrink: 0; animation: waddle 0.45s ease-in-out infinite; }
.assistant-controls { padding: 10px 14px 12px; border-top: 1px solid #eee9de; background: #fffdf8; flex-shrink: 0; }.shortcuts { display: flex; gap: 6px; flex-wrap: wrap; margin-bottom: 8px; }.shortcuts button { padding: 0 8px; font-size: 11px; background: #f4f0e5; border-radius: 20px; }.filters { display: flex; flex-direction: column; gap: 6px; margin-bottom: 8px; }.filters input { width: 100%; box-sizing: border-box; height: 34px; background: #f6f3eb; border-radius: 6px; padding: 0 8px; font-size: 13px; }.filter-row { display: flex; gap: 6px; align-items: center; }.filter-row input { flex: 1; width: 0; }.clear-btn { background: #f4f0e5; color: #7b6944; font-size: 11px; padding: 0 10px; line-height: 34px; border-radius: 6px; flex-shrink: 0; }.filter-hint { font-size: 10px; color: #887c64; }
.composer { display: flex; gap: 8px; align-items: center; }.composer input { flex: 1; width: 0; height: 38px; padding: 0 10px; border-radius: 10px; background: #f5f2e9; font-size: 14px; }.composer button { background: #ffcb42; border-radius: 10px; padding: 0 14px; flex-shrink: 0; }.composer button[disabled] { background: #ece7da; color: #a19883; }.assistant-footnote { margin-top: 7px; }.error { font-size: 12px; color: #af4b36; margin: 6px 0; word-break: break-word; }
</style>
