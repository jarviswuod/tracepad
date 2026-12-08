import {
  createContext,
  useContext,
  useEffect,
  useState,
  type ReactNode,
} from "react";
import type { TracepadDatabase } from "../data/db";
import { useAuth } from "../features/auth/AuthContext";
import { createSyncEngine } from "./engine";
import {
  IDLE_SYNC_STATE,
  syncStatus,
  type SyncState,
  type SyncStatus,
} from "./status";

const SyncContext = createContext<SyncStatus | null>(null);

/** Runs sync while an account is signed in and the app is open. A guest has no sync. */
export function SyncProvider({
  db,
  children,
}: {
  db: TracepadDatabase | null;
  children: ReactNode;
}) {
  const { status } = useAuth();
  const [state, setState] = useState<SyncState>(IDLE_SYNC_STATE);
  const active = db != null && status === "signedIn";
  useEffect(() => {
    if (!active) return;
    const engine = createSyncEngine({ db });
    setState(engine.getState());
    const unsubscribe = engine.subscribe(setState);
    engine.start();
    return () => {
      unsubscribe();
      engine.stop();
    };
  }, [active, db]);
  return (
    <SyncContext.Provider value={active ? syncStatus(state) : null}>
      {children}
    </SyncContext.Provider>
  );
}

/** The icon's state, or null when there is no sync (guest, or before the account is known). */
export function useSyncStatus(): SyncStatus | null {
  return useContext(SyncContext);
}
