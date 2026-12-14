// TC-18 · Reconciliation and dormant-asset flag (FR-3.26, FR-3.27)
// TC-30 · Record integrity at the end of the pilot (NFR-R2)
// Against the real backend: each run creates real reconciliation sessions and flags.
import { screen, waitFor, within } from '@testing-library/react'
import type { UserEvent } from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'
import { renderApp } from './renderApp'
import { read, readAll, type FlagRow, type UnitRow } from './realBackend'

async function scan(user: UserEvent, assetId: string) {
  const input = screen.getByLabelText(/scanned asset id/i)
  await user.clear(input)
  await user.type(input, assetId)
  await user.click(screen.getByRole('button', { name: /add scan/i }))
  // The scan is saved on the server first; wait until the screen has taken it (the field clears)
  // or refused it (an error shows) before the next one.
  await waitFor(() => expect((input as HTMLInputElement).value === '' || screen.queryByRole('alert') !== null).toBe(true))
}

/** Two units the server places in WIL Lab 3, and one that belongs somewhere else. */
async function scanPlan() {
  const units = await readAll<UnitRow>('custodian', '/units')
  // The server expects only durable equipment in a room (consumables are not walked).
  const inRoom = units.filter(
    (unit) => unit.labId === 'WIL-LAB-3' && unit.category === 'DURABLE' && unit.inventoryStatus !== 'RETIRED',
  )
  const elsewhere = units.find((unit) => unit.labId && unit.labId !== 'WIL-LAB-3' && unit.inventoryStatus !== 'RETIRED')!
  expect(inRoom.length).toBeGreaterThanOrEqual(2)
  return { first: inRoom[0].assetId, second: inRoom[1].assetId, stranger: elsewhere.assetId }
}

