import {
  createContext,
  useContext,
  useEffect,
  useState,
  type ReactNode,
} from "react";
import type { BoardSort, TimeSort } from "../../data/notes";
import { useAuth } from "../auth/AuthContext";
import type { BoardLayout } from "./Board";

const BOARD_SORT_KEY = "tracepad.boardSort";
const BOARD_CUSTOM_BASE_KEY = "tracepad.boardCustomBase";

function storedSort(): BoardSort {
  try {
    const value = localStorage.getItem(BOARD_SORT_KEY);
    if (value === "edited" || value === "created" || value === "custom")
      return value;
  } catch {
    // A blocked storage API leaves the default sort.
  }
  return "edited";
}

function storedCustomBase(): TimeSort {
  try {
    if (localStorage.getItem(BOARD_CUSTOM_BASE_KEY) === "created")
      return "created";
  } catch {
    // A blocked storage API leaves recently edited as the custom base.
  }
  return "edited";
}

export type BoardSettings = {
  sort: BoardSort;
  customBase: TimeSort;
  layout: BoardLayout;
  onSort: (sort: BoardSort) => void;
  onLayout: (layout: BoardLayout) => void;
};

const BoardSettingsContext = createContext<BoardSettings | null>(null);

/**
 * The board's sort and layout, shared by the header buttons and the board.
 * Sort and layout stay off the URL, so history keeps the board's layout.
 * Sort is remembered so a drag's custom order is still there after a reload.
 * A log out starts both over, as the screens do. Inside another provider, this one adds nothing.
 */
export function BoardSettingsProvider({ children }: { children: ReactNode }) {
  const parent = useContext(BoardSettingsContext);
  if (parent) return <>{children}</>;
  return <OwnBoardSettings>{children}</OwnBoardSettings>;
}

function OwnBoardSettings({ children }: { children: ReactNode }) {
  const { epoch } = useAuth();
  const [sort, setSort] = useState<BoardSort>(storedSort);
  const [customBase, setCustomBase] = useState<TimeSort>(storedCustomBase);
  const [layout, setLayout] = useState<BoardLayout>("grid");
  const [seenEpoch, setSeenEpoch] = useState(epoch);
  if (seenEpoch !== epoch) {
    setSeenEpoch(epoch);
    setSort(storedSort());
    setCustomBase(storedCustomBase());
    setLayout("grid");
  }

  function changeSort(next: BoardSort) {
    if (next === "custom" && sort !== "custom") setCustomBase(sort);
    setSort(next);
  }

  useEffect(() => {
    try {
      localStorage.setItem(BOARD_SORT_KEY, sort);
    } catch {
      // The order still applies for this visit.
    }
  }, [sort]);

  useEffect(() => {
    try {
      localStorage.setItem(BOARD_CUSTOM_BASE_KEY, customBase);
    } catch {
      // The order still applies for this visit.
    }
  }, [customBase]);

  const value: BoardSettings = {
    sort,
    customBase,
    layout,
    onSort: changeSort,
    onLayout: setLayout,
  };
  return (
    <BoardSettingsContext.Provider value={value}>
      {children}
    </BoardSettingsContext.Provider>
  );
}

/** The shared sort and layout, or null outside a BoardSettingsProvider. */
export function useBoardSettings(): BoardSettings | null {
  return useContext(BoardSettingsContext);
}
