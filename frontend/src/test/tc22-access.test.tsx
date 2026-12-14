// TC-22 · Role-based access and portal partition (NFR-S1, NFR-U3) — against the real backend
import { screen, waitFor, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { renderApp } from './renderApp'
import { accounts, loginAttempt, PASSWORD } from './realBackend'

const menuLabels = () =>
  within(screen.getAllByRole('navigation', { name: 'Main menu' })[0])
    .getAllByRole('link')
    .map((link) => link.textContent?.replace(/\d+$/, '').trim())

async function signInOnScreen(
  user: import('@testing-library/user-event').UserEvent,
  email: string,
  password: string,
  portal: 'Central Property' | 'WIL Lab' = 'Central Property',
) {
  if (portal === 'WIL Lab') await user.click(screen.getByRole('button', { name: /wil lab/i }))
  await user.type(screen.getByLabelText('Email'), email)
  await user.type(screen.getByLabelText('Password'), password)
  await user.click(screen.getByRole('button', { name: /^sign in$/i }))
}

describe('TC-22 role-based access and portal partition', () => {
  it('the Property Custodian sees every Central menu and no Lab menu', async () => {
    await renderApp('/central/dashboard', 'custodian')
    const labels = menuLabels()
    expect(labels).toEqual(
      expect.arrayContaining([
        'Dashboard',
        'Reorder Alerts',
        'Requisition Review',
        'Turnover Approval',
        'Master Ledger',
        'Repair & BER',
        'Replacements',
        'Reconciliation',
        'Audit Queue',
        'Receive New Items',
      ]),
    )
    expect(labels).not.toContain('Supply Requisition')
    expect(labels).not.toContain('Turnover Scan')
  })

  it('the second approver sees only Dashboard, Master Ledger and Replacements', async () => {
    await renderApp('/central/dashboard', 'secondApprover')
    expect(menuLabels()).toEqual(['Dashboard', 'Master Ledger', 'Replacements'])
  })

  it('the second approver is sent away from custodian-only screens', async () => {
    await renderApp('/central/audit', 'secondApprover')
    await waitFor(() => expect(screen.queryByRole('heading', { name: /audit queue/i })).not.toBeInTheDocument())
    expect(screen.getByRole('heading', { level: 1 })).not.toHaveTextContent(/audit/i)
  })

  it('the second approver sees the Master Ledger read-only', async () => {
    const { user } = await renderApp('/central/ledger', 'secondApprover')
    await user.click(screen.getAllByRole('button', { name: /view/i })[0])
    const panel = await screen.findByRole('dialog')
    expect(within(panel).queryByRole('button', { name: /reprint qr label/i })).not.toBeInTheDocument()
    expect(within(panel).queryByRole('button', { name: /change status/i })).not.toBeInTheDocument()
    expect(within(panel).queryByRole('button', { name: /save serial/i })).not.toBeInTheDocument()
  })

  it('a lab user sees only Lab menus', async () => {
    await renderApp('/lab/dashboard', 'labAssistant')
    expect(menuLabels()).toEqual([
      'Dashboard',
      'Supply Requisition',
      'Turnover Scan',
      'Report Incident',
      'Lab Inventory',
      'Work Orders',
    ])
  })

  it('a lab user who opens a Central address is sent back to the Lab portal', async () => {
    await renderApp('/central/audit', 'labAssistant')
    await waitFor(() => expect(menuLabels()).toContain('Supply Requisition'))
    expect(menuLabels()).not.toContain('Audit Queue')
  })

  it('a Central user who opens a Lab address is sent back to the Central portal', async () => {
    await renderApp('/lab/requisition', 'custodian')
    await waitFor(() => expect(menuLabels()).toContain('Audit Queue'))
  })

  it('a signed-out visitor is sent to the sign-in page', async () => {
    await renderApp('/central/dashboard', null)
    expect(await screen.findByRole('button', { name: /sign in/i })).toBeInTheDocument()
  })

  it('a session the server no longer accepts signs the user out', async () => {
    const { user } = await renderApp('/central/ledger', 'custodian')
    // The token stops being valid (as when it expires); the next server call is refused with 401.
    localStorage.setItem('eduasset.token', 'not-a-valid-token')
    await user.click(screen.getAllByRole('button', { name: /view/i })[0])
    expect(await screen.findByRole('button', { name: /^sign in$/i })).toBeInTheDocument()
  })

  it('a lab account cannot sign in to the Central portal and the server’s message is shown', async () => {
    const { user, backend } = await renderApp('/login', 'labAssistant', { signedIn: false })
    const server = await loginAttempt(accounts.labAssistant.email, PASSWORD, 'CENTRAL')
    expect(server.status).toBe(403)

    await signInOnScreen(user, accounts.labAssistant.email, PASSWORD)
    expect(await screen.findByText(server.body.message!)).toBeInTheDocument()
    expect(backend.callsTo('POST', '/auth/login')[0].body).toMatchObject({ portal: 'CENTRAL' })
    expect(screen.queryByRole('navigation', { name: 'Main menu' })).not.toBeInTheDocument()
  })

  it('a lab user’s lab comes from the server’s sign-in answer', async () => {
    const { user, backend } = await renderApp('/login', 'labAssistant', { signedIn: false })
    await signInOnScreen(user, accounts.labAssistant.email, PASSWORD, 'WIL Lab')
    await screen.findByRole('navigation', { name: 'Main menu' })

    const answer = backend.callsTo('POST', '/auth/login')[0].response as { user: { labId: string } }
    expect(answer.user.labId).toBe('WIL-LAB-3')
    expect(JSON.parse(localStorage.getItem('eduasset.auth') ?? '{}')).toMatchObject({ labId: answer.user.labId })
  })

  it('the technician account is refused at sign-in', async () => {
    const { user } = await renderApp('/login', 'labAssistant', { signedIn: false })
    const server = await loginAttempt('technician@cit.edu', PASSWORD, 'CENTRAL')
    expect(server.status).toBe(401)

    await signInOnScreen(user, 'technician@cit.edu', PASSWORD)
    expect(await screen.findByText(server.body.message!)).toBeInTheDocument()
    expect(screen.queryByRole('navigation', { name: 'Main menu' })).not.toBeInTheDocument()
  })
})
