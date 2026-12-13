import {
  useEffect,
  useLayoutEffect,
  useState,
  useRef,
  type CSSProperties,
  type KeyboardEvent as ReactKeyboardEvent,
  type ReactNode,
} from "react";
import { useLocation, useNavigate } from "react-router-dom";
import type {
  BoardCard,
  BoardSort,
  BoardView,
  TimeSort,
} from "../../data/notes";
import { groupBoardByDay, type DayGroup } from "../../domain/boardDays";
import type { Label, Uuid } from "../../domain/types";
import { displayedBody } from "../../domain/versioning";
import { useScreenWidth } from "../../ui/breakpoints";
import { Icon, IconButton, type IconName } from "../../ui/icons";
import { LogoMark, LogoWordmark } from "../../ui/Logo";
import { focusables, lockPageScroll } from "../../ui/NoteModal";
import { SideLink } from "../../ui/SideLink";
import { SidePeekProvider, useSideNames } from "../../ui/sideNames";
import { useTheme, type Theme } from "../../ui/theme";
import { noteSurface } from "../labels/colors";
import { LabelSection } from "../labels/LabelSection";
import { NotePack } from "./NotePack";

/** How long the pointer rests on the closed rail before it peeks, as in Keep. */
export const SIDE_PEEK_DELAY_MS = 150;
import {
  noteCardButton,
  noteIdFromCard,
  useNoteCardRef,
} from "./noteCardIndex";
import { labelPath, pathsMatch, viewFromPath } from "./viewPath";
import "./board.css";

export type BoardLayout = "grid" | "list";

type BoardProps = {
  cards: BoardCard[];
  labels: Label[];
  view: BoardView;
  sort: BoardSort;
  /** Date groups follow this time while Custom is selected. */
  customBase: TimeSort;
  layout: BoardLayout;
  /** The inline editor for a new note, shown in place of "Take a note". */
  editor: ReactNode;
  /** The note open in a modal, if any. */
  openNoteId: Uuid | null;
  createDisabled: boolean;
  ready: boolean;
  onOpen: (noteId: Uuid) => void;
  onCreate: () => void;
  onRestore: (noteId: Uuid) => void;
  onDeleteForever: (noteId: Uuid) => void;
  onEmptyTrash: () => void;
  onCreateLabel: (name: string) => Promise<boolean>;
  onRenameLabel: (labelId: Uuid, name: string) => Promise<boolean>;
  onDeleteLabel: (labelId: Uuid) => void;
  searching: boolean;
  /** Grid drag. `orderedIds` is the pack's new order, pinned and others separate. */
  onReorder: (noteId: Uuid, orderedIds: readonly Uuid[]) => void;
  /** Pin, Remind me, and More for a closed card. Omitted on history and in the trash. */
  cardActions?: (card: BoardCard) => ReactNode;
  /** The conflict badge opens the compare screen for this note. */
  onConflict?: (noteId: Uuid) => void;
  /** This device, so the trash banner can say who edited. */
  localDeviceId?: Uuid | null;
};

/** "Edited on this device", or another device: the web app has no other device's name. */
export function editedAfterTrashText(
  editedBy: Uuid,
  localDeviceId: Uuid | null | undefined,
): string {
  const where = editedBy === localDeviceId ? "this device" : "another device";
  return `Edited on ${where} after being trashed.`;
}

const NARROW_BOARD = "(max-width: 720px)";

function useNarrowBoard(): boolean {
  const [narrow, setNarrow] = useState(() => {
    if (typeof window.matchMedia !== "function") return false;
    return window.matchMedia(NARROW_BOARD).matches;
  });
  useEffect(() => {
    if (typeof window.matchMedia !== "function") return;
    const media = window.matchMedia(NARROW_BOARD);
    const apply = () => setNarrow(media.matches);
    apply();
    media.addEventListener("change", apply);
    return () => media.removeEventListener("change", apply);
  }, []);
  return narrow;
}

