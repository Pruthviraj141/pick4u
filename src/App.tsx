import { CircleAlert, History, PhoneCall, UsersRound } from 'lucide-react'
import { useCallback, useEffect, useRef, useState } from 'react'
import { AssistantDashboard } from './features/assistant/AssistantDashboard'
import { RecentActivity } from './features/assistant/RecentActivity'
import { ContactManager } from './features/contacts/ContactManager'
import { callAssistant, isAndroid } from './native/callAssistant'
import type { AssistantSettings, CallEvent, NativeStatus } from './native/callAssistant'

const pages = [
  { id: 'assistant', label: 'Assistant', Icon: PhoneCall },
  { id: 'numbers', label: 'Numbers', Icon: UsersRound },
  { id: 'activity', label: 'Activity', Icon: History },
] as const

function currentPage() {
  return pages.find(({ id }) => location.hash === `#${id}`)?.id ?? 'assistant'
}

function messageFor(error: unknown) {
  return error instanceof Error ? error.message : 'Android could not complete the action.'
}

export default function App() {
  const [page, setPage] = useState(currentPage)
  const [status, setStatus] = useState<NativeStatus | null>(null)
  const [settings, setSettings] = useState<AssistantSettings | null>(null)
  const [events, setEvents] = useState<CallEvent[]>([])
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const running = useRef(false)
  const settingsRevision = useRef(0)

  const loadFromAndroid = useCallback(async () => {
    const revision = settingsRevision.current
    const [nativeStatus, nativeSettings, history] = await Promise.all([
      callAssistant.getStatus(), callAssistant.getSettings(), callAssistant.getRecentEvents(),
    ])
    setStatus(nativeStatus)
    if (revision === settingsRevision.current) setSettings(nativeSettings)
    setEvents(history.events)
  }, [])

  useEffect(() => {
    function onHashChange() {
      setPage(currentPage())
      window.scrollTo(0, 0)
    }
    window.addEventListener('hashchange', onHashChange)
    return () => window.removeEventListener('hashchange', onHashChange)
  }, [])

  useEffect(() => {
    if (!isAndroid) return
    let disposed = false
    let timer: number | undefined
    const refresh = () => {
      if (!disposed) void loadFromAndroid().catch((problem: unknown) => setError(messageFor(problem)))
    }
    const statusSubscription = callAssistant.addListener('statusChanged', (state) => {
      if (!disposed) setStatus(state)
    })
    const eventsSubscription = callAssistant.addListener('eventsChanged', () => {
      if (disposed) return
      window.clearTimeout(timer)
      timer = window.setTimeout(() => {
        void callAssistant.getRecentEvents().then(({ events }) => {
          if (!disposed) setEvents(events)
        }).catch((problem: unknown) => {
          if (!disposed) setError(messageFor(problem))
        })
      }, 100)
    })
    const subscriptions = Promise.allSettled([statusSubscription, eventsSubscription])
    const onVisibility = () => { if (document.visibilityState === 'visible') refresh() }
    document.addEventListener('visibilitychange', onVisibility)
    window.addEventListener('focus', refresh)
    refresh()
    return () => {
      disposed = true
      window.clearTimeout(timer)
      document.removeEventListener('visibilitychange', onVisibility)
      window.removeEventListener('focus', refresh)
      void subscriptions.then((results) => {
        results.forEach((result) => {
          if (result.status === 'fulfilled') void result.value.remove().catch(() => undefined)
        })
      })
    }
  }, [loadFromAndroid])

  async function perform(action: () => Promise<unknown>) {
    if (!isAndroid || running.current) return false
    running.current = true
    setBusy(true)
    setError('')
    try {
      await action()
      return true
    } catch (problem) {
      setError(messageFor(problem))
      return false
    } finally {
      running.current = false
      setBusy(false)
    }
  }

  function run(action: () => Promise<unknown>) {
    void perform(async () => {
      await action()
      setStatus(await callAssistant.getStatus())
    })
  }

  function save(action: () => Promise<AssistantSettings>) {
    return perform(async () => {
      const updated = await action()
      settingsRevision.current += 1
      setSettings(updated)
    })
  }

  function chooseContact() {
    void perform(async () => {
      const selected = await callAssistant.pickContactNumber()
      if (selected.cancelled) return
      const updated = await callAssistant.addAllowedNumber({ number: selected.number, name: selected.name })
      settingsRevision.current += 1
      setSettings(updated)
    })
  }

  return (
    <div className="app-shell">
      <header className="app-header">
        <div className="brand-icon"><PhoneCall size={22} aria-hidden="true" /></div>
        <div>
          <h1>Call Assistant</h1>
          <p>Selective auto-answer</p>
        </div>
      </header>

      <main id="main-content">
        {!isAndroid && page !== 'assistant' && (
          <p className="notice"><CircleAlert size={17} aria-hidden="true" /> Browser preview. Cellular call features require the Android app.</p>
        )}
        {error && (
          <div className="action-error" role="alert">
            <CircleAlert size={18} aria-hidden="true" />
            <span>{error}</span>
            <button className="text-link" onClick={() => setError('')}>Dismiss</button>
          </div>
        )}
        {page === 'assistant' && (
          <>
            <AssistantDashboard
              isAndroid={isAndroid}
              busy={busy}
              status={status}
              settings={settings}
              run={run}
              onToggle={(enabled) => void save(() => callAssistant.setEnabled({ enabled }))}
              onDelay={(seconds) => void save(() => callAssistant.setAnswerDelay({ seconds }))}
            />
            <RecentActivity events={events} available={isAndroid && settings !== null} preview />
          </>
        )}
        {page === 'numbers' && (
          <ContactManager
            entries={settings?.entries ?? []}
            available={isAndroid && settings !== null}
            busy={busy}
            onAdd={(number) => save(() => callAssistant.addAllowedNumber({ number }))}
            onChoose={chooseContact}
            onRemove={(number) => void save(() => callAssistant.removeAllowedNumber({ number }))}
            onEnable={(number, enabled) => void save(() => callAssistant.setContactEnabled({ number, enabled }))}
          />
        )}
        {page === 'activity' && (
          <RecentActivity events={events} available={isAndroid && settings !== null} busy={busy} onClear={() => {
            void perform(async () => {
              await callAssistant.clearRecentEvents()
              setEvents([])
            })
          }} />
        )}
      </main>

      <nav className="bottom-nav" aria-label="Main navigation">
        <div className="nav-items">
          {pages.map(({ id, label, Icon }) => (
            <a key={id} href={`#${id}`} aria-current={page === id ? 'page' : undefined}>
              <Icon size={20} aria-hidden="true" />
              {label}
            </a>
          ))}
        </div>
      </nav>
    </div>
  )
}
