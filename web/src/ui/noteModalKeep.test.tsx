import { readFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { deleteDB } from 'idb'
import { afterEach, describe, expect, it } from 'vitest'
import { MemoryRouter } from 'react-router-dom'
import { AppRoutes } from '../app/AppRoutes'
import { openTracepadDb, type TracepadDatabase } from '../data/db'
import type { ChecklistItem, Note, NoteVersion } from '../domain/types'
import { setTestTheme } from '../test/themeCss'

// Task 37.9: Keep's open note. These read the real stylesheets, so the sizes come from the CSS.
const here = dirname(fileURLToPath(import.meta.url))
const sheets = [
  './theme.css',
  './icons.css',
  '../features/editor/editor.css',
  '../features/board/board.css',
  '../features/labels/labels.css',
  '../features/reminders/reminders.css',
  './note-modal.css',
].map((path) => readFileSync(resolve(here, path), 'utf8'))

const STYLE_ID = 'tracepad-note-modal-keep-css'

function installCss() {
  document.getElementById(STYLE_ID)?.remove()
  const style = document.createElement('style')
  style.id = STYLE_ID
  style.textContent = sheets.join('\n')
  document.head.appendChild(style)
}

const opened: TracepadDatabase[] = []
const names: string[] = []

async function open() {
  const name = `tracepad-note-modal-keep-${crypto.randomUUID()}`
  names.push(name)
  const db = await openTracepadDb(name)
  opened.push(db)
  return db
}

afterEach(async () => {
  cleanup()
  setTestTheme(null)
  document.getElementById(STYLE_ID)?.remove()
  opened.splice(0).forEach((db) => db.close())
  await Promise.all(names.splice(0).map((name) => deleteDB(name)))
})

const noteId = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa'

function todayAt(hours: number, minutes: number): string {
  const date = new Date()
  date.setHours(hours, minutes, 0, 0)
  return date.toISOString()
}

function note(overrides: Partial<Note> = {}): Note {
  const updatedAt = todayAt(15, 4)
  return {
    id: noteId,
    userId: null,
    currentVersionId: `${noteId}-v`,
    isPinned: false,
    isArchived: false,
    color: null,
    trashedAt: null,
    createdAt: updatedAt,
    updatedAt,
    sortPosition: null,
    serverUpdatedAt: null,
    ...overrides,
  }
}

function version(row: Note, items: ChecklistItem[] | null = null): NoteVersion {
  return {
    id: row.currentVersionId ?? `${row.id}-v`,
    noteId: row.id,
    parentVersionId: null,
    deviceId: 'device-1',
    kind: items ? 'checklist' : 'text',
    title: 'Shopping',
    body: items ? null : 'Milk',
    checklistItems: items,
    createdAt: row.updatedAt,
    receivedAt: null,
  }
}

async function openNote(row: Note, { label = false, items = null as ChecklistItem[] | null } = {}) {
  const db = await open()
  await db.put('noteVersions', version(row, items))
  await db.put('notes', row)
  if (label) {
    await db.put('labels', { id: 'work', userId: null, name: 'Work', updatedAt: row.updatedAt })
    await db.put('noteLabels', { noteId, labelId: 'work', isRemoved: false, updatedAt: row.updatedAt })
  }
  installCss()
  render(
    <MemoryRouter>
      <AppRoutes db={db} />
    </MemoryRouter>,
  )
  await waitFor(() => expect(screen.getByRole('button', { name: 'Take a note' })).toBeEnabled())
  fireEvent.click(await screen.findByRole('button', { name: /^Shopping/ }))
  return { db, dialog: await screen.findByRole('dialog', { name: 'Note' }) }
}

function rootPx(): number {
  return Number.parseFloat(getComputedStyle(document.documentElement).fontSize) || 16
}

function px(value: string): number {
  return Number.parseFloat(value)
}

function expectFontRem(element: Element, rem: number) {
  expect(px(getComputedStyle(element).fontSize)).toBeCloseTo(rootPx() * rem, 2)
}

function expectIconButton(button: Element, size: number, icon: number) {
  const style = getComputedStyle(button)
  expect(style.width).toBe(`${size}px`)
  expect(style.height).toBe(`${size}px`)
  expect(style.borderRadius).toBe('50%')
  const svg = button.querySelector('svg.icon')
  expect(svg).not.toBeNull()
  expect(getComputedStyle(svg as Element).width).toBe(`${icon}px`)
  expect(getComputedStyle(svg as Element).height).toBe(`${icon}px`)
}

function toolbar(dialog: HTMLElement): HTMLElement {
  return dialog.querySelector(':scope > .note-modal-actions') as HTMLElement
}

describe("Keep's open-note modal", () => {
  it('sizes the title, body, pin, chips, edited date, toolbar and Close', async () => {
    const { dialog } = await openNote(note(), { label: true })
    const title = within(dialog).getByLabelText('Title')
    const body = within(dialog).getByLabelText('Body')

    const titleStyle = getComputedStyle(title)
    expectFontRem(title, 1.375)
    expect(titleStyle.fontWeight).toBe('400')
    expect(px(titleStyle.lineHeight)).toBeCloseTo(28, 2)
    expect(titleStyle.padding).toBe('16px 16px 12px')
    expect(title).toHaveAttribute('placeholder', 'Title')

    const bodyStyle = getComputedStyle(body)
    expectFontRem(body, 1)
    expect(bodyStyle.fontWeight).toBe('400')
    expect(px(bodyStyle.lineHeight)).toBeCloseTo(24, 2)
    // 0.00625em of 16px.
    expect(px(bodyStyle.letterSpacing)).toBeCloseTo(0.1, 3)
    expect(bodyStyle.padding).toBe('4px 16px 12px')
    expect(body).toHaveAttribute('placeholder', 'Note')

    const pin = within(dialog).getByRole('button', { name: 'Pin' })
    expectIconButton(pin, 40, 24)
    expect(getComputedStyle(pin).marginRight).toBe('8px')

    const chip = await within(dialog).findByText('Work')
    const chipStyle = getComputedStyle(chip)
    expectFontRem(chip, 0.75)
    expect(chipStyle.fontWeight).toBe('500')
    expect(chipStyle.height).toBe('24px')
    expect(chipStyle.borderRadius).toBe('12px')
    expect(chipStyle.padding).toBe('0px 10px')
    // --tp-chip-bg in light.
    expect(chipStyle.backgroundColor).toBe('rgba(20, 33, 61, 0.08)')
    expect(getComputedStyle(chip.parentElement as Element).gap).toBe('6px')
    const contentEnd = chip.closest('.note-content-end') as Element
    expect(getComputedStyle(contentEnd).paddingLeft).toBe('16px')
    expect(getComputedStyle(contentEnd).paddingRight).toBe('16px')

    const edited = within(dialog).getByText('Edited 3:04 PM')
    expectFontRem(edited, 0.75)
    // --tp-text-secondary in light.
    expect(getComputedStyle(edited).color).toBe('rgb(90, 100, 120)')
    expect(getComputedStyle(edited).textAlign).toBe('right')

    const bar = toolbar(dialog)
    const barStyle = getComputedStyle(bar)
    expect(barStyle.height).toBe('48px')
    expect(barStyle.padding).toBe('0px 8px 4px')
    expect(barStyle.gap).toBe('8px')
    expectIconButton(within(bar).getByRole('button', { name: 'More' }), 34, 18)
    const toggle = within(dialog.querySelector(':scope > .editor-actions') as HTMLElement).getByRole('button', {
      name: 'Show checkboxes',
    })
    expectIconButton(toggle, 34, 18)

    const close = within(bar).getByRole('button', { name: 'Close' })
    expect(close).toHaveTextContent('Close')
    expect(close.querySelector('svg')).toBeNull()
    const closeStyle = getComputedStyle(close)
    expectFontRem(close, 0.875)
    expect(closeStyle.fontWeight).toBe('500')
    expect(closeStyle.height).toBe('36px')
    expect(closeStyle.padding).toBe('0px 24px')
    expect(closeStyle.borderRadius).toBe('4px')
    // 0.0178em of 14px.
    expect(px(closeStyle.letterSpacing)).toBeCloseTo(0.2492, 3)
    expect([...bar.querySelectorAll(':scope > button, :scope > .note-more > button')].map((b) => b.getAttribute('aria-label') ?? b.textContent)).toEqual(['More', 'Close'])
  })

  it('shows the edited date on its own line, right-aligned, when there are no chips', async () => {
    const { dialog } = await openNote(note())
    const edited = within(dialog).getByText('Edited 3:04 PM')
    expect(edited.closest('.note-content-end')?.querySelectorAll('.note-open-chip')).toHaveLength(0)
    expect(getComputedStyle(edited).marginLeft).toBe('auto')
  })

  it('sizes checklist rows, and shows the arrows and remove button only on hover or focus', async () => {
    const items: ChecklistItem[] = [
      { id: 'i1', text: 'Milk', position: 0 },
      { id: 'i2', text: 'Bread', position: 1 },
    ]
    const { dialog } = await openNote(note(), { items })
    const box = within(dialog).getByRole('checkbox', { name: 'Tick Milk' })
    const row = box.closest('.checklist-item') as HTMLElement
    expect(getComputedStyle(row).minHeight).toBe('32px')
    expect(getComputedStyle(box).width).toBe('18px')
    expect(getComputedStyle(box).height).toBe('18px')
    expect(getComputedStyle(box).marginLeft).toBe('12px')
    const text = within(dialog).getByLabelText('Item Milk')
    expect(getComputedStyle(text).marginLeft).toBe('12px')
    expectFontRem(text, 1)
    expect(px(getComputedStyle(text).lineHeight)).toBeCloseTo(24, 2)
    const remove = within(row).getByRole('button', { name: 'Remove Milk' })
    expectIconButton(remove, 28, 18)
    expect(getComputedStyle(remove).opacity).toBe('0')
    remove.focus()
    expect(getComputedStyle(remove).opacity).toBe('1')
  })

  it('strikes ticked items through in the secondary text color', async () => {
    const items: ChecklistItem[] = [{ id: 'i1', text: 'Milk', position: 0 }]
    const { dialog } = await openNote(note(), { items })
    fireEvent.click(within(dialog).getByRole('checkbox', { name: 'Tick Milk' }))
    const text = within(dialog).getByLabelText('Item Milk')
    await waitFor(() => expect(text).toHaveClass('is-ticked'))
    expect(getComputedStyle(text).textDecoration).toContain('line-through')
    expect(getComputedStyle(text).color).toBe('rgb(90, 100, 120)')
  })

  it('in dark, raises a default note on --tp-surface-raised with a hairline, and draws Blue as #1E3A5F', async () => {
    setTestTheme('dark')
    const plain = await openNote(note())
    expect(plain.dialog.style.backgroundColor).toBe('var(--tp-surface-raised)')
    expect(plain.dialog).toHaveClass('note-modal-default')
    expect(getComputedStyle(plain.dialog).borderTopWidth).toBe('1px')
    expect(getComputedStyle(plain.dialog).borderTopStyle).toBe('solid')
    cleanup()
    opened.splice(0).forEach((db) => db.close())
    const blue = await openNote(note({ color: '#aecbfa' }))
    expect(blue.dialog.style.backgroundColor).toBe('rgb(30, 58, 95)')
    expect(blue.dialog).not.toHaveClass('note-modal-default')
    expect(getComputedStyle(blue.dialog).borderTopStyle).not.toBe('solid')
  })

  it('has no border on a default note in light', async () => {
    setTestTheme('light')
    const { dialog } = await openNote(note())
    expect(getComputedStyle(dialog).borderTopStyle).not.toBe('solid')
    expect(getComputedStyle(dialog).borderRadius).toBe('8px')
    // --tp-shadow-2 in light.
    expect(getComputedStyle(dialog).boxShadow).toBe(
      'rgba(20, 33, 61, 0.3) 0px 1px 3px, rgba(20, 33, 61, 0.15) 0px 4px 8px 3px',
    )
  })

  it('shows Restore and Delete forever as 34px icon buttons on a trashed note, and no More', async () => {
    const db = await open()
    const row = note({ trashedAt: new Date().toISOString() })
    await db.put('noteVersions', version(row))
    await db.put('notes', row)
    installCss()
    render(
      <MemoryRouter initialEntries={['/trash']}>
        <AppRoutes db={db} />
      </MemoryRouter>,
    )
    fireEvent.click(await screen.findByRole('button', { name: 'Shopping, Milk' }))
    const dialog = await screen.findByRole('dialog', { name: 'Note' })
    const bar = toolbar(dialog)
    expectIconButton(within(bar).getByRole('button', { name: 'Restore' }), 34, 18)
    expectIconButton(within(bar).getByRole('button', { name: 'Delete forever' }), 34, 18)
    expect(within(dialog).queryByRole('button', { name: 'More' })).not.toBeInTheDocument()
  })
})
