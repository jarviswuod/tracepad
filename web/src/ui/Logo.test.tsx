import { cleanup, render, screen, within } from '@testing-library/react'
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { afterEach, describe, expect, it } from 'vitest'
import { MemoryRouter } from 'react-router-dom'
import { AppHeader } from '../app/AppShell'
import { SideNamesProvider } from './sideNames'
import { LogoMark, LogoWordmark, WORDMARK_PATH } from './Logo'

// Vitest runs from web/, so the icon pack is one level up.
const iconSvg = readFileSync(resolve(process.cwd(), '../Tracepad-icons/icon.svg'), 'utf8')
const horizontalSvg = readFileSync(resolve(process.cwd(), '../Tracepad-icons/logo-horizontal.svg'), 'utf8')

afterEach(cleanup)

function renderHeader(at: string) {
  render(
    <MemoryRouter initialEntries={[at]}>
      <SideNamesProvider>
        <AppHeader />
      </SideNamesProvider>
    </MemoryRouter>,
  )
  return screen.getByRole('heading', { level: 1 })
}

describe('LogoMark', () => {
  it('draws icon.svg in its fixed brand colors, hidden from screen readers', () => {
    const { container } = render(<LogoMark size={40} />)
    const svg = container.querySelector('svg')!
    expect(svg).toHaveAttribute('viewBox', '0 0 64 64')
    expect(svg).toHaveAttribute('width', '40')
    expect(svg).toHaveAttribute('height', '40')
    expect(svg).toHaveAttribute('aria-hidden', 'true')
    expect(svg).toHaveClass('logo-mark')
    const tile = svg.querySelector('rect.logo-mark-tile')!
    expect(tile).toHaveAttribute('fill', '#080D18')
    // Same shapes and colors as the source file.
    const source = new DOMParser().parseFromString(iconSvg, 'image/svg+xml').documentElement
    const shapes = (root: Element) =>
      Array.from(root.children).map((el) =>
        [el.tagName, ...['x', 'y', 'width', 'height', 'rx', 'cx', 'cy', 'r', 'd', 'fill', 'stroke', 'stroke-width']
          .map((name) => el.getAttribute(name) ?? '')].join('|'),
      )
    expect(shapes(svg)).toEqual(shapes(source))
    expect(svg.innerHTML).not.toMatch(/#14213D/i)
  })
})

describe('LogoWordmark', () => {
  it('is the letters path from logo-horizontal.svg, cropped and painted with currentColor', () => {
    const { container } = render(<LogoWordmark height={22} />)
    const svg = container.querySelector('svg')!
    expect(svg).toHaveAttribute('viewBox', '77 19 180 36')
    expect(svg).toHaveAttribute('fill', 'currentColor')
    expect(svg).toHaveAttribute('height', '22')
    expect(svg).toHaveAttribute('width', '110')
    expect(svg).toHaveAttribute('aria-hidden', 'true')
    const path = svg.querySelector('path')!
    expect(path).not.toHaveAttribute('fill')
    const letters = /<path d="(M85[^"]*)"/.exec(horizontalSvg)?.[1]
    expect(letters).toBeTruthy()
    expect(WORDMARK_PATH).toBe(letters)
  })
})

describe('header logo', () => {
  it('on Notes, the h1 holds a link to /home named Tracepad with the mark and wordmark, and no bulb', () => {
    const heading = renderHeader('/home')
    expect(heading).toHaveAccessibleName('Tracepad')
    const link = within(heading).getByRole('link', { name: 'Tracepad' })
    expect(link).toHaveAttribute('href', '/home')
    const svgs = link.querySelectorAll('svg')
    expect(svgs).toHaveLength(2)
    expect(svgs[0]).toHaveClass('logo-mark')
    expect(svgs[0]).toHaveAttribute('width', '40')
    expect(svgs[0]).toHaveAttribute('height', '40')
    expect(svgs[1]).toHaveClass('logo-wordmark')
    expect(svgs[1]).toHaveAttribute('height', '22')
    expect(svgs[1]).toHaveAttribute('fill', 'currentColor')
    expect(heading.querySelector('.brand-bulb')).toBeNull()
    expect(heading.querySelector('.top-bar-title')).toBeNull()
    expect(heading.textContent).toBe('')
  })

  it('shows the logo at / too', () => {
    const heading = renderHeader('/')
    expect(within(heading).getByRole('link', { name: 'Tracepad' })).toBeInTheDocument()
  })

  it.each([
    ['/archive', 'Archive'],
    ['/trash', 'Trash'],
    ['/reminders', 'Reminders'],
    ['/label/Work', 'Work'],
    ['/history/note-1', 'Tracepad'],
  ])('on %s the h1 reads %s with no logo', (path, name) => {
    const heading = renderHeader(path)
    expect(heading).toHaveTextContent(name)
    expect(heading).toHaveAccessibleName(name)
    expect(heading.querySelector('svg')).toBeNull()
    expect(within(heading).queryByRole('link')).toBeNull()
  })

  it('keeps the menu button and search box beside the logo', () => {
    renderHeader('/home')
    expect(screen.getByRole('button', { name: 'Main menu' })).toBeInTheDocument()
    expect(screen.getByRole('searchbox', { name: 'Search' })).toBeInTheDocument()
  })
})
