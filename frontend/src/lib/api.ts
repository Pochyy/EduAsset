// Thin client for the EduAsset Spring Boot API (docs/API-CONTRACT.md).
// Base URL comes from VITE_API_URL; local dev defaults to the backend on :8080.

export const API_BASE: string =
  (import.meta.env.VITE_API_URL as string | undefined)?.replace(/\/$/, '') ??
  'http://localhost:8080/api'

const TOKEN_KEY = 'eduasset.token'

export const tokenStore = {
  get: () => localStorage.getItem(TOKEN_KEY),
  set: (token: string) => localStorage.setItem(TOKEN_KEY, token),
  clear: () => localStorage.removeItem(TOKEN_KEY),
}

export interface FieldError {
  field: string
  message: string
}

/** The contract's single error shape, plus a network-failure case (status 0). */
export class ApiError extends Error {
  readonly status: number
  readonly code: string
  readonly fieldErrors: FieldError[]
  readonly body: unknown

  constructor(status: number, code: string, message: string, fieldErrors: FieldError[] = [], body?: unknown) {
    super(message)
    this.status = status
    this.code = code
    this.fieldErrors = fieldErrors
    this.body = body
  }
}

/** Called when the backend rejects the token, so the app can sign the user out. */
let onUnauthorized: (() => void) | null = null
export function setUnauthorizedHandler(handler: (() => void) | null) {
  onUnauthorized = handler
}

type Body = Record<string, unknown> | unknown[] | FormData | undefined

/**
 * @param options.token send this session instead of the signed-in user's, e.g. a second
 *     approver confirming at the custodian's screen (FR-3.23)
 */
export async function api<T>(method: string, path: string, body?: Body, options: { token?: string } = {}): Promise<T> {
  // Only Authorization and Content-Type are allowed by the backend's CORS config.
  const headers: Record<string, string> = {}
  const token = options.token ?? tokenStore.get()
  if (token) headers.Authorization = `Bearer ${token}`

  let payload: BodyInit | undefined
  if (body instanceof FormData) payload = body
  else if (body !== undefined) {
    headers['Content-Type'] = 'application/json'
    payload = JSON.stringify(body)
  }

  let response: Response
  try {
    response = await fetch(`${API_BASE}${path}`, { method, headers, body: payload })
  } catch {
    throw new ApiError(0, 'NETWORK', `Cannot reach the EduAsset server at ${API_BASE}. Is the backend running?`)
  }

  const text = await response.text()
  let data: unknown = undefined
  if (text) {
    try {
      data = JSON.parse(text)
    } catch {
      data = text
    }
  }

  if (!response.ok) {
    const err = (data && typeof data === 'object' ? data : {}) as {
      code?: string
      message?: string
      fieldErrors?: FieldError[]
    }
    if (response.status === 401 && token && !options.token && onUnauthorized) onUnauthorized()
    throw new ApiError(
      response.status,
      err.code ?? `HTTP_${response.status}`,
      err.message ?? `Request failed (${response.status}).`,
      err.fieldErrors ?? [],
      data,
    )
  }

  return data as T
}

export const get = <T>(path: string) => api<T>('GET', path)
export const post = <T>(path: string, body?: Body) => api<T>('POST', path, body)
export const put = <T>(path: string, body?: Body) => api<T>('PUT', path, body)
export const patch = <T>(path: string, body?: Body) => api<T>('PATCH', path, body)

interface Page<T> {
  content: T[]
  page: number
  size: number
  totalElements: number
  totalPages: number
}

/** Reads every page of a paged list endpoint (the backend caps a page at 100). */
export async function getAllPages<T>(path: string): Promise<T[]> {
  const sep = path.includes('?') ? '&' : '?'
  const out: T[] = []
  for (let page = 0; ; page++) {
    const res = await get<Page<T>>(`${path}${sep}page=${page}&size=100`)
    out.push(...res.content)
    if (page + 1 >= res.totalPages) return out
  }
}

/** Calls an endpoint that returns a file (e.g. a PDF) and opens it in a new tab. */
export async function openFile(method: string, path: string, body?: Record<string, unknown>): Promise<void> {
  const headers: Record<string, string> = {}
  const token = tokenStore.get()
  if (token) headers.Authorization = `Bearer ${token}`
  if (body !== undefined) headers['Content-Type'] = 'application/json'
  // Open the tab before the await so the popup blocker treats it as user-initiated.
  const tab = window.open('', '_blank')
  let response: Response
  try {
    response = await fetch(`${API_BASE}${path}`, {
      method,
      headers,
      body: body === undefined ? undefined : JSON.stringify(body),
    })
  } catch {
    tab?.close()
    throw new ApiError(0, 'NETWORK', `Cannot reach the EduAsset server at ${API_BASE}.`)
  }
  if (!response.ok) {
    tab?.close()
    let message = `Request failed (${response.status}).`
    try {
      const err = (await response.json()) as { message?: string; code?: string }
      if (err.message) message = err.message
    } catch {
      /* not JSON */
    }
    throw new ApiError(response.status, `HTTP_${response.status}`, message)
  }
  const url = URL.createObjectURL(await response.blob())
  if (tab) tab.location.href = url
  else window.open(url, '_blank')
  window.setTimeout(() => URL.revokeObjectURL(url), 60_000)
}

export interface VerifiedUser {
  id: string
  name: string
  role: string
  portal: 'CENTRAL' | 'LAB' | null
  /** The session the check produced, for one action taken as this person. Never stored. */
  token?: string
}

/**
 * Checks another person's user ID and password against POST /auth/login without touching the
 * signed-in session: no token is stored and a wrong password does not sign the current user out.
 * Used for the two-person rule, where the second approver confirms at the custodian's screen.
 */
export async function verifyCredentials(
  userId: string,
  password: string,
  portal: 'CENTRAL' | 'LAB',
): Promise<VerifiedUser> {
  let response: Response
  try {
    response = await fetch(`${API_BASE}/auth/login`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ userId, password, portal }),
    })
  } catch {
    throw new ApiError(0, 'NETWORK', `Cannot reach the EduAsset server at ${API_BASE}.`)
  }
  const data = (await response.json().catch(() => ({}))) as {
    user?: VerifiedUser
    token?: string
    code?: string
    message?: string
    fieldErrors?: FieldError[]
  }
  if (!response.ok || !data.user) {
    throw new ApiError(
      response.status,
      data.code ?? `HTTP_${response.status}`,
      data.message ?? 'Sign-in failed.',
      data.fieldErrors ?? [],
      data,
    )
  }
  return { ...data.user, token: data.token }
}

/** A human-readable message for a failed call, preferring the first field error. */
export function errorMessage(error: unknown): string {
  if (error instanceof ApiError) {
    const field = error.fieldErrors[0]
    return field ? `${field.field}: ${field.message}` : error.message
  }
  return error instanceof Error ? error.message : 'Something went wrong.'
}
