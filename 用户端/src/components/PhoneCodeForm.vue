<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { getPhoneConfig, sendPhoneCode, verifyPhoneCode } from '@/services/phone-auth'
import type { PhoneAuthConfig } from '@/services/phone-auth'
import type { LoginResult } from '@/types/member'
import AuthConsent from '@/components/AuthConsent.vue'

const props = defineProps<{ bind?: boolean }>()
const emit = defineEmits<{ success: [profile: LoginResult]; busy: [value: boolean]; availability: [enabled: boolean] }>()
const config = ref<PhoneAuthConfig>({ enabled: false, mode: 'disabled', message: '正在检查短信服务…' })
const checking = ref(false)
const busy = ref(false)
watch(busy, (value) => emit('busy', value), { flush: 'sync' })
const consent = ref(false)
const phone = ref('')
const code = ref('')
const challengeId = ref('')
const sentPhone = ref('')
const demoCode = ref('')
const error = ref('')
const retryAt = ref(0)
const now = ref(Date.now())
const remaining = computed(() => Math.max(0, Math.ceil((retryAt.value - now.value) / 1000)))
const validPhone = computed(() => /^1[3-9]\d{9}$/.test(phone.value.trim()))
let timer: ReturnType<typeof setInterval> | undefined
onMounted(() => {
  void load()
  timer = setInterval(() => { now.value = Date.now() }, 1000)
})
onUnmounted(() => { if (timer) clearInterval(timer) })
watch(phone, () => {
  challengeId.value = ''
  sentPhone.value = ''
  code.value = ''
  demoCode.value = ''
  error.value = ''
})
async function load() {
  if (checking.value) return
  checking.value = true
  try { config.value = (await getPhoneConfig()).data }
  catch { config.value = { enabled: false, mode: 'disabled', message: '暂时无法连接短信服务，请稍后重试' } }
  finally {
    checking.value = false
    emit('availability', config.value.enabled)
  }
}
function validate() {
  if (!validPhone.value) throw new Error('请输入中国大陆11位手机号')
  if (!consent.value) throw new Error('请先阅读并同意用户协议和隐私政策')
}
function showError(reason: unknown) {
  const response = reason as { data?: { msg?: string } }
  error.value = reason instanceof Error ? reason.message : response?.data?.msg || '请求失败，请稍后重试'
}
async function send() {
  if (busy.value || !config.value.enabled || remaining.value) return
  error.value = ''
  try {
    validate()
    busy.value = true
    const requestedPhone = phone.value.trim()
    const result = await sendPhoneCode(requestedPhone, !!props.bind, consent.value)
    if (phone.value.trim() !== requestedPhone) return
    challengeId.value = result.data.challengeId
    sentPhone.value = requestedPhone
    demoCode.value = result.data.demoCode || ''
    retryAt.value = Date.now() + result.data.retryAfter * 1000
    now.value = Date.now()
    uni.showToast({ title: demoCode.value ? '演示验证码已生成' : '验证码已发送', icon: 'none' })
  } catch (reason) { showError(reason) }
  finally { busy.value = false }
}
async function submit() {
  if (busy.value || !config.value.enabled) return
  error.value = ''
  try {
    validate()
    const cleanPhone = phone.value.trim()
    if (!challengeId.value || sentPhone.value !== cleanPhone) throw new Error('请先获取当前手机号的验证码')
    if (!/^\d{6}$/.test(code.value.trim())) throw new Error('请输入6位短信验证码')
    busy.value = true
    const result = await verifyPhoneCode({ phone: cleanPhone, code: code.value.trim(), challengeId: challengeId.value, consent: consent.value }, !!props.bind)
    code.value = ''
    challengeId.value = ''
    demoCode.value = ''
    emit('success', result.data)
  } catch (reason) { showError(reason) }
  finally { busy.value = false }
}
</script>
<template>
  <view class="phone-form">
    <view v-if="!config.enabled || config.mode === 'demo'" class="sms-notice" role="status">
      <text>{{ config.message }}</text>
      <button role="button" v-if="!config.enabled" class="retry-service" :disabled="checking" @tap="load">{{ checking ? '检查中…' : '重新检查' }}</button>
    </view>
    <label class="auth-label" for="auth-phone">手机号</label>
    <view class="phone-field">
      <text class="country-code" aria-label="中国大陆区号 +86">+86</text>
      <input id="auth-phone" v-model="phone" :disabled="busy" class="auth-input" type="tel" maxlength="11"
        placeholder="请输入手机号码" aria-label="手机号" autocomplete="tel" />
    </view>
    <label class="auth-label" for="auth-code">验证码</label>
    <view class="code-field">
      <input id="auth-code" v-model="code" :disabled="busy" class="auth-input" type="number" maxlength="6"
        placeholder="请输入6位验证码" aria-label="验证码" autocomplete="one-time-code" confirm-type="done" @confirm="submit" />
      <button role="button" class="send-code" :disabled="busy || !config.enabled || !consent || !validPhone || remaining > 0"
        :aria-disabled="busy || !config.enabled || !consent || !validPhone || remaining > 0" @tap="send">{{ remaining ? remaining + 's 后重发' : '获取验证码' }}</button>
    </view>
    <view v-if="challengeId && !demoCode" class="code-hint">验证码5分钟内有效，请勿向他人透露</view>
    <view v-if="demoCode" class="demo-banner">
      <text>演示验证码：{{ demoCode }}（5分钟内有效）</text>
      <button role="button" class="fill-code" :disabled="busy" @tap="code = demoCode">填入</button>
    </view>
    <view v-if="error" class="auth-error" role="alert">{{ error }}</view>
    <button role="button" class="auth-primary" :disabled="busy || !config.enabled || !consent" :aria-disabled="busy || !config.enabled || !consent" :loading="busy" @tap="submit">{{ bind ? '验证并绑定' : '验证并登录' }}</button>
    <slot name="alternative" />
    <AuthConsent v-model="consent" :disabled="busy" :bind="bind" />
    <view v-if="bind" class="bind-hint">绑定后沿用当前账号，原有拼单、账单和私信保留</view>
  </view>
