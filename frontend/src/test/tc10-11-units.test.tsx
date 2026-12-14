// TC-10 · Unit identity, QR labels and lot records (FR-3.01–3.06, FR-3.28)
// TC-11 · Status state machine and delivery-linked entry (FR-3.07–3.09)
// Against the real backend. Receive Items, lots and the status control still save in the browser
// only (no server endpoint yet, GAP-REPORT G1–G3); the units they work on come from the server.
import { screen, waitFor, within } from '@testing-library/react'
import type { UserEvent } from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import { renderApp } from './renderApp'
import { read, readAll, type UnitRow } from './realBackend'

async function openUnit(user: UserEvent, assetId: string) {
  const search = screen.getByLabelText(/search asset id or item/i)
  await user.clear(search)
  await user.type(search, assetId)
  const row = screen.getByText(assetId, { selector: 'span' }).closest('tr')!
  await user.click(within(row).getByRole('button', { name: /view/i }))
  return screen.findByRole('dialog')
}

async function receiveManually(
  user: UserEvent,
  { delivery, name, category, quantity, cost }: { delivery: string; name: string; category: string; quantity: string; cost?: string },
) {
  await user.selectOptions(screen.getByLabelText(/delivery receipt/i), delivery)
  await user.click(screen.getByRole('button', { name: 'Continue' }))
  await user.click(screen.getByRole('button', { name: /register manually/i }))
  await user.type(screen.getByLabelText('Item name (edit if wrong)'), name)
  await user.selectOptions(screen.getByLabelText('Category (fixed list)'), category)
  await user.type(screen.getByLabelText('Quantity (typed by staff)'), quantity)
  if (cost) await user.type(screen.getByLabelText('Unit cost (₱, optional)'), cost)
  await user.click(screen.getByRole('checkbox', { name: /i checked the item name/i }))
  await user.click(screen.getByRole('button', { name: /confirm & save/i }))
}

/** A unit currently in `status` on the server, or fail with a clear reason. */
async function unitIn(status: string, filter: (unit: UnitRow) => boolean = () => true) {
  const units = await readAll<UnitRow>('custodian', '/units')
  const unit = units.find((entry) => entry.inventoryStatus === status && filter(entry))
  if (!unit) throw new Error(`No unit is ${status} in the database, so this rule cannot be checked.`)
  return unit
}

// Tests that change the real database for good (intake adds units and lots; RETIRED is final, and an
// IN_STOCK unit put into use stops being a replacement candidate) run only when asked:
// E2E_DESTRUCTIVE=1 npm test.
const destructive = Boolean(import.meta.env.E2E_DESTRUCTIVE)

