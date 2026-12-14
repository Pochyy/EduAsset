import { render, screen, waitFor } from '@testing-library/react'
import { expect } from 'vitest'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import App from '../App'
import { AppDataProvider } from '../context/AppDataContext'
import { AuthProvider } from '../context/AuthContext'
import { ToastProvider } from '../context/ToastContext'
import { recordCalls, storeSession, type TestUser } from './realBackend'

/**
 * Opens `route` against the real backend. With `as` and `signedIn`, it first signs in for real as
 * that seed account, then waits until the screens have loaded their live data.
 */
export async function renderApp(
  route: string,
  as: TestUser | null = 'custodian',
  { signedIn = true, unreachable = false }: { signedIn?: boolean; unreachable?: boolean } = {},
) {
  localStorage.clear()
  if (as && signedIn) await storeSession(as)
  const backend = recordCalls({ unreachable })
  const user = userEvent.setup()
  const view = render(
    <MemoryRouter initialEntries={[route]}>
      <AuthProvider>
        <AppDataProvider>
          <ToastProvider>
            <App />
          </ToastProvider>
        </AppDataProvider>
      </AuthProvider>
    </MemoryRouter>,
  )
  if (as && signedIn && !unreachable) {
    await waitFor(() => expect(backend.callsTo('GET', '/units').length).toBeGreaterThan(0))
    await waitFor(() => expect(screen.queryByText(/loading live data/i)).not.toBeInTheDocument(), {
      timeout: 60_000,
    })
  }
  return { ...view, user, backend }
}
