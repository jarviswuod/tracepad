import { useSyncExternalStore } from 'react'

/**
 * The three widths from task 37.11, modeled on Keep's web app. The CSS media queries use the
 * same numbers and point back here:
 *   narrow  under 600px          @media (max-width: 599.98px)
 *   medium  600px to 1023px      @media (min-width: 600px) and (max-width: 1023.98px)
 *   wide    1024px and up        @media (min-width: 1024px)
 * The .98 keeps a fractional width (a zoomed page) from falling between two layouts.
 */
export const MEDIUM_MIN_PX = 600
export const WIDE_MIN_PX = 1024

export const NARROW_QUERY = `(max-width: ${MEDIUM_MIN_PX - 0.02}px)`
export const MEDIUM_QUERY = `(min-width: ${MEDIUM_MIN_PX}px) and (max-width: ${WIDE_MIN_PX - 0.02}px)`
export const WIDE_QUERY = `(min-width: ${WIDE_MIN_PX}px)`

/**
 * Task 37.12: the history and conflict compare panes sit side by side from this width and stack
 * below it. The CSS uses @media (min-width: 840px) and points back here.
 */
export const COMPARE_SIDE_BY_SIDE_MIN_PX = 840
export const COMPARE_SIDE_BY_SIDE_QUERY = `(min-width: ${COMPARE_SIDE_BY_SIDE_MIN_PX}px)`

/**
 * Task 37.12: a touch screen, which has no hover or only a coarse pointer. The CSS uses
 * @media (hover: none), (pointer: coarse) and points back here.
 */
export const TOUCH_QUERY = '(hover: none), (pointer: coarse)'

export type ScreenWidth = 'narrow' | 'medium' | 'wide'

function matches(query: string): boolean {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return false
  return window.matchMedia(query).matches
}

/** The layout for the window's width now. Without matchMedia (tests, old browsers) it is wide. */
export function currentScreenWidth(): ScreenWidth {
  if (matches(NARROW_QUERY)) return 'narrow'
  if (matches(MEDIUM_QUERY)) return 'medium'
  return 'wide'
}

/** Calls `onChange` whenever the window crosses a breakpoint. Returns a function that stops. */
export function watchScreenWidth(onChange: () => void): () => void {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return () => {}
  const lists = [NARROW_QUERY, MEDIUM_QUERY, WIDE_QUERY].map((query) => window.matchMedia(query))
  for (const list of lists) list.addEventListener?.('change', onChange)
  return () => {
    for (const list of lists) list.removeEventListener?.('change', onChange)
  }
}

/** The current layout, re-rendering when the width crosses a breakpoint. */
export function useScreenWidth(): ScreenWidth {
  return useSyncExternalStore(watchScreenWidth, currentScreenWidth, () => 'wide')
}

/** True on a touch screen (task 37.12). Without matchMedia (tests, old browsers) it is false. */
export function isTouchScreen(): boolean {
  return matches(TOUCH_QUERY)
}

function watchTouchScreen(onChange: () => void): () => void {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return () => {}
  const list = window.matchMedia(TOUCH_QUERY)
  list.addEventListener?.('change', onChange)
  return () => list.removeEventListener?.('change', onChange)
}

/** Whether this is a touch screen, re-rendering if that changes (a tablet's keyboard cover). */
export function useTouchScreen(): boolean {
  return useSyncExternalStore(watchTouchScreen, isTouchScreen, () => false)
}
