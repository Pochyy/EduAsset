// TC-12 · Incident reporting and work orders (FR-3.10–3.12) — against the real backend.
// The successful report creates a real incident (and, the first time, a work order) and stores
// the test photo in the Supabase bucket.
import { screen, waitFor, within } from '@testing-library/react'
import type { UserEvent } from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'
import { renderApp } from './renderApp'
import { readAll, type UnitRow } from './realBackend'

// The smallest valid JPEG (1×1 pixel), so the server and storage accept it as a real image.
const JPEG_BYTES = Uint8Array.from(
  atob(
    '/9j/4AAQSkZJRgABAQEASABIAAD/2wBDAP//////////////////////////////////////////////////////////////////////////////////////wAALCAABAAEBAREA/8QAFAABAAAAAAAAAAAAAAAAAAAACv/EABQQAQAAAAAAAAAAAAAAAAAAAAD/2gAIAQEAAD8AN//Z',
  ),
  (char) => char.charCodeAt(0),
)
const jpeg = () => new File([JPEG_BYTES], 'jam.jpg', { type: 'image/jpeg' })

async function fillReport(
  user: UserEvent,
  assetId: string,
  { photo = true, recurring = true }: { photo?: boolean; recurring?: boolean } = {},
) {
  await user.type(screen.getByLabelText(/asset id \(scan qr or type\)/i), assetId)
  await user.click(screen.getByRole('button', { name: 'Jam' }))
  if (recurring) await user.click(screen.getByRole('checkbox', { name: /recurring defect/i }))
  await user.type(screen.getByLabelText('Description'), 'Paper jams at tray 2 every 20 pages')
  if (photo) await user.upload(screen.getByLabelText(/upload photo/i), jpeg())
  await user.click(screen.getByRole('button', { name: /submit report/i }))
}

const labUnits = (labId: string) =>
  readAll<UnitRow>('custodian', '/units').then((units) => units.filter((unit) => unit.labId === labId))

/**
 * A device in Lab 3 that can take a recurring report. One that already needs maintenance comes
 * first, so repeated test runs do not keep sending working devices into maintenance.
 */
async function lab3Device() {
  const candidates = (await labUnits('WIL-LAB-3')).filter((entry) =>
    ['OPERATIONAL', 'NEEDS_MAINTENANCE'].includes(entry.healthState) && entry.inventoryStatus !== 'RETIRED',
  )
  const unit =
    candidates.find((entry) => entry.healthState === 'NEEDS_MAINTENANCE') ?? candidates[0]
  if (!unit) throw new Error('WIL Lab 3 has no device that can take an incident report.')
  return unit
}

describe('TC-12 incident reporting and work orders', () => {
  it('a report without a photo is refused and nothing is sent', async () => {
    const device = await lab3Device()
    const { user, backend } = await renderApp('/lab/incidents', 'labAssistant')
    await fillReport(user, device.assetId, { photo: false })
    expect(screen.getByText(/attach a photo of the item/i)).toBeInTheDocument()
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(backend.callsTo('POST', '/incidents')).toHaveLength(0)
  })

  it('a recurring jam with a JPEG photo is saved by the server, and the screen confirms what it did', async () => {
    const device = await lab3Device()
    const { user, backend } = await renderApp('/lab/incidents', 'labAssistant')
    await fillReport(user, device.assetId)

    const dialog = await screen.findByRole('dialog')
    expect(within(dialog).getByText('NEEDS_MAINTENANCE + service ticket')).toBeInTheDocument()
    expect(within(dialog).getByText('jam.jpg')).toBeInTheDocument()
    await user.click(within(dialog).getByRole('button', { name: /submit report/i }))

    await waitFor(() => expect(backend.callsTo('POST', '/incidents')[0]?.status).toBeDefined())
    const [sent] = backend.callsTo('POST', '/incidents')
    const form = sent.body as FormData
    expect(form.get('assetId')).toBe(device.assetId)
    expect(form.get('type')).toBe('JAM')
    expect(form.get('recurring')).toBe('true')
    expect((form.get('photo') as File).type).toBe('image/jpeg')

    expect(sent.status).toBe(201)
    const saved = sent.response as {
      incidentId: string
      workOrderId: string
      workOrderCreated: boolean
      healthState: string
      photoUrl: string | null
    }
    // A recurring defect always ends up with a work order: a new one, or the device's open one.
    expect(saved.workOrderId).toMatch(/^WO-\d+$/)
    expect(saved.healthState).toBe('NEEDS_MAINTENANCE')
    expect(saved.photoUrl).toBeTruthy()
    const confirmation = saved.workOrderCreated
      ? `${device.assetId} set to NEEDS_MAINTENANCE; service ticket ${saved.workOrderId}`
      : `${saved.incidentId} logged in the history of ${device.assetId}`
    expect(await screen.findByText(new RegExp(confirmation))).toBeInTheDocument()
    // The screen reloads live data so the work order shows up.
    await waitFor(() => expect(backend.callsTo('GET', '/work-orders').length).toBeGreaterThan(1))
  })

  it('a report on another lab’s asset is refused and nothing is sent', async () => {
    const other = (await readAll<UnitRow>('custodian', '/units')).find(
      (unit) => unit.labId && unit.labId !== 'WIL-LAB-3',
    )!
    const { user, backend } = await renderApp('/lab/incidents', 'labAssistant')
    await fillReport(user, other.assetId)
    expect(screen.getByText(new RegExp(`${other.assetId} is not registered in your lab`))).toBeInTheDocument()
    expect(backend.callsTo('POST', '/incidents')).toHaveLength(0)
  })

  it('the Lab 1 manager does not see other labs’ work orders', async () => {
    const all = await readAll<{ workOrderId: string; assetId: string }>('custodian', '/work-orders')
    const lab1 = new Set((await labUnits('WIL-LAB-1')).map((unit) => unit.assetId))
    expect(all.some((order) => !lab1.has(order.assetId))).toBe(true)
    await renderApp('/lab/work-orders', 'labManager')
    for (const order of all.filter((entry) => !lab1.has(entry.assetId))) {
      expect(screen.queryByText(order.workOrderId, { exact: false })).not.toBeInTheDocument()
    }
  })

  it('the Lab 3 assistant does not see other labs’ work orders', async () => {
    const all = await readAll<{ workOrderId: string; assetId: string }>('custodian', '/work-orders')
    const lab3 = new Set((await labUnits('WIL-LAB-3')).map((unit) => unit.assetId))
    await renderApp('/lab/work-orders', 'labAssistant')
    for (const order of all.filter((entry) => !lab3.has(entry.assetId))) {
      expect(screen.queryByText(order.workOrderId, { exact: false })).not.toBeInTheDocument()
    }
  })
})
