// TC-15 · Verified replacement: valid case (FR-3.18–3.21, 3.23, 3.24)
// TC-16 · Verified replacement: rejected cases (FR-3.21–3.23, 3.25)
// Against the real backend: the request, the old-unit scan, the four rules, the photos and the
// second approver's confirmation all go to /replacements. Refused attempts are logged and flagged
// on the server on every run; completing a replacement is permanent, so that test runs only with
// E2E_DESTRUCTIVE=1.
import { screen, waitFor, within } from '@testing-library/react'
import type { UserEvent } from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'
import { renderApp } from './renderApp'
import { read, readAll, type UnitRow } from './realBackend'

const destructive = Boolean(import.meta.env.E2E_DESTRUCTIVE)

const photo = (name: string) => new File([new Uint8Array([0xff, 0xd8, 0xff])], name, { type: 'image/jpeg' })

interface Request {
  replacementId: string
  oldAssetId: string
  status: string
  requestedAt: string
}

/** The open request the screen opens first, the server's units, and its candidates. */
async function replacementData() {
  const requests = await read<Request[]>('custodian', '/replacements')
  const request = requests.find((entry) => entry.status === 'DRAFT' || entry.status === 'OLD_UNIT_VERIFIED')
  if (!request) return null
  const units = await readAll<UnitRow>('custodian', '/units')
  const old = units.find((unit) => unit.assetId === request.oldAssetId)!
  const sameItem = units.filter((unit) => unit.itemId === old.itemId && unit.assetId !== old.assetId)
  const candidates = await read<{ assetId: string }[]>(
    'custodian',
    `/replacements/candidates?requestId=${request.replacementId}`,
  )
  return { request, old, sameItem, candidates, requestDate: request.requestedAt.slice(0, 10) }
}

async function verifyOldScan(user: UserEvent, oldId: string) {
  const input = await screen.findByLabelText(/old unit’s asset id/i)
  await user.clear(input)
  await user.type(input, oldId)
  const verify = screen.getByRole('button', { name: /verify scan/i })
  await user.click(verify)
  // The request may already be verified from an earlier run, so wait for this scan's own answer
  // and for the screen to finish with it.
  await waitFor(() => expect(verify).toBeEnabled())
  expect(await screen.findByText('SCAN VERIFIED')).toBeInTheDocument()
}

async function prepare(user: UserEvent, newId: string, { photos = true, approver = true } = {}) {
  const input = screen.getByLabelText(/new unit’s asset id/i)
  await user.clear(input)
  await user.type(input, newId)
  if (photos) {
    await user.upload(screen.getByLabelText(/upload photo/i, { selector: '#replacement-old-photo' }), photo('old.jpg'))
    await user.upload(screen.getByLabelText(/upload photo/i, { selector: '#replacement-new-photo' }), photo('new.jpg'))
  }
  if (approver) {
    const picker = screen.getByLabelText(/second approver/i)
    await within(picker).findByRole('option', { name: 'Inventory Staff A' })
    await user.selectOptions(picker, 'usr_02')
  }
}

