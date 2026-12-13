import { useSyncExternalStore } from 'react'

/** The theme drawn on screen. theme.css reads it from data-theme on <html>. */
export type Theme = 'light' | 'dark'

const DARK_QUERY = '(prefers-color-scheme: dark)'

function setTheme(theme: Theme) {
  document.documentElement.dataset.theme = theme
}

/**
 * Sets data-theme on <html> from the browser's light or dark setting and follows changes live.
 * Returns a function that stops following. Task 37.4 adds the user's own choice on top.
 */
export function followSystemTheme(): () => void {
  if (typeof window.matchMedia !== 'function') {
    setTheme('light')
    return () => {}
  }
  const media = window.matchMedia(DARK_QUERY)
  const apply = () => setTheme(media.matches ? 'dark' : 'light')
  apply()
  media.addEventListener('change', apply)
  return () => media.removeEventListener('change', apply)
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
