// Loads live records from the backend and maps them onto the shapes the screens already use.
// Collections the backend has no endpoint for yet (repairs, lots, condemnations, replacements,
// the audit log, intake) are not touched and keep their seed values.

import { get, getAllPages } from '../lib/api'
import type { ForecastRow } from './reorder'
import type {
  AuthUser,
  CondemnationStatus,
  PolicySettings,
  SeedAuditEntry,
  SeedAuditFlag,
  SeedCondemnation,
  SeedLot,
  SeedMachineSlot,
  SeedRepair,
  SeedRequisition,
  SeedTurnover,
  SeedUnit,
  SeedWorkOrder,
} from '../types'

export interface UnitDto {
  assetId: string
  itemId: string
  itemName: string
  category: string
  location: string
  labId: string | null
  inventoryStatus: string
  healthState: string
  deliveryRecordId: string
  deliveryDate: string
  serialNumber: string | null
  issuedEver: boolean
  linkedMachineId: string | null
  slotId: string | null
  pendingDisbursement: boolean
  requireOneToOne: boolean
  qrPayload: string
  cumulativeRepairCost: number | null
  replacementValue: number | null
}

export interface RequisitionDto {
  requisitionId: string
  labId: string
  itemId: string
  itemName: string
  quantity: number
  unit: string
  baselineVolume: number | null
  expectedVolume: number | null
  currentTermVolume: number | null
  variancePercent: number | null
  band: SeedRequisition['band']
  weeksElapsed: number
  weeksInTerm: number
  status: string
  justification: string | null
  requestedBy: string | null
  requestedAt: string
  decidedBy: string | null
  decidedAt: string | null
  decisionReason: string | null
}

export interface TurnoverDto {
  turnoverId: string
  machineId: string
  slotId: string | null
  itemId: string
  location: string
  oldAssetId: string | null
  oldStatus: SeedTurnover['oldStatus']
  newAssetId: string
  status: string
  exceptionType: SeedTurnover['exceptionType']
  exceptionReason: string | null
  requestedAt: string
}

export interface WorkOrderDto {
  workOrderId: string
  assetId: string
  title: string
  description: string
  status: string
  quoteAmount: number | null
  berPercent: number | null
  reportedAt: string
  closedAt: string | null
}

export interface ForecastDto {
  itemId: string
  name: string
  stock: number
  leadTimeDays: number
  safetyBufferDays: number
  purchaseRequisitionId?: string
}

export const toUnit = (u: UnitDto): SeedUnit => ({
  assetId: u.assetId,
  itemId: u.itemId,
  itemName: u.itemName,
  category: u.category,
  location: u.location,
  inventoryStatus: u.inventoryStatus,
  healthState: u.healthState,
  deliveryRecordId: u.deliveryRecordId,
  deliveryDate: u.deliveryDate,
  serialNumber: u.serialNumber,
  linkedMachineId: u.linkedMachineId,
  slotId: u.slotId,
  issuedEver: u.issuedEver,
  pendingDisbursement: u.pendingDisbursement,
  cumulativeRepairCost: u.cumulativeRepairCost == null ? null : Number(u.cumulativeRepairCost),
  replacementValue: u.replacementValue == null ? null : Number(u.replacementValue),
})

/** GET /repairs: one line of a unit's maintenance expense ledger. */
export interface RepairLogDto {
  repairId: string
  assetId: string
  whenLabel: string
  description: string
  cost: number
  decision: string
  createdAt: string
}

/** GET /condemnations. */
export interface CondemnationDto {
  id: string
  assetId: string
  formNo: string
  berPct: number
  status: CondemnationStatus
  quoteAmount: number | null
  createdAt: string
  decidedBy: string | null
  decisionReason: string | null
  decidedAt: string | null
}

// Every server ledger line is a decided cost (pending quotes stay on the condemnation).
export const toRepair = (r: RepairLogDto): SeedRepair => ({
  repairId: r.repairId,
  assetId: r.assetId,
  when: r.whenLabel,
  what: r.description,
  cost: Number(r.cost),
  decision: 'APPROVED',
  createdAt: r.createdAt,
})

export const toCondemnation = (c: CondemnationDto): SeedCondemnation => ({
  id: c.id,
  assetId: c.assetId,
  berPct: Number(c.berPct),
  status: c.status,
  decidedBy: c.decidedBy,
  decisionReason: c.decisionReason,
  decidedAt: c.decidedAt,
  formNo: c.formNo,
  createdAt: c.createdAt,
  quoteAmount: c.quoteAmount == null ? null : Number(c.quoteAmount),
})

export const toRequisition = (r: RequisitionDto): SeedRequisition => ({
  requisitionId: r.requisitionId,
  labId: r.labId,
  itemId: r.itemId,
  quantity: r.quantity,
  unit: r.unit,
  baselineVolume: Number(r.baselineVolume ?? 0),
  expectedVolume: r.expectedVolume == null ? null : Number(r.expectedVolume),
  currentTermVolume: Number(r.currentTermVolume ?? 0),
  variancePercent: r.variancePercent == null ? null : Number(r.variancePercent),
  band: r.band,
  weeksElapsed: r.weeksElapsed,
  weeksInTerm: r.weeksInTerm,
  status: r.status,
  requestedAt: r.requestedAt,
  justification: r.justification,
  reviewNote: r.decisionReason,
  reviewedBy: r.decidedBy,
  reviewedAt: r.decidedAt,
})

