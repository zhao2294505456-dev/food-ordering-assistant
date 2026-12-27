<script setup lang="ts">
import { ref } from 'vue'
import type { GroupMember } from '@/types/group-order'
import { resolveAvatarUrl } from '@/utils/http'
import AccessibleAction from './AccessibleAction.vue'

const props = defineProps<{
  members: GroupMember[]
  currentUserId?: number
  ownerId: number
  disabled?: boolean
  openingUserId?: number | null
}>()
const emit = defineEmits<{ message: [userId: number] }>()
const failedAvatars = ref<Record<number, string>>({})

function avatar(person: GroupMember) {
  const source = resolveAvatarUrl(person.avatarUrl || '')
  return failedAvatars.value[person.userId] === source ? '' : source
}
function avatarFailed(person: GroupMember) {
  failedAvatars.value[person.userId] = resolveAvatarUrl(person.avatarUrl || '')
}
function message(person: GroupMember) {
  if (!props.disabled && person.userId !== props.currentUserId) emit('message', person.userId)
}
</script>

<template>
  <view class="group-members">
    <view class="member-heading">
      <text class="member-heading-title">参与成员</text>
      <text class="member-count">{{ members.length }} 人</text>
    </view>
    <view role="list" aria-label="拼单参与成员">
      <view v-for="person in members" :key="person.userId" class="member-row" role="listitem">
        <image
          v-if="avatar(person)"
          class="member-avatar"
          :src="avatar(person)"
          mode="aspectFill"
          aria-hidden="true"
          @error="avatarFailed(person)"
        />
        <view v-else class="member-avatar avatar-letter" aria-hidden="true">{{
          person.displayName.trim().charAt(0) || '同'
        }}</view>
        <view class="member-info">
          <view class="member-name-line">
            <text class="member-name">{{ person.displayName }}</text>
            <text v-if="person.userId === currentUserId" class="member-me">我</text>
          </view>
          <view class="member-role">{{
            person.userId === ownerId ? '发起人 · 代下单人' : '拼单成员'
          }}</view>
        </view>
        <AccessibleAction
          v-if="person.userId !== currentUserId"
          class="member-message"
          :disabled="disabled"
          :aria-label="`给${person.displayName}发私信`"
          @activate="message(person)"
          >{{ openingUserId === person.userId ? '打开中…' : '发私信' }}</AccessibleAction
        >
      </view>
    </view>
  </view>
</template>

<style scoped lang="scss">
.group-members {
  margin: 20px 0;
  padding-top: 18px;
  border-top: 1px solid #eeeeee;
}
.member-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 4px;
}
.member-heading-title {
  font-size: 15px;
  font-weight: 600;
  color: #242424;
}
.member-count {
  color: #757575;
  font-size: 12px;
}
.member-row {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 14px 0;
  border-bottom: 1px solid #eeeeee;
}
.member-row:last-child {
  border-bottom: 0;
}
.member-avatar {
  display: block;
  width: 44px;
  height: 44px;
  border-radius: 50%;
  flex-shrink: 0;
  background: #fff7d8;
}
.avatar-letter {
  display: flex;
  align-items: center;
  justify-content: center;
  color: #555555;
  font-size: 20px;
  font-weight: 600;
}
.member-info {
  flex: 1;
  min-width: 0;
}
.member-name-line {
  display: flex;
  align-items: baseline;
  gap: 8px;
  flex-wrap: wrap;
}
.member-name {
  font-size: 15px;
  line-height: 1.6;
  color: #242424;
  font-weight: 600;
  overflow-wrap: anywhere;
}
.member-me {
  padding: 1px 7px;
  border-radius: 6px;
  background: #f4f4f4;
  color: #555555;
  font-size: 12px;
  line-height: 1.6;
}
.member-role {
  margin-top: 3px;
  font-size: 12px;
  color: #757575;
  line-height: 1.6;
}
.member-message {
  box-sizing: border-box;
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 44px;
  margin: 0;
  padding: 0 14px;
  border-radius: 10px;
  border: 0;
  background: #f4c542;
  color: #242424;
  font-size: 13px;
  line-height: 1.4;
  flex-shrink: 0;
  white-space: nowrap;
  font-weight: 600;
}
.member-message::after {
  border: 0;
}
.member-message[disabled] {
  background: #eeeeee;
  color: #757575;
}
.member-message:focus-visible {
  outline: 2px solid #242424;
  outline-offset: 3px;
}
@media (max-width: 360px) {
  .member-row {
    gap: 10px;
  }
  .member-message {
    padding: 0 12px;
  }
}
</style>
