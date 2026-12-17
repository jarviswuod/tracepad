import { act, cleanup, render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { Note, NoteVersion } from '../domain/types'
import { NoteCard } from '../features/board/Board'
import { installThemeCss, setTestTheme, themeCssText } from '../test/themeCss'
import {
  THEME_COLORS,
  THEME_KEY,
  currentTheme,
  getThemeChoice,
  resolvedTheme,
  setThemeChoice,
  startTheme,
  useTheme,
} from './theme'

type Listener = (event: MediaQueryListEvent) => void

/** A matchMedia stand-in whose dark setting the test can flip. */
function mockColorScheme(dark: boolean) {
  const listeners = new Set<Listener>()
  const media = {
    get matches() {
      return dark
    },
    media: '(prefers-color-scheme: dark)',
    addEventListener: (_: string, listener: Listener) => listeners.add(listener),
    removeEventListener: (_: string, listener: Listener) => listeners.delete(listener),
  }
  const matchMedia = vi.fn((query: string) => {
    expect(query).toBe('(prefers-color-scheme: dark)')
    return media as unknown as MediaQueryList
  })
  vi.stubGlobal('matchMedia', matchMedia)
  return {
    listeners,
    set(next: boolean) {
      dark = next
      for (const listener of listeners) listener({ matches: next } as MediaQueryListEvent)
    },
  }
}

const now = '2026-11-24T09:00:00.000Z'

function redCard(color: string | null = '#f28b82') {
  const note: Note = {
    id: 'n1',
    userId: null,
    currentVersionId: 'v1',
    isPinned: false,
    isArchived: false,
    color,
    trashedAt: null,
    sortPosition: null,
    createdAt: now,
    updatedAt: now,
    serverUpdatedAt: null,
  }
  const version: NoteVersion = {
    id: 'v1',
    noteId: 'n1',
    parentVersionId: null,
    deviceId: 'device-1',
    kind: 'text',
    title: 'Shopping',
    body: 'Milk',
    checklistItems: null,
    createdAt: now,
    receivedAt: null,
  }
  return { note, version, daysLeft: null, labels: [] }
}

function renderCard(color?: string | null) {
  render(
    <MemoryRouter>
      <ul>
        <NoteCard card={redCard(color)} onOpen={() => {}} />
      </ul>
    </MemoryRouter>,
  )
  return screen.getByRole('button', { name: /Shopping/ })
}

beforeEach(() => setTestTheme(null))
afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  setTestTheme(null)
})

/** The two theme-color metas index.html ships with. */
function addThemeColorMetas() {
  for (const [content, media] of [
    ['#FFFFFF', '(prefers-color-scheme: light)'],
    ['#080D18', '(prefers-color-scheme: dark)'],
  ]) {
    const meta = document.createElement('meta')
    meta.name = 'theme-color'
    meta.content = content
    meta.media = media
    meta.dataset.test = 'theme-color'
    document.head.append(meta)
  }
}

function themeColors() {
  return [...document.querySelectorAll<HTMLMetaElement>('meta[name="theme-color"]')].map((meta) => meta.content)
}

