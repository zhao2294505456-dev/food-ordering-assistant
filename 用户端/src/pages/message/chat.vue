<script setup lang="ts">
import { computed, ref } from 'vue'
import { onHide, onLoad, onShow, onUnload } from '@dcloudio/uni-app'
import { useMemberStore } from '@/stores'
import { blockUser, getHistory, listBlocked, markRead, recallMessage, sendMessage, suggestReply, unblockUser } from '@/services/message'
import type { MessageItem } from '@/types/message'
import { useMessageUnread } from '@/stores/modules/message-unread'

const member = useMemberStore()
const unread = useMessageUnread()
const messages = ref<MessageItem[]>([])
const input = ref('')
const conversationId = ref('')
const peerId = ref(0)
const peerName = ref('')
const blocked = ref(false)
const loadingOlder = ref(false)
const hasMore = ref(true)
const scrollInto = ref('')
const suggestions = ref<string[]>([])
const suggesting = ref(false)
let poll: ReturnType<typeof setInterval> | undefined
let refreshing = false

const myId = computed(() => member.profile?.id)

onLoad((options) => {
  conversationId.value = options?.conversationId || ''
  peerId.value = Number(options?.peerId || 0)
  peerName.value = decodeURIComponent(options?.peerName || '')
})

onShow(() => {
  if (!member.profile?.token) { uni.reLaunch({ url: '/pages/login/login' }); return }
  void init()
  if (poll) clearInterval(poll)
  poll = setInterval(() => void refresh(), 4000)
})
onHide(() => { if (poll) clearInterval(poll) })
onUnload(() => { if (poll) clearInterval(poll) })

async function init() {
  await Promise.all([loadHistory(), loadBlock()])
  await markRead(conversationId.value)
  void unread.refresh()
  void scrollToBottom()
}

async function loadHistory() {
  try {
    const result = await getHistory(conversationId.value)
    messages.value = result.data.slice().reverse()
    hasMore.value = result.data.length >= 30
  } catch { /* 网络异常静默，轮询会重试 */ }
}

// 按 id 合并：去重 + 用最新状态覆盖（用于同步撤回）
function mergeById(updates: MessageItem[]) {
  if (!updates.length) return
  const map = new Map<number, MessageItem>()
  for (const m of messages.value) map.set(m.id, m)
  for (const m of updates) map.set(m.id, m)
  messages.value = [...map.values()].sort((a, b) => a.id - b.id)
}

// 轮询：拉取最新一页并按 id 合并，能同步新消息、撤回状态，且天然去重
async function refresh() {
  if (refreshing) return
  refreshing = true
  try {
    const result = await getHistory(conversationId.value)
    mergeById(result.data.slice().reverse())
    if (result.data.length) { await markRead(conversationId.value); void unread.refresh() }
  } catch { /* 静默 */ } finally { refreshing = false }
}

// 向上加载更早消息
async function loadOlder() {
  if (loadingOlder.value || !hasMore.value || messages.value.length === 0) return
  const oldestId = messages.value[0]?.id
  if (!oldestId) return
  loadingOlder.value = true
  try {
    const result = await getHistory(conversationId.value, oldestId)
    const older = result.data.slice().reverse()
    if (older.length) messages.value = older.concat(messages.value)
    hasMore.value = result.data.length >= 30
  } catch { /* 静默 */ } finally { loadingOlder.value = false }
}

async function loadBlock() {
  try {
    const result = await listBlocked()
    blocked.value = result.data.some((b) => b.userId === peerId.value)
  } catch { /* 静默 */ }
}

async function send() {
  const content = input.value.trim()
  if (!content) return
  if (blocked.value) { uni.showToast({ title: '你已拉黑对方，解除后可发送', icon: 'none' }); return }
  try {
    const result = await sendMessage(conversationId.value, content)
    input.value = ''
    mergeById([result.data]) // 立即显示自己刚发的消息，按 id 去重
    void scrollToBottom()
  } catch { /* API已提示 */ }
}

async function aiSuggest() {
  if (suggesting.value || blocked.value) return
  suggesting.value = true
  uni.showLoading({ title: 'AI 生成中…' })
  try {
    const result = await suggestReply(conversationId.value)
    suggestions.value = result.data
  } catch { /* http 已提示 */ } finally {
    suggesting.value = false
    uni.hideLoading()
  }
}

function useSuggestion(s: string) {
  input.value = s
  suggestions.value = []
}

async function recall(id: number) {
  const confirmed = await new Promise<boolean>((resolve) => uni.showModal({ title: '撤回消息', content: '撤回后对方将看到「消息已撤回」。', success: (r) => resolve(r.confirm), fail: () => resolve(false) }))
  if (!confirmed) return
  try {
    await recallMessage(id)
    await loadHistory()
  } catch { /* API已提示 */ }
}

