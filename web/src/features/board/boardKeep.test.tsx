import { readFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { deleteDB } from 'idb'
import { afterEach, describe, expect, it } from 'vitest'
import { MemoryRouter } from 'react-router-dom'
import { AppRoutes } from '../../app/AppRoutes'
import { AppHeader } from '../../app/AppShell'
import { openTracepadDb, type TracepadDatabase } from '../../data/db'
import type { BoardView } from '../../data/notes'
import type { Note, NoteVersion } from '../../domain/types'
import { Icon, type IconName } from '../../ui/icons'
import { Board, emptyPage } from './Board'
import { BoardSettingsProvider } from './boardSettings'

// Task 37.8: Keep's board. These read the real stylesheets, so the sizes come from the CSS.
const here = dirname(fileURLToPath(import.meta.url))
const sheets = [
  '../../ui/theme.css',
  '../../ui/icons.css',
  '../editor/editor.css',
  './board.css',
  '../labels/labels.css',
  '../reminders/reminders.css',
].map((path) => readFileSync(resolve(here, path), 'utf8'))

const opened: TracepadDatabase[] = []
const names: string[] = []

async function open() {
  const name = `tracepad-board-keep-${crypto.randomUUID()}`
  names.push(name)
  const db = await openTracepadDb(name)
  opened.push(db)
  return db
}

function installCss() {
  document.getElementById('tracepad-board-keep-css')?.remove()
  const style = document.createElement('style')
  style.id = 'tracepad-board-keep-css'
  style.textContent = sheets.join('\n')
  document.head.appendChild(style)
}

afterEach(async () => {
  cleanup()
  document.getElementById('tracepad-board-keep-css')?.remove()
  opened.splice(0).forEach((db) => db.close())
  await Promise.all(names.splice(0).map((name) => deleteDB(name)))
})

const now = new Date().toISOString()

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

function version(row: Note, title: string, body: string): NoteVersion {
  return {
    id: row.currentVersionId ?? `${row.id}-v`,
    noteId: row.id,
    parentVersionId: null,
    deviceId: 'device-1',
    kind: 'text',
    title,
    body,
    checklistItems: null,
    createdAt: row.updatedAt,
    receivedAt: null,
  }
}

async function store(db: TracepadDatabase, row: Note, title: string, body: string) {
  await db.put('noteVersions', version(row, title, body))
  await db.put('notes', row)
}

async function renderAt(db: TracepadDatabase, path = '/home') {
  installCss()
  render(
    <MemoryRouter initialEntries={[path]}>
      <BoardSettingsProvider>
        <AppHeader />
        <AppRoutes db={db} />
      </BoardSettingsProvider>
    </MemoryRouter>,
  )
  await waitFor(() => expect(screen.getByRole('button', { name: 'Take a note' })).toBeEnabled())
}

/** The path the icon draws, to tell one icon from another. */
function iconPath(name: IconName): string {
  const { container, unmount } = render(<Icon name={name} />)
  const d = container.querySelector('path')?.getAttribute('d') ?? ''
  unmount()
  return d
}

function renderEmptyBoard(view: BoardView, searching = false) {
  installCss()
  render(
    <MemoryRouter>
      <Board
        cards={[]}
        labels={[]}
        view={view}
        sort="edited"
        customBase="edited"
        layout="grid"
        editor={null}
        openNoteId={null}
        createDisabled={false}
        ready
        onOpen={() => undefined}
        onCreate={() => undefined}
        onRestore={() => undefined}
        onDeleteForever={() => undefined}
        onEmptyTrash={() => undefined}
        onCreateLabel={async () => true}
        onRenameLabel={async () => true}
        onDeleteLabel={() => undefined}
        searching={searching}
        onReorder={() => undefined}
      />
    </MemoryRouter>,
  )
}

describe("Keep's board (task 37.8)", () => {
  it('gives cards Keep type, 12px chips, 34px hover buttons with 18px icons, and 11px capital headings', async () => {
    const db = await open()
    const pinned = note('pinned', { isPinned: true })
    const other = note('other', { color: '#f28b82' })
    await store(db, pinned, 'Shopping', 'Milk')
    await store(db, other, 'Ideas', 'Paint')
    await db.put('labels', { id: 'work', userId: null, name: 'Work', updatedAt: now })
    await db.put('noteLabels', { noteId: 'pinned', labelId: 'work', isRemoved: false, updatedAt: now })
    await renderAt(db)

    const card = await screen.findByRole('button', { name: 'Shopping, Milk' })
    const cardStyle = getComputedStyle(card)
    expect(cardStyle.borderTopLeftRadius).toBe('8px')
    expect(cardStyle.borderTopWidth).toBe('1px')
    expect(cardStyle.paddingTop).toBe('12px')
    expect(cardStyle.paddingLeft).toBe('16px')
    expect(cardStyle.paddingRight).toBe('16px')
    expect(cardStyle.paddingBottom).toBe('0px')
    expect(cardStyle.boxShadow).toBe('none')
    // Grid keeps the 120px minimum.
    expect(cardStyle.minHeight).toBe('120px')

    const title = card.querySelector('.note-title') as Element
    expect(getComputedStyle(title).fontSize).toBe('16px')
    expect(getComputedStyle(title).fontWeight).toBe('500')
    expect(getComputedStyle(title).lineHeight).toBe('24px')
    expect(Number.parseFloat(getComputedStyle(title).letterSpacing)).toBeCloseTo(16 * 0.00625, 3)

    const preview = card.querySelector('.note-preview') as Element
    expect(getComputedStyle(preview).fontSize).toBe('14px')
    expect(getComputedStyle(preview).fontWeight).toBe('400')
    expect(getComputedStyle(preview).lineHeight).toBe('20px')
    expect(Number.parseFloat(getComputedStyle(preview).letterSpacing)).toBeCloseTo(14 * 0.01428, 3)
    expect(getComputedStyle(preview).marginTop).toBe('4px')

    const chip = card.querySelector('.note-chip') as Element
    const chipStyle = getComputedStyle(chip)
    expect(chipStyle.fontSize).toBe('12px')
    expect(chipStyle.fontWeight).toBe('500')
    expect(chipStyle.height).toBe('24px')
    expect(chipStyle.borderRadius).toBe('12px')
    expect(chipStyle.paddingLeft).toBe('10px')
    expect(chipStyle.maxWidth).toBe('140px')
    expect(chipStyle.textOverflow).toBe('ellipsis')
    expect(chipStyle.whiteSpace).toBe('nowrap')
    expect(getComputedStyle(card.querySelector('.note-chips') as Element).gap).toBe('6px')
    expect(getComputedStyle(card.querySelector('.note-chips') as Element).marginTop).toBe('8px')

    const row = card.querySelector('.note-card-actions') as HTMLElement
    expect(getComputedStyle(row).height).toBe('40px')
    expect(getComputedStyle(row).gap).toBe('4px')
    expect(getComputedStyle(row).opacity).toBe('0')
    expect(getComputedStyle(row).transition).toMatch(/opacity (200ms|0\.2s)/)
    for (const name of ['Unpin', 'Remind me', 'More']) {
      const button = row.querySelector(`button[aria-label="${name}"]`) as Element
      expect(button).not.toBeNull()
      expect(getComputedStyle(button).width).toBe('34px')
      expect(getComputedStyle(button).height).toBe('34px')
      expect(getComputedStyle(button).borderRadius).toBe('50%')
      const icon = button.querySelector('svg') as Element
      expect(getComputedStyle(icon).width).toBe('18px')
      expect(getComputedStyle(icon).height).toBe('18px')
    }
    fireEvent.mouseEnter(card)
    await waitFor(() => expect(row).toHaveClass('is-shown'))
    expect(getComputedStyle(row).opacity).toBe('1')

    for (const name of ['Pinned', 'Others']) {
      const heading = screen.getByRole('heading', { name })
      const style = getComputedStyle(heading)
      expect(style.fontSize).toBe('11px')
      expect(style.fontWeight).toBe('500')
      expect(style.textTransform).toBe('uppercase')
      expect(Number.parseFloat(style.letterSpacing)).toBeCloseTo(11 * 0.0727, 3)
      expect(style.marginBottom).toBe('8px')
      expect(style.marginLeft).toBe('8px')
    }
    const date = document.querySelector('.board-date h2') as Element
    expect(getComputedStyle(date).fontSize).toBe('14px')
    expect(getComputedStyle(date).textTransform).toBe('none')
    expect(getComputedStyle(date).marginTop).toBe('24px')
    expect(getComputedStyle(date).marginBottom).toBe('8px')
  })

  it('makes the Take a note bar and the create box 600px at most, with Keep type in the create box', async () => {
    const db = await open()
    await renderAt(db)
    const bar = screen.getByRole('button', { name: 'Take a note' })
    const style = getComputedStyle(bar)
    expect(style.height).toBe('46px')
    expect(style.width).toBe('min(100%, 600px)')
    expect(style.marginTop).toBe('32px')
    expect(style.marginBottom).toBe('16px')
    expect(style.borderRadius).toBe('8px')
    expect(style.borderTopStyle).toBe('none')
    expect(style.fontSize).toBe('16px')
    expect(style.fontWeight).toBe('500')
    expect(style.paddingLeft).toBe('16px')

    document.documentElement.dataset.theme = 'dark'
    try {
      expect(getComputedStyle(bar).borderTopWidth).toBe('1px')
      expect(getComputedStyle(bar).borderTopStyle).toBe('solid')
    } finally {
      delete document.documentElement.dataset.theme
    }

    fireEvent.click(bar)
    const box = await screen.findByRole('group', { name: 'Note' })
    const boxStyle = getComputedStyle(box)
    expect(boxStyle.width).toBe('min(100%, 600px)')
    expect(boxStyle.marginTop).toBe('32px')
    expect(boxStyle.paddingTop).toBe('12px')
    expect(boxStyle.paddingRight).toBe('16px')
    expect(boxStyle.borderTopStyle).toBe('none')
    expect(getComputedStyle(screen.getByLabelText('Title')).fontSize).toBe('16px')
    expect(getComputedStyle(screen.getByLabelText('Body')).fontSize).toBe('14px')
  })

  it('shows a list card without the minimum height, in a 600px column', async () => {
    const db = await open()
    await store(db, note('one'), 'One', 'Body')
    await renderAt(db)
    await screen.findByRole('button', { name: 'One, Body' })
    fireEvent.click(screen.getByRole('button', { name: 'List view' }))
    await waitFor(() => expect(screen.getByRole('list', { name: 'Board' })).toHaveAttribute('data-layout', 'list'))
    const card = await screen.findByRole('button', { name: 'One, Body' })
    expect(getComputedStyle(card).minHeight).toMatch(/^0(px)?$/)
    expect(getComputedStyle(screen.getByRole('list', { name: 'Board' })).maxWidth).toBe('600px')
  })

  it('marks days left in secondary text and Archived in the accent, both 12px', async () => {
    const db = await open()
    await store(db, note('gone', { trashedAt: now }), 'Gone', 'Old')
    await renderAt(db, '/trash')
    const days = await screen.findByText('30 days left')
    expect(getComputedStyle(days).fontSize).toBe('12px')
    expect(getComputedStyle(days).fontWeight).toBe('500')
    expect(getComputedStyle(days).color).toBe('rgb(90, 100, 120)')
    const rule = sheets[3]
    expect(rule).toMatch(/\.note-archived \{\s*color: var\(--tp-accent-text\);/)
  })

  const pages: { view: BoardView; searching?: boolean; icon: IconName; text: string }[] = [
    { view: { kind: 'notes' }, icon: 'notes', text: 'Take a note' },
    { view: { kind: 'reminders' }, icon: 'remind', text: 'Notes with upcoming reminders appear here' },
    { view: { kind: 'label', labelId: 'work' }, icon: 'labels', text: 'No notes with this label yet' },
    { view: { kind: 'archive' }, icon: 'archive', text: 'Your archived notes appear here' },
    { view: { kind: 'trash' }, icon: 'delete', text: 'No notes in Trash' },
    { view: { kind: 'notes' }, searching: true, icon: 'search', text: 'No notes match' },
    { view: { kind: 'archive' }, searching: true, icon: 'search', text: 'No notes match' },
  ]

  for (const page of pages) {
    it(`shows "${page.text}" at 22px with the ${page.icon} icon on an empty ${page.view.kind}${page.searching ? ' search' : ''}`, () => {
      expect(emptyPage(page.view, page.searching ?? false)).toEqual({ icon: page.icon, text: page.text })
      const expected = iconPath(page.icon)
      renderEmptyBoard(page.view, page.searching)
      const text = screen.getByText(page.text, { selector: '.empty-state' })
      expect(getComputedStyle(text).fontSize).toBe('22px')
      expect(getComputedStyle(text).fontWeight).toBe('400')
      expect(getComputedStyle(text).marginTop).toBe('16px')
      const empty = text.closest('.board-empty') as Element
      expect(Number.parseFloat(getComputedStyle(empty).marginTop)).toBeCloseTo(window.innerHeight * 0.2, 1)
      expect(getComputedStyle(empty).alignItems).toBe('center')
      const icon = empty.querySelector('.board-empty-icon svg') as Element
      expect(icon.querySelector('path')?.getAttribute('d')).toBe(expected)
      expect(getComputedStyle(icon).width).toBe('120px')
      expect(getComputedStyle(icon).height).toBe('120px')
      expect(getComputedStyle(icon).color).toBe('rgb(218, 213, 200)')
    })
  }
})
