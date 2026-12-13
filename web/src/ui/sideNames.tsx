import {
  createContext,
  useCallback,
  useContext,
  useMemo,
  useRef,
  useState,
  type ReactNode,
  type RefObject,
} from 'react'
import { useScreenWidth, type ScreenWidth } from './breakpoints'

type SideNames = {
  /** True while side-list names sit next to the icons. On a narrow screen, true while the drawer is open. */
  open: boolean
  toggle: () => void
  /** Closes the narrow screen's drawer. Wider screens keep their state. */
  closeDrawer: () => void
  /** The header's menu button, so the drawer can hand focus back to it. */
  menuButtonRef: RefObject<HTMLButtonElement | null>
}

const SideNamesContext = createContext<SideNames | null>(null)

/** Set while the menu button last left the list open, for this tab only (task 37.11). */
export const SIDE_LIST_OPENED_KEY = 'tracepad.sideListOpened'

function openedByMenu(): boolean {
  try {
    return sessionStorage.getItem(SIDE_LIST_OPENED_KEY) === '1'
  } catch {
    return false
  }
}

function rememberOpened(opened: boolean) {
  try {
    if (opened) sessionStorage.setItem(SIDE_LIST_OPENED_KEY, '1')
    else sessionStorage.removeItem(SIDE_LIST_OPENED_KEY)
  } catch {
    // The list still follows the button for this page.
  }
}

/** Wide starts open. Medium starts on the rail unless the menu button opened the list in this tab. */
function startsOpen(width: ScreenWidth): boolean {
  return width === 'wide' || openedByMenu()
}

/** Shares the hamburger state between the top bar and the side list. */
export function SideNamesProvider({ children }: { children: ReactNode }) {
  const width = useScreenWidth()
  const narrow = width === 'narrow'
  const [listOpen, setListOpen] = useState(() => startsOpen(width))
  const [drawerOpen, setDrawerOpen] = useState(false)
  const [seenWidth, setSeenWidth] = useState(width)
  const menuButtonRef = useRef<HTMLButtonElement | null>(null)
  if (seenWidth !== width) {
    setSeenWidth(width)
    setListOpen(startsOpen(width))
    setDrawerOpen(false)
  }
  const open = narrow ? drawerOpen : listOpen
  const toggle = useCallback(() => {
    if (narrow) {
      setDrawerOpen((value) => !value)
      return
    }
    setListOpen((value) => {
      rememberOpened(!value)
      return !value
    })
  }, [narrow])
  const closeDrawer = useCallback(() => setDrawerOpen(false), [])
  const value = useMemo(
    () => ({ open, toggle, closeDrawer, menuButtonRef }),
    [open, toggle, closeDrawer],
  )
  return <SideNamesContext.Provider value={value}>{children}</SideNamesContext.Provider>
}

const noMenuButton: RefObject<HTMLButtonElement | null> = { current: null }

/** Names start visible. Without a provider the toggle does nothing. */
export function useSideNames(): SideNames {
  const value = useContext(SideNamesContext)
  if (value) return value
  return { open: true, toggle: () => {}, closeDrawer: () => {}, menuButtonRef: noMenuButton }
}

const SidePeekContext = createContext(false)

/** Marks the side list as peeking: the rail is closed but slid out with its names (task 37.7). */
export function SidePeekProvider({ peeking, children }: { peeking: boolean; children: ReactNode }) {
  return <SidePeekContext.Provider value={peeking}>{children}</SidePeekContext.Provider>
}

/** True when side-list names show: the list is open, or the closed rail is peeking. */
export function useSideNamesShown(): boolean {
  const { open } = useSideNames()
  const peeking = useContext(SidePeekContext)
  return open || peeking
}
