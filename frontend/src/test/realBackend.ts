// The UI tests talk to the REAL EduAsset backend (no fake server). This file:
//  - signs in with the seed accounts through POST /auth/login,
//  - gives tests a direct API client to look up the current data and check results, and
//  - wraps fetch so tests can see what the screens sent and what the server answered. Every call
//    still goes to the real backend; the wrapper only records it.

import { vi } from 'vitest'
import { API_BASE } from '../lib/api'
import type { AuthUser } from '../types'

export type TestUser = 'custodian' | 'secondApprover' | 'labManager' | 'labAssistant'

export const PASSWORD: string = import.meta.env.E2E_PASSWORD ?? 'DevPassword1!'

export const accounts: Record<TestUser, { email: string; portal: 'CENTRAL' | 'LAB' }> = {
  custodian: { email: 'custodian@cit.edu', portal: 'CENTRAL' },
  secondApprover: { email: 'inventory.staff@cit.edu', portal: 'CENTRAL' },
  labManager: { email: 'lab.manager@cit.edu', portal: 'LAB' },
  labAssistant: { email: 'lab.assistant@cit.edu', portal: 'LAB' },
}

/** Node's own fetch. jsdom does not replace it, and tests stub the global with a recorder. */
const nodeFetch: typeof fetch = globalThis.fetch.bind(globalThis)

interface ServerUser {
  id: string
  name: string
  role: AuthUser['role']
  portal: 'CENTRAL' | 'LAB' | null
  labId?: string | null
}

const sessions = new Map<TestUser, { token: string; user: ServerUser }>()

/** Signs in for real (once per test file and account) and returns the token and the server's user. */
export async function signIn(as: TestUser) {
  const cached = sessions.get(as)
  if (cached) return cached
  const { email, portal } = accounts[as]
  const response = await nodeFetch(`${API_BASE}/auth/login`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ email, password: PASSWORD, portal }),
  })
  if (!response.ok) throw new Error(`Test sign-in as ${email} failed: HTTP ${response.status}`)
  const session = (await response.json()) as { token: string; user: ServerUser }
  sessions.set(as, session)
  return session
}

/** One raw sign-in attempt, to learn what the real server answers (status and message). */
export async function loginAttempt(email: string, password: string, portal: 'CENTRAL' | 'LAB') {
  const response = await nodeFetch(`${API_BASE}/auth/login`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ email, password, portal }),
  })
  return {
    status: response.status,
    body: (await response.json().catch(() => ({}))) as { message?: string; code?: string },
  }
}

/** Puts a real session in browser storage, as the sign-in screen would. */
export async function storeSession(as: TestUser): Promise<AuthUser> {
  const { token, user } = await signIn(as)
  const authUser: AuthUser = {
    id: user.id,
    name: user.name,
    email: accounts[as].email,
    role: user.role,
    portal: user.portal === 'LAB' ? 'lab' : 'central',
    labId: user.labId ?? null,
  }
  localStorage.setItem('eduasset.token', token)
  localStorage.setItem('eduasset.auth', JSON.stringify(authUser))
  return authUser
}

