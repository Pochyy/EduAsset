// TC-23 · Passwords and session handling (front-end part of NFR-S2, S3, S5)
// TC-25 · Server-side rules and availability (front-end part of NFR-R3–R5)
// TC-29 · Generated forms (front-end part of FR-1.07, FR-3.17)
// Against the real backend.
import { screen, waitFor, within } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import { renderApp } from './renderApp'
import { accounts, PASSWORD, read, readAll, signIn, type UnitRow } from './realBackend'

describe('TC-23 passwords and session handling', () => {
  it('the password is typed into a masked field and is never kept in browser storage', async () => {
    const { user, backend } = await renderApp('/login', 'custodian', { signedIn: false })
    const password = screen.getByLabelText('Password')
    expect(password).toHaveAttribute('type', 'password')
    await user.type(screen.getByLabelText('Email'), accounts.custodian.email)
    await user.type(password, PASSWORD)
    await user.click(screen.getByRole('button', { name: /^sign in$/i }))
    await screen.findByRole('navigation', { name: 'Main menu' })

    const stored = [
      ...Object.keys(localStorage).map((key) => localStorage.getItem(key)),
      ...Object.keys(sessionStorage).map((key) => sessionStorage.getItem(key)),
    ].join('\n')
    expect(stored).not.toContain(PASSWORD)
    const answer = backend.callsTo('POST', '/auth/login')[0].response as { token: string }
    expect(localStorage.getItem('eduasset.token')).toBe(answer.token)
  })

  it('every API call carries the signed-in user’s token, and signing out removes it', async () => {
    const { token } = await signIn('custodian')
    const { user, backend } = await renderApp('/central/dashboard')
    const { calls } = backend
    expect(calls.length).toBeGreaterThan(0)
    for (const call of calls) expect(call.headers.Authorization).toBe(`Bearer ${token}`)

    const signOut =
      screen.queryByRole('button', { name: /sign out|log out/i }) ?? (await openAccountMenu(user))
    await user.click(signOut)
    await waitFor(() => expect(localStorage.getItem('eduasset.token')).toBeNull())
    expect(await screen.findByRole('button', { name: /^sign in$/i })).toBeInTheDocument()
  })
})

async function openAccountMenu(user: import('@testing-library/user-event').UserEvent) {
  const trigger = screen
    .getAllByRole('button')
    .find((button) => /property custodian|account|profile|menu/i.test(button.getAttribute('aria-label') ?? button.textContent ?? ''))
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

  it('when the server refuses a request, its reason is shown and the user keeps their input', async (context) => {
    // A recurring defect on a consumable: the screen allows it, the server refuses it (it has no
    // maintenance state to change).
    const consumable = (await readAll<UnitRow>('custodian', '/units')).find(
      (unit) => unit.labId === 'WIL-LAB-3' && unit.healthState === 'NOT_APPLICABLE' && unit.inventoryStatus !== 'RETIRED',
    )
    if (!consumable) context.skip('WIL Lab 3 has no consumable unit to report on.')
    const { user, backend } = await renderApp('/lab/incidents', 'labAssistant')
    await user.type(screen.getByLabelText(/asset id \(scan qr or type\)/i), consumable!.assetId)
    await user.click(screen.getByRole('button', { name: 'Defect' }))
    await user.click(screen.getByRole('checkbox', { name: /recurring defect/i }))
    await user.type(screen.getByLabelText('Description'), 'Streaks on every printed page')
    await user.upload(
      screen.getByLabelText(/upload photo/i),
      new File([new Uint8Array([0xff, 0xd8, 0xff])], 'streaks.jpg', { type: 'image/jpeg' }),
    )
    await user.click(screen.getByRole('button', { name: /submit report/i }))
    await user.click(within(await screen.findByRole('dialog')).getByRole('button', { name: /submit report/i }))

    await waitFor(() => expect(backend.callsTo('POST', '/incidents')[0]?.status).toBe(400))
    const refusal = backend.callsTo('POST', '/incidents')[0].response as { fieldErrors: { message: string }[] }
    expect(await screen.findByText(new RegExp(refusal.fieldErrors[0].message.replace(/[.()]/g, '\\$&')))).toBeInTheDocument()
    expect(screen.getByRole('dialog')).toBeInTheDocument()
    expect(screen.getByLabelText('Description')).toHaveValue('Streaks on every printed page')
  })

  it('if the server cannot be reached, the user is told and can retry', async () => {
    // Every call goes to a closed port: a real connection failure.
    await renderApp('/central/dashboard', 'custodian', { unreachable: true })
    const banner = await screen.findByRole('alert')
    expect(banner).toHaveTextContent(/cannot reach the eduasset server/i)
    expect(within(banner).getByRole('button', { name: /retry/i })).toBeInTheDocument()
  })
})

