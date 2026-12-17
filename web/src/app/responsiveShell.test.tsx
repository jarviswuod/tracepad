import { readFileSync, readdirSync, statSync } from 'node:fs'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { deleteDB } from 'idb'
import { MemoryRouter, useLocation } from 'react-router-dom'
import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { openTracepadDb, type TracepadDatabase } from '../data/db'
import type { Note, NoteVersion } from '../domain/types'
import { BoardSettingsProvider } from '../features/board/boardSettings'
import {
  compactHeader,
  currentScreenWidth,
  FULL_HEADER_MIN_PX,
  MEDIUM_MIN_PX,
  MEDIUM_QUERY,
  NARROW_QUERY,
  WIDE_MIN_PX,
  WIDE_QUERY,
  COMPARE_SIDE_BY_SIDE_QUERY,
} from '../ui/breakpoints'
import { SIDE_LIST_OPENED_KEY, SideNamesProvider } from '../ui/sideNames'
import { mockScreenWidth, restoreScreenWidth } from '../test/screenWidth'
import { AppRoutes } from './AppRoutes'
import { AppHeader } from './AppShell'

/** Task 37.11: the header and side list at narrow, medium and wide. */

const here = dirname(fileURLToPath(import.meta.url))
const opened: TracepadDatabase[] = []
const dbNames: string[] = []

async function open() {
  const name = `tracepad-responsive-${crypto.randomUUID()}`
  dbNames.push(name)
  const db = await openTracepadDb(name)
  opened.push(db)
  return db
}

beforeEach(() => {
  sessionStorage.removeItem(SIDE_LIST_OPENED_KEY)
  document.documentElement.removeAttribute('data-theme')
})

afterEach(async () => {
  cleanup()
  restoreScreenWidth()
  sessionStorage.removeItem(SIDE_LIST_OPENED_KEY)
  document.documentElement.style.overflow = ''
  opened.splice(0).forEach((db) => db.close())
  await Promise.all(dbNames.splice(0).map((name) => deleteDB(name)))
})

const now = '2026-11-24T12:00:00.000Z'

async function storeNote(db: TracepadDatabase, id: string, title: string, archived = false) {
  const row: Note = {
    id,
    userId: null,
    currentVersionId: `${id}-v`,
    isPinned: false,
    isArchived: archived,
    color: null,
    trashedAt: null,
    createdAt: now,
    updatedAt: now,
    sortPosition: null,
    serverUpdatedAt: null,
  }
  const version: NoteVersion = {
    id: `${id}-v`,
    noteId: id,
    parentVersionId: null,
    deviceId: 'device-1',
    kind: 'text',
    title,
    body: 'body',
    checklistItems: null,
    createdAt: now,
    receivedAt: null,
  }
  await db.put('noteVersions', version)
  await db.put('notes', row)
}

function PathProbe() {
  const location = useLocation()
  return <div data-testid="path">{`${location.pathname}${location.search}`}</div>
}

function app(db: TracepadDatabase, path: string) {
  return (
    <MemoryRouter initialEntries={[path]}>
      <SideNamesProvider>
        <BoardSettingsProvider>
          <AppHeader />
          <AppRoutes db={db} />
          <PathProbe />
        </BoardSettingsProvider>
      </SideNamesProvider>
    </MemoryRouter>
  )
}

async function renderAt(width: number, path = '/home') {
  const screenWidth = mockScreenWidth(width)
  const db = await open()
  await storeNote(db, 'apple', 'Apple pie')
  await storeNote(db, 'pear', 'Pear tart')
  const view = render(app(db, path))
  await waitFor(() => expect(screen.getByRole('button', { name: 'Take a note' })).toBeEnabled())
  return { ...screenWidth, db, view }
}

const path = () => screen.getByTestId('path').textContent
const nav = () => screen.getByRole('navigation', { name: 'Views', hidden: true })
const menuButton = () => screen.getByRole('button', { name: 'Main menu' })

