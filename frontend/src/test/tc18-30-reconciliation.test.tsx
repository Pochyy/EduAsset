// TC-18 · Reconciliation and dormant-asset flag (FR-3.26, FR-3.27)
// TC-30 · Record integrity at the end of the pilot (NFR-R2)
import { screen, waitFor, within } from '@testing-library/react'
import type { UserEvent } from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'
import { renderApp } from './renderApp'
import { error } from './fakeBackend'

const page = <T,>(content: T[]) => ({ body: { content, page: 0, size: 100, totalElements: content.length, totalPages: 1 } })

async function scan(user: UserEvent, assetId: string) {
  const input = screen.getByLabelText(/scanned asset id/i)
  await user.clear(input)
  await user.type(input, assetId)
  await user.click(screen.getByRole('button', { name: /add scan/i }))
}

describe('TC-18 reconciliation and dormant-asset flag', () => {
  it('starting a session for WIL Lab 3 creates it on the server and lists the units expected there', async () => {
    const { user, backend } = await renderApp('/central/reconciliation')
    backend.on('POST', '/reconciliation-sessions', { body: { sessionId: 'RS-003' } })
    await user.selectOptions(screen.getByLabelText(/room to reconcile/i), 'WIL Lab 3')
    await user.click(screen.getByRole('button', { name: /start scan session/i }))
    expect(backend.callsTo('POST', '/reconciliation-sessions')[0].body).toEqual({ roomId: 'WIL-LAB-3', frequency: 'ONCE' })
    expect(await screen.findByText(/0 of 8 expected units scanned/i)).toBeInTheDocument()
  })

  it('the same asset scanned twice in a session is refused', async () => {
    const { user, backend } = await renderApp('/central/reconciliation')
    backend.on('POST', '/reconciliation-sessions', { body: { sessionId: 'RS-003' } })
    backend.on('POST', '/reconciliation-sessions/RS-003/scans', { body: {} })
    await user.click(screen.getByRole('button', { name: /start scan session/i }))
    await scan(user, 'WS-0301')
    await scan(user, 'WS-0301')
    expect(screen.getByRole('alert')).toHaveTextContent('WS-0301 was already scanned in this session.')
    expect(backend.callsTo('POST', '/reconciliation-sessions/RS-003/scans')).toHaveLength(1)
  })

  it('a duplicate refused by the server is shown to the user', async () => {
    const { user, backend } = await renderApp('/central/reconciliation')
    backend.on('POST', '/reconciliation-sessions', { body: { sessionId: 'RS-003' } })
    backend.on('POST', '/reconciliation-sessions/RS-003/scans', error(409, 'DUPLICATE_SCAN', 'WS-0301 was already scanned in this session.'))
    await user.click(screen.getByRole('button', { name: /start scan session/i }))
    await scan(user, 'WS-0301')
    expect(screen.getByRole('alert')).toHaveTextContent('WS-0301 was already scanned in this session.')
  })

  it('scanning WS-0301, MS-0031 and KB-0099 reports KB-0031 missing and KB-0099 unexpected, from the server’s result', async () => {
    const { user, backend } = await renderApp('/central/reconciliation')
    backend.on('POST', '/reconciliation-sessions', { body: { sessionId: 'RS-003' } })
    backend.on('POST', '/reconciliation-sessions/RS-003/scans', { body: {} })
    backend.on('POST', '/reconciliation-sessions/RS-003/finish', {
      body: {
        sessionId: 'RS-003',
        roomId: 'WIL-LAB-3',
        expectedCount: 8,
        matched: ['WS-0301', 'MS-0031'],
        missing: ['KB-0031', 'KB-0032', 'MON-0031', 'SHR-0003', 'WIL-PRN-01', 'WS-0302'],
        unexpected: ['KB-0099'],
        flagsCreated: 7,
      },
    })
    await user.click(screen.getByRole('button', { name: /start scan session/i }))
    for (const id of ['WS-0301', 'MS-0031', 'KB-0099']) await scan(user, id)
    expect(screen.getByText(/unexpected in this room/i).parentElement).toHaveTextContent('KB-0099')

    await user.click(screen.getByRole('button', { name: /finish & compare/i }))
    const strip = await screen.findByRole('region', { name: 'Reconciliation result' })
    expect(within(strip).getByText('Matched').parentElement).toHaveTextContent('2')
    expect(within(strip).getByText('Missing').parentElement).toHaveTextContent('6')
    expect(within(strip).getByText('Unexpected').parentElement).toHaveTextContent('1')
    expect(screen.getByText(/Missing: KB-0031, KB-0032/)).toBeInTheDocument()
    expect(screen.getByText(/Unexpected: KB-0099/)).toBeInTheDocument()
    expect(await screen.findByText('6 missing and 1 unexpected unit(s). 7 new flag(s) sent to the Audit Queue.')).toBeInTheDocument()
  })

  it('saving a schedule asks the server and shows the next scan date it returns', async () => {
    const { user, backend } = await renderApp('/central/reconciliation')
    backend.on('POST', '/reconciliation-sessions', ({ body }) => ({
      body: { sessionId: 'RS-004', roomId: 'WIL-LAB-3', roomName: 'WIL Lab 3', status: 'SCHEDULED', frequency: (body as { frequency: string }).frequency, nextScanAt: '2026-12-15T09:00:00+08:00', scanCount: 0, expectedCount: 8 },
    }))
    await user.selectOptions(screen.getByLabelText(/scheduled scans/i), 'monthly')
    await user.click(screen.getByRole('button', { name: /save schedule/i }))
    expect(backend.callsTo('POST', '/reconciliation-sessions')[0].body).toEqual({ roomId: 'WIL-LAB-3', frequency: 'MONTHLY' })
    expect(await screen.findByText(/Next scan: WIL Lab 3 · Dec 15, 2026/)).toBeInTheDocument()
  })

  it('dormant assets are listed with the current dormancy threshold', async () => {
    const { user } = await renderApp('/central/audit')
    await user.click(screen.getByRole('tab', { name: /dormant assets/i }))
    expect(screen.getByText(/current dormancy threshold/i)).toHaveTextContent('60 days')
    expect(screen.getByText('WIL-3DP-001 dormant for 74 days')).toBeInTheDocument()
    expect(screen.getByText('LAM-0001 dormant for 63 days')).toBeInTheDocument()
  })
})

