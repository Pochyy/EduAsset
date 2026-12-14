import { useEffect, useState } from 'react'
import { ClipboardList, SlidersHorizontal } from 'lucide-react'
import { useAppData } from '../context/AppDataContext'
import { useToast } from '../context/ToastContext'
import { errorMessage, get, post } from '../lib/api'
import {
  formatShortDate,
  formatVariance,
  itemNameOf,
  labLabel,
} from '../lib/lab'
import { usePageTitle } from '../lib/usePageTitle'
import { cn } from '../lib/utils'
import type { SeedRequisition, VarianceBand } from '../types'
import { PolicySettingsDialog } from '../components/PolicySettingsDialog'
import { Badge, type BadgeTone } from '../components/ui/Badge'
import { Button } from '../components/ui/Button'
import { Card } from '../components/ui/Card'
import { Dialog } from '../components/ui/Dialog'
import { EmptyState } from '../components/ui/EmptyState'
import { Field, Select, Textarea } from '../components/ui/Field'
import { PageHeader } from '../components/ui/PageHeader'
import { Table, TableWrap, TBody, TD, TH, THead, TR } from '../components/ui/Table'
import { Tabs } from '../components/ui/Tabs'

/** GET /terms. */
interface Term {
  termId: string
  label: string
  current: boolean
}

/** GET /requisitions/term-report?term= (FR-1.16). */
interface TermReport {
  flagged: number
  confirmed: number
  rejected: number
  pending: number
}

type QueueTab = 'locked' | 'justified' | 'auto' | 'decided'
type Decision = 'approve' | 'reject'

const queueFor = (requisition: SeedRequisition): QueueTab => {
  if (requisition.status === 'LOCKED') return 'locked'
  if (requisition.status === 'REJECTED' || requisition.reviewedAt) return 'decided'
  if (requisition.status === 'PROCESSED' && requisition.justification) return 'justified'
  if (requisition.status === 'PROCESSED') return 'auto'
  return 'auto'
}

const queueLabels: Record<QueueTab, string> = {
  locked: 'Locked for review',
  justified: 'Justified (+25% to +50%)',
  auto: 'Auto-processed',
  decided: 'Decided',
}

const statusFor = (
  requisition: SeedRequisition,
  queue: QueueTab,
): { label: string; tone: BadgeTone; note: string } => {
  if (queue === 'locked' && requisition.band === 'NO_BASELINE') {
    return {
      label: 'NO BASELINE · MANUAL REVIEW',
      tone: 'warning',
      note: 'Variance V cannot be computed; collect-baseline mode',
    }
  }
  if (queue === 'locked') {
    return { label: 'LOCKED · REVIEW', tone: 'danger', note: 'Anomaly flag logged' }
  }
  if (queue === 'justified') {
    return {
      label: 'PROCESSED WITH JUSTIFICATION',
      tone: 'warning',
      note: requisition.justification
        ? `Justification: ${requisition.justification}`
        : 'Justification recorded',
    }
  }
  if (queue === 'auto') {
    return { label: 'PROCESSED', tone: 'success', note: 'Within standard quota' }
  }
  return {
    label:
      requisition.status === 'APPROVED'
        ? 'APPROVED BY CUSTODIAN'
        : 'REJECTED BY CUSTODIAN',
    tone: requisition.status === 'APPROVED' ? 'success' : 'neutral',
    note: requisition.reviewNote
      ? `Note: ${requisition.reviewNote}`
      : 'Decided by Property Custodian',
  }
}

const varianceColor = (band: VarianceBand) =>
  band === 'ABNORMAL'
    ? 'text-danger'
    : band === 'ELEVATED'
      ? 'text-warning'
      : band === 'NO_BASELINE'
        ? 'text-neutral-text'
        : 'text-success'

const varianceSurface = (band: VarianceBand) =>
  band === 'ABNORMAL'
    ? 'bg-danger-bg'
    : band === 'ELEVATED'
      ? 'bg-warning-bg'
      : 'bg-surface'

