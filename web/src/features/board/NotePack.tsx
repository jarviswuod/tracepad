import { useLayoutEffect, useRef, type ReactNode } from 'react'
import Muuri, { type DragStartPredicate, type Item } from 'muuri'
import type { Uuid } from '../../domain/types'
import { currentScreenWidth, useScreenWidth } from '../../ui/breakpoints'
import { noteIdFromCard } from './noteCardIndex'

const DRAG_START_DISTANCE = 8
/** Task 37.12: on a touch screen a drag starts only after a press this long. */
export const TOUCH_DRAG_DELAY_MS = 300

/**
 * A finger that moves before the press is long enough is scrolling, so the gesture never drags.
 * After the press, Muuri's own predicate starts the drag once the finger moves.
 */
const touchDragStart: DragStartPredicate = (item, event) => {
  if (!event.isFinal && event.deltaTime < TOUCH_DRAG_DELAY_MS && event.distance > DRAG_START_DISTANCE) return false
  return Muuri.ItemDrag.defaultStartPredicate(item, event, {
    distance: DRAG_START_DISTANCE,
    delay: TOUCH_DRAG_DELAY_MS,
  })
}

/**
 * The cards let the page scroll under a finger (touch-action: pan-y). Once a press has lasted
 * TOUCH_DRAG_DELAY_MS without moving, this stops the scroll so the finger drags the card instead.
 */
function holdToDrag(host: HTMLElement): () => void {
  let timer: number | null = null
  let armed = false
  let startX = 0
  let startY = 0
  const reset = () => {
    if (timer != null) window.clearTimeout(timer)
    timer = null
    armed = false
  }
  const onStart = (event: TouchEvent) => {
    reset()
    if (event.touches.length !== 1) return
    const target = event.target
    if (!(target instanceof Element) || !target.closest('.note-card')) return
    startX = event.touches[0].clientX
    startY = event.touches[0].clientY
    timer = window.setTimeout(() => {
      timer = null
      armed = true
    }, TOUCH_DRAG_DELAY_MS)
  }
  const onMove = (event: TouchEvent) => {
    if (armed) {
      if (event.cancelable) event.preventDefault()
      return
    }
    if (timer == null) return
    const touch = event.touches[0]
    if (!touch) return
    if (Math.hypot(touch.clientX - startX, touch.clientY - startY) > DRAG_START_DISTANCE) reset()
  }
  // A long press would otherwise open the browser's own menu in the middle of the drag.
  const onMenu = (event: Event) => {
    if (armed || timer == null) return
    event.preventDefault()
  }
  host.addEventListener('touchstart', onStart, { passive: true })
  host.addEventListener('touchmove', onMove, { passive: false })
  host.addEventListener('touchend', reset)
  host.addEventListener('touchcancel', reset)
  host.addEventListener('contextmenu', onMenu)
  return () => {
    reset()
    host.removeEventListener('touchstart', onStart)
    host.removeEventListener('touchmove', onMove)
    host.removeEventListener('touchend', reset)
    host.removeEventListener('touchcancel', reset)
    host.removeEventListener('contextmenu', onMenu)
  }
}

type NotePackProps = {
  /** Changes when the cards, their text, or which one is open changes. */
  layoutKey: string
  dragEnabled: boolean
  /** Task 37.12: a touch screen drags only after a long press, so a swipe scrolls. */
  touch?: boolean
  label: string
  onReorder: (noteId: Uuid, orderedIds: readonly Uuid[]) => void
  children: ReactNode
}

/** Keep's grid (task 37.8): 240px cards with 8px of padding on each side of an item. */
const CARD_WIDTH = 240
const ITEM_GAP = 16
/** The grid never has fewer columns than this, at any width. */
const MIN_COLUMNS = 2
/** Task 37.12: on a narrow screen two columns, 8px apart (4px of padding on each side of an item). */
const NARROW_COLUMNS = 2
const NARROW_ITEM_GAP = 8
/**
 * Wide and medium: as many 256px columns as fit, and never fewer than two. Where two 240px cards
 * don't fit, two equal columns share the pack, 16px apart. Narrow: exactly two equal columns. The pack reaches 4px past the board
 * column on each side (board.css), so each item is half the pack and its card half the column
 * less half the 8px gap: the cards fill the column with 8px between them.
 */
