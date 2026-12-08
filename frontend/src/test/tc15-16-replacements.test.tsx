// TC-15 · Verified replacement: valid case (FR-3.18–3.21, 3.23, 3.24)
// TC-16 · Verified replacement: rejected cases (FR-3.21–3.23, 3.25)
import { screen, waitFor, within } from '@testing-library/react'
import type { UserEvent } from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'
import { renderApp } from './renderApp'
import { error, users, type Call } from './fakeBackend'

const photo = (name: string) => new File([new Uint8Array([0xff, 0xd8])], name, { type: 'image/jpeg' })

/** The real login endpoint: checks the password and returns the account. */
const login = ({ body }: Call) => {
  const { email, password } = body as { email: string; password: string }
  const account = Object.values(users).find((entry) => entry.email === email)
  if (!account || password !== 'DevPassword1!') return error(401, 'INVALID_CREDENTIALS', 'Invalid email or password.')
  return { body: { token: 'other-token', user: { id: account.id, name: account.name, role: account.role, portal: account.portal.toUpperCase() } } }
}

async function prepare(user: UserEvent, newId: string, { photos = true, approver = true } = {}) {
  const input = screen.getByLabelText(/new unit’s asset id/i)
  await user.clear(input)
  await user.type(input, newId)
  if (photos) {
    await user.upload(screen.getByLabelText(/upload photo/i, { selector: '#replacement-old-photo' }), photo('old.jpg'))
    await user.upload(screen.getByLabelText(/upload photo/i, { selector: '#replacement-new-photo' }), photo('new.jpg'))
  }
  if (approver) await user.selectOptions(screen.getByLabelText(/second approver/i), 'usr_02')
}

const ruleRow = (text: RegExp) => screen.getByText(text).closest('li')!

describe('TC-15 verified replacement: valid case', () => {
  it('candidates are only IN_STOCK, never-issued keyboards delivered after the request', async () => {
    await renderApp('/central/replacements')
    const list = screen.getByText(/candidates · in_stock, never issued/i).parentElement!
    const ids = within(list).getAllByRole('button').map((button) => button.querySelector('strong')?.textContent)
    expect(ids.sort()).toEqual(['KB-0150', 'KB-0151', 'KB-0152', 'KB-0153', 'KB-0154'])
  })

  it('KB-0152 passes rules (a)–(d), and after the second approver confirms KB-0007 is RETIRED and KB-0152 IN_USE', async () => {
    const { user, backend } = await renderApp('/central/replacements')
    backend.on('POST', '/auth/login', login)
    await prepare(user, 'KB-0152')

    for (const rule of [/old unit set to retired/i, /new unit is in_stock/i, /delivery record dated after/i, /new asset id differs/i]) {
      expect(within(ruleRow(rule)).queryByText('•')).not.toBeInTheDocument()
      expect(ruleRow(rule).querySelector('.bg-success')).not.toBeNull()
    }
    await user.click(screen.getByRole('button', { name: /submit for second approval/i }))
    expect(await screen.findByText('Waiting for Inventory Staff A to confirm')).toBeInTheDocument()

    await user.type(screen.getByLabelText(/inventory staff a’s password/i), 'DevPassword1!')
    await user.click(screen.getByRole('button', { name: /confirm as inventory staff a/i }))
    expect(await screen.findByText(/replacement complete\./i)).toBeInTheDocument()

    // The approver's check went to the real login endpoint without the custodian's token.
    const check = backend.callsTo('POST', '/auth/login')[0]
    expect(check.body).toMatchObject({ email: 'inventory.staff@cit.edu', portal: 'CENTRAL' })
    const init = (globalThis.fetch as unknown as { mock: { calls: [string, RequestInit][] } }).mock.calls.find(([url]) => String(url).endsWith('/auth/login'))![1]
    expect((init.headers as Record<string, string>).Authorization).toBeUndefined()

    await user.click(screen.getByRole('link', { name: /master ledger/i }))
    const search = screen.getByLabelText(/search asset id or item/i)
    await user.type(search, 'KB-0007')
    expect(screen.getByText('KB-0007', { selector: 'span' }).closest('tr')).toHaveTextContent('RETIRED')
    await user.clear(search)
    await user.type(search, 'KB-0152')
    const row = screen.getByText('KB-0152', { selector: 'span' }).closest('tr')!
    expect(row).toHaveTextContent('IN_USE')
    expect(row).toHaveTextContent('WIL workstation 5')
  })
})

