import { Search, Trash2, UserRound, UserRoundPlus, UsersRound } from 'lucide-react'
import { useState } from 'react'
import { Toggle } from '../../components/Toggle'
import type { AllowedNumber } from '../../native/callAssistant'

interface ContactProps {
  entries: AllowedNumber[]
  available: boolean
  busy: boolean
  onChoose: () => void
  onRemove: (number: string) => void
  onEnable: (number: string, enabled: boolean) => void
}

export function ContactManager({ entries, available, busy, onChoose, onRemove, onEnable }: ContactProps) {
  const [query, setQuery] = useState('')
  const [removing, setRemoving] = useState<string | null>(null)
  const search = query.trim().toLowerCase()
  const searchDigits = search.replace(/[^0-9]/g, '')
  const matches = entries.filter((entry) =>
    entry.name.toLowerCase().includes(search) ||
    entry.number.includes(search) ||
    (/^[+0-9() .-]+$/.test(search) && searchDigits.length > 0 && entry.number.includes(searchDigits)),
  )

  return (
    <section aria-labelledby="contact-title">
      <div className="section-heading"><h2 id="contact-title">Selected numbers</h2></div>
      <p className="subtle section-intro">
        {available ? 'Add the specific phone numbers the assistant may answer.' : 'Number selection is available in the Android app.'}
      </p>

      {available && (
        <div className="contact-add">
          <button className="button button-primary" onClick={onChoose} disabled={busy}>
            <UserRoundPlus size={18} aria-hidden="true" /> Select from phone contacts
          </button>
        </div>
      )}

      {entries.length > 0 && (
        <label className="search-field">
          <Search size={18} aria-hidden="true" />
          <input type="search" aria-label="Search selected numbers" placeholder="Search name or number" value={query} onChange={(event) => setQuery(event.target.value)} />
        </label>
      )}

      {matches.length > 0 ? (
        <ul className="contact-list">
          {matches.map((entry) => (
            <li key={entry.number} className="contact-row">
              <span className="row-icon"><UserRound size={19} aria-hidden="true" /></span>
              <div className="flex-1 min-w-0">
                <p className="row-title">{entry.name || entry.number}</p>
                {entry.name && <p className="subtle text-sm">{entry.number}</p>}
                {removing === entry.number && (
                  <div className="inline-confirm">
                    <button className="text-link danger" disabled={busy} onClick={() => { onRemove(entry.number); setRemoving(null) }}>Confirm removal</button>
                    <button className="text-link" onClick={() => setRemoving(null)}>Cancel</button>
                  </div>
                )}
              </div>
              <Toggle label={`Automatically answer ${entry.name || entry.number}`} checked={entry.enabled} disabled={busy} onChange={() => onEnable(entry.number, !entry.enabled)} />
              <button className="icon-button" disabled={busy} aria-label={`Remove ${entry.name || entry.number}`} onClick={() => setRemoving(entry.number)}>
                <Trash2 size={18} aria-hidden="true" />
              </button>
            </li>
          ))}
        </ul>
      ) : (
        <div className="empty-state">
          <UsersRound size={24} aria-hidden="true" />
          <p>{entries.length ? 'No matching numbers' : 'No numbers selected'}</p>
          {available && <span>{entries.length ? 'Try a different name or number.' : 'Add a number to make it eligible for automatic answering.'}</span>}
        </div>
      )}
    </section>
  )
}
