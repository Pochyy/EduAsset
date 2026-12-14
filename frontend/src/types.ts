export type Portal = 'central' | 'lab'

export type Role =
  | 'CENTRAL_CUSTODIAN'
  | 'SECOND_APPROVER'
  | 'LAB_MANAGER'
  | 'LAB_ASSISTANT'
  | 'TECHNICIAN'

export interface AuthUser {
  id: string
  name: string
  email: string
  role: Role
  portal: Portal
  /** The lab a lab-portal user belongs to; null for central users. */
  labId?: string | null
}

export interface SeedUser {
  id: string
  name: string
  email: string
  role: string
  portal: 'CENTRAL' | 'LAB' | null
}

export interface SeedItem {
  itemId: string
  name: string
  category: string
  unit: string
  leadTimeDays: number
  safetyBufferDays: number
  replacementValue: number | null
  unitCost: number | null
  requireOneToOne: boolean
}

export interface SeedUnit {
  assetId: string
  itemId: string
  itemName: string
  category: string
  location: string
  inventoryStatus: string
  healthState: string
  deliveryRecordId: string
  deliveryDate: string
  serialNumber: string | null
  linkedMachineId: string | null
  /** Machine slot for a 1-to-1 consumable; null when not installed. */
  slotId?: string | null
  /** True once the unit has been issued at least once. */
  issuedEver: boolean
  pendingDisbursement: boolean
  /** GET /units: repair spend so far, in PHP (the BER numerator before a new quote). */
  cumulativeRepairCost?: number | null
  /** GET /units: the item's replacement value (or unit cost), in PHP: what BER divides by. */
  replacementValue?: number | null
}

export interface SeedMachineSlot {
  id: string
  machineId: string
  slotName: string
  /** The machine's lab, from GET /machine-slots. */
  labId?: string | null
}

export type TurnoverExceptionType = 'FIRST_INSTALL' | 'DEFECTIVE_ON_ARRIVAL'

export type VarianceBand = 'NORMAL' | 'ELEVATED' | 'ABNORMAL' | 'NO_BASELINE'

export interface PolicySettings {
  varianceNormalPct: number
  varianceLockPct: number
  forecastWindowDays: number
  lowVolumeWindowDays: number
  lowVolumeIssueThreshold: number
  berThresholdPct: number
  dormantDays: number
  /** Sample SRS value until the Property Office supplies the real lot cut-off. */
  lotUnitCostCutoff: number
  /**
   * FR-4.09: pesos the AI photo suggestions may spend per month; at the cap, intake falls back to
   * manual entry. From GET /settings/policy (the seed file has none; the server default is 500).
   */
  aiMonthlyCap?: number
}

export interface TermCalendar {
  weeksInTerm: number
  weeksElapsed: number
}

export interface SeedRequisition {
  requisitionId: string
  labId: string
  itemId: string
  quantity: number
  unit: string
  /** Historical full-term baseline (H_base). Zero means no usable baseline. */
  baselineVolume: number
  /** Pro-rated expected volume E for the elapsed portion of the term; null when no baseline exists. */
  expectedVolume: number | null
  /** Volume requisitioned so far this term including this request (C_t). */
  currentTermVolume: number
  variancePercent: number | null
  band: VarianceBand
  weeksElapsed: number
  weeksInTerm: number
  status: string
  requestedAt: string
  justification: string | null
  reviewNote?: string | null
  reviewedBy?: string | null
  reviewedAt?: string | null
}

export interface SeedTurnover {
  turnoverId: string
  machineId: string
  slotId: string | null
  location: string
  itemId: string
  oldAssetId: string | null
  /** Return status recorded when the spent unit was scanned. */
  oldStatus: 'RETURNED_EMPTY' | 'RETURNED_PARTIAL' | 'RETIRED' | null
  newAssetId: string
  status: string
  requestedAt: string
  exceptionType: TurnoverExceptionType | null
  exceptionReason: string | null
}

export interface SeedRepair {
  repairId: string
  assetId: string
  when: string
  what: string
  cost: number
  decision: 'APPROVED' | 'PENDING_DECISION'
  createdAt: string
}

export interface SeedReplacement {
  replacementId: string
  requester: string
  reason: string
  status: 'REQUESTED' | 'PENDING_SECOND_APPROVAL' | 'COMPLETED' | 'REJECTED'
  oldAssetId: string
  newAssetId: string | null
  requestedAt: string
  completedAt: string | null
  verifier: string | null
  oldPhotoName?: string | null
  newPhotoName?: string | null
}

export interface SeedLot {
  lotId: string
  itemId: string
  deliveryRecordId: string
  qtyReceived: number
  qtyOnHand: number
  location: string
  receivedAt: string
  /** From GET /lots; a lot for an item added at intake is not in the seed item list. */
  itemName?: string
  unit?: string
}

export type CondemnationStatus = 'RECOMMENDED' | 'APPROVED' | 'OVERRIDDEN'

export interface SeedCondemnation {
  id: string
  assetId: string
  berPct: number
  status: CondemnationStatus
  decidedBy: string | null
  decisionReason: string | null
  decidedAt: string | null
  formNo: string
  createdAt: string
  /** The quote behind the recommendation (GET /condemnations); null for "not repairable". */
  quoteAmount?: number | null
}

export interface SeedWorkOrder {
  workOrderId: string
  assetId: string
  title: string
  description: string
  reportedAt: string
  status: string
  quoteAmount: number | null
  berPercent: number | null
  closedAt: string | null
  /** Local photo reference captured with the incident in the prototype. */
  photoName?: string | null
}

export interface SeedAuditFlag {
  id: string
  type: string
  severity: string
  title: string
  entityId: string
  meta: string
  detail: string
  reviewed: boolean
  reviewNote: string | null
  reviewedBy: string | null
  reviewedAt: string | null
  /**
   * Raised in this browser by a screen whose backend endpoint does not exist yet (e.g. a rejected
   * replacement). Kept across reloads of server data and reviewed locally.
   */
  localOnly?: boolean
}

export interface SeedAuditEntry {
  id: string
  at: string
  actor: string
  actorId?: string
  account?: string
  action: string
  entityType: string
  entityId: string
  detail: string
}

export interface SeedData {
  meta: Record<string, unknown>
  term: TermCalendar
  policy: PolicySettings
  users: SeedUser[]
  items: SeedItem[]
  units: SeedUnit[]
  machineSlots: SeedMachineSlot[]
  requisitions: SeedRequisition[]
  turnovers: SeedTurnover[]
  replacements: SeedReplacement[]
  repairs: SeedRepair[]
  lots: SeedLot[]
  condemnations: SeedCondemnation[]
  workOrders: SeedWorkOrder[]
  auditFlags: SeedAuditFlag[]
  auditLog: SeedAuditEntry[]
}