export function RequisitionReview() {
  usePageTitle('Central · Requisition Review')
  const { data, reload } = useAppData()
  const { showToast } = useToast()
  const [saving, setSaving] = useState(false)

  const [tab, setTab] = useState<QueueTab>('locked')
  const [reviewingId, setReviewingId] = useState<string | null>(null)
  const [decision, setDecision] = useState<Decision>('approve')
  const [reason, setReason] = useState('')
  const [tried, setTried] = useState(false)
  const [policyOpen, setPolicyOpen] = useState(false)
  const policy = data.policy

  const rows = [...data.requisitions]
    .filter((requisition) => queueFor(requisition) === tab)
    .sort((a, b) => b.requestedAt.localeCompare(a.requestedAt))

  const counts = (['locked', 'justified', 'auto', 'decided'] as QueueTab[]).reduce(
    (result, queue) => {
      result[queue] = data.requisitions.filter(
        (requisition) => queueFor(requisition) === queue,
      ).length
      return result
    },
    {} as Record<QueueTab, number>,
  )

  // FR-1.16: the server counts the chosen term's flagged requisitions and their decisions.
  const [terms, setTerms] = useState<Term[]>([])
  const [termId, setTermId] = useState('')
  const [termReport, setTermReport] = useState<TermReport | null>(null)
  const [termError, setTermError] = useState('')
  const [reportVersion, setReportVersion] = useState(0)

  useEffect(() => {
    get<Term[]>('/terms')
      .then((list) => {
        setTerms(list)
        setTermId((chosen) => chosen || (list.find((term) => term.current) ?? list[0])?.termId || '')
      })
      .catch((error: unknown) => setTermError(errorMessage(error)))
  }, [])

  useEffect(() => {
    if (!termId) return
    let live = true
    get<TermReport>(`/requisitions/term-report?term=${encodeURIComponent(termId)}`)
      .then((report) => {
        if (!live) return
        setTermReport(report)
        setTermError('')
      })
      .catch((error: unknown) => {
        if (live) setTermError(errorMessage(error))
      })
    return () => {
      live = false
    }
  }, [termId, reportVersion])

  const chosenTerm = terms.find((term) => term.termId === termId)

  const reviewing = data.requisitions.find(
    (requisition) => requisition.requisitionId === reviewingId,
  )
  const reasonError =
    tried && decision === 'reject' && reason.trim().length < 10
      ? 'A rejection needs a reason of at least 10 characters.'
      : undefined

  function openReview(requisition: SeedRequisition) {
    setReviewingId(requisition.requisitionId)
    setDecision('approve')
    setReason('')
    setTried(false)
  }

  async function submitDecision() {
    if (!reviewing) return
    if (decision === 'reject' && reason.trim().length < 10) {
      setTried(true)
      return
    }

    const path = `/requisitions/${encodeURIComponent(reviewing.requisitionId)}`
    setSaving(true)
    try {
      if (decision === 'approve') await post(`${path}/approve`)
      else await post(`${path}/reject`, { reason: reason.trim() })
    } catch (error) {
      showToast('error', 'Decision not saved', errorMessage(error))
      return
    } finally {
      setSaving(false)
    }
    await reload()
    setReportVersion((version) => version + 1)
    setReviewingId(null)
    showToast(
      'success',
      `${reviewing.requisitionId} ${decision === 'approve' ? 'approved' : 'rejected'}`,
      'Decision and note recorded in the audit trail.',
    )
  }

  return (
    <>
      <PageHeader
        breadcrumbs={[
          { label: 'Central Portal', href: '/central/dashboard' },
          { label: 'Module 1 · Demand' },
          { label: 'Requisition Review' },
        ]}
        eyebrow="Module 1 · Consumption variance"
        title="Requisition review"
        description={`V = ((C_t − E) ÷ E) × 100, where E = Hbase × week ${data.term.weeksElapsed} ÷ ${data.term.weeksInTerm} · ≤ +${policy.varianceNormalPct}% auto-processed · +${policy.varianceNormalPct}% to +${policy.varianceLockPct}% needs justification · ≥ +${policy.varianceLockPct}% or no baseline is locked for review.`}
        actions={
          <Button variant="secondary" onClick={() => setPolicyOpen(true)}>
            <SlidersHorizontal className="h-[18px] w-[18px]" aria-hidden="true" />
            Policy settings
          </Button>
        }
      />

      <Card className="flex flex-col gap-4 p-5">
        <Tabs
          ariaLabel="Requisition queues"
          value={tab}
          onChange={(id) => setTab(id as QueueTab)}
          tabs={(['locked', 'justified', 'auto', 'decided'] as QueueTab[]).map((queue) => ({
            id: queue,
            label: queueLabels[queue],
            count: counts[queue],
          }))}
        />

        {rows.length === 0 ? (
          <EmptyState
            icon={ClipboardList}
            title={tab === 'locked' ? 'No locked requisitions' : 'Nothing in this queue'}
            description={
              tab === 'locked'
                ? 'Every requisition this term is within +50% of its historical baseline, or has already been decided.'
                : 'Requisitions appear here as labs submit them.'
            }
          />
        ) : (
          <TableWrap>
            <Table className="min-w-[900px]">
              <THead>
                <tr>
                  <TH>Requisition</TH>
                  <TH>Item</TH>
                  <TH>Qty</TH>
                  <TH numeric>Expected → current</TH>
                  <TH numeric>V</TH>
                  <TH>Status</TH>
                  <TH>
                    <span className="sr-only">Actions</span>
                  </TH>
                </tr>
              </THead>
              <TBody>
                {rows.map((requisition) => {
                  const queue = queueFor(requisition)
                  const status = statusFor(requisition, queue)
                  return (
                    <TR key={requisition.requisitionId}>
                      <TD>
                        <span className="flex flex-col gap-0.5">
                          <strong className="text-[13px] font-semibold">
                            {requisition.requisitionId}
                          </strong>
                          <span className="text-xs text-muted">
                            {labLabel(requisition.labId)} ·{' '}
                            {formatShortDate(requisition.requestedAt)}
                          </span>
                        </span>
                      </TD>
                      <TD>{itemNameOf(data.items, requisition.itemId)}</TD>
                      <TD className="whitespace-nowrap">
                        {requisition.quantity} {requisition.unit}
                      </TD>
                      <TD numeric>
                        {requisition.expectedVolume === null
                          ? '—'
                          : Math.round(requisition.expectedVolume * 100) / 100}{' '}
                        → {requisition.currentTermVolume}
                      </TD>
                      <TD
                        numeric
                        className={cn(
                          'font-semibold',
                          varianceColor(requisition.band),
                        )}
                      >
                        {formatVariance(requisition.variancePercent)}
                      </TD>
                      <TD>
                        <span className="flex flex-col items-start gap-1">
                          <Badge tone={status.tone}>{status.label}</Badge>
                          <span className="text-xs text-muted">{status.note}</span>
                        </span>
                      </TD>
                      <TD className="whitespace-nowrap text-right">
                        {queue === 'locked' ? (
                          <Button onClick={() => openReview(requisition)}>Review</Button>
                        ) : null}
                      </TD>
                    </TR>
                  )
                })}
              </TBody>
            </Table>
          </TableWrap>
        )}
      </Card>

      <Card className="flex flex-col gap-4 p-5">
        <div className="flex flex-wrap items-start justify-between gap-2">
          <div className="flex flex-col gap-0.5">
            <h2 className="text-base font-bold tracking-[-0.01em] text-ink">
              Term variance review
            </h2>
            <p className="text-[13px] text-muted">
              Flagged requisitions in {chosenTerm ? chosenTerm.label : 'the term'} and the Custodian
              decisions recorded against them.
            </p>
          </div>
          {terms.length > 0 ? (
            <Field label="Term" htmlFor="term-report-term" className="min-w-[220px]">
              <Select id="term-report-term" value={termId} onChange={(event) => setTermId(event.target.value)}>
                {terms.map((term) => (
                  <option key={term.termId} value={term.termId}>
                    {term.label}
                    {term.current ? ` · current (week ${data.term.weeksElapsed} of ${data.term.weeksInTerm})` : ''}
                  </option>
                ))}
              </Select>
            </Field>
          ) : null}
        </div>
        {termError ? (
          <p role="alert" className="text-[13px] text-danger">
            Could not load the term report: {termError}
          </p>
        ) : null}
        <dl className="m-0 grid grid-cols-2 gap-3 sm:grid-cols-4">
          {[
            { label: 'Flagged', value: termReport?.flagged },
            { label: 'Confirmed (approved)', value: termReport?.confirmed },
            { label: 'Rejected', value: termReport?.rejected },
            { label: 'Pending', value: termReport?.pending },
          ].map((item) => (
            <div key={item.label} className="rounded-control border border-line bg-paper p-3">
              <dt className="text-xs font-medium text-muted">{item.label}</dt>
              <dd className="m-0 mt-1 text-xl font-semibold tabular-nums text-ink">
                {item.value ?? '—'}
              </dd>
            </div>
          ))}
        </dl>
        <p className="text-xs leading-relaxed text-muted">
          Flagged means the band locked the request for review (ABNORMAL or no baseline).
          Confirmed means the Custodian approved it after review; pending ones still wait in the
          locked queue. Counted by the server from the term's requisitions; no separate tally is
          stored.
        </p>
      </Card>

      <Dialog
        open={Boolean(reviewing)}
        onClose={() => setReviewingId(null)}
        title={reviewing ? `Review ${reviewing.requisitionId}` : 'Review requisition'}
        eyebrow={
          reviewing?.band === 'NO_BASELINE'
            ? 'No baseline · manual review'
            : `Locked · V ≥ +${policy.varianceLockPct}%`
        }
        className="max-w-2xl"
        footer={
          <>
            <Button variant="secondary" onClick={() => setReviewingId(null)}>
              Cancel
            </Button>
            <Button
              variant={decision === 'reject' ? 'danger' : 'primary'}
              onClick={() => void submitDecision()}
              disabled={saving}
            >
              {decision === 'reject' ? 'Reject requisition' : 'Approve requisition'}
            </Button>
          </>
        }
      >
        {reviewing ? (
          <div className="flex flex-col gap-4">
            <div className="grid grid-cols-1 divide-y divide-line overflow-hidden rounded-control border border-line sm:grid-cols-4 sm:divide-x sm:divide-y-0">
              <div className="bg-surface p-3">
                <span className="text-xs font-medium text-muted">Historical baseline</span>
                <span className="mt-1 block text-[22px] font-semibold leading-tight text-ink">
                  {reviewing.baselineVolume > 0
                    ? `${reviewing.baselineVolume} ${reviewing.unit}`
                    : 'None'}
                </span>
              </div>
              <div className="bg-surface p-3">
                <span className="text-xs font-medium text-muted">
                  Expected at week {reviewing.weeksElapsed}
                </span>
                <span className="mt-1 block text-[22px] font-semibold leading-tight text-ink">
                  {reviewing.expectedVolume === null
                    ? '—'
                    : `${Math.round(reviewing.expectedVolume * 100) / 100} ${reviewing.unit}`}
                </span>
              </div>
              <div className="bg-surface p-3">
                <span className="text-xs font-medium text-muted">This term</span>
                <span className="mt-1 block text-[22px] font-semibold leading-tight text-ink">
                  {reviewing.currentTermVolume} {reviewing.unit}
                </span>
              </div>
              <div className={cn('p-3', varianceSurface(reviewing.band))}>
                <span className="text-xs font-medium text-muted">Variance V</span>
                <span
                  className={cn(
                    'mt-1 block text-[22px] font-semibold leading-tight',
                    varianceColor(reviewing.band),
                  )}
                >
                  {formatVariance(reviewing.variancePercent)}
                </span>
              </div>
            </div>

            <p className="text-sm leading-relaxed text-ink">
              {labLabel(reviewing.labId)} requested{' '}
              <strong>
                {reviewing.quantity} {reviewing.unit}
              </strong>{' '}
              of {itemNameOf(data.items, reviewing.itemId)}.{' '}
              {reviewing.band === 'NO_BASELINE'
                ? 'No usable historical baseline exists, so V cannot be computed. Approve the request or reject it with a reason; the item enters collect-baseline mode until a full term of data exists.'
                : `Automated approval was locked because V is at or above +${policy.varianceLockPct}%; an anomaly flag was logged in the audit trail.`}
            </p>

            <fieldset className="m-0 flex flex-col gap-2 border-0 p-0">
              <legend className="text-xs font-medium text-muted">Decision</legend>
              <div className="flex flex-wrap items-center gap-2.5">
                {(['approve', 'reject'] as Decision[]).map((value) => {
                  const selected = decision === value
                  return (
                    <button
                      key={value}
                      type="button"
                      aria-pressed={selected}
                      onClick={() => {
                        setDecision(value)
                        setTried(false)
                      }}
                      className={cn(
                        'inline-flex min-h-11 items-center rounded-control border px-4 text-sm font-semibold transition-colors',
                        selected
                          ? value === 'approve'
                            ? 'border-success bg-success-bg text-success'
                            : 'border-danger bg-danger-bg text-danger'
                          : 'border-line bg-surface text-neutral-text hover:bg-butter-soft',
                      )}
                    >
                      {value === 'approve' ? 'Approve requisition' : 'Reject requisition'}
                    </button>
                  )
                })}
              </div>
            </fieldset>

            <div className="flex flex-col gap-1.5">
              <label htmlFor="review-reason" className="text-xs font-medium text-muted">
                {decision === 'reject'
                  ? 'Reason for rejection (required)'
                  : 'Note for the audit trail (optional)'}
              </label>
              <Textarea
                id="review-reason"
                value={reason}
                onChange={(event) => setReason(event.target.value)}
                placeholder="Explain the decision for the audit trail"
                aria-invalid={Boolean(reasonError)}
                className={cn('min-h-24', reasonError && 'border-danger')}
              />
              {reasonError ? (
                <span role="alert" className="text-xs font-medium text-danger">
                  {reasonError}
                </span>
              ) : null}
            </div>
          </div>
        ) : null}
      </Dialog>

      <PolicySettingsDialog open={policyOpen} onClose={() => setPolicyOpen(false)} />
    </>
  )
}