function cardLabel(title: string | null, preview: string | null): string {
  const parts = [title, preview].filter((part) => part != null && part !== "");
  return parts.join(", ") || UNTITLED;
}

const UNTITLED = "Untitled";

/** What a card shows in its title spot: the title, else the preview, else "Untitled". */
export function cardHeading(
  title: string | null,
  preview: string | null,
): string {
  return title || preview || UNTITLED;
}

/** A colored card's border matches its fill. A default card keeps its 1px border from board.css. */
function cardSurface(color: string | null, theme: Theme): CSSProperties {
  const fill = noteSurface(color, theme);
  return color == null ? { backgroundColor: fill } : { backgroundColor: fill, borderColor: fill };
}
/** Each empty page's large icon and line, as in Keep (task 37.8). Notes keeps section 6's words. */
export function emptyPage(
  view: BoardView,
  searching: boolean,
): { icon: IconName; text: string } {
  if (searching) return { icon: "search", text: "No notes match" };
  switch (view.kind) {
    case "notes":
      return { icon: "notes", text: "Take a note" };
    case "reminders":
      return { icon: "remind", text: "Notes with upcoming reminders appear here" };
    case "label":
      return { icon: "labels", text: "No notes with this label yet" };
    case "archive":
      return { icon: "archive", text: "Your archived notes appear here" };
    case "trash":
      return { icon: "delete", text: "No notes in Trash" };
  }
}

function EmptyPage({ view, searching }: { view: BoardView; searching: boolean }) {
  const { icon, text } = emptyPage(view, searching);
  return (
    <div className="board-empty">
      <span className="board-empty-icon">
        <Icon name={icon} />
      </span>
      <p className="empty-state">{text}</p>
    </div>
  );
}

function daysLeftLabel(days: number): string {
  return days === 1 ? "1 day left" : `${days} days left`;
}

export function NoteCard({
  card,
  open = false,
  onOpen,
  markArchived = false,
  frame = "list",
  actions,
  actionsAlways = false,
  children,
}: {
  card: BoardCard;
  /** Open in a modal. The card keeps its slot but is hidden. */
  open?: boolean;
  /** Search included this archived note, so the card says "Archived". */
  markArchived?: boolean;
  /** Grid cards are Muuri items. List and history stay a plain list item. */
  frame?: "list" | "grid";
  onOpen: () => void;
  /** Pin, Remind me, and More. Shown on hover, focus, or a narrow screen. */
  actions?: ReactNode;
  /** A narrow screen has no hover, so the row stays visible. */
  actionsAlways?: boolean;
  children?: ReactNode;
}) {
  const [hover, setHover] = useState(false);
  const [focus, setFocus] = useState(false);
  const theme = useTheme();
  const setCard = useNoteCardRef(card.note.id);
  const title = card.version.title;
  const preview = displayedBody(card.version);
  const showActions =
    actions != null && !open && (actionsAlways || hover || focus);
  const heading = title || preview || UNTITLED;
  // The description stays between the title and the labels, even when it has no words.
  const description = title ? preview : null;
  return (
    <li
      ref={setCard}
      className={frame === "grid" ? "board-item" : undefined}
      style={open ? { visibility: "hidden" } : undefined}
    >
      <button
        type="button"
        className={
          markArchived && card.note.isArchived
            ? "note-card note-card-marked"
            : "note-card"
        }
        data-pinned={card.note.isPinned ? "true" : "false"}
        data-color={card.note.color ?? "default"}
        aria-label={cardLabel(title, preview)}
        style={cardSurface(card.note.color, theme)}
        onClick={(event) => {
          const target = event.target;
          if (target instanceof Element && target.closest(".note-card-actions"))
            return;
          onOpen();
        }}
        onMouseEnter={actions != null ? () => setHover(true) : undefined}
        onMouseLeave={actions != null ? () => setHover(false) : undefined}
        onFocus={actions != null ? () => setFocus(true) : undefined}
        onBlur={
          actions != null
            ? (event) => {
                const next = event.relatedTarget;
                if (next instanceof Node && event.currentTarget.contains(next))
                  return;
                setFocus(false);
              }
            : undefined
        }
      >
        {markArchived && card.note.isArchived ? (
          <span className="note-archived-bar" />
        ) : null}
        <span className="note-title">{heading}</span>
        <span className="note-preview">{description}</span>
        {card.labels.length > 0 ? (
          <span className="note-chips">
            {card.labels.map((label) => (
              <span key={label.id} className="note-chip">
                {label.name}
              </span>
            ))}
          </span>
        ) : null}
        {markArchived && card.note.isArchived ? (
          <span className="note-archived">Archived</span>
        ) : null}
        {card.daysLeft != null ? (
          <span className="days-left">{daysLeftLabel(card.daysLeft)}</span>
        ) : null}
        {actions != null ? (
          <div
            className={
              showActions ? "note-card-actions is-shown" : "note-card-actions"
            }
            style={{
              visibility: showActions ? "visible" : "hidden",
              pointerEvents: showActions ? "auto" : "none",
            }}
            onClick={(event) => event.stopPropagation()}
            onPointerDown={(event) => event.stopPropagation()}
          >
            {actions}
          </div>
        ) : null}
      </button>
      {children}
    </li>
  );
}

