import { readFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { deleteDB } from 'idb'
import { afterEach, describe, expect, it } from 'vitest'
import type { Note, NoteVersion, Reminder } from '../../domain/types'
import { openTracepadDb, type TracepadDatabase } from '../../data/db'
import { MemoryRouter } from 'react-router-dom'
import { AppRoutes } from '../../app/AppRoutes'
import { AppHeader } from '../../app/AppShell'
import { BoardSettingsProvider } from './boardSettings'

const opened: TracepadDatabase[] = []
const names: string[] = []

async function open() {
  const name = `tracepad-board-ui-${crypto.randomUUID()}`
  names.push(name)
  const db = await openTracepadDb(name)
  opened.push(db)
  return db
}

afterEach(async () => {
  cleanup()
  document.getElementById('tracepad-board-css')?.remove()
  opened.splice(0).forEach((db) => db.close())
  await Promise.all(names.splice(0).map((name) => deleteDB(name)))
})

const now = '2026-11-24T12:00:00.000Z'

function note(id: string, overrides: Partial<Note> = {}): Note {
  return {
    id,
    userId: null,
    currentVersionId: `${id}-v`,
    isPinned: false,
    isArchived: false,
    color: null,
    trashedAt: null,
    createdAt: now,
    updatedAt: now,
    sortPosition: null,
    serverUpdatedAt: null,
    ...overrides,
  }
}

function version(row: Note, text: { title: string; body: string }): NoteVersion {
  return {
    id: row.currentVersionId ?? `${row.id}-v`,
    noteId: row.id,
    parentVersionId: null,
    deviceId: 'device-1',
    kind: 'text',
    title: text.title,
    body: text.body,
    checklistItems: null,
    createdAt: row.updatedAt,
    receivedAt: null,
  }
}

async function store(db: TracepadDatabase, row: Note, text: { title: string; body: string }) {
  await db.put('noteVersions', version(row, text))
  await db.put('notes', row)
}

function reminder(noteId: string): Reminder {
  return {
    noteId,
    userId: null,
    fireAt: new Date().toISOString(),
    repeatInterval: null,
    lastFiredAt: null,
    dismissedAt: null,
    pushSentAt: null,
    updatedAt: new Date().toISOString(),
  }
}

async function renderHome(db: TracepadDatabase) {
  render(
    <MemoryRouter>
      <BoardSettingsProvider>
        <AppHeader />
        <AppRoutes db={db} />
      </BoardSettingsProvider>
    </MemoryRouter>,
  )
  await waitFor(() => expect(screen.getByRole('button', { name: 'Take a note' })).toBeEnabled())
}

/** Picks an order from the header's Sort menu. */
function chooseSort(name: 'Recently edited' | 'Newest created' | 'Custom') {
  fireEvent.click(screen.getByRole('button', { name: 'Sort' }))
  fireEvent.click(within(screen.getByRole('menu', { name: 'Sort' })).getByRole('menuitemradio', { name }))
}

function checkedSort(): string | null {
  fireEvent.click(screen.getByRole('button', { name: 'Sort' }))
  const menu = screen.getByRole('menu', { name: 'Sort' })
  const checked = within(menu)
    .getAllByRole('menuitemradio')
    .filter((item) => item.getAttribute('aria-checked') === 'true')
    .map((item) => item.textContent)
  fireEvent.keyDown(document, { key: 'Escape' })
  return checked.length === 1 ? checked[0] : null
}

function boardLabels(): string[] {
  return within(screen.getByRole('list', { name: 'Board' }))
    .getAllByRole('button')
    .map((button) => button.getAttribute('aria-label') ?? '')
}

describe('board', () => {
  it('shows the side list, the take-a-note bar, and an empty state', async () => {
    const db = await open()
    await renderHome(db)

    const nav = screen.getByRole('navigation', { name: 'Views' })
    expect(within(nav).getByRole('button', { name: 'Notes' })).toHaveAttribute('aria-current', 'page')
    expect(within(nav).getByRole('button', { name: 'Reminders' })).toBeInTheDocument()
    expect(within(nav).getByRole('button', { name: 'Edit labels' })).toBeInTheDocument()
    expect(within(nav).getByRole('button', { name: 'Archive' })).toBeInTheDocument()
    expect(within(nav).getByRole('button', { name: 'Trash' })).toBeInTheDocument()
    expect(await screen.findByText('Take a note', { selector: '.empty-state' })).toBeInTheDocument()
    expect(checkedSort()).toBe('Recently edited')
    expect(screen.getByRole('button', { name: 'List view' })).toBeInTheDocument()
    expect(screen.getByRole('list', { name: 'Board' })).toHaveAttribute('data-layout', 'grid')

    fireEvent.click(within(nav).getByRole('button', { name: 'Reminders' }))
    await waitFor(() =>
      expect(within(nav).getByRole('button', { name: 'Reminders' })).toHaveAttribute('aria-current', 'page'),
    )
    expect(
      await screen.findByText('Notes with upcoming reminders appear here', { selector: '.empty-state' }),
    ).toBeInTheDocument()
  })

  it('pins first, switches sort and layout, shows color, and opens the editor', async () => {
    const db = await open()
    await store(
      db,
      note('pin', {
        isPinned: true,
        color: 'yellow',
        createdAt: '2026-11-24T08:00:00.000Z',
        updatedAt: '2026-11-24T08:00:00.000Z',
      }),
      { title: 'Pin', body: 'one' },
    )
    await store(
      db,
      note('edited', {
        createdAt: '2026-11-24T07:00:00.000Z',
        updatedAt: '2026-11-24T10:00:00.000Z',
      }),
      { title: 'Edited', body: 'two' },
    )
    await store(
      db,
      note('made', {
        createdAt: '2026-11-24T11:00:00.000Z',
        updatedAt: '2026-11-24T09:00:00.000Z',
      }),
      { title: 'Made', body: 'three' },
    )

    await renderHome(db)
    await screen.findByRole('button', { name: 'Made, three' })
    expect(boardLabels()).toEqual(['Pin, one', 'Edited, two', 'Made, three'])
    expect(screen.getByRole('heading', { name: 'Pinned' })).toBeInTheDocument()
    const pin = screen.getByRole('button', { name: 'Pin, one' })
    const edited = screen.getByRole('button', { name: 'Edited, two' })
    expect(pin.style.backgroundColor).toBe('yellow')
    expect(pin).toHaveAttribute('data-color', 'yellow')
    expect(edited).toHaveAttribute('data-color', 'default')
    expect(edited.style.backgroundColor).toBe('var(--tp-surface)')
    expect(screen.getByRole('button', { name: 'Pin, one' })).toHaveTextContent('one')

    chooseSort('Newest created')
    await waitFor(() => expect(boardLabels()).toEqual(['Pin, one', 'Made, three', 'Edited, two']))

    fireEvent.click(screen.getByRole('button', { name: 'List view' }))
    expect(screen.getByRole('list', { name: 'Board' })).toHaveAttribute('data-layout', 'list')
    expect(screen.getByRole('button', { name: 'Grid view' })).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: 'Grid view' }))
    expect(screen.getByRole('list', { name: 'Board' })).toHaveAttribute('data-layout', 'grid')

    fireEvent.click(screen.getByRole('button', { name: 'Pin, one' }))
    expect(await screen.findByLabelText('Title')).toHaveValue('Pin')
    expect(screen.getByLabelText('Body')).toHaveValue('one')
  })

  it('shows archive, trash days left, reminders, and archived notes on a label', async () => {
    const db = await open()
    const trashedAt = new Date().toISOString()
    await store(db, note('shown', { updatedAt: '2026-11-24T11:00:00.000Z' }), { title: 'Shown', body: 'a' })
    await store(
      db,
      note('old', { isArchived: true, updatedAt: '2026-11-24T10:00:00.000Z' }),
      { title: 'Old', body: 'b' },
    )
    await store(
      db,
      note('gone', { isPinned: true, trashedAt, updatedAt: '2026-11-24T09:00:00.000Z' }),
      { title: 'Gone', body: 'c' },
    )
    await db.put('labels', { id: 'work', userId: null, name: 'Work', updatedAt: now })
    await db.put('noteLabels', { noteId: 'old', labelId: 'work', isRemoved: false, updatedAt: now })
    await db.put('noteLabels', { noteId: 'gone', labelId: 'work', isRemoved: false, updatedAt: now })
    await db.put('reminders', reminder('shown'))
    await db.put('reminders', reminder('old'))
    await db.put('reminders', reminder('gone'))

    await renderHome(db)
    await screen.findByRole('button', { name: 'Shown, a' })
    expect(screen.queryByRole('button', { name: 'Old, b' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Gone, c' })).not.toBeInTheDocument()

    fireEvent.click(screen.getByRole('button', { name: 'Archive' }))
    await screen.findByRole('button', { name: 'Old, b' })
    expect(screen.queryByRole('button', { name: 'Shown, a' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Gone, c' })).not.toBeInTheDocument()

    fireEvent.click(screen.getByRole('button', { name: 'Trash' }))
    await screen.findByRole('button', { name: 'Gone, c' })
    expect(screen.getByText('30 days left')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Restore Gone, c' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Delete Gone, c forever' })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Delete Shown, a forever' })).not.toBeInTheDocument()
    expect(screen.queryByRole('heading', { name: 'Pinned' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Old, b' })).not.toBeInTheDocument()

    fireEvent.click(screen.getByRole('button', { name: /^Work$/ }))
    await screen.findByRole('button', { name: 'Old, b' })
    expect(screen.queryByRole('button', { name: 'Gone, c' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Shown, a' })).not.toBeInTheDocument()

    fireEvent.click(screen.getByRole('button', { name: 'Reminders' }))
    await screen.findByRole('button', { name: 'Shown, a' })
    expect(screen.getByRole('button', { name: 'Old, b' })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Gone, c' })).not.toBeInTheDocument()
  })

  it('reveals card actions on hover or focus, and Pin does not open the note', async () => {
    const db = await open()
    await store(db, note('hover'), { title: 'Hover', body: 'me' })
    await renderHome(db)

    const card = await screen.findByRole('button', { name: 'Hover, me' })
    expect(card.closest('.note-card-frame')).toBeNull()
    expect(screen.queryByRole('button', { name: 'Pin' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Remind me' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'More' })).not.toBeInTheDocument()

    fireEvent.mouseEnter(card)
    expect(screen.getByRole('button', { name: 'Pin' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Remind me' })).toBeInTheDocument()
    const more = screen.getByRole('button', { name: 'More' })
    fireEvent.click(more)
    expect(within(screen.getByRole('menu', { name: 'More' })).getAllByRole('menuitem').map((item) => item.getAttribute('aria-label'))).toEqual([
      'Archive',
      'Change labels',
      'Colors',
      'Version history',
      'Delete note',
    ])
    expect(screen.queryByLabelText('Title')).not.toBeInTheDocument()
    fireEvent.keyDown(document, { key: 'Escape' })

    fireEvent.mouseLeave(card)
    expect(screen.queryByRole('button', { name: 'Pin' })).not.toBeInTheDocument()

    fireEvent.focus(card)
    expect(screen.getByRole('button', { name: 'Pin' })).toBeInTheDocument()
    fireEvent.blur(card)
    expect(screen.queryByRole('button', { name: 'Pin' })).not.toBeInTheDocument()

    fireEvent.mouseEnter(card)
    fireEvent.click(screen.getByRole('button', { name: 'Pin' }))
    await waitFor(() => expect(screen.getByRole('button', { name: 'Hover, me' })).toHaveAttribute('data-pinned', 'true'))
    expect(screen.queryByLabelText('Title')).not.toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Pinned' })).toBeInTheDocument()

    fireEvent.click(screen.getByRole('button', { name: 'Hover, me' }))
    expect(await screen.findByLabelText('Title')).toHaveValue('Hover')
  })

  it('keeps the action row in the card so hover does not change its height', async () => {
    installBoardCss()
    const db = await open()
    await store(db, note('steady', { updatedAt: '2026-11-24T12:00:00.000Z' }), { title: 'Steady', body: 'line' })
    await store(db, note('blank', { updatedAt: '2026-11-24T11:00:00.000Z' }), { title: 'Blank', body: '' })
    await db.put('labels', { id: 'work', userId: null, name: 'Work', updatedAt: now })
    await db.put('noteLabels', { noteId: 'steady', labelId: 'work', isRemoved: false, updatedAt: now })
    await renderHome(db)

    const card = await screen.findByRole('button', { name: 'Steady, line' })
    const actions = card.querySelector('.note-card-actions')
    const preview = card.querySelector('.note-preview')
    expect(actions).not.toBeNull()
    expect(preview).not.toBeNull()
    expect(actions?.parentElement).toBe(card)
    expect(card.lastElementChild).toBe(actions)
    expect(card.querySelector('.note-card-actions-slot')).toBeNull()
    expect(card.closest('.note-card-frame')).toBeNull()
    expect(actions).not.toHaveAttribute('hidden')
    expect(actions).not.toHaveClass('is-shown')
    expect(actions).toHaveStyle({ visibility: 'hidden', pointerEvents: 'none' })
    expect(getComputedStyle(actions!).display).toBe('flex')
    expect(getComputedStyle(actions!).display).not.toBe('none')
    expect(getComputedStyle(actions!).position).toBe('static')
    // Task 37.8: Keep's 4px between the round buttons, and the 40px row closes the card.
    expect(getComputedStyle(actions!).gap).toBe('4px')
    expect(getComputedStyle(actions!).height).toBe('40px')
    expect(getComputedStyle(card).paddingTop).toBe('12px')
    expect(getComputedStyle(card).paddingRight).toBe('16px')
    expect(getComputedStyle(card).paddingBottom).toBe('0px')
    expect(getComputedStyle(card).paddingLeft).toBe('16px')

    const title = card.querySelector('.note-title')
    const chips = card.querySelector('.note-chips')
    expect(title?.nextElementSibling).toBe(preview)
    expect(preview?.nextElementSibling).toBe(chips)
    expect(chips?.nextElementSibling).toBe(actions)
    expect(preview).toHaveTextContent('line')
    expectMinHeight(preview!, 4.5)

    const blank = screen.getByRole('button', { name: 'Blank' })
    const blankPreview = blank.querySelector('.note-preview')
    expect(blankPreview).not.toBeNull()
    expect(blankPreview).toHaveTextContent('')
    expect(blank.querySelector('.note-title')?.nextElementSibling).toBe(blankPreview)
    expectMinHeight(blankPreview!, 4.5)

    const before = card.getBoundingClientRect().height
    const blankBefore = blank.getBoundingClientRect().top
    fireEvent.mouseEnter(card)
    expect(actions).toHaveClass('is-shown')
    expect(actions).toHaveStyle({ visibility: 'visible', pointerEvents: 'auto' })
    expect(actions).not.toHaveAttribute('hidden')
    expect(getComputedStyle(actions!).display).not.toBe('none')
    expect(card.getBoundingClientRect().height).toBe(before)
    expect(blank.getBoundingClientRect().top).toBe(blankBefore)

    fireEvent.mouseLeave(card)
    expect(actions).toHaveStyle({ visibility: 'hidden', pointerEvents: 'none' })
    expect(card.getBoundingClientRect().height).toBe(before)
    expect(blank.getBoundingClientRect().top).toBe(blankBefore)
  })
})

const boardCss = readFileSync(resolve(dirname(fileURLToPath(import.meta.url)), 'board.css'), 'utf8')

function installBoardCss() {
  document.getElementById('tracepad-board-css')?.remove()
  const style = document.createElement('style')
  style.id = 'tracepad-board-css'
  style.textContent = boardCss
  document.head.appendChild(style)
}

function expectMinHeight(element: Element, rems: number) {
  const min = getComputedStyle(element).minHeight
  const root = Number.parseFloat(getComputedStyle(document.documentElement).fontSize) || 16
  const px = min.endsWith('rem') ? Number.parseFloat(min) * root : Number.parseFloat(min)
  expect(px).toBeCloseTo(rems * root, 1)
}
