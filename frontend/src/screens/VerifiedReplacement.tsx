import { useState } from 'react'
import { AlertTriangle, Check, QrCode, X } from 'lucide-react'
import { useAppData } from '../context/AppDataContext'
import { useAuth } from '../context/AuthContext'
import { useToast } from '../context/ToastContext'
import { formatShortDate } from '../lib/lab'
import { errorMessage, verifyCredentials } from '../lib/api'
import { seed } from '../data/seed'
import { usePageTitle } from '../lib/usePageTitle'
import { cn } from '../lib/utils'
import type { SeedAuditFlag } from '../types'
import { Badge } from '../components/ui/Badge'
import { Button } from '../components/ui/Button'
import { Card } from '../components/ui/Card'
import { Field, Input, Select } from '../components/ui/Field'
import { PageHeader } from '../components/ui/PageHeader'
import { PhotoAttachment, type PhotoValue } from '../components/PhotoAttachment'
import { QrScannerDialog } from '../components/QrScannerDialog'

interface Rejection {
  id: string
  when: string
  reason: string
}

/** Accounts that may confirm a replacement (SECOND_APPROVER, API-CONTRACT section 1). */
const secondApprovers = seed.users.filter((entry) => entry.role === 'SECOND_APPROVER')

export function VerifiedReplacement() {
  usePageTitle('Central · Verified Replacement')
  const { data, dispatch } = useAppData()
  const { user } = useAuth()
  const { showToast } = useToast()

  const replacement =
    data.replacements.find((entry) => entry.replacementId === 'RR-0043') ??
    data.replacements[0]
  const oldAssetId = replacement?.oldAssetId ?? 'KB-0007'
  const requestDate = replacement?.requestedAt.slice(0, 10) ?? '2026-11-17'

  const [oldScan, setOldScan] = useState(oldAssetId)
  const [oldVerified, setOldVerified] = useState(true)
  const [oldError, setOldError] = useState('')
  const [newId, setNewId] = useState(replacement?.newAssetId ?? '')
  const [oldPhoto, setOldPhoto] = useState<PhotoValue | null>(null)
  const [newPhoto, setNewPhoto] = useState<PhotoValue | null>(null)
  // The chosen second approver's user ID; their name is stored on the replacement.
  const [approverId, setApproverId] = useState(
    secondApprovers.find((entry) => entry.name === replacement?.verifier)?.id ?? '',
  )
  const [approverPassword, setApproverPassword] = useState('')
  const [approverError, setApproverError] = useState('')
  const [confirming, setConfirming] = useState(false)
  const [phase, setPhase] = useState<'edit' | 'pending' | 'done'>(
    replacement?.status === 'COMPLETED'
      ? 'done'
      : replacement?.status === 'PENDING_SECOND_APPROVAL'
        ? 'pending'
        : 'edit',
  )
  const [rejections, setRejections] = useState<Rejection[]>([])
  const [scanTarget, setScanTarget] = useState<'old' | 'new' | null>(null)

  const approverChoices = secondApprovers.filter((entry) => entry.id !== user?.id)
  const approverUser = secondApprovers.find((entry) => entry.id === approverId)
  const approver = approverUser?.name ?? ''
  // Only the Property Custodian prepares and submits a replacement; the second approver confirms.
  const isCustodian = user?.role === 'CENTRAL_CUSTODIAN'

  const oldUnit = data.units.find((unit) => unit.assetId === oldAssetId)
  if (!oldUnit) return null

  const normalizedNewId = newId.trim().toUpperCase()
  const newUnit = data.units.find((unit) => unit.assetId === normalizedNewId)
  // Same item as the old unit, IN_STOCK, never issued, delivered after the request (contract rule).
  const candidates = data.units.filter(
    (unit) =>
      unit.itemId === oldUnit.itemId &&
      unit.assetId !== oldAssetId &&
      unit.inventoryStatus === 'IN_STOCK' &&
      !unit.issuedEver &&
      unit.deliveryDate > requestDate,
  )

  const ruleOld =
    oldVerified &&
    (oldUnit.inventoryStatus === 'RETIRED' || oldUnit.healthState === 'UNDER_REPAIR')
  const submitted = phase !== 'edit'
  const ruleStock =
    submitted || (Boolean(newUnit) && newUnit?.inventoryStatus === 'IN_STOCK')
  const ruleIssued = submitted || (Boolean(newUnit) && !newUnit?.issuedEver)
  const ruleDate =
    submitted || (Boolean(newUnit) && (newUnit?.deliveryDate ?? '') > requestDate)
  const ruleDifferent =
    submitted || (Boolean(normalizedNewId) && normalizedNewId !== oldAssetId)
  const allValid =
    Boolean(newUnit) && ruleStock && ruleIssued && ruleDate && ruleDifferent
  const failed = Boolean(normalizedNewId) && !allValid && phase === 'edit'
  const missing: string[] = []
  if (!normalizedNewId) missing.push('choose the new unit')
  if (!oldVerified) missing.push('verify the old-unit scan')
  if (!oldPhoto) missing.push('attach the old unit photo')
  if (!newPhoto) missing.push('attach the new unit photo')
  if (!approver) missing.push('select the second approver')
  const canSubmit =
    allValid && oldVerified && oldPhoto && newPhoto && Boolean(approver) && phase === 'edit'

  const steps = [
    { label: 'Request raised', done: true },
    { label: 'New unit verified', done: allValid },
    { label: 'Submitted', done: phase !== 'edit' },
    { label: 'Second person confirmed', done: phase === 'done' },
  ]

  function verifyOld(value = oldScan) {
    const scanned = value.trim().toUpperCase()
    const ok = scanned === oldAssetId
    setOldVerified(ok)
    setOldError(ok ? '' : `That is not the unit being replaced. Scan ${oldAssetId}.`)
    if (ok) {
      showToast('success', 'Old unit verified', `${oldAssetId} matches this replacement request.`)
    }
  }

  function rejectAttempt() {
    // Name the first rule that failed, in the contract's order.
    const reason =
      normalizedNewId === oldAssetId
        ? 'Same asset ID as the old unit'
        : !newUnit
          ? 'Not a valid replacement candidate (not in the ledger)'
          : newUnit.inventoryStatus !== 'IN_STOCK' || newUnit.issuedEver
            ? 'Previously issued unit'
            : !ruleDate
              ? 'Delivery record predates the request'
              : 'Not a valid replacement candidate'

    const flag: SeedAuditFlag = {
      // No replacement endpoint yet: the flag lives in this browser (see SeedAuditFlag.localOnly).
      id: `local-${crypto.randomUUID().slice(0, 8)}`,
      localOnly: true,
      type: 'REJECTED_REPLACEMENT',
      severity: 'HIGH',
      title: `Replacement rejected: ${normalizedNewId || 'unknown unit'}`,
      entityId: normalizedNewId || oldAssetId,
      meta: `${normalizedNewId || '—'} · ${new Date().toLocaleDateString('en-US', { month: 'short', day: 'numeric' })} · ${user?.name ?? 'Property Custodian'}`,
      detail: `${normalizedNewId || 'The selected unit'} was offered as the new unit for ${oldAssetId}. ${reason}. The act was logged for audit.`,
      reviewed: false,
      reviewNote: null,
      reviewedBy: null,
      reviewedAt: null,
    }

    dispatch({ type: 'audit/add', flag })
    setRejections((current) => [
      {
        id: normalizedNewId || 'Unknown',
        when: `Just now · ${user?.name ?? 'Property Custodian'}`,
        reason,
      },
      ...current,
    ])
    setNewId('')
    showToast(
      'error',
      'Rejected attempt logged',
      `${normalizedNewId || 'The unit'} cannot replace ${oldAssetId}. The attempt is logged in the Audit Queue.`,
    )
  }

  function submitForApproval() {
    const id = replacement?.replacementId ?? 'RR-0043'
    dispatch({
      type: 'replacement/update',
      id,
      patch: {
        status: 'PENDING_SECOND_APPROVAL',
        newAssetId: normalizedNewId,
        verifier: approver,
        oldPhotoName: oldPhoto?.name ?? null,
        newPhotoName: newPhoto?.name ?? null,
      },
    })
    dispatch({
      type: 'audit/log',
      entry: {
        id: crypto.randomUUID(),
        at: new Date().toISOString(),
        actor: user?.name ?? 'Property Custodian',
        actorId: user?.id ?? 'demo-user',
        account: user?.email ?? 'demo@eduasset.local',
        action: 'REPLACEMENT_SUBMITTED',
        entityType: 'REPLACEMENT',
        entityId: id,
        detail: `${oldAssetId} → ${normalizedNewId} submitted for second approval by ${approver}; old photo ${oldPhoto?.name ?? 'none'}, new photo ${newPhoto?.name ?? 'none'}.`,
      },
    })
    setPhase('pending')
    showToast(
      'info',
      'Submitted for confirmation',
      `${approver} must confirm before the replacement completes.`,
    )
  }

  /** Two-person rule: the second approver signs in at this screen to confirm. */
  async function confirmWithApproverPassword() {
    if (!approverUser) return
    if (!approverPassword) {
      setApproverError(`${approver} must enter their password to confirm.`)
      return
    }
    setConfirming(true)
    try {
      const verified = await verifyCredentials(approverUser.email, approverPassword, 'CENTRAL')
      if (verified.id === user?.id) {
        setApproverError('The second approver must be a different person from the one who submitted.')
        return
      }
      if (verified.role !== 'SECOND_APPROVER') {
        setApproverError('Only inventory staff with the second-approver role can confirm a replacement.')
        return
      }
      if (verified.id !== approverUser.id) {
        setApproverError(`These are not ${approver}’s credentials.`)
        return
      }
    } catch (error) {
      setApproverError(errorMessage(error))
      return
    } finally {
      setConfirming(false)
      setApproverPassword('')
    }
    setApproverError('')
    confirmAsApprover()
  }

  function confirmAsApprover() {
    const id = replacement?.replacementId ?? 'RR-0043'
    const completedAt = new Date().toISOString()
    dispatch({
      type: 'unit/patch',
      id: oldAssetId,
      patch:
        oldUnit!.healthState === 'UNDER_REPAIR'
          ? { healthState: 'UNDER_REPAIR' }
          : { inventoryStatus: 'RETIRED', healthState: 'CONDEMNED_BER' },
    })
    dispatch({
      type: 'unit/patch',
      id: normalizedNewId,
      patch: {
        inventoryStatus: 'IN_USE',
        healthState: 'OPERATIONAL',
        location: oldUnit!.location,
        issuedEver: true,
      },
    })
    dispatch({
      type: 'replacement/update',
      id,
      patch: {
        status: 'COMPLETED',
        newAssetId: normalizedNewId,
        completedAt,
        verifier: approver,
      },
    })
    dispatch({
      type: 'audit/log',
      entry: {
        id: crypto.randomUUID(),
        at: completedAt,
        actor: user?.name ?? 'Property Custodian',
        actorId: user?.id ?? 'demo-user',
        account: user?.email ?? 'demo@eduasset.local',
        action: 'REPLACEMENT_COMPLETED',
        entityType: 'REPLACEMENT',
        entityId: id,
        detail: `${oldAssetId} replaced by ${normalizedNewId}; verifier ${approver}; completed at ${completedAt}.`,
      },
    })
    setPhase('done')
    showToast(
      'success',
      'Replacement complete',
      `${oldAssetId} → ${normalizedNewId} linked and saved in the audit log.`,
    )
  }

  return (
    <>
      <PageHeader
        breadcrumbs={[
          { label: 'Central Portal', href: '/central/dashboard' },
          { label: 'Module 3 · Units & Assets' },
          { label: 'Replacements' },
        ]}
        eyebrow="Module 3 · Verified replacement"
        title={`Replacement ${replacement?.replacementId ?? 'RR-0043'}`}
        description={`Requested by ${replacement?.requester ?? 'WIL Lab Assistant'} on ${formatShortDate(
          replacement?.requestedAt ?? requestDate,
        )} · Reason: ${replacement?.reason ?? 'Broken keyboard at WIL workstation 5'}.`}
      />

      <ol className="m-0 flex list-none flex-wrap gap-x-6 gap-y-1 p-0">
        {steps.map((entry, index) => (
          <li key={entry.label} className="flex min-h-11 items-center gap-2 text-[13px]">
            <span
              className={cn(
                'flex h-6 w-6 items-center justify-center rounded-full border text-[11px] font-medium',
                entry.done
                  ? 'border-success bg-success text-white'
                  : 'border-line bg-surface text-muted',
              )}
            >
              {entry.done ? <Check className="h-3 w-3" /> : index + 1}
            </span>
            <span className={cn('font-medium', entry.done ? 'text-ink' : 'text-muted')}>
              {entry.label}
            </span>
          </li>
        ))}
      </ol>

      <div className="grid gap-5 xl:grid-cols-2 xl:items-start">
        <Card className="flex flex-col gap-3 p-5">
          <div className="flex items-center justify-between gap-2">
            <span className="text-xs font-medium text-rust">Old unit</span>
            <Badge tone={phase === 'done' ? 'danger' : 'warning'}>
              {phase === 'done' ? 'RETIRED' : 'PENDING RETIREMENT'}
            </Badge>
          </div>
          <strong className="font-mono text-2xl text-rust">{oldUnit.assetId}</strong>
          <span className="text-[13px] text-neutral-text">
            {oldUnit.itemName} · {oldUnit.location} · Health: {oldUnit.healthState} (not
            repairable)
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
                  setOldVerified(false)
                  setOldError('')
                }}
                placeholder={`e.g. ${oldAssetId}`}
                className="font-mono"
              />
              <Button variant="secondary" onClick={() => verifyOld()}>
                Verify scan
              </Button>
            </div>
            {oldError ? (
              <span role="alert" className="text-xs font-medium text-danger">
                {oldError}
              </span>
            ) : null}
          </div>
          <PhotoAttachment
            id="replacement-old-photo"
            label="Old unit condition photo"
            required
            value={oldPhoto}
            onChange={setOldPhoto}
          />
        </Card>

        <Card className="flex flex-col gap-3 p-5">
          <div className="flex items-center justify-between gap-2">
            <span className="text-xs font-medium text-rust">New unit</span>
            <Badge
              tone={
                phase === 'done'
                  ? 'success'
                  : !normalizedNewId
                    ? 'neutral'
                    : allValid
                      ? 'success'
                      : 'danger'
              }
            >
              {phase === 'done'
                ? 'IN_USE'
                : !normalizedNewId
                  ? 'NOT SELECTED'
                  : allValid
                    ? 'VALID'
                    : 'INVALID'}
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
                if (phase !== 'edit') setPhase('edit')
              }}
              placeholder="e.g. KB-0152"
              className="font-mono"
            />
          </div>

          <div className="flex flex-col gap-1.5">
            <span className="text-xs font-medium text-muted">
              Candidates · IN_STOCK, never issued
            </span>
            <div className="flex flex-wrap gap-2">
              {candidates.map((candidate) => {
                const selected = candidate.assetId === normalizedNewId
                return (
                  <button
                    key={candidate.assetId}
                    type="button"
                    onClick={() => {
                      setNewId(candidate.assetId)
                      if (phase !== 'edit') setPhase('edit')
                    }}
                    className={cn(
                      'flex min-h-11 flex-col items-start gap-0.5 rounded-control border px-3 py-1.5 text-left font-mono text-[13px] font-semibold text-ink transition-colors',
                      selected
                        ? 'border-2 border-amber bg-butter-soft'
                        : 'border-line bg-surface hover:bg-butter-soft',
                    )}
                  >
                    <strong>{candidate.assetId}</strong>
                    <span className="font-sans text-[11px] font-normal text-muted">
                      {candidate.deliveryRecordId} · {formatShortDate(candidate.deliveryDate)}
                    </span>
                  </button>
                )
              })}
            </div>
          </div>

          <span className="text-[13px] text-neutral-text">
            {!normalizedNewId
              ? 'The QR code only identifies the unit; the ledger decides whether it is valid.'
              : newUnit
                ? `${newUnit.assetId} · ${newUnit.inventoryStatus} · ${newUnit.deliveryRecordId} (${formatShortDate(newUnit.deliveryDate)})`
                : 'No unit with this ID exists in the ledger.'}
          </span>

          <PhotoAttachment
            id="replacement-new-photo"
            label="New unit condition photo"
            required
            value={newPhoto}
            onChange={setNewPhoto}
          />
        </Card>
      </div>

      <div className="grid gap-5 xl:grid-cols-2 xl:items-start">
        <Card className="flex flex-col gap-3 p-5">
          <h2 className="text-[15px] font-semibold text-ink">Validation rules</h2>
          <ul className="m-0 flex list-none flex-col gap-3 p-0">
            {[
              {
                ok: ruleOld,
                text: 'Old unit set to RETIRED (or sent to repair)',
                note: oldVerified
                  ? oldUnit.healthState === 'UNDER_REPAIR'
                    ? `${oldAssetId} stays UNDER_REPAIR`
                    : `${oldAssetId} inspected: not repairable → RETIRED`
                  : `Scan ${oldAssetId} to verify the old unit`,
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
                  <span
                    className={cn(
                      'text-xs',
                      rule.ok || !normalizedNewId ? 'text-muted' : 'text-danger',
                    )}
                  >
                    {rule.note}
                  </span>
                </span>
              </li>
            ))}
          </ul>
        </Card>

        <Card className="flex flex-col gap-3 p-5">
          <h2 className="text-[15px] font-semibold text-ink">
            Evidence &amp; two-person verification
          </h2>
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
                  {entry.name} · {entry.email}
                </option>
              ))}
            </Select>
            <span className="text-xs leading-relaxed text-muted">
              Must be a different person. They confirm by entering their own password.
            </span>
          </div>

          {missing.length > 0 && !failed ? (
            <div className="flex items-start gap-3 rounded-control border border-warning-line bg-warning-bg p-4">
              <AlertTriangle className="mt-0.5 h-[18px] w-[18px] shrink-0 text-warning" aria-hidden="true" />
              <span className="text-[13px] leading-relaxed text-ink">
                To submit: {missing.join(', ')}.
              </span>
            </div>
          ) : null}

          {failed ? (
            <div className="flex items-start gap-3 rounded-control border border-danger-line bg-danger-bg p-4">
              <X className="mt-0.5 h-[18px] w-[18px] shrink-0 text-danger" aria-hidden="true" />
              <span className="text-[13px] leading-relaxed text-ink">
                This unit cannot be used as a replacement. Submitting logs a rejected attempt and
                adds a flag to the Audit Queue.
              </span>
            </div>
          ) : null}

          {phase === 'pending' ? (
            <div className="flex flex-col gap-2 rounded-control border border-butter-line bg-butter-soft p-4">
              <strong className="text-sm font-semibold text-ink">
                Waiting for {approver} to confirm
              </strong>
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
              <Button
                className="self-start"
                onClick={() => void confirmWithApproverPassword()}
                disabled={confirming}
              >
                {confirming ? 'Checking…' : `Confirm as ${approver}`}
              </Button>
            </div>
          ) : null}

          {phase === 'done' ? (
            <div className="flex items-start gap-3 rounded-control border border-success-line bg-success-bg p-4">
              <Check className="mt-0.5 h-4 w-4 shrink-0 text-success" aria-hidden="true" />
              <span className="text-[13px] leading-relaxed text-ink">
                <strong>Replacement complete.</strong> {oldAssetId} is RETIRED,{' '}
                {normalizedNewId} is IN_USE at {oldUnit.location}. The old → new link,
                verifier and time are saved in the audit log.
              </span>
            </div>
          ) : null}

          {!isCustodian ? (
            <div className="rounded-control border border-line bg-paper p-4 text-[13px] leading-relaxed text-ink">
              The Property Custodian prepares and submits each replacement. As second approver,
              you confirm it at their screen by entering your own password.
            </div>
          ) : null}

          <div className={cn('flex flex-wrap items-center justify-end gap-2', !isCustodian && 'hidden')}>
            {failed ? (
              <Button variant="danger" onClick={rejectAttempt}>
                Log rejected attempt
              </Button>
            ) : null}
            {canSubmit ? (
              <Button onClick={submitForApproval}>Submit for second approval</Button>
            ) : null}
            {phase === 'edit' && !canSubmit && !failed ? (
              <Button disabled>Submit for second approval</Button>
            ) : null}
          </div>
        </Card>
      </div>

      {rejections.length > 0 ? (
        <Card className="flex flex-col gap-2 p-5">
          <h2 className="text-[15px] font-semibold text-ink">Rejected attempts (logged)</h2>
          {rejections.map((rejection) => (
            <div
              key={`${rejection.id}-${rejection.when}`}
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
            verifyOld(value)
          } else {
            setNewId(value)
            if (phase !== 'edit') setPhase('edit')
          }
        }}
        title={scanTarget === 'old' ? 'Scan the old unit' : 'Scan the new unit'}
      />
    </>
  )
}
