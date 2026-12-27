<script setup lang="ts">
import { ref } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import { useMemberStore } from '@/stores'
import { useIdentityStatus } from '@/stores/modules/identity-status'
import { getMemberProfileAPI } from '@/services/profile'
import CampusBottomNav from '@/components/CampusBottomNav.vue'

const member = useMemberStore()
const identity = useIdentityStatus()
const refreshing = ref(false)
const profileError = ref(false)
const { safeAreaInsets } = uni.getSystemInfoSync()
async function refresh() {
  if (!member.profile?.token || refreshing.value) return
  const token = member.profile.token
  refreshing.value = true
  profileError.value = false
  await Promise.all([
    getMemberProfileAPI()
      .then(({ data }) => {
        if (member.profile?.token !== token) return
        member.profile.avatarUrl = data.avatarUrl
        member.profile.nickname = data.nickname
      })
      .catch(() => {
        profileError.value = true
      }),
    identity.refresh(),
  ])
  refreshing.value = false
}
onShow(() => {
  if (!member.profile?.token) {
    uni.reLaunch({ url: '/pages/login/login' })
    return
  }
  void refresh()
})
</script>

<template>
  <scroll-view
    class="my-scroll"
    scroll-y
    refresher-enabled
    :refresher-triggered="refreshing"
    @refresherrefresh="refresh"
  >
    <view class="my-content" :style="{ paddingTop: `${Math.max(safeAreaInsets?.top || 0, 16)}px` }">
      <view class="my-heading">
        <view><view class="eyebrow">校园拼单助手</view><view class="page-heading">我的</view></view>
        <navigator
          url="/pagesMember/settings"
          class="settings-entry"
          hover-class="none"
          :aria-label="identity.attention ? '设置，身份材料待处理' : '设置'"
        >
          <view class="gear-wrap"
            ><uni-icons type="gear" size="24" color="#292520" /><text
              v-if="identity.attention"
              class="settings-dot attention-dot"
          /></view>
          <text>设置</text>
        </navigator>
      </view>
      <navigator url="/pagesMember/profile" class="profile-card" hover-class="none">
        <image
          v-if="member.profile?.avatarUrl"
          class="avatar"
          :src="member.profile.avatarUrl"
          mode="aspectFill"
        />
        <view v-else class="avatar avatar-letter">{{
          (member.profile?.nickname || member.profile?.username || '我').charAt(0)
        }}</view>
        <view class="profile-meta"
          ><view class="nickname">{{ member.profile?.nickname || member.profile?.username }}</view
          ><view class="profile-caption">查看和编辑个人资料</view></view
        >
        <uni-icons type="right" size="18" color="#6F6962" />
      </navigator>
      <view v-if="profileError" class="account-note"
        >资料刷新失败，已保留当前信息；下拉可重试。</view
      >
      <view class="campus-card">
        <navigator
          url="/pages/group/mine"
          open-type="switchTab"
          class="account-row"
          hover-class="none"
        >
          <view class="entry-icon"><uni-icons type="list" size="24" color="#B84F20" /></view>
          <view class="account-row-main"
            ><view>我的拼单</view
            ><view class="account-row-detail">查看我发起、参与和已移除的拼单</view></view
          >
          <uni-icons type="right" size="18" color="#6F6962" />
        </navigator>
        <navigator
          url="/pages/group/index"
          open-type="switchTab"
          class="account-row"
          hover-class="none"
        >
          <view class="entry-icon"><uni-icons type="home" size="24" color="#B84F20" /></view>
          <view class="account-row-main"
            ><view>去拼单大厅</view
            ><view class="account-row-detail">找同一家店的搭子，一起分配送费</view></view
          >
          <uni-icons type="right" size="18" color="#6F6962" />
        </navigator>
      </view>
    </view>
  </scroll-view>
  <CampusBottomNav active="profile" />
</template>

<style scoped lang="scss">
.my-scroll {
  height: 100%;
  background: #faf8f4;
}
.my-content {
  max-width: 760px;
  margin: 0 auto;
  padding: 24px 20px 40px;
}
.my-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin: 12px 0 24px;
}
.eyebrow {
  color: #6f6962;
  font-size: 12px;
  margin-bottom: 6px;
}
.my-heading .page-heading {
  margin: 0;
}
.settings-entry {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 3px;
  min-width: 48px;
  min-height: 52px;
  font-size: 12px;
  color: #292520;
}
.gear-wrap {
  position: relative;
  height: 26px;
}
.settings-dot {
  position: absolute;
  top: -2px;
  right: -4px;
  margin: 0;
  border: 2px solid #faf8f4;
  width: 10px;
  height: 10px;
}
.profile-card :deep(a) { display: flex; align-items: center; gap: 16px; width: 100%; min-width: 0; }
.profile-card {
  display: flex;
  align-items: center;
  gap: 16px;
  padding: 22px 18px;
  background: #fff;
  border: 1px solid #e9e4dd;
  border-radius: 20px;
  margin-bottom: 24px;
}
.avatar {
  width: 64px;
  height: 64px;
  border-radius: 50%;
  flex-shrink: 0;
  background: #fff0e5;
}
.avatar-letter {
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 26px;
  color: #b84f20;
}
.profile-meta {
  flex: 1;
  min-width: 0;
}
.nickname {
  font-size: 20px;
  font-weight: 600;
  overflow-wrap: anywhere;
}
.profile-caption {
  color: #6f6962;
  font-size: 13px;
  margin-top: 8px;
}
.entry-icon {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 44px;
  height: 44px;
  border-radius: 12px;
  background: #fff0e5;
  flex-shrink: 0;
}
</style>
