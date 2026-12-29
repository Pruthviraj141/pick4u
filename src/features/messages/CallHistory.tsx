import { ChevronRight, FileAudio, History, Phone, Search } from 'lucide-react'
import { useState } from 'react'
import type { Filter, HistoryRecord } from '../../native/messageAssistant'
import { isProcessing, recordTitle } from '../../native/messageAssistant'

const date = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' })
const filters: { value: Filter; label: string }[] = [
  { value: 'all', label: 'All' }, { value: 'answered', label: 'Answered' }, { value: 'missed', label: 'Missed' },
  { value: 'processing', label: 'Processing' }, { value: 'callback', label: 'Callbacks' },
]

function status(record: HistoryRecord): string {
  if (record.processing === 'transcribing') return 'Transcribing audio'
  if (record.processing === 'summarizing') return 'Writing summary'
  if (record.processing === 'failed') return 'Processing failed'
  if (record.summary?.callback_requested && !record.callbackDone) return 'Callback requested'
  if (record.summary) return 'Summary ready'
  if (record.outcome === 'imported') return 'Audio import'
  if (record.outcome === 'missed') return 'Missed call'
  return record.outcome === 'answered' ? 'Answered call' : 'Call ended'
}

export function RecordList({ records, empty }: { records: HistoryRecord[]; empty: string }) {
  if (!records.length) return <div className="empty-state"><History size={23} aria-hidden="true" /><p>{empty}</p></div>
  return <ul className="event-list">{records.map((record) => (
    <li key={record.id}>
      <a className="record-link" href={`#history/${record.id}`}>
        <span className="row-icon">
          {record.outcome === 'imported' ? <FileAudio size={18} aria-hidden="true" /> : <Phone size={18} aria-hidden="true" />}
        </span>
        <span className="min-w-0 flex-1">
          <span className="row-title">{recordTitle(record)}</span>
          <span className="record-meta">{status(record)} · {date.format(record.at)}</span>
          {record.summary && <span className="record-excerpt">{record.summary.summary}</span>}
        </span>
        <ChevronRight size={17} aria-hidden="true" />
      </a>
    </li>
  ))}</ul>
}

export function CallHistory({ records, query, filter, more, busy, setQuery, setFilter, loadMore, clear }: {
  records: HistoryRecord[]; query: string; filter: Filter; more: boolean; busy: boolean
  setQuery: (value: string) => void; setFilter: (value: Filter) => void; loadMore: () => void; clear: () => void
}) {
  const [confirmClear, setConfirmClear] = useState(false)
  return <section>
    <div className="section-heading"><h2>Call history</h2>
      <button className="text-link" disabled={busy} onClick={() => setConfirmClear(!confirmClear)}>Clear history</button>
    </div>
    {confirmClear && <div className="action-error">
      <span>Delete all saved calls, summaries and transcripts?</span>
      <button className="text-link" disabled={busy} onClick={() => { clear(); setConfirmClear(false) }}>Delete all</button>
      <button className="text-link" onClick={() => setConfirmClear(false)}>Cancel</button>
    </div>}
    <label className="search-field"><Search size={18} aria-hidden="true" />
      <input type="search" value={query} onChange={(event) => setQuery(event.target.value)} placeholder="Search calls and summaries" aria-label="Search call history" />
    </label>
    <div className="filter-row" aria-label="Filter call history">
      {filters.map(({ value, label }) => <button key={value} className="filter-button" aria-pressed={filter === value}
        onClick={() => setFilter(value)}>{label}</button>)}
    </div>
    <RecordList records={records} empty={query || filter !== 'all' ? 'No matching records' : 'No calls or recordings saved'} />
    {more && <button className="button mt-4" disabled={busy} onClick={loadMore}>Load more</button>}
  </section>
}

type RecordAction = 'callback' | 'complete' | 'transcript' | 'delete' | 'attach'
export function RecordDetail({ record, busy, action }: {
  record: HistoryRecord; busy: boolean; action: (action: RecordAction) => void
}) {
  const [confirmDelete, setConfirmDelete] = useState(false)
  const summary = record.summary
  return <section className="detail-stack">
    <a href="#history" className="text-link">‹ Call history</a>
    <div><h2 className="page-title">{recordTitle(record)}</h2>
      <p className="subtle">{date.format(record.at)}{record.duration > 0 ? ` · ${record.duration} s` : ''}</p>
      <p className="subtle">{status(record)}{record.mode === 'diagnostic' ? ' · Auto-answer diagnostic' : ''}</p>
    </div>
    {record.failure && <p className="notice" role="status">{record.failure}</p>}
    {summary && <div className="summary-panel">
      <h3>Summary</h3><p>{summary.summary}</p>
      <dl className="summary-fields">
        <div><dt>Reason</dt><dd>{summary.reason}</dd></div>
        <div><dt>Language</dt><dd>{summary.language}</dd></div>
        <div><dt>Urgency</dt><dd>{summary.urgency}</dd></div>
        <div><dt>Confidence</dt><dd>{summary.confidence}</dd></div>
        {summary.callback_requested && <div><dt>Callback</dt><dd>{record.callbackDone ? 'Completed' : summary.callback_time || 'Requested'}</dd></div>}
      </dl>
      {!!summary.action_items.length && <><h3>Requested actions</h3>
        <ul className="action-items">{summary.action_items.map((item, index) => <li key={index}>{item}</li>)}</ul></>}
    </div>}
    {!summary && !isProcessing(record) && <p className="subtle">No summary saved. Attach a recording you have permission to process.</p>}
    {record.transcript && <details className="summary-panel">
      <summary>Transcript</summary><p className="transcript">{record.transcript}</p>
      <button className="text-link danger" disabled={busy} onClick={() => action('transcript')}>Delete transcript</button>
    </details>}
    <div className="button-group">
      {record.number && <button className="button" disabled={busy} onClick={() => action('callback')}><Phone size={17} /> Call back</button>}
      {summary?.callback_requested && !record.callbackDone && <button className="button" disabled={busy} onClick={() => action('complete')}>Mark callback complete</button>}
      {!summary && !isProcessing(record) && <button className="button" disabled={busy} onClick={() => action('attach')}><FileAudio size={17} /> Attach audio</button>}
      <button className="button" disabled={busy} onClick={() => setConfirmDelete(!confirmDelete)}>Delete record</button>
    </div>
    {confirmDelete && <div className="action-error"><span>Delete this call and its saved content?</span>
      <button className="text-link" onClick={() => action('delete')} disabled={busy}>Delete</button>
      <button className="text-link" onClick={() => setConfirmDelete(false)}>Cancel</button></div>}
  </section>
}
