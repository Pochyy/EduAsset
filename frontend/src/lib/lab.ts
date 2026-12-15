import type { BadgeTone } from '../components/ui/Badge'
import type {
  SeedItem,
  SeedMachineSlot,
  SeedRequisition,
  SeedUnit,
  SeedWorkOrder,
} from '../types'

// The backend already scopes /units to the signed-in lab user's lab, so these helpers only sort
// the records into the inventory tabs.
const PERIPHERAL_ITEM_IDS = new Set(['KB_USB', 'MS', 'MON'])
const NON_MACHINE_ITEM_IDS = new Set(['WS'])
const byAssetId = (a: SeedUnit, b: SeedUnit) => a.assetId.localeCompare(b.assetId)

/** Durable equipment that is not a peripheral or a workstation. */
export const machineUnits = (units: SeedUnit[]) =>
  units
    .filter(
      (unit) =>
        unit.category === 'DURABLE' &&
        !PERIPHERAL_ITEM_IDS.has(unit.itemId) &&
        !NON_MACHINE_ITEM_IDS.has(unit.itemId),
    )
    .sort(byAssetId)

/** Machines that hold 1-to-1 consumables (printers, 3D printers). */
export const slotMachineUnits = (units: SeedUnit[], slots: SeedMachineSlot[]) => {
  const machineIds = new Set(slots.map((slot) => slot.machineId))
  return units.filter((unit) => machineIds.has(unit.assetId)).sort(byAssetId)
}

export const consumableUnits = (units: SeedUnit[]) =>
  units.filter((unit) => unit.category === 'CONSUMABLE').sort(byAssetId)

export const peripheralUnits = (units: SeedUnit[]) =>
  units.filter((unit) => PERIPHERAL_ITEM_IDS.has(unit.itemId)).sort(byAssetId)

/** The newest requisitions first. */
export const recentRequisitions = (requisitions: SeedRequisition[], count = 3) =>
  [...requisitions].sort((a, b) => b.requestedAt.localeCompare(a.requestedAt)).slice(0, count)

export const labRequisitionCatalog = [
  { itemId: 'TNR', baseline: 8, used: 5, unit: 'cartridges' },
  { itemId: 'A4', baseline: 2, used: 0, unit: 'reams' },
  { itemId: 'PLA', baseline: 8, used: 8, unit: 'spools' },
  { itemId: 'CTN', baseline: 16, used: 10, unit: 'cartridges' },
  { itemId: 'THRM', baseline: 0, used: 0, unit: 'rolls' },
] as const

export interface TurnoverSlotConfig {
  key: string
  machineId: string
  slotId: string
  slotName: string
  /** The consumable item this slot takes, when it can be told from the slot name. */
  itemId: string | null
  /** Filament spools may come back partially used (FR-2.11). */
  partialAllowed: boolean
}

const slotItemId = (slotName: string) =>
  /spool/i.test(slotName) ? 'PLA' : /drum/i.test(slotName) ? 'DRM' : /black/i.test(slotName) ? 'TNR' : null

/** The machine slots in the signed-in user's lab (the machines the backend returned). */
export const turnoverSlotsFor = (
  units: SeedUnit[],
  slots: SeedMachineSlot[],
): TurnoverSlotConfig[] => {
  const machineIds = new Set(units.map((unit) => unit.assetId))
  return slots
    .filter((slot) => machineIds.has(slot.machineId))
    .map((slot) => ({
      key: slot.id,
      machineId: slot.machineId,
      slotId: slot.id,
      slotName: slot.slotName,
      itemId: slotItemId(slot.slotName),
      partialAllowed: /spool/i.test(slot.slotName),
    }))
}
export const activeUnitForSlot = (slotId: string, units: SeedUnit[]) =>
  units.find(
    (unit) => unit.slotId === slotId && unit.inventoryStatus === 'IN_USE',
  )

export const slotsForMachine = (machineId: string, slots: SeedMachineSlot[]) =>
  slots.filter((slot) => slot.machineId === machineId)

