<script setup lang="ts">
import { getMemberProfileAPI, putMemberProfileAPI } from '@/services/profile'
import { useMemberStore } from '@/stores'
import type { Gender, ProfileDetail } from '@/types/member'
import { resolveAvatarUrl } from '@/utils/http'
import { formatDate } from '@/utils'
import { onLoad } from '@dcloudio/uni-app'
import { ref } from 'vue'

// 获取屏幕边界到安全区域距离
const { safeAreaInsets } = uni.getSystemInfoSync()

// 获取个人信息，修改个人信息需提供初始值
const profile = ref({} as ProfileDetail)
// 城市编码
let fullLocationCode: [string, string, string] = ['', '', '']

const getMemberProfileData = async () => {
  const res = await getMemberProfileAPI()
  profile.value = res.data

  if (res.data.provinceCode && res.data.cityCode && res.data.countyCode) {
    fullLocationCode = [res.data.provinceCode, res.data.cityCode, res.data.countyCode]
  }

  // 同步 Store 的头像和昵称
  memberStore.profile!.avatarUrl = res.data.avatarUrl
  memberStore.profile!.nickname = res.data.nickname
}

onLoad(() => {
  if (!memberStore.profile?.token) { uni.reLaunch({ url: '/pages/login/login' }); return }
  void getMemberProfileData()
})

const memberStore = useMemberStore()

// 修改头像
const onAvatarChange = () => {
  // #ifdef H5 || APP-PLUS
  uni.chooseImage({
    count: 1,
    success: (res) => {
      const tempFilePaths = res.tempFilePaths
      uploadFile(tempFilePaths[0])
    },
  })
  // #endif

  // #ifdef MP-WEIXIN
  uni.chooseMedia({
    count: 1,
    mediaType: ['image'],
    success: (res) => {
      const { tempFilePath } = res.tempFiles[0]
      uploadFile(tempFilePath)
    },
  })
  // #endif
}

// 文件上传
const uploadFile = (file: string) => {
  uni.uploadFile({
    url: '/files/upload',
    name: 'file',
    filePath: file,
    success: (res) => {
      try {
        const result = JSON.parse(res.data)
        if (res.statusCode !== 200 || result.code !== '200' || typeof result.data !== 'string' || !result.data)
          throw new Error('上传失败')
        profile.value.avatarUrl = resolveAvatarUrl(result.data)
        uni.showToast({ icon: 'success', title: '头像已选择，保存后生效' })
      } catch {
        uni.showToast({ icon: 'none', title: '头像上传失败，请重试' })
      }
    },
    fail() {
      uni.showToast({ icon: 'error', title: '上传失败' })
    }
  })
}

// 修改性别
const onGenderChange: UniHelper.RadioGroupOnChange = (ev) => {
  profile.value.gender = ev.detail.value as Gender
}

// 修改生日
const onBirthdayChange: UniHelper.DatePickerOnChange = (ev) => {
  profile.value.birthday = ev.detail.value
}

// 修改城市
const onFullLocationChange: UniHelper.RegionPickerOnChange = (ev) => {
  profile.value.fullLocation = ev.detail.value.join(' ')
  fullLocationCode = ev.detail.code!
}

// 点击保存提交所有信息
const onSubmit = async () => {
  const { avatarUrl, nickname, gender, birthday } = profile.value

  const res = await putMemberProfileAPI({
    avatarUrl,
    nickname,
    gender,
    birthday,
    provinceCode: fullLocationCode[0],
    cityCode: fullLocationCode[1],
    countyCode: fullLocationCode[2],
  })

  memberStore.profile!.nickname = res.data.nickname
  memberStore.profile!.avatarUrl = res.data.avatarUrl

  uni.showToast({ icon: 'success', title: '保存成功' })
}
</script>

<template>
  <view class="viewport">
    <view class="navbar" :style="{ paddingTop: safeAreaInsets?.top + 'px' }">
      <navigator open-type="navigateBack" class="back icon-left" hover-class="none"></navigator>
      <view class="title">个人资料</view>
    </view>

    <view class="avatar">
      <view @tap="onAvatarChange" class="avatar-content">
        <image class="image" :src="profile?.avatarUrl" mode="aspectFill" />
        <text class="text">点击修改头像</text>
      </view>
    </view>

    <view class="form">
      <view class="form-content">
        <view class="form-item">
          <text class="label">账号</text>
          <text class="account placeholder">{{ profile?.username }}</text>
        </view>
        <view class="form-item">
          <text class="label">昵称</text>
          <input class="input" type="text" placeholder="请填写昵称" v-model="profile!.nickname" />
        </view>
        <view class="form-item">
          <text class="label">性别</text>
          <radio-group @change="onGenderChange">
            <label class="radio">
              <radio value="男" color="#B84F20" :checked="profile?.gender === '男'" />男
            </label>
            <label class="radio">
              <radio value="女" color="#B84F20" :checked="profile?.gender === '女'" />女
            </label>
          </radio-group>
        </view>
        <view class="form-item">
          <text class="label">生日</text>
          <picker @change="onBirthdayChange" mode="date" class="picker" :value="profile?.birthday" start="1900-01-01"
            :end="formatDate(new Date())">
            <view v-if="profile?.birthday">{{ profile?.birthday }}</view>
            <view class="placeholder" v-else>请选择日期</view>
          </picker>
        </view>

        <!-- #ifdef MP-WEIXIN -->
        <view class="form-item">
          <text class="label">城市</text>

          <picker @change="onFullLocationChange" mode="region" class="picker" :value="fullLocationCode">
            <view v-if="profile?.fullLocation">{{ profile.fullLocation }}</view>
            <view class="placeholder" v-else>请选择城市</view>
          </picker>
        </view>
        <!-- #endif -->
      </view>

      <button @tap="onSubmit" class="form-button">保存个人资料</button>
    </view>
  </view>
</template>

<style scoped lang="scss">
.viewport { max-width: 720px; margin: 0 auto; padding: 0 20px 40px; background: #FAF8F4; color: #292520; }
.navbar { position: relative; margin-bottom: 12px; }
.navbar .title { min-height: 48px; display: flex; justify-content: center; align-items: center; font-size: 18px; font-weight: 600; }
.navbar .back { position: absolute; bottom: 0; left: -8px; height: 48px; width: 44px; display: flex; align-items: center; justify-content: center; font-size: 20px; color: #292520; }
.avatar { padding: 24px 0; text-align: center; }
.avatar-content { display: inline-flex; flex-direction: column; align-items: center; min-width: 100px; }
.avatar .image { width: 88px; height: 88px; border-radius: 50%; background: #FFF0E5; border: 3px solid #fff; }
.avatar .text { font-size: 13px; color: #B84F20; margin-top: 12px; }
.form-content { background: #fff; border: 1px solid #E9E4DD; border-radius: 16px; padding: 0 16px; }
.form-item { display: flex; align-items: center; flex-wrap: wrap; gap: 12px; min-height: 66px; padding: 16px 0; border-bottom: 1px solid #E9E4DD; font-size: 15px; }
.form-item:last-child { border-bottom: 0; }
.label { width: 64px; flex-shrink: 0; color: #6F6962; }
.account { color: #6F6962; overflow-wrap: anywhere; flex: 1; }
.input, .picker { flex: 1; min-width: 0; font-size: 16px; color: #292520; }
.radio { font-size: 14px; margin-right: 12px; }
.placeholder { color: #6F6962; }
.form-button { background: #B84F20; color: #fff; border-radius: 12px; margin-top: 24px; min-height: 48px; line-height: 48px; font-size: 15px; font-weight: 600; }
</style>
