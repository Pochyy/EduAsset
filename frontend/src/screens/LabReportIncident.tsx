import { useState, type FormEvent } from 'react'
import { ArrowRight, Check, QrCode } from 'lucide-react'
import { Link } from 'react-router-dom'
import { useAppData } from '../context/AppDataContext'
import { useToast } from '../context/ToastContext'
import { assetSummary } from '../lib/lab'
import { usePageTitle } from '../lib/usePageTitle'
import { cn } from '../lib/utils'
import { errorMessage, post } from '../lib/api'

interface IncidentDto {
  incidentId: string
  workOrderId: string | null
  workOrderCreated: boolean
  healthState: string
}
import { Button } from '../components/ui/Button'
import { Card } from '../components/ui/Card'
import { Dialog } from '../components/ui/Dialog'
import { Field, Input, Textarea } from '../components/ui/Field'
import { PageHeader } from '../components/ui/PageHeader'
import { PhotoAttachment, type PhotoValue } from '../components/PhotoAttachment'
import { QrScannerDialog } from '../components/QrScannerDialog'

const incidentTypes = [
  { id: 'defect', label: 'Defect' },
  { id: 'jam', label: 'Jam' },
  { id: 'broken', label: 'Broken' },
] as const

type IncidentType = (typeof incidentTypes)[number]['id']

const typeLabel = (type: IncidentType) =>
  incidentTypes.find((entry) => entry.id === type)?.label ?? type

