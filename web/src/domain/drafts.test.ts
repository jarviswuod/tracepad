import { describe, expect, it } from 'vitest'
import { DRAFT_EDITING_WINDOW_MS, draftHeading, draftPresence } from './drafts'

const saved = '2025-03-01T08:00:00.000Z'
const at = Date.parse(saved)

describe('draftPresence', () => {
  it('is editing while the draft is fresh', () => {
    expect(draftPresence(saved, at)).toBe('editing')
    expect(draftPresence(saved, at + DRAFT_EDITING_WINDOW_MS)).toBe('editing')
  })

  it('is an unsaved draft once it stops changing', () => {
    expect(draftPresence(saved, at + DRAFT_EDITING_WINDOW_MS + 1)).toBe('unsaved')
  })
})

describe('draftHeading', () => {
  it('names the device', () => {
    expect(draftHeading('editing', 'Laptop')).toBe('Laptop is editing')
    expect(draftHeading('unsaved', 'Laptop')).toBe('Unsaved draft from Laptop')
  })

  it('falls back when the name is not known', () => {
    expect(draftHeading('editing', null)).toBe('Another device is editing')
  })
})
