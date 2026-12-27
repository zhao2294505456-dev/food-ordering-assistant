<script setup lang="ts">
import { nextTick, onUnmounted, ref, watch } from 'vue'
import { useMemberStore } from '@/stores'
import { askDingding } from '@/services/group-notification'
import { getGroup } from '@/services/group-order'
import type { DingdingReply, DingdingSource } from '@/types/group-notification'

const props = defineProps<{ groupId?: string }>()
const member = useMemberStore()
type Turn = { id: number; role: 'user' | 'assistant'; content: string; reply?: DingdingReply }
const turns = ref<Turn[]>([])
const input = ref('')
const busy = ref(false)
const opening = ref(false)
const error = ref('')
const scrollTarget = ref('')
let sequence = 0
let generation = 0
onUnmounted(() => { generation++ })
watch(() => [member.profile?.token, props.groupId], () => {
  generation++; turns.value = []; input.value = ''; error.value = ''; busy.value = false; opening.value = false
})
async function scroll() { await nextTick(); scrollTarget.value = ''; await nextTick(); scrollTarget.value = 'dingding-bottom' }
async function send(question = input.value) {
  const message = question.trim()
  if (!message || busy.value || !member.profile?.token) return
  const current = ++generation
  const history = turns.value.slice(-6).map((turn) => ({ role: turn.role, content: turn.content.slice(0, 1500) }))
  const mine: Turn = { id: ++sequence, role: 'user', content: message }
  turns.value.push(mine); input.value = ''; error.value = ''; busy.value = true; void scroll()
  try {
    const reply = (await askDingding({ message, groupId: props.groupId, history })).data
    if (current !== generation) return
    turns.value.push({ id: ++sequence, role: 'assistant', content: reply.text, reply })
    if (turns.value.length > 20) turns.value.splice(0, turns.value.length - 20)
  } catch (reason) {
    if (current !== generation) return
    turns.value = turns.value.filter((turn) => turn.id !== mine.id)
    input.value = message
    error.value = (reason as { data?: { msg?: string } })?.data?.msg || '这次没能查到结果，请检查连接后重试。'
  } finally { if (current === generation) { busy.value = false; void scroll() } }
}
async function enter(source: DingdingSource) {
  if (opening.value || !source.groupId) return
  opening.value = true; error.value = ''
  const token = member.profile?.token
  try {
    await getGroup(source.groupId)
    if (token !== member.profile?.token) return
    const page = source.target === 'BILL' ? 'bill' : 'detail'
    const version = source.target === 'BILL' && source.billVersion ? `&notificationBillVersion=${source.billVersion}` : ''
    uni.navigateTo({ url: `/pages/group/${page}?id=${encodeURIComponent(source.groupId)}${version}`,
      fail: () => { error.value = '页面暂时无法打开，请重试。' } })
  } catch { error.value = '该拼单暂时无法查看，请重新核对当前权限。' }
  finally { opening.value = false }
}
</script>

<template>
  <view class="dingding-chat">
    <text class="scope">{{ props.groupId ? '只查询当前拼单的可见记录' : '查询我发起的在进行拼单成员及我收到的动态' }} · 不读取私信</text>
    <scroll-view class="turns" scroll-y :scroll-into-view="scrollTarget" scroll-with-animation>
      <view v-if="!turns.length" class="welcome">我是盯盯，报信也能帮你查记录啦！试着问我“谁找我拼单？”</view>
      <view v-for="turn in turns" :key="turn.id" :class="['turn', turn.role]">
        <text class="answer" selectable>{{ turn.content }}</text>
        <template v-if="turn.reply">
          <text class="mode">{{ turn.reply.mode === 'DEEPSEEK' ? 'DeepSeek 整理' : '本站记录答复' }} · {{ turn.reply.asOf.replace('T', ' ').slice(5, 16) }}</text>
          <text class="notice">{{ turn.reply.notice }}</text>
          <button v-for="(source, index) in turn.reply.sources" :key="source.ref" class="source" :disabled="opening" @tap="enter(source)">{{ index + 1 }}. {{ source.target === 'BILL' ? '查看相关账单' : '查看相关拼单' }} →</button>
        </template>
      </view>
      <view v-if="busy" class="thinking">盯盯正在核对你可见的记录…</view>
      <view id="dingding-bottom" />
    </scroll-view>
    <view class="suggestions"><button :disabled="busy" @tap="send('谁找我拼单？')">谁找我拼单？</button><button :disabled="busy" @tap="send('有哪些未读动态？')">未读动态</button><button :disabled="busy" @tap="send('谁登记了补款？')">补款记录</button></view>
    <text v-if="error" class="chat-error" role="alert">{{ error }}</text>
    <view class="composer"><input v-model="input" maxlength="1000" placeholder="问盯盯：谁加入我的拼单？" :disabled="busy" confirm-type="send" @confirm="send()" /><button :disabled="busy || !input.trim()" @tap="send()">{{ busy ? '整理中' : '发送' }}</button></view>
  </view>
</template>

<style scoped lang="scss">
.dingding-chat { display: flex; flex-direction: column; min-height: 0; flex: 1; padding: 0 14px 12px; }.scope { font-size: 10px; color: #9b824e; padding-top: 6px; }.turns { flex: auto; height: 34vh; min-height: 130px; max-height: 350px; }.welcome { background: #fff5d7; border-radius: 12px; padding: 13px; font-size: 13px; line-height: 1.8; margin-bottom: 12px; }.turn { display: flex; flex-direction: column; margin: 10px 0; padding: 12px; border-radius: 12px; background: #f7f1e4; }.turn.user { margin-left: 30px; background: #ffe7a1; }.answer { white-space: pre-wrap; word-break: break-word; font-size: 13px; line-height: 1.85; }.mode { font-size: 10px; color: #a18142; margin-top: 9px; }.notice { font-size: 10px; color: #9b8a70; line-height: 1.6; margin: 5px 0; }.source { background: #fffaf0; color: #8f6726; font-size: 11px; line-height: 1.7; margin: 5px 0 0; text-align: left; padding: 5px 8px; }.thinking { color: #a38a55; font-size: 12px; padding: 14px 0; }.suggestions { display: flex; gap: 6px; flex-wrap: wrap; margin: 10px 0; }.suggestions button { margin: 0; padding: 6px 8px; background: #f6ecd3; color: #89632a; font-size: 11px; line-height: 1.5; }.composer { display: flex; gap: 7px; }.composer input { flex: 1; min-width: 0; height: 39px; padding: 0 10px; background: #f7f1e6; border-radius: 10px; font-size: 12px; }.composer button { background: #ffcc55; color: #674c1b; line-height: 39px; font-size: 12px; padding: 0 12px; margin: 0; }.chat-error { color: #b6583e; font-size: 12px; padding: 4px 0 8px; }
</style>