export const slotNameFor = (slots: SeedMachineSlot[], slotId: string | null) =>
  slotId ? (slots.find((slot) => slot.id === slotId)?.slotName ?? slotId) : '—'

export const slotSummary = (
  machineId: string,
  slots: SeedMachineSlot[],
  units: SeedUnit[],
) =>
  slotsForMachine(machineId, slots)
    .map((slot) => {
      const active = activeUnitForSlot(slot.id, units)
      return `${slot.slotName}: ${active?.assetId ?? 'empty'}`
    })
    .join(' · ')

export const labLabel = (labId: string) => labId.replace('WIL-LAB-', 'WIL Lab ')

const CLOSED_WORK_ORDERS = new Set(['CLOSED_REPAIRED', 'CLOSED_CONDEMNED', 'CLOSED_REPLACED'])

export interface StatusDisplay {
  label: string
  tone: BadgeTone
}

export const healthStatus = (value: string): StatusDisplay => {
  switch (value) {
    case 'OPERATIONAL':
      return { label: 'OPERATIONAL', tone: 'success' }
    case 'NEEDS_MAINTENANCE':
      return { label: 'NEEDS MAINTENANCE', tone: 'warning' }
    case 'UNDER_REPAIR':
      return { label: 'UNDER REPAIR', tone: 'warning' }
    case 'CONDEMNED_BER':
      return { label: 'CONDEMNED / BER', tone: 'danger' }
    default:
      return { label: value.replaceAll('_', ' '), tone: 'neutral' }
  }
}

export const inventoryStatus = (value: string): StatusDisplay => {
  switch (value) {
    case 'IN_STOCK':
      return { label: 'IN STOCK', tone: 'info' }
    case 'IN_USE':
      return { label: 'IN_USE', tone: 'success' }
    case 'RETURNED_EMPTY':
      return { label: 'RETURNED_EMPTY', tone: 'neutral' }
    case 'RETURNED_PARTIAL':
      return { label: 'RETURNED_PARTIAL', tone: 'warning' }
    case 'RETIRED':
      return { label: 'RETIRED', tone: 'neutral' }
    default:
      return { label: value.replaceAll('_', ' '), tone: 'neutral' }
  }
}

export const requisitionStatus = (value: string): StatusDisplay => {
  switch (value) {
    case 'LOCKED':
      return { label: 'WAITING FOR CUSTODIAN', tone: 'warning' }
    case 'APPROVED':
    case 'PROCESSED':
      return { label: 'PROCESSED', tone: 'success' }
    case 'REJECTED':
      return { label: 'REJECTED', tone: 'danger' }
    default:
      return { label: value.replaceAll('_', ' '), tone: 'neutral' }
  }
}

export const workOrderStatus = (value: string): StatusDisplay => {
  switch (value) {
    case 'TICKET_DISPATCHED':
      return { label: 'TICKET DISPATCHED', tone: 'info' }
    case 'QUOTE_RECEIVED':
      return { label: 'QUOTE RECEIVED', tone: 'info' }
    case 'AWAITING_DECISION':
      return { label: 'AWAITING DECISION', tone: 'warning' }
    case 'CLOSED_REPAIRED':
      return { label: 'CLOSED · REPAIRED', tone: 'success' }
    case 'CLOSED_CONDEMNED':
      return { label: 'CLOSED · CONDEMNED', tone: 'danger' }
    case 'REPORTED':
      return { label: 'REPORTED', tone: 'neutral' }
    default:
      return { label: value.replaceAll('_', ' '), tone: 'neutral' }
  }
}

export const shortLocation = (location: string) => location.replace(/^WIL /, '')

export const itemNameOf = (items: SeedItem[], itemId: string) =>
  items.find((item) => item.itemId === itemId)?.name ?? itemId

export const formatVariance = (variance: number | null) =>
  variance === null
    ? '—'
    : `${variance >= 0 ? '+' : ''}${Math.round(variance * 10) / 10}%`

