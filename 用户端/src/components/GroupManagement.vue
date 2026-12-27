<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { useMemberStore } from '@/stores'
import { getGroupManagement, leaveGroup, manageGroup, updatePublication } from '@/services/group-order'
import type { GroupDetail, GroupManagement } from '@/types/group-order'
import AccessibleAction from './AccessibleAction.vue'

const props = defineProps<{ detail: GroupDetail }>()
const emit = defineEmits<{ changed: []; left: []; status: [value: GroupManagement] }>()
const member = useMemberStore()
const state = ref<GroupManagement>()
const busy = ref(false)
const confirming = ref(false)
const editing = ref(false)
const editingVersion = ref(0)
const reason = ref('')
const error = ref('')
const dialog = ref<{ title: string; content: string }>()
let resolveDialog: ((accepted: boolean) => void) | undefined
let dialogOriginId = ''
const isOwner = computed(() => member.profile?.id === props.detail.order.ownerId)
const isOpen = computed(() => props.detail.order.status === 'OPEN')
const allowed = (action: string) => state.value?.availableActions?.includes(action) ?? false
const hasConflict = computed(() => editing.value && !!state.value && state.value.version !== editingVersion.value)
const form = ref({ shopName: '', demand: '', pickupPoint: '', meituanUrl: '', taobaoUrl: '', deadline: '' })
let timer: ReturnType<typeof setInterval> | undefined
let seq = 0
let active = true
const retries = new Map<string, string>()
function setState(value: GroupManagement) { state.value = value; emit('status', value) }
function requestKey(signature: string) {
  const existing = retries.get(signature); if (existing) return existing
  const requestCrypto = typeof crypto === 'undefined' ? undefined : crypto
  if (!requestCrypto?.getRandomValues) throw new Error('当前环境无法安全生成请求编号，请使用安全浏览器')
  const bytes = requestCrypto.getRandomValues(new Uint8Array(16)); bytes[6] = (bytes[6] & 15) | 64; bytes[8] = (bytes[8] & 63) | 128
  const hex = [...bytes].map((x) => x.toString(16).padStart(2, '0')).join('')
  const key = `${hex.slice(0,8)}-${hex.slice(8,12)}-${hex.slice(12,16)}-${hex.slice(16,20)}-${hex.slice(20)}`
  retries.set(signature, key); return key
}
function requestError(value: unknown, fallback: string) {
  if (value instanceof Error) return value.message
  if (value && typeof value === 'object' && 'data' in value) {
    const data = value.data
    if (data && typeof data === 'object' && 'msg' in data && typeof data.msg === 'string') return data.msg
  }
  return fallback
}
async function refresh() {
  const n = ++seq
  try { const result = await getGroupManagement(props.detail.order.id); if (n === seq) { setState(result.data); error.value = '' } }
  catch { if (n === seq) error.value = '无法读取管理状态，请检查数据库迁移和网络。' }
}
onMounted(() => { void refresh(); timer = setInterval(refresh, 10000) })
onUnmounted(() => { active = false; seq++; if (timer) clearInterval(timer); resolveDialog?.(false); resolveDialog = undefined })
watch(() => props.detail.order.id, () => {
  finishDialog(false); editing.value = false; state.value = undefined; error.value = ''; reason.value = ''
  void refresh()
})
function focusManagement() {
  // #ifdef H5
  void nextTick(() => document.querySelector<HTMLElement>('#m5-management-title')?.focus())
  // #endif
}
// H5 的 uni-input 将 aria-label 放在包装元素上；把名称同步给真正获得焦点的原生控件。
function labelNativeFields() {
  // #ifdef H5
  void nextTick(() => document.querySelectorAll('.management-panel uni-input[aria-label], .management-panel uni-textarea[aria-label]').forEach((wrapper) => {
    const input = wrapper.querySelector('input, textarea')
    const label = wrapper.getAttribute('aria-label')
    if (input && label) input.setAttribute('aria-label', label)
  }))
  // #endif
}
watch([editing, state], labelNativeFields, { flush: 'post' })
function beginEdit() {
  if (!state.value) return
  const publication = state.value.publication
  form.value = { shopName: publication.shopName, demand: publication.demand, pickupPoint: publication.pickupPoint,
    meituanUrl: publication.meituanUrl || '', taobaoUrl: publication.taobaoUrl || '', deadline: (publication.deadline || '').replace(' ', 'T') }
  editingVersion.value = state.value.version; editing.value = true
  // #ifdef H5
  void nextTick(() => setTimeout(() => { if (editing.value) document.querySelector<HTMLInputElement>('.management-panel .editor input')?.focus() }, 100))
  // #endif
}
function cancelEdit() {
  editing.value = false
  // #ifdef H5
  void nextTick(() => document.querySelector<HTMLElement>('.management-panel #m5-edit-publication')?.focus())
  // #endif
}
async function ask(source: string, title: string, content: string) {
  return await new Promise<boolean>((resolve) => {
    resolveDialog = resolve
    // #ifdef H5
    // Safari 和辅助操作可能直接激活按钮，activeElement 仍指向上一个输入框。
    dialogOriginId = 'm5-trigger-' + source
    // #endif
    dialog.value = { title, content }
    // #ifdef H5
    void nextTick(() => document.querySelector<HTMLElement>('#m5-dialog-cancel')?.focus())
    // #endif
  })
}
function finishDialog(accepted: boolean) {
  if (!resolveDialog) return
  const resolve = resolveDialog; resolveDialog = undefined; dialog.value = undefined
  // #ifdef H5
  const originId = dialogOriginId
  dialogOriginId = ''
  if (!accepted) void nextTick(() => {
    const origin = document.getElementById(originId)
    if (origin && !origin.matches('[disabled], [aria-disabled="true"]')) origin.focus()
    else focusManagement()
  })
  // #endif
  resolve(accepted)
}
function cycleDialogFocus(event: KeyboardEvent) {
  // #ifdef H5
  const cancel = document.querySelector<HTMLElement>('#m5-dialog-cancel')
  const confirm = document.querySelector<HTMLElement>('#m5-dialog-confirm')
  const target = event.shiftKey ? (document.activeElement === cancel ? confirm : cancel) : (document.activeElement === confirm ? cancel : confirm)
  target?.focus()
  // #endif
}
async function save() {
  if (!state.value || busy.value || confirming.value || hasConflict.value) return
  const groupId = props.detail.order.id
  const deadline = form.value.deadline.trim()
  if (deadline && !/^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d$/.test(deadline)) { error.value = '截止时间格式为 YYYY-MM-DDTHH:mm:ss（北京时间）'; return }
  const data = { ...form.value, deadline: deadline || null, expectedVersion: editingVersion.value }
  const signature = groupId + ':publication:' + JSON.stringify(data)
  confirming.value = true
  let accepted = false
  try { accepted = await ask('save', '确认修改发布信息', '修改后全部已有成员需要重新确认，确认完成前不能锁单。') } finally { confirming.value = false }
  if (!accepted || props.detail.order.id !== groupId) return
  busy.value = true
  try { const result = await updatePublication(groupId, data, requestKey(signature)); retries.delete(signature); if (props.detail.order.id === groupId) { setState(result.data); editing.value = false; emit('changed'); uni.showToast({ title: '已保存', icon: 'success' }) } }
  catch (e) { if (props.detail.order.id === groupId) error.value = requestError(e, '保存失败，请刷新后检查版本') }
  finally { busy.value = false; if (props.detail.order.id === groupId) focusManagement() }
}
async function act(action: 'pause' | 'resume' | 'cancel' | 'hide' | 'restore' | 'confirm') {
  if (!state.value || busy.value || confirming.value) return
  const groupId = props.detail.order.id
  const snapshot = state.value
  let content = ''
  if (action === 'cancel') {
    if (!reason.value.trim()) { error.value = '请填写取消原因'; return }
    content = '取消不可逆，会停止站内拼单，成员仍可查看。请先自行核实外部平台订单及款项；本站不会撤单或退款。'
  } else if (action === 'hide' && isOpen.value) {
    if (!reason.value.trim()) { error.value = '请填写取消原因'; return }
    content = '此单目前只有你一人，确认后将先取消拼单再从你的列表移除，取消不可逆；恢复显示不会重启订单。请先自行核实外部订单及款项。'
  } else if (action === 'hide') content = '仅从你的列表移除，其他成员和举报记录仍保留；之后可恢复显示。'
  else if (action === 'pause') content = '停止接收新成员，已有成员在截止前仍可选餐；之后可恢复招募。'
  else if (action === 'resume') content = '恢复接收新成员；已取消的拼单不能恢复招募。'
  else if (action === 'restore') content = '恢复在你的列表中显示，不改变拼单状态。'
  else content = '确认你已阅读当前发布信息及变更。'
  confirming.value = true
  let accepted = false
  try { accepted = await ask(action, { pause:'中止招募', resume:'恢复招募', cancel:'取消拼单', hide:'从我的列表移除', restore:'恢复显示', confirm:'确认发布信息' }[action], content) } finally { confirming.value = false }
  if (!accepted || props.detail.order.id !== groupId) return
  const data: Record<string, unknown> = action === 'confirm' ? { expectedRevision: snapshot.revision } : { expectedVersion: snapshot.version,
    ...(action === 'cancel' || (action === 'hide' && isOpen.value) ? { reason: reason.value.trim(), acknowledgedExternal: true } : {}),
    ...(action === 'hide' && isOpen.value ? { cancelAndHide: true } : {}) }
  const signature = groupId + ':' + action + ':' + JSON.stringify(data)
  busy.value = true
  try { const result = await manageGroup(groupId, action, data, requestKey(signature)); retries.delete(signature); if (props.detail.order.id === groupId) { setState(result.data); emit('changed'); uni.showToast({ title: '操作成功', icon: 'success' }) } }
  catch (e) { if (props.detail.order.id === groupId) error.value = requestError(e, '操作失败，请刷新后重试') }
  finally { busy.value = false; if (props.detail.order.id === groupId) focusManagement() }
}
async function leave() {
  if (!state.value || busy.value || confirming.value || !allowed('leave') || isOwner.value) return
  const groupId = props.detail.order.id
  const token = member.profile?.token
  const version = state.value.version
  confirming.value = true
  let accepted = false
  try {
    accepted = await ask('leave', '退出拼单', '退出后，你不再是本单成员，已选餐品会从有效清单撤下，原参与和餐品记录保留。确认退出吗？')
  } finally { confirming.value = false }
  if (!accepted || !active || props.detail.order.id !== groupId || token !== member.profile?.token) return
  const signature = groupId + ':leave:' + version
  busy.value = true
  try {
    const result = await leaveGroup(groupId, version, requestKey(signature))
    if (!active || props.detail.order.id !== groupId || token !== member.profile?.token) return
    if (!result.data.left || result.data.groupId !== groupId) throw new Error('退出结果暂时无法确认，请重试')
    retries.delete(signature)
    emit('left')
  } catch (e) {
    if (active && props.detail.order.id === groupId && token === member.profile?.token) error.value = requestError(e, '退出失败，请重试')
  } finally { busy.value = false }
}
</script>

