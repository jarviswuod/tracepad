import { readFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { deleteDB } from 'idb'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { MemoryRouter } from 'react-router-dom'
import { endSession } from '../api/session'
import { AppRoutes } from '../app/AppRoutes'
import { openTracepadDb, type TracepadDatabase } from '../data/db'
import type { HistoryEvent, Note, NoteVersion } from '../domain/types'
import { AuthProvider } from '../features/auth/AuthContext'
import { SortMenu } from '../features/board/BoardHeaderButtons'
import { ConfirmDialog, UndoSnackbar } from '../features/trash/TrashUi'
import { ServiceWorkerUpdate } from '../sw/UpdatePrompt'
import type { UpdateRegistration, UpdateWorker } from '../sw/updates'
import { setTestTheme } from '../test/themeCss'
import { SettingsMenu } from './SettingsMenu'

// Task 37.10: Keep's menus, pickers, dialogs, snackbar and the other pages.
// These read the real stylesheets, so every size and color comes from the CSS.
const here = dirname(fileURLToPath(import.meta.url))
const sheets = [
  './theme.css',
  './icons.css',
  '../app/app.css',
  '../features/editor/editor.css',
  '../features/board/board.css',
  '../features/labels/labels.css',
  '../features/reminders/reminders.css',
  './note-modal.css',
  './settings-menu.css',
  '../features/trash/trash.css',
  '../sw/update.css',
  '../features/history/history.css',
  '../features/conflicts/conflicts.css',
  '../features/auth/auth.css',
].map((path) => readFileSync(resolve(here, path), 'utf8'))

const STYLE_ID = 'tracepad-popups-keep-css'

function installCss() {
  document.getElementById(STYLE_ID)?.remove()
  const style = document.createElement('style')
  style.id = STYLE_ID
  style.textContent = sheets.join('\n')
  document.head.appendChild(style)
}

// Light theme values from theme.css.
const LIGHT = {
  text: 'rgb(8, 13, 24)',
  textSecondary: 'rgb(90, 100, 120)',
  border: 'rgb(228, 224, 214)',
  outline: 'rgb(138, 147, 166)',
  accent: 'rgb(245, 165, 36)',
  accentText: 'rgb(138, 83, 0)',
  error: 'rgb(197, 34, 31)',
  raised: 'rgb(255, 255, 255)',
  shadow2: 'rgba(20, 33, 61, 0.3) 0px 1px 3px, rgba(20, 33, 61, 0.15) 0px 4px 8px 3px',
  scrim: 'rgba(20, 33, 61, 0.5)',
  snackbarBg: 'rgb(8, 13, 24)',
  snackbarText: 'rgb(247, 244, 236)',
  snackbarAction: 'rgb(245, 165, 36)',
  primary: 'rgb(8, 13, 24)',
  onPrimary: 'rgb(247, 244, 236)',
  focus: 'rgb(8, 13, 24)',
  diffAdded: 'rgb(11, 128, 67)',
  diffRemoved: 'rgb(197, 34, 31)',
}

const opened: TracepadDatabase[] = []
const names: string[] = []

async function open() {
  const name = `tracepad-popups-keep-${crypto.randomUUID()}`
  names.push(name)
  const db = await openTracepadDb(name)
  opened.push(db)
  return db
}

beforeEach(() => {
  setTestTheme('light')
  installCss()
})

afterEach(async () => {
  cleanup()
  vi.restoreAllMocks()
  setTestTheme(null)
  document.getElementById(STYLE_ID)?.remove()
  opened.splice(0).forEach((db) => db.close())
  await Promise.all(names.splice(0).map((name) => deleteDB(name)))
})

const noteId = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa'
const at = '2026-11-24T10:00:00.000Z'

function note(overrides: Partial<Note> = {}): Note {
  return {
    id: noteId,
    userId: null,
    currentVersionId: 'v-new',
    isPinned: false,
    isArchived: false,
    color: null,
    trashedAt: null,
    createdAt: at,
    updatedAt: at,
    sortPosition: null,
    serverUpdatedAt: null,
    ...overrides,
  }
}

function version(id: string, body: string, parent: string | null = null, createdAt = at): NoteVersion {
  return {
    id,
    noteId,
    parentVersionId: parent,
    deviceId: 'device-1',
    kind: 'text',
    title: 'Shopping',
    body,
    checklistItems: null,
    createdAt,
    receivedAt: null,
  }
}

async function seed(row: Note = note(), { label = false } = {}) {
  const db = await open()
  await db.put('noteVersions', version('v-new', 'Milk'))
  await db.put('notes', row)
  if (label) {
    await db.put('labels', { id: 'work', userId: null, name: 'Work', updatedAt: at })
    await db.put('noteLabels', { noteId, labelId: 'work', isRemoved: false, updatedAt: at })
  }
  return db
}

function renderAt(db: TracepadDatabase, path = '/home') {
  render(
    <MemoryRouter initialEntries={[path]}>
      <AuthProvider db={db}>
        <AppRoutes db={db} />
      </AuthProvider>
    </MemoryRouter>,
  )
}

async function openNote(db: TracepadDatabase, path = '/home') {
  renderAt(db, path)
  fireEvent.click(await screen.findByRole('button', { name: /^Shopping, Milk/ }))
  return screen.findByRole('dialog', { name: 'Note' })
}

/** Shows a closed card's Pin, Remind me and More, once the device id has loaded. */
async function hoverCard(db: TracepadDatabase) {
  renderAt(db)
  await waitFor(() => expect(screen.getByRole('button', { name: 'Take a note' })).toBeEnabled())
  fireEvent.mouseEnter(await screen.findByRole('button', { name: /^Shopping, Milk/ }))
}

function openMore(dialog: HTMLElement, item?: string) {
  fireEvent.click(within(dialog).getByRole('button', { name: 'More' }))
  if (item) fireEvent.click(within(dialog).getByRole('menuitem', { name: item }))
}

const style = (element: Element) => getComputedStyle(element)

function rootPx(): number {
  return Number.parseFloat(style(document.documentElement).fontSize) || 16
}

function expectFontPx(element: Element, px: number) {
  expect(Number.parseFloat(style(element).fontSize)).toBeCloseTo((rootPx() / 16) * px, 2)
}

/** Keep's pop-up look: raised surface, 4px corners, the second shadow. */
function expectPanelLook(panel: Element) {
  const s = style(panel)
  expect(s.backgroundColor).toBe(LIGHT.raised)
  expect(s.borderRadius).toBe('4px')
  expect(s.boxShadow).toBe(LIGHT.shadow2)
}

function expectMenuItem(item: Element) {
  const s = style(item)
  expectFontPx(item, 14)
  expect(s.fontWeight).toBe('400')
  expect(s.color).toBe(LIGHT.text)
  expect(s.minHeight).toBe('32px')
}

function expectIcon(element: Element | null, px: number) {
  expect(element).not.toBeNull()
  expect(style(element as Element).width).toBe(`${px}px`)
  expect(style(element as Element).height).toBe(`${px}px`)
}

describe('menus', () => {
  it("draws More as Keep's word-only menu: 14px items at least 32px tall in a 180px panel", async () => {
    const dialog = await openNote(await seed())
    openMore(dialog)
    const menu = within(dialog).getByRole('menu', { name: 'More' })
    expectPanelLook(menu)
    expect(style(menu).padding).toBe('6px 0px')
    expect(style(menu).minWidth).toBe('180px')
    const items = within(menu).getAllByRole('menuitem')
    expect(items.map((item) => item.textContent)).toEqual([
      'Remind me',
      'Archive',
      'Change labels',
      'Colors',
      'Show checkboxes',
      'Version history',
      'Delete note',
    ])
    for (const item of items) {
      expectMenuItem(item)
      expect(style(item).padding).toBe('5px 16px 5px 17px')
      expect(item.querySelector('svg')).toBeNull()
    }
  })

  it("draws the card's More the same way", async () => {
    await hoverCard(await seed())
    fireEvent.click(await screen.findByRole('button', { name: 'More' }))
    const menu = screen.getByRole('menu', { name: 'More' })
    expectPanelLook(menu)
    expect(style(menu).minWidth).toBe('180px')
    for (const item of within(menu).getAllByRole('menuitem')) {
      expectMenuItem(item)
      expect(style(item).padding).toBe('5px 16px 5px 17px')
    }
  })

  it('gives the Settings and Sort menus the same panel and item sizes', () => {
    vi.stubGlobal('matchMedia', () => ({
      matches: false,
      media: '(prefers-color-scheme: dark)',
      addEventListener: () => {},
      removeEventListener: () => {},
    }))
    render(
      <>
        <SettingsMenu />
        <SortMenu sort="edited" onSort={() => undefined} />
      </>,
    )
    fireEvent.click(screen.getByRole('button', { name: 'Settings' }))
    const settings = screen.getByRole('menu')
    expectPanelLook(settings)
    expect(style(settings).padding).toBe('6px 0px')
    expect(style(settings).minWidth).toBe('180px')
    for (const item of within(settings).getAllByRole('menuitemradio')) expectMenuItem(item)
    fireEvent.keyDown(document, { key: 'Escape' })
    fireEvent.click(screen.getByRole('button', { name: 'Sort' }))
    const sort = screen.getByRole('menu', { name: 'Sort' })
    expectPanelLook(sort)
    expect(style(sort).minWidth).toBe('180px')
    for (const item of within(sort).getAllByRole('menuitemradio')) expectMenuItem(item)
    vi.unstubAllGlobals()
  })
})

describe('label picker', () => {
  it('is 225px with a 13px field, a search icon, 32px rows and an 18px checkbox', async () => {
    const dialog = await openNote(await seed(note(), { label: true }))
    openMore(dialog, 'Change labels')
    const panel = within(dialog).getByRole('group', { name: 'Label note' })
    expectPanelLook(panel)
    expect(style(panel).width).toBe('225px')
    const heading = within(panel).getByText('Label note')
    expectFontPx(heading, 14)
    expect(style(heading).fontWeight).toBe('500')
    expect(style(heading).padding).toBe('12px 12px 0px')
    const field = within(panel).getByLabelText('Enter label name')
    expectFontPx(field, 13)
    expect(style(field).borderTopStyle).toBe('none')
    expect(style(field).borderBottomStyle).toBe('none')
    expect(style(field).padding).toBe('8px 12px')
    const search = field.parentElement as HTMLElement
    expect(style(search).borderBottom).toBe(`1px solid ${LIGHT.border}`)
    expectIcon(search.querySelector('svg.icon'), 16)
    const box = within(panel).getByRole('checkbox', { name: 'Work' })
    const row = box.closest('label') as HTMLElement
    expect(style(row).height).toBe('32px')
    expect(style(row).paddingLeft).toBe('12px')
    expect(style(row).gap).toBe('12px')
    expectFontPx(row, 13)
    expect(style(box).width).toBe('18px')
    expect(style(box).height).toBe('18px')
    expect(style(box).marginLeft).toBe('0px')
  })

  it('draws Create "<name>" under a 1px line with a plus icon at 13px', async () => {
    const dialog = await openNote(await seed())
    openMore(dialog, 'Change labels')
    fireEvent.change(within(dialog).getByLabelText('Enter label name'), { target: { value: 'Home' } })
    const create = within(dialog).getByRole('button', { name: 'Create "Home"' })
    expect(style(create).borderTop).toBe(`1px solid ${LIGHT.border}`)
    expectFontPx(create, 13)
    expect(style(create).color).toBe(LIGHT.text)
    expect(create.querySelector('svg.icon')).not.toBeNull()
  })
})

describe('color picker', () => {
  it('draws one row of 32px circles 4px apart, with an amber border and a 16px check on the chosen one', async () => {
    const dialog = await openNote(await seed(note({ color: '#aecbfa' })))
    openMore(dialog, 'Colors')
    const panel = within(dialog).getByRole('group', { name: 'Colors' })
    expectPanelLook(panel)
    expect(style(panel).padding).toBe('8px')
    const row = panel.querySelector('.color-choices') as HTMLElement
    expect(style(row).gap).toBe('4px')
    // Task 37.12: one row while it fits, a second line on a screen too narrow for it.
    expect(style(row).flexWrap).toBe('wrap')
    expect(style(panel).width).toBe('max-content')
    const swatches = within(panel).getAllByRole('button')
    expect(swatches.map((swatch) => swatch.getAttribute('aria-label'))).toEqual([
      'Default color',
      'Red color',
      'Yellow color',
      'Green color',
      'Blue color',
      'Gray color',
    ])
    expect(swatches.map((swatch) => swatch.getAttribute('title'))).toEqual([
      'Default',
      'Red',
      'Yellow',
      'Green',
      'Blue',
      'Gray',
    ])
    for (const swatch of swatches) {
      expect(style(swatch).width).toBe('32px')
      expect(style(swatch).height).toBe('32px')
      expect(style(swatch).borderRadius).toBe('50%')
      expect(style(swatch).borderTopWidth).toBe('2px')
    }
    const blue = within(panel).getByRole('button', { name: 'Blue color' })
    expect(blue).toHaveAttribute('aria-pressed', 'true')
    expect(style(blue).borderTopColor).toBe(LIGHT.accent)
    expectIcon(blue.querySelector('svg.icon'), 16)
    const red = within(panel).getByRole('button', { name: 'Red color' })
    expect(style(red).borderTopColor).toBe(LIGHT.border)
    expect(red.querySelector('svg')).toBeNull()
    // The default swatch shows the no-color mark.
    const plain = within(panel).getByRole('button', { name: 'Default color' })
    expectIcon(plain.querySelector('svg.icon'), 16)
    expect(plain.querySelector('path')?.getAttribute('d')).not.toBe(blue.querySelector('path')?.getAttribute('d'))
  })

  it('fills swatches with the dark shades in dark', async () => {
    setTestTheme('dark')
    const dialog = await openNote(await seed())
    openMore(dialog, 'Colors')
    expect(within(dialog).getByRole('button', { name: 'Blue color' }).style.backgroundColor).toBe('rgb(30, 58, 95)')
    const plain = within(dialog).getByRole('button', { name: 'Default color' })
    expect(plain).toHaveAttribute('aria-pressed', 'true')
    // --tp-accent is the same amber in dark.
    expect(style(plain).borderTopColor).toBe(LIGHT.accent)
  })
})

describe('reminder panel', () => {
  it('has a 14px/500 heading, a 36px underlined field and an amber-text Save', async () => {
    const dialog = await openNote(await seed())
    openMore(dialog, 'Remind me')
    const form = await within(dialog).findByRole('group', { name: 'Reminder' })
    const panel = form.closest('.note-more-panel') as HTMLElement
    expectPanelLook(panel)
    expect(style(panel).width).toBe('225px')
    const heading = within(form).getByText('Remind me')
    expectFontPx(heading, 14)
    expect(style(heading).fontWeight).toBe('500')
    const input = within(form).getByLabelText('Date and time')
    expect(style(input).height).toBe('36px')
    expect(style(input).borderTopStyle).toBe('none')
    expect(style(input).borderBottom).toBe(`1px solid ${LIGHT.border}`)
    expectFontPx(input, 14)
    const save = within(form).getByRole('button', { name: 'Save' })
    expectFontPx(save, 14)
    expect(style(save).fontWeight).toBe('500')
    expect(style(save).color).toBe(LIGHT.accentText)
  })

  it("styles the card's own reminder pop-up the same way", async () => {
    await hoverCard(await seed())
    fireEvent.click(await screen.findByRole('button', { name: 'Remind me' }))
    const form = await screen.findByRole('group', { name: 'Reminder' })
    expectPanelLook(form)
    expect(style(form).width).toBe('225px')
    expect(style(within(form).getByLabelText('Date and time')).height).toBe('36px')
    expect(style(within(form).getByRole('button', { name: 'Save' })).color).toBe(LIGHT.accentText)
  })
})

describe('Edit labels', () => {
  it('has a 16px title, 44px rows, 18px icons in 32px circles and Done over a line', async () => {
    const db = await seed(note(), { label: true })
    renderAt(db)
    fireEvent.click(await screen.findByRole('button', { name: 'Edit labels' }))
    const dialog = await screen.findByRole('dialog', { name: 'Edit labels' })
    expect(style(dialog).width).toBe('300px')
    const title = within(dialog).getByRole('heading', { name: 'Edit labels' })
    expectFontPx(title, 16)
    expect(style(title).fontWeight).toBe('500')
    expect(style(title).padding).toBe('16px 16px 8px')
    const create = within(dialog).getByLabelText('Create new label')
    const createRow = create.closest('form') as HTMLElement
    expect(style(createRow).height).toBe('44px')
    expectFontPx(create, 14)
    expect(style(create).fontWeight).toBe('500')
    const row = (await within(dialog).findByRole('button', { name: 'Work' })).closest('li') as HTMLElement
    expect(style(row).height).toBe('44px')
    const lead = row.querySelector('.edit-label-lead') as HTMLElement
    expect(style(lead).width).toBe('32px')
    expectIcon(lead.querySelector('svg.icon'), 18)
    const name = within(row).getByRole('button', { name: 'Work' })
    expectFontPx(name, 14)
    expect(style(name).fontWeight).toBe('500')
    expect(style(name).borderTopStyle).toBe('none')
    const trail = name.querySelector('.edit-label-trail') as HTMLElement
    expect(style(trail).width).toBe('32px')
    expectIcon(trail.querySelector('svg.icon'), 18)
    // Hidden until hover or focus, so it has no computed name yet.
    const remove = row.querySelector('button.edit-label-delete') as HTMLElement
    expect(remove).toHaveAttribute('aria-label', 'Delete Work')
    expect(style(remove).visibility).toBe('hidden')
    name.focus()
    expect(style(remove).visibility).toBe('visible')
    expect(style(lead).visibility).toBe('hidden')
    name.blur()
    expect(style(remove).width).toBe('32px')
    expect(style(remove).height).toBe('32px')
    expect(style(remove).borderRadius).toBe('50%')
    expectIcon(remove.querySelector('svg.icon'), 18)
    fireEvent.change(create, { target: { value: 'Home' } })
    for (const label of ['Save', 'Cancel']) {
      const button = within(dialog).getByRole('button', { name: label })
      expect(style(button).width).toBe('32px')
      expectIcon(button.querySelector('svg.icon'), 18)
    }
    const done = within(dialog).getByRole('button', { name: 'Done' })
    expectFontPx(done, 14)
    expect(style(done).fontWeight).toBe('500')
    expect(style(done).padding).toBe('8px 24px')
    expect(style(done).color).toBe(LIGHT.text)
    expect(style(done.parentElement as Element).borderTop).toBe(`1px solid ${LIGHT.border}`)
  })

  it('underlines the rename field only while it is focused', async () => {
    renderAt(await seed(note(), { label: true }))
    fireEvent.click(await screen.findByRole('button', { name: 'Edit labels' }))
    const dialog = await screen.findByRole('dialog', { name: 'Edit labels' })
    fireEvent.click(await within(dialog).findByRole('button', { name: 'Work' }))
    const rename = within(dialog).getByLabelText('Rename Work')
    await waitFor(() => expect(rename).toHaveFocus())
    expect(style(rename).borderBottom).toBe(`1px solid ${LIGHT.border}`)
    expect(style(rename).borderTopStyle).toBe('none')
  })
})

describe('confirm dialogs', () => {
  it('draws Delete forever with a 16px/500 title, a 14px secondary body, and the action in the error color', async () => {
    const dialog = await openNote(await seed(note({ trashedAt: new Date().toISOString() })), '/trash')
    fireEvent.click(within(dialog).getByRole('button', { name: 'Delete forever' }))
    const confirm = await screen.findByRole('dialog', { name: 'Delete forever?' })
    const s = style(confirm)
    expect(s.backgroundColor).toBe(LIGHT.raised)
    expect(s.borderRadius).toBe('8px')
    expect(s.boxShadow).toBe(LIGHT.shadow2)
    expect(s.padding).toBe('24px')
    expect(style(confirm.parentElement as Element).backgroundColor).toBe(LIGHT.scrim)
    const title = within(confirm).getByRole('heading', { name: 'Delete forever?' })
    expectFontPx(title, 16)
    expect(style(title).fontWeight).toBe('500')
    const body = within(confirm).getByText('This note will be removed.')
    expectFontPx(body, 14)
    expect(Number.parseFloat(style(body).lineHeight)).toBeCloseTo(20, 2)
    expect(style(body).color).toBe(LIGHT.textSecondary)
    expect(style(body).marginTop).toBe('12px')
    const actions = body.nextElementSibling as HTMLElement
    expect(style(actions).marginTop).toBe('24px')
    expect(style(actions).gap).toBe('8px')
    expect(style(actions).justifyContent).toBe('flex-end')
    const cancel = within(confirm).getByRole('button', { name: 'Cancel' })
    const action = within(confirm).getByRole('button', { name: 'Delete forever' })
    expect(style(cancel).color).toBe(LIGHT.text)
    expect(style(action).color).toBe(LIGHT.error)
    for (const button of [cancel, action]) {
      expectFontPx(button, 14)
      expect(style(button).fontWeight).toBe('500')
      expect(style(button).height).toBe('36px')
      expect(style(button).padding).toBe('0px 16px')
    }
  })

  it('draws a non-deleting action, such as Log out anyway, in the accent text color', () => {
    render(
      <ConfirmDialog
        title="3 changes haven't synced"
        body="Logging out now removes them from this device for good."
        confirmLabel="Log out anyway"
        onConfirm={() => undefined}
        onCancel={() => undefined}
      />,
    )
    expect(style(screen.getByRole('button', { name: 'Log out anyway' })).color).toBe(LIGHT.accentText)
  })
})

describe('snackbars', () => {
  it('puts the Undo snackbar 24px from the bottom-left, with Undo in the amber action color', () => {
    render(<UndoSnackbar onUndo={() => undefined} />)
    const bar = screen.getByRole('status')
    const s = style(bar)
    expect(s.position).toBe('fixed')
    expect(s.left).toBe('24px')
    expect(s.bottom).toBe('24px')
    expect(s.transform === '' || s.transform === 'none').toBe(true)
    expect(s.minWidth).toBe('344px')
    expect(s.maxWidth).toBe('672px')
    expect(s.minHeight).toBe('48px')
    expect(s.padding).toBe('6px 8px 6px 16px')
    expect(s.borderRadius).toBe('4px')
    expect(s.boxShadow).toBe(LIGHT.shadow2)
    expect(s.backgroundColor).toBe(LIGHT.snackbarBg)
    const text = within(bar).getByText('Note moved to trash')
    expectFontPx(text, 14)
    expect(style(text).color).toBe(LIGHT.snackbarText)
    const undo = within(bar).getByRole('button', { name: 'Undo' })
    expectFontPx(undo, 14)
    expect(style(undo).fontWeight).toBe('500')
    expect(style(undo).color).toBe(LIGHT.snackbarAction)
    expect(style(undo).padding).toBe('0px 8px')
    expect(style(undo).height).toBe('36px')
    expect(within(bar).getAllByRole('button')).toHaveLength(1)
  })

  it('shows the snackbar after More, Delete note', async () => {
    const dialog = await openNote(await seed())
    openMore(dialog, 'Delete note')
    const bar = await screen.findByRole('status')
    expect(bar).toHaveTextContent('Note moved to trash')
    expect(style(bar).left).toBe('24px')
  })

  it('gives "Update ready, reload" the same look and place', () => {
    const listeners = new Set<() => void>()
    let installing: UpdateWorker | null = null
    const registration: UpdateRegistration = {
      waiting: null,
      get installing() {
        return installing
      },
      addEventListener: (_type, listener) => listeners.add(listener),
      removeEventListener: (_type, listener) => listeners.delete(listener),
    }
    render(<ServiceWorkerUpdate registration={registration} hasController={() => true} onReload={() => undefined} />)
    const workerListeners = new Set<() => void>()
    const worker: UpdateWorker = {
      state: 'installing',
      addEventListener: (_type, listener) => workerListeners.add(listener),
      removeEventListener: (_type, listener) => workerListeners.delete(listener),
    }
    act(() => {
      installing = worker
      listeners.forEach((listener) => listener())
      ;(worker as { state: string }).state = 'installed'
      workerListeners.forEach((listener) => listener())
    })
    const button = screen.getByRole('button', { name: 'Update ready, reload' })
    const box = button.parentElement as HTMLElement
    const s = style(box)
    expect(s.position).toBe('fixed')
    expect(s.left).toBe('24px')
    expect(s.bottom).toBe('24px')
    expect(s.minWidth).toBe('344px')
    expect(s.maxWidth).toBe('672px')
    expect(s.minHeight).toBe('48px')
    expect(s.backgroundColor).toBe(LIGHT.snackbarBg)
    expect(s.boxShadow).toBe(LIGHT.shadow2)
    expectFontPx(button, 14)
    expect(style(button).fontWeight).toBe('500')
    expect(style(button).color).toBe(LIGHT.snackbarAction)
  })
})

describe('pages', () => {
  function pinnedEvent(): HistoryEvent {
    return { id: 'e-pin', noteId, deviceId: 'device-1', type: 'pinned', payload: null, occurredAt: at }
  }

  it('sizes the history title, timeline rows and compare panes', async () => {
    const db = await open()
    await db.put('noteVersions', version('v-old', 'alpha', null, '2026-11-24T09:00:00.000Z'))
    await db.put('noteVersions', version('v-new', 'beta', 'v-old'))
    await db.put('historyEvents', pinnedEvent())
    await db.put('notes', note())
    renderAt(db, `/history/${noteId}`)
    const list = await screen.findByRole('list', { name: 'History' })
    const title = document.querySelector('.history-title') as HTMLElement
    expectFontPx(title, 22)
    expect(style(title).fontWeight).toBe('400')
    const event = list.querySelector('.history-event') as HTMLElement
    expectFontPx(event, 14)
    const meta = list.querySelector('.history-meta') as HTMLElement
    expectFontPx(meta, 14)
    for (const part of [...list.querySelectorAll('.history-when, .history-device')]) {
      expectFontPx(part, 12)
      expect(style(part).color).toBe(LIGHT.textSecondary)
    }
    expect(list.querySelectorAll('.history-when')).toHaveLength(3)
    for (const box of within(list).getAllByRole('checkbox')) fireEvent.click(box)
    fireEvent.click(screen.getByRole('button', { name: 'Compare' }))
    const heading = await screen.findByRole('heading', { name: 'Compare' })
    expectFontPx(heading, 22)
    expect(style(heading).fontWeight).toBe('400')
    for (const label of ['Older version', 'Newer version']) {
      const pane = screen.getByRole('region', { name: label })
      expect(style(pane).borderTop).toBe(`1px solid ${LIGHT.border}`)
      expect(style(pane).borderRadius).toBe('8px')
    }
    expect(style(document.querySelector('.diff-added') as Element).color).toBe(LIGHT.diffAdded)
    expect(style(document.querySelector('.diff-removed') as Element).color).toBe(LIGHT.diffRemoved)
  })

  it('draws the account form card, 48px inputs, the filled pill and 12px errors', async () => {
    endSession()
    vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(true)
    renderAt(await open(), '/login')
    const form = await screen.findByRole('form', { name: 'Log in' })
    const s = style(form)
    expect(s.maxWidth).toBe('400px')
    expect(s.borderRadius).toBe('8px')
    expect(s.borderTop).toBe(`1px solid ${LIGHT.border}`)
    expect(s.backgroundColor).toBe(LIGHT.raised)
    expect(s.padding).toBe('32px 40px')
    const heading = within(form).getByRole('heading')
    expectFontPx(heading, 24)
    expect(style(heading).fontWeight).toBe('400')
    const email = within(form).getByLabelText('Email')
    expect(style(email).height).toBe('48px')
    expect(style(email).borderRadius).toBe('4px')
    expect(style(email).borderTop).toBe(`1px solid ${LIGHT.outline}`)
    expect(style(email).padding).toBe('0px 12px')
    expectFontPx(email, 16)
    email.focus()
    expect(style(email).borderTop).toBe(`2px solid ${LIGHT.focus}`)
    const submit = form.querySelector(':scope > button[type="submit"]') as HTMLElement
    expect(style(submit).height).toBe('40px')
    expect(style(submit).borderRadius).toBe('20px')
    expect(style(submit).backgroundColor).toBe(LIGHT.primary)
    expect(style(submit).color).toBe(LIGHT.onPrimary)
    expect(style(submit).padding).toBe('0px 24px')
    expectFontPx(submit, 14)
    expect(style(submit).fontWeight).toBe('500')
    fireEvent.click(submit)
    const error = await within(form).findByText(/email/i, { selector: '.auth-field-error' })
    expectFontPx(error, 12)
    expect(style(error).color).toBe(LIGHT.error)
  })
})
