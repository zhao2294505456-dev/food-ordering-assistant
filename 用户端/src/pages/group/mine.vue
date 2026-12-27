<script setup lang="ts">
import GroupOrderList from '@/components/GroupOrderList.vue'
import CoucouAssistant from '@/components/CoucouAssistant.vue'
import CampusBottomNav from '@/components/CampusBottomNav.vue'
import { ref } from 'vue'
import { onShow, onHide } from '@dcloudio/uni-app'
const list = ref<InstanceType<typeof GroupOrderList>>()
onShow(() => list.value?.start())
onHide(() => list.value?.stop())
</script>
<template><GroupOrderList ref="list" mine /><CoucouAssistant :quiet="list?.importantForm" /><CampusBottomNav active="mine" /></template>
<style>page { background: #FAF8F4; }</style>
