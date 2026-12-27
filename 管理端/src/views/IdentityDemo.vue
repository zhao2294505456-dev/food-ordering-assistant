<script setup>
import {ref,onMounted} from 'vue'
import request from '@/utils/request.js'
import {mountIdentity} from '@/utils/identity-demo.js'
const panel=ref(null)
onMounted(()=>mountIdentity(panel.value,async(action,data)=>{
  const url='/platform/identity-demo'
  const result=action==='overview'?await request.get(url+'/overview'):['material','history'].includes(action)?await request.get(url+'/'+encodeURIComponent(data.ticket)+'/'+action):action==='list'?await request.get(url):await request.post(url,data)
  if(result.code!=='200')throw Object.assign(new Error(result.msg), {code:result.code})
  return result.data
},true))
</script>
<template><div ref="panel"></div></template>
