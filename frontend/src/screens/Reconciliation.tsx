import { useCallback, useEffect, useState } from 'react'
import { AlertTriangle, Check, ScanLine, Webcam } from 'lucide-react'
import { Link } from 'react-router-dom'
import { useAppData } from '../context/AppDataContext'
import { useToast } from '../context/ToastContext'
import { usePageTitle } from '../lib/usePageTitle'
import { errorMessage, getAllPages, post } from '../lib/api'
import { Badge } from '../components/ui/Badge'
import { Button } from '../components/ui/Button'
import { Card } from '../components/ui/Card'
import { Input, Select } from '../components/ui/Field'
import { MetricStrip } from '../components/ui/MetricStrip'
import { PageHeader } from '../components/ui/PageHeader'
import { Table, TableWrap, TBody, TD, TH, THead, TR } from '../components/ui/Table'
import { QrScannerDialog } from '../components/QrScannerDialog'

type Phase = 'idle' | 'scan' | 'done'

interface SessionDto {
  sessionId: string
  roomId: string
  roomName: string
  status: 'SCHEDULED' | 'IN_PROGRESS' | 'FINISHED'
  nextScanAt?: string
  scanCount: number
  matched?: number
  missing?: number
  unexpected?: number
  finishedAt?: string
}

/** POST /reconciliation-sessions/{id}/finish: the asset IDs in each group. */
interface FinishResult {
  sessionId: string
  roomId: string
  expectedCount: number
  matched: string[]
  missing: string[]
  unexpected: string[]
  flagsCreated: number
}

/** Match rate = matched ÷ counted × 100, where counted is every unit scanned in the room. */
const matchRate = (matched: number, counted: number) =>
  counted ? `${((matched / counted) * 100).toFixed(1)}%` : '—'

const shortDateTime = (iso?: string) =>
  iso
    ? new Date(iso).toLocaleString('en-US', {
        month: 'short',
        day: 'numeric',
        year: 'numeric',
        hour: 'numeric',
        minute: '2-digit',
        timeZone: 'Asia/Manila',
      })
    : '—'

const roomOf = (location: string) => location.match(/^WIL Lab \d/)?.[0] ?? location

