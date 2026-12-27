<script setup lang="ts">
import { ref } from 'vue'
import DingdingChat from './DingdingChat.vue'
import { useGroupNotifications } from '@/stores/modules/group-notifications'
import { getGroup } from '@/services/group-order'
import type { GroupNotification } from '@/types/group-notification'

defineProps<{ petSrc: string; groupId?: string }>()
const emit = defineEmits<{ close: [] }>()
const notifications = useGroupNotifications()
const tab = ref<'messages' | 'chat'>('messages')
const opening = ref(false)
const marking = ref(false)
const actionError = ref('')
void notifications.load()
async function enter(item: GroupNotification) {
  if (opening.value || marking.value) return
  opening.value = true; actionError.value = ''
  try {
    // 只读取已有成员详情，不调用 join，不利用通知跳过成员权限。
    await getGroup(item.groupId)
    if (!(await notifications.markRead(item.id))) return
    const page = item.target === 'BILL' ? 'bill' : 'detail'
    const revision = item.target === 'BILL' && item.billVersion ? `&notificationBillVersion=${item.billVersion}` : ''
    uni.navigateTo({ url: `/pages/group/${page}?id=${encodeURIComponent(item.groupId)}${revision}`,
      success: () => emit('close'), fail: () => { actionError.value = '页面暂时无法打开，请重试。' } })
  } catch { actionError.value = '该拼单暂时无法查看，或已读未能保存，请检查连接后重试。' }
  finally { opening.value = false }
}
async function markAll() {
  if (marking.value || opening.value) return
  marking.value = true; actionError.value = ''
  try { await notifications.markAll() }
  catch { actionError.value = '已读状态未能保存，请重试。' }
  finally { marking.value = false }
}
const time = (value: string) => value.replace('T', ' ').slice(5, 16)
</script>

<template>
  <view class="notification-shade" @tap="emit('close')" />
  <view class="notification-panel" role="dialog" aria-label="盯盯拼单消息">
    <view class="panel-head">
      <image :src="petSrc" mode="aspectFit" class="avatar" />
      <view class="heading"><text class="title">盯盯 · 问答与报信</text><text class="subtitle">{{ notifications.summary.unreadCount }} 条未读 · 拼单动态</text></view>
      <button class="quiet" aria-label="关闭拼单消息" @tap="emit('close')">收起 ×</button>
    </view>
    <view class="tabs"><button :class="{ active: tab === 'messages' }" @tap="tab = 'messages'">拼单消息</button><button :class="{ active: tab === 'chat' }" @tap="tab = 'chat'">问问盯盯</button></view>
    <view v-show="tab === 'messages'" class="toolbar">
      <button class="quiet" :disabled="marking || opening || !notifications.listLatestId || !notifications.summary.unreadCount" @tap="markAll">{{ marking ? '保存中…' : '全部已读' }}</button>
    </view>
    <view v-if="actionError" class="error" role="alert">{{ actionError }}</view>
    <scroll-view v-show="tab === 'messages'" class="notification-list" scroll-y>
      <view v-if="!notifications.items.length && !notifications.loading && !notifications.error" class="empty">
        <image :src="petSrc" mode="aspectFit" />
        <text>暂时没有拼单消息</text><text class="subtitle">有新搭子、账单或补款动态，盯盯会来报信。</text>
      </view>
      <button v-for="item in notifications.items" :key="item.id" class="notification" :class="{ unread: !item.readAt }" :disabled="opening || marking" @tap="enter(item)">
        <view class="line"><text class="shop">{{ item.shopName }}</text><text class="time">{{ time(item.createdAt) }}</text></view>
        <view class="message"><text v-if="!item.readAt" class="dot" />{{ item.message }}</view>
        <text class="destination">{{ item.target === 'BILL' ? '查看最新账单' : '查看拼单' }} →</text>
      </button>
      <view v-if="notifications.error" class="error" role="alert">{{ notifications.error }}<button class="quiet" @tap="notifications.load()">重新加载</button></view>
      <button v-if="notifications.nextCursor && !notifications.error" class="load-more" :disabled="notifications.loading" @tap="notifications.load(true)">{{ notifications.loading ? '加载中…' : '查看更早的消息' }}</button>
      <view v-else-if="notifications.loading" class="empty">正在收取消息…</view>
    </scroll-view>
    <DingdingChat v-show="tab === 'chat'" :group-id="groupId" />
    <text class="footnote">站内业务提醒 · 登记补款后仍需发起人核对收款</text>
  </view>
</template>

<style scoped lang="scss">
button { margin: 0; font-size: 13px; line-height: 1.7; } button::after { border: 0; }
.notification-shade { position: fixed; inset: 0; background: #211a125c; z-index: 1001; }
.notification-panel { position: fixed; z-index: 1002; right: 18px; bottom: max(20px, env(safe-area-inset-bottom)); width: min(420px, calc(100vw - 24px)); max-height: min(660px, 83vh); display: flex; flex-direction: column; background: #fffdf8; border: 1px solid #e9dfc7; border-radius: 24px; overflow: hidden; box-shadow: 0 18px 70px #49331c30; color: #493a21; }
.tabs { display: flex; gap: 8px; padding: 8px 16px; }.tabs button { flex: 1; background: #f7f1e5; color: #977d4e; border-radius: 10px; padding: 8px; }.tabs button.active { background: #ffda7b; color: #674817; }
.panel-head { display: flex; align-items: center; gap: 10px; padding: 18px 14px 8px; }.avatar { width: 54px; height: 54px; flex: none; }.heading { display: flex; flex: 1; flex-direction: column; }.title { font-size: 18px; font-weight: 700; }.subtitle { color: #8e8168; font-size: 12px; line-height: 1.8; }
.quiet { background: transparent; padding: 6px; color: #8c6925; }.quiet[disabled] { opacity: .5; }.toolbar { display: flex; justify-content: flex-end; padding: 6px 16px 12px; border-bottom: 1px solid #efe8d9; }
.notification-list { flex: auto; min-height: 160px; max-height: 52vh; }.notification { width: 100%; padding: 16px 18px; text-align: left; background: #fffdf8; border-bottom: 1px solid #f0eadf; border-radius: 0; font-weight: normal; }.notification.unread { background: #fff8df; }.line { display: flex; justify-content: space-between; gap: 8px; }.shop { font-size: 13px; font-weight: 650; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }.time { color: #a39781; font-size: 11px; flex: none; }.message { margin-top: 8px; line-height: 1.8; font-size: 14px; }.dot { display: inline-block; width: 7px; height: 7px; border-radius: 50%; background: #c45d3b; margin-right: 7px; }.destination { font-size: 11px; color: #9b7c37; display: block; margin-top: 6px; }.empty { display: flex; flex-direction: column; align-items: center; text-align: center; padding: 26px 18px; color: #8e8168; gap: 10px; font-size: 14px; }.empty image { width: 90px; height: 90px; }.error { padding: 12px 18px; background: #fff1eb; color: #b95639; font-size: 13px; }.load-more { margin: 12px auto; color: #8c6925; background: #f8f0db; padding: 10px 18px; }.footnote { padding: 12px 18px; font-size: 11px; color: #a08d6c; border-top: 1px solid #eee4d1; }
@media(max-width:760px) { .notification-panel { right: 12px; bottom: calc(12px + env(safe-area-inset-bottom)); border-radius: 20px; } }
</style>
