import { useCallback, useEffect, useState } from 'react'
import { Boxes, Search } from 'lucide-react'
import { Link } from 'react-router-dom'
import { useAppData } from '../context/AppDataContext'
import { useAuth } from '../context/AuthContext'
import { useToast } from '../context/ToastContext'
import {
  activeUnitForSlot,
  healthStatus,
  consumableUnits,
  machineUnits,
  peripheralUnits,
  inventoryStatus,
  itemNameOf,
  shortLocation,
  slotNameFor,
  slotsForMachine,
} from '../lib/lab'
import { usePageTitle } from '../lib/usePageTitle'
import { errorMessage, get, post } from '../lib/api'
import type { SeedUnit } from '../types'
import type { BadgeTone } from '../components/ui/Badge'
import { Badge } from '../components/ui/Badge'
import { Button } from '../components/ui/Button'
import { Card } from '../components/ui/Card'
import { Dialog } from '../components/ui/Dialog'
import { EmptyState } from '../components/ui/EmptyState'
import { Field, Input } from '../components/ui/Field'
import { PageHeader } from '../components/ui/PageHeader'
import { Table, TableWrap, TBody, TD, TH, THead, TR } from '../components/ui/Table'
import { Tabs } from '../components/ui/Tabs'

type InventoryTab = 'machines' | 'consumables' | 'peripherals' | 'lots'

interface InventoryRow {
  id: string
  item: string
  location: string
  extra: string
  extraLines?: string[]
  status: string
  tone: BadgeTone
  partial?: boolean
  lotId?: string
  qtyOnHand?: number
}

const columnFourLabel: Record<InventoryTab, string> = {
  machines: 'Installed consumables',
  consumables: 'Installed on / location',
  peripherals: 'Assigned to',
  lots: 'On hand',
}

/** One row of GET /labs/{labId}/inventory (API-CONTRACT §6): a slot and its IN_USE unit, if any. */
interface LabInventoryRow {
  machineId: string | null
  slotId: string | null
  unitId: string | null
}