describe('TC-30 record integrity: match rate per room', () => {
  const sessions = [
    // Newest first, as the server sends them.
    { sessionId: 'RS-004', roomId: 'WIL-LAB-3', roomName: 'WIL Lab 3', status: 'SCHEDULED', scanCount: 0 },
    { sessionId: 'RS-003', roomId: 'WIL-LAB-1', roomName: 'WIL Lab 1', status: 'FINISHED', scanCount: 4, matched: 4, missing: 0, unexpected: 0, finishedAt: '2026-12-07T10:00:00+08:00' },
    { sessionId: 'RS-002', roomId: 'WIL-LAB-3', roomName: 'WIL Lab 3', status: 'FINISHED', scanCount: 3, matched: 2, missing: 6, unexpected: 1, finishedAt: '2026-12-07T09:00:00+08:00' },
    { sessionId: 'RS-001', roomId: 'WIL-LAB-3', roomName: 'WIL Lab 3', status: 'FINISHED', scanCount: 6, matched: 6, missing: 2, unexpected: 0, finishedAt: '2026-12-06T09:00:00+08:00' },
  ]

  it('shows matched ÷ counted × 100 for each room’s latest finished session and for all rooms', async () => {
    await renderApp('/central/reconciliation', 'custodian', {
      setup: (backend) => backend.on('GET', '/reconciliation-sessions', page(sessions)),
    })
    const table = (await screen.findByRole('heading', { name: /match rate by room/i })).closest('div')!.parentElement!
    const row = (room: string) => within(table).getByText(room).closest('tr')!
    // WIL Lab 1: 4 matched of 4 counted. WIL Lab 3 uses RS-002, not the older RS-001: 2 of 3.
    expect(row('WIL Lab 1')).toHaveTextContent('RS-003')
    expect(row('WIL Lab 1').lastElementChild).toHaveTextContent('100.0%')
    expect(row('WIL Lab 3')).toHaveTextContent('RS-002')
    expect(row('WIL Lab 3').lastElementChild).toHaveTextContent('66.7%')
    // All rooms: 6 matched of 7 counted.
    const total = row('All rooms')
    expect(total).toHaveTextContent('3 finished sessions')
    expect(total.lastElementChild).toHaveTextContent('85.7%')
  })

  it('says so when no session has finished yet', async () => {
    await renderApp('/central/reconciliation')
    expect(await screen.findByText(/no finished sessions yet/i)).toBeInTheDocument()
  })

  it('shows an error with a retry when past sessions cannot be loaded', async () => {
    await renderApp('/central/reconciliation', 'custodian', {
      setup: (backend) => backend.on('GET', '/reconciliation-sessions', error(500, 'INTERNAL', 'Server error.')),
    })
    expect(await screen.findByText(/could not load past sessions: server error./i)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /retry/i })).toBeInTheDocument()
  })
})
