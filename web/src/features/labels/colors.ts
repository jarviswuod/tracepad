import type { Theme } from '../../ui/theme'

/** Card colors. Null is the default white. Color is not a history event. */
export const NOTE_COLORS: { name: string; value: string | null }[] = [
  { name: 'Default', value: null },
  { name: 'Red', value: '#f28b82' },
  { name: 'Yellow', value: '#fff475' },
  { name: 'Green', value: '#ccff90' },
  { name: 'Blue', value: '#aecbfa' },
  { name: 'Gray', value: '#e8eaed' },
]

/** Deeper shades for the dark theme, keyed by the stored value. The stored value never changes. */
const DARK_NOTE_SURFACES: Record<string, string> = {
  '#f28b82': '#5C2B29',
  '#fff475': '#635D19',
  '#ccff90': '#345920',
  '#aecbfa': '#1E3A5F',
  '#e8eaed': '#3C3F43',
}

/** The fill a note's stored color is drawn with in a theme. Null is the default card surface. */
export function noteSurface(value: string | null, theme: Theme): string {
  if (value == null) return 'var(--tp-surface)'
  if (theme === 'light') return value
  return DARK_NOTE_SURFACES[value.toLowerCase()] ?? value
}

/** The logo's fixed brand colors (task 37.2). They don't change with the theme. */
export const BRAND = {
  navy: '#080D18',
  cream: '#F7F4EC',
  amber: '#F5A524',
} as const
