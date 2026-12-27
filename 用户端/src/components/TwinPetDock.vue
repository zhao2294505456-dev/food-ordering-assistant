<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { onHide, onShow } from '@dcloudio/uni-app'
import { useGroupNotifications } from '@/stores/modules/group-notifications'
import { petAsset, petPositions, petAnchors } from '@/utils/twin-pets'
import type { PetRole } from '@/utils/twin-pets'
import GroupNotificationPanel from './GroupNotificationPanel.vue'

const props = defineProps<{ assistantOpen: boolean; groupId?: string; quiet?: boolean }>()
const emit = defineEmits<{ ask: []; notificationsOpen: [] }>()
const notifications = useGroupNotifications()
const roles: PetRole[] = ['count', 'track']
const labels = { count: '凑凑', track: '盯盯' }
const visible = ref(true)
const showMessages = ref(false)
const focused = ref(false)
const reduced = ref(false)
const viewport = reactive({ width: 375, height: 700 })
const size = computed(() => viewport.width <= 760 ? { width: 64, height: 73 } : { width: 103, height: 112 })
const motion = reactive<Record<PetRole, string>>({ count: '', track: '' })
const blocked = computed(() => props.assistantOpen || showMessages.value || props.quiet || focused.value || !visible.value)
const bubble = computed(() => blocked.value ? null : notifications.bubble)
const bubbleStyle = computed(() => {
  const width = Math.min(300, viewport.width - 36)
  const left = Math.max(18, Math.min(petPositions.track.x + size.value.width / 2 - width + 12, viewport.width - width - 18))
  const top = petPositions.track.y > 180 ? petPositions.track.y - 110 : petPositions.track.y + size.value.height + 8
  return { width: `${width}px`, left: `${left}px`, top: `${Math.max(60, Math.min(top, viewport.height - 150))}px` }
})
let walkTimer: ReturnType<typeof setInterval> | undefined
let layoutTimer: ReturnType<typeof setTimeout> | undefined
let layoutObserver: MutationObserver | undefined
const animationTimers: Partial<Record<PetRole, ReturnType<typeof setTimeout>>> = {}
let suppressUntil = 0
// Uni-app 的未知指针事件会丢失坐标；H5 在真实元素上绑定标准 PointerEvent。
const bindings = new Map<PetRole, { node: HTMLElement; down: EventListener; move: EventListener; up: EventListener }>()
const petRefs = { count: (el: unknown) => bindPet('count', el), track: (el: unknown) => bindPet('track', el) }
function unbind(role: PetRole) {
  const old = bindings.get(role)
  if (!old) return
  old.node.removeEventListener('pointerdown', old.down)
  old.node.removeEventListener('pointermove', old.move)
  old.node.removeEventListener('pointerup', old.up)
  old.node.removeEventListener('pointercancel', old.up)
  bindings.delete(role)
}
function bindPet(role: PetRole, instance: unknown) {
  // #ifdef H5
  const node = (instance as { $el?: HTMLElement } | null)?.$el ?? instance
  if (!(node instanceof HTMLElement)) { unbind(role); return }
  if (bindings.get(role)?.node === node) return
  unbind(role)
  const down: EventListener = (event) => start(role, event as PointerEvent)
  const moving: EventListener = (event) => move(event as PointerEvent)
  const up: EventListener = () => end()
  node.addEventListener('pointerdown', down)
  node.addEventListener('pointermove', moving)
  node.addEventListener('pointerup', up)
  node.addEventListener('pointercancel', up)
  bindings.set(role, { node, down, move: moving, up })
  // #endif
}
function activePage() {
  if (!visible.value) return false
  // #ifdef H5
  const page = bindings.get('count')?.node.closest('uni-page')
  const route = window.location.hash.replace(/^#\/?/, '').split('?')[0]
  if (page && (page.getAttribute('data-page') !== route || getComputedStyle(page).visibility === 'hidden' || getComputedStyle(page).display === 'none')) return false
  // #endif
  return true
}
type Pointer = { button?: number; clientX?: number; clientY?: number; touches?: ArrayLike<{ clientX: number; clientY: number }>; pointerId?: number; currentTarget?: EventTarget | null }
let drag: { role: PetRole; startX: number; startY: number; x: number; y: number; moved: boolean } | null = null

function clamp(role: PetRole) {
  const point = petPositions[role]
  point.x = Math.max(8, Math.min(point.x, viewport.width - size.value.width - 8))
  point.y = Math.max(62, Math.min(point.y, viewport.height - size.value.height - (props.groupId ? 100 : 82)))
}
function avoidActions() {
  // #ifdef H5
  if (props.assistantOpen || showMessages.value || focused.value || !activePage() || drag) return
  const page = bindings.get('count')?.node.closest('uni-page') || document.body
  const obstacles = Array.from(page.querySelectorAll('uni-button,button,input,textarea,a'))
    .filter((node) => !node.closest('.twin-pets,.assistant-panel'))
    .filter((node) => getComputedStyle(node).visibility !== 'hidden' && getComputedStyle(node).display !== 'none')
    .map((node) => node.getBoundingClientRect())
    .filter((box) => box.width > 0 && box.height > 0 && box.bottom > 62 && box.top < viewport.height)
  const overlaps = (x: number, y: number) => obstacles.some((box) => x < box.right + 5 && x + size.value.width > box.left - 5 && y < box.bottom + 5 && y + size.value.height > box.top - 5)
  for (const role of roles) {
    const current = petPositions[role]
    const anchor = petAnchors[role]
    const other = petPositions[role === 'count' ? 'track' : 'count']
    for (let row = 0; row <= 7; row++) {
      const y = anchor.y - row * (size.value.height + 12)
      if (y < 62) break
      const collidesWithPet = Math.abs(anchor.x - other.x) < size.value.width + 8 && Math.abs(y - other.y) < size.value.height
      if (!overlaps(anchor.x, y) && !collidesWithPet) { current.x = anchor.x; current.y = y; break }
    }
  }
  // #endif
}
function scheduleLayout() {
  if (layoutTimer) clearTimeout(layoutTimer)
  layoutTimer = setTimeout(avoidActions, 0)
}
function resize() {
  if (!activePage()) return
  const oldWidth = viewport.width; const oldHeight = viewport.height
  const info = uni.getSystemInfoSync()
  viewport.width = info.windowWidth; viewport.height = info.windowHeight
  // #ifdef H5
  viewport.width = Math.min(window.innerWidth, document.documentElement.clientWidth); viewport.height = window.innerHeight
  reduced.value = window.matchMedia('(prefers-reduced-motion: reduce)').matches
  // #endif
  for (const role of roles) {
    if (petAnchors[role].x >= 0) Object.assign(petPositions[role], {
      x: petAnchors[role].x + viewport.width - oldWidth,
      y: petAnchors[role].y + viewport.height - oldHeight,
    })
    if (petPositions[role].x < 0) {
      petPositions[role].x = viewport.width - (role === 'count' ? size.value.width * 2 + 28 : size.value.width + 14)
      petPositions[role].y = viewport.height - size.value.height - (props.groupId ? 112 : 94)
    }
    clamp(role)
  }
  // 桌面切到窄屏时，不能把两只宠物同时挤到同一个右边界。
  const count = petPositions.count; const track = petPositions.track
  if (Math.abs(count.x - track.x) < size.value.width + 8 && Math.abs(count.y - track.y) < size.value.height) {
    count.x = track.x - size.value.width - 12
    if (count.x < 8) { count.x = 8; track.x = count.x + size.value.width + 12 }
    clamp('count'); clamp('track')
  }
  roles.forEach((role) => Object.assign(petAnchors[role], petPositions[role]))
  scheduleLayout()
}
function greet(role: PetRole) {
  if (animationTimers[role]) clearTimeout(animationTimers[role])
  motion[role] = 'greet'
  animationTimers[role] = setTimeout(() => { motion[role] = '' }, 520)
}
function activate(role: PetRole) {
  if (Date.now() < suppressUntil || drag?.moved) return
  greet(role)
  if (role === 'count') { showMessages.value = false; emit('ask') }
  else { notifications.dismissBubble(); showMessages.value = true; emit('notificationsOpen') }
}
function point(event: Pointer) {
  const touch = event.touches?.[0]
  return { x: touch?.clientX ?? event.clientX ?? 0, y: touch?.clientY ?? event.clientY ?? 0 }
}
function start(role: PetRole, event: Pointer) {
  if (drag || blocked.value || (event.button != null && event.button !== 0)) return
  const p = point(event)
  drag = { role, startX: p.x, startY: p.y, ...petPositions[role], moved: false }
  motion[role] = ''
  if (event.pointerId != null) (event.currentTarget as HTMLElement | null)?.setPointerCapture?.(event.pointerId)
}
function move(event: Pointer) {
  if (!drag) return
  const p = point(event)
  const dx = p.x - drag.startX; const dy = p.y - drag.startY
  if (Math.abs(dx) + Math.abs(dy) > 7) drag.moved = true
  if (!drag.moved) return
  petPositions[drag.role].x = drag.x + dx; petPositions[drag.role].y = drag.y + dy
  clamp(drag.role)
}
function end() {
  if (drag?.moved) { suppressUntil = Date.now() + 450; Object.assign(petAnchors[drag.role], petPositions[drag.role]) }
  drag = null; scheduleLayout()
}
function stroll() {
  if (blocked.value || !activePage() || drag || reduced.value) return
  // #ifdef H5
  if (document.hidden || window.matchMedia('(prefers-reduced-motion: reduce)').matches) return
  // #endif
  for (const role of roles) {
    const old = { ...petPositions[role] }
    const other = petPositions[role === 'count' ? 'track' : 'count']
    petPositions[role].x += (Math.random() < .5 ? -1 : 1) * (12 + Math.random() * 16)
    petPositions[role].y += Math.random() * 8 - 4
    clamp(role)
    if (Math.abs(petPositions[role].x - other.x) < size.value.width + 8 && Math.abs(petPositions[role].y - other.y) < size.value.height) {
      petPositions[role].x = old.x; petPositions[role].y = old.y
      continue
    }
    motion[role] = 'step'
    Object.assign(petAnchors[role], petPositions[role])
    if (animationTimers[role]) clearTimeout(animationTimers[role])
    animationTimers[role] = setTimeout(() => { motion[role] = '' }, 850)
  }
  scheduleLayout()
}
function focusIn(event: FocusEvent) {
  const target = event.target as HTMLElement | null
  focused.value = !!target?.closest('input,textarea,[contenteditable="true"]')
  if (focused.value) notifications.dismissBubble()
}
function focusOut() { focused.value = false }
function keyboard(event: { height: number }) { focused.value = event.height > 0 }
watch(() => props.assistantOpen, (open) => { if (open) { showMessages.value = false; notifications.dismissBubble() } })
watch(blocked, (value) => { if (value) { end(); roles.forEach((role) => { motion[role] = '' }) } })
watch(() => notifications.bubble?.id, (id) => {
  if (!id || !activePage()) return
  if (blocked.value) notifications.dismissBubble()
  else greet('track')
})
onShow(() => { visible.value = true; resize() })
onHide(() => { visible.value = false; showMessages.value = false; end() })
onMounted(() => {
  resize(); walkTimer = setInterval(stroll, 7600)
  uni.onWindowResize(resize)
  if (typeof uni.onKeyboardHeightChange === 'function') uni.onKeyboardHeightChange(keyboard)
  // #ifdef H5
  document.addEventListener('focusin', focusIn); document.addEventListener('focusout', focusOut)
  document.addEventListener('scroll', scheduleLayout, true)
  layoutObserver = new MutationObserver(scheduleLayout)
  layoutObserver.observe(document.body, { childList: true, subtree: true })
  // #endif
})
onUnmounted(() => {
  if (walkTimer) clearInterval(walkTimer)
  if (layoutTimer) clearTimeout(layoutTimer)
  roles.forEach(unbind)
  roles.forEach((role) => { if (animationTimers[role]) clearTimeout(animationTimers[role]) })
  uni.offWindowResize(resize)
  if (typeof uni.offKeyboardHeightChange === 'function') uni.offKeyboardHeightChange(keyboard)
  // #ifdef H5
  document.removeEventListener('focusin', focusIn); document.removeEventListener('focusout', focusOut)
  document.removeEventListener('scroll', scheduleLayout, true); layoutObserver?.disconnect()
  // #endif
})
</script>

<template>
  <view v-if="visible" class="twin-pets" :class="{ reduced }">
    <button v-for="role in roles" v-show="!props.assistantOpen && !showMessages && !focused" :key="role" :ref="petRefs[role]" class="roamer" :class="[role, motion[role]]"
      :style="{ left: `${petPositions[role].x}px`, top: `${petPositions[role].y}px` }" :aria-label="role === 'count' ? '打开凑凑助手，可拖动' : '打开盯盯拼单消息，可拖动'"
      @touchstart="start(role, $event)" @touchmove.stop.prevent="move" @touchend="end" @touchcancel="end" @tap="activate(role)">
      <view class="pet-frame"><view class="soft-shadow" /><image class="pet-art" :src="petAsset(role)" mode="aspectFit" /></view>
      <text class="pet-label">{{ labels[role] }}</text>
      <text v-if="role === 'track' && notifications.summary.unreadCount" class="badge">{{ notifications.summary.unreadCount > 99 ? '99+' : notifications.summary.unreadCount }}</text>
    </button>
    <view v-if="bubble" class="pet-nudge" :style="bubbleStyle" role="status">
      <view class="nudge-head"><text>盯盯来报信 · {{ bubble.shopName }}</text><button aria-label="收起提醒气泡" @tap="notifications.dismissBubble()">×</button></view>
      <button class="nudge-message" @tap="activate('track')">{{ bubble.message }}</button>
    </view>
    <GroupNotificationPanel v-if="showMessages" :pet-src="petAsset('track')" :group-id="groupId" @close="showMessages = false" />
  </view>
</template>

<style scoped lang="scss">
button { margin: 0; padding: 0; border: 0; line-height: normal; } button::after { border: 0; }
.roamer { position: fixed; width: 103px; height: 112px; z-index: 50; background: transparent; overflow: visible; cursor: grab; touch-action: none; user-select: none; display: flex; flex-direction: column; align-items: center; }
.roamer:active { cursor: grabbing; }.roamer.step { transition: left .85s linear, top .85s linear; }
.pet-frame { position: relative; width: 100%; height: 91px; flex: none; }.soft-shadow { position: absolute; left: 17%; right: 17%; bottom: 4%; height: 10%; background: #714b2928; border-radius: 50%; filter: blur(3px); }
.pet-art { width: 100%; height: 100%; object-fit: contain; pointer-events: none; filter: drop-shadow(0 5px 4px #70432238); transform-origin: 50% 92%; animation: soft-idle 4.8s ease-in-out infinite; }.track .pet-art { animation: soft-idle 5.6s ease-in-out -2s infinite; }
.pet-label { background: #fffdf5; color: #62412a; border: 1px solid #decaad; border-radius: 10px; padding: 3px 7px; font-size: 11px; line-height: 1; white-space: nowrap; box-shadow: 0 2px 6px #7043221a; }.step .pet-label { opacity: .55; }.step .pet-art { animation: waddle .33s ease-in-out infinite; }.greet .pet-art { animation: greet .5s cubic-bezier(.2,.75,.28,1); }
.badge { position: absolute; top: 2px; right: 1px; min-width: 18px; padding: 2px 5px; background: #bd583b; border: 2px solid #fff9e8; border-radius: 15px; color: white; font-size: 11px; line-height: 14px; }
.pet-nudge { position: fixed; z-index: 60; width: min(300px, calc(100vw - 36px)); border: 1px solid #dfcba7; border-radius: 16px 16px 5px 16px; background: #fffdf5; box-shadow: 0 6px 25px #78542422; padding: 12px 14px; }.nudge-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 8px; color: #9a7a43; font-size: 11px; }.nudge-head button { background: transparent; font-size: 18px; line-height: 15px; color: #99794c; }.nudge-message { background: transparent; margin-top: 8px; text-align: left; color: #604628; font-size: 13px; line-height: 1.8; }
@keyframes soft-idle { 0%,100% { transform: translateY(0) scale(1,1) } 45% { transform: translateY(-3px) rotate(1.5deg) scale(.98,1.025) } 55% { transform: translateY(-3px) rotate(-1.5deg) scale(.98,1.025) } }
@keyframes waddle { 0%,100% { transform: rotate(-7deg) translateY(0) } 50% { transform: rotate(7deg) translateY(-6px) scale(.97,1.04) } }
@keyframes greet { 0%,100% { transform: scale(1) } 18% { transform: scale(1.13,.87) } 46% { transform: translateY(-15px) rotate(-8deg) scale(.93,1.12) } 75% { transform: scale(1.08,.94) } }
.reduced .pet-art { animation: none; }.reduced .roamer { transition: none; }
@media(max-width:760px) { .roamer { width: 64px; height: 73px; }.pet-frame { height: 54px; } }
@media(prefers-reduced-motion:reduce) { .pet-art { animation: none !important; }.roamer { transition: none !important; } }
</style>
