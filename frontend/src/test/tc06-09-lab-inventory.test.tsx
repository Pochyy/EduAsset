// TC-06 · 1-to-1 turnover: the lab sees the released unit in its machine slot (FR-2.09)
// TC-09 · Partial filament return and re-issue: the new spool is visible to the lab (FR-2.11)
import { screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { renderApp } from './renderApp'

describe('TC-06 / TC-09 Lab Inventory shows what is installed in each machine slot', () => {
  it('takes slot occupants from the server’s lab inventory, even when /units does not list the unit', async () => {
    // QA 1: FIL-WIL-2026-015 was released into Spool-1 but was missing from the lab's /units list,
    // so the screen showed "Spool-1: empty".
    await renderApp('/lab/inventory', 'labManager', {
      setup: (backend) =>
        backend.on('GET', '/labs/WIL-LAB-1/inventory', {
          body: [
            { machineId: 'WIL-3DP-001', slotId: '3DP1-SPL1', slotName: 'Spool-1', unitId: 'FIL-WIL-2026-015' },
            { machineId: 'WIL-3DP-001', slotId: '3DP1-SPL2', slotName: 'Spool-2', unitId: 'FIL-WIL-2026-014' },
          ],
        }),
    })
    expect(await screen.findByText(/Spool-1: FIL-WIL-2026-015/)).toBeInTheDocument()
    expect(screen.getByText(/Spool-2: FIL-WIL-2026-014/)).toBeInTheDocument()
  })

  it('shows an empty slot as empty', async () => {
    await renderApp('/lab/inventory', 'labManager', {
      setup: (backend) =>
        backend.on('GET', '/labs/WIL-LAB-1/inventory', {
          body: [
            { machineId: 'WIL-3DP-001', slotId: '3DP1-SPL1', slotName: 'Spool-1', unitId: 'FIL-WIL-2026-014' },
            { machineId: 'WIL-3DP-001', slotId: '3DP1-SPL2', slotName: 'Spool-2', unitId: null },
          ],
        }),
    })
    expect(await screen.findByText(/Spool-2: empty/)).toBeInTheDocument()
  })

  it('falls back to the /units list if the lab inventory cannot be loaded', async () => {
    // The fake backend answers 404 for the inventory endpoint unless a test sets it up.
    await renderApp('/lab/inventory', 'labManager')
    expect(await screen.findByText(/Spool-1: FIL-WIL-2026-014/)).toBeInTheDocument()
  })
})