export const toTurnover = (t: TurnoverDto): SeedTurnover => ({
  turnoverId: t.turnoverId,
  machineId: t.machineId,
  slotId: t.slotId,
  location: t.location,
  itemId: t.itemId,
  oldAssetId: t.oldAssetId,
  oldStatus: t.oldStatus,
  newAssetId: t.newAssetId,
  status: t.status,
  requestedAt: t.requestedAt,
  exceptionType: t.exceptionType,
  exceptionReason: t.exceptionReason,
})

export const toWorkOrder = (w: WorkOrderDto): SeedWorkOrder => ({
  workOrderId: w.workOrderId,
  assetId: w.assetId,
  title: w.title,
  description: w.description,
  reportedAt: w.reportedAt,
  status: w.status,
  quoteAmount: w.quoteAmount == null ? null : Number(w.quoteAmount),
  berPercent: w.berPercent == null ? null : Number(w.berPercent),
  closedAt: w.closedAt,
})

export const toPolicy = (p: Record<keyof PolicySettings, number | string | null>): PolicySettings => ({
  varianceNormalPct: Number(p.varianceNormalPct),
  varianceLockPct: Number(p.varianceLockPct),
  forecastWindowDays: Number(p.forecastWindowDays),
  lowVolumeWindowDays: Number(p.lowVolumeWindowDays),
  lowVolumeIssueThreshold: Number(p.lowVolumeIssueThreshold),
  berThresholdPct: Number(p.berThresholdPct),
  dormantDays: Number(p.dormantDays),
  lotUnitCostCutoff: Number(p.lotUnitCostCutoff),
  aiMonthlyCap: p.aiMonthlyCap == null ? undefined : Number(p.aiMonthlyCap),
})

/** Overlays the server's stock, lead time, buffer and PR number onto the forecast rows. */
export function mergeForecast(rows: ForecastRow[], remote: ForecastDto[]): ForecastRow[] {
  const byItem = new Map(remote.map((r) => [r.itemId, r]))
  return rows.map((row) => {
    const r = byItem.get(row.itemId)
    if (!r) return row
    return {
      ...row,
      stock: r.stock,
      lead: r.leadTimeDays,
      buffer: r.safetyBufferDays,
      prNumber: r.purchaseRequisitionId ?? row.prNumber,
    }
  })
}

export interface RemoteSnapshot {
  units?: SeedUnit[]
  /** GET /machine-slots: a lab user's own lab, every lab for central users (FR-2.09). */
  machineSlots?: SeedMachineSlot[]
  requisitions?: SeedRequisition[]
  turnovers?: SeedTurnover[]
  workOrders?: SeedWorkOrder[]
  auditFlags?: SeedAuditFlag[]
  /** GET /lots: lots sit in central storage; lab users issue from them (FR-3.28). */
  lots?: SeedLot[]
  /** GET /audit-log (custodian): the latest entries, for the dashboard's recent activity. */
  auditLog?: SeedAuditEntry[]
  policy?: PolicySettings
  forecast?: ForecastDto[]
  /** GET /repairs and GET /condemnations (custodian): the Repair & BER screen. */
  repairs?: SeedRepair[]
  condemnations?: SeedCondemnation[]
}

/** Fetches everything the signed-in role is allowed to read. */
export async function loadRemote(user: AuthUser): Promise<RemoteSnapshot> {
  const role = user.role
  const isCustodian = role === 'CENTRAL_CUSTODIAN'
  const isLab = role === 'LAB_ASSISTANT' || role === 'LAB_MANAGER'
  const canSeeOps = isCustodian || isLab

  const [units, machineSlots, requisitions, turnovers, workOrders, auditFlags, policy, forecast, lots, auditLog, repairs, condemnations] =
    await Promise.all([
      getAllPages<UnitDto>('/units'),
      get<SeedMachineSlot[]>('/machine-slots'),
      canSeeOps ? getAllPages<RequisitionDto>('/requisitions') : undefined,
      canSeeOps ? getAllPages<TurnoverDto>('/turnovers') : undefined,
      canSeeOps ? getAllPages<WorkOrderDto>('/work-orders') : undefined,
      isCustodian ? getAllPages<SeedAuditFlag & { reviewedByName?: string | null }>('/audit-flags') : undefined,
      isCustodian
        ? get<Record<keyof PolicySettings, number>>('/settings/policy')
        : undefined,
      isCustodian ? get<ForecastDto[]>('/reorder-alerts') : undefined,
      canSeeOps ? get<SeedLot[]>('/lots') : undefined,
      isCustodian
        ? get<{ content: Array<Omit<SeedAuditEntry, 'actor'> & { actorName: string }> }>('/audit-log?size=20')
        : undefined,
      isCustodian ? get<RepairLogDto[]>('/repairs') : undefined,
      isCustodian ? get<CondemnationDto[]>('/condemnations') : undefined,
    ])

  return {
    units: units.map(toUnit),
    machineSlots,
    requisitions: requisitions?.map(toRequisition),
    turnovers: turnovers?.map(toTurnover),
    workOrders: workOrders?.map(toWorkOrder),
    // The server keeps the reviewer's user ID; the queue shows their name.
    auditFlags: auditFlags?.map(({ reviewedByName, ...flag }) => ({ ...flag, reviewedBy: reviewedByName ?? flag.reviewedBy })),
    policy: policy ? toPolicy(policy) : undefined,
    forecast,
    lots,
    repairs: repairs?.map(toRepair),
    condemnations: condemnations?.map(toCondemnation),
    auditLog: auditLog?.content.map((entry) => ({ ...entry, actor: entry.actorName, detail: entry.detail ?? '' })),
  }
}
