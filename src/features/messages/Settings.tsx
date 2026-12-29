import { KeyRound, Mic, Upload, Volume2 } from 'lucide-react'
import { useState } from 'react'
import { Toggle } from '../../components/Toggle'
import { callAssistant } from '../../native/callAssistant'
import type { AssistantSettings, NativeStatus } from '../../native/callAssistant'
import { messages } from '../../native/messageAssistant'
import type { Capabilities, Preferences } from '../../native/messageAssistant'
import { RecentActivity } from '../assistant/RecentActivity'
import type { CallEvent } from '../../native/callAssistant'

export function Readiness({ status, facts }: { status: NativeStatus | null; facts: Capabilities | null }) {
  const rows = [
    ['Default phone app', status?.isDefaultDialer ? 'Selected' : 'Setup required'],
    ['Incoming call detection', facts?.incomingObserved ? 'Observed' : 'Unverified'],
    ['Exact number match', facts?.matchingObserved ? 'Observed' : 'Unverified'],
    ['Diagnostic auto-answer', facts?.answerObserved ? 'Call became active' : 'Unverified'],
    ['Caller audio capture', facts?.callerAudioVerified ? 'Verified' : 'Unverified'],
    ['Speech heard by remote caller', facts?.remoteSpeechVerified ? 'Verified' : 'Unverified'],
  ]
  return <dl className="settings-list">{rows.map(([label, value]) => <div className="status-row" key={label}><dt>{label}</dt><dd>{value}</dd></div>)}</dl>
}

interface Props {
  settings: AssistantSettings; status: NativeStatus | null; facts: Capabilities | null
  preferences: Preferences; busy: boolean; events: CallEvent[]; recording: boolean
  run: (action: () => Promise<unknown>, success?: string) => void
  save: (settings: Preferences) => Promise<boolean>
  changeCallSettings: (action: () => Promise<AssistantSettings>) => void
  importAudio: () => void; startRecording: () => void; stopRecording: () => void; cancelRecording: () => void
}