describe('TC-10 unit identity, QR labels and lot records', () => {
  it.skipIf(!destructive)('receiving 5 keyboards from DR-118 creates 5 IN_STOCK units, each with its own asset ID and QR label', async () => {
    const { user } = await renderApp('/central/receive')
    await receiveManually(user, { delivery: 'DR-118', name: 'Keyboard (USB)', category: 'Durable · Peripheral', quantity: '5' })

    expect(await screen.findByText('5 unit records ready.')).toBeInTheDocument()
    const labels = document.querySelectorAll('.ea-qr-label')
    expect(labels).toHaveLength(5)
    const ids = [...labels].map((label) => label.querySelector('strong')!.textContent!)
    expect(new Set(ids).size).toBe(5)
    ids.forEach((id) => expect(id).toMatch(/^KB-\d{4}$/))
    // The server saved them: IN_STOCK and linked to DR-118 (FR-3.07, FR-4.08).
    const saved = (await readAll<UnitRow>('custodian', '/units')).filter((unit) => ids.includes(unit.assetId))
    expect(saved).toHaveLength(5)
    saved.forEach((unit) => {
      expect(unit.inventoryStatus).toBe('IN_STOCK')
      expect(unit.deliveryRecordId).toBe('DR-118')
    })
    labels.forEach((label) => {
      expect(label.querySelector('svg, canvas, img')).not.toBeNull()
      expect(label).toHaveTextContent('IN_STOCK · DR-118')
    })

    await user.click(screen.getByRole('link', { name: /master ledger/i }))
    const panel = await openUnit(user, ids[0])
    expect(within(panel).getByText('DR-118')).toBeInTheDocument()
    expect(within(panel).getByText(/^in[ _]stock$/i, { selector: 'dd' })).toBeInTheDocument()
  })

  it.skipIf(!destructive)('10 reams of bond paper are recorded as one lot with 10 on hand and no QR codes', async () => {
    const { user } = await renderApp('/central/receive')
    await receiveManually(user, { delivery: 'PO-2026-0031', name: 'Bond paper A4 (ream)', category: 'Consumable · Paper', quantity: '10' })

    expect(await screen.findByText(/10 reams in one lot ready/i)).toBeInTheDocument()
    expect(screen.getByText('Quantity on hand').nextElementSibling).toHaveTextContent('10 reams')
    expect(document.querySelectorAll('.ea-qr-label')).toHaveLength(0)
  })

  it('a unit cannot be received without a delivery record', async () => {
    const { user } = await renderApp('/central/receive')
    await user.click(screen.getByRole('button', { name: 'Continue' }))
    expect(screen.getByText(/select the delivery record/i)).toBeInTheDocument()
    expect(screen.queryByText(/upload one item type/i)).not.toBeInTheDocument()
  })

  /** A lot with stock on the server, as the Lots tab shows it. */
  async function openLots() {
    const lots = await read<Array<{ lotId: string; qtyOnHand: number }>>('labAssistant', '/lots')
    const lot = lots.find((entry) => entry.qtyOnHand >= 1)
    if (!lot) throw new Error('No lot has stock left to issue from.')
    const rendered = await renderApp('/lab/inventory', 'labAssistant')
    await rendered.user.click(screen.getByRole('tab', { name: /lots/i }))
    const lotRow = () => screen.getByText(lot.lotId).closest('tr')!
    const onHand = () => Number(lotRow().textContent!.match(/(\d+) \S+ on hand/)![1])
    return { ...rendered, lot, lotRow, onHand }
  }

  async function tryIssue(user: UserEvent, lotRow: () => HTMLElement, quantity: number) {
    await user.click(within(lotRow()).getByRole('button', { name: 'Issue' }))
    const dialog = await screen.findByRole('dialog')
    const qty = within(dialog).getByLabelText(/quantity to issue/i)
    await user.clear(qty)
    await user.type(qty, String(quantity))
    await user.click(within(dialog).getByRole('button', { name: /issue quantity/i }))
    return dialog
  }

  it('a lot shows the server’s quantity, and issuing more than is on hand is refused without sending anything', async () => {
    const { user, backend, lot, lotRow, onHand } = await openLots()
    expect(onHand()).toBe(lot.qtyOnHand)
    const dialog = await tryIssue(user, lotRow, lot.qtyOnHand + 1)
    expect(within(dialog).getByText(new RegExp(`whole number from 1 to ${lot.qtyOnHand}`, 'i'))).toBeInTheDocument()
    expect(backend.callsTo('POST', '/issuances')).toHaveLength(0)
    await user.click(within(dialog).getByRole('button', { name: 'Cancel' }))
    expect(onHand()).toBe(lot.qtyOnHand)
  })

  it.skipIf(!destructive)('issuing 1 from a lot is saved by the server and the quantity on hand drops by 1', async () => {
    const { user, backend, lot, lotRow, onHand } = await openLots()
    await tryIssue(user, lotRow, 1)
    await waitFor(() => expect(backend.callsTo('POST', '/issuances')[0]?.status).toBe(201))
    expect(backend.callsTo('POST', '/issuances')[0].body).toEqual({ lotId: lot.lotId, quantity: 1 })
    await waitFor(() => expect(onHand()).toBe(lot.qtyOnHand - 1))
  })

  it('reprinting a QR label opens the server label PDF and is recorded; the code holds no status', async () => {
    const unit = await unitIn('IN_STOCK')
    const { user, backend } = await renderApp('/central/ledger')
    const tab = { location: { href: '' }, close: vi.fn() }
    vi.spyOn(window, 'open').mockReturnValue(tab as unknown as Window)

    const panel = await openUnit(user, unit.assetId)
    const label = panel.querySelector('.ea-single-label')!
    expect(label.querySelector('svg, canvas, img')).not.toBeNull()
    expect(label).toHaveTextContent(unit.assetId)
    expect(label).toHaveTextContent(`QR payload: /items/${unit.assetId}`)
    expect(label.textContent).not.toMatch(/IN_STOCK|IN_USE/)

    await user.click(within(panel).getByRole('button', { name: /reprint qr label/i }))
    await waitFor(() => expect(tab.location.href).toMatch(/^blob:/))
    expect(backend.callsTo('GET', `/units/${unit.assetId}/qr`)[0].status).toBe(200)
    // The reprint is recorded by a second request that may still be on its way.
    await waitFor(() => expect(backend.callsTo('POST', `/units/${unit.assetId}/reprint-qr`)[0]?.status).toBe(200))
    const [reprint] = backend.callsTo('POST', `/units/${unit.assetId}/reprint-qr`)
    expect(reprint.response).toMatchObject({ assetId: unit.assetId })
  })
})

