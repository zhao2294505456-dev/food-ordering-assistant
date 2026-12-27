<script setup lang="ts">
import { onShow } from '@dcloudio/uni-app'
import { useMemberStore } from '@/stores'
import { useIdentityStatus } from '@/stores/modules/identity-status'
const member = useMemberStore()
const identity = useIdentityStatus()
onShow(() => {
  if (!member.profile?.token) {
    uni.reLaunch({ url: '/pages/login/login' })
    return
  }
  void identity.refresh()
})
function logout() {
  uni.showModal({
    title: '退出登录',
    content: '确定退出当前账号吗？',
    confirmColor: '#B84F20',
    success: (result) => {
      if (result.confirm) {
        member.clearProfile()
        uni.reLaunch({ url: '/pages/login/login' })
      }
    },
  })
}
</script>
<template>
  <view class="account-page">
    <view class="page-heading">设置</view><view class="page-intro">管理个人资料、账号与安全</view>
    <view class="campus-card">
      <navigator url="/pagesMember/profile" class="account-row" hover-class="none"
        ><uni-icons type="person" size="22" color="#B84F20" /><text class="account-row-main"
          >个人资料</text
        ><uni-icons type="right" size="16" color="#6F6962"
      /></navigator>
      <navigator url="/pagesMember/security" class="account-row" hover-class="none"
        ><uni-icons type="locked" size="22" color="#B84F20" /><view class="account-row-main"
          >账号与安全<text v-if="identity.attention" class="attention-dot" /></view
        ><uni-icons type="right" size="16" color="#6F6962"
      /></navigator>
      <navigator url="/pagesMember/address" class="account-row" hover-class="none"
        ><uni-icons type="location" size="22" color="#B84F20" /><text class="account-row-main"
          >我的收货地址</text
        ><uni-icons type="right" size="16" color="#6F6962"
      /></navigator>
    </view>
    <button class="account-button logout" @tap="logout">退出登录</button>
  </view>
</template>
<style scoped>
.logout {
  color: #b23832;
  background: #fff;
  border: 1px solid #e9e4dd;
  font-weight: 500;
}
</style>
