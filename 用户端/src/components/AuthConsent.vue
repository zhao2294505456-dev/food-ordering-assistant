<script setup lang="ts">
import { ref } from 'vue'
defineProps<{ modelValue: boolean; disabled?: boolean; bind?: boolean }>()
const emit = defineEmits<{ 'update:modelValue': [value: boolean] }>()
const document = ref<'terms' | 'privacy' | ''>('')
</script>
<template>
  <view class="agreement">
    <checkbox-group class="agreement-check" @change="emit('update:modelValue', $event.detail.value.includes('agree'))">
      <label class="check-label">
        <checkbox value="agree" role="checkbox" :aria-checked="modelValue" :checked="modelValue" :disabled="disabled" color="#ad7c08" aria-label="同意用户协议和隐私政策" />
        <text>我已阅读并同意</text>
      </label>
    </checkbox-group>
    <view class="agreement-docs">
      <button role="button" class="doc-link" @tap="document = 'terms'">用户协议</button><text>和</text>
      <button role="button" class="doc-link" @tap="document = 'privacy'">隐私政策</button>
    </view>
  </view>
  <view v-if="document" class="document-overlay" @tap.self="document = ''" @keydown.esc="document = ''">
    <view class="document-sheet" role="dialog" aria-modal="true" :aria-label="document === 'terms' ? '用户协议' : '隐私政策'">
      <view class="document-header"><text>{{ document === 'terms' ? '用户协议' : '隐私政策' }}</text>
        <button role="button" class="close-document" aria-label="关闭协议" @tap="document = ''">关闭</button>
      </view>
      <scroll-view scroll-y class="document-body">
        <view class="document-version">校园拼单助手 · 课堂演示版 · 2026年12月23日</view>
        <template v-if="document === 'terms'">
          <view class="section-title">1. 服务与使用</view>
          <view>本站用于校园拼单协作、餐品清单、账单分摊与对账记录。外部平台的下单、配送和实际转账由用户自行完成；补款登记不代表真实到账。</view>
          <view class="section-title">2. 账号与手机号</view>
          <view>请使用本人可接收短信的手机号。未绑定的号码验证后会创建普通账号；已绑定的号码登录原账号。已有账号请先用账号密码登录，再到设置绑定手机号，本站不会按旧资料中的电话号码自动认领或合并账号。</view>
          <view class="section-title">3. 协作规则</view>
          <view>请保护账号与验证码，提交准确的餐品和对账信息，不冒用他人身份或发布侵权、骚扰内容。手机号验证不等于身份证实名或校园身份认证。</view>
          <view class="section-title">4. 演示范围</view>
          <view>当前为课堂演示项目，请勿上传真实身份证或其他非必要敏感材料。需要协助时请联系向你提供演示链接的项目负责人。</view>
        </template>
        <template v-else>
          <view class="section-title">1. 收集与用途</view>
          <view>账号、昵称和登录凭证用于识别当前用户；手机号及验证记录用于验证码登录和绑定；拼单、账单、消息及上传材料用于对应协作功能。系统还保存必要的验证码挑战、请求来源与限流记录以限制滥用。</view>
          <view class="section-title">2. 短信与可见范围</view>
          <view>真实短信通过阿里云发送和核验；验证码5分钟内有效，最多允许5次错误核验。完整手机号不向其他拼单成员展示。绑定关系引用原用户ID；收款码仅本单成员可读，举报材料仅相关双方及有权限的管理员可读。</view>
          <view class="section-title">3. 你的选择</view>
          <view>你可以使用账号密码注册或登录，并在个人设置中修改昵称。手机号绑定后暂不支持自助解绑、换绑或合并。需要查询、更正或删除其他数据时，请联系提供演示链接的项目负责人核实处理。</view>
          <view class="section-title">4. 演示模式</view>
          <view>仅在独立测试环境启用的演示验证码不会发送真实短信，也不能证明号码归属。请勿在该环境填写真实个人资料。</view>
          <view class="section-title">5. AI 助手</view>
          <view>使用凑凑时，发送的问题、最近六条对话，以及本单门店、取餐点和阶段将用于 DeepSeek 回复。聊天仅在当前页面临时保留。</view>
          <view>主动向盯盯提问时，将问题、最近6条对话和你有权查看的拼单动态交给 DeepSeek API 整理。不发送转账凭证、收款码、联系方式或私信正文；问答仅在当前面板临时保留。</view>
        </template>
        <view v-if="bind" class="binding-note">本次绑定将保留当前账号、昵称及历史拼单关系。</view>
      </scroll-view>
      <button role="button" class="document-done" @tap="document = ''">我知道了</button>
    </view>
  </view>
</template>
<style scoped lang="scss">
.agreement { display: flex; align-items: center; flex-wrap: wrap; gap: 0 3px; margin-top: 22px; color: #6F6962; font-size: 12px; line-height: 24px; }
.check-label { display: flex; align-items: center; min-height: 24px; cursor: pointer; }
.check-label checkbox { transform: scale(.7); margin: -4px -2px -4px -5px; }
.check-label :deep(.uni-checkbox-input) { border-radius: 50%; }
.agreement-docs { display: flex; align-items: center; gap: 3px; flex-wrap: wrap; }
.doc-link { padding: 2px 0; margin: 0; color: #83691e; font-size: 12px; line-height: 20px; background: transparent; }
button::after { border: 0; }
button:focus-visible { outline: 2px solid #987010; outline-offset: 2px; }
.document-overlay { position: fixed; inset: 0; z-index: 2000; display: flex; align-items: center; justify-content: center; padding: 20px; background: rgba(48, 42, 30, .3); box-sizing: border-box; }
.document-sheet { width: 100%; max-width: 440px; min-width: 0; padding: 22px; box-sizing: border-box; border-radius: 20px; background: #fffdf8; }
.document-header { display: flex; align-items: center; justify-content: space-between; gap: 12px; font-size: 18px; font-weight: 600; }
.close-document { background: transparent; font-size: 12px; color: #7d7054; margin: 0; padding: 0 4px; }
.document-body { height: 45vh; margin-top: 12px; font-size: 13px; line-height: 1.9; color: #766c5c; overflow-wrap: anywhere; }
.document-version { font-size: 11px; color: #a09581; }
.section-title { color: #443b2b; font-weight: 600; margin-top: 18px; }
.document-done { margin: 20px 0 0; height: 44px; line-height: 44px; background: #B84F20; color: #FFFFFF; font-size: 14px; border-radius: 10px; }
.binding-note { margin-top: 16px; color: #83691e; }
</style>