describe('TC-16 verified replacement: rejected cases', () => {
  async function rejected(newId: string) {
    const { user } = await renderApp('/central/replacements')
    await prepare(user, newId)
    expect(screen.queryByRole('button', { name: /submit for second approval/i })).not.toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: /log rejected attempt/i }))
    return { user }
  }

  it('(b) a previously issued unit is refused, logged and flagged in the Audit Queue', async () => {
    const { user } = await rejected('KB-0099')
    expect(await screen.findByText('Previously issued unit')).toBeInTheDocument()
    await user.click(screen.getByRole('link', { name: /audit queue/i }))
    await user.click(await screen.findByRole('tab', { name: /rejected attempts/i }))
    expect(await screen.findByText('Replacement rejected: KB-0099')).toBeInTheDocument()
  })

  it('(c) a unit delivered before the request is refused and names the rule', async () => {
    await rejected('KB-0101')
    expect(await screen.findByText('Delivery record predates the request')).toBeInTheDocument()
  })

  it('(d) the old unit’s own ID is refused and names the rule', async () => {
    await rejected('KB-0007')
    expect(await screen.findByText('Same asset ID as the old unit')).toBeInTheDocument()
  })

  it('the person who submitted cannot also confirm (same verifier)', async () => {
    const { user, backend } = await renderApp('/central/replacements')
    // Someone types the custodian's own credentials into the approver's box.
    backend.on('POST', '/auth/login', () => ({ body: { token: 't', user: { id: 'usr_01', name: 'Property Custodian', role: 'CENTRAL_CUSTODIAN', portal: 'CENTRAL' } } }))
    await prepare(user, 'KB-0152')
    await user.click(screen.getByRole('button', { name: /submit for second approval/i }))
    await user.type(screen.getByLabelText(/inventory staff a’s password/i), 'DevPassword1!')
    await user.click(screen.getByRole('button', { name: /confirm as inventory staff a/i }))
    expect(await screen.findByText('The second approver must be a different person from the one who submitted.')).toBeInTheDocument()
    expect(screen.queryByText(/replacement complete\./i)).not.toBeInTheDocument()
  })

  it('a wrong approver password is refused and does not sign the custodian out', async () => {
    const { user, backend } = await renderApp('/central/replacements')
    backend.on('POST', '/auth/login', login)
    await prepare(user, 'KB-0152')
    await user.click(screen.getByRole('button', { name: /submit for second approval/i }))
    await user.type(screen.getByLabelText(/inventory staff a’s password/i), 'wrong-password')
    await user.click(screen.getByRole('button', { name: /confirm as inventory staff a/i }))
    expect(await screen.findByText('Invalid email or password.')).toBeInTheDocument()
    await waitFor(() => expect(screen.getByRole('navigation', { name: 'Main menu' })).toBeInTheDocument())
    expect(screen.queryByText(/replacement complete\./i)).not.toBeInTheDocument()
  })

  it('the custodian cannot pick themself as the second approver', async () => {
    await renderApp('/central/replacements')
    const options = within(screen.getByLabelText(/second approver/i)).getAllByRole('option').map((option) => (option as HTMLOptionElement).value)
    expect(options).not.toContain('usr_01')
    expect(options).toContain('usr_02')
  })

  it('a missing photo blocks submission and says which photo', async () => {
    const { user } = await renderApp('/central/replacements')
    await prepare(user, 'KB-0152', { photos: false })
    expect(screen.getByRole('button', { name: /submit for second approval/i })).toBeDisabled()
    expect(screen.getByText(/attach the old unit photo, attach the new unit photo/i)).toBeInTheDocument()
  })
})