describe('breakpoints', () => {
  it('names the three widths from one set of numbers', () => {
    expect(MEDIUM_MIN_PX).toBe(600)
    expect(WIDE_MIN_PX).toBe(1024)
    const at = (width: number) => {
      mockScreenWidth(width)
      return currentScreenWidth()
    }
    expect(at(320)).toBe('narrow')
    expect(at(599)).toBe('narrow')
    expect(at(600)).toBe('medium')
    expect(at(1023)).toBe('medium')
    expect(at(1024)).toBe('wide')
    expect(at(1920)).toBe('wide')
    expect(FULL_HEADER_MIN_PX).toBe(960)
    mockScreenWidth(959)
    expect(compactHeader()).toBe(true)
    mockScreenWidth(960)
    expect(compactHeader()).toBe(false)
    restoreScreenWidth()
    expect(compactHeader()).toBe(false)
    expect(currentScreenWidth()).toBe('wide')
  })

  it('uses only those queries in the CSS, with no 720px rule left', () => {
    const files: string[] = []
    const walk = (dir: string) => {
      for (const name of readdirSync(dir)) {
        const full = join(dir, name)
        if (statSync(full).isDirectory()) walk(full)
        else if (name.endsWith('.css')) files.push(full)
      }
    }
    walk(resolve(here, '..'))
    // Task 37.12 adds the compare panes' 840px, also from breakpoints.ts.
    const allowed = [NARROW_QUERY, MEDIUM_QUERY, WIDE_QUERY, COMPARE_SIDE_BY_SIDE_QUERY]
    let widthRules = 0
    for (const file of files) {
      const css = readFileSync(file, 'utf8')
      expect(css, file).not.toMatch(/720px\)/)
      for (const match of css.matchAll(/@media([^{]+)\{/g)) {
        const query = match[1].trim()
        if (!/width/.test(query)) continue
        widthRules += 1
        expect(allowed.some((allowedQuery) => query.startsWith(allowedQuery)), `${file}: ${query}`).toBe(true)
      }
    }
    expect(widthRules).toBeGreaterThan(0)
    const app = readFileSync(resolve(here, 'app.css'), 'utf8')
    const board = readFileSync(resolve(here, '../features/board/board.css'), 'utf8')
    expect(app).toContain('src/ui/breakpoints.ts')
    expect(board).toContain('src/ui/breakpoints.ts')
  })
})

describe('viewport and safe areas', () => {
  it('fits the page to the device, under a notch, and the bar pads around it', () => {
    const html = readFileSync(resolve(here, '../../index.html'), 'utf8')
    expect(html).toContain('<meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover" />')
    const css = readFileSync(resolve(here, 'app.css'), 'utf8')
    for (const side of ['top', 'right', 'left']) {
      expect(css).toContain(`env(safe-area-inset-${side}, 0px)`)
    }
  })
})

describe('medium, 600px to 1023px', () => {
  it('starts the side list on the rail, and keeps it open in this tab once the menu opens it', async () => {
    const { view, db } = await renderAt(768)
    expect(menuButton()).toHaveAttribute('aria-expanded', 'false')
    expect(nav()).toHaveClass('side-list', 'is-collapsed')
    expect(nav()).not.toHaveClass('is-drawer')
    fireEvent.click(menuButton())
    expect(nav()).not.toHaveClass('is-collapsed')
    expect(sessionStorage.getItem(SIDE_LIST_OPENED_KEY)).toBe('1')
    view.unmount()
    render(app(db, '/home'))
    expect(menuButton()).toHaveAttribute('aria-expanded', 'true')
    expect(nav()).not.toHaveClass('is-collapsed')
    fireEvent.click(menuButton())
    expect(sessionStorage.getItem(SIDE_LIST_OPENED_KEY)).toBeNull()
  })

  it('uses the compact header below 960px, keeping the logo and wordmark', async () => {
    await renderAt(768)
    const header = screen.getByRole('banner')
    expect(header).toHaveClass('is-compact')
    expect(header).not.toHaveClass('is-narrow')
    expect(screen.queryByRole('searchbox')).toBeNull()
    expect(within(header).getByRole('button', { name: 'Search' })).toBeInTheDocument()
    expect(within(header).getByRole('button', { name: 'More options' })).toBeInTheDocument()
    for (const name of ['Sort', 'List view', 'Settings']) {
      expect(within(header).queryByRole('button', { name })).toBeNull()
    }
    expect(within(header).queryByRole('switch')).toBeNull()
    const logo = within(screen.getByRole('heading', { level: 1 })).getByRole('link', { name: 'Tracepad' })
    expect(logo.querySelector('.logo-wordmark')).not.toBeNull()
    fireEvent.click(within(header).getByRole('button', { name: 'Search' }))
    expect(screen.getByRole('banner')).toHaveClass('is-searching')
    expect(screen.getByRole('switch', { name: 'Include archived' })).toBeInTheDocument()
  })

  it('shows the full header from 960px, with the list on the rail', async () => {
    await renderAt(980)
    const header = screen.getByRole('banner')
    expect(header).not.toHaveClass('is-compact')
    expect(screen.getByRole('searchbox', { name: 'Search' })).toBeInTheDocument()
    expect(screen.getByRole('switch', { name: 'Include archived' })).toBeInTheDocument()
    for (const name of ['Sort', 'List view', 'Settings']) {
      expect(within(header).getByRole('button', { name })).toBeInTheDocument()
    }
    expect(within(header).queryByRole('button', { name: 'More options' })).toBeNull()
    expect(nav()).toHaveClass('is-collapsed')
  })

  it('starts open at wide', async () => {
    await renderAt(1280)
    expect(menuButton()).toHaveAttribute('aria-expanded', 'true')
    expect(nav()).not.toHaveClass('is-collapsed')
  })
})

describe('narrow, under 600px', () => {
  it('shows the Search icon, More options and the LogoMark alone, and no wide-screen buttons', async () => {
    await renderAt(360)
    const header = screen.getByRole('banner')
    expect(header).toHaveClass('top-bar', 'is-narrow')
    expect(screen.queryByRole('searchbox')).toBeNull()
    expect(within(header).getByRole('button', { name: 'Search' })).toBeInTheDocument()
    expect(within(header).getByRole('button', { name: 'More options' })).toHaveAttribute('aria-haspopup', 'menu')
    for (const name of ['Sort', 'List view', 'Grid view', 'Settings']) {
      expect(within(header).queryByRole('button', { name })).toBeNull()
    }
    const heading = screen.getByRole('heading', { level: 1 })
    const logo = within(heading).getByRole('link', { name: 'Tracepad' })
    expect(logo.querySelectorAll('svg')).toHaveLength(1)
    expect(logo.querySelector('svg.logo-mark')).toHaveAttribute('width', '32')
    expect(logo.querySelector('.logo-wordmark')).toBeNull()
  })

  it('puts Sort, Layout and Theme in More options, each doing what its header button does', async () => {
    await renderAt(360)
    const more = screen.getByRole('button', { name: 'More options' })
    fireEvent.click(more)
    let menu = screen.getByRole('menu', { name: 'More options' })
    const groups = within(menu).getAllByRole('group')
    expect(groups.map((group) => group.getAttribute('aria-labelledby') && document.getElementById(group.getAttribute('aria-labelledby')!)?.textContent)).toEqual([
      'Sort',
      'Layout',
      'Theme',
    ])
    expect(within(groups[0]).getAllByRole('menuitemradio').map((item) => item.textContent)).toEqual([
      'Recently edited',
      'Newest created',
      'Custom',
    ])
    expect(within(groups[1]).getAllByRole('menuitemradio').map((item) => item.textContent)).toEqual(['Grid', 'List'])
    expect(within(groups[2]).getAllByRole('menuitemradio').map((item) => item.textContent)).toEqual([
      'System default',
      'Light',
      'Dark',
    ])
    expect(within(menu).getByRole('menuitemradio', { name: 'Recently edited' })).toHaveAttribute('aria-checked', 'true')
    expect(within(menu).getByRole('menuitemradio', { name: 'Grid' })).toHaveAttribute('aria-checked', 'true')
    expect(document.activeElement).toBe(within(menu).getByRole('menuitemradio', { name: 'Recently edited' }))

    fireEvent.click(within(menu).getByRole('menuitemradio', { name: 'List' }))
    expect(screen.queryByRole('menu')).toBeNull()
    expect(document.activeElement).toBe(more)
    await waitFor(() => expect(screen.getByRole('list', { name: 'Board' })).toHaveAttribute('data-layout', 'list'))

    fireEvent.click(more)
    menu = screen.getByRole('menu', { name: 'More options' })
    fireEvent.click(within(menu).getByRole('menuitemradio', { name: 'Newest created' }))
    expect(localStorage.getItem('tracepad.boardSort')).toBe('created')

    fireEvent.click(more)
    menu = screen.getByRole('menu', { name: 'More options' })
    expect(within(menu).getByRole('menuitemradio', { name: 'Newest created' })).toHaveAttribute('aria-checked', 'true')
    expect(within(menu).getByRole('menuitemradio', { name: 'List' })).toHaveAttribute('aria-checked', 'true')
    fireEvent.click(within(menu).getByRole('menuitemradio', { name: 'Dark' }))
    expect(document.documentElement.dataset.theme).toBe('dark')
    expect(localStorage.getItem('tracepad.theme')).toBe('dark')

    fireEvent.click(more)
    fireEvent.keyDown(document, { key: 'Escape' })
    expect(screen.queryByRole('menu')).toBeNull()
  })

  it('keeps only Theme in More options off the board', async () => {
    const { db, view } = await renderAt(360)
    view.unmount()
    render(app(db, '/history/apple'))
    fireEvent.click(screen.getByRole('button', { name: 'More options' }))
    const menu = screen.getByRole('menu', { name: 'More options' })
    expect(within(menu).getAllByRole('group')).toHaveLength(1)
    expect(within(menu).queryByRole('menuitemradio', { name: 'Grid' })).toBeNull()
    expect(within(menu).getByRole('menuitemradio', { name: 'Dark' })).toBeInTheDocument()
  })

  it('opens the search row from the icon, and the back arrow clears the search and restores the bar', async () => {
    await renderAt(360)
    fireEvent.click(screen.getByRole('button', { name: 'Search' }))
    const header = screen.getByRole('banner')
    expect(header).toHaveClass('is-searching')
    const input = screen.getByRole('searchbox', { name: 'Search' })
    expect(document.activeElement).toBe(input)
    expect(within(header).getByRole('button', { name: 'Close search' })).toBeInTheDocument()
    expect(within(header).queryByRole('button', { name: 'Main menu' })).toBeNull()
    expect(within(header).queryByRole('heading')).toBeNull()
    expect(within(header).queryByRole('button', { name: 'More options' })).toBeNull()
    expect(within(header).queryByRole('button', { name: 'Clear search' })).toBeNull()
    const archivedRow = header.querySelector('.search-archived-row')!
    expect(within(archivedRow as HTMLElement).getByRole('switch', { name: 'Include archived' })).toBeInTheDocument()

    fireEvent.change(input, { target: { value: 'apple' } })
    expect(path()).toBe('/home?text=apple')
    await waitFor(() => expect(screen.queryByRole('button', { name: /^Pear tart/ })).toBeNull())
    expect(screen.getByRole('button', { name: /^Apple pie/ })).toBeInTheDocument()
    expect(within(header).getByRole('button', { name: 'Clear search' })).toBeInTheDocument()
    fireEvent.click(screen.getByRole('switch', { name: 'Include archived' }))
    expect(path()).toBe('/home?text=apple&archived=1')

    fireEvent.click(screen.getByRole('button', { name: 'Close search' }))
    expect(path()).toBe('/home')
    expect(screen.getByRole('banner')).not.toHaveClass('is-searching')
    expect(screen.queryByRole('searchbox')).toBeNull()
    expect(document.activeElement).toBe(screen.getByRole('button', { name: 'Search' }))
    await waitFor(() => expect(screen.getByRole('button', { name: /^Pear tart/ })).toBeInTheDocument())
  })

  it('closes the search row with Esc, and keeps the row open while Clear empties it', async () => {
    await renderAt(360)
    fireEvent.click(screen.getByRole('button', { name: 'Search' }))
    const input = screen.getByRole('searchbox', { name: 'Search' })
    fireEvent.change(input, { target: { value: 'pear' } })
    fireEvent.click(screen.getByRole('button', { name: 'Clear search' }))
    expect(path()).toBe('/home')
    expect(screen.getByRole('banner')).toHaveClass('is-searching')
    fireEvent.change(screen.getByRole('searchbox', { name: 'Search' }), { target: { value: 'pear' } })
    expect(path()).toBe('/home?text=pear')
    fireEvent.keyDown(screen.getByRole('searchbox', { name: 'Search' }), { key: 'Escape' })
    expect(path()).toBe('/home')
    expect(screen.getByRole('banner')).not.toHaveClass('is-searching')
  })

  it('opens in the search row when the address already has search words', async () => {
    await renderAt(360, '/archive?text=apple')
    expect(screen.getByRole('banner')).toHaveClass('is-searching')
    expect(screen.getByRole('searchbox', { name: 'Search' })).toHaveValue('apple')
    fireEvent.click(screen.getByRole('button', { name: 'Close search' }))
    expect(path()).toBe('/archive')
  })

  it('opens the side list as a drawer over a scrim, traps Tab, and Esc returns focus to the menu button', async () => {
    await renderAt(360)
    expect(nav()).toHaveClass('side-list', 'is-drawer')
    expect(nav()).not.toHaveClass('is-open')
    expect(nav()).toHaveAttribute('inert')
    expect(menuButton()).toHaveAttribute('aria-expanded', 'false')
    expect(screen.queryByTestId('side-scrim')).toBeNull()

    fireEvent.click(menuButton())
    expect(menuButton()).toHaveAttribute('aria-expanded', 'true')
    expect(nav()).toHaveClass('is-drawer', 'is-open')
    expect(nav()).not.toHaveAttribute('inert')
    expect(screen.getByTestId('side-scrim')).toBeInTheDocument()
    expect(within(nav()).getByRole('img', { name: 'Tracepad' })).toBeInTheDocument()
    expect(document.documentElement.style.overflow).toBe('hidden')
    const rows = within(nav()).getAllByRole('button')
    const notes = within(nav()).getByRole('button', { name: 'Notes' })
    expect(document.activeElement).toBe(notes)
    expect(notes.querySelector('.side-link-name')).toHaveTextContent('Notes')

    const last = rows[rows.length - 1]
    act(() => last.focus())
    fireEvent.keyDown(last, { key: 'Tab' })
    expect(document.activeElement).toBe(rows[0])
    fireEvent.keyDown(rows[0], { key: 'Tab', shiftKey: true })
    expect(document.activeElement).toBe(last)

    fireEvent.keyDown(last, { key: 'Escape' })
    expect(menuButton()).toHaveAttribute('aria-expanded', 'false')
    expect(nav()).not.toHaveClass('is-open')
    expect(screen.queryByTestId('side-scrim')).toBeNull()
    expect(document.activeElement).toBe(menuButton())
    expect(document.documentElement.style.overflow).toBe('')
  })

  it('closes the drawer on a scrim tap, and on choosing a page', async () => {
    await renderAt(360)
    fireEvent.click(menuButton())
    fireEvent.click(screen.getByTestId('side-scrim'))
    expect(nav()).not.toHaveClass('is-open')
    expect(document.activeElement).toBe(menuButton())

    fireEvent.click(menuButton())
    fireEvent.click(within(nav()).getByRole('button', { name: 'Archive' }))
    expect(nav()).not.toHaveClass('is-open')
    expect(menuButton()).toHaveAttribute('aria-expanded', 'false')
    expect(path()).toBe('/archive')
    await waitFor(() => expect(screen.getByRole('heading', { level: 1 })).toHaveAccessibleName('Archive'))
    expect(document.activeElement).toBe(menuButton())
  })
})

describe('changing width', () => {
  it('moves between the layouts without losing the page or the search words', async () => {
    const { resize } = await renderAt(1280, '/archive')
    await storeNote(opened[0], 'old', 'Apple archived', true)
    fireEvent.change(screen.getByRole('searchbox', { name: 'Search' }), { target: { value: 'apple' } })
    expect(path()).toBe('/archive?text=apple')

    resize(360)
    expect(screen.getByRole('banner')).toHaveClass('is-narrow', 'is-searching')
    expect(screen.getByRole('searchbox', { name: 'Search' })).toHaveValue('apple')
    expect(path()).toBe('/archive?text=apple')
    expect(nav()).toHaveClass('is-drawer')

    resize(768)
    expect(screen.getByRole('banner')).not.toHaveClass('is-narrow')
    expect(screen.getByRole('banner')).toHaveClass('is-compact', 'is-searching')
    expect(screen.getByRole('searchbox', { name: 'Search' })).toHaveValue('apple')
    expect(nav()).toHaveClass('is-collapsed')
    expect(path()).toBe('/archive?text=apple')

    resize(980)
    expect(screen.getByRole('banner')).not.toHaveClass('is-compact')
    expect(screen.getByRole('searchbox', { name: 'Search' })).toHaveValue('apple')
    expect(path()).toBe('/archive?text=apple')

    resize(1280)
    expect(nav()).not.toHaveClass('is-collapsed')
    expect(screen.getByRole('heading', { level: 1 })).toHaveAccessibleName('Archive')
    expect(path()).toBe('/archive?text=apple')
  })

  it('closes the drawer when the window widens', async () => {
    const { resize } = await renderAt(360)
    fireEvent.click(menuButton())
    expect(screen.getByTestId('side-scrim')).toBeInTheDocument()
    resize(1280)
    expect(screen.queryByTestId('side-scrim')).toBeNull()
    expect(nav()).not.toHaveClass('is-drawer')
    expect(nav()).not.toHaveClass('is-collapsed')
    expect(document.documentElement.style.overflow).toBe('')
    resize(360)
    expect(nav()).not.toHaveClass('is-open')
  })
})