describe('TC-15 verified replacement: valid case', () => {
  it('the candidates are the server’s IN_STOCK, never-issued units of the same item delivered after the request', async (context) => {
    const data = await replacementData()
    if (!data) return context.skip('No replacement request is open on the server.')
    const expected = data.sameItem.filter(
      (unit) => unit.inventoryStatus === 'IN_STOCK' && !unit.issuedEver && (unit.deliveryDate ?? '') > data.requestDate,
    )
    expect(data.candidates.map((unit) => unit.assetId).sort()).toEqual(expected.map((unit) => unit.assetId).sort())

    await renderApp('/central/replacements')
    const list = (await screen.findByText(/candidates · in_stock, never issued/i)).parentElement!
    await waitFor(() =>
      expect(
        within(list)
          .queryAllByRole('button')
          .map((button) => button.querySelector('strong')?.textContent)
          .sort(),
      ).toEqual(data.candidates.map((unit) => unit.assetId).sort()),
    )
  })

  it('scanning a different unit than the old one is refused by the server; the right one is verified', async (context) => {
    const data = await replacementData()
    if (!data) return context.skip('No replacement request is open on the server.')
    const { user, backend } = await renderApp('/central/replacements')
    const input = await screen.findByLabelText(/old unit’s asset id/i)
    await user.clear(input)
    await user.type(input, data.sameItem[0]?.assetId ?? 'KB-9999')
    await user.click(screen.getByRole('button', { name: /verify scan/i }))
    await waitFor(() => expect(backend.callsTo('POST', /\/scan-old$/)[0]?.status).toBe(409))
    expect(await screen.findByText(`That is not the unit being replaced. Scan ${data.old.assetId}.`)).toBeInTheDocument()

    await verifyOldScan(user, data.old.assetId)
    expect(backend.callsTo('POST', /\/scan-old$/)[1].status).toBe(200)
  })

  it.skipIf(!destructive)('a valid candidate is verified, submitted with both photos and confirmed by the second approver’s own password', async (context) => {
    const data = await replacementData()
    if (!data || !data.candidates.length) return context.skip('No open request with a valid candidate.')
    const newId = data.candidates[0].assetId
    const { user, backend } = await renderApp('/central/replacements')
    await verifyOldScan(user, data.old.assetId)
    await prepare(user, newId)
    for (const rule of [/old unit set to retired/i, /new unit is in_stock/i, /delivery record dated after/i, /new asset id differs/i]) {
      expect(screen.getByText(rule).closest('li')!.querySelector('.bg-success')).not.toBeNull()
    }
    await user.click(screen.getByRole('button', { name: /submit for second approval/i }))
    await waitFor(() => expect(backend.callsTo('POST', /\/submit$/)[0]?.status).toBe(200))
    expect(backend.callsTo('POST', /\/verify-new$/)[0].body).toEqual({ newAssetId: newId })
    const form = backend.callsTo('POST', /\/submit$/)[0].body as FormData
    expect(form.get('secondApproverId')).toBe('usr_02')
    expect((form.get('oldPhoto') as File).type).toBe('image/jpeg')
    expect(await screen.findByText('Waiting for Inventory Staff A to confirm')).toBeInTheDocument()

    // A wrong password is refused by the real sign-in and does not sign the custodian out.
    await user.type(screen.getByLabelText(/inventory staff a’s password/i), 'wrong-password')
    await user.click(screen.getByRole('button', { name: /confirm as inventory staff a/i }))
    await waitFor(() => expect(backend.callsTo('POST', '/auth/login')[0]?.status).toBe(401))
    expect(screen.getByRole('navigation', { name: 'Main menu' })).toBeInTheDocument()
    expect(backend.callsTo('POST', /\/confirm$/)).toHaveLength(0)

    // The right password: the confirm goes out with the approver's session, not the custodian's.
    await user.type(screen.getByLabelText(/inventory staff a’s password/i), 'DevPassword1!')
    await user.click(screen.getByRole('button', { name: /confirm as inventory staff a/i }))
    await waitFor(() => expect(backend.callsTo('POST', /\/confirm$/)[0]?.status).toBe(200))
    const [login] = backend.callsTo('POST', '/auth/login').slice(-1)
    expect(login.body).toMatchObject({ userId: 'usr_02', portal: 'CENTRAL' })
    expect(login.headers.Authorization).toBeUndefined()
    expect(backend.callsTo('POST', /\/confirm$/)[0].headers.Authorization).toBe(
      `Bearer ${(login.response as { token: string }).token}`,
    )
    expect(await screen.findByText(/replacement complete\./i)).toBeInTheDocument()

    const units = await readAll<UnitRow>('custodian', '/units')
    expect(units.find((unit) => unit.assetId === data.old.assetId)?.inventoryStatus).toMatch(/RETIRED|IN_USE/)
    expect(units.find((unit) => unit.assetId === newId)).toMatchObject({ inventoryStatus: 'IN_USE', location: data.old.location })
  })
})