/** Calls the real API directly as `as`, for looking up data and checking results. */
export async function apiAs<T = unknown>(
  as: TestUser,
  method: string,
  path: string,
  body?: unknown,
): Promise<{ status: number; body: T }> {
  const { token } = await signIn(as)
  const headers: Record<string, string> = { Authorization: `Bearer ${token}` }
  if (body !== undefined) headers['Content-Type'] = 'application/json'
  const response = await nodeFetch(`${API_BASE}${path}`, {
    method,
    headers,
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  const text = await response.text()
  let parsed: unknown = undefined
  try {
    parsed = text ? JSON.parse(text) : undefined
  } catch {
    parsed = text
  }
  return { status: response.status, body: parsed as T }
}

/** GET as `as`, failing the test on an error status. */
export async function read<T = unknown>(as: TestUser, path: string): Promise<T> {
  const { status, body } = await apiAs<T>(as, 'GET', path)
  if (status >= 400) throw new Error(`GET ${path} as ${as} returned ${status}: ${JSON.stringify(body)}`)
  return body
}

/** Every row of a paged list endpoint. */
export async function readAll<T = unknown>(as: TestUser, path: string): Promise<T[]> {
  const sep = path.includes('?') ? '&' : '?'
  const out: T[] = []
  for (let page = 0; ; page++) {
    const res = await read<{ content: T[]; totalPages: number }>(as, `${path}${sep}page=${page}&size=100`)
    out.push(...res.content)
    if (page + 1 >= res.totalPages) return out
  }
}

/** A unit as GET /units returns it (the fields the tests use). */
export interface UnitRow {
  assetId: string
  itemId: string
  category: string
  location: string
  labId: string | null
  inventoryStatus: string
  healthState: string
  deliveryRecordId: string | null
  deliveryDate: string | null
  issuedEver: boolean
  slotId: string | null
  cumulativeRepairCost?: number | null
  replacementValue?: number | null
}

/** An audit flag as GET /audit-flags returns it. */
export interface FlagRow {
  id: string
  type: string
  title: string
  reviewed: boolean
}

// ---------------------------------------------------------------------------------------------
// Recording what the screens send
// ---------------------------------------------------------------------------------------------

export interface Call {
  method: string
  /** Path after /api, with any query string. */
  path: string
  /** JSON bodies are parsed; a FormData body is kept as the screen built it. */
  body: unknown
  headers: Record<string, string>
  /** The real server's answer. */
  status?: number
  /** Set when the call never reached the server (a network or encoding error). */
  error?: string
  response?: unknown
}

async function bytesOf(blob: Blob): Promise<ArrayBuffer> {
  if (typeof blob.arrayBuffer === 'function') return blob.arrayBuffer()
  return new Promise((resolve, reject) => {
    const reader = new FileReader()
    reader.onload = () => resolve(reader.result as ArrayBuffer)
    reader.onerror = () => reject(reader.error)
    reader.readAsArrayBuffer(blob)
  })
}

/**
 * Writes a jsdom FormData out as a multipart/form-data body by hand, so the upload really
 * happens. Node's fetch only sends its own FormData, and Node's FormData refuses jsdom's Files
 * (and, inside the test environment, even Node's own Blobs), so no FormData or Blob is used.
 */
async function toNodeBody(
  body: BodyInit | null | undefined,
): Promise<{ body: BodyInit | null | undefined; contentType?: string }> {
  if (!(body instanceof FormData)) return { body }
  const boundary = `----eduasset-test-${Math.random().toString(16).slice(2)}`
  const encoder = new TextEncoder()
  const parts: Uint8Array[] = []
  for (const [key, value] of body.entries()) {
    if (typeof value === 'string') {
      parts.push(encoder.encode(`--${boundary}\r\nContent-Disposition: form-data; name="${key}"\r\n\r\n${value}\r\n`))
    } else {
      const file = value as File
      parts.push(
        encoder.encode(
          `--${boundary}\r\nContent-Disposition: form-data; name="${key}"; filename="${file.name}"\r\n` +
            `Content-Type: ${file.type || 'application/octet-stream'}\r\n\r\n`,
        ),
      )
      parts.push(new Uint8Array(await bytesOf(file)))
      parts.push(encoder.encode('\r\n'))
    }
  }
  parts.push(encoder.encode(`--${boundary}--\r\n`))
  const out = new Uint8Array(parts.reduce((sum, part) => sum + part.length, 0))
  let offset = 0
  for (const part of parts) {
    out.set(part, offset)
    offset += part.length
  }
  return { body: out, contentType: `multipart/form-data; boundary=${boundary}` }
}

/**
 * Replaces the global fetch with a recorder that forwards every call to the real backend.
 *
 * @param unreachable send every call to a closed local port instead, to see how the screens
 *     behave when the server cannot be reached (a real connection failure, not a fake answer).
 */
export function recordCalls({ unreachable = false }: { unreachable?: boolean } = {}) {
  const calls: Call[] = []
  const recorder = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = new URL(String(input))
    let body: unknown = init?.body
    if (typeof body === 'string') {
      try {
        body = JSON.parse(body)
      } catch {
        /* keep the text */
      }
    }
    const call: Call = {
      method: init?.method ?? 'GET',
      path: url.pathname.replace(/^\/api/, '') + url.search,
      body,
      headers: { ...((init?.headers as Record<string, string> | undefined) ?? {}) },
    }
    calls.push(call)
    const target = unreachable ? `http://127.0.0.1:9${url.pathname}${url.search}` : url.toString()
    let response: Response
    try {
      const { body: sent, contentType } = await toNodeBody(init?.body)
      const headers = { ...((init?.headers as Record<string, string> | undefined) ?? {}) }
      if (contentType) headers['Content-Type'] = contentType
      response = await nodeFetch(target, { ...init, headers, body: sent })
    } catch (err) {
      call.error = String((err as Error)?.cause ?? err)
      throw err
    }
    call.status = response.status
    try {
      call.response = JSON.parse(await response.clone().text())
    } catch {
      /* not JSON (e.g. a PDF) */
    }
    return response
  })
  vi.stubGlobal('fetch', recorder)

  return {
    calls,
    callsTo(method: string, path: string | RegExp) {
      return calls.filter((call) => {
        const bare = call.path.split('?')[0]
        return call.method === method && (typeof path === 'string' ? bare === path : path.test(bare))
      })
    },
  }
}

export type Recorder = ReturnType<typeof recordCalls>
