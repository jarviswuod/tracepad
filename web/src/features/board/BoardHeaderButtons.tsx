import { useEffect, useRef, useState, type KeyboardEvent } from "react";
import type { BoardSort } from "../../data/notes";
import { Icon, IconButton } from "../../ui/icons";
import { useFitPopup } from "../../ui/popupPlacement";
import type { BoardLayout } from "./Board";
import "../../ui/settings-menu.css";

export const SORT_ITEMS: { sort: BoardSort; name: string }[] = [
  { sort: "edited", name: "Recently edited" },
  { sort: "created", name: "Newest created" },
  { sort: "custom", name: "Custom" },
];

/** Keep's Sort button in the header. Its menu, styled like Settings, picks the board's order. */
export function SortMenu({
  sort,
  onSort,
}: {
  sort: BoardSort;
  onSort: (sort: BoardSort) => void;
}) {
  const [open, setOpen] = useState(false);
  const rootRef = useRef<HTMLDivElement>(null);
  const itemRefs = useRef<(HTMLButtonElement | null)[]>([]);
  useFitPopup(rootRef, ":scope > .settings-panel", open);

  /** Focus goes back to the Sort button whenever the menu closes. */
  function close() {
    setOpen(false);
    rootRef.current?.querySelector<HTMLButtonElement>(".sort-button")?.focus();
  }

  // On open, focus the checked item, so the arrow keys work at once.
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
      if (!(target instanceof Node) || rootRef.current?.contains(target))
        return;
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

  function choose(next: BoardSort) {
    onSort(next);
    close();
  }

  function onMenuKey(event: KeyboardEvent<HTMLDivElement>) {
    const items = itemRefs.current.filter(
      (item): item is HTMLButtonElement => item != null,
    );
    const at = items.indexOf(document.activeElement as HTMLButtonElement);
    let next: number | null = null;
    if (event.key === "ArrowDown") next = (at + 1) % items.length;
    else if (event.key === "ArrowUp")
      next = (at - 1 + items.length) % items.length;
    else if (event.key === "Home") next = 0;
    else if (event.key === "End") next = items.length - 1;
    else if (event.key === "Tab") setOpen(false);
    if (next == null) return;
    event.preventDefault();
    items[next].focus();
  }

  return (
    <div className="sort-menu" ref={rootRef}>
      <IconButton
        className="header-button sort-button"
        label="Sort"
        icon="swapVert"
        aria-haspopup="menu"
        aria-expanded={open}
        onClick={() => (open ? close() : setOpen(true))}
      />
      {open ? (
        <div
          className="settings-panel"
          role="menu"
          aria-label="Sort"
          onKeyDown={onMenuKey}
        >
          {SORT_ITEMS.map((item, index) => {
            const checked = item.sort === sort;
            return (
              <button
                key={item.sort}
                ref={(element) => {
                  itemRefs.current[index] = element;
                }}
                type="button"
                role="menuitemradio"
                aria-checked={checked}
                tabIndex={-1}
                className="settings-item"
                onClick={() => choose(item.sort)}
              >
                {checked ? (
                  <span className="settings-check">
                    <Icon name="check" />
                  </span>
                ) : null}
                {item.name}
              </button>
            );
          })}
        </div>
      ) : null}
    </div>
  );
}

/** Keep's one layout button: it names and shows the layout a click switches to. */
export function LayoutButton({
  layout,
  onLayout,
}: {
  layout: BoardLayout;
  onLayout: (layout: BoardLayout) => void;
}) {
  const grid = layout === "grid";
  return (
    <IconButton
      className="header-button layout-button"
      label={grid ? "List view" : "Grid view"}
      icon={grid ? "list" : "grid"}
      onClick={() => onLayout(grid ? "list" : "grid")}
    />
  );
}
