// TC-12 · Incident reporting and work orders (FR-3.10–3.12)
import { screen, waitFor, within } from '@testing-library/react'
import type { UserEvent } from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'
import { renderApp } from './renderApp'
import { error } from './fakeBackend'

const jpeg = () => new File([new Uint8Array([0xff, 0xd8, 0xff, 0xe0])], 'jam.jpg', { type: 'image/jpeg' })

async function fillReport(user: UserEvent, assetId: string, { photo = true } = {}) {
  await user.type(screen.getByLabelText(/asset id \(scan qr or type\)/i), assetId)
  await user.click(screen.getByRole('button', { name: 'Jam' }))
  await user.click(screen.getByRole('checkbox', { name: /recurring defect/i }))
  await user.type(screen.getByLabelText('Description'), 'Paper jams at tray 2 every 20 pages')
  if (photo) await user.upload(screen.getByLabelText(/upload photo/i), jpeg())
  await user.click(screen.getByRole('button', { name: /submit report/i }))
}

describe('TC-12 incident reporting and work orders', () => {
  it('a report without a photo is refused and nothing is sent', async () => {
    const { user, backend } = await renderApp('/lab/incidents', 'labAssistant')
    await fillReport(user, 'WIL-PRN-01', { photo: false })
    expect(screen.getByText(/attach a photo of the item/i)).toBeInTheDocument()
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(backend.callsTo('POST', '/incidents')).toHaveLength(0)
  })

  it('a recurring jam with a JPEG photo is sent as one multipart report, and the work order is confirmed', async () => {
    const { user, backend } = await renderApp('/lab/incidents', 'labAssistant')
    backend.on('POST', '/incidents', {
      status: 201,
      body: { incidentId: 'INC-0001', workOrderId: 'WO-0032', workOrderCreated: true, healthState: 'NEEDS_MAINTENANCE' },
    })
    await fillReport(user, 'WIL-PRN-01')

    const dialog = await screen.findByRole('dialog')
    expect(within(dialog).getByText('NEEDS_MAINTENANCE + service ticket')).toBeInTheDocument()
    expect(within(dialog).getByText('jam.jpg')).toBeInTheDocument()
    await user.click(within(dialog).getByRole('button', { name: /submit report/i }))

    await waitFor(() => expect(backend.callsTo('POST', '/incidents')).toHaveLength(1))
    const form = backend.callsTo('POST', '/incidents')[0].body as FormData
    expect(form).toBeInstanceOf(FormData)
    expect(form.get('assetId')).toBe('WIL-PRN-01')
    expect(form.get('type')).toBe('JAM')
    expect(form.get('recurring')).toBe('true')
    expect((form.get('photo') as File).type).toBe('image/jpeg')
    expect(await screen.findByText(/WIL-PRN-01 set to NEEDS_MAINTENANCE; service ticket WO-0032/)).toBeInTheDocument()
    // The screen reloads live data so the new work order shows up.
    expect(backend.callsTo('GET', '/work-orders').length).toBeGreaterThan(1)
  })

  it('if the server cannot store the photo, the user sees why and keeps the report', async () => {
    const { user, backend } = await renderApp('/lab/incidents', 'labAssistant')
    backend.on('POST', '/incidents', error(503, 'STORAGE_UNAVAILABLE', 'Photo storage is unavailable. Try again shortly.'))
    await fillReport(user, 'WIL-PRN-01')
    await user.click(within(await screen.findByRole('dialog')).getByRole('button', { name: /submit report/i }))
    expect(await screen.findByText('Photo storage is unavailable. Try again shortly.')).toBeInTheDocument()
    expect(screen.getByRole('dialog')).toBeInTheDocument()
    expect(screen.getByLabelText('Description')).toHaveValue('Paper jams at tray 2 every 20 pages')
  })

  it('a report on another lab’s asset is refused', async () => {
    const { user, backend } = await renderApp('/lab/incidents', 'labAssistant')
    await fillReport(user, 'WIL-PRN-02')
    expect(screen.getByText(/WIL-PRN-02 is not registered in your lab/)).toBeInTheDocument()
    expect(backend.callsTo('POST', '/incidents')).toHaveLength(0)
  })

  it('Work Orders lists only the user’s own lab', async () => {
    await renderApp('/lab/work-orders', 'labManager')
    expect(screen.queryByText('WIL-PRN-02', { exact: false })).not.toBeInTheDocument()
    expect(screen.getAllByText(/WIL-3DP-00[12]/).length).toBeGreaterThan(0)
  })

  it('the Lab 3 assistant does not see Lab 1 or Lab 2 work orders', async () => {
    await renderApp('/lab/work-orders', 'labAssistant')
    expect(screen.queryByText(/WIL-PRN-02|WIL-3DP-00[12]/)).not.toBeInTheDocument()
  })
})
