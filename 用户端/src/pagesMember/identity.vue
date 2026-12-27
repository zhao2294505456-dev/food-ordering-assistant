<script setup lang="ts">
import { nextTick, onMounted, onUnmounted } from 'vue'
import { onShow, onHide, onUnload } from '@dcloudio/uni-app'
import { useMemberStore } from '@/stores'
import { useIdentityStatus } from '@/stores/modules/identity-status'
import { getIdentitySummary, submitIdentity } from '@/services/identity'
// #ifdef H5
import { mountIdentity } from '@/utils/identity-demo.js'
// #endif
const member = useMemberStore()
const identity = useIdentityStatus()
let mounted = false,
  active = true,
  generation = 0
function clear() {
  active = false
  generation++
  // #ifdef H5
  document.getElementById('identity-review')?.shadowRoot?.replaceChildren()
  // #endif
}
async function load() {
  if (!member.profile?.token) {
    uni.reLaunch({ url: '/pages/login/login' })
    return
  }
  active = true
  if (!mounted) return
  await nextTick()
  if (!active || !member.profile?.token) return
  // #ifdef H5
  const host = document.getElementById('identity-review')
  const current = ++generation,
    token = member.profile.token
  if (host)
    await mountIdentity(host, async (action: string, data?: Record<string, string>) => {
      if (!active || current !== generation || token !== member.profile?.token)
        throw new Error('页面已离开，请重新打开')
      const result = await (action === 'submit'
        ? submitIdentity(data || {})
        : getIdentitySummary()
      ).catch((reason: unknown) => {
        if (reason instanceof Error) throw reason
        const response = reason as { data?: { msg?: string } }
        throw new Error(response?.data?.msg || '加载或提交失败，请稍后重试')
      })
      if (!active || current !== generation || token !== member.profile?.token)
        throw new Error('页面已离开，请重新打开')
      if (action !== 'submit' && result.data && typeof result.data === 'object')
        identity.accept(result.data.status)
      return result.data
    })
  // #endif
}
onMounted(() => {
  mounted = true
  void load()
})
onShow(() => {
  if (mounted) void load()
})
onHide(clear)
onUnload(clear)
onUnmounted(clear)
</script>
<template>
  <view class="account-page identity-page">
    <view class="page-heading">身份材料审核</view>
    <view class="page-intro">查看真实审核进度，按需提交本人材料</view>
    <!-- #ifdef H5 -->
    <view id="identity-review" />
    <!-- #endif -->
    <!-- #ifndef H5 -->
    <view class="campus-card account-row"
      >请在网站中打开身份材料审核页面，当前端暂不支持证件材料上传。</view
    >
    <!-- #endif -->
  </view>
</template>
