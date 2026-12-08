// TC-10 · Unit identity, QR labels and lot records (FR-3.01–3.06, FR-3.28)
// TC-11 · Status state machine and delivery-linked entry (FR-3.07–3.09)
import { screen, within } from '@testing-library/react'
import type { UserEvent } from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import { renderApp } from './renderApp'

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

describe('TC-10 unit identity, QR labels and lot records', () => {
  it('receiving 5 keyboards from DR-118 creates 5 IN_STOCK units, each with its own asset ID and QR label', async () => {
    const { user } = await renderApp('/central/receive')
    await receiveManually(user, { delivery: 'DR-118', name: 'Keyboard (USB)', category: 'Durable · Peripheral', quantity: '5' })

    expect(await screen.findByText('5 unit records ready.')).toBeInTheDocument()
    const labels = document.querySelectorAll('.ea-qr-label')
    expect(labels).toHaveLength(5)
    const ids = [...labels].map((label) => label.querySelector('strong')!.textContent)
    expect(new Set(ids).size).toBe(5)
    ids.forEach((id) => expect(id).toMatch(/^KB-\d{4}$/))
    labels.forEach((label) => {
      expect(label.querySelector('svg, canvas, img')).not.toBeNull()
      expect(label).toHaveTextContent('IN_STOCK · DR-118')
    })

    // The new units are in the Master Ledger as IN_STOCK and linked to DR-118.
    await user.click(screen.getByRole('link', { name: /master ledger/i }))
    const panel = await openUnit(user, ids[0]!)
    expect(within(panel).getByText('DR-118')).toBeInTheDocument()
    expect(within(panel).getByText(/^in[ _]stock$/i, { selector: 'dd' })).toBeInTheDocument()
  })

  it('10 reams of bond paper are recorded as one lot with 10 on hand and no QR codes', async () => {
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

  it('issuing 3 from a lot of 10 leaves 7, and issuing 8 more is refused', async () => {
    const { user } = await renderApp('/lab/inventory', 'labAssistant')
    await user.click(screen.getByRole('tab', { name: /lots/i }))
    const row = screen.getByText('LOT-THRM-2026-001').closest('tr')!
    expect(row).toHaveTextContent('10')

    await user.click(within(row).getByRole('button', { name: 'Issue' }))
    let dialog = await screen.findByRole('dialog')
    const qty = within(dialog).getByLabelText(/quantity to issue/i)
    await user.clear(qty)
    await user.type(qty, '3')
    await user.click(within(dialog).getByRole('button', { name: /issue quantity/i }))
    expect(screen.getByText('LOT-THRM-2026-001').closest('tr')).toHaveTextContent('7')

    await user.click(within(screen.getByText('LOT-THRM-2026-001').closest('tr')!).getByRole('button', { name: 'Issue' }))
    dialog = await screen.findByRole('dialog')
    const qty2 = within(dialog).getByLabelText(/quantity to issue/i)
    await user.clear(qty2)
    await user.type(qty2, '8')
    await user.click(within(dialog).getByRole('button', { name: /issue quantity/i }))
    expect(within(dialog).getByText(/whole number from 1 to 7/i)).toBeInTheDocument()
    await user.click(within(dialog).getByRole('button', { name: 'Cancel' }))
    expect(screen.getByText('LOT-THRM-2026-001').closest('tr')).toHaveTextContent('7')
  })

  it('reprinting a QR label records the reprint and prints the asset ID under the code; the code holds no status', async () => {
    const { user, backend } = await renderApp('/central/ledger')
    backend.on('POST', '/units/KB-0153/reprint-qr', { body: { assetId: 'KB-0153', qrPayload: '/items/KB-0153' } })
    const print = vi.spyOn(window, 'print').mockImplementation(() => {})

    const panel = await openUnit(user, 'KB-0153')
    const label = panel.querySelector('.ea-single-label')!
    expect(label.querySelector('svg, canvas, img')).not.toBeNull()
    expect(label).toHaveTextContent('KB-0153')
    expect(label).toHaveTextContent('QR payload: /items/KB-0153')
    expect(label.textContent).not.toMatch(/IN_STOCK|IN_USE/)

    await user.click(within(panel).getByRole('button', { name: /reprint qr label/i }))
    expect(backend.callsTo('POST', '/units/KB-0153/reprint-qr')).toHaveLength(1)
    expect(print).toHaveBeenCalledTimes(1)
  })
})

describe('TC-11 status state machine and delivery-linked entry', () => {
  async function tryStatus(user: UserEvent, assetId: string, next: string) {
    const panel = await openUnit(user, assetId)
    await user.selectOptions(within(panel).getByLabelText(/change inventory status/i), next)
    await user.click(within(panel).getByRole('button', { name: /change status/i }))
    return panel
  }

  it('RETURNED_EMPTY → IN_USE is refused', async () => {
    const { user } = await renderApp('/central/ledger')
    const panel = await tryStatus(user, 'TNR-WIL-2026-001', 'IN_USE')
    expect(within(panel).getByRole('alert')).toHaveTextContent('cannot go from RETURNED_EMPTY to IN_USE')
  })

  it('RETIRED → IN_USE is refused', async () => {
    const { user } = await renderApp('/central/ledger')
    const panel = await openUnit(user, 'KB-0007')
    // A retired (and condemned) unit offers no allowed change at all.
    expect(within(panel).getByText(/is final; no further status changes/i)).toBeInTheDocument()
    await user.selectOptions(within(panel).getByLabelText(/change inventory status/i), 'IN_USE')
    await user.click(within(panel).getByRole('button', { name: /change status/i }))
    expect(within(panel).getByRole('alert')).toHaveTextContent(/condemned|retired/i)
  })

  it('IN_STOCK → RETIRED is refused (backend rule: a unit is put in use before it is retired)', async () => {
    const { user } = await renderApp('/central/ledger')
    const panel = await tryStatus(user, 'KB-0150', 'RETIRED')
    expect(within(panel).getByRole('alert')).toHaveTextContent('cannot go from IN_STOCK to RETIRED')
  })

  it('an allowed change (IN_STOCK → IN_USE) is accepted and written to the history', async () => {
    const { user } = await renderApp('/central/ledger')
    const panel = await tryStatus(user, 'KB-0150', 'IN_USE')
    expect(within(panel).queryByRole('alert')).not.toBeInTheDocument()
    expect(within(panel).getByText('Status changed IN_STOCK → IN_USE')).toBeInTheDocument()
    expect(within(panel).getByText(/^in[ _]use$/i, { selector: 'dd' })).toBeInTheDocument()
  })

  it('every unit in the ledger shows the delivery record it came from', async () => {
    const { user } = await renderApp('/central/ledger')
    const panel = await openUnit(user, 'KB-0099')
    expect(within(panel).getByText('Delivery record').nextElementSibling?.textContent).toMatch(/^(DR|PO)-/)
  })
})
