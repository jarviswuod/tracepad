import { cleanup, fireEvent, render, screen, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { setTestTheme } from '../test/themeCss'
import { SettingsMenu } from './SettingsMenu'

/** Task 37.4: Keep's Settings gear with the Theme choice. */
function mockColorScheme(dark: boolean) {
  vi.stubGlobal('matchMedia', () => ({
    matches: dark,
    media: '(prefers-color-scheme: dark)',
    addEventListener: () => {},
    removeEventListener: () => {},
  }))
}

function renderMenu() {
  render(
    <div>
      <p>Outside</p>
      <SettingsMenu />
    </div>,
  )
  return screen.getByRole('button', { name: 'Settings' })
}

function openMenu() {
  const gear = renderMenu()
  fireEvent.click(gear)
  return { gear, menu: screen.getByRole('menu') }
}

function items() {
  return screen.getAllByRole('menuitemradio')
}

beforeEach(() => {
  setTestTheme(null)
  mockColorScheme(false)
})

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  setTestTheme(null)
})

describe('Settings gear', () => {
  it('is a gear icon button named and titled "Settings", closed at first', () => {
    const gear = renderMenu()
    expect(gear).toHaveAttribute('title', 'Settings')
    expect(gear).toHaveAttribute('aria-haspopup', 'menu')
    expect(gear).toHaveAttribute('aria-expanded', 'false')
    expect(gear).toHaveClass('icon-button', 'settings-button')
    expect(gear.querySelectorAll('svg')).toHaveLength(1)
    expect(gear.querySelector('svg')).toHaveAttribute('width', '24')
    expect(gear.textContent).toBe('')
    expect(screen.queryByRole('menu')).toBeNull()
  })

  it('opens a menu with a Theme heading and System default, Light and Dark, System default checked', () => {
    const { gear, menu } = openMenu()
    expect(gear).toHaveAttribute('aria-expanded', 'true')
    expect(within(menu).getByRole('group', { name: 'Theme' })).toBeInTheDocument()
    expect(within(menu).getByText('Theme')).toHaveClass('settings-heading')
    expect(items().map((item) => item.textContent)).toEqual(['System default', 'Light', 'Dark'])
    expect(items().map((item) => item.getAttribute('aria-checked'))).toEqual(['true', 'false', 'false'])
    // Only the chosen item shows the check.
    expect(items().map((item) => item.querySelectorAll('svg').length)).toEqual([1, 0, 0])
    expect(document.activeElement).toBe(items()[0])
  })

  it('has none of Keep\'s other gear items', () => {
    const { menu } = openMenu()
    expect(within(menu).queryAllByRole('menuitem')).toHaveLength(0)
    expect(menu.textContent).not.toMatch(/Send feedback|Help|App downloads|Keyboard shortcuts/)
  })

  it('choosing Dark sets data-theme="dark", stores "dark", closes the menu and returns focus', () => {
    const { gear } = openMenu()
    fireEvent.click(screen.getByRole('menuitemradio', { name: 'Dark' }))
    expect(document.documentElement.dataset.theme).toBe('dark')
    expect(localStorage.getItem('tracepad.theme')).toBe('dark')
    expect(screen.queryByRole('menu')).toBeNull()
    expect(gear).toHaveAttribute('aria-expanded', 'false')
    expect(document.activeElement).toBe(gear)
    fireEvent.click(gear)
    expect(screen.getByRole('menuitemradio', { name: 'Dark' })).toHaveAttribute('aria-checked', 'true')
    expect(document.activeElement).toBe(screen.getByRole('menuitemradio', { name: 'Dark' }))
  })

  it('choosing System default after Light follows the browser again', () => {
    mockColorScheme(true)
    const { gear } = openMenu()
    fireEvent.click(screen.getByRole('menuitemradio', { name: 'Light' }))
    expect(document.documentElement.dataset.theme).toBe('light')
    fireEvent.click(gear)
    fireEvent.click(screen.getByRole('menuitemradio', { name: 'System default' }))
    expect(localStorage.getItem('tracepad.theme')).toBe('system')
    expect(document.documentElement.dataset.theme).toBe('dark')
  })

  it('Esc closes the menu, changes nothing and puts focus back on the gear', () => {
    const { gear } = openMenu()
    fireEvent.keyDown(document.activeElement!, { key: 'Escape' })
    expect(screen.queryByRole('menu')).toBeNull()
    expect(document.activeElement).toBe(gear)
    expect(localStorage.getItem('tracepad.theme')).toBeNull()
  })

  it('a click outside closes the menu and puts focus back on the gear', () => {
    const { gear } = openMenu()
    fireEvent.pointerDown(screen.getByText('Outside'))
    expect(screen.queryByRole('menu')).toBeNull()
    expect(document.activeElement).toBe(gear)
  })

  it('the gear toggles the menu closed', () => {
    const { gear } = openMenu()
    fireEvent.click(gear)
    expect(screen.queryByRole('menu')).toBeNull()
    expect(document.activeElement).toBe(gear)
  })

  it('the arrow keys move between items and wrap, Home and End jump', () => {
    const { menu } = openMenu()
    const [system, light, dark] = items()
    fireEvent.keyDown(menu, { key: 'ArrowDown' })
    expect(document.activeElement).toBe(light)
    fireEvent.keyDown(menu, { key: 'ArrowDown' })
    expect(document.activeElement).toBe(dark)
    fireEvent.keyDown(menu, { key: 'ArrowDown' })
    expect(document.activeElement).toBe(system)
    fireEvent.keyDown(menu, { key: 'ArrowUp' })
    expect(document.activeElement).toBe(dark)
    fireEvent.keyDown(menu, { key: 'Home' })
    expect(document.activeElement).toBe(system)
    fireEvent.keyDown(menu, { key: 'End' })
    expect(document.activeElement).toBe(dark)
  })

  it('reads a stored choice when it opens', () => {
    localStorage.setItem('tracepad.theme', 'light')
    openMenu()
    expect(screen.getByRole('menuitemradio', { name: 'Light' })).toHaveAttribute('aria-checked', 'true')
  })
})
