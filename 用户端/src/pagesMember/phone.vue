<script setup lang="ts">
import { ref } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import PhoneCodeForm from '@/components/PhoneCodeForm.vue'
import { useMemberStore } from '@/stores'
import { getPhoneStatus } from '@/services/phone-auth'
import type { PhoneStatus } from '@/services/phone-auth'
import type { LoginResult } from '@/types/member'

const member = useMemberStore()
const status = ref<PhoneStatus>()
const error = ref('')

async function load() {
  if (!member.profile?.token) {
    uni.reLaunch({ url: '/pages/login/login' })
    return
  }
  try {
    status.value = (await getPhoneStatus()).data
    error.value = ''
  } catch {
    error.value = '绑定状态读取失败，请重试'
  }
}

onShow(() => {
  void load()
})

function bound(profile: LoginResult) {
  member.setProfile(profile)
  status.value = { verified: true, maskedPhone: profile.mobile }
  uni.showToast({ title: '已绑定，原有拼单保留', icon: 'none' })
}
</script>

<template>
  <view class="phone-page">
    <view class="title">手机号登录与绑定</view>
    <view class="hint">将手机号绑定到当前账号，用户ID、昵称、已有拼单和账单全部保留。</view>
    <view v-if="error" class="panel">
      <view>{{ error }}</view>
      <button class="retry" @tap="load">重新加载</button>
    </view>
    <view v-else-if="status?.verified" class="panel">
      <view class="title">手机号已验证绑定</view>
      <view class="number">{{ status.maskedPhone }}</view>
      <view class="hint">
        之后可直接使用该手机号接收验证码登录。当前版本暂不支持更换或解绑手机号。
      </view>
    </view>
    <view v-else-if="status" class="panel">
      <PhoneCodeForm bind @success="bound" />
    </view>
    <view v-else class="hint">正在读取当前账号的绑定状态…</view>
  </view>
</template>

<style>
page {
  background: #FAF8F4;
}
</style>
<style scoped lang="scss">
.phone-page {
  padding: 32rpx;
  color: #292520;
}
.title {
  font-size: 34rpx;
  font-weight: 600;
  margin: 18rpx 0;
}
.hint {
  font-size: 25rpx;
  line-height: 1.9;
  color: #6F6962;
}
.panel {
  background: #fff;
  padding: 28rpx;
  margin-top: 24rpx;
  border: 1rpx solid #E9E4DD;
  border-radius: 24rpx;
}
.number {
  font-size: 42rpx;
  font-weight: 600;
  margin: 24rpx 0;
}
.retry {
  margin-top: 20rpx;
  background: #B84F20;
  color: #FFFFFF;
  border-radius: 14rpx;
  font-size: 26rpx;
}
</style>
