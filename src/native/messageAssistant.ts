import { registerPlugin } from '@capacitor/core'
import type { PluginListenerHandle } from '@capacitor/core'

export interface Preferences {
  owner: string
  language: 'en' | 'hi' | 'mr'
  theme: 'system' | 'dark' | 'light'
  retention: 7 | 30 | 90
  keepTranscript: boolean
  groqConfigured: boolean
}

export interface Capabilities {
  incomingObserved: boolean
  matchingObserved: boolean
  answerObserved: boolean
  callerAudioVerified: boolean
  remoteSpeechVerified: boolean
  aiAnswerAvailable: boolean
}

export interface Summary {
  summary: string
  reason: string
  action_items: string[]
  callback_requested: boolean
  callback_time: string | null
  urgency: 'low' | 'normal' | 'high' | 'unknown'
  language: string
  confidence: 'low' | 'medium' | 'high'
}

export interface HistoryRecord {
  id: string
  name?: string
  number?: string
  at: number
  duration: number
  outcome: 'answered' | 'missed' | 'ended' | 'imported'
  mode: 'manual' | 'diagnostic' | 'import' | 'microphone'
  processing: 'none' | 'transcribing' | 'summarizing' | 'complete' | 'failed'
  failure?: string
  callbackDone: boolean
  summary?: Summary
  transcript?: string
}

export type Filter = 'all' | 'answered' | 'missed' | 'processing' | 'callback' | 'summaries'
export interface HistoryPage {
  records: HistoryRecord[]
  stats: { calls: number; missed: number; callbacks: number }
}

export type AudioDraft = { token: string; label: string; mode: 'import' | 'microphone' }
type AudioResult = AudioDraft | { cancelled: true }
interface RecordId { id: string }

interface MessageAssistant {
  getPreferences(): Promise<Preferences>
  savePreferences(settings: Preferences): Promise<Preferences>
  capabilities(): Promise<Capabilities>
  enterGroqKey(): Promise<void>
  deleteGroqKey(): Promise<Preferences>
  testGroq(): Promise<{ connected: boolean }>
  listHistory(options: { query?: string; filter?: Filter; beforeAt?: number; beforeId?: string }): Promise<HistoryPage>
  getRecord(options: RecordId): Promise<HistoryRecord>
  deleteRecord(options: RecordId): Promise<void>
  clearHistory(): Promise<void>
  deleteTranscript(options: RecordId): Promise<void>
  completeCallback(options: RecordId): Promise<void>
  callBack(options: RecordId): Promise<void>
  getSummaryTarget(): Promise<{ id?: string }>
  pickAudio(): Promise<AudioResult>
  discardAudio(): Promise<void>
  submitAudio(options: { token: string; consent: boolean; callId?: string }): Promise<RecordId>
  startMicTest(options: { consent: boolean }): Promise<void>
  stopMicTest(): Promise<AudioResult>
  cancelMicTest(): Promise<void>
  previewVoice(options: { owner: string; language: string; phrase: string }): Promise<void>
  addListener(event: 'historyChanged' | 'summaryLink' | 'draftCleared', listener: () => void): Promise<PluginListenerHandle>
  addListener(event: 'micFinished', listener: (result: AudioResult) => void): Promise<PluginListenerHandle>
}

export const messages = registerPlugin<MessageAssistant>('MessageAssistant')
export const recordTitle = (record: HistoryRecord) =>
  record.name || record.number || (record.mode === 'microphone' ? 'Microphone test'
    : record.mode === 'import' ? 'Imported recording' : 'Unknown caller')
export const isProcessing = (record: HistoryRecord) => ['transcribing', 'summarizing'].includes(record.processing)
