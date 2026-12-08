import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useState,
  type ReactNode,
} from 'react'
import type { AuthUser, Portal, Role } from '../types'
import { seed } from '../data/seed'
import { get, post, setUnauthorizedHandler, tokenStore } from '../lib/api'

const STORAGE_KEY = 'eduasset.auth'

interface AuthContextValue {
  user: AuthUser | null
  /** Signs in against POST /auth/login. Throws an ApiError on a bad account or wrong portal. */
  login: (email: string, password: string, portal: Portal) => Promise<AuthUser>
  logout: () => void
}

const AuthContext = createContext<AuthContextValue | null>(null)

interface UserDto {
  id: string
  name: string
  role: Role
  portal: 'CENTRAL' | 'LAB' | null
}

interface LoginResponse {
  token: string
  user: UserDto
}

/** The API's user has no email or lab; both come from the login form and the shared seed file. */
function toAuthUser(dto: UserDto, email: string, fallbackPortal: Portal): AuthUser {
  const seedUser = seed.users.find((u) => u.email.toLowerCase() === email.toLowerCase()) as
    | (typeof seed.users)[number] & { labId?: string }
    | undefined
  return {
    id: dto.id,
    name: dto.name,
    email,
    role: dto.role,
    portal: dto.portal === 'CENTRAL' ? 'central' : dto.portal === 'LAB' ? 'lab' : fallbackPortal,
    labId: seedUser?.labId ?? null,
  }
}

function readStored(): AuthUser | null {
  try {
    if (!tokenStore.get()) return null
    const raw = localStorage.getItem(STORAGE_KEY)
    if (!raw) return null
    const parsed = JSON.parse(raw) as Partial<AuthUser>
    if (!parsed.id || !parsed.portal || (parsed.portal !== 'central' && parsed.portal !== 'lab')) {
      return null
    }
    return parsed as AuthUser
  } catch {
    return null
  }
}

export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<AuthUser | null>(() => readStored())

  const logout = useCallback(() => {
    tokenStore.clear()
    setUser(null)
  }, [])

  useEffect(() => {
    if (user) localStorage.setItem(STORAGE_KEY, JSON.stringify(user))
    else localStorage.removeItem(STORAGE_KEY)
  }, [user])

  // An expired or rejected token signs the user out.
  useEffect(() => {
    setUnauthorizedHandler(logout)
    return () => setUnauthorizedHandler(null)
  }, [logout])

  // On reload, confirm the stored token is still valid.
  useEffect(() => {
    if (!tokenStore.get()) return
    get<UserDto>('/auth/me').catch(() => undefined)
  }, [])

  const value = useMemo<AuthContextValue>(
    () => ({
      user,
      login: async (email, password, portal) => {
        const res = await post<LoginResponse>('/auth/login', {
          email,
          password,
          portal: portal === 'central' ? 'CENTRAL' : 'LAB',
        })
        tokenStore.set(res.token)
        const next = toAuthUser(res.user, email, portal)
        setUser(next)
        return next
      },
      logout,
    }),
    [user, logout],
  )

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}

export function useAuth() {
  const context = useContext(AuthContext)
  if (!context) throw new Error('useAuth must be used inside AuthProvider')
  return context
}
