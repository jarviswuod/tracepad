import { useLayoutEffect, type RefObject } from 'react'

/** Task 37.12: every menu and picker stays this far inside the screen's edges. */
export const POPUP_MARGIN_PX = 8
/** The space between a pop-up and its button when it flips to the other side. */
const POPUP_GAP_PX = 4

type Bounds = { top: number; right: number; bottom: number; left: number }

/** The part of the page on screen. A phone's keyboard shrinks the visual viewport. */
function viewportBounds(): Bounds {
  const viewport = window.visualViewport
  const top = viewport?.offsetTop ?? 0
  const left = viewport?.offsetLeft ?? 0
  const width = viewport?.width ?? document.documentElement.clientWidth ?? window.innerWidth
  const height = viewport?.height ?? window.innerHeight
  return { top, left, right: left + width, bottom: top + height }
}

/**
 * Keeps an open pop-up on screen, 8px in from each edge. Its CSS places it below or above its
 * button; when that side has no room, it flips to the other side if that has more. A pop-up taller
 * than its side scrolls, and one too far left or right slides back in. Only inline styles change.
 */
export function fitPopup(popup: HTMLElement, anchor: HTMLElement): void {
  const style = popup.style
  style.top = ''
  style.bottom = ''
  style.maxHeight = ''
  style.maxWidth = ''
  style.overflowY = ''
  style.translate = ''
  const screen = viewportBounds()
  const room = screen.right - screen.left - 2 * POPUP_MARGIN_PX
  if (popup.getBoundingClientRect().width > room) style.maxWidth = `${Math.max(0, room)}px`

  const box = popup.getBoundingClientRect()
  const button = anchor.getBoundingClientRect()
  const opensBelow = box.top >= button.top + button.height / 2
  const spaceBelow = screen.bottom - POPUP_MARGIN_PX - button.bottom - POPUP_GAP_PX
  const spaceAbove = button.top - POPUP_GAP_PX - (screen.top + POPUP_MARGIN_PX)
  const fits = opensBelow
    ? box.bottom <= screen.bottom - POPUP_MARGIN_PX
    : box.top >= screen.top + POPUP_MARGIN_PX
  let below = opensBelow
  if (!fits) {
    const here = opensBelow ? spaceBelow : spaceAbove
    const there = opensBelow ? spaceAbove : spaceBelow
    if (box.height <= there || there > here) below = !opensBelow
    const space = Math.max(0, below ? spaceBelow : spaceAbove)
    const height = Math.min(box.height, space)
    if (box.height > space) {
      style.maxHeight = `${space}px`
      style.overflowY = 'auto'
    }
    // Place it in pixels against its containing block, beside the button.
    const parent = popup.offsetParent instanceof HTMLElement ? popup.offsetParent : null
    const origin = parent ? parent.getBoundingClientRect().top + parent.clientTop : 0
    const top = below ? button.bottom + POPUP_GAP_PX : button.top - POPUP_GAP_PX - height
    style.top = `${Math.round(top - origin)}px`
    style.bottom = 'auto'
  }

  const placed = popup.getBoundingClientRect()
  let shift = 0
  if (placed.left < screen.left + POPUP_MARGIN_PX) shift = screen.left + POPUP_MARGIN_PX - placed.left
  else if (placed.right > screen.right - POPUP_MARGIN_PX) shift = screen.right - POPUP_MARGIN_PX - placed.right
  if (shift !== 0) style.translate = `${Math.round(shift)}px`
}

/**
 * Fits the pop-up `selector` finds inside `root` while `openKey` is truthy, and again when it
 * changes, the window resizes, the keyboard opens, or the pop-up's own size changes.
 */
export function useFitPopup(root: RefObject<HTMLElement | null>, selector: string, openKey: unknown): void {
  useLayoutEffect(() => {
    if (!openKey) return
    const host = root.current
    const popup = host?.querySelector<HTMLElement>(selector)
    if (!host || !popup) return
    const anchor = host.querySelector<HTMLElement>(':scope > button[aria-expanded]') ?? host
    const fit = () => fitPopup(popup, anchor)
    fit()
    let frame: number | null = null
    const later = () => {
      if (frame == null)
        frame = window.requestAnimationFrame(() => {
          frame = null
          fit()
        })
    }
    window.addEventListener('resize', later)
    window.visualViewport?.addEventListener('resize', later)
    // A frame later, so a size change from fitting doesn't loop inside the observer.
    let lastSize = ''
    const observer =
      typeof ResizeObserver === 'undefined'
        ? null
        : new ResizeObserver(() => {
            const box = popup.getBoundingClientRect()
            const size = `${Math.round(box.width)}x${Math.round(box.height)}`
            if (size === lastSize) return
            lastSize = size
            later()
          })
    observer?.observe(popup)
    return () => {
      if (frame != null) window.cancelAnimationFrame(frame)
      window.removeEventListener('resize', later)
      window.visualViewport?.removeEventListener('resize', later)
      observer?.disconnect()
    }
  }, [root, selector, openKey])
}
