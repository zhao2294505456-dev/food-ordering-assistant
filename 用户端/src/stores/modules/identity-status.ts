import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { getIdentitySummary } from '@/services/identity'
import type { IdentityStatus } from '@/services/identity'
import { identityNeedsAttention, identityStatusLabel } from '@/utils/identity-status'

// 仅在内存保存状态；不持久化号码、图片、退回原因或审核历史。
export const useIdentityStatus = defineStore('identity-status', () => {
  const status = ref<IdentityStatus | null>(null)
  const loading = ref(false)
  const failed = ref(false)
  let sessionToken = ''
  let generation = 0
  const attention = computed(() => identityNeedsAttention(status.value))
  const label = computed(() =>
    loading.value && status.value === null ? '正在读取' : identityStatusLabel(status.value),
  )
  function session(token: string) {
    if (token === sessionToken) return
    sessionToken = token
    generation++
    status.value = null
    failed.value = false
    loading.value = false
  }
  function update(value: IdentityStatus) {
    status.value = ['NONE', 'PENDING', 'APPROVED', 'REJECTED'].includes(value) ? value : null
    failed.value = status.value === null
  }
  function accept(value: IdentityStatus) {
    generation++
    loading.value = false
    update(value)
  }
  async function refresh() {
    if (!sessionToken) return
    const current = ++generation
    loading.value = true
    try {
      const result = await getIdentitySummary()
      if (current === generation) update(result.data.status)
    } catch {
      if (current === generation) {
        status.value = null
        failed.value = true
      }
    } finally {
      if (current === generation) loading.value = false
    }
  }
  return { status, loading, failed, attention, label, session, refresh, accept }
})
