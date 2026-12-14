// TC-22 · Role-based access and portal partition (NFR-S1, NFR-U3)
import { screen, waitFor, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { renderApp } from './renderApp'
import { error } from './fakeBackend'

const menuLabels = () =>
  within(screen.getAllByRole('navigation', { name: 'Main menu' })[0])
    .getAllByRole('link')
    .map((link) => link.textContent?.replace(/\d+$/, '').trim())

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
    const labels = menuLabels()
    expect(labels).toEqual([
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

  it('an expired session signs the user out', async () => {
    const { backend, user } = await renderApp('/central/ledger', 'custodian')
    backend.on('GET', '/units', error(401, 'UNAUTHORIZED', 'Token expired.'))
    backend.on('GET', /^\/units\//, error(401, 'UNAUTHORIZED', 'Token expired.'))
    await user.click(screen.getAllByRole('button', { name: /view/i })[0])
    expect(await screen.findByRole('button', { name: /sign in/i })).toBeInTheDocument()
  })

  it('a lab account cannot sign in to the Central portal and the server message is shown', async () => {
    const { backend, user } = await renderApp('/login', 'labAssistant', { signedIn: false })
    backend.on('POST', '/auth/login', error(403, 'WRONG_PORTAL', 'This account does not have access to the CENTRAL portal.'))
    await user.type(screen.getByLabelText('Email'), 'lab.assistant@cit.edu')
    await user.type(screen.getByLabelText('Password'), 'DevPassword1!')
    await user.click(screen.getByRole('button', { name: /^sign in$/i }))
    expect(await screen.findByText(/does not have access to the CENTRAL portal/i)).toBeInTheDocument()
    expect(backend.callsTo('POST', '/auth/login')[0].body).toMatchObject({ portal: 'CENTRAL' })
  })

  it('a lab user’s lab comes from the server’s sign-in answer, not from local data', async () => {
    // WIL-LAB-2 is in no local file, so the only place the screen can learn it from is the server.
    const { backend, user } = await renderApp('/login', 'labAssistant', { signedIn: false })
    backend.on('POST', '/auth/login', {
      body: { token: 'jwt-lab', user: { id: 'usr_09', name: 'New Lab Assistant', role: 'LAB_ASSISTANT', portal: 'LAB', labId: 'WIL-LAB-2' } },
    })
    await user.click(screen.getByRole('button', { name: /wil lab/i }))
    await user.type(screen.getByLabelText('Email'), 'new.assistant@cit.edu')
    await user.type(screen.getByLabelText('Password'), 'DevPassword1!')
    await user.click(screen.getByRole('button', { name: /^sign in$/i }))
    await screen.findByRole('navigation', { name: 'Main menu' })
    expect(JSON.parse(localStorage.getItem('eduasset.auth') ?? '{}')).toMatchObject({ labId: 'WIL-LAB-2' })
  })

  it('the technician account is refused at sign-in', async () => {
    const { backend, user } = await renderApp('/login', 'labAssistant', { signedIn: false })
    backend.on('POST', '/auth/login', error(401, 'INVALID_CREDENTIALS', 'Invalid email or password.'))
    await user.type(screen.getByLabelText('Email'), 'technician@cit.edu')
    await user.type(screen.getByLabelText('Password'), 'DevPassword1!')
    await user.click(screen.getByRole('button', { name: /^sign in$/i }))
    expect(await screen.findByText(/invalid email or password/i)).toBeInTheDocument()
    expect(screen.queryByRole('navigation', { name: 'Main menu' })).not.toBeInTheDocument()
  })
})