/** The side list and the main column. History is not a board path, so nothing there is current. */
export function BoardShell({
  labels,
  onCreateLabel,
  onRenameLabel,
  onDeleteLabel,
  children,
}: {
  labels: Label[];
  onCreateLabel?: (name: string) => Promise<boolean>;
  onRenameLabel?: (labelId: Uuid, name: string) => Promise<boolean>;
  onDeleteLabel?: (labelId: Uuid) => void;
  children: ReactNode;
}) {
  const navigate = useNavigate();
  const { pathname } = useLocation();
  const { open, closeDrawer, menuButtonRef } = useSideNames();
  const narrow = useScreenWidth() === "narrow";
  const drawerOpen = narrow && open;
  const navRef = useRef<HTMLElement>(null);
  const [peek, setPeek] = useState(false);
  const peekTimer = useRef<number | null>(null);
  const peeking = !open && !narrow && peek;
  const view = viewFromPath(pathname, labels);
  const currentLabelId =
    view?.kind === "label"
      ? (labels.find((label) => label.id === view.labelId)?.id ?? null)
      : null;

  function clearPeekTimer() {
    if (peekTimer.current != null) window.clearTimeout(peekTimer.current);
    peekTimer.current = null;
  }
  function endPeek() {
    clearPeekTimer();
    setPeek(false);
  }
  useEffect(() => {
    if (open) endPeek();
  }, [open]);
  useEffect(() => clearPeekTimer, []);
  // The narrow screen's drawer (task 37.11): focus moves in, the page stays put, Esc closes it,
  // and focus goes back to the menu button once it closes.
  useEffect(() => {
    if (!drawerOpen) return;
    const nav = navRef.current;
    const unlock = lockPageScroll();
    const start =
      nav?.querySelector<HTMLElement>('[aria-current="page"]') ??
      (nav ? focusables(nav)[0] : undefined);
    start?.focus();
    function onKey(event: KeyboardEvent) {
      if (event.key !== "Escape") return;
      const target = event.target;
      // A dialog opened from the drawer (Edit labels) handles its own Esc.
      if (target !== document.body && !(target instanceof Node && nav?.contains(target)))
        return;
      event.preventDefault();
      closeDrawer();
    }
    document.addEventListener("keydown", onKey);
    return () => {
      document.removeEventListener("keydown", onKey);
      unlock();
      const active = document.activeElement;
      if (active == null || active === document.body || nav?.contains(active))
        menuButtonRef.current?.focus();
    };
  }, [drawerOpen, closeDrawer, menuButtonRef]);
  /** Tab stays inside the open drawer. */
  function trapTab(event: ReactKeyboardEvent<HTMLElement>) {
    const nav = navRef.current;
    if (!drawerOpen || event.key !== "Tab" || !nav) return;
    if (!(event.target instanceof Node) || !nav.contains(event.target)) return;
    const items = focusables(nav);
    if (items.length === 0) return;
    const first = items[0];
    const last = items[items.length - 1];
    if (event.shiftKey && document.activeElement === first) {
      event.preventDefault();
      last.focus();
    } else if (!event.shiftKey && document.activeElement === last) {
      event.preventDefault();
      first.focus();
    }
  }
  function openPath(path: string) {
    endPeek();
    closeDrawer();
    if (pathsMatch(pathname, path)) return;
    navigate(path);
  }

  function openLabel(labelId: Uuid) {
    const label = labels.find((item) => item.id === labelId);
    if (label) openPath(labelPath(label.name));
  }

  return (
    <div className="notes-home">
      <div className="board-shell">
        {drawerOpen ? (
          <div className="side-scrim" data-testid="side-scrim" aria-hidden="true" onClick={closeDrawer} />
        ) : null}
        <nav
          ref={navRef}
          className={
            narrow
              ? drawerOpen
                ? "side-list is-drawer is-open"
                : "side-list is-drawer"
              : open
                ? "side-list"
                : peeking
                  ? "side-list is-collapsed is-peeking"
                  : "side-list is-collapsed"
          }
          aria-label="Views"
          inert={narrow && !drawerOpen}
          onKeyDown={trapTab}
          onMouseEnter={() => {
            if (open || narrow) return;
            clearPeekTimer();
            peekTimer.current = window.setTimeout(() => {
              peekTimer.current = null;
              setPeek(true);
            }, SIDE_PEEK_DELAY_MS);
          }}
          onMouseLeave={endPeek}
          onFocus={() => {
            if (!open && !narrow) setPeek(true);
          }}
          onBlur={(event) => {
            const next = event.relatedTarget;
            if (!(next instanceof Node) || !event.currentTarget.contains(next))
              endPeek();
          }}
        >
          {narrow ? (
            <div className="side-drawer-logo" role="img" aria-label="Tracepad">
              <LogoMark size={40} />
              <LogoWordmark height={22} />
            </div>
          ) : null}
          {/* The drawer's rows always carry their names, also while it slides shut. */}
          <SidePeekProvider peeking={peeking || narrow}>
            <ul className="side-links">
              <li>
                <SideLink
                  current={view?.kind === "notes"}
                  label="Notes"
                  icon="notes"
                  onClick={() => openPath("/home")}
                />
              </li>
              <li>
                <SideLink
                  current={view?.kind === "reminders"}
                  label="Reminders"
                  icon="remind"
                  onClick={() => openPath("/reminders")}
                />
              </li>
              <li>
                <LabelSection
                  labels={labels}
                  currentLabelId={currentLabelId}
                  onOpen={openLabel}
                  onCreate={onCreateLabel}
                  onRename={onRenameLabel}
                  onDelete={onDeleteLabel}
                />
              </li>
              <li>
                <SideLink
                  current={view?.kind === "archive"}
                  label="Archive"
                  icon="archive"
                  onClick={() => openPath("/archive")}
                />
              </li>
              <li>
                <SideLink
                  current={view?.kind === "trash"}
                  label="Trash"
                  icon="delete"
                  onClick={() => openPath("/trash")}
                />
              </li>
            </ul>
          </SidePeekProvider>
        </nav>
        <div className="board-column">{children}</div>
      </div>
    </div>
  );
}

