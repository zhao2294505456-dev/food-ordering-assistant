<script setup lang="ts">
import { ref } from 'vue'
import { onHide, onShow } from '@dcloudio/uni-app'
import { useMemberStore } from '@/stores'
import { listConversations } from '@/services/message'
import type { ConversationSummary } from '@/types/message'
import { useMessageUnread } from '@/stores/modules/message-unread'
import CampusBottomNav from '@/components/CampusBottomNav.vue'

const member = useMemberStore()
const unread = useMessageUnread()
const conversations = ref<ConversationSummary[]>([])
const loading = ref(false)
const error = ref('')
let visible = false
let poll: ReturnType<typeof setInterval> | undefined

async function load() {
  if (loading.value) return
  const token = member.profile?.token
  loading.value = true
  try {
    const result = await listConversations()
    if (!visible || token !== member.profile?.token) return
    conversations.value = result.data
    error.value = ''
    void unread.refresh()
  } catch { error.value = '消息暂时无法加载，已保留当前列表。' }
  finally { loading.value = false }
}

onShow(() => {
  if (!member.profile?.token) { uni.reLaunch({ url: '/pages/login/login' }); return }
  visible = true
  void load()
  if (poll) clearInterval(poll)
  poll = setInterval(() => void load(), 10000)
})
onHide(() => { visible = false; if (poll) clearInterval(poll) })

function open(item: ConversationSummary) {
  uni.navigateTo({ url: `/pages/message/chat?conversationId=${item.conversationId}&peerId=${item.peerId}&peerName=${encodeURIComponent(item.peerName)}` })
}

function preview(item: ConversationSummary) {
  if (!item.lastStatus) return '还没有消息'
  return item.lastStatus === 'RECALLED' ? '[消息已撤回]' : item.lastContent
}

function timeText(value: string) {
  if (!value) return ''
  return value.replace('T', ' ').slice(5, 16)
}
</script>

<template>
  <view class="chat-list">
    <view class="message-heading"><view><view class="page-heading">消息</view><view class="page-intro">和拼单搭子聊一聊</view></view><button role="button" class="refresh" :disabled="loading" @tap="load">{{ loading ? '读取中' : '刷新' }}</button></view>
    <view v-if="error" class="load-error" role="alert">{{ error }}<button class="refresh" @tap="load">重试</button></view>
    <view v-if="loading && conversations.length === 0" class="empty">正在加载…</view>
    <view v-else-if="!error && conversations.length === 0" class="empty"><uni-icons type="chatbubble" size="36" color="#B84F20" /><view class="empty-title">还没有私信</view><view>进入拼单的成员列表，点「发私信」开始聊天。</view><navigator url="/pages/group/mine" open-type="switchTab" class="empty-link">查看我的拼单</navigator></view>
    <view v-for="item in conversations" :key="item.conversationId" class="item" @tap="open(item)">
      <view v-if="!item.peerAvatar" class="avatar avatar-text">{{ item.peerName.charAt(0) }}</view>
      <image v-else class="avatar" :src="item.peerAvatar" mode="aspectFill" />
      <view class="body">
        <view class="top">
          <text class="name">{{ item.peerName }}</text>
          <text class="time">{{ timeText(item.lastMessageAt) }}</text>
        </view>
        <view class="bottom">
          <text class="preview">{{ preview(item) }}</text>
          <text v-if="item.unread > 0" class="badge">{{ item.unread > 99 ? '99+' : item.unread }}</text>
        </view>
      </view>
    </view>
  </view>
  <CampusBottomNav active="messages" />
</template>

<style scoped lang="scss">
.chat-list { box-sizing: border-box; padding: 24px 20px 40px; max-width: 800px; margin: 0 auto; color: #242424; }
.message-heading { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; }
.page-intro { color: #757575; }
.refresh { box-sizing: border-box; flex-shrink: 0; margin: 0; padding: 0 14px; min-height: 44px; line-height: 42px; font-size: 13px; color: #555555; background: #FFFFFF; border: 1px solid #EEEEEE; border-radius: 10px; }
.refresh::after { border: 0; }
.refresh[disabled] { opacity: .55; color: #757575; }
.refresh:focus-visible, .empty-link:focus-visible { outline: 2px solid #242424; outline-offset: 3px; }
.load-error { display: flex; align-items: center; justify-content: space-between; gap: 12px; color: #B23832; padding: 12px; border-radius: 12px; background: #fff; font-size: 14px; margin-bottom: 16px; }
.empty-title { font-size: 18px; color: #242424; font-weight: 600; margin: 16px 0 8px; }
.empty-link { display: inline-flex; align-items: center; justify-content: center; box-sizing: border-box; min-height: 44px; color: #242424; background: #F4C542; border-radius: 10px; padding: 10px 20px; margin-top: 24px; font-size: 14px; line-height: 1.5; font-weight: 600; }
.item { display: flex; align-items: center; gap: 12px; padding: 16px; margin-bottom: 12px; background: #FFFFFF; border: 1px solid #EEEEEE; border-radius: 16px; }
.avatar { width: 46px; height: 46px; border-radius: 50%; background: #FFF7D8; flex-shrink: 0; }
.avatar-text { display: flex; align-items: center; justify-content: center; font-size: 18px; color: #B84F20; }
.body { flex: 1; min-width: 0; }
.top { display: flex; justify-content: space-between; align-items: baseline; gap: 12px; }
.name { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 15px; font-weight: 600; color: #242424; }
.time { flex-shrink: 0; font-size: 12px; color: #757575; }
.bottom { display: flex; justify-content: space-between; align-items: center; gap: 8px; margin-top: 8px; }
.preview { flex: 1; min-width: 0; font-size: 13px; color: #757575; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.badge { min-width: 18px; height: 18px; box-sizing: border-box; padding: 0 5px; border-radius: 9px; background: #B23832; color: #FFFFFF; font-size: 11px; display: flex; align-items: center; justify-content: center; }
.empty { box-sizing: border-box; max-width: 460px; margin: 0 auto; text-align: center; color: #757575; padding: 64px 16px 48px; font-size: 14px; line-height: 1.8; }
@media (max-width: 480px) { .chat-list { padding: 20px 16px 32px; } }
</style>