</template>
<style scoped lang="scss">
@import '@/styles/auth.scss';
.phone-form { margin-top: 48px; min-width: 0; }
.phone-field { display: flex; align-items: center; height: 48px; border-bottom: 1px solid #E9E4DD; }
.phone-field:focus-within { border-color: #B84F20; }
.country-code { flex-shrink: 0; padding-right: 16px; margin-right: 16px; border-right: 1px solid #E9E4DD; font-size: 18px; line-height: 22px; }
.phone-field .auth-input { flex: 1; width: 0; border: 0; }
.code-field { position: relative; margin-top: 20px; }
.code-field .auth-input { padding-right: 124px; }
.send-code { position: absolute; top: 0; right: 4px; min-width: 106px; height: 48px; margin: 0; padding: 0 10px; background: transparent; color: #A3471C; font-size: 12px; line-height: 48px; }
.send-code[disabled] { color: #ada593; background: transparent; }
.sms-notice { padding: 10px 12px; margin-bottom: 18px; border-radius: 10px; background: #FFF0E5; color: #6F6962; font-size: 12px; line-height: 1.7; overflow-wrap: anywhere; }
.retry-service { margin: 3px 0 0; padding: 0; background: transparent; color: #A3471C; font-size: 12px; text-align: left; line-height: 24px; }
.code-hint, .bind-hint { font-size: 11px; color: #6F6962; line-height: 1.8; margin-top: 10px; }
.demo-banner { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; padding: 8px 12px; margin-top: 10px; background: #FFF0E5; border-radius: 10px; font-size: 11px; color: #A3471C; }
.fill-code { margin: 0 0 0 auto; padding: 0 8px; background: transparent; font-size: 12px; color: #A3471C; line-height: 28px; }
</style>