export function LayoutToggle({
  layout,
  onLayout,
}: {
  layout: BoardLayout;
  onLayout: (layout: BoardLayout) => void;
}) {
  return (
    <div className="layout-toggle" role="group" aria-label="Layout">
      <IconButton
        label="Grid"
        icon="grid"
        aria-pressed={layout === "grid"}
        onClick={() => onLayout("grid")}
      />
      <IconButton
        label="List"
        icon="list"
        aria-pressed={layout === "list"}
        onClick={() => onLayout("list")}
      />
    </div>
  );
}

function layoutKey(cards: BoardCard[], openNoteId: Uuid | null): string {
  return cards
    .map((card) => {
      const text = displayedBody(card.version) ?? "";
      return `${card.note.id}:${card.version.title ?? ""}:${text}:${card.labels.length}:${card.daysLeft ?? ""}:${card.note.color ?? ""}:${card.conflictId ?? ""}:${card.editedAfterTrashBy ?? ""}`;
    })
    .join("|")
    .concat(`#${openNoteId ?? ""}`);
}

function DayCards({
  day,
  packLabel,
  layout,
  dragEnabled,
  markArchived,
  inTrash,
  openNoteId,
  onOpen,
  onRestore,
  onDeleteForever,
  onReorder,
  cardActions,
  actionsAlways,
  onConflict,
  localDeviceId,
}: {
  day: DayGroup<BoardCard>;
  packLabel: string;
  layout: BoardLayout;
  dragEnabled: boolean;
  markArchived: boolean;
  inTrash: boolean;
  openNoteId: Uuid | null;
  onOpen: (noteId: Uuid) => void;
  onRestore: (noteId: Uuid) => void;
  onDeleteForever: (noteId: Uuid) => void;
  onReorder: (noteId: Uuid, orderedIds: readonly Uuid[]) => void;
  cardActions?: (card: BoardCard) => ReactNode;
  actionsAlways: boolean;
  onConflict?: (noteId: Uuid) => void;
  localDeviceId?: Uuid | null;
}) {
  const items = day.cards.map((card) => {
    const label = cardLabel(card.version.title, displayedBody(card.version));
    const actions =
      inTrash || card.note.trashedAt != null ? undefined : cardActions?.(card);
    return (
      <NoteCard
        key={card.note.id}
        card={card}
        frame={layout === "grid" ? "grid" : "list"}
        open={card.note.id === openNoteId}
        markArchived={markArchived}
        actions={actions}
        actionsAlways={actionsAlways}
        onOpen={() => onOpen(card.note.id)}
      >
        {card.conflictId && onConflict ? (
          <button
            type="button"
            className="note-conflict-badge"
            aria-label={`Conflict: compare versions of ${label}`}
            onClick={() => onConflict(card.note.id)}
          >
            Conflict
          </button>
        ) : null}
        {inTrash && card.editedAfterTrashBy ? (
          <div className="trash-edited" role="status">
            <span>
              {editedAfterTrashText(card.editedAfterTrashBy, localDeviceId)}
            </span>
            <button type="button" onClick={() => onRestore(card.note.id)}>
              Restore?
            </button>
          </div>
        ) : null}
        {inTrash && card.daysLeft != null ? (
          <div className="trash-actions">
            <IconButton
              label={`Restore ${label}`}
              icon="restore"
              onClick={() => onRestore(card.note.id)}
            />
            <IconButton
              label={`Delete ${label} forever`}
              icon="delete"
              onClick={() => onDeleteForever(card.note.id)}
            />
          </div>
        ) : null}
      </NoteCard>
    );
  });
  return (
    <>
      <li className="board-heading board-date">
        <h2>{day.heading}</h2>
      </li>
      {layout === "grid" ? (
        <li className="board-pack-row">
          <NotePack
            layoutKey={layoutKey(day.cards, openNoteId)}
            dragEnabled={dragEnabled}
            label={packLabel}
            onReorder={onReorder}
          >
            {items}
          </NotePack>
        </li>
      ) : (
        items
      )}
    </>
  );
}