export const requisitionNote = (requisition: SeedRequisition) => {
  const variance = formatVariance(requisition.variancePercent)
  if (requisition.band === 'NO_BASELINE') {
    return 'No baseline · manual review (collect-baseline mode)'
  }
  if (requisition.status === 'LOCKED') return `V ${variance} · auto-approval locked`
  if (requisition.justification) return `Justified: ${requisition.justification}`
  return `V ${variance} · within quota`
}

export const assetSummary = (unit: SeedUnit, items: SeedItem[]) => {
  const status =
    unit.healthState === 'NOT_APPLICABLE'
      ? inventoryStatus(unit.inventoryStatus)
      : healthStatus(unit.healthState)
  return `${itemNameOf(items, unit.itemId)} · ${unit.location} · ${status.label}`
}

export const machineTitle = (unit: SeedUnit, items: SeedItem[]) =>
  `${itemNameOf(items, unit.itemId)} · ${shortLocation(unit.location)}`

export const isOpenWorkOrder = (workOrder: SeedWorkOrder) =>
  !CLOSED_WORK_ORDERS.has(workOrder.status)

export const linkedConsumable = (unit: SeedUnit, units: SeedUnit[]) => {
  const linked = units.filter(
    (candidate) =>
      candidate.category === 'CONSUMABLE' &&
      candidate.linkedMachineId === unit.assetId,
  )
  return linked.find((candidate) => candidate.inventoryStatus === 'IN_USE') ?? linked[0]
}

export const machineNote = (
  unit: SeedUnit,
  units: SeedUnit[],
  workOrders: SeedWorkOrder[],
) => {
  const workOrder = workOrders.find(
    (candidate) => candidate.assetId === unit.assetId && isOpenWorkOrder(candidate),
  )
  const active = linkedConsumable(unit, units)

  if (unit.healthState === 'UNDER_REPAIR') {
    if (!workOrder) return 'Out of service · repair decision pending'
    // Only a condemnation recommendation is "awaiting a decision"; an approved repair is not.
    const stage =
      workOrder.status === 'AWAITING_DECISION'
        ? 'awaiting a decision'
        : workOrder.status === 'QUOTE_RECEIVED'
          ? 'repair approved'
          : 'under repair'
    return `${workOrder.title} · ${workOrder.workOrderId} ${stage}`
  }
  if (unit.healthState === 'NEEDS_MAINTENANCE') {
    return workOrder
      ? `${workOrder.title} · ${workOrder.workOrderId} dispatched`
      : 'Needs maintenance · ticket pending'
  }
  if (
    active?.inventoryStatus === 'RETURNED_EMPTY' ||
    active?.inventoryStatus === 'RETURNED_PARTIAL'
  ) {
    return 'Spent unit returned · replacement awaiting custodian approval'
  }
  return 'In service · no active ticket'
}

export const workOrderNote = (workOrder: SeedWorkOrder, thresholdPct = 50) => {
  switch (workOrder.status) {
    case 'TICKET_DISPATCHED':
      return 'Asset set to NEEDS_MAINTENANCE. The campus technician will inspect it and send a repair quote.'
    case 'AWAITING_DECISION':
      return workOrder.quoteAmount !== null && workOrder.berPercent !== null
        ? `Quote ${formatPeso(workOrder.quoteAmount)} pushes BER to ${workOrder.berPercent}%. Maintenance is blocked at the ${thresholdPct}% threshold; the custodian is deciding the condemnation recommendation.`
        : `A repair quote is under review against the ${thresholdPct}% BER threshold.`
    case 'CLOSED_REPAIRED':
      return `Repaired below the ${thresholdPct}% BER limit and returned to service with the same asset ID and history.`
    case 'CLOSED_CONDEMNED':
      return `BER reached the ${thresholdPct}% threshold; the unit was condemned and requires a verified replacement.`
    default:
      return workOrder.description
  }
}

export const formatPeso = (amount: number) =>
  new Intl.NumberFormat('en-PH', {
    style: 'currency',
    currency: 'PHP',
    maximumFractionDigits: 0,
  }).format(amount)

export const formatShortDate = (iso: string) =>
  new Date(iso).toLocaleDateString('en-US', {
    month: 'short',
    day: 'numeric',
    timeZone: 'Asia/Manila',
  })
