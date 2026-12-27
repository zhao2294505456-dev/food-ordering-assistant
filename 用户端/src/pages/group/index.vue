<script setup lang="ts">
import GroupOrderList from '@/components/GroupOrderList.vue'
import CoucouAssistant from '@/components/CoucouAssistant.vue'
import CampusBottomNav from '@/components/CampusBottomNav.vue'
import { nextTick, ref } from 'vue'
import { onShow, onHide } from '@dcloudio/uni-app'
import { publishIntent } from '@/utils/publish-intent'
import { useMemberStore } from '@/stores'
const list = ref<InstanceType<typeof GroupOrderList>>()
const member = useMemberStore()
onShow(async () => {
  await nextTick()
  list.value?.start()
  if (list.value && publishIntent.take(member.profile?.token || '')) list.value.openComposer()
})
onHide(() => list.value?.stop())
</script>
<template><view class="lobby-preview"><GroupOrderList ref="list" /><CoucouAssistant :quiet="list?.importantForm" /><CampusBottomNav active="hall" @publish="list?.openComposer()" /></view></template>
<style scoped lang="scss">
@import '@/styles/lobby-preview.scss';
</style>
