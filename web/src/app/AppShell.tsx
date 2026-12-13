import { Fragment, useCallback, useEffect, useState } from "react";
import { Link, useLocation } from "react-router-dom";
import { openTracepadDb, type TracepadDatabase } from "../data/db";
import { startupLocalCleanup } from "../data/notes";
import { AccountMenu } from "../features/auth/AccountMenu";
import { AuthProvider, useAuth } from "../features/auth/AuthContext";
import { barTitle, showsBrandMark } from "../features/board/viewPath";
import { ReminderRuntime } from "../features/reminders/ReminderRuntime";
import { SearchControls } from "../features/search/SearchControls";
import { reloadForUpdate, watchAppShell } from "../sw/register";
import { ServiceWorkerUpdate } from "../sw/UpdatePrompt";
import type { UpdateRegistration } from "../sw/updates";
import { Icon } from "../ui/icons";
import { LogoMark, LogoWordmark } from "../ui/Logo";
import { SettingsMenu } from "../ui/SettingsMenu";
import { SyncStatus } from "../ui/SyncStatus";
import { SyncProvider } from "../sync/SyncProvider";
import { SideNamesProvider, useSideNames } from "../ui/sideNames";
import { AppRoutes } from "./AppRoutes";
import "./app.css";

/** The menu button, the logo on Notes or the open view's name, and the search box, on one line. */
export function AppHeader({ db = null }: { db?: TracepadDatabase | null }) {
  const { pathname } = useLocation();
  const { open, toggle } = useSideNames();
  const title = barTitle(pathname);
  return (
    <header className="top-bar">
      <button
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
            <LogoMark size={40} />
            <LogoWordmark height={22} />
          </Link>
        ) : (
          <span className="top-bar-title">{title}</span>
        )}
      </h1>
      <SearchControls />
      <SyncStatus />
      <SettingsMenu />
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
          <main>
            <ServiceWorkerUpdate
              registration={registration}
              hasController={hasController}
              onReload={reloadForUpdate}
            />
            <AppHeader db={db} />
            {db ? <Screens db={db} /> : null}
          </main>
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
