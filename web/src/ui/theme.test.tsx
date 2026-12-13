import { act, cleanup, render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { Note, NoteVersion } from '../domain/types'
import { NoteCard } from '../features/board/Board'
import { installThemeCss, setTestTheme } from '../test/themeCss'
import { currentTheme, followSystemTheme, useTheme } from './theme'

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

describe('followSystemTheme', () => {
  it('sets dark on <html> when the browser prefers dark', () => {
    mockColorScheme(true)
    const stop = followSystemTheme()
    expect(document.documentElement.dataset.theme).toBe('dark')
    expect(currentTheme()).toBe('dark')
    stop()
  })

  it('sets light when the browser prefers light', () => {
    mockColorScheme(false)
    const stop = followSystemTheme()
    expect(document.documentElement.dataset.theme).toBe('light')
    stop()
  })

  it('switches live when the media query changes, and stops when asked', () => {
    const scheme = mockColorScheme(false)
    const stop = followSystemTheme()
    scheme.set(true)
    expect(document.documentElement.dataset.theme).toBe('dark')
    scheme.set(false)
    expect(document.documentElement.dataset.theme).toBe('light')
    stop()
    expect(scheme.listeners.size).toBe(0)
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
    expect(root().getPropertyValue('--tp-surface-raised').trim()).toBe('#18243F')
    expect(root().getPropertyValue('color-scheme').trim()).toBe('dark')
  })

  it('paints the body with the page and text colors', () => {
    installThemeCss()
    setTestTheme('dark')
    expect(getComputedStyle(document.body).backgroundColor).toBe('rgb(14, 22, 40)')
    expect(getComputedStyle(document.body).color).toBe('rgb(247, 244, 236)')
  })
})
