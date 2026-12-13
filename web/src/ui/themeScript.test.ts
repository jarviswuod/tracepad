import { readFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { afterEach, describe, expect, it, vi } from 'vitest'

/** Task 37.4: the inline script at the top of index.html's <head> sets data-theme before the CSS paints. */
const html = readFileSync(resolve(dirname(fileURLToPath(import.meta.url)), '../../index.html'), 'utf8')
const doc = new DOMParser().parseFromString(html, 'text/html')
const script = doc.head.querySelector('script:not([src])')

function run(stored: string | null, prefersDark: boolean | null) {
  if (stored != null) localStorage.setItem('tracepad.theme', stored)
  vi.stubGlobal(
    'matchMedia',
    prefersDark == null ? undefined : (query: string) => ({ matches: query === '(prefers-color-scheme: dark)' && prefersDark }),
  )
  delete document.documentElement.dataset.theme
  new Function(script!.textContent!)()
  return document.documentElement.dataset.theme
}

afterEach(() => {
  vi.unstubAllGlobals()
  vi.restoreAllMocks()
  delete document.documentElement.dataset.theme
})

describe('the no-flash script in index.html', () => {
  it('is a short inline script before every stylesheet and the app', () => {
    expect(script).not.toBeNull()
    expect(script!.hasAttribute('type')).toBe(false)
    expect(script!.textContent).not.toMatch(/\bimport\b/)
    expect(script!.textContent!.trim().split('\n').length).toBeLessThan(20)
    const first = doc.head.querySelector('script, link, style')
    expect(first).toBe(script)
  })

  it('follows the browser when nothing or "system" is stored', () => {
    expect(run(null, true)).toBe('dark')
    localStorage.removeItem('tracepad.theme')
    expect(run(null, false)).toBe('light')
    expect(run('system', true)).toBe('dark')
  })

  it('uses a stored "dark" or "light" whatever the browser prefers', () => {
    expect(run('dark', false)).toBe('dark')
    expect(run('light', true)).toBe('light')
  })

  it('treats an unknown value as "system"', () => {
    expect(run('sepia', true)).toBe('dark')
  })

  it('falls back to light with no matchMedia, and survives blocked storage', () => {
    expect(run(null, null)).toBe('light')
    vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => {
      throw new Error('blocked')
    })
    expect(run(null, true)).toBe('dark')
  })
})