export function LabReportIncident() {
  usePageTitle('Lab · Report Incident')
  const { data, reload } = useAppData()
  const { showToast } = useToast()
  const [sending, setSending] = useState(false)

  const [asset, setAsset] = useState('')
  const [type, setType] = useState<IncidentType | ''>('')
  const [recurring, setRecurring] = useState(false)
  const [description, setDescription] = useState('')
  const [photo, setPhoto] = useState<PhotoValue | null>(null)
  const [tried, setTried] = useState(false)
  const [confirm, setConfirm] = useState(false)
  const [scannerOpen, setScannerOpen] = useState(false)

  // An asset from the user's own lab, so the example can actually be reported.
  const exampleAsset =
    data.units.find((unit) => unit.location.startsWith('WIL'))?.assetId ?? 'WS-0301'
  const normalizedAsset = asset.trim().toUpperCase()
  const knownUnit = data.units.find(
    (unit) =>
      unit.assetId.toUpperCase() === normalizedAsset &&
      unit.location.startsWith('WIL'),
  )

  const assetError =
    tried && !knownUnit
      ? normalizedAsset
        ? `${normalizedAsset} is not registered in your lab. Check the label or scan again.`
        : 'Scan or type the asset ID.'
      : undefined
  const typeError = tried && !type ? 'Choose what happened.' : undefined
  const descriptionError =
    tried && description.trim().length < 10
      ? 'Describe the problem in at least 10 characters.'
      : undefined
  const photoError = tried && !photo ? 'Attach a photo of the item’s condition.' : undefined
  const valid =
    Boolean(knownUnit) &&
    Boolean(type) &&
    description.trim().length >= 10 &&
    Boolean(photo)

  const outcome = recurring
    ? 'NEEDS_MAINTENANCE + service ticket'
    : type === 'broken'
      ? 'Inspection by staff (repair or retire)'
      : 'Logged in asset history'

  const summary = [
    { k: 'Asset', v: normalizedAsset },
    { k: 'Type', v: type ? `${typeLabel(type)}${recurring ? ' (recurring)' : ''}` : '—' },
    { k: 'Photo', v: photo?.name ?? '—' },
    { k: 'Expected outcome', v: outcome },
  ]

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setTried(true)
    if (!valid) {
      // Errors show beside their fields, which may be scrolled out of view: bring the first one up.
      const first = !knownUnit
        ? 'incident-asset'
        : !type
          ? 'incident-type'
          : description.trim().length < 10
            ? 'incident-description'
            : 'incident-photo'
      const field = document.getElementById(first)
      field?.closest('fieldset, div')?.scrollIntoView?.({ behavior: 'smooth', block: 'center' })
      field?.focus({ preventScroll: true })
      return
    }
    setConfirm(true)
  }

  async function sendReport() {
    if (!knownUnit || !type) return
    if (!photo?.file) {
      showToast('error', 'Photo missing', 'Attach the photo again before sending.')
      return
    }

    const form = new FormData()
    form.append('assetId', knownUnit.assetId)
    form.append('type', type.toUpperCase())
    form.append('recurring', String(recurring))
    form.append('description', description.trim())
    form.append('photo', photo.file)

    let saved: IncidentDto
    setSending(true)
    try {
      saved = await post<IncidentDto>('/incidents', form)
    } catch (error) {
      showToast('error', 'Report not sent', errorMessage(error))
      return
    } finally {
      setSending(false)
    }
    await reload()

    setConfirm(false)
    setAsset('')
    setType('')
    setRecurring(false)
    setDescription('')
    setPhoto(null)
    setTried(false)

    if (saved.workOrderCreated && saved.workOrderId) {
      showToast(
        'success',
        'Report submitted',
        `${knownUnit.assetId} set to ${saved.healthState}; service ticket ${saved.workOrderId} dispatched.`,
      )
    } else {
      showToast(
        'success',
        'Report submitted',
        `${saved.incidentId} logged in the history of ${knownUnit.assetId}.`,
      )
    }
  }

  return (
    <>
      <PageHeader
        breadcrumbs={[
          { label: 'WIL Lab Portal', href: '/lab/dashboard' },
          { label: 'Equipment' },
          { label: 'Report Incident' },
        ]}
        eyebrow="Module 3 · Incident reporting"
        title="Report a defect, jam or broken item"
        description="Scan the item’s QR code, describe what happened and attach a photo. Staff inspect it and decide whether to repair or retire it."
      />

      <div className="grid gap-5 xl:grid-cols-[1.4fr_1fr] xl:items-start">
        <Card className="p-5">
          <form onSubmit={submit} noValidate className="flex flex-col gap-4">
            <Field
              label="Asset ID (scan QR or type)"
              htmlFor="incident-asset"
              error={assetError}
            >
              <div className="flex gap-2">
                <Input
                  id="incident-asset"
                  value={asset}
                  onChange={(event) => setAsset(event.target.value)}
                  placeholder={`e.g. ${exampleAsset}`}
                  aria-invalid={Boolean(assetError)}
                  className={cn('font-mono', assetError && 'border-danger')}
                />
                <Button
                  type="button"
                  variant="secondary"
                  size="icon"
                  aria-label="Scan QR code with webcam"
                  onClick={() => setScannerOpen(true)}
                >
                  <QrCode className="h-5 w-5" aria-hidden="true" />
                </Button>
              </div>
            </Field>

            {knownUnit ? (
              <span className="flex items-start gap-1.5 text-xs font-medium text-success">
                <Check className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
                {assetSummary(knownUnit, data.items)}
              </span>
            ) : null}

            <fieldset id="incident-type" tabIndex={-1} className="m-0 flex flex-col gap-2 border-0 p-0 outline-none">
              <legend className="text-xs font-medium text-muted">What happened?</legend>
              <div className="flex flex-wrap items-center gap-2">
                {incidentTypes.map((incident) => {
                  const selected = type === incident.id
                  return (
                    <button
                      key={incident.id}
                      type="button"
                      aria-pressed={selected}
                      onClick={() => setType(incident.id)}
                      className={cn(
                        'inline-flex min-h-11 items-center rounded-control border px-4 text-sm font-semibold transition-colors',
                        selected
                          ? 'border-amber bg-butter-soft text-rust'
                          : 'border-line bg-surface text-neutral-text hover:bg-butter-soft',
                      )}
                    >
                      {incident.label}
                    </button>
                  )
                })}
              </div>
              {typeError ? (
                <span role="alert" className="text-xs font-medium text-danger">
                  {typeError}
                </span>
              ) : null}
            </fieldset>

            <label className="flex min-h-11 items-center gap-2.5 text-sm text-ink">
              <input
                type="checkbox"
                checked={recurring}
                onChange={(event) => setRecurring(event.target.checked)}
                className="h-5 w-5 accent-rust"
              />
              This keeps happening (recurring defect)
            </label>

            <Field
              label="Description"
              htmlFor="incident-description"
              error={descriptionError}
            >
              <Textarea
                id="incident-description"
                value={description}
                onChange={(event) => setDescription(event.target.value)}
                placeholder="e.g. Paper jams at tray 2 every 20 pages"
                aria-invalid={Boolean(descriptionError)}
                className={cn('min-h-24', descriptionError && 'border-danger')}
              />
            </Field>

            <PhotoAttachment
              id="incident-photo"
              label="Photo of the item’s condition"
              required
              value={photo}
              onChange={setPhoto}
              error={photoError}
            />

            <div className="flex flex-wrap items-center justify-end gap-2">
              <Button type="submit">Submit report</Button>
            </div>
          </form>
        </Card>

        <Card className="flex flex-col gap-3 p-5">
          <h2 className="text-base font-bold tracking-[-0.01em] text-ink">
            What happens next
          </h2>
          <ol className="m-0 flex list-decimal flex-col gap-2.5 pl-5 text-[13px] leading-relaxed text-ink">
            <li>
              A recurring defect sets the asset to <strong>NEEDS_MAINTENANCE</strong> and
              dispatches a service ticket to the campus technician.
            </li>
            <li>
              A broken item is inspected by staff. If it is repairable and BER is below 50%,
              it goes <strong>UNDER_REPAIR</strong> and returns with the same asset ID.
            </li>
            <li>
              Otherwise it is <strong>CONDEMNED / BER</strong> and replaced through a verified
              replacement.
            </li>
          </ol>
          <Link
            to="/lab/work-orders"
            className="mt-1 inline-flex min-h-11 items-center gap-1.5 self-start text-[13px] font-medium text-rust transition-colors hover:text-rust-deep"
          >
            Track work orders
            <ArrowRight className="h-4 w-4" aria-hidden="true" />
          </Link>
        </Card>
      </div>

      <Dialog
        open={confirm}
        onClose={() => setConfirm(false)}
        title="Submit this report?"
        className="max-w-lg"
        footer={
          <>
            <Button variant="secondary" onClick={() => setConfirm(false)}>
              Edit report
            </Button>
            <Button onClick={() => void sendReport()} disabled={sending}>
              {sending ? 'Sending…' : 'Submit report'}
            </Button>
          </>
        }
      >
        <dl className="m-0 divide-y divide-line-soft overflow-hidden rounded-control border border-line">
          {summary.map((row) => (
            <div
              key={row.k}
              className="flex flex-wrap items-baseline justify-between gap-2 px-4 py-2.5 odd:bg-paper"
            >
              <dt className="text-xs font-medium text-muted">{row.k}</dt>
              <dd className="m-0 text-[13px] font-medium text-ink">{row.v}</dd>
            </div>
          ))}
        </dl>
      </Dialog>

      <QrScannerDialog
        open={scannerOpen}
        onClose={() => setScannerOpen(false)}
        onScan={(value) => {
          setAsset(value)
          setTried(false)
        }}
        title="Scan the item’s QR code"
      />
    </>
  )
}