async function toggleBlock() {
  try {
    if (blocked.value) {
      await unblockUser(peerId.value)
      blocked.value = false
      uni.showToast({ title: '已解除拉黑', icon: 'success' })
    } else {
      await blockUser(peerId.value)
      blocked.value = true
      uni.showToast({ title: '已拉黑', icon: 'success' })
    }
  } catch { /* API已提示 */ }
}

function scrollToBottom() {
  const last = messages.value[messages.value.length - 1]
  if (last) scrollInto.value = `msg-${last.id}`
}

function text(item: MessageItem) {
  return item.status === 'RECALLED' ? '消息已撤回' : item.content
}
</script>

<template>
  <view class="chat-page">
    <view class="header">
      <text class="peer">{{ peerName || '私信' }}</text>
      <text class="block" @tap="toggleBlock">{{ blocked ? '解除拉黑' : '拉黑' }}</text>
    </view>

    <scroll-view class="body" scroll-y :scroll-into-view="scrollInto" scroll-with-animation>
      <view v-if="hasMore" class="load-older" @tap="loadOlder">{{ loadingOlder ? '加载中…' : '加载更早消息' }}</view>
      <view v-if="messages.length === 0" class="hint">开始聊天吧。消息最长 500 字，发送后 2 分钟内可撤回。</view>
      <view v-for="item in messages" :key="item.id" :id="`msg-${item.id}`" class="row" :class="{ mine: item.senderId === myId }">
        <view class="bubble" :class="{ 'bubble-recalled': item.status === 'RECALLED' }" @longpress="item.senderId === myId && item.status === 'SENT' && recall(item.id)">
          <text>{{ text(item) }}</text>
        </view>
      </view>
    </scroll-view>

    <view v-if="suggestions.length > 0" class="suggest-bar">
      <view v-for="(s, i) in suggestions" :key="i" class="suggest-chip" @tap="useSuggestion(s)">{{ s }}</view>
    </view>

    <view class="footer">
      <button class="ai-btn" :disabled="blocked || suggesting" @tap="aiSuggest">{{ suggesting ? '…' : 'AI 回复' }}</button>
      <input class="input" v-model="input" :disabled="blocked" :maxlength="500" confirm-type="send" placeholder="输入消息…" @confirm="send" />
      <button class="send" :disabled="!input.trim() || blocked" @tap="send">发送</button>
    </view>
  </view>
</template>

<style scoped lang="scss">
.chat-page { display: flex; flex-direction: column; height: 100vh; background: #FAF8F4; }
.header { display: flex; justify-content: space-between; align-items: center; padding: 20rpx 28rpx; background: #fff; border-bottom: 1rpx solid #E9E4DD; }
.peer { font-size: 32rpx; font-weight: 600; color: #292520; }
.block { font-size: 25rpx; color: #A3471C; padding: 8rpx 16rpx; background: #FFF0E5; border-radius: 20rpx; }
.body { flex: 1; padding: 24rpx; box-sizing: border-box; }
.load-older { text-align: center; color: #A3471C; font-size: 24rpx; padding: 16rpx 0 24rpx; }
.row { display: flex; margin-bottom: 22rpx; }.mine { justify-content: flex-end; }
.bubble { max-width: 72%; padding: 20rpx 24rpx; background: #fff; border-radius: 18rpx; font-size: 28rpx; line-height: 1.6; color: #292520; word-break: break-word; }
.mine .bubble { background: #B84F20; color: #FFFFFF; }
.bubble-recalled { background: #f1ede1; color: #6F6962; font-style: italic; }
.hint { text-align: center; color: #6F6962; font-size: 24rpx; padding: 60rpx 30rpx; }
.footer { display: flex; align-items: center; gap: 16rpx; padding: 16rpx 20rpx; padding-bottom: calc(16rpx + env(safe-area-inset-bottom)); background: #fff; border-top: 1rpx solid #E9E4DD; }
.input { flex: 1; height: 78rpx; background: #FAF8F4; border-radius: 40rpx; padding: 0 28rpx; font-size: 27rpx; }
.send { margin: 0; padding: 0 30rpx; height: 78rpx; line-height: 78rpx; background: #B84F20; color: #FFFFFF; font-size: 27rpx; border-radius: 40rpx; }.send[disabled] { background: #E9E4DD; color: #999; }
.suggest-bar { display: flex; flex-wrap: wrap; gap: 14rpx; padding: 16rpx 20rpx 0; background: #fff; border-top: 1rpx solid #E9E4DD; }
.suggest-chip { padding: 12rpx 22rpx; background: #FFF0E5; color: #6b4a00; border-radius: 30rpx; font-size: 24rpx; max-width: 100%; word-break: break-all; }
.ai-btn { margin: 0; padding: 0 18rpx; height: 78rpx; line-height: 78rpx; background: #f1ede1; color: #A3471C; font-size: 24rpx; border-radius: 40rpx; white-space: nowrap; flex-shrink: 0; }
.ai-btn[disabled] { background: #E9E4DD; color: #bbb; }
</style>
