// TC-13 · BER ratio and condemnation recommendation (FR-3.13–3.17)
// TC-14 · Custodian decision on a condemnation recommendation (FR-3.29, FR-3.09)
// Against the real backend: the screen shows the server's repair ledger and condemnations, and
// every decision is made by the server. Tests that save repairs or decisions are permanent, so they
// run only with E2E_DESTRUCTIVE=1.
import { screen, waitFor, within } from '@testing-library/react'
import type { UserEvent } from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import { renderApp } from './renderApp'
import { read, readAll, type UnitRow } from './realBackend'

const destructive = Boolean(import.meta.env.E2E_DESTRUCTIVE)

interface RepairLine {
  repairId: string
  assetId: string
  whenLabel: string
  description: string
  cost: number
}

interface Condemnation {
  id: string
  assetId: string
  berPct: number
  status: string
}

const percent = (value: number) => `${(Math.round(value * 100) / 100).toFixed(2)}%`

async function enterQuote(user: UserEvent, amount: string) {
  const quote = screen.getByLabelText(/technician quote/i)
  await user.clear(quote)
  await user.type(quote, amount)
}

async function openAsset(user: UserEvent, assetId: string) {
  await user.selectOptions(screen.getByLabelText(/open any durable asset/i), assetId)
  await screen.findByRole('heading', { name: assetId })
}

/** Durable units that can take a quote: not condemned, no recommendation waiting. */
async function quotableUnit() {
  const [units, condemnations, policy] = await Promise.all([
    readAll<UnitRow>('custodian', '/units'),
    read<Condemnation[]>('custodian', '/condemnations?status=RECOMMENDED'),
    read<{ berThresholdPct: number }>('custodian', '/settings/policy'),
  ])
  const waiting = new Set(condemnations.map((entry) => entry.assetId))
  const unit = units.find(
    (entry) =>
      entry.category === 'DURABLE' &&
      entry.inventoryStatus !== 'RETIRED' &&
      entry.healthState === 'OPERATIONAL' &&
      !waiting.has(entry.assetId) &&
      Number(entry.replacementValue ?? 0) > 0,
  )
  if (!unit) throw new Error('No durable unit can take a repair quote.')
  return {
    unit,
    value: Number(unit.replacementValue),
    cumulative: Number(unit.cumulativeRepairCost ?? 0),
    threshold: Number(policy.berThresholdPct),
  }
}

