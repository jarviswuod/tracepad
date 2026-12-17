import { describe, expect, it } from 'vitest'
import { NOTE_COLORS, noteSurface } from './colors'

describe('noteSurface', () => {
  const stored = (name: string) => NOTE_COLORS.find((color) => color.name === name)!.value

  it('keeps the stored values', () => {
    expect(NOTE_COLORS.map((color) => color.value)).toEqual([
      null,
      '#f28b82',
      '#fff475',
      '#ccff90',
      '#aecbfa',
      '#e8eaed',
    ])
  })

  it('draws every stored color as itself in light', () => {
    for (const { value } of NOTE_COLORS.filter((color) => color.value != null)) {
      expect(noteSurface(value, 'light')).toBe(value)
    }
  })

  it('draws every stored color in its deeper shade in dark', () => {
    expect(noteSurface(stored('Red'), 'dark')).toBe('#5C2B29')
    expect(noteSurface(stored('Yellow'), 'dark')).toBe('#635D19')
    expect(noteSurface(stored('Green'), 'dark')).toBe('#345920')
    expect(noteSurface(stored('Blue'), 'dark')).toBe('#1E3A5F')
    expect(noteSurface(stored('Gray'), 'dark')).toBe('#3C3F43')
  })

  it('draws the default note with the card surface in both themes', () => {
    expect(noteSurface(null, 'light')).toBe('var(--tp-surface)')
    expect(noteSurface(null, 'dark')).toBe('var(--tp-surface)')
  })
})
