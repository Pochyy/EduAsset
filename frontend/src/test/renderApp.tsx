import { render, screen, waitFor } from '@testing-library/react'
import { expect } from 'vitest'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import App from '../App'
import { AppDataProvider } from '../context/AppDataContext'
import { AuthProvider } from '../context/AuthContext'
import { ToastProvider } from '../context/ToastContext'
import { fakeBackend, type TestUser } from './fakeBackend'

/** Signs in as `as`, opens `route`, and waits until the live data has loaded. */
export async function renderApp(
  route: string,
  as: TestUser | null = 'custodian',
  {
    signedIn = true,
    setup,
  }: { signedIn?: boolean; setup?: (backend: ReturnType<typeof fakeBackend>) => void } = {},
) {
  const backend = as ? fakeBackend(as) : null
  if (backend && setup) setup(backend)
  if (!signedIn) localStorage.clear()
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
  if (backend && signedIn) {
    await waitFor(() => expect(backend.callsTo('GET', '/units').length).toBeGreaterThan(0))
    await waitFor(() => expect(screen.queryByText(/loading live data/i)).not.toBeInTheDocument())
  }
  return { ...view, user, backend: backend! }
}