describe('TC-13 BER ratio and condemnation recommendation', () => {
  it('BER = (repairs so far + quote) ÷ replacement value, with the outcome the threshold gives', async () => {
    const { unit, value, cumulative, threshold } = await quotableUnit()
    const { user, backend } = await renderApp('/central/repairs')
    await openAsset(user, unit.assetId)

    // A quote that lands under the threshold, then one that lands over it.
    const under = Math.max(1, Math.floor(((threshold / 100) * value - cumulative) / 2))
    await enterQuote(user, String(under))
    expect(screen.getByText(percent(((cumulative + under) / value) * 100))).toBeInTheDocument()
    expect(screen.getByText(`Below ${threshold}%: repair approved`)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /approve repair/i })).toBeInTheDocument()

    const over = Math.ceil(value)
    await enterQuote(user, String(over))
    expect(screen.getByText(percent(((cumulative + over) / value) * 100))).toBeInTheDocument()
    expect(screen.getByText(`BER is ${threshold}% or higher: recommendation required`)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /approve repair/i })).not.toBeInTheDocument()

    // Typing a quote sends nothing; only the buttons save.
    expect(backend.callsTo('POST', /\/units\/.+\/repairs/)).toHaveLength(0)
  })

  it('the repair history is the server’s ledger, with the cumulative BER after each line', async () => {
    const lines = await read<RepairLine[]>('custodian', '/repairs')
    const units = await readAll<UnitRow>('custodian', '/units')
    const withHistory = units.find(
      (unit) =>
        unit.category === 'DURABLE' &&
        Number(unit.replacementValue ?? 0) > 0 &&
        lines.some((line) => line.assetId === unit.assetId && Number(line.cost) > 0),
    )
    if (!withHistory) return
    const own = lines.filter((line) => line.assetId === withHistory.assetId)
    const { user } = await renderApp('/central/repairs')
    await openAsset(user, withHistory.assetId)

    let running = 0
    for (const line of own) {
      running += Number(line.cost)
      const row = screen.getAllByText(line.description).map((cell) => cell.closest('tr')!)[0]
      expect(row).toHaveTextContent(percent((running / Number(withHistory.replacementValue)) * 100))
    }
  })

  it('every durable unit on the server can be opened, not only a fixed list', async () => {
    const durable = (await readAll<UnitRow>('custodian', '/units'))
      .filter((unit) => unit.category === 'DURABLE')
      .map((unit) => unit.assetId)
    await renderApp('/central/repairs')
    const options = within(screen.getByLabelText(/open any durable asset/i))
      .getAllByRole('option')
      .map((option) => (option as HTMLOptionElement).value)
    expect(options.sort()).toEqual(durable.sort())
  })

  it('the condemnation form opens as the server’s pre-filled PDF', async (context) => {
    const [recommendation] = await read<Condemnation[]>('custodian', '/condemnations')
    if (!recommendation) context.skip('No condemnation is on the server.')
    const { user, backend } = await renderApp('/central/repairs')
    await openAsset(user, recommendation.assetId)
    const tab = { location: { href: '' }, close: vi.fn() }
    vi.spyOn(window, 'open').mockReturnValue(tab as unknown as Window)

    await user.click(screen.getAllByRole('button', { name: /view condemnation form/i })[0])
    const form = await screen.findByRole('dialog', { name: /condemnation & disposal form/i })
    expect(within(form).getByText('Property tag / asset ID', { selector: 'dt' }).nextElementSibling).toHaveTextContent(
      recommendation.assetId,
    )
    await user.click(within(form).getByRole('button', { name: /print or save as pdf/i }))
    await waitFor(() => expect(tab.location.href).toMatch(/^blob:/))
    expect(backend.callsTo('GET', `/condemnations/${recommendation.id}/pdf`)[0].status).toBe(200)
  })

  it.skipIf(!destructive)('a quote under the threshold is approved by the server; the unit is UNDER_REPAIR, then returns to service', async () => {
    const { unit, value, cumulative, threshold } = await quotableUnit()
    const quote = Math.max(1, Math.floor(((threshold / 100) * value - cumulative) / 4))
    const { user, backend } = await renderApp('/central/repairs')
    await openAsset(user, unit.assetId)
    await enterQuote(user, String(quote))
    await user.click(screen.getByRole('button', { name: /approve repair/i }))

    await waitFor(() => expect(backend.callsTo('POST', `/units/${unit.assetId}/repairs`)[0]?.status).toBe(200))
    const [sent] = backend.callsTo('POST', `/units/${unit.assetId}/repairs`)
    expect(sent.body).toEqual({ quoteAmount: quote, repairable: true })
    expect(sent.response).toMatchObject({ outcome: 'REPAIR_APPROVED', healthState: 'UNDER_REPAIR' })
    expect(await screen.findByText(/is UNDER_REPAIR at/)).toBeInTheDocument()

    await user.click(await screen.findByRole('button', { name: /mark repaired/i }))
    await waitFor(() =>
      expect(backend.callsTo('POST', `/repairs/${unit.assetId}/return-to-service`)[0]?.status).toBe(200),
    )
    const after = (await readAll<UnitRow>('custodian', '/units')).find((entry) => entry.assetId === unit.assetId)!
    expect(after.healthState).toBe('OPERATIONAL')
    expect(Number(after.cumulativeRepairCost)).toBeCloseTo(cumulative + quote, 2)
  })
})

