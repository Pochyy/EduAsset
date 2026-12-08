import {
  AlertTriangle,
  ArrowLeftRight,
  Bell,
  BookOpen,
  Boxes,
  ClipboardList,
  LayoutDashboard,
  ListChecks,
  PackagePlus,
  Repeat,
  ScanLine,
  ShieldCheck,
  Wrench,
  type LucideIcon,
} from 'lucide-react'
import type { Portal, Role } from '../../types'
import type { QueueCounts } from '../../data/counts'

export interface NavItem {
  label: string
  to: string
  icon: LucideIcon
  count?: number
  countKey?: keyof QueueCounts
  /** Roles that may open this screen; every role of the portal when omitted. */
  roles?: Role[]
}

/** Screens only the Property Custodian may use (the backend answers 403 to anyone else). */
const CUSTODIAN_ONLY: Role[] = ['CENTRAL_CUSTODIAN']

export interface NavGroup {
  label: string
  items: NavItem[]
}

export const centralNav: NavGroup[] = [
  {
    label: 'Overview',
    items: [{ label: 'Dashboard', to: '/central/dashboard', icon: LayoutDashboard }],
  },
  {
    label: 'Demand',
    items: [
      { label: 'Reorder Alerts', to: '/central/alerts', icon: Bell, countKey: 'alerts', roles: CUSTODIAN_ONLY },
      {
        label: 'Requisition Review',
        to: '/central/requisitions',
        icon: ClipboardList,
        countKey: 'requisitions',
        roles: CUSTODIAN_ONLY,
      },
    ],
  },
  {
    label: 'Turnover',
    items: [
      {
        label: 'Turnover Approval',
        to: '/central/turnover',
        icon: Repeat,
        countKey: 'turnover',
        roles: CUSTODIAN_ONLY,
      },
    ],
  },
  {
    label: 'Units & assets',
    items: [
      { label: 'Master Ledger', to: '/central/ledger', icon: BookOpen },
      { label: 'Repair & BER', to: '/central/repairs', icon: Wrench, roles: CUSTODIAN_ONLY },
      { label: 'Replacements', to: '/central/replacements', icon: ArrowLeftRight },
      { label: 'Reconciliation', to: '/central/reconciliation', icon: ScanLine, roles: CUSTODIAN_ONLY },
      {
        label: 'Audit Queue',
        to: '/central/audit',
        icon: ShieldCheck,
        countKey: 'audit',
        roles: CUSTODIAN_ONLY,
      },
    ],
  },
  {
    label: 'Intake',
    items: [
      { label: 'Receive New Items', to: '/central/receive', icon: PackagePlus, roles: CUSTODIAN_ONLY },
    ],
  },
]

export const labNav: NavGroup[] = [
  {
    label: 'Overview',
    items: [{ label: 'Dashboard', to: '/lab/dashboard', icon: LayoutDashboard }],
  },
  {
    label: 'Supplies',
    items: [
      { label: 'Supply Requisition', to: '/lab/requisition', icon: ClipboardList },
      { label: 'Turnover Scan', to: '/lab/turnover', icon: ScanLine },
    ],
  },
  {
    label: 'Equipment',
    items: [
      { label: 'Report Incident', to: '/lab/incidents', icon: AlertTriangle },
      { label: 'Lab Inventory', to: '/lab/inventory', icon: Boxes },
      { label: 'Work Orders', to: '/lab/work-orders', icon: ListChecks, countKey: 'workOrders' },
    ],
  },
]

export const navFor = (portal: Portal) => (portal === 'central' ? centralNav : labNav)

const canUse = (item: NavItem, role: Role) => !item.roles || item.roles.includes(role)

/** The menu a role sees: items it may not use are removed, then empty groups. */
export const navForRole = (portal: Portal, role: Role): NavGroup[] =>
  navFor(portal)
    .map((group) => ({ ...group, items: group.items.filter((item) => canUse(item, role)) }))
    .filter((group) => group.items.length > 0)

/** Whether a role may open a route path (a path not in the menu is allowed). */
export function canOpen(path: string, role: Role): boolean {
  const item = [...centralNav, ...labNav]
    .flatMap((group) => group.items)
    .find((entry) => path === entry.to || path.startsWith(`${entry.to}/`))
  return item ? canUse(item, role) : true
}

export const alertsCount = (portal: Portal) => (portal === 'central' ? 11 : 2)

export const alertsHref = (portal: Portal) =>
  portal === 'central' ? '/central/audit' : '/lab/dashboard'
