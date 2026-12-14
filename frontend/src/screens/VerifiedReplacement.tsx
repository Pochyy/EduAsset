import { useCallback, useEffect, useState } from 'react'
import { AlertTriangle, Check, Plus, QrCode, X } from 'lucide-react'
import { useAppData } from '../context/AppDataContext'
import { useAuth } from '../context/AuthContext'
import { useToast } from '../context/ToastContext'
import { formatShortDate } from '../lib/lab'
import { ApiError, api, errorMessage, get, post, verifyCredentials } from '../lib/api'
import { usePageTitle } from '../lib/usePageTitle'
import { cn } from '../lib/utils'
import { Badge } from '../components/ui/Badge'
import { Button } from '../components/ui/Button'
import { Card } from '../components/ui/Card'
import { Field, Input, Select, Textarea } from '../components/ui/Field'
import { PageHeader } from '../components/ui/PageHeader'
import { PhotoAttachment, type PhotoValue } from '../components/PhotoAttachment'
import { QrScannerDialog } from '../components/QrScannerDialog'

/** GET /replacements (API-CONTRACT section 7, FR-3.18). */
interface ReplacementDto {
  replacementId: string
  oldAssetId: string
  newAssetId: string | null
  reason: string
  requesterName: string
  status: 'DRAFT' | 'OLD_UNIT_VERIFIED' | 'PENDING_SECOND_APPROVAL' | 'COMPLETED' | 'REJECTED'
  requestedAt: string
  oldVerifiedAt: string | null
  secondApproverId: string | null
  secondApproverName: string | null
  completedAt: string | null
  rejectedReason: string | null
}

/** GET /replacements/candidates (FR-3.19). */
interface Candidate {
  assetId: string
  deliveryRecordId: string
  deliveredOn: string
}

interface Rejection {
  id: string
  when: string
  reason: string
}

/** GET /users?role=SECOND_APPROVER: the active accounts that may confirm a replacement (FR-3.23). */
interface Approver {
  id: string
  name: string
}

const isOpen = (entry: ReplacementDto) => entry.status !== 'COMPLETED' && entry.status !== 'REJECTED'

