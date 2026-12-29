import { ArrowUpRight, ChevronRight, CircleAlert, Phone, PhoneCall, ShieldCheck, UsersRound } from 'lucide-react'
import { Toggle } from '../../components/Toggle'
import { callAssistant } from '../../native/callAssistant'
import type { AnswerDelay, AssistantSettings, NativeStatus } from '../../native/callAssistant'

const delays: { value: AnswerDelay; label: string }[] = [
  { value: 0, label: 'Instant' },
  { value: 2, label: '2 seconds' },
  { value: 5, label: '5 seconds' },
]

interface DashboardProps {
  isAndroid: boolean
  status: NativeStatus | null
  settings: AssistantSettings | null
  busy: boolean
  run: (action: () => Promise<unknown>) => void
  onToggle: (enabled: boolean) => void
  onDelay: (delay: AnswerDelay) => void
}

export function AssistantDashboard({ isAndroid, status, settings, busy, run, onToggle, onDelay }: DashboardProps) {
  const enabled = settings?.enabled === true
  const eligibleSetup = status?.supported === true && status.isDefaultDialer && status.canVerifyPhoneAccount
  const activeCount = settings?.entries.filter((entry) => entry.enabled).length ?? 0
  const active = enabled && eligibleSetup && activeCount > 0

  const stateLabel = !isAndroid ? 'Android only'
    : !status ? 'Checking device'
      : !eligibleSetup ? 'Setup required'
        : !enabled ? 'Assistant off'
          : active ? 'Assistant on' : 'No enabled numbers'

  const stateDetail = !isAndroid ? 'Open the Android app on a cellular phone to use call answering.'
    : status && !status.supported ? 'Android did not report cellular calling support on this device.'
      : !status ? 'Reading the phone role and permissions from Android.'
        : !status.isDefaultDialer ? 'Set Call Assistant as the default phone app to get started.'
          : !status.canVerifyPhoneAccount ? 'Allow phone number access so Android can verify the SIM account.'
            : !enabled ? 'Incoming calls ring for manual answering.'
              : !active ? 'Enable a number in your selected list to start answering calls.'
                : 'Only enabled numbers on your list can be answered automatically.'

  return (
    <>
      <section className="hero-panel" aria-labelledby="assistant-state">
        <div className="hero-top">
          <span className={active ? 'hero-icon positive' : 'hero-icon'}><PhoneCall size={25} aria-hidden="true" /></span>
          <Toggle
            label="Automatic answering"
            checked={enabled}
            disabled={!settings || busy || (!eligibleSetup && !enabled)}
            onChange={() => onToggle(!enabled)}
          />
        </div>
        <h2 id="assistant-state">{stateLabel}</h2>
        <p>{stateDetail}</p>
        {status?.supported && status.roleAvailable && !status.isDefaultDialer && (
          <button className="button button-primary hero-action" disabled={busy} onClick={() => run(callAssistant.requestDialerRole)}>
            Choose default phone app <ChevronRight size={17} aria-hidden="true" />
          </button>
        )}
        {status?.isDefaultDialer && !status.canVerifyPhoneAccount && (
          <button className="button button-primary hero-action" disabled={busy} onClick={() => run(callAssistant.requestPhoneNumberPermission)}>
            Allow SIM verification <ChevronRight size={17} aria-hidden="true" />
          </button>
        )}
      </section>

      <div className="dashboard-grid">
        <section className="dashboard-block" aria-labelledby="answer-delay">
          <h2 id="answer-delay">Answer delay</h2>
          <div className="segmented" role="group" aria-label="Answer delay">
            {delays.map(({ value, label }) => (
              <button
                key={value}
                type="button"
                disabled={!settings || busy}
                aria-pressed={settings?.delaySeconds === value}
                onClick={() => onDelay(value)}
              >{label}</button>
            ))}
          </div>
        </section>

        <section className="dashboard-block" aria-labelledby="selected-numbers">
          <h2 id="selected-numbers">Selected numbers</h2>
          <a className="selection-link" href="#numbers">
            <UsersRound size={20} aria-hidden="true" />
            <span>
              {settings ? <><strong>{activeCount}</strong> enabled of {settings.entries.length}</> : 'Manage selected numbers'}
            </span>
            <ChevronRight size={18} aria-hidden="true" />
          </a>
        </section>
      </div>

      {isAndroid && status && (
        <section className="section-block" aria-labelledby="phone-settings">
          <div className="section-heading"><h2 id="phone-settings">Phone settings</h2></div>
          <div className="settings-list">
            <StatusRow label="Default phone app" ready={status.isDefaultDialer} readyText="Active" pendingText={status.roleAvailable ? 'Setup required' : 'Unavailable'} />
            <StatusRow label="SIM account verification" ready={status.canVerifyPhoneAccount} />
            <StatusRow label="Outgoing call permission" ready={status.canPlaceCalls} />
            <StatusRow label="Incoming call notifications" ready={status.callNotifications} />
            <StatusRow label="Full-screen incoming calls" ready={status.fullScreenCalls} />
          </div>
          {status.isDefaultDialer && !status.callNotifications && (
            <p className="notice"><CircleAlert size={17} aria-hidden="true" /> Enable incoming call notifications to see manual controls in the notification shade.</p>
          )}
          <div className="button-group">
            {status.isDefaultDialer && !status.callNotifications && (
              <>
                <button className="button" disabled={busy} onClick={() => run(callAssistant.requestCallNotificationPermission)}>Allow notifications</button>
                <button className="button" disabled={busy} onClick={() => run(callAssistant.openCallNotificationSettings)}>Notification settings</button>
              </>
            )}
            {status.isDefaultDialer && !status.fullScreenCalls && (
              <button className="button" disabled={busy} onClick={() => run(callAssistant.openFullScreenSettings)}>Full-screen settings</button>
            )}
            {status.isDefaultDialer && (!status.canVerifyPhoneAccount || !status.canPlaceCalls) && (
              <button className="button" disabled={busy} onClick={() => run(callAssistant.openAppSettings)}>App permissions</button>
            )}
            {status.supported && (
              <button className="button" disabled={busy} onClick={() => run(callAssistant.openDialpad)}><Phone size={16} aria-hidden="true" /> Open dialpad</button>
            )}
            {status.hasCurrentCall && (
              <button className="button" disabled={busy} onClick={() => run(callAssistant.openCurrentCall)}>Return to call</button>
            )}
            <button className="button" disabled={busy} onClick={() => run(callAssistant.openDefaultPhoneSettings)}>
              {status.isDefaultDialer ? 'Change default phone app' : 'Default apps settings'} <ArrowUpRight size={16} aria-hidden="true" />
            </button>
          </div>
        </section>
      )}
    </>
  )
}

function StatusRow({ label, ready, readyText = 'Allowed', pendingText = 'Blocked' }: {
  label: string
  ready: boolean
  readyText?: string
  pendingText?: string
}) {
  const Icon = ready ? ShieldCheck : CircleAlert
  return (
    <div className="status-row">
      <span>{label}</span>
      <span className={ready ? 'status-value positive' : 'status-value'}>
        <Icon size={15} aria-hidden="true" /> {ready ? readyText : pendingText}
      </span>
    </div>
  )
}