export function LabInventory() {
  usePageTitle('Lab · Inventory')
  const { data, dispatch, reload } = useAppData()
  const { user } = useAuth()
  const { showToast } = useToast()
  // Which unit occupies each slot, as the server's lab-inventory endpoint reports it. The lab-scoped
  // /units list can miss a unit that was released into one of this lab's machines, so the slots are
  // read from here; until it loads (or if it fails) they fall back to the /units list.
  const [slotOccupants, setSlotOccupants] = useState<Map<string, string | null> | null>(null)
  const labId = user?.labId ?? null

  const loadSlotOccupants = useCallback(async () => {
    if (!labId) return
    try {
      const rows = await get<LabInventoryRow[]>(`/labs/${encodeURIComponent(labId)}/inventory`)
      setSlotOccupants(
        new Map(
          rows
            .filter((row) => row.slotId)
            .map((row) => [row.slotId as string, row.unitId] as [string, string | null]),
        ),
      )
    } catch {
      setSlotOccupants(null)
    }
  }, [labId])

  useEffect(() => {
    void loadSlotOccupants()
  }, [loadSlotOccupants])

  const occupantOf = (slotId: string): string | null =>
    slotOccupants?.has(slotId)
      ? (slotOccupants.get(slotId) ?? null)
      : (activeUnitForSlot(slotId, data.units)?.assetId ?? null)
  const [tab, setTab] = useState<InventoryTab>('machines')
  const [query, setQuery] = useState('')
  const [issuingLotId, setIssuingLotId] = useState<string | null>(null)
  const [issueQty, setIssueQty] = useState('1')
  const [issueTried, setIssueTried] = useState(false)
  const [issueSaving, setIssueSaving] = useState(false)

  const machineRows: InventoryRow[] = machineUnits(data.units).map((unit) => {
      const status = healthStatus(unit.healthState)
      const slots = slotsForMachine(unit.assetId, data.machineSlots)
      const extraLines = slots.map((slot) => {
        return `${slot.slotName}: ${occupantOf(slot.id) ?? 'empty'}`
      })
      return {
        id: unit.assetId,
        item: itemNameOf(data.items, unit.itemId),
        location: shortLocation(unit.location),
        extra: extraLines.join(' · ') || '—',
        extraLines: extraLines.length ? extraLines : undefined,
        status: status.label,
        tone: status.tone,
      }
    })

  const consumableRows: InventoryRow[] = consumableUnits(data.units).map((unit) => {
      const status = inventoryStatus(unit.inventoryStatus)
      const slot = slotNameFor(data.machineSlots, unit.slotId ?? null)
      return {
        id: unit.assetId,
        item: itemNameOf(data.items, unit.itemId),
        location: shortLocation(unit.location),
        extra:
          unit.inventoryStatus === 'RETURNED_PARTIAL'
            ? `Returned partial · ${unit.linkedMachineId ?? 'unassigned'}`
            : unit.slotId
              ? `${slot} · ${unit.linkedMachineId ?? '—'}`
              : unit.linkedMachineId ?? '—',
        status: status.label,
        tone: status.tone,
        partial: unit.inventoryStatus === 'RETURNED_PARTIAL',
      }
    })

  const lotRows: InventoryRow[] = data.lots.map((lot) => {
    const item = data.items.find((entry) => entry.itemId === lot.itemId)
    return {
      id: lot.lotId,
      item: lot.itemName ?? item?.name ?? lot.itemId,
      location: shortLocation(lot.location),
      extra: `${lot.qtyOnHand} ${lot.unit ?? item?.unit ?? 'units'} on hand`,
      status: 'LOT',
      tone: 'neutral',
      lotId: lot.lotId,
      qtyOnHand: lot.qtyOnHand,
    }
  })

  const peripheralRows: InventoryRow[] = peripheralUnits(data.units).map((unit) => {
      const status = healthStatus(unit.healthState)
      return {
        id: unit.assetId,
        item: itemNameOf(data.items, unit.itemId),
        location: shortLocation(unit.location),
        extra: unit.linkedMachineId ? `Workstation ${unit.linkedMachineId}` : '—',
        status: status.label,
        tone: status.tone,
      }
    })

  const rowsByTab: Record<InventoryTab, InventoryRow[]> = {
    machines: machineRows,
    consumables: consumableRows,
    peripherals: peripheralRows,
    lots: lotRows,
  }

  const needle = query.trim().toLowerCase()
  const rows = rowsByTab[tab].filter(
    (row) =>
      !needle ||
      row.id.toLowerCase().includes(needle) ||
      row.item.toLowerCase().includes(needle),
  )

  const issuingLot = data.lots.find((lot) => lot.lotId === issuingLotId) ?? null
  const issueNumber = Number(issueQty)
  const issueValid =
    Boolean(issuingLot) &&
    Number.isInteger(issueNumber) &&
    issueNumber >= 1 &&
    issueNumber <= (issuingLot?.qtyOnHand ?? 0)
  const issueError =
    issueTried && !issueValid
      ? `Enter a whole number from 1 to ${issuingLot?.qtyOnHand ?? 0}.`
      : undefined

  function openIssue(lotId: string) {
    setIssuingLotId(lotId)
    setIssueQty('1')
    setIssueTried(false)
  }

  /** Issues from the lot through POST /issuances (FR-1.02, FR-3.28): the server reduces the lot
   *  and records the consumption the forecast counts. */
  async function issueLot() {
    if (!issuingLot) return
    setIssueTried(true)
    if (!issueValid) return

    const lot = issuingLot
    setIssueSaving(true)
    try {
      await post('/issuances', { lotId: lot.lotId, quantity: issueNumber })
    } catch (error) {
      showToast('error', 'Not issued', errorMessage(error))
      return
    } finally {
      setIssueSaving(false)
    }
    await reload()
    showToast(
      'success',
      `${issueNumber} issued`,
      `${lot.lotId} reduced by ${issueNumber} and recorded as use for your lab; no per-unit QR code.`,
    )
    setIssuingLotId(null)
    setIssueQty('1')
    setIssueTried(false)
  }

  async function reissuePartial(unit: SeedUnit) {
    if (!unit.linkedMachineId) {
      showToast(
        'error',
        'No machine for this spool',
        'A partial spool needs a machine before it can be re-issued.',
      )
      return
    }
    const emptySlot = slotsForMachine(unit.linkedMachineId, data.machineSlots).find(
      (slot) => !occupantOf(slot.id),
    )
    if (!emptySlot) {
      showToast(
        'error',
        'No empty slot on that machine',
        'Return or release the active unit before re-issuing this partial spool.',
      )
      return
    }
    try {
      await post(`/units/${encodeURIComponent(unit.assetId)}/reissue`, { slotId: emptySlot.id })
    } catch (error) {
      showToast('error', 'Re-issue failed', errorMessage(error))
      return
    }
    await Promise.all([reload(), loadSlotOccupants()])
    showToast(
      'success',
      `${unit.assetId} re-issued`,
      `Installed in ${unit.linkedMachineId}/${emptySlot.slotName}. A partial spool does not count as a new unit.`,
    )
  }

  return (
    <>
      <PageHeader
        breadcrumbs={[
          { label: 'WIL Lab Portal', href: '/lab/dashboard' },
          { label: 'Equipment' },
          { label: 'Lab Inventory' },
        ]}
        eyebrow="Modules 2 & 3 · Lab inventory"
        title="Lab inventory & equipment status"
        description="Every unit registered to your lab, which consumable is active in each machine slot, low-value lots and each machine’s health."
      />

      <Card className="flex flex-col gap-4 p-5">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <Tabs
            ariaLabel="Inventory views"
            value={tab}
            onChange={(id) => setTab(id as InventoryTab)}
            tabs={[
              { id: 'machines', label: 'Machines' },
              { id: 'consumables', label: 'Consumables' },
              { id: 'peripherals', label: 'Peripherals' },
              { id: 'lots', label: 'Lots', count: data.lots.length },
            ]}
          />

          <div className="relative w-full sm:w-[280px]">
            <label htmlFor="lab-inventory-search" className="sr-only">
              Search this lab
            </label>
            <Search
              className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-muted"
              aria-hidden="true"
            />
            <Input
              id="lab-inventory-search"
              type="search"
              value={query}
              onChange={(event) => setQuery(event.target.value)}
              placeholder="Search asset ID, lot ID or item"
              className="pl-9"
            />
          </div>
        </div>

        {rows.length === 0 ? (
          <EmptyState
            icon={Boxes}
            title="No matching records in your lab"
            description="Try another asset ID, lot ID or item, or switch views."
          />
        ) : (
          <TableWrap>
            <Table className="min-w-[900px]">
              <THead>
                <tr>
                  <TH>{tab === 'lots' ? 'Lot ID' : 'Asset ID'}</TH>
                  <TH>Item</TH>
                  <TH>Location</TH>
                  <TH>{columnFourLabel[tab]}</TH>
                  <TH>Status</TH>
                  <TH>
                    <span className="sr-only">Actions</span>
                  </TH>
                </tr>
              </THead>
              <TBody>
                {rows.map((row) => {
                  const unit = data.units.find((candidate) => candidate.assetId === row.id)
                  return (
                    <TR key={row.id}>
                      <TD className="whitespace-nowrap">
                        <span className="font-mono text-xs font-bold">{row.id}</span>
                      </TD>
                      <TD>{row.item}</TD>
                      <TD className="whitespace-nowrap">{row.location}</TD>
                      <TD className="font-mono text-xs">
                        {row.extraLines ? (
                          <span className="flex flex-col gap-0.5">
                            {row.extraLines.map((line) => (
                              <span key={line}>{line}</span>
                            ))}
                          </span>
                        ) : (
                          row.extra
                        )}
                      </TD>
                      <TD>
                        <Badge tone={row.tone}>{row.status}</Badge>
                      </TD>
                      <TD className="text-right">
                        {row.lotId ? (
                          <Button
                            variant="secondary"
                            size="sm"
                            onClick={() => openIssue(row.lotId!)}
                          >
                            Issue
                          </Button>
                        ) : row.partial && unit ? (
                          <Button
                            variant="secondary"
                            size="sm"
                            onClick={() => reissuePartial(unit)}
                          >
                            Re-issue
                          </Button>
                        ) : null}
                      </TD>
                    </TR>
                  )
                })}
              </TBody>
            </Table>
          </TableWrap>
        )}

        <p className="text-[13px] leading-relaxed text-muted">
          Something broken or jamming?{' '}
          <Link
            to="/lab/incidents"
            className="font-semibold text-rust underline-offset-4 hover:text-rust-deep hover:underline"
          >
            Report an incident
          </Link>
          . Need a new cartridge?{' '}
          <Link
            to="/lab/turnover"
            className="font-semibold text-rust underline-offset-4 hover:text-rust-deep hover:underline"
          >
            Do a turnover scan
          </Link>
          .
        </p>
      </Card>

      <Dialog
        open={Boolean(issuingLot)}
        onClose={() => setIssuingLotId(null)}
        title={issuingLot ? `Issue from ${issuingLot.lotId}` : 'Issue lot quantity'}
        className="max-w-lg"
        footer={
          <>
            <Button variant="secondary" onClick={() => setIssuingLotId(null)}>
              Cancel
            </Button>
            <Button onClick={() => void issueLot()} disabled={issueSaving}>
              {issueSaving ? 'Issuing…' : 'Issue quantity'}
            </Button>
          </>
        }
      >
        {issuingLot ? (
          <div className="flex flex-col gap-4">
            <p className="text-sm leading-relaxed text-muted">
              {itemNameOf(data.items, issuingLot.itemId)} is tracked as a lot. Issuing reduces the
              quantity on hand and does not create a per-unit QR code.
            </p>
            <div className="rounded-control border border-line bg-paper p-3 text-[13px] text-ink">
              Available: <strong>{issuingLot.qtyOnHand}</strong>{' '}
              {data.items.find((item) => item.itemId === issuingLot.itemId)?.unit ?? 'units'}
            </div>
            <Field
              label="Quantity to issue"
              htmlFor="lot-issue-qty"
              error={issueError}
              hint="Whole units only."
            >
              <Input
                id="lot-issue-qty"
                type="number"
                inputMode="numeric"
                min={1}
                max={issuingLot.qtyOnHand}
                step={1}
                value={issueQty}
                onChange={(event) => setIssueQty(event.target.value)}
                aria-invalid={Boolean(issueError)}
              />
            </Field>
          </div>
        ) : null}
      </Dialog>
    </>
  )
}