describe('the theme choice', () => {
  afterEach(() => {
    document.querySelectorAll('meta[data-test="theme-color"]').forEach((meta) => meta.remove())
  })

  it('reads "system" when nothing is stored', () => {
    expect(localStorage.getItem(THEME_KEY)).toBeNull()
    expect(getThemeChoice()).toBe('system')
  })

  it('reads "system" for an unknown value', () => {
    localStorage.setItem(THEME_KEY, 'sepia')
    expect(getThemeChoice()).toBe('system')
    mockColorScheme(true)
    expect(resolvedTheme()).toBe('dark')
  })

  it('stores the choice under tracepad.theme and draws it at once', () => {
    mockColorScheme(false)
    setThemeChoice('dark')
    expect(localStorage.getItem('tracepad.theme')).toBe('dark')
    expect(getThemeChoice()).toBe('dark')
    expect(document.documentElement.dataset.theme).toBe('dark')
    setThemeChoice('system')
    expect(localStorage.getItem('tracepad.theme')).toBe('system')
    expect(document.documentElement.dataset.theme).toBe('light')
  })

  it('resolves "dark" to dark whatever the media query says, and keeps it when the browser changes', () => {
    const scheme = mockColorScheme(false)
    localStorage.setItem(THEME_KEY, 'dark')
    expect(resolvedTheme()).toBe('dark')
    const stop = startTheme()
    expect(document.documentElement.dataset.theme).toBe('dark')
    scheme.set(true)
    scheme.set(false)
    expect(document.documentElement.dataset.theme).toBe('dark')
    stop()
  })

  it('resolves "light" to light while the browser prefers dark', () => {
    mockColorScheme(true)
    localStorage.setItem(THEME_KEY, 'light')
    const stop = startTheme()
    expect(resolvedTheme()).toBe('light')
    expect(currentTheme()).toBe('light')
    stop()
  })

  it('follows a media query change while the choice is "system", and stops when asked', () => {
    const scheme = mockColorScheme(false)
    const stop = startTheme()
    expect(document.documentElement.dataset.theme).toBe('light')
    scheme.set(true)
    expect(document.documentElement.dataset.theme).toBe('dark')
    scheme.set(false)
    expect(document.documentElement.dataset.theme).toBe('light')
    stop()
    expect(scheme.listeners.size).toBe(0)
  })

  it('starts following the browser again when the choice goes back to "system"', () => {
    const scheme = mockColorScheme(false)
    localStorage.setItem(THEME_KEY, 'light')
    const stop = startTheme()
    scheme.set(true)
    expect(document.documentElement.dataset.theme).toBe('light')
    setThemeChoice('system')
    expect(document.documentElement.dataset.theme).toBe('dark')
    stop()
  })

  it('sets both theme-color metas to the resolved theme\'s color', () => {
    addThemeColorMetas()
    const scheme = mockColorScheme(false)
    const stop = startTheme()
    expect(themeColors()).toEqual(['#FFFFFF', '#FFFFFF'])
    scheme.set(true)
    expect(themeColors()).toEqual(['#0E1628', '#0E1628'])
    setThemeChoice('light')
    expect(themeColors()).toEqual(['#FFFFFF', '#FFFFFF'])
    setThemeChoice('dark')
    expect(themeColors()).toEqual(['#0E1628', '#0E1628'])
    stop()
  })

  it('uses theme.css\'s --tp-bg values for the browser bar', () => {
    const bg = [...themeCssText.matchAll(/--tp-bg:\s*(#[0-9A-Fa-f]{6});/g)].map((match) => match[1])
    expect(bg).toEqual([THEME_COLORS.light, THEME_COLORS.dark])
  })

  it('still applies the choice for this page when storage refuses to save', () => {
    mockColorScheme(false)
    const setItem = vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
      throw new Error('blocked')
    })
    setThemeChoice('dark')
    expect(document.documentElement.dataset.theme).toBe('dark')
    expect(getThemeChoice()).toBe('dark')
    setItem.mockRestore()
    setThemeChoice('system')
    expect(getThemeChoice()).toBe('system')
  })
})

describe('useTheme', () => {
  it('re-renders when data-theme on <html> changes', async () => {
    function Probe() {
      return <p>{useTheme()}</p>
    }
    render(<Probe />)
    expect(screen.getByText('light')).toBeInTheDocument()
    await act(async () => setTestTheme('dark'))
    expect(screen.getByText('dark')).toBeInTheDocument()
  })
})

describe('note cards by theme', () => {
  it('draws a Red card in its stored color in light, with a matching border', () => {
    setTestTheme('light')
    const card = renderCard()
    expect(card.style.backgroundColor).toBe('rgb(242, 139, 130)')
    expect(card.style.borderColor).toBe('rgb(242, 139, 130)')
  })

  it('draws a Red card in #5C2B29 in dark', () => {
    setTestTheme('dark')
    const card = renderCard()
    expect(card.style.backgroundColor).toBe('rgb(92, 43, 41)')
    expect(card.style.borderColor).toBe('rgb(92, 43, 41)')
  })

  it('redraws an open board when the theme changes', async () => {
    setTestTheme('light')
    const card = renderCard()
    await act(async () => setTestTheme('dark'))
    expect(card.style.backgroundColor).toBe('rgb(92, 43, 41)')
  })

  it('keeps a default card on the surface variable with the stylesheet border', () => {
    installThemeCss()
    setTestTheme('dark')
    const card = renderCard(null)
    expect(card.style.backgroundColor).toBe('var(--tp-surface)')
    expect(card.style.borderColor).toBe('')
  })
})

describe('theme.css', () => {
  it('holds the light set on :root and the dark set under data-theme="dark"', () => {
    installThemeCss()
    const root = () => getComputedStyle(document.documentElement)
    setTestTheme('light')
    expect(root().getPropertyValue('--tp-bg').trim()).toBe('#FFFFFF')
    expect(root().getPropertyValue('--tp-text').trim()).toBe('#080D18')
    expect(root().getPropertyValue('color-scheme').trim()).toBe('light')
    setTestTheme('dark')
    expect(root().getPropertyValue('--tp-bg').trim()).toBe('#0E1628')
    expect(root().getPropertyValue('--tp-text').trim()).toBe('#F7F4EC')
    expect(root().getPropertyValue('--tp-surface-raised').trim()).toBe('#21252F')
    expect(root().getPropertyValue('color-scheme').trim()).toBe('dark')
  })

  it('paints the body with the page and text colors', () => {
    installThemeCss()
    setTestTheme('dark')
    expect(getComputedStyle(document.body).backgroundColor).toBe('rgb(14, 22, 40)')
    expect(getComputedStyle(document.body).color).toBe('rgb(247, 244, 236)')
  })
})
