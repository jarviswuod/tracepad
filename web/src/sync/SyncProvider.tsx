import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useRef,
  useState,
  type ReactNode,
} from "react";
import type { TracepadDatabase } from "../data/db";
import { useAuth } from "../features/auth/AuthContext";
import { createSyncEngine, type SyncEngine } from "./engine";
import {
  IDLE_SYNC_STATE,
  syncStatus,
  type SyncState,
  type SyncStatus,
} from "./status";

type SyncValue = {
  /** Null when there is no sync (guest, or before the account is known). */
  status: SyncStatus | null;
  /** Runs one sync now, for the Refresh button. Does nothing without an account. */
  syncNow: () => Promise<void>;
};

const NO_SYNC: SyncValue = { status: null, syncNow: () => Promise.resolve() };

const SyncContext = createContext<SyncValue>(NO_SYNC);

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
  const engineRef = useRef<SyncEngine | null>(null);
  useEffect(() => {
    if (!active) return;
    const engine = createSyncEngine({ db });
    engineRef.current = engine;
    setState(engine.getState());
    const unsubscribe = engine.subscribe(setState);
    engine.start();
    return () => {
      unsubscribe();
      engine.stop();
      if (engineRef.current === engine) engineRef.current = null;
    };
  }, [active, db]);
  const syncNow = useCallback(
    () => engineRef.current?.sync("manual") ?? Promise.resolve(),
    [],
  );
  const value: SyncValue = active
    ? { status: syncStatus(state), syncNow }
    : NO_SYNC;
  return (
    <SyncContext.Provider value={value}>
      {children}
    </SyncContext.Provider>
  );
}

/** The icon's state, or null when there is no sync (guest, or before the account is known). */
export function useSyncStatus(): SyncStatus | null {
  return useContext(SyncContext).status;
}

/** Runs one sync now. Resolves at once for a guest. */
export function useSyncNow(): () => Promise<void> {
  return useContext(SyncContext).syncNow;
}