<template>
  <view class="panel management-panel" aria-live="polite">
    <view id="m5-management-title" class="title" tabindex="-1">{{ isOwner ? '发单管理' : '发布信息确认' }}</view>
    <view v-if="error" class="notice">{{ error }}<AccessibleAction class="plain" @activate="refresh">重试</AccessibleAction></view>
    <template v-if="state">
      <view v-if="state.recruitmentPaused && isOpen" class="notice">招募已中止：已有成员仍可在截止前选餐。</view>
      <view v-if="detail.order.status === 'CANCELLED'" class="notice">拼单已取消：{{ state.cancelReason }}。本站未自动取消外部订单或退款。<view v-if="state.canceledAt">取消时间（北京时间）：{{ state.canceledAt.replace('T', ' ') }}</view></view>
      <view v-if="state.revision > 0 && isOpen" class="notice">发布信息已更新，尚有 {{ state.pendingConfirmations }} 位成员待确认。
        <view>当前版本店铺：{{ state.publication.shopName }}</view>
        <view>需求：{{ state.publication.demand }}</view>
        <view>取餐点：{{ state.publication.pickupPoint }}</view>
        <view>截止：{{ state.publication.deadline || '未设置' }}</view>
        <view>美团链接：{{ state.publication.meituanUrl || '未设置' }}</view>
        <view>淘宝闪购链接：{{ state.publication.taobaoUrl || '未设置' }}</view>
        <AccessibleAction v-if="allowed('confirm')" class="plain" :disabled="busy" id="m5-trigger-confirm" @activate="act('confirm')">我已阅读并确认</AccessibleAction>
      </view>
      <template v-if="isOwner">
        <view v-if="state.hiddenForOwner" class="notice">已从你的常规列表移除；恢复显示不会改变拼单状态。</view>
        <view class="row">
          <AccessibleAction v-if="allowed('publication') && !editing" id="m5-edit-publication" class="plain" :disabled="busy" @activate="beginEdit">编辑发布信息</AccessibleAction>
          <AccessibleAction v-if="allowed('pause') || allowed('resume')" class="plain" :disabled="busy" :id="state.recruitmentPaused ? 'm5-trigger-resume' : 'm5-trigger-pause'" @activate="act(state.recruitmentPaused ? 'resume' : 'pause')">{{ state.recruitmentPaused ? '恢复招募' : '中止招募' }}</AccessibleAction>
          <AccessibleAction v-if="allowed('restore')" class="plain" :disabled="busy" id="m5-trigger-restore" @activate="act('restore')">恢复显示</AccessibleAction>
          <AccessibleAction v-else-if="allowed('hide')" class="plain" :disabled="busy" id="m5-trigger-hide" @activate="act('hide')">{{ isOpen ? '取消并移除' : '从我的列表移除' }}</AccessibleAction>
        </view>
        <view v-if="editing" class="editor">
          <view class="label">店铺名称（1–80 字）</view><input v-model="form.shopName" aria-label="店铺名称" maxlength="80" />
          <view class="label">拼单需求（1–1000 字）</view><textarea v-model="form.demand" aria-label="拼单需求" maxlength="1000" />
          <view class="label">共同取餐点（1–120 字）</view><input v-model="form.pickupPoint" aria-label="共同取餐点" maxlength="120" />
          <view class="label">美团链接（可留空，分享文案最多 6000 字，官方 HTTPS 链接最多 2048 字）</view><textarea v-model="form.meituanUrl" aria-label="美团链接，可留空" maxlength="6000" />
          <view class="label">淘宝闪购链接（可留空，分享文案最多 6000 字，官方 HTTPS 链接最多 2048 字）</view><textarea v-model="form.taobaoUrl" aria-label="淘宝闪购链接，可留空" maxlength="6000" />
          <view class="label">截止时间（北京时间，留空表示不设置）</view><input v-model="form.deadline" aria-label="截止时间，北京时间，留空表示不设置" placeholder="2026-12-31T18:00:00" />
          <view v-if="hasConflict" class="notice">拼单已变化，输入仍保留；请复制需要的内容，重新加载后确认。</view>
          <view class="row"><AccessibleAction class="primary" :disabled="busy || hasConflict" id="m5-trigger-save" @activate="save">保存修改</AccessibleAction><AccessibleAction class="plain" @activate="cancelEdit">取消编辑</AccessibleAction></view>
        </view>
        <view v-if="allowed('cancel')" class="danger">
          <view class="label">取消原因（1–200 字）</view><input v-model="reason" aria-label="取消原因" maxlength="200" placeholder="向成员说明取消原因" />
          <AccessibleAction class="plain" :disabled="busy" id="m5-trigger-cancel" @activate="act('cancel')">取消拼单</AccessibleAction>
        </view>
      </template>
      <template v-else>
        <view v-if="allowed('leave')" class="row">
          <AccessibleAction id="m5-trigger-leave" class="primary" :disabled="busy || confirming" @activate="leave">退出拼单</AccessibleAction>
        </view>
        <view v-else-if="['READY','ORDERED'].includes(detail.order.status)" class="notice">清单已确认，不能自行退出；如有变动请先联系发起人处理。</view>
      </template>
    </template>
    <view v-if="dialog" class="dialog-backdrop" @keydown.esc.prevent="finishDialog(false)" @keydown.tab.prevent="cycleDialogFocus">
      <view class="dialog" role="dialog" aria-modal="true" aria-labelledby="m5-dialog-title" aria-describedby="m5-dialog-content">
        <view id="m5-dialog-title" class="dialog-title">{{ dialog.title }}</view>
        <view id="m5-dialog-content" class="dialog-content">{{ dialog.content }}</view>
        <view class="row dialog-actions">
          <AccessibleAction id="m5-dialog-cancel" class="plain" @activate="finishDialog(false)">取消</AccessibleAction>
          <AccessibleAction id="m5-dialog-confirm" class="primary" @activate="finishDialog(true)">确认</AccessibleAction>
        </view>
      </view>
    </view>
  </view>
