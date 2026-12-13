import { readFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { deleteDB } from 'idb'
import { MemoryRouter, useLocation } from 'react-router-dom'
import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { openTracepadDb, type TracepadDatabase } from '../data/db'
import type { Note, NoteVersion } from '../domain/types'
import { BoardSettingsProvider } from '../features/board/boardSettings'
import { viewFromPath } from '../features/board/viewPath'
import { themeCssText } from '../test/themeCss'
import { AppRoutes } from './AppRoutes'
import { AppHeader } from './AppShell'

/** Task 37.5: Keep's header with the search box, Sort and the one layout button. */

const here = dirname(fileURLToPath(import.meta.url))
const css = (path: string) => readFileSync(resolve(here, path), 'utf8')
const sheets = [
  themeCssText,
  css('../ui/icons.css'),
  css('app.css'),
  css('../features/search/search.css'),
  css('../features/board/board.css'),
].join('\n')

const opened: TracepadDatabase[] = []
const names: string[] = []

async function open() {
  const name = `tracepad-header-${crypto.randomUUID()}`
  names.push(name)
  const db = await openTracepadDb(name)
  opened.push(db)
  return db
}

beforeEach(() => {
  const style = document.createElement('style')
  style.id = 'tracepad-header-css'
  style.textContent = sheets
  document.head.appendChild(style)
})

afterEach(async () => {
  cleanup()
  document.getElementById('tracepad-header-css')?.remove()
  opened.splice(0).forEach((db) => db.close())
  await Promise.all(names.splice(0).map((name) => deleteDB(name)))
})

function note(id: string, createdAt: string, updatedAt: string): Note {
  return {
    id,
    userId: null,
    currentVersionId: `${id}-v`,
    isPinned: false,
    isArchived: false,
    color: null,
    trashedAt: null,
    createdAt,
    updatedAt,
    sortPosition: null,
    serverUpdatedAt: null,
  }
}

async function store(db: TracepadDatabase, row: Note, title: string) {
  const version: NoteVersion = {
    id: row.currentVersionId!,
    noteId: row.id,
    parentVersionId: null,
    deviceId: 'device-1',
    kind: 'text',
    title,
    body: 'body',
    checklistItems: null,
    createdAt: row.updatedAt,
    receivedAt: null,
  }
  await db.put('noteVersions', version)
  await db.put('notes', row)
}

function PathProbe() {
  const location = useLocation()
  return <div data-testid="path">{`${location.pathname}${location.search}`}</div>
}

async function renderAt(db: TracepadDatabase, path = '/home') {
  render(
    <MemoryRouter initialEntries={[path]}>
      <PathProbe />
      <BoardSettingsProvider>
        <AppHeader />
        <AppRoutes db={db} />
      </BoardSettingsProvider>
    </MemoryRouter>,
  )
  // Let the board finish its first database reads before the test closes the database.
  if (viewFromPath(path, []) != null)
    await waitFor(() => expect(screen.getByRole('button', { name: 'Take a note' })).toBeEnabled())
  else await act(() => new Promise((done) => setTimeout(done, 50)))
}

function header(): HTMLElement {
  return document.querySelector('header.top-bar') as HTMLElement
}

function boardLabels(): string[] {
  return within(screen.getByRole('list', { name: 'Board' }))
    .getAllByRole('button')
    .map((button) => button.getAttribute('aria-label') ?? '')
    .filter((name) => name.includes(','))
}

describe('top bar', () => {
  it('is 64px with 8px padding and a line along the bottom, sticks to the top, and lifts once the page scrolls', async () => {
    await renderAt(await open())
    const style = getComputedStyle(header())
    expect(style.height).toBe('64px')
    expect(style.paddingTop).toBe('8px')
    expect(style.position).toBe('sticky')
    expect(style.top).toBe('0px')
    expect(style.borderBottomWidth).toBe('1px')
    expect(style.borderBottomStyle).toBe('solid')
    expect(header()).not.toHaveClass('is-scrolled')
    act(() => {
      window.scrollY = 120
      window.dispatchEvent(new Event('scroll'))
    })
    expect(header()).toHaveClass('is-scrolled')
    act(() => {
      window.scrollY = 0
      window.dispatchEvent(new Event('scroll'))
    })
    expect(header()).not.toHaveClass('is-scrolled')
  })

  it('makes the menu button 48px round and the title area 232px with an ellipsis on page names', async () => {
    await renderAt(await open(), '/archive')
    const menu = screen.getByRole('button', { name: 'Main menu' })
    expect(getComputedStyle(menu).width).toBe('48px')
    expect(getComputedStyle(menu).borderRadius).toBe('50%')
    expect(getComputedStyle(menu).marginLeft).toBe('4px')
    const h1 = screen.getByRole('heading', { level: 1 })
    expect(getComputedStyle(h1).width).toBe('232px')
    expect(getComputedStyle(h1).paddingLeft).toBe('4px')
    expect(getComputedStyle(h1).fontWeight).toBe('400')
    const title = h1.querySelector('.top-bar-title') as HTMLElement
    expect(title).toHaveTextContent('Archive')
    expect(getComputedStyle(title).textOverflow).toBe('ellipsis')
  })
})

describe('search box', () => {
  it('is a 48px filled box with 8px corners, a Search icon button, and a Search placeholder', async () => {
    await renderAt(await open())
    const input = screen.getByRole('searchbox', { name: 'Search' })
    const box = input.closest('.search-box') as HTMLElement
    const style = getComputedStyle(box)
    expect(style.height).toBe('48px')
    expect(style.borderRadius).toBe('8px')
    expect(style.maxWidth).toBe('720px')
    expect(style.borderStyle === 'none' || style.borderWidth === '0px' || style.borderWidth === '').toBe(true)
    expect(input).toHaveAttribute('placeholder', 'Search')
    const icon = within(box).getByRole('button', { name: 'Search' })
    expect(icon.querySelector('svg')).not.toBeNull()
    expect(getComputedStyle(icon).width).toBe('40px')
    fireEvent.click(icon)
    expect(input).toHaveFocus()
    // The archived switch sits right after the box.
    expect(box.nextElementSibling).toHaveTextContent('Include archived')
  })

  it('shows Clear search only once there is text, and clearing empties the box and the address', async () => {
    await renderAt(await open())
    const input = screen.getByRole('searchbox', { name: 'Search' })
    expect(screen.queryByRole('button', { name: 'Clear search' })).toBeNull()
    fireEvent.change(input, { target: { value: 'apple' } })
    const clear = screen.getByRole('button', { name: 'Clear search' })
    expect(getComputedStyle(clear).width).toBe('40px')
    await waitFor(() => expect(screen.getByTestId('path')).toHaveTextContent('/home?text=apple'))
    fireEvent.click(clear)
    expect(input).toHaveValue('')
    expect(input).toHaveFocus()
    expect(screen.queryByRole('button', { name: 'Clear search' })).toBeNull()
    await waitFor(() => expect(screen.getByTestId('path').textContent).toBe('/home'))
  })
})

describe('Sort and layout in the header', () => {
  it('lists the three orders with the current one checked, and Newest created re-orders the board', async () => {
    const db = await open()
    await store(db, note('old-made', '2026-11-24T07:00:00.000Z', '2026-11-24T10:00:00.000Z'), 'Edited')
    await store(db, note('new-made', '2026-11-24T11:00:00.000Z', '2026-11-24T09:00:00.000Z'), 'Made')
    await renderAt(db)
    await screen.findByRole('button', { name: 'Made, body' })
    expect(boardLabels()).toEqual(['Edited, body', 'Made, body'])
    const sort = screen.getByRole('button', { name: 'Sort' })
    expect(sort).toHaveAttribute('title', 'Sort')
    expect(getComputedStyle(sort).width).toBe('48px')
    fireEvent.click(sort)
    const menu = screen.getByRole('menu', { name: 'Sort' })
    const items = within(menu).getAllByRole('menuitemradio')
    expect(items.map((item) => item.textContent)).toEqual(['Recently edited', 'Newest created', 'Custom'])
    expect(items.map((item) => item.getAttribute('aria-checked'))).toEqual(['true', 'false', 'false'])
    fireEvent.click(within(menu).getByRole('menuitemradio', { name: 'Newest created' }))
    expect(screen.queryByRole('menu', { name: 'Sort' })).toBeNull()
    expect(sort).toHaveFocus()
    await waitFor(() => expect(boardLabels()).toEqual(['Made, body', 'Edited, body']))
    expect(localStorage.getItem('tracepad.boardSort')).toBe('created')
    fireEvent.click(sort)
    expect(screen.getByRole('menuitemradio', { name: 'Newest created' })).toHaveAttribute('aria-checked', 'true')
    fireEvent.keyDown(document, { key: 'Escape' })
    expect(screen.queryByRole('menu', { name: 'Sort' })).toBeNull()
  })

  it('names the one layout button after the layout it switches to', async () => {
    await renderAt(await open())
    const list = screen.getByRole('button', { name: 'List view' })
    expect(list).toHaveAttribute('title', 'List view')
    expect(screen.queryByRole('button', { name: 'Grid view' })).toBeNull()
    expect(screen.getByRole('list', { name: 'Board' })).toHaveAttribute('data-layout', 'grid')
    fireEvent.click(list)
    expect(screen.getByRole('list', { name: 'Board' })).toHaveAttribute('data-layout', 'list')
    const grid = screen.getByRole('button', { name: 'Grid view' })
    expect(grid).toHaveAttribute('title', 'Grid view')
    expect(screen.queryByRole('button', { name: 'List view' })).toBeNull()
    fireEvent.click(grid)
    expect(screen.getByRole('list', { name: 'Board' })).toHaveAttribute('data-layout', 'grid')
  })

  it('leaves the board toolbar with no select or layout pair', async () => {
    await renderAt(await open())
    const toolbar = document.querySelector('.board-toolbar') as HTMLElement
    expect(toolbar.querySelector('select')).toBeNull()
    expect(screen.queryByRole('combobox')).toBeNull()
    expect(screen.queryByRole('group', { name: 'Layout' })).toBeNull()
  })

  it('shows Empty trash on Trash as a 0.875rem, weight 500 text button', async () => {
    const db = await open()
    const row = { ...note('gone', '2026-11-24T07:00:00.000Z', '2026-11-24T07:00:00.000Z'), trashedAt: new Date().toISOString() }
    await store(db, row, 'Gone')
    await renderAt(db, '/trash')
    const empty = await screen.findByRole('button', { name: 'Empty trash' })
    expect(empty.closest('.board-toolbar')).not.toBeNull()
    expect(getComputedStyle(empty).fontSize).toBe('14px')
    expect(getComputedStyle(empty).fontWeight).toBe('500')
    expect(document.querySelector('.board-toolbar')!.children).toHaveLength(1)
  })

  it.each(['/login', '/register', '/forgot-password', '/conflict/some-note', '/history/some-note'])(
    'hides Sort and the layout button on %s',
    async (path) => {
      await renderAt(await open(), path)
      expect(screen.getByTestId('path')).toHaveTextContent(path)
      expect(screen.getByRole('button', { name: 'Settings' })).toBeInTheDocument()
      expect(screen.queryByRole('button', { name: 'Sort' })).toBeNull()
      expect(screen.queryByRole('button', { name: 'List view' })).toBeNull()
      expect(screen.queryByRole('button', { name: 'Grid view' })).toBeNull()
    },
  )
})
