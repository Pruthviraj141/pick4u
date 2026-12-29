import { CircleAlert, History, PhoneCall, ShieldCheck, Upload, UsersRound } from 'lucide-react'
import { useCallback, useEffect, useRef, useState } from 'react'
import { Toggle } from './components/Toggle'
import { ContactManager } from './features/contacts/ContactManager'
import { CallHistory, RecordDetail, RecordList } from './features/messages/CallHistory'
import { callAssistant, isAndroid } from './native/callAssistant'
import type { AssistantSettings, NativeStatus } from './native/callAssistant'
import { messages } from './native/messageAssistant'
import type { AudioDraft, Capabilities, Filter, HistoryPage, HistoryRecord, Preferences } from './native/messageAssistant'

const pages = [
  { id: 'assistant', label: 'Home', Icon: PhoneCall },
  { id: 'history', label: 'History', Icon: History },
  { id: 'contacts', label: 'Contacts', Icon: UsersRound },
] as const

function route() {
  const [segment, id] = location.hash.slice(1).split('/')
  return { page: pages.find((item) => item.id === segment)?.id ?? 'assistant', id }
}

const emptyHistory: HistoryPage = { records: [], stats: { calls: 0, missed: 0, callbacks: 0 } }
async function approveAndroidSetup(state: NativeStatus, mediaReady: boolean) {
  if (!state.supported || !state.roleAvailable) return state
  if (!state.isDefaultDialer) state = await callAssistant.requestDialerRole()
  if (!state.isDefaultDialer) return state
  if (!state.canPlaceCalls) state = await callAssistant.requestCallPermission()
  if (!state.canPlaceCalls) return state
  if (mediaReady && !state.canVerifyPhoneAccount) state = await callAssistant.requestPhoneNumberPermission()
  if (!state.callNotifications) state = await callAssistant.requestCallNotificationPermission()
  return state
}

const messageFor = (error: unknown) => error instanceof Error ? error.message : 'Android could not complete the action.'

