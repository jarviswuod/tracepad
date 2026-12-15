import { act } from '@testing-library/react'
import { vi } from 'vitest'

type Listener = (event: MediaQueryListEvent) => void

/** True when a width query such as "(min-width: 600px) and (max-width: 1023.98px)" holds at `width`. */
function widthMatches(query: string, width: number): boolean {
  const parts = query.split(/\s+and\s+/)
  return parts.every((part) => {
    const min = /\(min-width:\s*([\d.]+)px\)/.exec(part)
    if (min) return width >= Number(min[1])
    const max = /\(max-width:\s*([\d.]+)px\)/.exec(part)
    if (max) return width <= Number(max[1])
    return false
  })
}

/** Task 37.12's touch query, "(hover: none), (pointer: coarse)", or either half of it. */
function isTouchQuery(query: string): boolean {
  return /hover:\s*none|pointer:\s*coarse/.test(query)
}

/**
 * A matchMedia stand-in that answers width queries for a window the test can resize.
 * jsdom draws @media rules at a fixed width, so CSS at each width is checked in Playwright.
 * `touch` answers task 37.12's touch query. Anything else (prefers-color-scheme, reduced
 * motion) doesn't match.
 */
export function mockScreenWidth(initial: number, { touch = false }: { touch?: boolean } = {}) {
  let width = initial
  const answer = (query: string, at: number) => (isTouchQuery(query) ? touch : widthMatches(query, at))
  const lists = new Map<string, { listeners: Set<Listener>; matches: boolean }>()
  vi.stubGlobal('matchMedia', (query: string) => {
    let entry = lists.get(query)
    if (!entry) {
      entry = { listeners: new Set(), matches: answer(query, width) }
      lists.set(query, entry)
    }
    const listeners = entry.listeners
    return {
      media: query,
      get matches() {
        return answer(query, width)
      },
      addEventListener: (_: string, listener: Listener) => listeners.add(listener),
      removeEventListener: (_: string, listener: Listener) => listeners.delete(listener),
      addListener: (listener: Listener) => listeners.add(listener),
      removeListener: (listener: Listener) => listeners.delete(listener),
    } as unknown as MediaQueryList
  })
  return {
    /** Resizes the window and fires change on every query whose answer flipped. */
    resize(next: number) {
      act(() => {
        width = next
        for (const [query, entry] of lists) {
          const matches = answer(query, next)
          if (matches === entry.matches) continue
          entry.matches = matches
          for (const listener of entry.listeners) listener({ matches, media: query } as MediaQueryListEvent)
        }
      })
    },
  }
}

/** Puts jsdom back to having no matchMedia. */
export function restoreScreenWidth() {
  vi.unstubAllGlobals()
}
