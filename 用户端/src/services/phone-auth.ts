import { http } from '@/utils/http'
import type { LoginResult } from '@/types/member'

export interface PhoneAuthConfig {
  enabled: boolean
  mode: 'aliyun' | 'demo' | 'disabled'
  message: string
}

export interface PhoneStatus {
  verified: boolean
  maskedPhone: string
}

export interface PhoneSendResult {
  challengeId: string
  retryAfter: number
  expiresIn: number
  mode: string
  demoCode?: string | null
}

export interface PhoneVerification {
  phone: string
  challengeId: string
  code: string
  consent: boolean
  nickname?: string
}

export const getPhoneConfig = () =>
  http<PhoneAuthConfig>({ url: '/wx/phone/config', method: 'GET' })

export const getPhoneStatus = () =>
  http<PhoneStatus>({ url: '/member/auth/phone', method: 'GET' })

export const sendPhoneCode = (phone: string, bind: boolean, consent: boolean) =>
  http<PhoneSendResult>({
    url: bind ? '/member/auth/phone/send' : '/wx/phone/send',
    method: 'POST',
    data: { phone, consent },
    timeout: 15000,
  })

export const verifyPhoneCode = (data: PhoneVerification, bind: boolean) =>
  http<LoginResult>({
    url: bind ? '/member/auth/phone/bind' : '/wx/phone/login',
    method: 'POST',
    data,
    timeout: 15000,
  })
