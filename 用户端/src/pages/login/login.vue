<script setup lang="ts">
import { ref } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import { postLoginAPI, postRegisterAPI } from '@/services/login'
import PhoneCodeForm from '@/components/PhoneCodeForm.vue'
import AuthConsent from '@/components/AuthConsent.vue'
import { useMemberStore } from '@/stores'
import type { LoginResult } from '@/types/member'
import { useAuthViewport } from '@/utils/use-auth-viewport'

// #ifdef H5
import { petAsset } from '@/utils/twin-pets'
// #endif

type AuthMode = 'phone' | 'login' | 'register'
const member = useMemberStore()
const { keyboardOpen, viewportHeight } = useAuthViewport()
const mode = ref<AuthMode>('phone')
const phoneAvailable = ref(false)
const busy = ref(false)
const consent = ref(false)
const showPassword = ref(false)
const showConfirmation = ref(false)
const error = ref('')
const form = ref({ account: '', password: '', confirmPassword: '' })
onLoad((options) => {
  if (options?.mode === 'login' || options?.mode === 'legacy') mode.value = 'login'
  else if (options?.mode === 'register') mode.value = 'register'
})
onShow(() => {
  if (member.profile?.token) uni.switchTab({ url: '/pages/group/index' })
})
function finish(profile: LoginResult) {
  member.setProfile(profile)
  uni.setStorageSync('campus_account_registered', true)
  form.value.password = ''
  form.value.confirmPassword = ''
  uni.switchTab({ url: '/pages/group/index' })
}
function switchMode(next: AuthMode) {
  if (busy.value) return
  mode.value = next
  consent.value = false
  error.value = ''
  form.value.password = ''
  form.value.confirmPassword = ''
  showPassword.value = false
  showConfirmation.value = false
}
function onPhoneAvailability(enabled: boolean) {
  phoneAvailable.value = enabled
}
function showLoginHelp() {
  uni.showModal({
    title: '登录帮助',
    content: phoneAvailable.value
      ? '验证码5分钟内有效。无法接收短信时，可使用账号密码登录。已有账号请先登录，再到“我的 → 设置 → 账号与安全 → 手机号登录与绑定”绑定手机号，保留原有拼单；暂不支持换绑或合并账号。'
      : '当前使用账号和密码注册或登录。已有账号可直接登录，新用户请选择“注册账号”。手机号验证码服务未开启，不需要获取验证码。',
    showCancel: false,
    confirmText: '知道了',
    confirmColor: '#242424',
  })
}
async function submit() {
  if (busy.value) return
  error.value = ''
  const account = form.value.account.trim()
  const password = form.value.password
  const isRegister = mode.value === 'register'
  if (!consent.value) error.value = '请先阅读并同意用户协议和隐私政策'
  else if (!account || !password) error.value = '请填写账号和密码'
  else if (isRegister && !/^[a-zA-Z0-9_]{3,20}$/.test(account)) error.value = '账号为3至20位字母、数字或下划线'
  else if (isRegister && (password.length < 6 || password.length > 64)) error.value = '密码需为6至64位'
  else if (isRegister && password !== form.value.confirmPassword) error.value = '两次密码不一致，请重新输入'
  if (error.value) return
  busy.value = true
  try {
    const result = isRegister ? await postRegisterAPI({ account, password }) : await postLoginAPI({ account, password })
    finish(result.data)
  } catch (reason) {
    const response = reason as { data?: { msg?: string } }
    error.value = response?.data?.msg || '暂时无法连接，请稍后重试'
  } finally { busy.value = false }
}
</script>

