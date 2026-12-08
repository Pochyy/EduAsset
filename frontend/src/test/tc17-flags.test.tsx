// TC-17 · Suspicious-pattern flags and flag review (FR-3.25)
import { screen, waitFor, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { seed } from '../data/seed'
import { renderApp } from './renderApp'

const card = (title: string) => screen.getByText(title).closest('section > div') as HTMLElement

describe('TC-17 suspicious-pattern flags and flag review', () => {
  it('each suspicious pattern shows as its own flag type', async () => {
    await renderApp('/central/audit')
    for (const label of ['SUSPICIOUS PATTERN', 'RETIRED RESCAN', 'UNIT AGE', 'LOCATION RATE']) {
      expect(screen.getByText(label)).toBeInTheDocument()
    }
  })

  it('a review note of “ok” is too short and nothing is sent', async () => {
    const { user, backend } = await renderApp('/central/audit')
    const flag = card('Retired unit scanned again')
    await user.click(within(flag).getByRole('button', { name: /mark as reviewed/i }))
    await user.type(within(flag).getByLabelText(/review note/i), 'ok')
    await user.click(within(flag).getByRole('button', { name: /save review/i }))
    expect(within(flag).getByRole('alert')).toHaveTextContent(/at least 10 characters/i)
    expect(backend.callsTo('POST', /\/audit-flags\/.+\/review/)).toHaveLength(0)
  })

  it('a valid note closes the flag and shows who reviewed it and when', async () => {
    const { user, backend } = await renderApp('/central/audit')
    const flags = seed.auditFlags.map((flag) => ({ ...flag }))
    backend.on('GET', '/audit-flags', () => ({ body: { content: flags, page: 0, size: 100, totalElements: flags.length, totalPages: 1 } }))
    backend.on('POST', '/audit-flags/f7/review', ({ body }) => {
      Object.assign(flags.find((flag) => flag.id === 'f7')!, {
        reviewed: true,
        reviewNote: (body as { note: string }).note,
        reviewedBy: 'Property Custodian',
        reviewedAt: '2026-12-08T09:00:00+08:00',
      })
      return { body: flags.find((flag) => flag.id === 'f7') }
    })

    const flag = card('Retired unit scanned again')
    await user.click(within(flag).getByRole('button', { name: /mark as reviewed/i }))
    await user.type(within(flag).getByLabelText(/review note/i), 'Checked the scan log; label was reprinted.')
    await user.click(within(flag).getByRole('button', { name: /save review/i }))

    await waitFor(() => expect(backend.callsTo('POST', '/audit-flags/f7/review')).toHaveLength(1))
    expect(backend.callsTo('POST', '/audit-flags/f7/review')[0].body).toEqual({ note: 'Checked the scan log; label was reprinted.' })
    await user.click(await screen.findByRole('tab', { name: /reviewed/i }))
    const done = card('Retired unit scanned again')
    expect(done).toHaveTextContent('Reviewed · Property Custodian · Dec 8')
    expect(done).toHaveTextContent('Checked the scan log; label was reprinted.')
  })

  it('a variance flag cannot be closed here and points to Requisition Review', async () => {
    const { user } = await renderApp('/central/audit')
    await user.click(screen.getByRole('tab', { name: /variance anomalies/i }))
    const flag = card('Abnormal surge: WIL Lab 3 bond paper +700%')
    expect(within(flag).queryByRole('button', { name: /mark as reviewed/i })).not.toBeInTheDocument()
    expect(within(flag).getByRole('link', { name: /decide in requisition review/i })).toHaveAttribute('href', '/central/requisitions')
  })

  it('a flag raised in this browser (rejected replacement) is reviewed without a server call and survives a reload', async () => {
    const { user, backend } = await renderApp('/central/replacements')
    await user.type(screen.getByLabelText(/new unit’s asset id/i), 'KB-0099')
    await user.click(screen.getByRole('button', { name: /log rejected attempt/i }))
    await user.click(screen.getByRole('link', { name: /audit queue/i }))
    await user.click(await screen.findByRole('tab', { name: /rejected attempts/i }))

    const flag = card('Replacement rejected: KB-0099')
    await user.click(within(flag).getByRole('button', { name: /mark as reviewed/i }))
    await user.type(within(flag).getByLabelText(/review note/i), 'Staff picked the wrong keyboard.')
    await user.click(within(flag).getByRole('button', { name: /save review/i }))
    expect(backend.callsTo('POST', /\/audit-flags\/.+\/review/)).toHaveLength(0)

    // Reviewing a server flag reloads server data; the local flag must still be there.
    await user.click(screen.getByRole('tab', { name: /suspicious patterns/i }))
    const other = card('Retired unit scanned again')
    backend.on('POST', '/audit-flags/f7/review', { body: {} })
    await user.click(within(other).getByRole('button', { name: /mark as reviewed/i }))
    await user.type(within(other).getByLabelText(/review note/i), 'Checked the scan log today.')
    await user.click(within(other).getByRole('button', { name: /save review/i }))
    await waitFor(() => expect(backend.callsTo('GET', '/audit-flags').length).toBeGreaterThan(1))
    await user.click(screen.getByRole('tab', { name: /^reviewed/i }))
    expect(card('Replacement rejected: KB-0099')).toHaveTextContent('Staff picked the wrong keyboard.')
  })
})
