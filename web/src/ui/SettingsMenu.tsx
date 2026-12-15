import { useEffect, useRef, useState, type KeyboardEvent } from "react";
import { Icon, IconButton } from "./icons";
import { useFitPopup } from "./popupPlacement";
import { getThemeChoice, setThemeChoice, type ThemeChoice } from "./theme";
import "./settings-menu.css";

export const THEME_ITEMS: { choice: ThemeChoice; name: string }[] = [
  { choice: "system", name: "System default" },
  { choice: "light", name: "Light" },
  { choice: "dark", name: "Dark" },
];

/** Keep's Settings gear in the header. Its menu holds the theme choice, the only setting. */
export function SettingsMenu() {
  const [open, setOpen] = useState(false);
  const [choice, setChoice] = useState<ThemeChoice>(getThemeChoice);
  const rootRef = useRef<HTMLDivElement>(null);
  const itemRefs = useRef<(HTMLButtonElement | null)[]>([]);
  useFitPopup(rootRef, ":scope > .settings-panel", open);

  /** Focus goes back to the gear whenever the menu closes. */
  function focusGear() {
    rootRef.current
      ?.querySelector<HTMLButtonElement>(".settings-button")
      ?.focus();
  }

  function close() {
    setOpen(false);
    focusGear();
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

  function choose(next: ThemeChoice) {
    setThemeChoice(next);
    setChoice(next);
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
    <div className="settings-menu" ref={rootRef}>
      <IconButton
        className="settings-button"
        label="Settings"
        icon="settings"
        aria-haspopup="menu"
        aria-expanded={open}
        onClick={() => {
          if (open) close();
          else {
            setChoice(getThemeChoice());
            setOpen(true);
          }
        }}
      />
      {open ? (
        <div
          className="settings-panel"
          role="menu"
          aria-label="Settings"
          onKeyDown={onMenuKey}
        >
          <div role="group" aria-labelledby="settings-theme-heading">
            <p className="settings-heading" id="settings-theme-heading">
              Theme
            </p>
            {THEME_ITEMS.map((item, index) => {
              const checked = item.choice === choice;
              return (
                <button
                  key={item.choice}
                  ref={(element) => {
                    itemRefs.current[index] = element;
                  }}
                  type="button"
                  role="menuitemradio"
                  aria-checked={checked}
                  tabIndex={-1}
                  className="settings-item"
                  onClick={() => choose(item.choice)}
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
        </div>
      ) : null}
    </div>
  );
}