<template>
  <view :class="['auth-page', { 'keyboard-open': keyboardOpen }]" :style="{ '--auth-viewport-height': viewportHeight }">
    <view class="auth-shell">
      <view class="auth-tools"><button role="button" class="help-link" @tap="showLoginHelp">帮助</button></view>
      <view class="brand">
        <!-- #ifdef H5 -->
        <view class="auth-pet-pair" aria-hidden="true">
          <image :src="petAsset('count')" mode="aspectFit" />
          <image :src="petAsset('track')" mode="aspectFit" />
        </view>
        <!-- #endif -->
        <!-- #ifndef H5 -->
        <view class="brand-mark" aria-hidden="true">拼<view class="brand-dot" /></view>
        <!-- #endif -->
        <view class="brand-name">校园拼单助手</view>
        <view class="brand-tagline">一起凑起送，配送费一起分</view>
      </view>
      <view :class="['auth-card', { 'account-card': mode !== 'phone' }]">
        <view v-if="mode !== 'phone'" class="auth-heading">{{ mode === 'login' ? '账号密码登录' : '注册账号' }}</view>
        <view v-if="mode === 'register'" class="auth-subtitle">昵称将自动生成，可在个人设置中修改</view>
        <!-- 保持挂载，切换登录方式不会重置短信倒计时。 -->
        <PhoneCodeForm v-show="mode === 'phone'" @success="finish" @busy="busy = $event" @availability="onPhoneAvailability">
          <template #alternative>
            <view class="phone-alternatives">
              <button role="button" class="auth-link" :disabled="busy" @tap="switchMode('login')">⇄ 账号密码登录</button>
              <button role="button" class="auth-link" :disabled="busy" @tap="showLoginHelp">手机号无法使用</button>
            </view>
          </template>
        </PhoneCodeForm>
        <form v-if="mode !== 'phone'" class="account-form" @submit="submit">
          <label class="auth-label" for="auth-account">账号</label>
          <input id="auth-account" v-model="form.account" class="auth-input" :disabled="busy" maxlength="50"
            :placeholder="mode === 'register' ? '3–20位字母、数字或下划线' : '请输入账号'" aria-label="账号" autocomplete="username" />
          <label class="auth-label" for="auth-password">密码</label>
          <view class="password-field">
            <input id="auth-password" v-model="form.password" class="auth-input" :disabled="busy" :password="!showPassword"
              maxlength="64" aria-label="密码" :placeholder="mode === 'register' ? '设置6–64位密码' : '请输入密码'"
              :autocomplete="mode === 'register' ? 'new-password' : 'current-password'"
              :confirm-type="mode === 'login' ? 'done' : 'next'" @confirm="mode === 'login' && submit()" />
            <button role="button" class="password-toggle" :disabled="busy" :aria-label="showPassword ? '隐藏密码' : '显示密码'"
              :aria-pressed="showPassword" @tap="showPassword = !showPassword">
              <uni-icons :type="showPassword ? 'eye-filled' : 'eye-slash-filled'" :size="23" color="#756f63" aria-hidden="true" />
            </button>
          </view>
          <template v-if="mode === 'register'">
            <label class="auth-label" for="auth-confirm">确认密码</label>
            <view class="password-field">
              <input id="auth-confirm" v-model="form.confirmPassword" class="auth-input" :disabled="busy" :password="!showConfirmation"
                maxlength="64" placeholder="再次输入密码" aria-label="确认密码" autocomplete="new-password" confirm-type="done" @confirm="submit" />
              <button role="button" class="password-toggle" :disabled="busy" :aria-label="showConfirmation ? '隐藏确认密码' : '显示确认密码'"
                :aria-pressed="showConfirmation" @tap="showConfirmation = !showConfirmation">
                <uni-icons :type="showConfirmation ? 'eye-filled' : 'eye-slash-filled'" :size="23" color="#756f63" aria-hidden="true" />
              </button>
            </view>
          </template>
          <view v-if="error" class="auth-error" role="alert">{{ error }}</view>
          <button role="button" class="auth-primary" form-type="submit" :disabled="busy || !consent" :aria-disabled="busy || !consent" :loading="busy">{{ mode === 'register' ? '注册并登录' : '登录' }}</button>
          <view class="auth-links">
            <button v-if="phoneAvailable" role="button" class="auth-link" :disabled="busy" @tap="switchMode('phone')">手机号登录</button>
            <text v-if="phoneAvailable" class="link-divider" aria-hidden="true" />
            <button role="button" class="auth-link" :disabled="busy" @tap="switchMode(mode === 'login' ? 'register' : 'login')">{{ mode === 'login' ? '注册账号' : '账号密码登录' }}</button>
          </view>
          <AuthConsent v-model="consent" :disabled="busy" />
        </form>
      </view>
    </view>
  </view>
</template>

