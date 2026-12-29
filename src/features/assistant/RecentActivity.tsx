import { Check, Clock3, History, PhoneIncoming, ShieldCheck, X } from 'lucide-react'
import type { CallEvent } from '../../native/callAssistant'

const labels: Record<string, string> = {
  incoming: 'Incoming call detected',
  match: 'Selected number matched',
  no_match: 'Number was not selected',
  manual_only: 'Left for manual answering',
  scheduled: 'Automatic answer scheduled',
  attempt: 'Automatic answer requested',
  call_active: 'Call became active',
  cancelled: 'Automatic answer cancelled',
  failed: 'Automatic answer unconfirmed',
  role_unavailable: 'Default phone role unavailable',
  enabled: 'Assistant enabled',
  disabled: 'Assistant disabled',
}

const details: Record<string, string> = {
  ROLE_UNAVAILABLE: 'Set Call Assistant as the default phone app.',
  DISABLED: 'The assistant was turned off.',
  NOT_INCOMING: 'Android did not identify this as an incoming call.',
  NOT_RINGING: 'The call was no longer ringing.',
  PRIVATE_NUMBER: 'Caller ID was hidden or unavailable.',
  EMERGENCY: 'Android indicated a possible emergency call or callback.',
  UNSUPPORTED: 'This call type requires manual handling.',
  UNVERIFIED_ACCOUNT: 'A cellular SIM account could not be verified.',
  COMPETING_CALL: 'Another call was present.',
  INVALID_NUMBER: 'The number could not be verified.',
}

const formatTime = new Intl.DateTimeFormat(undefined, { dateStyle: 'short', timeStyle: 'short' })

function EventRows({ events }: { events: CallEvent[] }) {
  return (
    <ul className="event-list">
      {events.map((event, index) => {
        const Icon =
          event.type === 'call_active' ? Check
            : event.type === 'incoming' ? PhoneIncoming
              : event.type === 'failed' || event.type === 'cancelled' ? X
                : event.type === 'scheduled' || event.type === 'attempt' ? Clock3
                  : ShieldCheck
        const detail = event.type === 'scheduled'
          ? event.detail === '0' ? 'Instant' : `${event.detail} s delay`
          : event.detail && (details[event.detail] || event.detail)
        return (
          <li className="event-row" key={`${event.at}-${event.type}-${index}`}>
            <span className={event.type === 'call_active' ? 'row-icon positive' : 'row-icon'}>
              <Icon size={17} aria-hidden="true" />
            </span>
            <div className="min-w-0 flex-1">
              <p className="row-title">{labels[event.type] ?? event.type}</p>
              {(event.maskedNumber || detail) && (
                <p className="subtle text-sm">
                  {[event.maskedNumber, detail].filter(Boolean).join(' · ')}
                </p>
              )}
            </div>
            <time className="event-time" dateTime={new Date(event.at).toISOString()}>
              {formatTime.format(event.at)}
            </time>
          </li>
        )
      })}
    </ul>
  )
}

export function RecentActivity({
  events, available, preview = false, busy, onClear,
}: {
  events: CallEvent[]
  available: boolean
  preview?: boolean
  busy?: boolean
  onClear?: () => void
}) {
  const visible = preview ? events.slice(0, 3) : events
  return (
    <section className={preview ? 'section-block' : ''} aria-labelledby="activity-title">
      <div className="section-heading">
        <h2 id="activity-title">{preview ? 'Recent activity' : 'Call activity'}</h2>
        {preview && events.length > 0 && <a href="#activity" className="text-link">View all</a>}
        {!preview && onClear && events.length > 0 && (
          <button className="text-link" onClick={onClear} disabled={busy}>Clear history</button>
        )}
      </div>
      {!preview && <p className="subtle section-intro">The last 50 events are stored on this phone. Caller numbers are masked.</p>}
      {visible.length ? <EventRows events={visible} /> : (
        <div className="empty-state">
          <History size={23} aria-hidden="true" />
          <p>{available ? 'No call activity yet' : 'Call activity is unavailable'}</p>
          {available && <span>Incoming calls and assistant changes will appear here.</span>}
        </div>
      )}
    </section>
  )
}
