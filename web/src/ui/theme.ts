import { useSyncExternalStore } from 'react'

/** The theme drawn on screen. theme.css reads it from data-theme on <html>. */
export type Theme = 'light' | 'dark'

/** What the user picked in Settings. "system" follows the browser's light or dark setting. */
export type ThemeChoice = 'system' | 'light' | 'dark'

/** A browser preference, not an account one, so log out leaves it alone. index.html reads it too. */
export const THEME_KEY = 'tracepad.theme'

const DARK_QUERY = '(prefers-color-scheme: dark)'

/**
 * The browser bar color for each theme: the --tp-bg values in theme.css.
 * theme.test.tsx checks that the two stay the same.
 */
export const THEME_COLORS: Record<Theme, string> = { light: '#FFFFFF', dark: '#0E1628' }

// The choice for this page when localStorage refuses to save it.
let unsavedChoice: ThemeChoice | null = null

/** The stored choice. A missing, unknown or unreadable value counts as "system". */
export function getThemeChoice(): ThemeChoice {
  if (unsavedChoice) return unsavedChoice
  try {
    const value = localStorage.getItem(THEME_KEY)
    return value === 'light' || value === 'dark' ? value : 'system'
  } catch {
    return 'system'
  }
}

function prefersDark(): boolean {
  return typeof window.matchMedia === 'function' && window.matchMedia(DARK_QUERY).matches
}

/** The theme the stored choice draws now: the choice itself, or the browser's setting for "system". */
export function resolvedTheme(): Theme {
  const choice = getThemeChoice()
  if (choice !== 'system') return choice
  return prefersDark() ? 'dark' : 'light'
}

function applyTheme() {
  const theme = resolvedTheme()
  document.documentElement.dataset.theme = theme
  for (const meta of document.querySelectorAll<HTMLMetaElement>('meta[name="theme-color"]')) {
    meta.content = THEME_COLORS[theme]
  }
}

/** Saves the choice and draws it at once. If storage is blocked, it still applies for this page. */
export function setThemeChoice(choice: ThemeChoice) {
  try {
    localStorage.setItem(THEME_KEY, choice)
    unsavedChoice = null
  } catch {
    unsavedChoice = choice
  }
  applyTheme()
}

/**
 * Takes over from the script in index.html: draws the stored choice, sets the theme-color metas,
 * and follows the browser's setting while the choice is "system". Returns a function that stops following.
 */
export function startTheme(): () => void {
  applyTheme()
  if (typeof window.matchMedia !== 'function') return () => {}
  const media = window.matchMedia(DARK_QUERY)
  media.addEventListener('change', applyTheme)
  return () => media.removeEventListener('change', applyTheme)
}

/** The theme on <html> now. Anything but "dark" counts as light. */
export function currentTheme(): Theme {
  return document.documentElement.dataset.theme === 'dark' ? 'dark' : 'light'
}

function subscribe(onChange: () => void) {
  const observer = new MutationObserver(onChange)
  observer.observe(document.documentElement, { attributes: true, attributeFilter: ['data-theme'] })
  return () => observer.disconnect()
}

/** The current theme, re-rendering when data-theme on <html> changes. */
export function useTheme(): Theme {
  return useSyncExternalStore(subscribe, currentTheme, () => 'light')
}