export function VerifiedReplacement() {
  usePageTitle('Central · Verified Replacement')
  const { data, reload } = useAppData()
  const { user } = useAuth()
  const { showToast } = useToast()

  const [requests, setRequests] = useState<ReplacementDto[] | null>(null)
  const [loadError, setLoadError] = useState('')
  const [selectedId, setSelectedId] = useState('')
  const [candidates, setCandidates] = useState<Candidate[]>([])
  const [busy, setBusy] = useState(false)

  const [creating, setCreating] = useState(false)
  const [newOldId, setNewOldId] = useState('')
  const [newReason, setNewReason] = useState('')
  const [createError, setCreateError] = useState('')

  const [oldScan, setOldScan] = useState('')
  const [oldError, setOldError] = useState('')
  const [newId, setNewId] = useState('')
  const [serverRules, setServerRules] = useState<string[]>([])
  const [oldPhoto, setOldPhoto] = useState<PhotoValue | null>(null)
  const [newPhoto, setNewPhoto] = useState<PhotoValue | null>(null)
  const [secondApprovers, setSecondApprovers] = useState<Approver[]>([])
  const [approversError, setApproversError] = useState('')
  const [approverId, setApproverId] = useState('')
  const [approverPassword, setApproverPassword] = useState('')
  const [approverError, setApproverError] = useState('')
  const [rejections, setRejections] = useState<Rejection[]>([])
  const [scanTarget, setScanTarget] = useState<'old' | 'new' | null>(null)

  // Only the Property Custodian prepares and submits a replacement; the second approver confirms.
  const isCustodian = user?.role === 'CENTRAL_CUSTODIAN'

  const loadRequests = useCallback(async () => {
    try {
      const list = await get<ReplacementDto[]>('/replacements')
      setRequests(list)
      setLoadError('')
      return list
    } catch (error) {
      setLoadError(errorMessage(error))
      return null
    }
  }, [])

  useEffect(() => {
    void loadRequests()
  }, [loadRequests])

  useEffect(() => {
    if (!isCustodian) return
    let live = true
    get<Approver[]>('/users?role=SECOND_APPROVER')
      .then((list) => {
        if (!live) return
        setSecondApprovers(list)
        setApproversError('')
      })
      .catch((error) => live && setApproversError(errorMessage(error)))
    return () => {
      live = false
    }
  }, [isCustodian])

  // The open request first (newest first from the server), otherwise the latest one.
  const replacement =
    requests?.find((entry) => entry.replacementId === selectedId) ??
    requests?.find(isOpen) ??
    requests?.[0]
  const replacementId = replacement?.replacementId ?? ''

  // Start each request from what the server has recorded for it.
  useEffect(() => {
    if (!replacement) return
    setOldScan(replacement.oldAssetId)
    setOldError('')
    setNewId(replacement.newAssetId ?? '')
    setServerRules([])
    setApproverId(replacement.secondApproverId ?? '')
    setApproverPassword('')
    setApproverError('')
    // Only when another request is opened, not on every refresh of the same one.
  }, [replacementId])

  useEffect(() => {
    if (!replacementId || !isCustodian || !replacement || !isOpen(replacement)) {
      setCandidates([])
      return
    }
    let live = true
    get<Candidate[]>(`/replacements/candidates?requestId=${encodeURIComponent(replacementId)}`)
      .then((list) => live && setCandidates(list))
      .catch(() => live && setCandidates([]))
    return () => {
      live = false
    }
  }, [replacementId, isCustodian, replacement?.status])

  async function createRequest() {
    const oldId = newOldId.trim().toUpperCase()
    if (!oldId || newReason.trim().length < 5) {
      setCreateError('Enter the old unit’s asset ID and a reason of at least 5 characters.')
      return
    }
    setBusy(true)
    try {
      const created = await post<ReplacementDto>('/replacements', { oldAssetId: oldId, reason: newReason.trim() })
      await loadRequests()
      setSelectedId(created.replacementId)
      setCreating(false)
      setNewOldId('')
      setNewReason('')
      setCreateError('')
      showToast('success', 'Replacement requested', `${created.replacementId} opened for ${created.oldAssetId}.`)
    } catch (error) {
      setCreateError(errorMessage(error))
    } finally {
      setBusy(false)
    }
  }

  if (requests === null) {
    return (
      <Card className="p-5 text-[13px] text-muted">
        {loadError ? `Could not load replacements: ${loadError}` : 'Loading replacement requests…'}
      </Card>
    )
  }

  const newRequestCard = isCustodian ? (
    creating || !replacement ? (
      <Card className="flex flex-col gap-3 p-5">
        <h2 className="text-[15px] font-semibold text-ink">New replacement request</h2>
        <div className="grid gap-3 sm:grid-cols-[1fr_2fr]">
          <Field label="Old unit’s asset ID" htmlFor="replacement-request-old">
            <Input
              id="replacement-request-old"
              value={newOldId}
              onChange={(event) => setNewOldId(event.target.value)}
              placeholder="e.g. KB-0007"
              className="font-mono"
            />
          </Field>
          <Field label="Reason" htmlFor="replacement-request-reason" error={createError || undefined}>
            <Textarea
              id="replacement-request-reason"
              value={newReason}
              onChange={(event) => setNewReason(event.target.value)}
              placeholder="e.g. Broken keyboard at WIL workstation 5"
            />
          </Field>
        </div>
        <div className="flex flex-wrap justify-end gap-2">
          {replacement ? (
            <Button variant="secondary" onClick={() => setCreating(false)}>
              Cancel
            </Button>
          ) : null}
          <Button onClick={() => void createRequest()} disabled={busy}>
            Open request
          </Button>
        </div>
      </Card>
    ) : null
  ) : null

  if (!replacement) {
    return (
      <>
        <PageHeader
          breadcrumbs={[
            { label: 'Central Portal', href: '/central/dashboard' },
            { label: 'Module 3 · Units & Assets' },
            { label: 'Replacements' },
          ]}
          eyebrow="Module 3 · Verified replacement"
          title="Verified replacement"
          description="No replacement requests yet."
        />
        {newRequestCard ?? (
          <Card className="p-5 text-[13px] text-muted">No replacement requests are waiting.</Card>
        )}
      </>
    )
  }

  const oldAssetId = replacement.oldAssetId
  const requestDate = replacement.requestedAt.slice(0, 10)
  const oldUnit = data.units.find((unit) => unit.assetId === oldAssetId)
  const oldVerified = replacement.oldVerifiedAt !== null
  const phase =
    replacement.status === 'COMPLETED'
      ? 'done'
      : replacement.status === 'PENDING_SECOND_APPROVAL'
        ? 'pending'
        : replacement.status === 'REJECTED'
          ? 'rejected'
          : 'edit'

  const approverChoices = secondApprovers.filter((entry) => entry.id !== user?.id)
  const approverUser = secondApprovers.find((entry) => entry.id === approverId)
  const approver = replacement.secondApproverName ?? approverUser?.name ?? ''
  const isNamedApprover = user?.role === 'SECOND_APPROVER' && user.id === replacement.secondApproverId

  const normalizedNewId = newId.trim().toUpperCase()
  const newUnit = data.units.find((unit) => unit.assetId === normalizedNewId)

  // A preview of the server's four rules (FR-3.21) from the ledger; the server decides.
  const ruleOld =
    oldVerified &&
    Boolean(oldUnit) &&
    (oldUnit!.inventoryStatus === 'IN_USE' ||
      oldUnit!.inventoryStatus === 'RETIRED' ||
      oldUnit!.healthState === 'UNDER_REPAIR')
  const submitted = phase === 'pending' || phase === 'done'
  const ruleStock = submitted || (Boolean(newUnit) && newUnit?.inventoryStatus === 'IN_STOCK')
  const ruleIssued = submitted || (Boolean(newUnit) && !newUnit?.issuedEver)
  const ruleDate = submitted || (Boolean(newUnit) && (newUnit?.deliveryDate ?? '') > requestDate)
  const ruleDifferent = submitted || (Boolean(normalizedNewId) && normalizedNewId !== oldAssetId)
  const allValid = Boolean(newUnit) && ruleStock && ruleIssued && ruleDate && ruleDifferent
  const failed = Boolean(normalizedNewId) && !allValid && phase === 'edit'
  const missing: string[] = []
  if (!normalizedNewId) missing.push('choose the new unit')
  if (!oldVerified) missing.push('verify the old-unit scan')
  if (!oldPhoto) missing.push('attach the old unit photo')
  if (!newPhoto) missing.push('attach the new unit photo')
  if (!approverUser) missing.push('select the second approver')
  const canSubmit =
    allValid && oldVerified && oldPhoto && newPhoto && Boolean(approverUser) && phase === 'edit'

  const steps = [
    { label: 'Request raised', done: true },
    { label: 'New unit verified', done: submitted || (allValid && replacement.newAssetId === normalizedNewId) },
    { label: 'Submitted', done: submitted },
    { label: 'Second person confirmed', done: phase === 'done' },
  ]

  /** Applies a server change, then refreshes the request and the shared data (units, audit log). */
  async function refresh() {
    await Promise.all([loadRequests(), reload()])
  }

  async function verifyOld(value = oldScan) {
    const scanned = value.trim().toUpperCase()
    setBusy(true)
    try {
      await post(`/replacements/${encodeURIComponent(replacementId)}/scan-old`, { assetId: scanned })
      setOldError('')
      await loadRequests()
      showToast('success', 'Old unit verified', `${oldAssetId} matches this replacement request.`)
    } catch (error) {
      // A mismatch is logged on the server (and a retired unit's scan flagged).
      setOldError(errorMessage(error))
    } finally {
      setBusy(false)
    }
  }

  /** The failed rules' notes from a 422 REPLACEMENT_RULE_FAILED. */
  const ruleNotes = (error: unknown) =>
    error instanceof ApiError && error.code === 'REPLACEMENT_RULE_FAILED'
      ? error.fieldErrors.map((entry) => entry.message)
      : null

  /** POST verify-new. The server logs a refused unit and flags it for the audit queue. */
  async function verifyNew(): Promise<boolean> {
    try {
      await post(`/replacements/${encodeURIComponent(replacementId)}/verify-new`, { newAssetId: normalizedNewId })
      setServerRules([])
      return true
    } catch (error) {
      const notes = ruleNotes(error)
      if (!notes) throw error
      setServerRules(notes)
      setRejections((current) => [
        { id: normalizedNewId, when: `Just now · ${user?.name ?? 'Property Custodian'}`, reason: notes.join(' ') },
        ...current,
      ])
      return false
    }
  }

  async function rejectAttempt() {
    setBusy(true)
    try {
      const passed = await verifyNew()
      if (passed) {
        showToast('info', 'The server accepted this unit', `${normalizedNewId} passes all four rules; you can submit it.`)
        await loadRequests()
        return
      }
      setNewId('')
      await reload()
      showToast(
        'error',
        'Rejected attempt logged',
        `${normalizedNewId} cannot replace ${oldAssetId}. The attempt is logged and flagged in the Audit Queue.`,
      )
    } catch (error) {
      showToast('error', 'Attempt not logged', errorMessage(error))
    } finally {
      setBusy(false)
    }
  }

  async function submitForApproval() {
    if (!approverUser || !oldPhoto?.file || !newPhoto?.file) {
      showToast('error', 'Not submitted', 'Attach both photos again and choose the second approver.')
      return
    }
    setBusy(true)
    try {
      if (!(await verifyNew())) {
        await reload()
        showToast('error', 'Rejected by the server', 'The new unit failed a replacement rule; the attempt is logged.')
        return
      }
      const form = new FormData()
      form.append('oldPhoto', oldPhoto.file, oldPhoto.name)
      form.append('newPhoto', newPhoto.file, newPhoto.name)
      form.append('secondApproverId', approverUser.id)
      await post(`/replacements/${encodeURIComponent(replacementId)}/submit`, form)
      await refresh()
      showToast('info', 'Submitted for confirmation', `${approverUser.name} must confirm before the replacement completes.`)
    } catch (error) {
      showToast('error', 'Not submitted', errorMessage(error))
    } finally {
      setBusy(false)
    }
  }

  /** POST confirm as the named second approver (their session; the server checks the two-person rule). */
  async function confirm(token?: string) {
    await api('POST', `/replacements/${encodeURIComponent(replacementId)}/confirm`, undefined, { token })
    await refresh()
    showToast('success', 'Replacement complete', `${oldAssetId} → ${replacement!.newAssetId} linked and saved in the audit log.`)
  }

  /** Two-person rule at the custodian's screen: the approver signs in here to confirm. */
  async function confirmWithApproverPassword() {
    const namedId = replacement!.secondApproverId
    if (!namedId) return
    if (!approverPassword) {
      setApproverError(`${approver} must enter their password to confirm.`)
      return
    }
    setBusy(true)
    try {
      const verified = await verifyCredentials(namedId, approverPassword, 'CENTRAL')
      if (verified.id === user?.id) {
        setApproverError('The second approver must be a different person from the one who submitted.')
        return
      }
      await confirm(verified.token)
      setApproverError('')
    } catch (error) {
      setApproverError(errorMessage(error))
    } finally {
      setBusy(false)
      setApproverPassword('')
    }
  }

  async function confirmAsSignedInApprover() {
    setBusy(true)
    try {
      await confirm()
    } catch (error) {
      showToast('error', 'Not confirmed', errorMessage(error))
    } finally {
      setBusy(false)
    }
  }

  const location = oldUnit?.location ?? '—'

  return (
    <>
      <PageHeader
        breadcrumbs={[
          { label: 'Central Portal', href: '/central/dashboard' },
          { label: 'Module 3 · Units & Assets' },
          { label: 'Replacements' },
        ]}
        eyebrow="Module 3 · Verified replacement"
        title={`Replacement ${replacement.replacementId}`}
        description={`Requested by ${replacement.requesterName} on ${formatShortDate(requestDate)} · Reason: ${replacement.reason}.`}
      />

      <div className="flex flex-wrap items-end gap-3">
        <Field label="Replacement request" htmlFor="replacement-request" className="min-w-[260px]">
          <Select
            id="replacement-request"
            value={replacement.replacementId}
            onChange={(event) => setSelectedId(event.target.value)}
          >
            {requests.map((entry) => (
              <option key={entry.replacementId} value={entry.replacementId}>
                {entry.replacementId} · {entry.oldAssetId} · {entry.status}
              </option>
            ))}
          </Select>
        </Field>
        {isCustodian && !creating ? (
          <Button variant="secondary" onClick={() => setCreating(true)}>
            <Plus className="h-4 w-4" aria-hidden="true" />
            New request
          </Button>
        ) : null}
      </div>

      {creating ? newRequestCard : null}

      <ol className="m-0 flex list-none flex-wrap gap-x-6 gap-y-1 p-0">
        {steps.map((entry, index) => (
          <li key={entry.label} className="flex min-h-11 items-center gap-2 text-[13px]">
            <span
              className={cn(
                'flex h-6 w-6 items-center justify-center rounded-full border text-[11px] font-medium',
                entry.done ? 'border-success bg-success text-white' : 'border-line bg-surface text-muted',
              )}
            >
              {entry.done ? <Check className="h-3 w-3" /> : index + 1}
            </span>
            <span className={cn('font-medium', entry.done ? 'text-ink' : 'text-muted')}>{entry.label}</span>
          </li>
        ))}
      </ol>

      {phase === 'rejected' ? (
        <div className="flex items-start gap-3 rounded-control border border-danger-line bg-danger-bg p-4">
          <X className="mt-0.5 h-[18px] w-[18px] shrink-0 text-danger" aria-hidden="true" />
          <span className="text-[13px] leading-relaxed text-ink">
            <strong>{replacement.replacementId} was rejected.</strong> {replacement.rejectedReason ?? ''} Open a new
            request to replace {oldAssetId}.
          </span>
        </div>
      ) : null}

      <div className="grid gap-5 xl:grid-cols-2 xl:items-start">
        <Card className="flex flex-col gap-3 p-5">
          <div className="flex items-center justify-between gap-2">
            <span className="text-xs font-medium text-rust">Old unit</span>
            <Badge tone={phase === 'done' ? 'danger' : oldVerified ? 'success' : 'warning'}>
              {phase === 'done' ? oldUnit?.inventoryStatus ?? 'RETIRED' : oldVerified ? 'SCAN VERIFIED' : 'PENDING RETIREMENT'}
            </Badge>
          </div>
          <strong className="font-mono text-2xl text-rust">{oldAssetId}</strong>
          <span className="text-[13px] text-neutral-text">
            {oldUnit ? `${oldUnit.itemName} · ${location} · Health: ${oldUnit.healthState}` : 'Not in the ledger'}
          </span>
          <div className="flex flex-col gap-1.5">
            <div className="flex items-center justify-between gap-2">
              <label htmlFor="replacement-old" className="text-xs font-medium text-muted">
                Scan or type the old unit’s asset ID
              </label>
              <Button
                variant="ghost"
                size="icon"
                aria-label="Scan the old unit with the webcam"
                onClick={() => setScanTarget('old')}
                disabled={phase !== 'edit'}
              >
                <QrCode className="h-5 w-5" aria-hidden="true" />
              </Button>
            </div>
            <div className="flex gap-2">
              <Input
                id="replacement-old"
                value={oldScan}
                onChange={(event) => {
                  setOldScan(event.target.value)
                  setOldError('')
                }}
                placeholder={`e.g. ${oldAssetId}`}
                className="font-mono"
                disabled={phase !== 'edit'}
              />
              <Button
                variant="secondary"
                onClick={() => void verifyOld()}
                disabled={phase !== 'edit' || busy || !isCustodian}
              >
                Verify scan
              </Button>
            </div>
            {oldError ? (
              <span role="alert" className="text-xs font-medium text-danger">
                {oldError}
              </span>
            ) : null}
          </div>
          {phase === 'edit' ? (
            <PhotoAttachment
              id="replacement-old-photo"
              label="Old unit condition photo"
              required
              value={oldPhoto}
              onChange={setOldPhoto}
            />
          ) : null}
        </Card>

        <Card className="flex flex-col gap-3 p-5">
          <div className="flex items-center justify-between gap-2">
            <span className="text-xs font-medium text-rust">New unit</span>
            <Badge
              tone={
                phase === 'done' ? 'success' : !normalizedNewId ? 'neutral' : allValid ? 'success' : 'danger'
              }
            >
              {phase === 'done' ? 'IN_USE' : !normalizedNewId ? 'NOT SELECTED' : allValid ? 'VALID' : 'INVALID'}
            </Badge>
          </div>

          <div className="flex items-center justify-between gap-2">
            <label htmlFor="replacement-new" className="text-xs font-medium text-muted">
              Scan or type the new unit’s asset ID
            </label>
            <Button
              variant="ghost"
              size="icon"
              aria-label="Scan the new unit with the webcam"
              onClick={() => setScanTarget('new')}
              disabled={phase !== 'edit'}
            >
              <QrCode className="h-5 w-5" aria-hidden="true" />
            </Button>
          </div>
          <div className="flex gap-2">
            <Input
              id="replacement-new"
              value={newId}
              onChange={(event) => {
                setNewId(event.target.value)
                setServerRules([])
              }}
              placeholder="e.g. KB-0152"
              className="font-mono"
              disabled={phase !== 'edit'}
            />
          </div>

          {phase === 'edit' ? (
            <div className="flex flex-col gap-1.5">
              <span className="text-xs font-medium text-muted">Candidates · IN_STOCK, never issued</span>
              <div className="flex flex-wrap gap-2">
                {candidates.map((candidate) => {
                  const selected = candidate.assetId === normalizedNewId
                  return (
                    <button
                      key={candidate.assetId}
                      type="button"
                      onClick={() => {
                        setNewId(candidate.assetId)
                        setServerRules([])
                      }}
                      className={cn(
                        'flex min-h-11 flex-col items-start gap-0.5 rounded-control border px-3 py-1.5 text-left font-mono text-[13px] font-semibold text-ink transition-colors',
                        selected ? 'border-2 border-amber bg-butter-soft' : 'border-line bg-surface hover:bg-butter-soft',
                      )}
                    >
                      <strong>{candidate.assetId}</strong>
                      <span className="font-sans text-[11px] font-normal text-muted">
                        {candidate.deliveryRecordId} · {formatShortDate(candidate.deliveredOn)}
                      </span>
                    </button>
                  )
                })}
                {candidates.length === 0 ? (
                  <span className="text-[13px] text-muted">No unit qualifies yet.</span>
                ) : null}
              </div>
            </div>
          ) : null}

          <span className="text-[13px] text-neutral-text">
            {!normalizedNewId
              ? 'The QR code only identifies the unit; the ledger decides whether it is valid.'
              : newUnit
                ? `${newUnit.assetId} · ${newUnit.inventoryStatus} · ${newUnit.deliveryRecordId} (${formatShortDate(newUnit.deliveryDate)})`
                : 'No unit with this ID exists in the ledger.'}
          </span>

          {phase === 'edit' ? (
            <PhotoAttachment
              id="replacement-new-photo"
              label="New unit condition photo"
              required
              value={newPhoto}
              onChange={setNewPhoto}
            />
          ) : null}
        </Card>
      </div>

      <div className="grid gap-5 xl:grid-cols-2 xl:items-start">
        <Card className="flex flex-col gap-3 p-5">
          <h2 className="text-[15px] font-semibold text-ink">Validation rules</h2>
          <ul className="m-0 flex list-none flex-col gap-3 p-0">
            {[
              {
                ok: ruleOld || submitted,
                text: 'Old unit set to RETIRED (or sent to repair)',
                note: !oldVerified
                  ? `Scan ${oldAssetId} to verify the old unit`
                  : oldUnit?.healthState === 'UNDER_REPAIR'
                    ? `${oldAssetId} stays UNDER_REPAIR`
                    : `${oldAssetId} scanned: it is RETIRED when the replacement completes`,
              },
              {
                ok: ruleStock && ruleIssued,
                text: 'New unit is IN_STOCK with no issue or usage history',
                note: submitted
                  ? 'Never issued'
                  : !normalizedNewId
                    ? 'Scan or pick a unit'
                    : !newUnit
                      ? `${normalizedNewId} is not in the ledger`
                      : newUnit.inventoryStatus !== 'IN_STOCK'
                        ? `${newUnit.assetId} was previously issued (${newUnit.inventoryStatus})`
                        : newUnit.issuedEver
                          ? `${newUnit.assetId} has an issuance history`
                          : 'Never issued',
              },
              {
                ok: ruleDate,
                text: `Delivery record dated after the request (${requestDate})`,
                note: !newUnit
                  ? '—'
                  : `${newUnit.deliveryRecordId} received ${formatShortDate(newUnit.deliveryDate)}${ruleDate ? '' : ' (before the request)'}`,
              },
              {
                ok: ruleDifferent,
                text: 'New asset ID differs from the old ID',
                note: !normalizedNewId
                  ? '—'
                  : ruleDifferent
                    ? `${normalizedNewId} ≠ ${oldAssetId}`
                    : 'Same unit as the old one',
              },
            ].map((rule) => (
              <li key={rule.text} className="flex items-start gap-2.5">
                <span
                  className={cn(
                    'flex h-[22px] w-[22px] shrink-0 items-center justify-center rounded-full text-[12px] font-semibold',
                    rule.ok
                      ? 'bg-success text-white'
                      : !normalizedNewId && !rule.text.startsWith('Old')
                        ? 'bg-neutral-bg text-neutral-text'
                        : 'bg-danger text-white',
                  )}
                >
                  {rule.ok ? (
                    <Check className="h-3 w-3" />
                  ) : !normalizedNewId && !rule.text.startsWith('Old') ? (
                    '•'
                  ) : (
                    <X className="h-3 w-3" />
                  )}
                </span>
                <span className="flex flex-col gap-0.5">
                  <span className="text-sm font-semibold text-ink">{rule.text}</span>
                  <span className={cn('text-xs', rule.ok || !normalizedNewId ? 'text-muted' : 'text-danger')}>
                    {rule.note}
                  </span>
                </span>
              </li>
            ))}
          </ul>
          {serverRules.length > 0 ? (
            <div role="alert" className="rounded-control border border-danger-line bg-danger-bg p-3 text-[13px] text-ink">
              <strong>The server refused this unit:</strong> {serverRules.join(' ')}
            </div>
          ) : null}
        </Card>

        <Card className="flex flex-col gap-3 p-5">
          <h2 className="text-[15px] font-semibold text-ink">Evidence &amp; two-person verification</h2>
          <div className="flex flex-col gap-1.5">
            <label htmlFor="replacement-approver" className="text-xs font-medium text-muted">
              Second approver (required)
            </label>
            <Select
              id="replacement-approver"
              value={approverId}
              onChange={(event) => setApproverId(event.target.value)}
              disabled={phase !== 'edit'}
            >
              <option value="">Select inventory staff…</option>
              {approverChoices.map((entry) => (
                <option key={entry.id} value={entry.id}>
                  {entry.name}
                </option>
              ))}
            </Select>
            <span className="text-xs leading-relaxed text-muted">
              {approversError
                ? `Could not load the approvers: ${approversError}`
                : 'Must be a different person. They confirm by entering their own password.'}
            </span>
          </div>

          {phase === 'edit' && missing.length > 0 && !failed ? (
            <div className="flex items-start gap-3 rounded-control border border-warning-line bg-warning-bg p-4">
              <AlertTriangle className="mt-0.5 h-[18px] w-[18px] shrink-0 text-warning" aria-hidden="true" />
              <span className="text-[13px] leading-relaxed text-ink">To submit: {missing.join(', ')}.</span>
            </div>
          ) : null}

          {failed ? (
            <div className="flex items-start gap-3 rounded-control border border-danger-line bg-danger-bg p-4">
              <X className="mt-0.5 h-[18px] w-[18px] shrink-0 text-danger" aria-hidden="true" />
              <span className="text-[13px] leading-relaxed text-ink">
                This unit cannot be used as a replacement. Logging the attempt records it on the server and
                adds a flag to the Audit Queue.
              </span>
            </div>
          ) : null}

          {phase === 'pending' && isCustodian ? (
            <div className="flex flex-col gap-2 rounded-control border border-butter-line bg-butter-soft p-4">
              <strong className="text-sm font-semibold text-ink">Waiting for {approver} to confirm</strong>
              <span className="text-[13px] text-ink">
                {approver} checks both units and photos, then enters their own password here.
              </span>
              <Field
                label={`${approver}’s password`}
                htmlFor="replacement-approver-password"
                error={approverError || undefined}
              >
                <Input
                  id="replacement-approver-password"
                  type="password"
                  autoComplete="off"
                  value={approverPassword}
                  onChange={(event) => {
                    setApproverPassword(event.target.value)
                    setApproverError('')
                  }}
                />
              </Field>
              <Button className="self-start" onClick={() => void confirmWithApproverPassword()} disabled={busy}>
                {busy ? 'Checking…' : `Confirm as ${approver}`}
              </Button>
            </div>
          ) : null}

          {phase === 'pending' && isNamedApprover ? (
            <div className="flex flex-col gap-2 rounded-control border border-butter-line bg-butter-soft p-4">
              <strong className="text-sm font-semibold text-ink">You are the named second approver</strong>
              <span className="text-[13px] text-ink">
                Check both units and the photos, then confirm. {oldAssetId} is retired and{' '}
                {replacement.newAssetId} goes into use at {location}.
              </span>
              <Button className="self-start" onClick={() => void confirmAsSignedInApprover()} disabled={busy}>
                Confirm replacement
              </Button>
            </div>
          ) : null}

          {phase === 'done' ? (
            <div className="flex items-start gap-3 rounded-control border border-success-line bg-success-bg p-4">
              <Check className="mt-0.5 h-4 w-4 shrink-0 text-success" aria-hidden="true" />
              <span className="text-[13px] leading-relaxed text-ink">
                <strong>Replacement complete.</strong> {oldAssetId} is {oldUnit?.inventoryStatus ?? 'RETIRED'},{' '}
                {replacement.newAssetId} is IN_USE at {location}. The old → new link, verifier and time are saved
                in the audit log.
              </span>
            </div>
          ) : null}

          {!isCustodian && !isNamedApprover ? (
            <div className="rounded-control border border-line bg-paper p-4 text-[13px] leading-relaxed text-ink">
              The Property Custodian prepares and submits each replacement. As second approver, you confirm it
              at their screen by entering your own password, or here when you are the named approver.
            </div>
          ) : null}

          <div className={cn('flex flex-wrap items-center justify-end gap-2', (!isCustodian || phase !== 'edit') && 'hidden')}>
            {failed ? (
              <Button variant="danger" onClick={() => void rejectAttempt()} disabled={busy || !oldVerified}>
                Log rejected attempt
              </Button>
            ) : null}
            {canSubmit ? (
              <Button onClick={() => void submitForApproval()} disabled={busy}>
                Submit for second approval
              </Button>
            ) : null}
            {!canSubmit && !failed ? <Button disabled>Submit for second approval</Button> : null}
          </div>
          {failed && !oldVerified && isCustodian ? (
            <span className="text-right text-xs text-muted">Verify the old-unit scan first.</span>
          ) : null}
        </Card>
      </div>

      {rejections.length > 0 ? (
        <Card className="flex flex-col gap-2 p-5">
          <h2 className="text-[15px] font-semibold text-ink">Rejected attempts (logged)</h2>
          {rejections.map((rejection) => (
            <div
              key={`${rejection.id}-${rejection.when}-${rejection.reason}`}
              className="flex flex-wrap items-center gap-2 rounded-control border border-line-soft px-3.5 py-2.5 text-[13px]"
            >
              <strong className="font-mono">{rejection.id}</strong>
              <span className="text-muted">{rejection.when}</span>
              <span className="text-danger">{rejection.reason}</span>
            </div>
          ))}
          <span className="text-xs text-muted">
            Each rejection is recorded in the audit history and routed to the Audit Queue.
          </span>
        </Card>
      ) : null}

      <QrScannerDialog
        open={scanTarget !== null}
        onClose={() => setScanTarget(null)}
        onScan={(value) => {
          if (scanTarget === 'old') {
            setOldScan(value)
            void verifyOld(value)
          } else {
            setNewId(value)
            setServerRules([])
          }
        }}
        title={scanTarget === 'old' ? 'Scan the old unit' : 'Scan the new unit'}
      />
    </>
  )
}
