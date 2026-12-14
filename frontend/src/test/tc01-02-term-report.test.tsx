// TC-01 / TC-02 · Variance bands and the per-term report of flagged requisitions (FR-1.16)
// Against the real backend: the report's counts come from GET /requisitions/term-report.
import { screen, waitFor, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { renderApp } from './renderApp'
import { read } from './realBackend'

interface Term {
  termId: string
  label: string
  current: boolean
}

interface TermReport {
  flagged: number
  confirmed: number
  rejected: number
  pending: number
}

const panel = () => screen.getByRole('heading', { name: /term variance review/i }).closest('div.flex.flex-col.gap-4')!

const count = (label: string) =>
  within(panel() as HTMLElement).getByText(label, { selector: 'dt' }).nextElementSibling?.textContent

describe('FR-1.16 term report', () => {
  it('opens on the current term and shows the server’s flagged, confirmed, rejected and pending counts', async () => {
    const terms = await read<Term[]>('custodian', '/terms')
    const current = terms.find((term) => term.current)!
    const report = await read<TermReport>('custodian', `/requisitions/term-report?term=${current.termId}`)
    expect(report.confirmed + report.rejected + report.pending).toBe(report.flagged)

    const { backend } = await renderApp('/central/requisitions')
    await waitFor(() =>
      expect(backend.callsTo('GET', '/requisitions/term-report')[0]?.status).toBe(200),
    )
    expect(backend.callsTo('GET', '/requisitions/term-report')[0].path).toBe(
      `/requisitions/term-report?term=${current.termId}`,
    )
    expect((screen.getByLabelText('Term') as HTMLSelectElement).value).toBe(current.termId)
    await waitFor(() => expect(count('Flagged')).toBe(String(report.flagged)))
    expect(count('Confirmed (approved)')).toBe(String(report.confirmed))
    expect(count('Rejected')).toBe(String(report.rejected))
    expect(count('Pending')).toBe(String(report.pending))
  })

  it('choosing another term loads that term’s report', async (context) => {
    const terms = await read<Term[]>('custodian', '/terms')
    const other = terms.find((term) => !term.current)
    if (!other) return context.skip('The server has only one term.')
    const report = await read<TermReport>('custodian', `/requisitions/term-report?term=${other.termId}`)

    const { user, backend } = await renderApp('/central/requisitions')
    await user.selectOptions(await screen.findByLabelText('Term'), other.termId)
    await waitFor(() =>
      expect(
        backend.callsTo('GET', '/requisitions/term-report').some(
          (call) => call.path === `/requisitions/term-report?term=${other.termId}` && call.status === 200,
        ),
      ).toBe(true),
    )
    await waitFor(() => expect(count('Flagged')).toBe(String(report.flagged)))
  })
})