<style lang="scss">
page { min-height: 100%; background: #FFFFFF; }
</style>
<style scoped lang="scss">
@import '@/styles/auth.scss';
.auth-page { min-height: 100vh; min-height: var(--auth-viewport-height, 100dvh); box-sizing: border-box; display: flex; justify-content: center; align-items: flex-start; padding: 48px 24px 64px; color: #242424; }
.auth-shell { width: 100%; max-width: 400px; min-width: 0; }
.auth-tools { display: flex; justify-content: flex-end; margin-bottom: 24px; }
.help-link { padding: 4px 0 4px 16px; margin: 0; background: transparent; color: #757575; font-size: 14px; line-height: 24px; }
.brand { display: flex; flex-direction: column; align-items: center; margin-bottom: 36px; text-align: center; }
.brand-mark { position: relative; display: flex; align-items: center; justify-content: center; width: 64px; height: 64px; border-radius: 21px; background: #ffcb42; font-size: 36px; font-weight: 700; transform: rotate(-6deg); }
.brand-dot { position: absolute; right: -3px; top: -3px; width: 9px; height: 9px; background: #302a1e; border: 3px solid #faf8f1; border-radius: 50%; }
.auth-pet-pair { display: flex; align-items: center; justify-content: center; gap: 8px; }
.auth-pet-pair image { width: 64px; height: 64px; }
.keyboard-open .auth-pet-pair image { width: 48px; height: 48px; }
.brand-name { margin-top: 18px; font-size: 24px; font-weight: 700; letter-spacing: 1px; }
.brand-tagline { margin-top: 10px; text-align: center; color: #9c9487; font-size: 13px; line-height: 1.8; }
.auth-card { box-sizing: border-box; padding: 0; }
.account-card { padding-top: clamp(40px, 8vh, 72px); }
.auth-heading { font-size: 28px; font-weight: 650; line-height: 1.5; text-align: center; letter-spacing: 1px; }
.auth-subtitle { margin-top: 10px; text-align: center; color: #a59c8c; font-size: 12px; line-height: 1.7; }
.account-form { display: block; margin-top: 64px; }
.account-form > .auth-input, .password-field { margin-top: 32px; }
.account-form > .auth-input { margin-top: 0; }
.account-form .auth-primary { margin-top: 40px; }
.account-form :deep(.agreement) { margin-top: 28px; }
.password-field { position: relative; }
.password-field .auth-input { padding-right: 52px; }
.password-toggle { position: absolute; right: 0; top: 0; display: flex; align-items: center; justify-content: center; width: 44px; height: 48px; padding: 0; margin: 0; background: transparent; line-height: 48px; }
.auth-links { display: flex; justify-content: center; align-items: center; gap: 18px; margin-top: 24px; }
.auth-link { padding: 4px 0; margin: 0; background: transparent; color: #555555; font-size: 13px; line-height: 24px; }
.phone-alternatives { display: flex; justify-content: space-between; align-items: center; gap: 12px; margin-top: 14px; }
.link-divider { height: 12px; width: 1px; background: #e8e3d8; }
@media (min-width: 700px) { .auth-page { padding-top: max(48px, 8vh); } .auth-tools { margin-bottom: 36px; } }
@media (max-width: 420px) { .auth-page { padding: 20px 28px 48px; } .auth-tools { margin-bottom: 28px; } }
@media (max-width: 699px) {
  .auth-page.keyboard-open { padding-top: max(8px, env(safe-area-inset-top)); padding-bottom: max(16px, env(safe-area-inset-bottom)); }
  .keyboard-open .auth-tools { margin-bottom: 8px; }
  .keyboard-open .account-card { padding-top: 8px; }
  .keyboard-open .account-form { margin-top: 28px; }
  .keyboard-open .password-field { margin-top: 20px; }
  .keyboard-open .account-form .auth-primary { margin-top: 24px; }
  .keyboard-open .auth-links { margin-top: 16px; }
  .keyboard-open .account-form :deep(.agreement) { margin-top: 16px; }
  .keyboard-open .brand { margin-bottom: 16px; }
  .keyboard-open .brand-mark { width: 48px; height: 48px; border-radius: 16px; font-size: 28px; }
  .keyboard-open .brand-name { margin-top: 10px; font-size: 20px; }
  .keyboard-open .brand-tagline { display: none; }
  .keyboard-open :deep(.phone-form) { margin-top: 24px; }
  .keyboard-open :deep(.phone-form .auth-primary) { margin-top: 24px; }
  .keyboard-open :deep(.phone-form .agreement) { margin-top: 16px; }
}

/* 保留原单列登录结构；仅使用白底和原品牌黄色。 */
.auth-page { background: #FFFFFF; color: #242424; }
.auth-shell, .auth-card { border: 0; box-shadow: none; background: transparent; }
.brand-mark { background: #FFCB42; color: #242424; }
.brand-tagline, .auth-subtitle { color: #757575; }
.auth-page :deep(.auth-input), .auth-page :deep(.phone-field), .auth-page :deep(.country-code) { color: #242424; border-color: #EEEEEE; }
.auth-page :deep(.phone-field:focus-within), .auth-page :deep(.auth-input:focus-within) { border-color: #D5AC32; }
.auth-page :deep(.send-code) { color: #68500A; }
.auth-page :deep(.send-code[disabled]) { color: #757575; }
.auth-page :deep(.auth-primary) { background: #F4C542; color: #242424; border-radius: 999px; }
.auth-page :deep(.auth-primary[disabled]) { background: #EEEEEE; color: #757575; }
.auth-page :deep(.agreement) { color: #757575; }
.auth-page :deep(.doc-link) { color: #68500A; }
.auth-page :deep(.document-done) { background: #F4C542; color: #242424; }
</style>
