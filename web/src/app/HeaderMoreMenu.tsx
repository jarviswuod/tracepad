import { useEffect, useRef, useState, type KeyboardEvent } from "react";
import { SORT_ITEMS } from "../features/board/BoardHeaderButtons";
import type { BoardSettings } from "../features/board/boardSettings";
import type { BoardLayout } from "../features/board/Board";
import { Icon, IconButton } from "../ui/icons";
import { useFitPopup } from "../ui/popupPlacement";
import { THEME_ITEMS } from "../ui/SettingsMenu";
import { getThemeChoice, setThemeChoice, type ThemeChoice } from "../ui/theme";
import "../ui/settings-menu.css";

const LAYOUT_ITEMS: { layout: BoardLayout; name: string }[] = [
  { layout: "grid", name: "Grid" },
  { layout: "list", name: "List" },
];

type Item = { key: string; name: string; checked: boolean; choose: () => void };
type Group = { id: string; heading: string; items: Item[] };

/**
 * The narrow screen's More options (⋮) in the header (task 37.11). It holds what the wider header
 * shows as buttons: Sort and Layout where the board shows, and Settings' Theme everywhere.
 */
export function HeaderMoreMenu({ board }: { board: BoardSettings | null }) {
  const [open, setOpen] = useState(false);
  const [theme, setTheme] = useState<ThemeChoice>(getThemeChoice);
  const rootRef = useRef<HTMLDivElement>(null);
  useFitPopup(rootRef, ":scope > .settings-panel", open);

  /** Focus goes back to ⋮ whenever the menu closes. */
  function close() {
    setOpen(false);
    rootRef.current?.querySelector<HTMLButtonElement>(".more-options-button")?.focus();
  }

  // On open, focus the first checked item, so the arrow keys work at once.
  useEffect(() => {
    if (!open) return;
    rootRef.current
      ?.querySelector<HTMLButtonElement>('[role="menuitemradio"][aria-checked="true"]')
      ?.focus();
  }, [open]);

  useEffect(() => {
    if (!open) return;
    function shut(event: Event) {
      const target = event.target;
      if (!(target instanceof Node) || rootRef.current?.contains(target)) return;
      event.preventDefault();
      event.stopPropagation();
      close();
    }
    function onKey(event: globalThis.KeyboardEvent) {
      if (event.key !== "Escape") return;
      event.preventDefault();
      event.stopPropagation();
      close();
    }
    document.addEventListener("pointerdown", shut, true);
    document.addEventListener("mousedown", shut, true);
    document.addEventListener("click", shut, true);
    document.addEventListener("keydown", onKey, true);
    return () => {
      document.removeEventListener("pointerdown", shut, true);
      document.removeEventListener("mousedown", shut, true);
      document.removeEventListener("click", shut, true);
      document.removeEventListener("keydown", onKey, true);
    };
  }, [open]);

  function pick(choose: () => void) {
    choose();
    close();
  }

  const groups: Group[] = [];
  if (board) {
    groups.push({
      id: "sort",
      heading: "Sort",
      items: SORT_ITEMS.map((item) => ({
        key: item.sort,
        name: item.name,
        checked: item.sort === board.sort,
        choose: () => board.onSort(item.sort),
      })),
    });
    groups.push({
      id: "layout",
      heading: "Layout",
      items: LAYOUT_ITEMS.map((item) => ({
        key: item.layout,
        name: item.name,
        checked: item.layout === board.layout,
        choose: () => board.onLayout(item.layout),
      })),
    });
  }
  groups.push({
    id: "theme",
    heading: "Theme",
    items: THEME_ITEMS.map((item) => ({
      key: item.choice,
      name: item.name,
      checked: item.choice === theme,
      choose: () => {
        setThemeChoice(item.choice);
        setTheme(item.choice);
      },
    })),
  });

  function onMenuKey(event: KeyboardEvent<HTMLDivElement>) {
    const items = Array.from(
      rootRef.current?.querySelectorAll<HTMLButtonElement>('[role="menuitemradio"]') ?? [],
    );
    const at = items.indexOf(document.activeElement as HTMLButtonElement);
    let next: number | null = null;
    if (event.key === "ArrowDown") next = (at + 1) % items.length;
    else if (event.key === "ArrowUp") next = (at - 1 + items.length) % items.length;
    else if (event.key === "Home") next = 0;
    else if (event.key === "End") next = items.length - 1;
    else if (event.key === "Tab") setOpen(false);
    if (next == null) return;
    event.preventDefault();
    items[next].focus();
  }

  return (
    <div className="more-options-menu" ref={rootRef}>
      <IconButton
        className="header-button more-options-button"
        label="More options"
        icon="more"
        aria-haspopup="menu"
        aria-expanded={open}
        onClick={() => {
          if (open) close();
          else {
            setTheme(getThemeChoice());
            setOpen(true);
          }
        }}
      />
      {open ? (
        <div
          className="settings-panel"
          role="menu"
          aria-label="More options"
          onKeyDown={onMenuKey}
        >
          {groups.map((group) => (
            <div key={group.id} role="group" aria-labelledby={`more-options-${group.id}`}>
              <p className="settings-heading" id={`more-options-${group.id}`}>
                {group.heading}
              </p>
              {group.items.map((item) => (
                <button
                  key={item.key}
                  type="button"
                  role="menuitemradio"
                  aria-checked={item.checked}
                  tabIndex={-1}
                  className="settings-item"
                  onClick={() => pick(item.choose)}
                >
                  {item.checked ? (
                    <span className="settings-check">
                      <Icon name="check" />
                    </span>
                  ) : null}
                  {item.name}
                </button>
              ))}
            </div>
          ))}
        </div>
      ) : null}
    </div>
  );
}