describe('TC-18 reconciliation and dormant-asset flag', () => {
  it('starting a session for WIL Lab 3 creates it on the server and lists the units expected there', async () => {
    const { user, backend } = await renderApp('/central/reconciliation')
    await user.selectOptions(screen.getByLabelText(/room to reconcile/i), 'WIL Lab 3')
    await user.click(screen.getByRole('button', { name: /start scan session/i }))
    await waitFor(() => expect(backend.callsTo('POST', '/reconciliation-sessions')[0]?.status).toBeDefined())
    const [start] = backend.callsTo('POST', '/reconciliation-sessions')
    expect(start.body).toEqual({ roomId: 'WIL-LAB-3', frequency: 'ONCE' })
    expect(start.status).toBeLessThan(300)
    expect(await screen.findByText(/0 of [1-9]\d* expected units scanned/i)).toBeInTheDocument()
  })

  it('the same asset scanned twice in a session is refused, and the server got it once', async () => {
    const { first } = await scanPlan()
    const { user, backend } = await renderApp('/central/reconciliation')
    await user.selectOptions(screen.getByLabelText(/room to reconcile/i), 'WIL Lab 3')
    await user.click(screen.getByRole('button', { name: /start scan session/i }))
    await screen.findByText(/expected units scanned/i)
    await scan(user, first)
    await scan(user, first)
    expect(screen.getByRole('alert')).toHaveTextContent(`${first} was already scanned in this session.`)
    const scans = backend.callsTo('POST', /\/reconciliation-sessions\/.+\/scans/)
    expect(scans).toHaveLength(1)
    await waitFor(() => expect(scans[0].status).toBeLessThan(300))
  })

  it('finishing shows the server’s matched, missing and unexpected lists and the flags it raised', async () => {
    const { first, second, stranger } = await scanPlan()
    const { user, backend } = await renderApp('/central/reconciliation')
    await user.selectOptions(screen.getByLabelText(/room to reconcile/i), 'WIL Lab 3')
    await user.click(screen.getByRole('button', { name: /start scan session/i }))
    await screen.findByText(/expected units scanned/i)
    for (const id of [first, second, stranger]) await scan(user, id)
    expect(screen.getByText(/unexpected in this room/i).parentElement).toHaveTextContent(stranger)

    await user.click(screen.getByRole('button', { name: /finish & compare/i }))
    const strip = await screen.findByRole('region', { name: 'Reconciliation result' })
    const [finish] = backend.callsTo('POST', /\/reconciliation-sessions\/.+\/finish/)
    const result = finish.response as { matched: string[]; missing: string[]; unexpected: string[]; flagsCreated: number }
    expect(finish.status).toBe(200)
    expect(result.matched).toEqual(expect.arrayContaining([first, second]))
    expect(result.unexpected).toEqual([stranger])

    expect(within(strip).getByText('Matched').parentElement).toHaveTextContent(String(result.matched.length))
    expect(within(strip).getByText('Missing').parentElement).toHaveTextContent(String(result.missing.length))
    expect(within(strip).getByText('Unexpected').parentElement).toHaveTextContent('1')
    if (result.missing.length) expect(screen.getByText(new RegExp(`Missing: ${result.missing[0]}`))).toBeInTheDocument()
    expect(screen.getByText(new RegExp(`Unexpected: ${stranger}`))).toBeInTheDocument()
    expect(
      await screen.findByText(
        `${result.missing.length} missing and 1 unexpected unit(s). ${result.flagsCreated} new flag(s) sent to the Audit Queue.`,
      ),
    ).toBeInTheDocument()
  })

  it('saving a schedule asks the server and shows the next scan date it returns', async () => {
    const { user, backend } = await renderApp('/central/reconciliation')
    await user.selectOptions(screen.getByLabelText(/room to reconcile/i), 'WIL Lab 3')
    await user.selectOptions(screen.getByLabelText(/scheduled scans/i), 'monthly')
    await user.click(screen.getByRole('button', { name: /save schedule/i }))
    await waitFor(() => expect(backend.callsTo('POST', '/reconciliation-sessions')[0]?.status).toBeDefined())
    const [saved] = backend.callsTo('POST', '/reconciliation-sessions')
    expect(saved.body).toEqual({ roomId: 'WIL-LAB-3', frequency: 'MONTHLY' })
    const next = (saved.response as { nextScanAt: string }).nextScanAt
    const day = new Date(next).toLocaleString('en-US', { month: 'short', day: 'numeric', year: 'numeric', timeZone: 'Asia/Manila' })
    expect(await screen.findByText(new RegExp(`Next scan: WIL Lab 3 · ${day}`))).toBeInTheDocument()
  })

  it('dormant assets are listed with the server’s dormancy threshold', async () => {
    const policy = await read<{ dormantDays: number }>('custodian', '/settings/policy')
    const dormant = await readAll<FlagRow>('custodian', '/audit-flags?type=DORMANT&reviewed=false')
    const { user } = await renderApp('/central/audit')
    await user.click(screen.getByRole('tab', { name: /dormant assets/i }))
    expect(screen.getByText(/current dormancy threshold/i)).toHaveTextContent(`${policy.dormantDays} days`)
    for (const flag of dormant) expect(screen.getAllByText(flag.title).length).toBeGreaterThan(0)
  })
})

describe('TC-30 record integrity: match rate per room', () => {
  interface Session {
    sessionId: string
    roomId: string
    roomName: string
    status: string
    matched?: number
    unexpected?: number
  }

  it('shows matched ÷ counted × 100 for each room’s latest finished session and for all rooms', async () => {
    const sessions = await readAll<Session>('custodian', '/reconciliation-sessions')
    const latest = new Map<string, Session>()
    for (const session of sessions) {
      if (session.status === 'FINISHED' && !latest.has(session.roomId)) latest.set(session.roomId, session)
    }
    expect(latest.size).toBeGreaterThan(0)
    const rate = (matched: number, counted: number) => (counted ? `${((matched / counted) * 100).toFixed(1)}%` : '—')

    await renderApp('/central/reconciliation')
    const table = (await screen.findByRole('heading', { name: /match rate by room/i })).closest('div')!.parentElement!
    // The sessions load after the heading shows; wait for every room's row.
    for (const session of latest.values()) await within(table).findByText(session.roomName)
    const row = (text: string) => within(table).getByText(text).closest('tr')!
    let matched = 0
    let counted = 0
    for (const session of latest.values()) {
      const roomCounted = (session.matched ?? 0) + (session.unexpected ?? 0)
      matched += session.matched ?? 0
      counted += roomCounted
      expect(row(session.roomName)).toHaveTextContent(session.sessionId)
      expect(row(session.roomName).lastElementChild).toHaveTextContent(rate(session.matched ?? 0, roomCounted))
    }
    const total = row('All rooms')
    expect(total).toHaveTextContent(`${latest.size} finished session`)
    expect(total.lastElementChild).toHaveTextContent(rate(matched, counted))
  })
})
