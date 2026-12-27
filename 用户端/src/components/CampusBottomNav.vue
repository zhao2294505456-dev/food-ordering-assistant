<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { onHide, onShow } from '@dcloudio/uni-app'
import { useMemberStore } from '@/stores'
import { useMessageUnread } from '@/stores/modules/message-unread'
import { publishIntent } from '@/utils/publish-intent'
import AccessibleAction from './AccessibleAction.vue'

type Tab = 'hall' | 'mine' | 'messages' | 'profile'
const props = defineProps<{ active: Tab }>()
const emit = defineEmits<{ publish: [] }>()
const member = useMemberStore()
const unread = useMessageUnread()
const visible = ref(true)
const switching = ref(false)
const entries: Array<{ key: Tab; label: string; path: string; icon: string }> = [
  { key: 'hall', label: '拼单大厅', path: '/pages/group/index', icon: 'home' },
  { key: 'mine', label: '我的拼单', path: '/pages/group/mine', icon: 'orders' },
  { key: 'messages', label: '消息', path: '/pages/message/list', icon: 'messages' },
  { key: 'profile', label: '我的', path: '/pages/my/my', icon: 'person' },
]
function show() {
  visible.value = true
  // #ifdef H5
  uni.hideTabBar({ animation: false })
  // #endif
}
onMounted(show)
onShow(show)
onHide(() => {
  visible.value = false
  switching.value = false
})
function navigate(path: string, publishing = false) {
  if (switching.value) return
  switching.value = true
  uni.switchTab({
    url: path,
    fail: () => {
      if (publishing) publishIntent.cancel()
      uni.showToast({ title: '页面暂时无法打开，请重试', icon: 'none' })
    },
    complete: () => {
      switching.value = false
    },
  })
}
function publish() {
  if (!member.profile?.token) {
    uni.reLaunch({ url: '/pages/login/login' })
    return
  }
  if (props.active === 'hall') {
    emit('publish')
    return
  }
  publishIntent.request(member.profile.token)
  navigate('/pages/group/index', true)
}
</script>

<template>
  <!-- #ifdef H5 -->
  <view class="bottom-nav-space" aria-hidden="true" />
  <view v-if="visible" class="bottom-nav" role="navigation" aria-label="主导航">
    <view class="bottom-nav-inner">
      <template v-for="(entry, index) in entries" :key="entry.key">
        <AccessibleAction
          v-if="index === 2"
          class="nav-button publish-button"
          :disabled="switching"
          aria-label="发布拼单"
          @activate="publish"
        >
          <view class="publish-circle" aria-hidden="true"
            ><view class="plus-horizontal" /><view class="plus-vertical"
          /></view>
          <text class="nav-label">发布</text>
        </AccessibleAction>
        <AccessibleAction
          class="nav-button"
          :class="{ selected: active === entry.key }"
          :disabled="switching"
          :aria-current="active === entry.key ? 'page' : undefined"
          @activate="navigate(entry.path)"
        >
          <view class="nav-icon-wrap">
            <image
              class="nav-icon"
              :src="`/static/tabs/campus_${entry.icon}${active === entry.key ? '_active' : ''}.png`"
              mode="aspectFit"
            />
            <text
              v-if="entry.key === 'messages' && unread.count && unread.count > 0"
              class="nav-badge"
              >{{ unread.count > 99 ? '99+' : unread.count }}</text
            >
          </view>
          <text class="nav-label">{{ entry.label }}</text>
        </AccessibleAction>
      </template>
    </view>
  </view>
  <!-- #endif -->
</template>

<style scoped lang="scss">
.bottom-nav-space {
  height: calc(84px + env(safe-area-inset-bottom));
  flex-shrink: 0;
}
.bottom-nav {
  position: fixed;
  left: 0;
  right: 0;
  bottom: 0;
  z-index: 110;
  padding-bottom: env(safe-area-inset-bottom);
  background: #fff;
  border-top: 1px solid #eee;
}
.bottom-nav-inner {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  width: 100%;
  max-width: 800px;
  min-height: 64px;
  margin: 0 auto;
  padding: 0 6px;
  align-items: end;
}
.nav-button {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: flex-end;
  gap: 4px;
  min-width: 0;
  width: 100%;
  height: 64px;
  margin: 0;
  padding: 7px 0 8px;
  border: 0;
  border-radius: 0;
  background: transparent;
  color: #666;
  line-height: 1.3;
}
.nav-button::after {
  border: 0;
}
.nav-button[disabled] {
  background: transparent;
  color: #666;
}
.nav-icon-wrap {
  position: relative;
  width: 25px;
  height: 25px;
}
.nav-icon {
  display: block;
  width: 25px;
  height: 25px;
}
.nav-label {
  font-size: 12px;
  line-height: 17px;
  white-space: nowrap;
}
.selected {
  color: #242424;
}
.selected .nav-label {
  font-weight: 600;
}
.publish-button {
  position: relative;
  height: 78px;
  margin-top: -14px;
  color: #242424;
  gap: 3px;
}
.publish-circle {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 49px;
  height: 49px;
  flex-shrink: 0;
  border-radius: 50%;
  background: #f4c542;
  border: 4px solid #fff;
  box-sizing: content-box;
}
.plus-horizontal,
.plus-vertical {
  position: absolute;
  background: #242424;
  border-radius: 2px;
}
.plus-horizontal {
  width: 22px;
  height: 3px;
}
.plus-vertical {
  width: 3px;
  height: 22px;
}
.nav-badge {
  position: absolute;
  top: -6px;
  right: -12px;
  min-width: 17px;
  height: 17px;
  padding: 0 4px;
  border-radius: 10px;
  background: #b23832;
  color: #fff;
  font-size: 10px;
  line-height: 17px;
  text-align: center;
  box-sizing: border-box;
}
@media (max-width: 360px) {
  .nav-label {
    font-size: 11px;
  }
}
</style>
<style lang="scss">
/* #ifdef H5 */
@media (max-width: 600px) {
  :root:has(.bottom-nav) { scrollbar-width: none; }
  :root:has(.bottom-nav)::-webkit-scrollbar { display: none; }
}
/* #endif */
</style>
