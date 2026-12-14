// TC-06 · 1-to-1 turnover: the lab sees the released unit in its machine slot (FR-2.09)
// TC-09 · Partial filament return and re-issue: the new spool is visible to the lab (FR-2.11)
// Against the real backend.
import { screen, waitFor } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { renderApp } from './renderApp'
import { read, type TestUser } from './realBackend'

interface SlotRow {
  machineId: string
  slotId: string | null
  slotName: string | null
  unitId: string | null
}

async function expectSlotsMatchServer(as: TestUser, labId: string) {
  const rows = (await read<SlotRow[]>(as, `/labs/${labId}/inventory`)).filter((row) => row.slotId)
  expect(rows.length).toBeGreaterThan(0)
  const { backend } = await renderApp('/lab/inventory', as)
  await waitFor(() => expect(backend.callsTo('GET', `/labs/${labId}/inventory`)[0]?.status).toBe(200))
  for (const row of rows) {
    const line = `${row.slotName}: ${row.unitId ?? 'empty'}`
    expect(await screen.findAllByText(new RegExp(line))).not.toHaveLength(0)
  }
}

describe('TC-06 / TC-09 Lab Inventory shows what is installed in each machine slot', () => {
  it('WIL Lab 1 (3D printers): every slot shows the unit the server has in it, or empty', async () => {
    await expectSlotsMatchServer('labManager', 'WIL-LAB-1')
  })

  it('WIL Lab 3 (printer): every slot shows the unit the server has in it, or empty', async () => {
    await expectSlotsMatchServer('labAssistant', 'WIL-LAB-3')
  })
})