describe('TC-29 generated forms', () => {
  it('Download PR gets the real Purchase Requisition PDF from the server and opens it', async (context) => {
    const alerts = await read<{ itemId: string; name: string; status: string }[]>('custodian', '/reorder-alerts')
    const alert = alerts.find((row) => row.status === 'ALERT_PR_DRAFTED')
    if (!alert) context.skip('No item is at its reorder trigger, so no PR is drafted.')

    const tab = { location: { href: '' }, close: vi.fn() }
    const open = vi.spyOn(window, 'open').mockReturnValue(tab as unknown as Window)
    const { user, backend } = await renderApp('/central/alerts')
    const row = screen.getAllByRole('row').find((entry) => entry.textContent?.includes(alert!.name))!
    await user.click(within(row).getByRole('button', { name: /view pr/i }))
    const dialog = await screen.findByRole('dialog')
    for (const label of ['Item', 'Current stock', 'Days to depletion', 'Trigger (L + S)']) {
      expect(within(dialog).getByText(label)).toBeInTheDocument()
    }
    await user.click(within(dialog).getByRole('button', { name: /download pr/i }))
    await waitFor(() => expect(tab.location.href).toMatch(/^blob:/))
    expect(open).toHaveBeenCalledWith('', '_blank')
    const [print] = backend.callsTo('POST', `/items/${alert!.itemId}/purchase-requisition/print`)
    expect(print.status).toBe(200)
  })
})

describe('FR-4.09 monthly AI cap in policy settings', () => {
  async function openPolicy() {
    const rendered = await renderApp('/central/alerts')
    await rendered.user.click(screen.getByRole('button', { name: /policy settings/i }))
    return { ...rendered, dialog: await screen.findByRole('dialog', { name: /policy settings/i }) }
  }

  it('shows the server’s cap, and a negative amount is refused before anything is sent', async () => {
    const policy = await read<{ aiMonthlyCap: number }>('custodian', '/settings/policy')
    const { user, backend, dialog } = await openPolicy()
    const cap = within(dialog).getByLabelText(/monthly ai spending cap/i)
    expect(Number((cap as HTMLInputElement).value)).toBe(Number(policy.aiMonthlyCap))

    await user.clear(cap)
    await user.type(cap, '-5')
    await user.click(within(dialog).getByRole('button', { name: /save policy/i }))
    expect(within(dialog).getByText('Enter an amount from ₱0 to ₱1,000,000.')).toBeInTheDocument()
    expect(backend.callsTo('PUT', '/settings/policy')).toHaveLength(0)
  })

  it('the cap is saved with the policy (here unchanged, so the run leaves the policy as it was)', async () => {
    const policy = await read<{ aiMonthlyCap: number }>('custodian', '/settings/policy')
    const { user, backend, dialog } = await openPolicy()
    await user.click(within(dialog).getByRole('button', { name: /save policy/i }))
    await waitFor(() => expect(backend.callsTo('PUT', '/settings/policy')[0]?.status).toBe(200))
    const [saved] = backend.callsTo('PUT', '/settings/policy')
    expect((saved.body as { aiMonthlyCap: number }).aiMonthlyCap).toBe(Number(policy.aiMonthlyCap))
    expect((saved.response as { aiMonthlyCap: number }).aiMonthlyCap).toBe(Number(policy.aiMonthlyCap))
  })
})
