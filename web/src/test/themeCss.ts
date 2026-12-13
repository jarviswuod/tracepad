import { readFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

/** theme.css's text, for tests that check computed colors (jsdom doesn't load CSS imports). */
export const themeCssText = readFileSync(
  resolve(dirname(fileURLToPath(import.meta.url)), '../ui/theme.css'),
  'utf8',
)

/** Adds theme.css to the page once, so var(--tp-*) resolves in getComputedStyle. */
export function installThemeCss() {
  if (document.getElementById('tracepad-theme-css')) return
  const style = document.createElement('style')
  style.id = 'tracepad-theme-css'
  style.textContent = themeCssText
  document.head.prepend(style)
}

/** Sets the theme on <html> the way theme.ts does. */
export function setTestTheme(theme: 'light' | 'dark' | null) {
  if (theme == null) delete document.documentElement.dataset.theme
  else document.documentElement.dataset.theme = theme
}