describe('TC-11 status state machine and delivery-linked entry', () => {
  const REASON = 'Checked on site by the Property Office during the UI test.'

  async function tryStatus(user: UserEvent, assetId: string, next: string, reason = REASON) {
    const panel = await openUnit(user, assetId)
    await user.selectOptions(within(panel).getByLabelText(/change inventory status/i), next)
    if (reason) await user.type(within(panel).getByLabelText(/reason for the change/i), reason)
    await user.click(within(panel).getByRole('button', { name: /change status/i }))
    return panel
  }

  it('RETURNED_EMPTY → IN_USE is refused and nothing is sent', async () => {
    const unit = await unitIn('RETURNED_EMPTY')
    const { user, backend } = await renderApp('/central/ledger')
    const panel = await tryStatus(user, unit.assetId, 'IN_USE')
    expect(within(panel).getByRole('alert')).toHaveTextContent('cannot go from RETURNED_EMPTY to IN_USE')
    expect(backend.callsTo('PUT', /\/units\/.+\/status/)).toHaveLength(0)
  })

  it('RETIRED → IN_USE is refused', async () => {
    const unit = await unitIn('RETIRED')
    const { user } = await renderApp('/central/ledger')
    const panel = await openUnit(user, unit.assetId)
    expect(within(panel).getByText(/is final; no further status changes/i)).toBeInTheDocument()
    await user.selectOptions(within(panel).getByLabelText(/change inventory status/i), 'IN_USE')
    await user.click(within(panel).getByRole('button', { name: /change status/i }))
    expect(within(panel).getByRole('alert')).toHaveTextContent(/condemned|retired/i)
  })

  it('IN_STOCK → RETURNED_EMPTY is refused (a unit must be issued first)', async () => {
    const unit = await unitIn('IN_STOCK')
    const { user } = await renderApp('/central/ledger')
    const panel = await tryStatus(user, unit.assetId, 'RETURNED_EMPTY')
    expect(within(panel).getByRole('alert')).toHaveTextContent('cannot go from IN_STOCK to RETURNED_EMPTY')
  })

  it('a change without a reason is refused and nothing is sent', async () => {
    const unit = await unitIn('IN_STOCK', (entry) => entry.healthState === 'OPERATIONAL')
    const { user, backend } = await renderApp('/central/ledger')
    const panel = await tryStatus(user, unit.assetId, 'IN_USE', '')
    expect(within(panel).getByRole('alert')).toHaveTextContent(/reason of at least 10 characters/i)
    expect(backend.callsTo('PUT', /\/units\/.+\/status/)).toHaveLength(0)
  })

  it.skipIf(!destructive)('IN_STOCK → RETIRED is saved by the server (SRS v1.0 FR-3.08)', async () => {
    const unit = await unitIn('IN_STOCK')
    const { user, backend } = await renderApp('/central/ledger')
    const panel = await tryStatus(user, unit.assetId, 'RETIRED')
    await waitFor(() => expect(backend.callsTo('PUT', `/units/${unit.assetId}/status`)[0]?.status).toBe(200))
    expect(backend.callsTo('PUT', `/units/${unit.assetId}/status`)[0].body).toEqual({ inventoryStatus: 'RETIRED', reason: REASON })
    expect(within(panel).getByText('Status changed IN_STOCK → RETIRED')).toBeInTheDocument()
    const saved = (await readAll<UnitRow>('custodian', '/units')).find((entry) => entry.assetId === unit.assetId)!
    expect(saved.inventoryStatus).toBe('RETIRED')
  })

  it.skipIf(!destructive)('IN_STOCK → IN_USE on a durable unit is saved by the server and shown', async () => {
    const unit = await unitIn('IN_STOCK', (entry) => entry.healthState === 'OPERATIONAL')
    const { user, backend } = await renderApp('/central/ledger')
    const panel = await tryStatus(user, unit.assetId, 'IN_USE')
    await waitFor(() => expect(backend.callsTo('PUT', `/units/${unit.assetId}/status`)[0]?.status).toBe(200))
    expect(within(panel).getByText('Status changed IN_STOCK → IN_USE')).toBeInTheDocument()
    expect(await within(panel).findByText(/^in[ _]use$/i, { selector: 'dd' })).toBeInTheDocument()
  })

  it('every unit shows the delivery record the server holds for it', async () => {
    const unit = (await readAll<UnitRow>('custodian', '/units')).find((entry) => entry.deliveryRecordId)!
    const { user } = await renderApp('/central/ledger')
    const panel = await openUnit(user, unit.assetId)
    expect(within(panel).getByText('Delivery record').nextElementSibling).toHaveTextContent(unit.deliveryRecordId!)
  })
})