function DaySection({
  title,
  days,
  packLabel,
  ...cardProps
}: {
  title: string | null;
  days: DayGroup<BoardCard>[];
  packLabel: string;
  layout: BoardLayout;
  dragEnabled: boolean;
  markArchived: boolean;
  inTrash: boolean;
  openNoteId: Uuid | null;
  onOpen: (noteId: Uuid) => void;
  onRestore: (noteId: Uuid) => void;
  onDeleteForever: (noteId: Uuid) => void;
  onReorder: (noteId: Uuid, orderedIds: readonly Uuid[]) => void;
  cardActions?: (card: BoardCard) => ReactNode;
  actionsAlways: boolean;
  onConflict?: (noteId: Uuid) => void;
  localDeviceId?: Uuid | null;
}) {
  if (days.length === 0) return null;
  return (
    <>
      {title ? (
        <li className="board-heading">
          <h2>{title}</h2>
        </li>
      ) : null}
      {days.map((day) => (
        <DayCards
          key={day.key}
          day={day}
          packLabel={packLabel}
          {...cardProps}
        />
      ))}
    </>
  );
}

export function Board({
  cards,
  labels,
  view,
  sort,
  customBase,
  layout,
  editor,
  openNoteId,
  createDisabled,
  ready,
  onOpen,
  onCreate,
  onRestore,
  onDeleteForever,
  onEmptyTrash,
  onCreateLabel,
  onRenameLabel,
  onDeleteLabel,
  searching,
  onReorder,
  cardActions,
  onConflict,
  localDeviceId,
}: BoardProps) {
  const narrow = useNarrowBoard();
  const grouped = groupBoardByDay(cards, sort, new Date(), customBase);
  // Trash keeps the pin flag but does not show it. Search is not the trash list.
  const inTrash = view.kind === "trash" && !searching;
  const showGroups = !inTrash && grouped.pinned.length > 0;
  // Home and a label bring archived notes in only while the switch is on.
  const markArchived =
    searching && (view.kind === "notes" || view.kind === "label");
  const shared = {
    layout,
    dragEnabled: !searching,
    markArchived,
    inTrash,
    openNoteId,
    onOpen,
    onRestore,
    onDeleteForever,
    onReorder,
    cardActions,
    actionsAlways: narrow,
    onConflict,
    localDeviceId,
  };
  // Moving a note to another day remounts its card. Focus follows the new card.
  const focusedCard = useRef<{ element: HTMLElement; noteId: Uuid } | null>(
    null,
  );
  useEffect(() => {
    function onFocusIn(event: FocusEvent) {
      const target = event.target;
      if (
        !(target instanceof HTMLElement) ||
        !target.classList.contains("note-card")
      )
        return;
      const noteId = noteIdFromCard(target);
      if (!noteId) return;
      focusedCard.current = { element: target, noteId };
    }
    document.addEventListener("focusin", onFocusIn);
    return () => document.removeEventListener("focusin", onFocusIn);
  }, []);
  useLayoutEffect(() => {
    const previous = focusedCard.current;
    if (!previous || previous.element.isConnected) return;
    const next = noteCardButton(previous.noteId);
    if (!next) return;
    next.focus();
    focusedCard.current = { element: next, noteId: previous.noteId };
  });

  return (
    <BoardShell
      labels={labels}
      onCreateLabel={onCreateLabel}
      onRenameLabel={onRenameLabel}
      onDeleteLabel={onDeleteLabel}
    >
      {editor ?? (
        <button
          type="button"
          className="take-note"
          onClick={onCreate}
          disabled={createDisabled}
        >
          Take a note
        </button>
      )}
      <div className="board-toolbar">
        {inTrash && cards.some((card) => card.daysLeft != null) ? (
          <button type="button" className="empty-trash" onClick={onEmptyTrash}>
            Empty trash
          </button>
        ) : null}
      </div>
      {ready && cards.length === 0 && editor == null ? (
        <EmptyPage view={view} searching={searching} />
      ) : null}
      <ul
        className={
          layout === "grid" ? "board-cards board-packs" : "board-cards"
        }
        data-layout={layout}
        aria-label="Board"
      >
        <DaySection
          {...shared}
          title={showGroups ? "Pinned" : null}
          days={grouped.pinned}
          packLabel={showGroups ? "Pinned" : "Notes"}
        />
        <DaySection
          {...shared}
          title={showGroups ? "Others" : null}
          days={grouped.others}
          packLabel={showGroups ? "Others" : "Notes"}
        />
      </ul>
    </BoardShell>
  );
}
