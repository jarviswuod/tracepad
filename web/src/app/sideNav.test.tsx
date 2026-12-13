import { readFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { deleteDB } from 'idb'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { MemoryRouter } from 'react-router-dom'
import { openTracepadDb, type TracepadDatabase } from '../data/db'
import { SideNamesProvider } from '../ui/sideNames'
import { AppHeader } from './AppShell'
import { AppRoutes } from './AppRoutes'
import { BoardSettingsProvider } from '../features/board/boardSettings'
import { SIDE_PEEK_DELAY_MS } from '../features/board/Board'
import { themeCssText } from '../test/themeCss'

const here = dirname(fileURLToPath(import.meta.url))
const css = (path: string) => readFileSync(resolve(here, path), 'utf8')
const sheets = [themeCssText, css('../ui/icons.css'), css('app.css'), css('../features/board/board.css')].join('\n')

const opened: TracepadDatabase[] = []
const names: string[] = []

async function open() {
  const name = `tracepad-side-nav-${crypto.randomUUID()}`
  names.push(name)
  const db = await openTracepadDb(name)
  opened.push(db)
  return db
}

afterEach(async () => {
  vi.useRealTimers()
  cleanup()
  document.getElementById('tracepad-side-nav-css')?.remove()
  opened.splice(0).forEach((db) => db.close())
  await Promise.all(names.splice(0).map((name) => deleteDB(name)))
})

async function renderHome(db: TracepadDatabase) {
  render(
    <MemoryRouter initialEntries={['/home']}>
      <SideNamesProvider>
        <BoardSettingsProvider>
          <AppHeader />
          <AppRoutes db={db} />
        </BoardSettingsProvider>
      </SideNamesProvider>
    </MemoryRouter>,
  )
  await waitFor(() => expect(screen.getByRole('button', { name: 'Take a note' })).toBeEnabled())
}

describe('side navigation', () => {
  it('names the top bar after the open view, and keeps Tracepad on Notes', async () => {
    const db = await open()
    await db.put('labels', {
      id: 'todo',
      userId: null,
      name: '6 mths daily coding TODO',
      updatedAt: '2026-11-24T12:00:00.000Z',
    })
    await renderHome(db)

    const heading = () => screen.getByRole('heading', { level: 1 })
    expect(heading()).toHaveAccessibleName('Tracepad')
    expect(within(heading()).getByRole('link', { name: 'Tracepad' })).toHaveAttribute('href', '/home')

    const nav = screen.getByRole('navigation', { name: 'Views' })
    expect(within(nav).getByRole('button', { name: 'Notes' })).toHaveAttribute('aria-current', 'page')
    expect(within(nav).getByRole('button', { name: 'Notes' }).querySelector('.side-link-name')).toHaveTextContent(
      'Notes',
    )

    fireEvent.click(within(nav).getByRole('button', { name: 'Trash' }))
    await waitFor(() => expect(heading()).toHaveAccessibleName('Trash'))
    expect(within(heading()).queryByRole('link')).toBeNull()
    expect(within(nav).getByRole('button', { name: 'Trash' })).toHaveAttribute('aria-current', 'page')
    expect(within(nav).getByRole('button', { name: 'Notes' })).not.toHaveAttribute('aria-current')

    fireEvent.click(within(nav).getByRole('button', { name: 'Archive' }))
    await waitFor(() => expect(heading()).toHaveAccessibleName('Archive'))

    fireEvent.click(within(nav).getByRole('button', { name: 'Reminders' }))
    await waitFor(() => expect(heading()).toHaveAccessibleName('Reminders'))

    fireEvent.click(within(nav).getByRole('button', { name: '6 mths daily coding TODO' }))
    await waitFor(() => expect(heading()).toHaveAccessibleName('6 mths daily coding TODO'))
    expect(within(nav).getByRole('button', { name: '6 mths daily coding TODO' })).toHaveAttribute('aria-current', 'page')

    fireEvent.click(within(nav).getByRole('button', { name: 'Notes' }))
    await waitFor(() => expect(heading()).toHaveAccessibleName('Tracepad'))
    expect(within(heading()).getByRole('link', { name: 'Tracepad' })).toHaveAttribute('href', '/home')
  })

  it('hides side names from the main menu and leaves every other button icon-only', async () => {
    const db = await open()
    await db.put('labels', {
      id: 'work',
      userId: null,
      name: 'Work',
      updatedAt: '2026-11-24T12:00:00.000Z',
    })
    await renderHome(db)

    const menu = screen.getByRole('button', { name: 'Main menu' })
    expect(menu).toHaveAttribute('title', 'Main menu')
    expect(menu).toHaveAttribute('aria-expanded', 'true')
    expect(menu.querySelector('svg')).not.toBeNull()
    expect(menu.textContent?.trim() ?? '').toBe('')

    const nav = screen.getByRole('navigation', { name: 'Views' })
    const notes = within(nav).getByRole('button', { name: 'Notes' })
    const work = within(nav).getByRole('button', { name: 'Work' })
    const edit = within(nav).getByRole('button', { name: 'Edit labels' })
    expect(notes.querySelector('.side-link-name')).toHaveTextContent('Notes')
    expect(work.querySelector('.side-link-name')).toHaveTextContent('Work')
    expect(edit.querySelector('.side-link-name')).toHaveTextContent('Edit labels')
    expect(screen.getByRole('button', { name: 'List view' }).textContent?.trim() ?? '').toBe('')
    expect(screen.getByRole('button', { name: 'Sort' }).textContent?.trim() ?? '').toBe('')

    fireEvent.click(menu)
    expect(menu).toHaveAttribute('aria-expanded', 'false')
    expect(nav).toHaveClass('is-collapsed')
    expect(notes.querySelector('.side-link-name')).toBeNull()
    expect(work.querySelector('.side-link-name')).toBeNull()
    expect(edit.querySelector('.side-link-name')).toBeNull()
    expect(notes).toHaveAccessibleName('Notes')
    expect(work).toHaveAccessibleName('Work')
    expect(notes.querySelector('svg')).not.toBeNull()
    expect(notes).toHaveAttribute('aria-current', 'page')
    expect(screen.getByRole('button', { name: 'List view' }).textContent?.trim() ?? '').toBe('')

    fireEvent.click(menu)
    expect(menu).toHaveAttribute('aria-expanded', 'true')
    expect(nav).not.toHaveClass('is-collapsed')
    expect(notes.querySelector('.side-link-name')).toHaveTextContent('Notes')
    expect(work.querySelector('.side-link-name')).toHaveTextContent('Work')
  })
})

/** Task 37.7: Keep's side list, the closed rail, and hover to peek. */
describe('side list layout', () => {
  function installCss() {
    const style = document.createElement('style')
    style.id = 'tracepad-side-nav-css'
    style.textContent = sheets
    document.head.appendChild(style)
  }

  async function renderStyled() {
    installCss()
    const db = await open()
    await db.put('labels', { id: 'work', userId: null, name: 'Work', updatedAt: '2026-11-24T12:00:00.000Z' })
    await renderHome(db)
    const nav = screen.getByRole('navigation', { name: 'Views' })
    await waitFor(() => expect(within(nav).getByRole('button', { name: 'Work' })).toBeInTheDocument())
    return nav
  }

  function names(nav: HTMLElement): string[] {
    return [...nav.querySelectorAll('.side-link-name')].map((name) => name.textContent ?? '')
  }

  it('keeps the order with no dividers, and shows 48px pill rows with the icon 24px in when open', async () => {
    const nav = await renderStyled()
    const rows = within(nav).getAllByRole('button')
    expect(rows.map((row) => row.getAttribute('aria-label'))).toEqual([
      'Notes',
      'Reminders',
      'Work',
      'Edit labels',
      'Archive',
      'Trash',
    ])
    expect(nav.querySelector('hr, [role="separator"]')).toBeNull()

    expect(getComputedStyle(nav).width).toBe('280px')
    expect(getComputedStyle(nav).marginLeft).toBe('-16px')
    expect(getComputedStyle(document.querySelector('.notes-home')!).paddingLeft).toBe('16px')
    expect(getComputedStyle(document.body).marginTop).toBe('0px')
    expect(getComputedStyle(document.querySelector('.board-shell')!).columnGap).toBe('16px')

    const notes = within(nav).getByRole('button', { name: 'Notes' })
    const archive = within(nav).getByRole('button', { name: 'Archive' })
    const row = getComputedStyle(archive)
    expect(row.height).toBe('48px')
    expect(row.width).toBe('100%')
    expect(row.paddingLeft).toBe('24px')
    expect(row.columnGap).toBe('32px')
    expect(row.borderRadius).toBe('0px 24px 24px 0px')
    expect(row.fontSize).toBe('14px')
    expect(row.fontWeight).toBe('500')
    expect(row.letterSpacing).toBe('0.2499px') // 0.01785em at 14px
    expect(row.color).toBe('rgb(8, 13, 24)')
    expect(row.backgroundColor).toBe('rgba(0, 0, 0, 0)')
    expect(getComputedStyle(archive.querySelector('svg')!).color).toBe('rgb(90, 100, 120)')
    expect(getComputedStyle(archive.querySelector('svg')!).width).toBe('24px')
    const name = getComputedStyle(archive.querySelector('.side-link-name')!)
    expect(name.whiteSpace).toBe('nowrap')
    expect(name.textOverflow).toBe('ellipsis')

    expect(notes).toHaveAttribute('aria-current', 'page')
    expect(getComputedStyle(notes).backgroundColor).toBe('rgb(253, 235, 200)')
    expect(getComputedStyle(notes).color).toBe('rgb(8, 13, 24)')
    expect(getComputedStyle(notes.querySelector('svg')!).color).toBe('rgb(8, 13, 24)')
  })

  it('closes to an 80px rail of 48px circles 12px in, each keeping its name', async () => {
    const nav = await renderStyled()
    fireEvent.click(screen.getByRole('button', { name: 'Main menu' }))
    expect(screen.getByRole('button', { name: 'Main menu' })).toHaveAttribute('aria-expanded', 'false')
    expect(getComputedStyle(nav).width).toBe('80px')
    expect(names(nav)).toEqual([])
    for (const row of within(nav).getAllByRole('button')) {
      const style = getComputedStyle(row)
      expect(style.width).toBe('48px')
      expect(style.height).toBe('48px')
      expect(style.marginLeft).toBe('12px')
      expect(style.borderRadius).toBe('50%')
      expect(row).toHaveAttribute('title', row.getAttribute('aria-label'))
    }
    expect(within(nav).getByRole('button', { name: 'Work' })).toHaveAccessibleName('Work')
    const notes = within(nav).getByRole('button', { name: 'Notes' })
    expect(notes).toHaveAttribute('aria-current', 'page')
    expect(getComputedStyle(notes).backgroundColor).toBe('rgb(253, 235, 200)')
  })

  it('peeks after 150ms of hover without widening the rail, and slides back on mouse-leave', async () => {
    const nav = await renderStyled()
    const menu = screen.getByRole('button', { name: 'Main menu' })
    fireEvent.click(menu)
    vi.useFakeTimers()

    fireEvent.mouseEnter(nav)
    act(() => vi.advanceTimersByTime(SIDE_PEEK_DELAY_MS - 1))
    expect(nav).not.toHaveClass('is-peeking')
    expect(names(nav)).toEqual([])
    act(() => vi.advanceTimersByTime(1))
    expect(nav).toHaveClass('is-peeking')
    expect(names(nav)).toEqual(['Notes', 'Reminders', 'Work', 'Edit labels', 'Archive', 'Trash'])

    // The rail keeps its 80px slot, so the board column doesn't move; the list floats over it.
    expect(getComputedStyle(nav).width).toBe('80px')
    expect(getComputedStyle(nav).position).toBe('sticky')
    const list = getComputedStyle(nav.querySelector('.side-links')!)
    expect(list.width).toBe('280px')
    expect(list.backgroundColor).toBe('rgb(255, 255, 255)')
    expect(list.boxShadow).toContain('0px 4px 8px 3px')
    expect(list.transition).toBe('width 0.2s')
    const archive = within(nav).getByRole('button', { name: 'Archive' })
    expect(getComputedStyle(archive).width).toBe('100%')
    expect(getComputedStyle(archive).paddingLeft).toBe('24px')
    expect(getComputedStyle(archive).borderRadius).toBe('0px 24px 24px 0px')

    expect(menu).toHaveAttribute('aria-expanded', 'false')
    expect(nav).toHaveClass('is-collapsed')

    fireEvent.mouseLeave(nav)
    expect(nav).not.toHaveClass('is-peeking')
    expect(names(nav)).toEqual([])
  })

  it('does not peek when the pointer leaves before 150ms, or while the list is open', async () => {
    const nav = await renderStyled()
    vi.useFakeTimers()
    fireEvent.mouseEnter(nav)
    act(() => vi.advanceTimersByTime(SIDE_PEEK_DELAY_MS * 2))
    expect(nav).not.toHaveClass('is-peeking')

    fireEvent.mouseLeave(nav)
    fireEvent.click(screen.getByRole('button', { name: 'Main menu' }))
    fireEvent.mouseEnter(nav)
    act(() => vi.advanceTimersByTime(100))
    fireEvent.mouseLeave(nav)
    act(() => vi.advanceTimersByTime(SIDE_PEEK_DELAY_MS))
    expect(nav).not.toHaveClass('is-peeking')
    expect(names(nav)).toEqual([])
  })

  it('slides back when a page is chosen from the peek', async () => {
    const nav = await renderStyled()
    fireEvent.click(screen.getByRole('button', { name: 'Main menu' }))
    vi.useFakeTimers()
    fireEvent.mouseEnter(nav)
    act(() => vi.advanceTimersByTime(SIDE_PEEK_DELAY_MS))
    expect(nav).toHaveClass('is-peeking')
    fireEvent.click(within(nav).getByRole('button', { name: 'Archive' }))
    vi.useRealTimers()
    expect(nav).not.toHaveClass('is-peeking')
    await waitFor(() => expect(screen.getByRole('heading', { level: 1 })).toHaveAccessibleName('Archive'))
    expect(within(nav).getByRole('button', { name: 'Archive' })).toHaveAttribute('aria-current', 'page')
    expect(screen.getByRole('button', { name: 'Main menu' })).toHaveAttribute('aria-expanded', 'false')
  })

  it('peeks on keyboard focus inside the rail and closes when Tab leaves it', async () => {
    const nav = await renderStyled()
    const menu = screen.getByRole('button', { name: 'Main menu' })
    fireEvent.click(menu)
    const notes = within(nav).getByRole('button', { name: 'Notes' })
    const reminders = within(nav).getByRole('button', { name: 'Reminders' })
    const trash = within(nav).getByRole('button', { name: 'Trash' })

    act(() => notes.focus())
    expect(nav).toHaveClass('is-peeking')
    expect(names(nav)).toContain('Notes')
    act(() => reminders.focus())
    expect(nav).toHaveClass('is-peeking')
    act(() => trash.focus())
    act(() => menu.focus())
    expect(nav).not.toHaveClass('is-peeking')
    expect(names(nav)).toEqual([])
    expect(menu).toHaveAttribute('aria-expanded', 'false')
  })
})