export function Reconciliation() {
  usePageTitle('Central · Reconciliation')
  const { data, reload } = useAppData()
  const { showToast } = useToast()

  const rooms = Array.from(
    new Set(
      data.units
        .filter(
          (unit) =>
            unit.category === 'DURABLE' && unit.location.startsWith('WIL Lab'),
        )
        .map((unit) => roomOf(unit.location)),
    ),
  ).sort()

  const [phase, setPhase] = useState<Phase>('idle')
  const [room, setRoom] = useState(rooms.includes('WIL Lab 3') ? 'WIL Lab 3' : rooms[0] ?? 'WIL Lab 3')
  const [frequency, setFrequency] = useState('weekly')
  const [scans, setScans] = useState<string[]>([])
  const [input, setInput] = useState('')
  const [inputError, setInputError] = useState('')
  const [scannerOpen, setScannerOpen] = useState(false)

  const expectedUnits = data.units.filter(
    (unit) => unit.category === 'DURABLE' && roomOf(unit.location) === room,
  )
  const expectedIds = expectedUnits.map((unit) => unit.assetId)
  const matched = expectedUnits.filter((unit) => scans.includes(unit.assetId))
  const missing = expectedUnits.filter((unit) => !scans.includes(unit.assetId))
  const unexpected = scans.filter((id) => !expectedIds.includes(id))
  const progress = expectedUnits.length
    ? (matched.length / expectedUnits.length) * 100
    : 0
  const [sessionId, setSessionId] = useState<string | null>(null)
  // The server's comparison: lists of asset IDs, the source of truth for the result.
  const [result, setResult] = useState<FinishResult | null>(null)
  const [schedule, setSchedule] = useState<SessionDto | null>(null)
  const shown = result ?? {
    matched: matched.map((unit) => unit.assetId),
    missing: missing.map((unit) => unit.assetId),
    unexpected,
  }
  const [busy, setBusy] = useState(false)
  const [sessions, setSessions] = useState<SessionDto[] | null>(null)
  const [sessionsError, setSessionsError] = useState('')

  const loadSessions = useCallback(async () => {
    try {
      setSessions(await getAllPages<SessionDto>('/reconciliation-sessions'))
      setSessionsError('')
    } catch (error) {
      setSessionsError(errorMessage(error))
    }
  }, [])

  useEffect(() => {
    void loadSessions()
  }, [loadSessions])

  // Latest finished session per room (sessions arrive newest first).
  const finished = (sessions ?? []).filter((session) => session.status === 'FINISHED')
  const latestByRoom = Array.from(
    finished
      .reduce((byRoom, session) => {
        if (!byRoom.has(session.roomId)) byRoom.set(session.roomId, session)
        return byRoom
      }, new Map<string, SessionDto>())
      .values(),
  ).sort((a, b) => a.roomName.localeCompare(b.roomName))
  const countedOf = (session: SessionDto) => (session.matched ?? 0) + (session.unexpected ?? 0)
  const overallMatched = latestByRoom.reduce((sum, session) => sum + (session.matched ?? 0), 0)
  const overallCounted = latestByRoom.reduce((sum, session) => sum + countedOf(session), 0)

  // "WIL Lab 3" → "WIL-LAB-3", the room ID the backend uses.
  const roomId = room.replace(/^WIL Lab (\d+)$/, 'WIL-LAB-$1')

  /** Saves a recurring scan for the room; the server returns when the next one is due. */
  async function saveSchedule() {
    setBusy(true)
    try {
      const session = await post<SessionDto>('/reconciliation-sessions', {
        roomId,
        frequency: frequency === 'monthly' ? 'MONTHLY' : 'WEEKLY',
      })
      setSchedule(session)
      showToast(
        'success',
        'Schedule saved',
        `${session.sessionId}: next scan of ${session.roomName ?? room} on ${shortDateTime(session.nextScanAt)}, repeating ${frequency}.`,
      )
      void loadSessions()
    } catch (error) {
      showToast('error', 'Schedule not saved', errorMessage(error))
    } finally {
      setBusy(false)
    }
  }

  /** Starts a one-off walk of the room now. */
  async function startSession() {
    setBusy(true)
    try {
      const session = await post<{ sessionId: string }>('/reconciliation-sessions', {
        roomId,
        frequency: 'ONCE',
      })
      setSessionId(session.sessionId)
      setResult(null)
    } catch (error) {
      showToast('error', 'Session not started', errorMessage(error))
      return
    } finally {
      setBusy(false)
    }
    setPhase('scan')
    setScans([])
    setInput('')
    setInputError('')
  }

  async function addScan(value = input) {
    const id = value.trim().toUpperCase()
    if (!/^[A-Z0-9]+(-[A-Z0-9]+)+$/.test(id)) {
      setInputError('Enter an asset ID such as KB-0031.')
      return
    }
    if (scans.includes(id)) {
      setInputError(`${id} was already scanned in this session.`)
      return
    }
    if (!sessionId) return
    try {
      await post(`/reconciliation-sessions/${encodeURIComponent(sessionId)}/scans`, {
        assetId: id,
      })
    } catch (error) {
      setInputError(errorMessage(error))
      return
    }
    setScans((current) => [...current, id])
    setInput('')
    setInputError('')
  }

  async function finishSession() {
    if (!sessionId) return
    let finished: FinishResult
    setBusy(true)
    try {
      finished = await post<FinishResult>(
        `/reconciliation-sessions/${encodeURIComponent(sessionId)}/finish`,
      )
    } catch (error) {
      showToast('error', 'Session not finished', errorMessage(error))
      return
    } finally {
      setBusy(false)
    }
    setResult(finished)
    setPhase('done')
    await Promise.all([reload(), loadSessions()])

    const missingCount = finished.missing.length
    const unexpectedCount = finished.unexpected.length
    if (missingCount + unexpectedCount === 0) {
      showToast('success', 'Room reconciled', 'All expected units were found.')
      return
    }
    showToast(
      'error',
      'Discrepancies found',
      `${missingCount} missing and ${unexpectedCount} unexpected unit(s). ${finished.flagsCreated} new flag(s) sent to the Audit Queue.`,
    )
  }

  return (
    <>
      <PageHeader
        breadcrumbs={[
          { label: 'Central Portal', href: '/central/dashboard' },
          { label: 'Module 3 · Units & Assets' },
          { label: 'Reconciliation' },
        ]}
        eyebrow="Module 3 · Integrity monitoring"
        title="Periodic reconciliation"
        description="Scan every unit in a room. The system compares the scans with the ledger and flags missing or unexpected asset IDs."
      />

      {phase === 'idle' ? (
        <>
          <Card className="grid gap-4 p-5 md:grid-cols-[1fr_auto] md:items-end">
            <div className="flex flex-col gap-1.5">
              <label htmlFor="reconciliation-room" className="text-xs font-medium text-muted">
                Room to reconcile
              </label>
              <Select
                id="reconciliation-room"
                value={room}
                onChange={(event) => setRoom(event.target.value)}
              >
                {rooms.map((entry) => {
                  const count = data.units.filter(
                    (unit) =>
                      unit.category === 'DURABLE' && roomOf(unit.location) === entry,
                  ).length
                  return (
                    <option key={entry} value={entry}>
                      {entry} ({count} units expected)
                    </option>
                  )
                })}
              </Select>
            </div>
            <Button onClick={() => void startSession()} disabled={busy}>
              <ScanLine className="h-[18px] w-[18px]" aria-hidden="true" />
              Start scan session
            </Button>

            <div className="flex flex-wrap items-end gap-3 border-t border-line-soft pt-4 md:col-span-2">
              <div className="flex min-w-[240px] flex-1 flex-col gap-1.5">
                <label
                  htmlFor="reconciliation-frequency"
                  className="text-xs font-medium text-muted"
                >
                  Scheduled scans
                </label>
                <Select
                  id="reconciliation-frequency"
                  value={frequency}
                  onChange={(event) => setFrequency(event.target.value)}
                >
                  <option value="weekly">Weekly</option>
                  <option value="monthly">Monthly</option>
                </Select>
              </div>
              <span className="min-w-[220px] flex-1 text-[13px] text-neutral-text">
                {schedule
                  ? `Next scan: ${schedule.roomName ?? room} · ${shortDateTime(schedule.nextScanAt)} · repeats ${frequency}`
                  : 'Save a schedule to get the next scan date.'}
              </span>
              <Button variant="secondary" onClick={() => void saveSchedule()} disabled={busy}>
                Save schedule
              </Button>
            </div>
          </Card>

          <Card>
            <div className="flex flex-col items-center gap-2 px-4 py-10 text-center">
              <span className="flex h-14 w-14 items-center justify-center rounded-full bg-butter-soft text-rust">
                <ScanLine className="h-6 w-6" aria-hidden="true" />
              </span>
              <strong className="text-base font-semibold text-ink">No session in progress</strong>
              <p className="max-w-[420px] text-[13px] leading-relaxed text-muted">
                Pick a room and start a session. Staff scan each QR code with the computer’s
                webcam; nothing else is needed.
              </p>
            </div>
          </Card>
        </>
      ) : null}

      {phase === 'scan' ? (
        <Card className="flex flex-col gap-4 p-5">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <h2 className="text-base font-bold tracking-[-0.01em] text-ink">
              Scanning {room}
            </h2>
            <span className="text-[13px] font-medium text-neutral-text">
              {matched.length} of {expectedUnits.length} expected units scanned
            </span>
          </div>

          <div
            role="progressbar"
            aria-valuemin={0}
            aria-valuemax={expectedUnits.length}
            aria-valuenow={matched.length}
            aria-label="Expected units scanned"
            className="h-2.5 overflow-hidden rounded-full bg-neutral-bg"
          >
            <span
              className="block h-full bg-success transition-[width]"
              style={{ width: `${progress}%` }}
            />
          </div>

          <form
            onSubmit={(event) => {
              event.preventDefault()
              addScan()
            }}
            noValidate
            className="flex flex-wrap items-end gap-2.5"
          >
            <div className="flex min-w-[260px] flex-1 flex-col gap-1.5">
              <label htmlFor="reconciliation-scan" className="text-xs font-medium text-muted">
                Scanned asset ID
              </label>
              <Input
                id="reconciliation-scan"
                value={input}
                onChange={(event) => {
                  setInput(event.target.value)
                  setInputError('')
                }}
                placeholder="Scan a QR code or type an ID"
                className="font-mono"
              />
            </div>
            <Button type="submit" variant="secondary">
              Add scan
            </Button>
            <Button
              type="button"
              variant="secondary"
              onClick={() => setScannerOpen(true)}
            >
              <Webcam className="h-4 w-4" aria-hidden="true" />
              Scan with webcam
            </Button>
            {inputError ? (
              <span role="alert" className="w-full text-xs font-medium text-danger">
                {inputError}
              </span>
            ) : null}
          </form>

          <div className="flex flex-wrap items-center gap-2">
            <span className="text-xs font-medium text-muted">Quick scan (demo):</span>
            {[...expectedIds.slice(0, 6), 'KB-0099']
              .filter((id) => !scans.includes(id))
              .map((id) => (
                <Button
                  key={id}
                  variant="secondary"
                  size="sm"
                  className="font-mono"
                  onClick={() => void addScan(id)}
                >
                  {id}
                </Button>
              ))}
          </div>

          <TableWrap>
            <Table className="min-w-[520px]">
              <THead>
                <tr>
                  <TH>Expected unit</TH>
                  <TH>Item</TH>
                  <TH>Result</TH>
                </tr>
              </THead>
              <TBody>
                {expectedUnits.map((unit) => {
                  const scanned = scans.includes(unit.assetId)
                  return (
                    <TR key={unit.assetId}>
                      <TD className="font-mono text-xs font-bold">{unit.assetId}</TD>
                      <TD>{unit.itemName}</TD>
                      <TD>
                        <Badge tone={scanned ? 'success' : 'neutral'}>
                          {scanned ? 'SCANNED' : 'NOT YET SCANNED'}
                        </Badge>
                      </TD>
                    </TR>
                  )
                })}
              </TBody>
            </Table>
          </TableWrap>

          {unexpected.length > 0 ? (
            <div className="flex items-start gap-3 rounded-control border border-warning-line bg-warning-bg p-4">
              <AlertTriangle className="mt-0.5 h-[18px] w-[18px] shrink-0 text-warning" aria-hidden="true" />
              <span className="text-[13px] leading-relaxed text-ink">
                <strong>Unexpected in this room:</strong> {unexpected.join(', ')} (not registered
                to {room})
              </span>
            </div>
          ) : null}

          <div className="flex flex-wrap items-center justify-end gap-2">
            <Button
              variant="secondary"
              onClick={() => {
                setPhase('idle')
                setScans([])
              }}
            >
              Cancel session
            </Button>
            <Button onClick={() => void finishSession()} disabled={busy}>
              Finish &amp; compare
            </Button>
          </div>
        </Card>
      ) : null}

      {phase === 'done' ? (
        <Card className="flex flex-col gap-4 p-5">
          <h2 className="text-base font-bold tracking-[-0.01em] text-ink">
            Reconciliation result · {room}
          </h2>

          <MetricStrip
            ariaLabel="Reconciliation result"
            items={[
              { label: 'Matched', value: shown.matched.length },
              { label: 'Missing', value: shown.missing.length },
              { label: 'Unexpected', value: shown.unexpected.length },
            ]}
          />

          {shown.missing.length + shown.unexpected.length > 0 ? (
            <div className="flex items-start gap-3 rounded-control border border-danger-line bg-danger-bg p-4">
              <AlertTriangle className="mt-0.5 h-[18px] w-[18px] shrink-0 text-danger" aria-hidden="true" />
              <span className="text-[13px] leading-relaxed text-ink">
                {shown.missing.length ? `Missing: ${shown.missing.join(', ')}. ` : ''}
                {shown.unexpected.length ? `Unexpected: ${shown.unexpected.join(', ')}. ` : ''}
                Each discrepancy is in the Audit Queue for review
                {result
                  ? ` (${result.flagsCreated} new flag${result.flagsCreated === 1 ? '' : 's'}; a unit that already has an open flag is not flagged twice)`
                  : ''}
                .{' '}
                <Link
                  to="/central/audit"
                  className="font-semibold text-rust-deep underline underline-offset-4"
                >
                  Open Audit Queue
                </Link>
              </span>
            </div>
          ) : (
            <div className="flex items-start gap-3 rounded-control border border-success-line bg-success-bg p-4">
              <Check className="mt-0.5 h-[18px] w-[18px] shrink-0 text-success" aria-hidden="true" />
              <span className="text-[13px] leading-relaxed text-ink">
                Every expected unit was found and nothing unexpected was scanned.
              </span>
            </div>
          )}

          <div className="flex justify-end">
            <Button
              onClick={() => {
                setPhase('idle')
                setScans([])
                setInput('')
                setInputError('')
              }}
            >
              Start a new session
            </Button>
          </div>
        </Card>
      ) : null}

      <Card className="flex flex-col gap-3 p-5">
        <div className="flex flex-col gap-0.5">
          <h2 className="text-base font-bold tracking-[-0.01em] text-ink">Match rate by room</h2>
          <p className="text-[13px] leading-relaxed text-muted">
            From each room’s latest finished session. Match rate = matched ÷ counted × 100, where
            counted is every unit scanned in the room.
          </p>
        </div>
        {sessionsError ? (
          <div role="alert" className="flex flex-wrap items-center gap-3 text-[13px] text-danger">
            Could not load past sessions: {sessionsError}
            <Button variant="secondary" size="sm" onClick={() => void loadSessions()}>
              Retry
            </Button>
          </div>
        ) : sessions === null ? (
          <p role="status" className="text-[13px] text-muted">
            Loading past sessions…
          </p>
        ) : latestByRoom.length === 0 ? (
          <p className="text-[13px] text-muted">
            No finished sessions yet. Finish a scan session to see its match rate here.
          </p>
        ) : (
          <TableWrap>
            <Table className="min-w-[720px]">
              <THead>
                <tr>
                  <TH>Room</TH>
                  <TH>Session</TH>
                  <TH>Finished</TH>
                  <TH numeric>Counted</TH>
                  <TH numeric>Matched</TH>
                  <TH numeric>Missing</TH>
                  <TH numeric>Unexpected</TH>
                  <TH numeric>Match rate</TH>
                </tr>
              </THead>
              <TBody>
                {latestByRoom.map((session) => (
                  <TR key={session.sessionId}>
                    <TD className="whitespace-nowrap font-semibold">{session.roomName}</TD>
                    <TD className="font-mono text-xs font-bold">{session.sessionId}</TD>
                    <TD className="whitespace-nowrap">{shortDateTime(session.finishedAt)}</TD>
                    <TD numeric>{countedOf(session)}</TD>
                    <TD numeric>{session.matched ?? 0}</TD>
                    <TD numeric>{session.missing ?? 0}</TD>
                    <TD numeric>{session.unexpected ?? 0}</TD>
                    <TD numeric className="font-semibold">
                      {matchRate(session.matched ?? 0, countedOf(session))}
                    </TD>
                  </TR>
                ))}
                <TR>
                  <TD className="font-bold">All rooms</TD>
                  <TD className="text-muted">
                    {latestByRoom.length} finished session{latestByRoom.length === 1 ? '' : 's'}
                  </TD>
                  <TD />
                  <TD numeric className="font-bold">{overallCounted}</TD>
                  <TD numeric className="font-bold">{overallMatched}</TD>
                  <TD numeric className="font-bold">
                    {latestByRoom.reduce((sum, session) => sum + (session.missing ?? 0), 0)}
                  </TD>
                  <TD numeric className="font-bold">
                    {latestByRoom.reduce((sum, session) => sum + (session.unexpected ?? 0), 0)}
                  </TD>
                  <TD numeric className="font-bold">
                    {matchRate(overallMatched, overallCounted)}
                  </TD>
                </TR>
              </TBody>
            </Table>
          </TableWrap>
        )}
      </Card>

      <QrScannerDialog
        open={scannerOpen}
        onClose={() => setScannerOpen(false)}
        onScan={(value) => addScan(value)}
        title="Scan the unit in this room"
      />
    </>
  )
}