</template>
<style scoped lang="scss">
.panel { background:#fff; border:1rpx solid #EEEEEE; border-radius:24rpx; padding:28rpx; margin-bottom:24rpx; }
.title { font-size:30rpx; font-weight:700; }.label { margin:18rpx 0 10rpx; font-size:25rpx; }
.row { display:flex; flex-wrap:wrap; gap:12rpx; margin-top:18rpx; }.plain,.primary { margin:0; font-size:25rpx; border-radius:14rpx; }.primary { background:#F4C542; color: #242424; }
input,textarea { box-sizing:border-box; width:100%; background:#FFFFFF; padding:18rpx; border-radius:14rpx; font-size:26rpx; }
input { height:calc(1.6em + 36rpx); min-height:44px; }
textarea { height:120rpx; }
.notice { margin-top:14rpx; padding:18rpx; background:#FFF7D8; border-radius:14rpx; font-size:25rpx; line-height:1.5; }.danger { border-top:1rpx solid #EEEEEE; margin-top:24rpx; }
.dialog-backdrop { position:fixed; inset:0; z-index:999; display:flex; align-items:center; justify-content:center; padding:32rpx; background:rgba(0,0,0,.45); }
.dialog { width:100%; max-width:620rpx; padding:32rpx; border-radius:20rpx; background:#fff; box-sizing:border-box; }
.dialog-title { font-size:32rpx; font-weight:700; }.dialog-content { margin-top:20rpx; font-size:27rpx; line-height:1.6; }.dialog-actions { justify-content:flex-end; margin-top:28rpx; }
.plain { background:#FFF7D8; color:#555555; border:1px solid #EEEEEE; }
.plain::after,.primary::after { border:0; }
.danger .plain { color:#B23832; background:#FFFFFF; }
.primary[disabled],.plain[disabled] { background:#EEEEEE; color:#757575; }
</style>
