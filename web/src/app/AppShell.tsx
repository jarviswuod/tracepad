import { Fragment, useCallback, useEffect, useRef, useState } from "react";
import { Link, useLocation } from "react-router-dom";
import { openTracepadDb, type TracepadDatabase } from "../data/db";
import { startupLocalCleanup } from "../data/notes";
import { AccountMenu } from "../features/auth/AccountMenu";
import { AuthProvider, useAuth } from "../features/auth/AuthContext";
import { LayoutButton, SortMenu } from "../features/board/BoardHeaderButtons";
import {
  BoardSettingsProvider,
  useBoardSettings,
} from "../features/board/boardSettings";
import {
  barTitle,
  showsBrandMark,
  viewFromPath,
} from "../features/board/viewPath";
import { ReminderRuntime } from "../features/reminders/ReminderRuntime";
import { SearchControls } from "../features/search/SearchControls";
import { readSearchQuery } from "../features/search/searchUrl";
import { reloadForUpdate, watchAppShell } from "../sw/register";
import { ServiceWorkerUpdate } from "../sw/UpdatePrompt";
import type { UpdateRegistration } from "../sw/updates";
import { useCompactHeader, useScreenWidth } from "../ui/breakpoints";
import { Icon, IconButton } from "../ui/icons";
import { LogoMark, LogoWordmark } from "../ui/Logo";
import { RefreshButton } from "../ui/RefreshButton";
import { SettingsMenu } from "../ui/SettingsMenu";
import { SyncStatus } from "../ui/SyncStatus";
import { SyncProvider } from "../sync/SyncProvider";
import { SideNamesProvider, useSideNames } from "../ui/sideNames";
import { AppRoutes } from "./AppRoutes";
import { HeaderMoreMenu } from "./HeaderMoreMenu";
import "./app.css";

/** True once the page has scrolled, so the bar can lift with a shadow. */
function usePageScrolled(): boolean {
  const [scrolled, setScrolled] = useState(false);
  useEffect(() => {
    const update = () => setScrolled(window.scrollY > 0);
    update();
    window.addEventListener("scroll", update, { passive: true });
    return () => window.removeEventListener("scroll", update);
  }, []);
  return scrolled;
}

/**
 * Keep's top bar: the menu button, the logo on Notes or the open view's name, the search box,
 * then the round buttons. Refresh, Sort and the layout toggle show only where the board shows.
 * Below 960px (task 37.11) the box becomes a Search icon that opens a search row over the bar,
 * and Sort, layout and Theme move into More options. Under 600px the logo is the mark alone.
 */
export function AppHeader({ db = null }: { db?: TracepadDatabase | null }) {
  const { pathname, search } = useLocation();
  const { open, toggle, menuButtonRef } = useSideNames();
  const board = useBoardSettings();
  const scrolled = usePageScrolled();
  const narrow = useScreenWidth() === "narrow";
  // Below 960px the full header doesn't fit, so it takes the narrow screen's controls.
  const compact = useCompactHeader();
  const title = barTitle(pathname);
  const onBoard = viewFromPath(pathname, []) != null;
  const urlText = readSearchQuery(search).text;
  // Search words in the address (a reload, a shared link, or a wider screen's search) open the row with them.
  const [searchOpen, setSearchOpen] = useState(urlText !== "");
  const [seenCompact, setSeenCompact] = useState(compact);
  const [seenUrlText, setSeenUrlText] = useState(urlText);
  const refocusSearch = useRef(false);
  const searchButtonRef = useRef<HTMLButtonElement>(null);
  if (seenCompact !== compact) {
    setSeenCompact(compact);
    setSearchOpen(urlText !== "");
  }
  if (seenUrlText !== urlText) {
    setSeenUrlText(urlText);
    if (urlText !== "") setSearchOpen(true);
  }
  const searching = compact && searchOpen;
  useEffect(() => {
    if (searching || !refocusSearch.current) return;
    refocusSearch.current = false;
    searchButtonRef.current?.focus();
  }, [searching]);
  const className = [
    "top-bar",
    scrolled ? "is-scrolled" : null,
    compact ? "is-compact" : null,
    narrow ? "is-narrow" : null,
    searching ? "is-searching" : null,
  ]
    .filter(Boolean)
    .join(" ");
  if (searching) {
    return (
      <header className={className}>
        <SearchControls
          variant="row"
          onClose={() => {
            refocusSearch.current = true;
            setSearchOpen(false);
          }}
        />
      </header>
    );
  }
  return (
    <header className={className}>
      <button
        ref={menuButtonRef}
        type="button"
        className="main-menu"
        aria-label="Main menu"
        title="Main menu"
        aria-expanded={open}
        onClick={toggle}
      >
        <Icon name="menu" />
      </button>
      <h1>
        {showsBrandMark(pathname) ? (
          <Link to="/home" className="brand-link" aria-label="Tracepad">
            {narrow ? (
              <LogoMark size={32} />
            ) : (
              <>
                <LogoMark size={40} />
                <LogoWordmark height={22} />
              </>
            )}
          </Link>
        ) : (
          <span className="top-bar-title">{title}</span>
        )}
      </h1>
      {compact ? (
        <>
          <IconButton
            ref={searchButtonRef}
            className="header-button search-open-button"
            label="Search"
            icon="search"
            onClick={() => setSearchOpen(true)}
          />
          <SyncStatus iconOnly />
          {onBoard ? <RefreshButton /> : null}
          <HeaderMoreMenu board={onBoard ? board : null} />
        </>
      ) : (
        <>
          <SearchControls />
          <SyncStatus />
          {onBoard ? <RefreshButton /> : null}
          {onBoard && board ? (
            <>
              <SortMenu sort={board.sort} onSort={board.onSort} />
              <LayoutButton layout={board.layout} onLayout={board.onLayout} />
            </>
          ) : null}
          <SettingsMenu />
        </>
      )}
      <AccountMenu db={db} />
    </header>
  );
}

export function AppShell() {
  const [db, setDb] = useState<TracepadDatabase | null>(null);
  const [registration, setRegistration] = useState<UpdateRegistration | null>(
    null,
  );
  const hasController = useCallback(
    () =>
      "serviceWorker" in navigator &&
      navigator.serviceWorker.controller != null,
    [],
  );

  useEffect(() => watchAppShell(setRegistration), []);

  useEffect(() => {
    let active = true;
    void openTracepadDb()
      .then(async (opened) => {
        await startupLocalCleanup(opened);
        if (active) setDb(opened);
      })
      .catch(() => {
        // The heading still shows. Notes need the local database.
      });
    return () => {
      active = false;
    };
  }, []);

  return (
    <SideNamesProvider>
      <AuthProvider db={db}>
        <SyncProvider db={db}>
          <BoardSettingsProvider>
            <main>
              <ServiceWorkerUpdate
                registration={registration}
                hasController={hasController}
                onReload={reloadForUpdate}
              />
              <AppHeader db={db} />
              {db ? <Screens db={db} /> : null}
            </main>
          </BoardSettingsProvider>
        </SyncProvider>
      </AuthProvider>
    </SideNamesProvider>
  );
}
/** Starts over after a log out, so no screen keeps notes the wipe removed. */
function Screens({ db }: { db: TracepadDatabase }) {
  const { epoch } = useAuth();
  return (
    <Fragment key={epoch}>
      <ReminderRuntime db={db} />
      <AppRoutes db={db} />
    </Fragment>
  );
}