export function packItemWidth(packWidth: number, narrow: boolean): { columns: number; itemWidth: number } {
  if (narrow) {
    return {
      columns: NARROW_COLUMNS,
      itemWidth: Math.max(0, Math.floor(packWidth / NARROW_COLUMNS) - NARROW_ITEM_GAP),
    }
  }
  const fit = Math.floor(packWidth / (CARD_WIDTH + ITEM_GAP))
  if (fit >= MIN_COLUMNS) return { columns: fit, itemWidth: CARD_WIDTH }
  return {
    columns: MIN_COLUMNS,
    itemWidth: Math.max(0, Math.floor(packWidth / MIN_COLUMNS) - ITEM_GAP),
  }
}
function applyPackWidth(host: HTMLElement) {
  const width = host.clientWidth || host.parentElement?.clientWidth || 0
  if (width <= 0) return
  const { columns, itemWidth } = packItemWidth(width, currentScreenWidth() === 'narrow')
  host.style.setProperty('--board-columns', String(columns))
  host.style.setProperty('--board-item-width', `${itemWidth}px`)
}
function syncGrid(grid: Muuri, host: HTMLElement) {
  applyPackWidth(host)
  const elements = [...host.querySelectorAll<HTMLElement>(':scope > .board-item')]
  const current = grid.getItems()
  const elementSet = new Set<HTMLElement>(elements)
  const removed = current.filter((item) => {
    const element = item.getElement()
    return element == null || !elementSet.has(element)
  })
  if (removed.length > 0) grid.remove(removed, { removeElements: false, layout: false })
  const present = new Set(grid.getItems().map((item) => item.getElement()).filter((element) => element != null))
  const added = elements.filter((element) => !present.has(element))
  if (added.length > 0) grid.add(added, { layout: false })
  const byElement = new Map(grid.getItems().map((item) => [item.getElement(), item] as const))
  const ordered: Item[] = []
  for (const element of elements) {
    const item = byElement.get(element)
    if (item) ordered.push(item)
  }
  if (ordered.length > 1) grid.sort(ordered, { layout: false })
  grid.refreshItems().layout()
}

/**
 * One Muuri pack. Each card keeps its own height and the next card goes in the
 * shortest column. A drag stays inside this pack.
 */
export function NotePack({ layoutKey, dragEnabled, touch = false, label, onReorder, children }: NotePackProps) {
  // Crossing a breakpoint changes the columns and the item padding, so the pack lays out again.
  const screenWidth = useScreenWidth()
  const hostRef = useRef<HTMLUListElement>(null)
  const gridRef = useRef<Muuri | null>(null)
  const observerRef = useRef<ResizeObserver | null>(null)
  const onReorderRef = useRef(onReorder)
  const ignoreClick = useRef(false)
  onReorderRef.current = onReorder

  useLayoutEffect(() => {
    const host = hostRef.current
    if (!host) return
    applyPackWidth(host)
    let grid: Muuri
    try {
      grid = new Muuri(host, {
        items: '.board-item',
        layout: { fillGaps: true, rounding: true },
        layoutOnResize: false,
        layoutDuration: 0,
        dragEnabled,
        dragHandle: '.note-card',
        dragStartPredicate: !dragEnabled
          ? () => false
          : touch
            ? touchDragStart
            : { distance: DRAG_START_DISTANCE },
        // A finger on a card scrolls the page until a long press turns it into a drag.
        ...(touch ? { dragCssProps: { touchAction: 'pan-y' } } : {}),
        dragSortHeuristics: { sortInterval: 0 },
        dragRelease: { duration: 200, easing: 'ease' },
      })
    } catch {
      return
    }
    gridRef.current = grid

    const onDragStart = () => {
      ignoreClick.current = true
    }
    const onDragEnd = (item: Item) => {
      const draggedId = noteIdFromCard(item.getElement() ?? null)
      if (!draggedId) return
      const ids: Uuid[] = []
      for (const entry of grid.getItems()) {
        const id = noteIdFromCard(entry.getElement() ?? null)
        if (!id) return
        ids.push(id)
      }
      if (ids.length === 0) return
      onReorderRef.current(draggedId, ids)
      window.setTimeout(() => {
        ignoreClick.current = false
      }, 0)
    }
    grid.on('dragStart', onDragStart)
    grid.on('dragEnd', onDragEnd)

    let lastWidth = Math.round(host.clientWidth)
    const heights = new Map<Element, number>()
    const observer =
      typeof ResizeObserver === 'undefined'
        ? null
        : new ResizeObserver((entries) => {
            const current = gridRef.current
            const pack = hostRef.current
            if (!current || !pack) return
            let widthChanged = false
            let itemChanged = false
            for (const entry of entries) {
              if (entry.target === pack) {
                const width = Math.round(entry.contentRect.width)
                if (width !== lastWidth) {
                  lastWidth = width
                  widthChanged = true
                }
              } else {
                const height = Math.round(entry.contentRect.height)
                if (heights.get(entry.target) !== height) {
                  heights.set(entry.target, height)
                  itemChanged = true
                }
              }
            }
            if (!widthChanged && !itemChanged) return
            syncGrid(current, pack)
          })
    observerRef.current = observer
    observer?.observe(host)
    const stopHold = touch && dragEnabled ? holdToDrag(host) : () => {}

    return () => {
      stopHold()
      observer?.disconnect()
      observerRef.current = null
      grid.destroy()
      if (gridRef.current === grid) gridRef.current = null
    }
  }, [dragEnabled, touch])

  useLayoutEffect(() => {
    const grid = gridRef.current
    const host = hostRef.current
    if (!grid || !host) return
    syncGrid(grid, host)
    const observer = observerRef.current
    if (!observer) return
    host.querySelectorAll('.board-item').forEach((element) => observer.observe(element))
  }, [layoutKey, dragEnabled, touch, screenWidth])

  return (
    <ul
      className="board-pack"
      aria-label={label}
      ref={hostRef}
      onClickCapture={(event) => {
        if (!ignoreClick.current) return
        event.stopPropagation()
        event.preventDefault()
      }}
    >
      {children}
    </ul>
  )
}
