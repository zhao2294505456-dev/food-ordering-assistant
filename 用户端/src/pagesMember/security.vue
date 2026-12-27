<script setup lang="ts">
import { ref } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import { useMemberStore } from '@/stores'
import { useIdentityStatus } from '@/stores/modules/identity-status'
import { getPhoneStatus } from '@/services/phone-auth'
const member = useMemberStore()
const identity = useIdentityStatus()
const phoneLabel = ref('正在读取')
onShow(async () => {
  if (!member.profile?.token) {
    uni.reLaunch({ url: '/pages/login/login' })
    return
  }
  const token = member.profile.token
  void identity.refresh()
  try {
    const { data } = await getPhoneStatus()
    if (member.profile?.token === token)
      phoneLabel.value = data.verified ? `已绑定 ${data.maskedPhone}` : '未绑定'
  } catch {
    phoneLabel.value = '状态暂不可用'
  }
})
</script>
<template>
  <view class="account-page">
    <view class="page-heading">账号与安全</view
    ><view class="page-intro">手机号与身份材料分开管理</view>
    <view class="campus-card">
      <navigator url="/pagesMember/phone" class="account-row" hover-class="none"
        ><view class="account-row-main">手机号登录与绑定</view
        ><text class="account-row-value">{{ phoneLabel }}</text
        ><uni-icons type="right" size="16" color="#6F6962"
      /></navigator>
      <navigator url="/pagesMember/identity" class="account-row" hover-class="none"
        ><view class="account-row-main">身份材料审核</view
        ><text class="account-row-value" :class="{ 'attention-text': identity.attention }">{{
          identity.label
        }}</text
        ><uni-icons type="right" size="16" color="#6F6962"
      /></navigator>
    </view>
    <view class="account-note"
      >账号登录与手机号绑定不等于身份或校园身份认证。身份材料由管理员人工审核。</view
    >
  </view>
</template>