export default function App() {
  const [{ page, id }, setRoute] = useState(route)
  const [native, setNative] = useState<NativeStatus | null>(null)
  const [phone, setPhone] = useState<AssistantSettings | null>(null)
  const [preferences, setPreferences] = useState<Preferences | null>(null)
  const [facts, setFacts] = useState<Capabilities | null>(null)
  const [history, setHistory] = useState(emptyHistory)
  const [recent, setRecent] = useState<HistoryRecord[]>([])
  const [detail, setDetail] = useState<HistoryRecord | null>(null)
  const [query, setQuery] = useState('')
  const [filter, setFilter] = useState<Filter>('all')
  const [more, setMore] = useState(false)
  const [revision, revise] = useState(0)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [feedback, setFeedback] = useState('')
  const [recording, setRecording] = useState(false)
  const [draft, setDraft] = useState<AudioDraft | null>(null)
  const [attachTo, setAttachTo] = useState('')
  const [keepTranscript, setKeepTranscript] = useState(false)
  const [consent, setConsent] = useState(false)
  const running = useRef(false)
  const rowQueryRevision = useRef(0)

  const refresh = useCallback(async () => {
    setNative(await callAssistant.getStatus())
    const [config, preferences, capabilities] = await Promise.all([
      callAssistant.getSettings(), messages.getPreferences(),
      messages.capabilities(),
    ])
    setPhone(config)
    setPreferences(preferences)
    setFacts(capabilities)
  }, [])

  useEffect(() => {
    const update = () => { setRoute(route()); window.scrollTo(0, 0) }
    window.addEventListener('hashchange', update)
    return () => window.removeEventListener('hashchange', update)
  }, [])

  useEffect(() => {
    document.documentElement.dataset.theme = preferences?.theme ?? 'system'
  }, [preferences?.theme])

  useEffect(() => {
    if (!isAndroid) return
    const fail = (problem: unknown) => setError(messageFor(problem))
    let disposed = false
    let refreshTimer: ReturnType<typeof setTimeout> | undefined
    const update = () => { if (!disposed) void refresh().catch(fail) }
    const openSummary = () => {
      void messages.getSummaryTarget().then(({ id }) => {
        if (!disposed && id) location.hash = `history/${id}`
      }).catch(fail)
    }
    const subscriptions = Promise.allSettled([
      callAssistant.addListener('statusChanged', (state) => { if (!disposed) setNative(state) }),
      callAssistant.addListener('eventsChanged', () => {
        clearTimeout(refreshTimer)
        refreshTimer = setTimeout(update, 100)
      }),
      messages.addListener('historyChanged', () => { if (!disposed) revise((value) => value + 1) }),
      messages.addListener('summaryLink', openSummary),
      messages.addListener('draftCleared', () => { if (!disposed) setDraft(null) }),
      messages.addListener('micFinished', (result) => {
        if (disposed) return
        setRecording(false)
        if ('token' in result) { setConsent(false); setDraft(result) }
      }),
    ])
    const onVisibility = () => { if (document.visibilityState === 'visible') update() }
    document.addEventListener('visibilitychange', onVisibility)
    update()
    openSummary()
    return () => {
      disposed = true
      clearTimeout(refreshTimer)
      document.removeEventListener('visibilitychange', onVisibility)
      void subscriptions.then((items) => items.forEach((item) => {
        if (item.status === 'fulfilled') void item.value.remove().catch(() => undefined)
      }))
    }
  }, [refresh])

  useEffect(() => {
    if (!isAndroid || (page !== 'assistant' && page !== 'history')) return
    const sequence = ++rowQueryRevision.current
    const timer = setTimeout(() => {
      void messages.listHistory(page === 'assistant' ? { filter: 'summaries' } : { query, filter })
        .then((result) => {
          if (rowQueryRevision.current !== sequence) return
          setHistory(result)
          setMore(result.records.length === 60)
          if (page === 'assistant') setRecent(result.records.slice(0, 4))
        }).catch((problem: unknown) => setError(messageFor(problem)))
    }, 100)
    return () => { clearTimeout(timer); rowQueryRevision.current += 1 }
  }, [page, query, filter, revision])

  useEffect(() => {
    if (!id || page !== 'history' || !isAndroid) return
    let active = true
    void messages.getRecord({ id }).then((record) => {
      if (active) setDetail(record)
    }).catch((problem: unknown) => {
      if (active) { setError(messageFor(problem)); location.hash = 'history' }
    })
    return () => { active = false }
  }, [page, id, revision])

  async function perform(action: () => Promise<unknown>, success?: string) {
    if (!isAndroid || running.current) return false
    running.current = true
    setBusy(true)
    setError('')
    setFeedback('')
    try {
      await action()
      if (success) setFeedback(success)
      return true
    } catch (problem) {
      setError(messageFor(problem))
      return false
    } finally {
      running.current = false
      setBusy(false)
    }
  }

  async function setup(state: NativeStatus) {
    await perform(async () => {
      setNative(await approveAndroidSetup(state, facts?.aiAnswerAvailable === true))
    })
  }

  function run(action: () => Promise<unknown>, success?: string) {
    void perform(async () => { await action(); await refresh() }, success)
  }

  function savePhone(action: () => Promise<AssistantSettings>) {
    return perform(async () => setPhone(await action()))
  }

  function importAudio(target = '') {
    void perform(async () => {
      const result = await messages.pickAudio()
      if ('token' in result) { setAttachTo(target); setConsent(false); setDraft(result) }
    })
  }

  function submitAudio() {
    if (!draft || !consent) return
    void perform(async () => {
      const token = draft.token
      setDraft(null)
      const response = await messages.submitAudio({ token, consent, keepTranscript, callId: attachTo || undefined })
      location.hash = `history/${response.id}`
    })
  }

  const needsSetup = isAndroid && (!native?.isDefaultDialer || !native.canPlaceCalls || !native.callNotifications ||
    (facts?.aiAnswerAvailable === true && !native.canVerifyPhoneAccount))
  if (needsSetup) return (
    <div className="app-shell">
      <header className="app-header">
        <span className="brand-icon"><PhoneCall size={22} aria-hidden="true" /></span>
        <h1>Call Assistant</h1>
      </header>
      <main>
        <section className="hero-panel" aria-labelledby="setup-title">
          <h2 id="setup-title">Set up calling</h2>
          <p role="status">{!native ? 'Checking Android approvals…'
            : !native.supported || !native.roleAvailable ? 'The Android phone role is unavailable on this device.'
            : !native.isDefaultDialer ? 'Choose Call Assistant as the default phone app.'
            : !native.canPlaceCalls ? 'Allow Phone permission to place calls.'
            : !native.callNotifications ? 'Allow notifications so you can see and answer incoming calls.'
            : 'Allow SIM verification for automatic answering.'}</p>
          {error && <p role="alert">{error}</p>}
          <div className="button-group hero-action">
            <button className="button button-primary" disabled={!native || !native.supported || busy}
              onClick={() => native && void setup(native)}>Request approvals</button>
            {!native && error && <button className="button" onClick={() => run(refresh)}>Retry check</button>}
            {native?.isDefaultDialer && <>
              {native.hasCurrentCall
                ? <button className="button" onClick={() => run(callAssistant.openCurrentCall)}>Return to call</button>
                : <button className="button" onClick={() => run(callAssistant.openDialpad)}>Open dialpad</button>}
              {!native.canPlaceCalls && <button className="button" onClick={() => run(callAssistant.openAppSettings)}>Phone permission settings</button>}
              {!native.callNotifications && <button className="button" onClick={() => run(callAssistant.openCallNotificationSettings)}>Notification settings</button>}
            </>}
          </div>
        </section>
      </main>
    </div>
  )

  return (
    <div className="app-shell">
      <header className="app-header">
        <span className="brand-icon"><PhoneCall size={22} aria-hidden="true" /></span>
        <h1>Call Assistant</h1>
      </header>
      <main id="main-content">
        {!isAndroid && <p className="notice"><CircleAlert size={18} aria-hidden="true" /> Android is required for calls, audio imports and local history.</p>}
        {error && <div className="action-error" role="alert"><CircleAlert size={18} aria-hidden="true" />
          <span>{error}</span><button className="text-link" onClick={() => setError('')}>Dismiss</button>
        </div>}
        {feedback && <p className="notice" role="status">{feedback}</p>}
        {draft && <section className="settings-panel consent-panel" aria-label="Review audio upload">
          <h3>Review audio upload</h3><p>{draft.label}</p>
          <p className="subtle">Groq will receive the audio for transcription and the transcript for summarization.</p>
          {attachTo && <p className="subtle">This summary will be attached to the selected call.</p>}
          <label className="check-row"><input type="checkbox" checked={consent} onChange={(event) => setConsent(event.target.checked)} />
            I have permission to send this recording to Groq for processing.
          </label>
          <label className="check-row"><input type="checkbox" checked={keepTranscript} onChange={(event) => setKeepTranscript(event.target.checked)} />
            Keep the transcript on this device
          </label>
          {!preferences?.groqConfigured && <p className="subtle">Audio summaries require an AI enabled build.</p>}
          <div className="button-group">
            <button className="button button-primary" disabled={busy || !consent || !preferences?.groqConfigured} onClick={submitAudio}>Transcribe and summarize</button>
            <button className="button" disabled={busy} onClick={() => void perform(async () => { await messages.discardAudio(); setDraft(null) })}>Discard audio</button>
          </div>
        </section>}

        {page === 'assistant' && <>
          <section className="hero-panel">
            <div className="hero-top">
              <span className="hero-icon"><ShieldCheck size={25} aria-hidden="true" /></span>
              <Toggle label="Assistant" checked={facts?.aiAnswerAvailable === true && phone?.enabled === true}
                disabled={busy || !native}
                onChange={() => void savePhone(() => callAssistant.setEnabled({ enabled: !facts?.aiAnswerAvailable || !phone?.enabled }))} />
            </div>
            <h2>{facts?.aiAnswerAvailable && phone?.enabled ? 'Assistant on' : 'Assistant off'}</h2>
            <p>{native?.activationBlocker ?? 'Only selected numbers are eligible for automatic answering.'}</p>
            <div className="button-group hero-action">
              <a className="button" href="#contacts">Select contacts</a>
              {native?.hasCurrentCall && <button className="button" disabled={busy} onClick={() => run(callAssistant.openCurrentCall)}>Return to call</button>}
              {native?.isDefaultDialer && !native.hasCurrentCall && <button className="button" disabled={busy} onClick={() => run(callAssistant.openDialpad)}>Open dialpad</button>}
            </div>
          </section>
          <section className="settings-panel hero-action" aria-label="Audio tools">
            {preferences && !preferences.groqConfigured && <p className="subtle">Audio summaries are unavailable in this build.</p>}
            <div className="button-group">
              <button className="button" disabled={busy || !preferences?.groqConfigured || recording} onClick={() => importAudio()}><Upload size={17} /> Import audio</button>
              {preferences && <button className="button" disabled={busy} onClick={() => run(() =>
                messages.previewVoice({ owner: preferences.owner, language: preferences.language, phrase: 'greeting' }))}>Preview voice</button>}
              {preferences?.groqConfigured && (recording ?
                <button className="button" disabled={busy} onClick={() => void perform(async () => {
                  const result = await messages.stopMicTest()
                  setRecording(false)
                  if ('token' in result) { setConsent(false); setDraft(result) }
                })}>Stop test recording</button> :
                <button className="button" disabled={busy} onClick={() => void perform(async () => {
                  setAttachTo('')
                  await messages.startMicTest({ consent: true })
                  setRecording(true)
                })}>Record a mic test</button>)}
            </div>
          </section>
          <div className="section-heading"><h2>Recent summaries</h2><a href="#history" className="text-link" onClick={() => setFilter('all')}>View history</a></div>
          <RecordList records={recent} empty="No summaries saved yet" />
        </>}

        {page === 'contacts' && <ContactManager
          entries={phone?.entries ?? []} available={phone !== null} busy={busy}
          onChoose={() => void perform(async () => {
            const selected = await callAssistant.pickContactNumber()
            if (!selected.cancelled) setPhone(await callAssistant.addAllowedNumber({ number: selected.number, name: selected.name }))
          })}
          onRemove={(number) => void savePhone(() => callAssistant.removeAllowedNumber({ number }))}
          onEnable={(number, enabled) => void savePhone(() => callAssistant.setContactEnabled({ number, enabled }))}
        />}

        {page === 'history' && (!id ? <CallHistory records={history.records} query={query} filter={filter} more={more}
          busy={busy || !isAndroid} setQuery={setQuery} setFilter={setFilter}
          clear={() => run(messages.clearHistory, 'History cleared.')}
          loadMore={() => void perform(async () => {
            const last = history.records.at(-1)
            if (!last) return
            const sequence = rowQueryRevision.current
            const next = await messages.listHistory({ query, filter, beforeAt: last.at, beforeId: last.id })
            if (rowQueryRevision.current !== sequence) return
            setHistory((current) => ({ ...next, records: [...current.records, ...next.records] }))
            setMore(next.records.length === 60)
          })}
        /> : detail?.id === id ? <RecordDetail key={id} record={detail} busy={busy}
          action={(kind) => {
            if (kind === 'attach') { importAudio(id); return }
            if (kind === 'callback') { run(() => messages.callBack({ id })); return }
            void perform(async () => {
              if (kind === 'transcript') await messages.deleteTranscript({ id })
              if (kind === 'complete') await messages.completeCallback({ id })
              if (kind === 'delete') { await messages.deleteRecord({ id }); location.hash = 'history' }
              else revise((value) => value + 1)
            })
          }}
        /> : <p className="notice" role="status">Loading call details…</p>)}

      </main>
      <nav className="bottom-nav" aria-label="Main navigation">
        <div className="nav-items">
          {pages.map(({ id, label, Icon }) => <a key={id} href={`#${id}`} aria-current={page === id ? 'page' : undefined}>
            <Icon size={20} aria-hidden="true" />{label}
          </a>)}
        </div>
      </nav>
    </div>
  )
}
