import { readFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { deleteDB } from 'idb'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { MemoryRouter } from 'react-router-dom'
import { AppRoutes } from '../app/AppRoutes'
import { openTracepadDb, type TracepadDatabase } from '../data/db'
import type { Note, NoteVersion } from '../domain/types'
import { AuthProvider } from '../features/auth/AuthContext'
import { packItemWidth, TOUCH_DRAG_DELAY_MS } from '../features/board/NotePack'
import { mockScreenWidth, restoreScreenWidth } from '../test/screenWidth'
import { setTestTheme } from '../test/themeCss'
import {
  COMPARE_SIDE_BY_SIDE_MIN_PX,
  COMPARE_SIDE_BY_SIDE_QUERY,
  isTouchScreen,
  TOUCH_QUERY,
} from './breakpoints'
import { followVisualViewport } from './NoteModal'
import { fitPopup, POPUP_MARGIN_PX } from './popupPlacement'

// Task 37.12: the board, the open note, the pop-ups and touch at every width.
// jsdom doesn't apply @media rules, so the touch rules are read out of the real stylesheets and
// installed as plain rules; the narrow layout's CSS is checked in Playwright.
const here = dirname(fileURLToPath(import.meta.url))
const sheets = [
  './theme.css',
  './icons.css',
  '../app/app.css',
  '../features/editor/editor.css',
  '../features/board/board.css',
  '../features/labels/labels.css',
  './note-modal.css',
].map((path) => readFileSync(resolve(here, path), 'utf8'))

const TOUCH_MEDIA = '@media (hover: none), (pointer: coarse) {'

/** The rules inside every touch @media block, without the block around them. */
function touchRules(css: string): string {
  const out: string[] = []
  let from = css.indexOf(TOUCH_MEDIA)
  while (from !== -1) {
    const start = from + TOUCH_MEDIA.length
    let depth = 1
    let at = start
    while (depth > 0 && at < css.length) {
      if (css[at] === '{') depth += 1
      else if (css[at] === '}') depth -= 1
      at += 1
    }
    out.push(css.slice(start, at - 1))
    from = css.indexOf(TOUCH_MEDIA, at)
  }
  return out.join('\n')
}

const STYLE_ID = 'tracepad-responsive-content-css'
function installCss({ touch }: { touch: boolean }) {
  document.getElementById(STYLE_ID)?.remove()
  const style = document.createElement('style')
  style.id = STYLE_ID
  style.textContent = sheets.join('\n') + (touch ? `\n${sheets.map(touchRules).join('\n')}` : '')
  document.head.appendChild(style)
}

const opened: TracepadDatabase[] = []
const names: string[] = []
async function open() {
  const name = `tracepad-responsive-content-${crypto.randomUUID()}`
  names.push(name)
  const db = await openTracepadDb(name)
  opened.push(db)
  return db
}

beforeEach(() => {
  setTestTheme('light')
})

afterEach(async () => {
  cleanup()
  restoreScreenWidth()
  vi.restoreAllMocks()
  setTestTheme(null)
  document.getElementById(STYLE_ID)?.remove()
  opened.splice(0).forEach((db) => db.close())
  await Promise.all(names.splice(0).map((name) => deleteDB(name)))
})

const noteId = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa'
const at = '2026-11-24T10:00:00.000Z'

function note(): Note {
  return {
    id: noteId,
    userId: null,
    currentVersionId: 'v1',
    isPinned: false,
    isArchived: false,
    color: null,
    trashedAt: null,
    createdAt: at,
    updatedAt: at,
    sortPosition: null,
    serverUpdatedAt: null,
  }
}

function version(kind: 'text' | 'checklist'): NoteVersion {
  return {
    id: 'v1',
    noteId,
    parentVersionId: null,
    deviceId: 'device-1',
    kind,
    title: 'Shopping',
    body: kind === 'text' ? 'Milk' : null,
    checklistItems:
      kind === 'checklist'
        ? [
            { id: 'milk', text: 'Milk', position: 0 },
            { id: 'eggs', text: 'Eggs', position: 1 },
          ]
        : null,
    createdAt: at,
    receivedAt: null,
  }
}

async function seed(kind: 'text' | 'checklist' = 'text') {
  const db = await open()
  await db.put('noteVersions', version(kind))
  await db.put('notes', note())
  return db
}

function renderApp(db: TracepadDatabase, path = '/home') {
  render(
    <MemoryRouter initialEntries={[path]}>
      <AuthProvider db={db}>
        <AppRoutes db={db} />
      </AuthProvider>
    </MemoryRouter>,
  )
}

async function openNote(db: TracepadDatabase) {
  renderApp(db)
  fireEvent.click(await screen.findByRole('button', { name: /^Shopping/ }))
  return screen.findByRole('dialog', { name: 'Note' })
}

const px = (value: string) => Number.parseFloat(value)

describe('breakpoints', () => {
  it('names the touch query and the compare panes width in one place', () => {
    expect(TOUCH_QUERY).toBe('(hover: none), (pointer: coarse)')
    expect(COMPARE_SIDE_BY_SIDE_MIN_PX).toBe(840)
    expect(COMPARE_SIDE_BY_SIDE_QUERY).toBe('(min-width: 840px)')
    expect(isTouchScreen()).toBe(false)
    mockScreenWidth(360, { touch: true })
    expect(isTouchScreen()).toBe(true)
    mockScreenWidth(1280)
    expect(isTouchScreen()).toBe(false)
  })

  it('points each new media query in the CSS back to breakpoints.ts', () => {
    for (const css of sheets) {
      if (css.includes(TOUCH_MEDIA)) expect(css).toContain('TOUCH_QUERY in src/ui/breakpoints.ts')
    }
    const history = readFileSync(resolve(here, '../features/history/history.css'), 'utf8')
    expect(history).toContain(`@media ${COMPARE_SIDE_BY_SIDE_QUERY} {`)
    expect(history).toContain('COMPARE_SIDE_BY_SIDE_QUERY in src/ui/breakpoints.ts')
  })
})

describe('narrow grid', () => {
  it('splits the pack into two equal columns whose cards are 8px apart and fill the column', () => {
    // 360px screen: 8px of padding each side leaves a 344px column; the pack reaches 4px past it.
    const column = 360 - 16
    const { columns, itemWidth } = packItemWidth(column + 8, true)
    expect(columns).toBe(2)
    expect(itemWidth).toBe(168)
    // Each item has 4px of padding on each side.
    const left = { start: 0, end: itemWidth }
    const right = { start: itemWidth + 8, end: 2 * itemWidth + 8 }
    expect(right.start - left.end).toBe(8)
    expect(right.end).toBe(column)
  })

  it('keeps 240px cards in as many columns as fit at medium and wide', () => {
    expect(packItemWidth(784, false)).toEqual({ columns: 3, itemWidth: 240 })
    expect(packItemWidth(1536, false)).toEqual({ columns: 6, itemWidth: 240 })
    expect(packItemWidth(512, false)).toEqual({ columns: 2, itemWidth: 240 })
  })

  it('never drops below two columns: narrower packs split into two equal columns 16px apart', () => {
    // 631px with the 80px rail leaves a 503px pack: two 235px cards, each with 8px either side.
    expect(packItemWidth(503, false)).toEqual({ columns: 2, itemWidth: 235 })
    expect(packItemWidth(272, false)).toEqual({ columns: 2, itemWidth: 120 })
  })
})

describe('touch screens', () => {
  it('shows no hover actions on a card, and a tap opens the note with every action', async () => {
    mockScreenWidth(360, { touch: true })
    installCss({ touch: true })
    const db = await seed()
    renderApp(db)
    await waitFor(() => expect(screen.getByRole('button', { name: 'Take a note' })).toBeEnabled())
    const card = await screen.findByRole('button', { name: /^Shopping/ })
    fireEvent.mouseEnter(card)
    fireEvent.focus(card)
    expect(card.querySelector('.note-card-actions')).toBeNull()
    expect(within(card).queryByRole('button')).toBeNull()
    expect(getComputedStyle(card).paddingBottom).toBe('12px')

    fireEvent.click(card)
    const dialog = await screen.findByRole('dialog', { name: 'Note' })
    for (const name of ['Pin', 'More', 'Show checkboxes', 'Close']) {
      expect(within(dialog).getByRole('button', { name })).toBeInTheDocument()
    }
    fireEvent.click(within(dialog).getByRole('button', { name: 'More' }))
    for (const name of ['Remind me', 'Archive', 'Change labels', 'Colors', 'Version history', 'Delete note']) {
      expect(within(dialog).getByRole('menuitem', { name })).toBeInTheDocument()
    }
  })

  it('keeps the action row on a narrow screen with a mouse', async () => {
    mockScreenWidth(360)
    const db = await seed()
    renderApp(db)
    const card = await screen.findByRole('button', { name: /^Shopping/ })
    await waitFor(() => expect(card.querySelector('.note-card-actions.is-shown')).not.toBeNull())
    expect(within(card).getByRole('button', { name: 'Pin' })).toBeInTheDocument()
  })

  it('waits 300ms before a press can drag a card', () => {
    expect(TOUCH_DRAG_DELAY_MS).toBe(300)
  })

  it('gives every icon button in the open note and the checklist a 40px target', async () => {
    mockScreenWidth(360, { touch: true })
    installCss({ touch: true })
    const dialog = await openNote(await seed('checklist'))
    for (const name of ['Move Milk up', 'Move Milk down', 'Remove Milk', 'Add item', 'Pin', 'More', 'Hide checkboxes']) {
      expect(within(dialog).getByRole('button', { name })).toHaveClass('icon-button')
    }
    const controls = Array.from(dialog.querySelectorAll<HTMLElement>('button.icon-button'))
    expect(controls.length).toBeGreaterThanOrEqual(9)
    for (const control of controls) {
      const style = getComputedStyle(control)
      expect(px(style.width), control.getAttribute('aria-label') ?? '').toBeGreaterThanOrEqual(40)
      expect(px(style.height), control.getAttribute('aria-label') ?? '').toBeGreaterThanOrEqual(40)
    }
  })

  it('shows the checklist arrows and remove on the focused item', async () => {
    mockScreenWidth(360, { touch: true })
    installCss({ touch: true })
    const dialog = await openNote(await seed('checklist'))
    const remove = within(dialog).getByRole('button', { name: 'Remove Eggs' })
    expect(getComputedStyle(remove).opacity).toBe('0')
    act(() => within(dialog).getByRole('textbox', { name: 'Item Eggs' }).focus())
    expect(getComputedStyle(remove).opacity).toBe('1')
    expect(getComputedStyle(within(dialog).getByRole('button', { name: 'Remove Milk' })).opacity).toBe('0')
  })
})

describe('the open note on a narrow screen', () => {
  it('fills the screen at narrow and stays the centered card at medium and wide', async () => {
    const screenWidth = mockScreenWidth(360)
    const db = await seed()
    const dialog = await openNote(db)
    expect(dialog).toHaveClass('note-modal-full')
    expect(screen.getByTestId('note-modal-backdrop')).toHaveClass('note-modal-backdrop-full')

    screenWidth.resize(768)
    expect(dialog).not.toHaveClass('note-modal-full')
    expect(screen.getByTestId('note-modal-backdrop')).not.toHaveClass('note-modal-backdrop-full')
    screenWidth.resize(1280)
    expect(dialog).not.toHaveClass('note-modal-full')
    screenWidth.resize(360)
    expect(dialog).toHaveClass('note-modal-full')
  })

  it('keeps Edit labels a small dialog at narrow', async () => {
    mockScreenWidth(360)
    const db = await seed()
    renderApp(db)
    fireEvent.click(await screen.findByRole('button', { name: 'Edit labels', hidden: true }))
    const dialog = await screen.findByRole('dialog', { name: 'Edit labels' })
    expect(dialog).not.toHaveClass('note-modal-full')
  })

  it('sizes the panel to the visual viewport once per frame, so the toolbar sits above a keyboard', () => {
    const viewport = Object.assign(new EventTarget(), { height: 740, offsetTop: 0, width: 360, offsetLeft: 0 })
    vi.stubGlobal('visualViewport', viewport)
    const frames: FrameRequestCallback[] = []
    vi.stubGlobal('requestAnimationFrame', (callback: FrameRequestCallback) => frames.push(callback))
    vi.stubGlobal('cancelAnimationFrame', () => undefined)
    const panel = document.createElement('div')
    const stop = followVisualViewport(panel)

    viewport.height = 400
    viewport.dispatchEvent(new Event('resize'))
    viewport.dispatchEvent(new Event('resize'))
    expect(panel.style.height).toBe('')
    expect(frames).toHaveLength(1)
    frames.shift()!(0)
    expect(panel.style.height).toBe('400px')

    viewport.offsetTop = 120
    viewport.dispatchEvent(new Event('scroll'))
    frames.shift()!(0)
    expect(panel.style.transform).toBe('translateY(120px)')

    stop()
    expect(panel.style.height).toBe('')
    expect(panel.style.transform).toBe('')
  })
})

describe('pop-ups stay on screen', () => {
  function rect(top: number, left: number, width: number, height: number): DOMRect {
    return { top, left, width, height, bottom: top + height, right: left + width, x: left, y: top, toJSON: () => ({}) }
  }

  it('flips a menu above its button when there is no room below', () => {
    vi.stubGlobal('visualViewport', undefined)
    vi.spyOn(window, 'innerHeight', 'get').mockReturnValue(740)
    vi.spyOn(document.documentElement, 'clientWidth', 'get').mockReturnValue(360)
    const anchor = document.createElement('button')
    const popup = document.createElement('div')
    anchor.getBoundingClientRect = () => rect(660, 100, 40, 40)
    popup.getBoundingClientRect = () => rect(704, 100, 180, 200)
    fitPopup(popup, anchor)
    expect(popup.style.bottom).toBe('auto')
    expect(popup.style.top).toBe(`${660 - 4 - 200}px`)
    expect(popup.style.maxHeight).toBe('')
  })

  it('scrolls a menu taller than either side, on the side with more room', () => {
    vi.stubGlobal('visualViewport', undefined)
    vi.spyOn(window, 'innerHeight', 'get').mockReturnValue(740)
    vi.spyOn(document.documentElement, 'clientWidth', 'get').mockReturnValue(360)
    const anchor = document.createElement('button')
    const popup = document.createElement('div')
    anchor.getBoundingClientRect = () => rect(500, 100, 40, 40)
    popup.getBoundingClientRect = () => rect(544, 100, 180, 600)
    fitPopup(popup, anchor)
    const above = 500 - 4 - POPUP_MARGIN_PX
    expect(popup.style.maxHeight).toBe(`${above}px`)
    expect(popup.style.overflowY).toBe('auto')
    expect(popup.style.top).toBe(`${500 - 4 - above}px`)
  })

  it('slides a menu back inside the left and right edges, 8px in', () => {
    vi.stubGlobal('visualViewport', undefined)
    vi.spyOn(window, 'innerHeight', 'get').mockReturnValue(740)
    vi.spyOn(document.documentElement, 'clientWidth', 'get').mockReturnValue(360)
    const anchor = document.createElement('button')
    const popup = document.createElement('div')
    anchor.getBoundingClientRect = () => rect(100, 300, 40, 40)
    popup.getBoundingClientRect = () => rect(144, 300, 225, 200)
    fitPopup(popup, anchor)
    expect(popup.style.translate).toBe(`${360 - 8 - 525}px`)
    expect(popup.style.top).toBe('')

    popup.getBoundingClientRect = () => rect(144, -20, 225, 200)
    fitPopup(popup, anchor)
    expect(popup.style.translate).toBe('28px')
  })

  it('leaves a menu that already fits where its CSS put it', () => {
    vi.stubGlobal('visualViewport', undefined)
    vi.spyOn(window, 'innerHeight', 'get').mockReturnValue(740)
    vi.spyOn(document.documentElement, 'clientWidth', 'get').mockReturnValue(360)
    const anchor = document.createElement('button')
    const popup = document.createElement('div')
    anchor.getBoundingClientRect = () => rect(100, 100, 40, 40)
    popup.getBoundingClientRect = () => rect(144, 100, 180, 200)
    fitPopup(popup, anchor)
    expect(popup.getAttribute('style') ?? '').toBe('')
  })
})