describe('TC-14 custodian decision on a condemnation recommendation', () => {
  async function openRecommendation(user: UserEvent) {
    const [open] = await read<Condemnation[]>('custodian', '/condemnations?status=RECOMMENDED')
    if (open) await openAsset(user, open.assetId)
    return open
  }

  it('an override without a reason is refused and nothing is sent', async (context) => {
    const { user, backend } = await renderApp('/central/repairs')
    const open = await openRecommendation(user)
    if (!open) context.skip('No recommendation is waiting on the server.')
    await user.click(screen.getByRole('button', { name: /override — repair/i }))
    const dialog = await screen.findByRole('dialog')
    await user.click(within(dialog).getByRole('button', { name: /override & approve repair/i }))
    expect(within(dialog).getByText(/give a reason of at least 10 characters/i)).toBeInTheDocument()
    expect(backend.callsTo('PUT', /\/condemnations\/.+\/decision/)).toHaveLength(0)
    expect(screen.getByText('RECOMMENDED · AWAITING CUSTODIAN')).toBeInTheDocument()
  })

  it.skipIf(!destructive)('"not repairable" only recommends; an override with a reason keeps the unit in repair', async () => {
    const { unit } = await quotableUnit()
    const { user, backend } = await renderApp('/central/repairs')
    await openAsset(user, unit.assetId)
    await user.click(screen.getByRole('button', { name: 'Not repairable' }))
    await user.click(screen.getByRole('button', { name: /send condemnation recommendation/i }))
    await waitFor(() => expect(backend.callsTo('POST', `/units/${unit.assetId}/repairs`)[0]?.status).toBe(200))
    expect(backend.callsTo('POST', `/units/${unit.assetId}/repairs`)[0].response).toMatchObject({ outcome: 'RECOMMENDED' })
    await user.click(screen.getByRole('button', { name: /close/i }))

    await user.click(await screen.findByRole('button', { name: /override — repair/i }))
    const dialog = await screen.findByRole('dialog')
    await user.type(within(dialog).getByLabelText(/reason for overriding/i), 'Mainboard is under supplier warranty.')
    await user.click(within(dialog).getByRole('button', { name: /override & approve repair/i }))
    await waitFor(() => expect(backend.callsTo('PUT', /\/condemnations\/.+\/decision/)[0]?.status).toBe(200))
    expect(backend.callsTo('PUT', /\/condemnations\/.+\/decision/)[0].body).toEqual({
      decision: 'OVERRIDE',
      reason: 'Mainboard is under supplier warranty.',
    })
    expect((await screen.findAllByText('OVERRIDDEN · REPAIR')).length).toBeGreaterThan(0)
    expect(await screen.findByText(/Reason: Mainboard is under supplier warranty\./)).toBeInTheDocument()
    const after = (await readAll<UnitRow>('custodian', '/units')).find((entry) => entry.assetId === unit.assetId)!
    expect(after.healthState).toBe('UNDER_REPAIR')
  })

  it.skipIf(!destructive)('approving a recommendation condemns and retires the unit on the server', async (context) => {
    const { user, backend } = await renderApp('/central/repairs')
    const open = await openRecommendation(user)
    if (!open) context.skip('No recommendation is waiting on the server.')
    await user.click(screen.getByRole('button', { name: /approve condemnation/i }))
    await user.click(within(await screen.findByRole('dialog')).getByRole('button', { name: /approve & retire unit/i }))
    await waitFor(() => expect(backend.callsTo('PUT', `/condemnations/${open.id}/decision`)[0]?.status).toBe(200))
    expect(await screen.findByText(`${open.assetId} is CONDEMNED / BER and RETIRED`)).toBeInTheDocument()
    const after = (await readAll<UnitRow>('custodian', '/units')).find((entry) => entry.assetId === open.assetId)!
    expect(after).toMatchObject({ inventoryStatus: 'RETIRED', healthState: 'CONDEMNED_BER' })
  })

  it('a lab user cannot open Repair & BER', async () => {
    await renderApp('/central/repairs', 'labManager')
    expect(screen.queryByRole('button', { name: /approve condemnation/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('heading', { name: /repair & beyond economic repair/i })).not.toBeInTheDocument()
  })
})
