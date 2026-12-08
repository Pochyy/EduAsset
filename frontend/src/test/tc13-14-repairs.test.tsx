// TC-13 · BER ratio and condemnation recommendation (FR-3.13–3.17)
// TC-14 · Custodian decision on a condemnation recommendation (FR-3.29, FR-3.09)
import { screen, within } from '@testing-library/react'
import type { UserEvent } from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import { renderApp } from './renderApp'

async function enterQuote(user: UserEvent, amount: string) {
  const quote = screen.getByLabelText(/technician quote/i)
  await user.clear(quote)
  await user.type(quote, amount)
}

const formValue = (dialog: HTMLElement, label: string) =>
  within(dialog).getByText(label, { selector: 'dt' }).nextElementSibling?.textContent

describe('TC-13 BER ratio and condemnation recommendation', () => {
  it('quotes of ₱4,500, ₱6,000 and ₱5,000 on a ₱28,000 printer give 16.07%, 37.50% and 55.36% with the right outcome', async () => {
    const { user } = await renderApp('/central/repairs')
    await user.selectOptions(screen.getByLabelText(/open any durable asset/i), 'WIL-3DP-001')

    await enterQuote(user, '4500')
    expect(screen.getByText('16.07%')).toBeInTheDocument()
    expect(screen.getByText('Below 50%: repair approved')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: /approve repair/i }))
    expect(await screen.findByText(/moved to UNDER_REPAIR/)).toBeInTheDocument()

    await enterQuote(user, '6000')
    expect(screen.getByText('37.50%')).toBeInTheDocument()
    expect(screen.getByText('Below 50%: repair approved')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: /approve repair/i }))

    await enterQuote(user, '5000')
    expect(screen.getByText('55.36%')).toBeInTheDocument()
    expect(screen.getByText('BER is 50% or higher: recommendation required')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /approve repair/i })).not.toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: /send condemnation recommendation/i }))

    // The system only recommends; the unit is not condemned until the Custodian decides.
    const form = await screen.findByRole('dialog', { name: /condemnation & disposal form/i })
    expect(formValue(form, 'Property tag / asset ID')).toBe('WIL-3DP-001')
    expect(formValue(form, 'Calculated BER')).toBe('55.36%')
    expect(formValue(form, 'Threshold')).toBe('50%')
    expect(formValue(form, 'Decision')).toBe('RECOMMENDED · AWAITING CUSTODIAN')
  })

  it('the repair history shows the cumulative BER after each repair', async () => {
    await renderApp('/central/repairs')
    // WIL-3DP-002 opens first: ₱4,500 then ₱6,000 on ₱28,000.
    expect(screen.getByRole('heading', { name: 'WIL-3DP-002' })).toBeInTheDocument()
    expect(screen.getByText('16.07%')).toBeInTheDocument()
    expect(screen.getByText('37.50%')).toBeInTheDocument()
    expect(screen.getByText(/CD-2026-0019 · 55.36% BER/)).toBeInTheDocument()
  })

  it('every durable unit can be opened, not only a fixed list', async () => {
    await renderApp('/central/repairs')
    const options = within(screen.getByLabelText(/open any durable asset/i))
      .getAllByRole('option')
      .map((option) => (option as HTMLOptionElement).value)
    expect(options).toEqual(expect.arrayContaining(['KB-0099', 'WIL-3DP-001', 'WS-0301', 'MON-0031']))
  })

  it('the condemnation form can be printed or saved as PDF from the browser', async () => {
    const { user } = await renderApp('/central/repairs')
    const print = vi.spyOn(window, 'print').mockImplementation(() => {})
    await user.click(screen.getByRole('button', { name: /view condemnation form/i }))
    const form = await screen.findByRole('dialog', { name: /condemnation & disposal form/i })
    for (const label of ['Property tag / asset ID', 'Description', 'Serial number', 'Location / custodian', 'Replacement value', 'Calculated BER', 'Threshold', 'Decision']) {
      expect(formValue(form, label)).toBeTruthy()
    }
    expect(within(form).getByText(/maintenance expense ledger/i)).toBeInTheDocument()
    await user.click(within(form).getByRole('button', { name: /print or save as pdf/i }))
    expect(print).toHaveBeenCalledTimes(1)
  })
})

describe('TC-14 custodian decision on a condemnation recommendation', () => {
  it('an override without a reason is refused', async () => {
    const { user } = await renderApp('/central/repairs')
    await user.click(screen.getByRole('button', { name: /override — repair/i }))
    const dialog = await screen.findByRole('dialog')
    await user.click(within(dialog).getByRole('button', { name: /override & approve repair/i }))
    expect(within(dialog).getByText(/give a reason of at least 10 characters/i)).toBeInTheDocument()
    expect(screen.getByText('RECOMMENDED · AWAITING CUSTODIAN')).toBeInTheDocument()
  })

  it('an override with a reason is saved as OVERRIDDEN and the unit stays in repair', async () => {
    const { user } = await renderApp('/central/repairs')
    await user.click(screen.getByRole('button', { name: /override — repair/i }))
    const dialog = await screen.findByRole('dialog')
    await user.type(within(dialog).getByLabelText(/reason for overriding/i), 'Mainboard is under supplier warranty.')
    await user.click(within(dialog).getByRole('button', { name: /override & approve repair/i }))
    expect(screen.getAllByText('OVERRIDDEN · REPAIR').length).toBeGreaterThan(0)
    expect(screen.getByText(/Reason: Mainboard is under supplier warranty\./)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /mark repaired/i })).toBeInTheDocument()
  })

  it('approving the recommendation condemns and retires the unit, and it shows as retired in the ledger', async () => {
    const { user } = await renderApp('/central/repairs')
    await user.click(screen.getByRole('button', { name: /approve condemnation/i }))
    await user.click(within(await screen.findByRole('dialog')).getByRole('button', { name: /approve & retire unit/i }))
    expect(await screen.findByText('WIL-3DP-002 is CONDEMNED / BER and RETIRED')).toBeInTheDocument()
    expect(screen.getAllByText('APPROVED · CONDEMNED').length).toBeGreaterThan(0)

    await user.click(screen.getByRole('link', { name: /master ledger/i }))
    await user.type(screen.getByLabelText(/search asset id or item/i), 'WIL-3DP-002')
    const row = screen.getByText('WIL-3DP-002', { selector: 'span' }).closest('tr')!
    expect(row).toHaveTextContent('RETIRED')
  })

  it('a lab user cannot open Repair & BER', async () => {
    await renderApp('/central/repairs', 'labManager')
    expect(screen.queryByRole('button', { name: /approve condemnation/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('heading', { name: /repair & beyond economic repair/i })).not.toBeInTheDocument()
  })
})
