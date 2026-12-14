// TC-17 · Suspicious-pattern flags and flag review (FR-3.25) — against the real backend.
// Reviewing a flag closes it for good, so the tests make their own: when no reconciliation flag is
// open they run a real reconciliation of WIL Lab 3 with no scans, which flags every expected unit as
// missing.
import { screen, waitFor, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { renderApp } from './renderApp'
import { apiAs, read, readAll, type FlagRow } from './realBackend'

const card = (title: string) => screen.getAllByText(title)[0].closest('section > div') as HTMLElement

const PATTERN_LABELS: Record<string, string> = {
  DUPLICATE_REPLACEMENT: 'SUSPICIOUS PATTERN',
  RETIRED_RESCAN: 'RETIRED RESCAN',
  UNIT_AGE: 'UNIT AGE',
  LOCATION_RATE: 'LOCATION RATE',
}

/** An open RECONCILIATION flag, raising new ones through a real reconciliation if needed. */
async function openReconciliationFlag(): Promise<FlagRow> {
  const open = () => readAll<FlagRow>('custodian', '/audit-flags?type=RECONCILIATION&reviewed=false')
  let flags = await open()
  if (!flags.length) {
    const started = await apiAs<{ sessionId: string }>('custodian', 'POST', '/reconciliation-sessions', {
      roomId: 'WIL-LAB-3',
      frequency: 'ONCE',
    })
    expect(started.status).toBeLessThan(300)
    const finished = await apiAs('custodian', 'POST', `/reconciliation-sessions/${started.body.sessionId}/finish`)
    expect(finished.status).toBeLessThan(300)
    flags = await open()
  }
  expect(flags.length).toBeGreaterThan(0)
  return flags[0]
}


/** A reviewed card's line, "Reviewed · who · when — note", found by the note it ends with. */
const reviewLine = (note: string) => (_: string, element: Element | null) =>
  element?.tagName === 'SPAN' && (element.textContent ?? '').trimEnd().endsWith(note)
describe('TC-17 suspicious-pattern flags and flag review', () => {
  it('each open suspicious-pattern flag on the server shows with its own type label', async (context) => {
    const open = (await readAll<FlagRow>('custodian', '/audit-flags?reviewed=false')).filter(
      (flag) => flag.type in PATTERN_LABELS,
    )
    if (!open.length) context.skip('No suspicious-pattern flag is open in the database.')
    await renderApp('/central/audit')
    for (const type of new Set(open.map((flag) => flag.type))) {
      expect(screen.getAllByText(PATTERN_LABELS[type]).length).toBeGreaterThan(0)
    }
  })

  it('a review note of “ok” is too short and nothing is sent', async () => {
    const flag = await openReconciliationFlag()
    const { user, backend } = await renderApp('/central/audit')
    await user.click(screen.getByRole('tab', { name: /^reconciliation/i }))
    const target = card(flag.title)
    await user.click(within(target).getByRole('button', { name: /mark as reviewed/i }))
    await user.type(within(target).getByLabelText(/review note/i), 'ok')
    await user.click(within(target).getByRole('button', { name: /save review/i }))
    expect(within(target).getByRole('alert')).toHaveTextContent(/at least 10 characters/i)
    expect(backend.callsTo('POST', /\/audit-flags\/.+\/review/)).toHaveLength(0)
  })

  it('a valid note is saved by the server, closes the flag and shows who reviewed it', async () => {
    const flag = await openReconciliationFlag()
    const note = `Checked the room by hand on test run ${Date.now()}.`
    const { user, backend } = await renderApp('/central/audit')
    await user.click(screen.getByRole('tab', { name: /^reconciliation/i }))
    const target = card(flag.title)
    await user.click(within(target).getByRole('button', { name: /mark as reviewed/i }))
    await user.type(within(target).getByLabelText(/review note/i), note)
    await user.click(within(target).getByRole('button', { name: /save review/i }))

    await waitFor(() => expect(backend.callsTo('POST', /\/audit-flags\/.+\/review/)[0]?.status).toBeDefined())
    const [review] = backend.callsTo('POST', /\/audit-flags\/.+\/review/)
    expect(review.body).toEqual({ note })
    expect(review.status).toBe(200)

    // The server now has the flag as reviewed, by the custodian, with the note.
    const reviewed = (await readAll<FlagRow & { reviewNote: string; reviewedBy: string; reviewedByName: string }>('custodian', '/audit-flags?reviewed=true')).find(
      (entry) => entry.reviewNote === note,
    )!
    expect(reviewed.reviewedBy).toMatch(/^usr_/)
    expect(reviewed.reviewedByName).toBe('Property Custodian')

    await user.click(await screen.findByRole('tab', { name: /^reviewed/i }))
    const done = (await screen.findByText(reviewLine(note))).closest('section > div') as HTMLElement
    expect(done).toHaveTextContent('Reviewed · Property Custodian')
  })

  it('a variance flag cannot be closed here and points to Requisition Review', async (context) => {
    const variance = (await readAll<FlagRow>('custodian', '/audit-flags?type=VARIANCE&reviewed=false'))[0]
    if (!variance) context.skip('No variance flag is open in the database.')
    const { user } = await renderApp('/central/audit')
    await user.click(screen.getByRole('tab', { name: /variance anomalies/i }))
    const target = card(variance.title)
    expect(within(target).queryByRole('button', { name: /mark as reviewed/i })).not.toBeInTheDocument()
    expect(within(target).getByRole('link', { name: /decide in requisition review/i })).toHaveAttribute('href', '/central/requisitions')
  })

  it('a rejected replacement attempt is flagged on the server and reviewed there', async (context) => {
    const requests = await read<{ replacementId: string; oldAssetId: string; status: string }[]>('custodian', '/replacements')
    const open = requests.find((entry) => entry.status === 'DRAFT' || entry.status === 'OLD_UNIT_VERIFIED')
    if (!open) return context.skip('No replacement request is open on the server.')
    const oldId = open.oldAssetId
    const { user, backend } = await renderApp('/central/replacements')
    // Offering the old unit's own ID as the new one is refused, logged and flagged by the server.
    const scan = await screen.findByLabelText(/old unit’s asset id/i)
    await user.clear(scan)
    await user.type(scan, oldId)
    const verify = screen.getByRole('button', { name: /verify scan/i })
    await user.click(verify)
    await waitFor(() => expect(backend.callsTo('POST', /\/scan-old$/)[0]?.status).toBe(200))
    await waitFor(() => expect(verify).toBeEnabled())
    await screen.findByText('SCAN VERIFIED')
    await user.type(screen.getByLabelText(/new unit’s asset id/i), oldId)
    await user.click(screen.getByRole('button', { name: /log rejected attempt/i }))
    await waitFor(() => expect(backend.callsTo('POST', /\/verify-new$/)[0]?.status).toBe(422))

    await user.click(screen.getByRole('link', { name: /audit queue/i }))
    await user.click(await screen.findByRole('tab', { name: /rejected attempts/i }))
    const flag = await screen.findByText(`Replacement rejected: ${oldId}`)
    const target = flag.closest('section > div') as HTMLElement
    const note = `Staff typed the old keyboard ID on test run ${Date.now()}.`
    await user.click(within(target).getByRole('button', { name: /mark as reviewed/i }))
    await user.type(within(target).getByLabelText(/review note/i), note)
    await user.click(within(target).getByRole('button', { name: /save review/i }))
    await waitFor(() => expect(backend.callsTo('POST', /\/audit-flags\/.+\/review/)[0]?.status).toBe(200))
    await user.click(screen.getByRole('tab', { name: /^reviewed/i }))
    expect(await screen.findByText(reviewLine(note))).toBeInTheDocument()
  })
})
