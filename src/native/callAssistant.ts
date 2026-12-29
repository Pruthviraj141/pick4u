import { Capacitor, registerPlugin } from '@capacitor/core'
import type { PluginListenerHandle } from '@capacitor/core'

export type AnswerDelay = 0 | 2 | 5

export interface NativeStatus {
  supported: boolean
  roleAvailable: boolean
  isDefaultDialer: boolean
  canVerifyPhoneAccount: boolean
  canPlaceCalls: boolean
  callNotifications: boolean
  fullScreenCalls: boolean
  hasCurrentCall: boolean
  activationBlocker: string | null
}

export interface AllowedNumber {
  number: string
  name: string
  enabled: boolean
}

export interface AssistantSettings {
  enabled: boolean
  delaySeconds: AnswerDelay
  entries: AllowedNumber[]
}

export interface CallEvent {
  at: number
  type: string
  maskedNumber?: string
  detail?: string
}

type PickedContact = { cancelled: true } | { cancelled: false; number: string; name: string }

interface CallAssistantPlugin {
  getStatus(): Promise<NativeStatus>
  requestDialerRole(): Promise<NativeStatus>
  getSettings(): Promise<AssistantSettings>
  setEnabled(options: { enabled: boolean }): Promise<AssistantSettings>
  setAnswerDelay(options: { seconds: AnswerDelay }): Promise<AssistantSettings>
  pickContactNumber(): Promise<PickedContact>
  addAllowedNumber(options: { number: string; name?: string }): Promise<AssistantSettings>
  removeAllowedNumber(options: { number: string }): Promise<AssistantSettings>
  setContactEnabled(options: { number: string; enabled: boolean }): Promise<AssistantSettings>
  getRecentEvents(): Promise<{ events: CallEvent[] }>
  clearRecentEvents(): Promise<void>
  openDefaultPhoneSettings(): Promise<void>
  openFullScreenSettings(): Promise<void>
  openCallNotificationSettings(): Promise<void>
  openAppSettings(): Promise<void>
  openDialpad(): Promise<void>
  openCurrentCall(): Promise<void>
  requestCallNotificationPermission(): Promise<NativeStatus>
  requestCallPermission(): Promise<NativeStatus>
  requestPhoneNumberPermission(): Promise<NativeStatus>
  addListener(event: 'statusChanged', listener: (status: NativeStatus) => void): Promise<PluginListenerHandle>
  addListener(event: 'eventsChanged', listener: () => void): Promise<PluginListenerHandle>
}

export const callAssistant = registerPlugin<CallAssistantPlugin>('CallAssistant')
export const isAndroid = Capacitor.getPlatform() === 'android'