export function Settings({ settings, status, facts, preferences, busy, events, recording, run, save,
  changeCallSettings, importAudio, startRecording, stopRecording, cancelRecording }: Props) {
  const [draft, setDraft] = useState(preferences)
  const [micConsent, setMicConsent] = useState(false)
  const [removeKey, setRemoveKey] = useState(false)
  const [phrase, setPhrase] = useState("greeting")
  const assign = <K extends keyof Preferences>(key: K, value: Preferences[K]) =>
    setDraft((previous) => ({ ...previous, [key]: value }))
  return <section className="detail-stack">
    <h2 className="page-title">Settings</h2>
    <form className="settings-panel" onSubmit={(event) => { event.preventDefault(); void save(draft) }}>
      <h3>Assistant and display</h3>
      <div className="field-grid">
        <label>Owner name<input maxLength={60} value={draft.owner} onChange={(event) => assign('owner', event.target.value)} placeholder="Your name" /></label>
        <label>Assistant language<select value={draft.language} onChange={(event) => assign('language', event.target.value as Preferences['language'])}>
          <option value="en">English</option><option value="hi">Hindi</option><option value="mr">Marathi</option></select></label>
        <label>Theme<select value={draft.theme} onChange={(event) => assign('theme', event.target.value as Preferences['theme'])}>
          <option value="system">System</option><option value="dark">Dark</option><option value="light">Light</option></select></label>
        <label>Keep call history<select value={draft.retention} onChange={(event) => assign('retention', Number(event.target.value) as Preferences['retention'])}>
          <option value={7}>7 days</option><option value={30}>30 days</option><option value={90}>90 days</option></select></label>
      </div>
      <label className="delay-select">Voice preview
        <select value={phrase} onChange={(event) => setPhrase(event.target.value)}>
          <option value="greeting">Greeting and consent</option><option value="reason">Reason for calling</option>
          <option value="repeat">Request to repeat</option><option value="callback">Callback request</option>
          <option value="goodbye">Thank you and goodbye</option>
        </select>
      </label>
      <label className="check-row"><input type="checkbox" checked={draft.keepTranscript} onChange={(event) => assign('keepTranscript', event.target.checked)} />Save transcripts for future imports</label>
      <div className="button-group">
        <button className="button button-primary" disabled={busy}>Save preferences</button>
        <button type="button" className="button" disabled={busy || recording} onClick={() => run(() => messages.previewVoice({ owner: draft.owner, language: draft.language, phrase }))}><Volume2 size={17} /> Preview voice on this phone</button>
      </div>
    </form>

    <div className="settings-panel">
      <h3><KeyRound size={17} /> Groq connection</h3>
      <p className="subtle">{preferences.groqConfigured ? 'API key saved securely on this phone.' : 'Add your own Groq key to transcribe and summarize recordings.'}</p>
      <div className="button-group">
        <button className="button" disabled={busy} onClick={() => run(messages.enterGroqKey)}>{preferences.groqConfigured ? 'Replace key' : 'Add key'}</button>
        <button className="button" disabled={busy || !preferences.groqConfigured} onClick={() => run(messages.testGroq, 'Groq connection and model access verified.')}>Test connection</button>
        {preferences.groqConfigured && <button className="button" disabled={busy} onClick={() => setRemoveKey(!removeKey)}>Delete key</button>}
      </div>
      {removeKey && <div className="action-error"><span>Remove this phone’s Groq key?</span>
        <button className="text-link" disabled={busy} onClick={() => { run(messages.deleteGroqKey, 'Groq key deleted.'); setRemoveKey(false) }}>Delete</button>
        <button className="text-link" onClick={() => setRemoveKey(false)}>Cancel</button>
      </div>}
    </div>

    <div className="settings-panel">
      <h3>Audio import and microphone test</h3>
      <p className="subtle">Use a recording you have permission to process. The microphone test records a short sample in the foreground.</p>
      <div className="button-group">
        <button className="button" disabled={busy || recording} onClick={importAudio}><Upload size={17} /> Import audio</button>
        {recording
          ? <><button className="button button-primary" disabled={busy} onClick={stopRecording}>Stop test recording</button>
            <button className="button" disabled={busy} onClick={cancelRecording}>Cancel recording</button></>
          : <button className="button" disabled={busy} onClick={() => setMicConsent(!micConsent)}><Mic size={17} /> Microphone test</button>}
      </div>
      {micConsent && !recording && <div className="notice">
        <span>Record up to 20 seconds from the microphone. Review before uploading.</span>
        <button className="button" disabled={busy} onClick={() => { setMicConsent(false); startRecording() }}>Start recording</button></div>}
      {recording && <p className="notice" role="status">Recording microphone test…</p>}
    </div>

    <div className="settings-panel">
      <h3>Android readiness</h3>
      <Readiness status={status} facts={facts} />
      <div className="settings-list">
        <div className="status-row"><span>SIM account verification</span><span>{status?.canVerifyPhoneAccount ? 'Allowed' : 'Setup required'}</span></div>
        <div className="status-row"><span>Call and summary notifications</span><span>{status?.callNotifications ? 'Allowed' : 'Check permissions'}</span></div>
        <div className="status-row"><span>Full-screen incoming calls</span><span>{status?.fullScreenCalls ? 'Allowed' : 'Check settings'}</span></div>
      </div>
      <div className="button-group">
        {!status?.isDefaultDialer && status?.roleAvailable && <button className="button button-primary" disabled={busy} onClick={() => run(callAssistant.requestDialerRole)}>Choose default phone app</button>}
        <button className="button" disabled={busy} onClick={() => run(callAssistant.openDefaultPhoneSettings)}>Default phone settings</button>
        {status?.isDefaultDialer && !status.canVerifyPhoneAccount && <button className="button" disabled={busy} onClick={() => run(callAssistant.requestPhoneNumberPermission)}>Allow SIM verification</button>}
        {!status?.callNotifications && <button className="button" disabled={busy} onClick={() => run(callAssistant.requestCallNotificationPermission)}>Allow notifications</button>}
        <button className="button" disabled={busy} onClick={() => run(callAssistant.openAppSettings)}>App permissions</button>
        {!status?.fullScreenCalls && <button className="button" disabled={busy} onClick={() => run(callAssistant.openFullScreenSettings)}>Full-screen settings</button>}
      </div>
    </div>

    <div className="settings-panel">
      <div className="section-heading"><h3>Phase 1 auto-answer diagnostic</h3>
        <Toggle label="Phase 1 auto-answer diagnostic" checked={settings.enabled}
          disabled={busy || (!settings.enabled && (!status?.isDefaultDialer || !status.canVerifyPhoneAccount))}
          onChange={() => changeCallSettings(() => callAssistant.setEnabled({ enabled: !settings.enabled }))} /></div>
      <p className="subtle">Answers enabled, selected numbers so you can verify native call handling. This diagnostic connects the call without recording, speech, or AI processing.</p>
      <label className="delay-select">Diagnostic answer delay
        <select value={settings.delaySeconds} disabled={busy} onChange={(event) => {
          const seconds = Number(event.target.value) as AssistantSettings['delaySeconds']
          changeCallSettings(() => callAssistant.setAnswerDelay({ seconds }))
        }}><option value={0}>Instant</option><option value={2}>2 seconds</option><option value={5}>5 seconds</option></select>
      </label>
      <RecentActivity events={events} available busy={busy} onClear={() => run(callAssistant.clearRecentEvents)} />
    </div>
  </section>
}
