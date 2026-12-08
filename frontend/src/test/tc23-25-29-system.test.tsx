// TC-23 · Passwords and session handling (front-end part of NFR-S2, S3, S5)
// TC-25 · Server-side rules and availability (front-end part of NFR-R3–R5)
// TC-29 · Generated forms (front-end part of FR-1.07, FR-3.17)
import { screen, waitFor, within } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import { renderApp } from './renderApp'
import { error } from './fakeBackend'

describe('TC-23 passwords and session handling', () => {
  it('the password is typed into a masked field and is never kept in browser storage', async () => {
    const { user, backend } = await renderApp('/login', 'custodian', { signedIn: false })
    backend.on('POST', '/auth/login', { body: { token: 'jwt-abc', user: { id: 'usr_01', name: 'Property Custodian', role: 'CENTRAL_CUSTODIAN', portal: 'CENTRAL' } } })
    const password = screen.getByLabelText('Password')
    expect(password).toHaveAttribute('type', 'password')
    await user.type(screen.getByLabelText('Email'), 'custodian@cit.edu')
    await user.type(password, 'DevPassword1!')
    await user.click(screen.getByRole('button', { name: /^sign in$/i }))
    await screen.findByRole('navigation', { name: 'Main menu' })

    const stored = [...Object.keys(localStorage).map((key) => localStorage.getItem(key)), ...Object.keys(sessionStorage).map((key) => sessionStorage.getItem(key))].join('\n')
    expect(stored).not.toContain('DevPassword1!')
    expect(localStorage.getItem('eduasset.token')).toBe('jwt-abc')
  })

  it('every API call carries the signed-in user’s token, and signing out removes it', async () => {
    const { user } = await renderApp('/central/dashboard')
    const calls = (globalThis.fetch as unknown as { mock: { calls: [string, RequestInit][] } }).mock.calls
    expect(calls.length).toBeGreaterThan(0)
    for (const [, init] of calls) expect((init.headers as Record<string, string>).Authorization).toBe('Bearer test-token')

    const signOut = screen.queryByRole('button', { name: /sign out|log out/i }) ?? (await openAccountMenu(user))
    await user.click(signOut)
    await waitFor(() => expect(localStorage.getItem('eduasset.token')).toBeNull())
    expect(await screen.findByRole('button', { name: /^sign in$/i })).toBeInTheDocument()
  })
})

async function openAccountMenu(user: import('@testing-library/user-event').UserEvent) {
  const trigger = screen.getAllByRole('button').find((button) => /property custodian|account|profile|menu/i.test(button.getAttribute('aria-label') ?? button.textContent ?? ''))
  if (trigger) await user.click(trigger)
  return screen.findByRole(/menuitem|button/ as unknown as 'button', { name: /sign out|log out/i })
}

describe('TC-25 server-side rules and availability', () => {
  it('a requisition for 500 is stopped on screen and nothing is sent', async () => {
    const { user, backend } = await renderApp('/lab/requisition', 'labAssistant')
    const quantity = screen.getByLabelText(/^quantity/i)
    await user.clear(quantity)
    await user.type(quantity, '500')
    await user.click(screen.getByRole('button', { name: /submit/i }))
    expect(screen.getByText('Enter a whole number from 1 to 100.')).toBeInTheDocument()
    expect(backend.callsTo('POST', '/requisitions')).toHaveLength(0)
  })

  it('when the server refuses a request, its reason is shown to the user', async () => {
    const { user, backend } = await renderApp('/lab/requisition', 'labAssistant')
    backend.on('POST', '/requisitions', {
      status: 400,
      body: { status: 400, code: 'VALIDATION_FAILED', message: 'Request validation failed.', fieldErrors: [{ field: 'quantity', message: 'Must be at most 100.' }] },
    })
    const quantity = screen.getByLabelText(/^quantity/i)
    await user.clear(quantity)
    await user.type(quantity, '2')
    const justification = screen.queryByLabelText(/justification/i)
    if (justification) await user.type(justification, 'Extra printing for exam week.')
    await user.click(screen.getByRole('button', { name: /submit/i }))
    await waitFor(() => expect(backend.callsTo('POST', '/requisitions')).toHaveLength(1))
    expect(await screen.findByText(/must be at most 100/i)).toBeInTheDocument()
  })

  it('if the server cannot be reached, the user is told and can retry', async () => {
    await renderApp('/central/dashboard', 'custodian', {
      setup: (backend) => backend.on('GET', '/units', error(503, 'UNAVAILABLE', 'The database is waking up. Try again shortly.')),
    })
    const banner = await screen.findByRole('alert')
    expect(banner).toHaveTextContent(/the database is waking up/i)
    expect(within(banner).getByRole('button', { name: /retry/i })).toBeInTheDocument()
  })
})

describe('TC-29 generated forms', () => {
  it('Download PR asks the server for the Purchase Requisition PDF and opens it', async () => {
    const tab = { location: { href: '' }, close: vi.fn() }
    const open = vi.spyOn(window, 'open').mockReturnValue(tab as unknown as Window)
    const { user, backend } = await renderApp('/central/alerts', 'custodian', {
      setup: (backend) =>
        backend.on('POST', '/items/TNR/purchase-requisition/print', { blob: new Blob(['%PDF-1.7'], { type: 'application/pdf' }) }),
    })
    void backend
    const row = screen.getAllByRole('row').find((entry) => entry.textContent?.includes('HP LaserJet Toner'))!
    await user.click(within(row).getByRole('button', { name: /view pr/i }))
    const dialog = await screen.findByRole('dialog')
    for (const label of ['Item', 'Current stock', 'Days to depletion', 'Trigger (L + S)']) {
      expect(within(dialog).getByText(label)).toBeInTheDocument()
    }
    await user.click(within(dialog).getByRole('button', { name: /download pr/i }))
    await waitFor(() => expect(tab.location.href).toMatch(/^blob:/))
    expect(open).toHaveBeenCalledWith('', '_blank')
  })

  it('if the PDF cannot be made, the tab is closed and the user sees why', async () => {
    const tab = { location: { href: '' }, close: vi.fn() }
    vi.spyOn(window, 'open').mockReturnValue(tab as unknown as Window)
    const { user } = await renderApp('/central/alerts', 'custodian', {
      setup: (backend) => backend.on('POST', '/items/TNR/purchase-requisition/print', error(409, 'NO_ALERT', 'TNR is not at its reorder trigger.')),
    })
    const row = screen.getAllByRole('row').find((entry) => entry.textContent?.includes('HP LaserJet Toner'))!
    await user.click(within(row).getByRole('button', { name: /view pr/i }))
    await user.click(within(await screen.findByRole('dialog')).getByRole('button', { name: /download pr/i }))
    expect(await screen.findByText('TNR is not at its reorder trigger.')).toBeInTheDocument()
    expect(tab.close).toHaveBeenCalled()
  })
})
