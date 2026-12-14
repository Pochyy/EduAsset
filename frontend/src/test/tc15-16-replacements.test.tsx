// TC-15 · Verified replacement: valid case (FR-3.18–3.21, 3.23, 3.24)
// TC-16 · Verified replacement: rejected cases (FR-3.21–3.23, 3.25)
// Against the real backend. The candidates come from the server's units and the second approver's
// password is checked by the real sign-in endpoint. The replacement itself still completes in the
// browser only: the replacement endpoints do not exist yet (GAP-REPORT G5).
import { screen, waitFor, within } from '@testing-library/react'
import type { UserEvent } from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'
import { seed } from '../data/seed'
import { renderApp } from './renderApp'
import { readAll, type UnitRow } from './realBackend'

const photo = (name: string) => new File([new Uint8Array([0xff, 0xd8])], name, { type: 'image/jpeg' })

// The open replacement request the screen works on (it has no server endpoint yet).
const request = seed.replacements.find((entry) => entry.replacementId === 'RR-0043') ?? seed.replacements[0]
const OLD_ID = request.oldAssetId
const REQUEST_DATE = request.requestedAt.slice(0, 10)

/** The server's units, and the ones the contract allows as replacements for the old unit. */
async function replacementData() {
  const units = await readAll<UnitRow>('custodian', '/units')
  const old = units.find((unit) => unit.assetId === OLD_ID)!
  const sameItem = units.filter((unit) => unit.itemId === old.itemId && unit.assetId !== OLD_ID)
  const candidates = sameItem.filter(
    (unit) => unit.inventoryStatus === 'IN_STOCK' && !unit.issuedEver && (unit.deliveryDate ?? '') > REQUEST_DATE,
  )
  return { old, sameItem, candidates }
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
  it('the candidates are exactly the server’s IN_STOCK, never-issued units of the same item delivered after the request', async () => {
    const { candidates } = await replacementData()
    await renderApp('/central/replacements')
    const list = screen.getByText(/candidates · in_stock, never issued/i).parentElement!
    const shown = within(list)
      .queryAllByRole('button')
      .map((button) => button.querySelector('strong')?.textContent)
    expect(shown.sort()).toEqual(candidates.map((unit) => unit.assetId).sort())
  })

  it('a valid candidate passes rules (a)–(d); after the second approver confirms with their real password, old is RETIRED and new IN_USE', async (context) => {
    const { old, candidates } = await replacementData()
    if (!candidates.length) context.skip('The database has no valid replacement candidate left.')
    const newId = candidates[0].assetId
    const { user, backend } = await renderApp('/central/replacements')
    await prepare(user, newId)

    for (const rule of [/old unit set to retired/i, /new unit is in_stock/i, /delivery record dated after/i, /new asset id differs/i]) {
      expect(ruleRow(rule).querySelector('.bg-success')).not.toBeNull()
    }
    await user.click(screen.getByRole('button', { name: /submit for second approval/i }))
    expect(await screen.findByText('Waiting for Inventory Staff A to confirm')).toBeInTheDocument()

    await user.type(screen.getByLabelText(/inventory staff a’s password/i), 'DevPassword1!')
    await user.click(screen.getByRole('button', { name: /confirm as inventory staff a/i }))
    expect(await screen.findByText(/replacement complete\./i)).toBeInTheDocument()

    // The approver's password went to the real sign-in endpoint, without the custodian's token.
    const [check] = backend.callsTo('POST', '/auth/login')
    expect(check.body).toMatchObject({ email: 'inventory.staff@cit.edu', portal: 'CENTRAL' })
    expect(check.headers.Authorization).toBeUndefined()
    expect(check.status).toBe(200)

    await user.click(screen.getByRole('link', { name: /master ledger/i }))
    const search = screen.getByLabelText(/search asset id or item/i)
    await user.type(search, OLD_ID)
    expect(screen.getByText(OLD_ID, { selector: 'span' }).closest('tr')).toHaveTextContent('RETIRED')
    await user.clear(search)
    await user.type(search, newId)
    const row = screen.getByText(newId, { selector: 'span' }).closest('tr')!
    expect(row).toHaveTextContent('IN_USE')
    expect(row).toHaveTextContent(old.location)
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

  it('(b) a previously issued unit is refused, logged and flagged in the Audit Queue', async (context) => {
    const { sameItem } = await replacementData()
    const used = sameItem.find((unit) => unit.issuedEver || unit.inventoryStatus !== 'IN_STOCK')
    if (!used) context.skip('The database has no previously issued unit of this item.')
    const { user } = await rejected(used!.assetId)
    expect(await screen.findByText('Previously issued unit')).toBeInTheDocument()
    await user.click(screen.getByRole('link', { name: /audit queue/i }))
    await user.click(await screen.findByRole('tab', { name: /rejected attempts/i }))
    expect(await screen.findByText(`Replacement rejected: ${used!.assetId}`)).toBeInTheDocument()
  })

  it('(c) a unit delivered before the request is refused and names the rule', async (context) => {
    const { sameItem } = await replacementData()
    const early = sameItem.find(
      (unit) => unit.inventoryStatus === 'IN_STOCK' && !unit.issuedEver && (unit.deliveryDate ?? '') <= REQUEST_DATE,
    )
    if (!early) context.skip('The database has no unused unit of this item delivered before the request.')
    await rejected(early!.assetId)
    expect(await screen.findByText('Delivery record predates the request')).toBeInTheDocument()
  })

  it('(d) the old unit’s own ID is refused and names the rule', async () => {
    await rejected(OLD_ID)
    expect(await screen.findByText('Same asset ID as the old unit')).toBeInTheDocument()
  })

  it('a wrong approver password is refused by the server and does not sign the custodian out', async (context) => {
    const { candidates } = await replacementData()
    if (!candidates.length) context.skip('The database has no valid replacement candidate left.')
    const { user, backend } = await renderApp('/central/replacements')
    await prepare(user, candidates[0].assetId)
    await user.click(screen.getByRole('button', { name: /submit for second approval/i }))
    await user.type(screen.getByLabelText(/inventory staff a’s password/i), 'wrong-password')
    await user.click(screen.getByRole('button', { name: /confirm as inventory staff a/i }))

    await waitFor(() => expect(backend.callsTo('POST', '/auth/login')[0]?.status).toBe(401))
    const answer = backend.callsTo('POST', '/auth/login')[0].response as { message: string }
    expect(await screen.findByText(answer.message)).toBeInTheDocument()
    expect(screen.getByRole('navigation', { name: 'Main menu' })).toBeInTheDocument()
    expect(screen.queryByText(/replacement complete\./i)).not.toBeInTheDocument()
  })

  it('the custodian cannot pick themself as the second approver', async () => {
    await renderApp('/central/replacements')
    const options = within(screen.getByLabelText(/second approver/i))
      .getAllByRole('option')
      .map((option) => (option as HTMLOptionElement).value)
    expect(options).not.toContain('usr_01')
    expect(options).toContain('usr_02')
  })

  it('a missing photo blocks submission and says which photo', async (context) => {
    const { candidates } = await replacementData()
    if (!candidates.length) context.skip('The database has no valid replacement candidate left.')
    const { user } = await renderApp('/central/replacements')
    await prepare(user, candidates[0].assetId, { photos: false })
    expect(screen.getByRole('button', { name: /submit for second approval/i })).toBeDisabled()
    expect(screen.getByText(/attach the old unit photo, attach the new unit photo/i)).toBeInTheDocument()
  })
})
