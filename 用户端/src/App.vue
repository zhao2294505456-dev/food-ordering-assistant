<script setup lang="ts">
import { onLaunch, onShow, onHide } from '@dcloudio/uni-app'
import { onUnmounted, watch } from 'vue'
import { useMemberStore } from '@/stores'
import { useGroupNotifications } from '@/stores/modules/group-notifications'
import { useMessageUnread } from '@/stores/modules/message-unread'
import { useIdentityStatus } from '@/stores/modules/identity-status'

const member = useMemberStore()
const notifications = useGroupNotifications()
const unread = useMessageUnread()
const identity = useIdentityStatus()
watch(
  () => member.profile?.token || '',
  (token) => {
    notifications.session(token)
    unread.session(token)
    identity.session(token)
  },
  { immediate: true },
)
// #ifdef H5
const visibility = () => {
  if (document.hidden) {
    notifications.pause()
    unread.pause()
  } else {
    notifications.resume()
    unread.resume()
  }
}
document.addEventListener('visibilitychange', visibility)
onUnmounted(() => {
  document.removeEventListener('visibilitychange', visibility)
  notifications.pause()
  unread.pause()
})
// #endif

onLaunch(() => {
  console.log('App Launch')
})
onShow(() => {
  notifications.resume()
  unread.resume()
})
onHide(() => {
  notifications.pause()
  unread.pause()
})
</script>

<style lang="scss">
// 字体图标
@import '@/styles/fonts.scss';
@import '@/styles/theme.scss';
/* #ifdef H5 */
@import '@/styles/campus-watercolor.scss';
/* #endif */

view,
navigator,
input,
scroll-view {
  box-sizing: border-box;
}

button::after {
  border: none;
}

swiper,
scroll-view {
  flex: 1;
  height: 100%;
  overflow: hidden;
}

image {
  width: 100%;
  height: 100%;
  vertical-align: middle;
}

// 两行省略
.ellipsis {
  overflow: hidden;
  text-overflow: ellipsis;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
}
</style>
