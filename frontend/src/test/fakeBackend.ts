// A fake EduAsset API for UI tests. It answers the read endpoints the app loads on sign-in from
// the shared seed file, applies the backend's lab scoping, and records every call so tests can
// check what the screens sent. Tests add handlers for the write endpoints they exercise.

import { vi } from 'vitest'
import { seed } from '../data/seed'

export type TestUser = 'custodian' | 'secondApprover' | 'labManager' | 'labAssistant'

export const users = {
  custodian: { id: 'usr_01', name: 'Property Custodian', email: 'custodian@cit.edu', role: 'CENTRAL_CUSTODIAN', portal: 'central', labId: null },
  secondApprover: { id: 'usr_02', name: 'Inventory Staff A', email: 'inventory.staff@cit.edu', role: 'SECOND_APPROVER', portal: 'central', labId: null },
  labManager: { id: 'usr_03', name: 'WIL Lab Manager', email: 'lab.manager@cit.edu', role: 'LAB_MANAGER', portal: 'lab', labId: 'WIL-LAB-1' },
  labAssistant: { id: 'usr_04', name: 'Lab Assistant', email: 'lab.assistant@cit.edu', role: 'LAB_ASSISTANT', portal: 'lab', labId: 'WIL-LAB-3' },
} as const

export interface Call {
  method: string
  path: string
  body: unknown
}

export interface Reply {
  status?: number
  body?: unknown
  /** Raw bytes, for file endpoints. */
  blob?: Blob
}

type Handler = (call: Call) => Reply | undefined

const page = <T>(content: T[]) => ({
  content,
  page: 0,
  size: 100,
  totalElements: content.length,
  totalPages: 1,
})

const labOf = (location: string) => {
  const match = location.match(/^WIL Lab (\d)/)
  return match ? `WIL-LAB-${match[1]}` : null
}

export const error = (status: number, code: string, message: string): Reply => ({
  status,
  body: { status, code, message, fieldErrors: [] },
})

export function fakeBackend(as: TestUser) {
  const user = users[as]
  const calls: Call[] = []
  const handlers: Handler[] = []

  const units = seed.units.map((unit) => ({
    ...unit,
    labId: labOf(unit.location),
    slotId: (unit as { slotId?: string | null }).slotId ?? null,
    requireOneToOne: Boolean(seed.items.find((item) => item.itemId === unit.itemId)?.requireOneToOne),
    qrPayload: `/items/${unit.assetId}`,
    cumulativeRepairCost: null,
  }))

  const defaults: Handler = ({ method, path }) => {
    const bare = path.split('?')[0]
    if (method !== 'GET') return undefined
    if (bare === '/auth/me') return { body: { id: user.id, name: user.name, role: user.role, portal: user.portal.toUpperCase(), labId: user.labId } }
    if (bare === '/units') {
      const visible = user.labId ? units.filter((unit) => unit.labId === user.labId) : units
      return { body: page(visible) }
    }
    if (bare === '/requisitions') {
      const rows = seed.requisitions.map((r) => ({ ...r, itemName: r.itemId, requestedBy: null, decidedBy: null, decidedAt: null, decisionReason: null }))
      return { body: page(user.labId ? rows.filter((r) => r.labId === user.labId) : rows) }
    }
    if (bare === '/turnovers') return { body: page(seed.turnovers) }
    if (bare === '/work-orders') {
      const rows = seed.workOrders.filter((w) => {
        if (!user.labId) return true
        const unit = units.find((u) => u.assetId === w.assetId)
        return unit?.labId === user.labId
      })
      return { body: page(rows) }
    }
    if (bare === '/audit-flags') return { body: page(seed.auditFlags) }
    if (bare === '/settings/policy') return { body: seed.policy }
    if (bare === '/reorder-alerts') return { body: [] }
    if (bare === '/reconciliation-sessions') return { body: page([]) }
    if (bare.startsWith('/units/')) {
      const unit = units.find((u) => u.assetId === decodeURIComponent(bare.slice(7)))
      return unit ? { body: { ...unit, history: [] } } : error(404, 'NOT_FOUND', 'No such unit.')
    }
    return undefined
  }

  localStorage.setItem('eduasset.token', 'test-token')
  localStorage.setItem('eduasset.auth', JSON.stringify(user))

  const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = new URL(String(input))
    const path = url.pathname.replace(/^\/api/, '') + url.search
    let body: unknown = init?.body
    if (typeof body === 'string') {
      try {
        body = JSON.parse(body)
      } catch {
        /* keep text */
      }
    }
    const call: Call = { method: init?.method ?? 'GET', path, body }
    calls.push(call)
    const reply =
      [...handlers].reverse().reduce<Reply | undefined>((found, handler) => found ?? handler(call), undefined) ??
      defaults(call) ??
      error(404, 'NOT_FOUND', 'No such endpoint.')
    if (reply.blob) return new Response(reply.blob, { status: reply.status ?? 200 })
    return new Response(reply.body === undefined ? '' : JSON.stringify(reply.body), {
      status: reply.status ?? 200,
      headers: { 'Content-Type': 'application/json' },
    })
  })
  vi.stubGlobal('fetch', fetchMock)

  return {
    user,
    calls,
    /** Answer `method path` (path without query) with a reply or a function of the call. */
    on(method: string, path: string | RegExp, reply: Reply | ((call: Call) => Reply)) {
      handlers.push((call) => {
        const bare = call.path.split('?')[0]
        const match = typeof path === 'string' ? bare === path : path.test(bare)
        if (call.method !== method || !match) return undefined
        return typeof reply === 'function' ? reply(call) : reply
      })
    },
    callsTo(method: string, path: string | RegExp) {
      return calls.filter((call) => {
        const bare = call.path.split('?')[0]
        return call.method === method && (typeof path === 'string' ? bare === path : path.test(bare))
      })
    },
  }
}