describe('TC-16 verified replacement: rejected cases', () => {
  /** Logs a refused attempt and returns the server's answer. */
  async function rejected(oldId: string, newId: string) {
    const { user, backend } = await renderApp('/central/replacements')
    await verifyOldScan(user, oldId)
    await prepare(user, newId, { photos: false, approver: false })
    expect(screen.queryByRole('button', { name: /submit for second approval/i })).not.toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: /log rejected attempt/i }))
    await waitFor(() => expect(backend.callsTo('POST', /\/verify-new$/)[0]?.status).toBe(422))
    const answer = backend.callsTo('POST', /\/verify-new$/)[0].response as {
      code: string
      fieldErrors: { field: string; message: string }[]
    }
    expect(answer.code).toBe('REPLACEMENT_RULE_FAILED')
    // The server's reasons are shown as its refusal and listed under the logged attempts.
    const reasons = await screen.findAllByText(answer.fieldErrors.map((entry) => entry.message).join(' '))
    expect(reasons.some((element) => element.closest('[role=alert]'))).toBe(true)
    expect(reasons).toHaveLength(2)
    return { user, rules: answer.fieldErrors.map((entry) => entry.field) }
  }

  it('(b) a previously issued unit is refused, logged and flagged in the Audit Queue', async (context) => {
    const data = await replacementData()
    const used = data?.sameItem.find((unit) => unit.issuedEver || unit.inventoryStatus !== 'IN_STOCK')
    if (!data || !used) return context.skip('No open request, or no previously issued unit of its item.')
    const { user, rules } = await rejected(data.old.assetId, used.assetId)
    expect(rules).toContain('NEW_UNUSED')
    await user.click(screen.getByRole('link', { name: /audit queue/i }))
    await user.click(await screen.findByRole('tab', { name: /rejected attempts/i }))
    expect(await screen.findByText(`Replacement rejected: ${used.assetId}`)).toBeInTheDocument()
  })

  it('(c) a unit delivered before the request is refused and names the rule', async (context) => {
    const data = await replacementData()
    const early = data?.sameItem.find(
      (unit) => unit.inventoryStatus === 'IN_STOCK' && !unit.issuedEver && (unit.deliveryDate ?? '') <= data.requestDate,
    )
    if (!data || !early) return context.skip('No unused unit of this item delivered before the request.')
    const { rules } = await rejected(data.old.assetId, early.assetId)
    expect(rules).toContain('DELIVERED_AFTER_REQUEST')
  })

  it('(d) the old unit’s own ID is refused and names the rule', async (context) => {
    const data = await replacementData()
    if (!data) return context.skip('No replacement request is open on the server.')
    const { rules } = await rejected(data.old.assetId, data.old.assetId)
    expect(rules).toContain('DIFFERENT_ID')
  })

  it('the custodian cannot pick themself as the second approver', async (context) => {
    if (!(await replacementData())) return context.skip('No replacement request is open on the server.')
    const { backend } = await renderApp('/central/replacements')
    const picker = within(await screen.findByLabelText(/second approver/i))
    await picker.findByRole('option', { name: 'Inventory Staff A' })
    // The list is the server's, with nothing but ids and names.
    const [approvers] = backend.callsTo('GET', '/users')
    for (const entry of approvers.response as object[]) expect(Object.keys(entry).sort()).toEqual(['id', 'name'])
    const options = picker
      .getAllByRole('option')
      .map((option) => (option as HTMLOptionElement).value)
    expect(options).not.toContain('usr_01')
    expect(options).toContain('usr_02')
  })

  it('a missing photo blocks submission and says which photo', async (context) => {
    const data = await replacementData()
    if (!data || !data.candidates.length) return context.skip('No open request with a valid candidate.')
    const { user } = await renderApp('/central/replacements')
    await verifyOldScan(user, data.old.assetId)
    await prepare(user, data.candidates[0].assetId, { photos: false })
    expect(screen.getByRole('button', { name: /submit for second approval/i })).toBeDisabled()
    expect(screen.getByText(/attach the old unit photo, attach the new unit photo/i)).toBeInTheDocument()
  })
})
