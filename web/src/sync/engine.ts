import { ApiError, NetworkError, toApiError } from "../api/auth";
import { apiFetch } from "../api/http";
import type { TracepadDatabase } from "../data/db";
import { markOutboxSent, subscribeOutboxQueued } from "../data/outbox";
import { getSignedInUserId } from "../data/session";
import {
  applyPulledChanges,
  countWaiting,
  getLocalSyncState,
  listPushableOutbox,
  recordOutboxRejections,
  saveBookmark,
  type PulledChange,
} from "../data/sync";
import type { Uuid } from "../domain/types";
import { getEditorNote, pulledChanges, subscribeEditorClosed } from "./signals";
import { IDLE_SYNC_STATE, type SyncState } from "./status";
import { fromWireChange, toWireRow } from "./wire";

export const PUSH_BATCH_SIZE = 100;
export const PULL_PAGE_SIZE = 200;
export const SYNC_INTERVAL_MS = 30_000;
/** While a note is open, sync this often, so another device's draft shows as it is typed. */
export const OPEN_NOTE_SYNC_MS = 5_000;
export const BASE_DELAY_MS = 1_000;
export const MAX_DELAY_MS = 5 * 60_000;
/** A save is followed by a short pause, so a burst of saves makes one sync. */
const AFTER_SAVE_DELAY_MS = 300;

/** Why a sync was asked for. Coming online and the Refresh button skip any backoff wait. */
export type SyncTrigger =
  | "open"
  | "online"
  | "interval"
  | "save"
  | "editor-closed"
  | "retry"
  | "manual";

export type SyncEngineOptions = {
  db: TracepadDatabase;
  /** Sends a request to the server with the access token. */
  request?: (path: string, init?: RequestInit) => Promise<Response>;
  getOpenNoteId?: () => Uuid | null;
  isOnline?: () => boolean;
  now?: () => number;
  onPulled?: () => void;
  baseDelayMs?: number;
  maxDelayMs?: number;
  intervalMs?: number;
  openNoteIntervalMs?: number;
};

/** Milliseconds to wait after the nth failure in a row: 1, 2, 4, 8 and so on, up to the cap. */
export function backoffDelay(
  failures: number,
  baseMs = BASE_DELAY_MS,
  maxMs = MAX_DELAY_MS,
): number {
  if (failures <= 0) return 0;
  return Math.min(maxMs, baseMs * 2 ** (failures - 1));
}

type PushResponse = {
  accepted: { id: Uuid }[];
  rejected: { id: Uuid; message: string }[];
};
type PullResponse = { changes: unknown[]; bookmark: number; has_more: boolean };

export type SyncEngine = {
  getState(): SyncState;
  subscribe(listener: (state: SyncState) => void): () => void;
  /** Runs one push-then-pull now, unless it is waiting out a backoff. Resolves when it finishes. */
  sync(trigger: SyncTrigger): Promise<void>;
  /** Listens for online, offline, saves, the 30-second timer and the 5-second open-note timer, and runs a first sync. */
  start(): void;
  stop(): void;
};

export function createSyncEngine(options: SyncEngineOptions): SyncEngine {
  const { db } = options;
  const request = options.request ?? apiFetch;
  const getOpenNoteId = options.getOpenNoteId ?? getEditorNote;
  const isOnline = options.isOnline ?? (() => navigator.onLine);
  const now = options.now ?? Date.now;
  const onPulled = options.onPulled ?? pulledChanges;
  const baseDelay = options.baseDelayMs ?? BASE_DELAY_MS;
  const maxDelay = options.maxDelayMs ?? MAX_DELAY_MS;
  const intervalMs = options.intervalMs ?? SYNC_INTERVAL_MS;
  const openNoteIntervalMs = options.openNoteIntervalMs ?? OPEN_NOTE_SYNC_MS;

  let state: SyncState = { ...IDLE_SYNC_STATE, online: isOnline() };
  const listeners = new Set<(next: SyncState) => void>();
  let running: Promise<void> | null = null;
  let again = false;
  let failures = 0;
  let retryAt = 0;
  let stopped = true;
  let cleanups: (() => void)[] = [];
  let retryTimer: ReturnType<typeof setTimeout> | undefined;
  let saveTimer: ReturnType<typeof setTimeout> | undefined;

  function update(patch: Partial<SyncState>) {
    state = { ...state, ...patch };
    for (const listener of [...listeners]) listener(state);
  }

  async function refreshWaiting() {
    try {
      update({ waiting: await countWaiting(db) });
    } catch {
      // The database can close while the screen unmounts.
    }
  }

  async function push(deviceId: Uuid): Promise<void> {
    const rows = await listPushableOutbox(db);
    for (let start = 0; start < rows.length; start += PUSH_BATCH_SIZE) {
      const batch = rows.slice(start, start + PUSH_BATCH_SIZE);
      const response = await request("/sync/push", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          device_id: deviceId,
          rows: batch.map(toWireRow),
        }),
      });
      if (!response.ok) throw await toApiError(response);
      const body = (await response.json()) as PushResponse;
      await markOutboxSent(
        db,
        (body.accepted ?? []).map((accepted) => accepted.id),
      );
      await recordOutboxRejections(db, body.rejected ?? []);
    }
  }

  async function fetchPage(deviceId: Uuid, since: number): Promise<Response> {
    const query = new URLSearchParams({
      device_id: deviceId,
      since: String(since),
      limit: String(PULL_PAGE_SIZE),
    });
    return request(`/sync/pull?${query.toString()}`);
  }

  async function pull(deviceId: Uuid, userId: Uuid): Promise<void> {
    let since = (await getLocalSyncState(db)).bookmark;
    let startedOver = false;
    let received = false;
    for (;;) {
      const response = await fetchPage(deviceId, since);
      if (response.status === 410 && !startedOver) {
        const error = await toApiError(response);
        if (error.code !== "bookmark_too_old") throw error;
        // Download everything again. Applying keeps anything the device already has that is newer.
        startedOver = true;
        since = 0;
        continue;
      }
      if (!response.ok) throw await toApiError(response);
      const body = (await response.json()) as PullResponse;
      const changes = body.changes
        .map(fromWireChange)
        .filter((change): change is PulledChange => change != null);
      const applied = await applyPulledChanges(db, {
        changes,
        since,
        bookmark: body.bookmark,
        userId,
        openNoteId: getOpenNoteId(),
      });
      // The rows are committed. Only now is the bookmark saved.
      await saveBookmark(db, applied.bookmark, new Date(now()).toISOString());
      if (changes.length > 0) received = true;
      since = applied.bookmark;
      if (applied.deferred || !body.has_more) break;
    }
    if (received) onPulled();
  }

  async function cycle(): Promise<void> {
    const userId = await getSignedInUserId(db);
    if (userId == null) return;
    const { deviceId } = await getLocalSyncState(db);
    await push(deviceId);
    await pull(deviceId, userId);
  }

  function scheduleRetry() {
    if (stopped) return;
    clearTimeout(retryTimer);
    retryTimer = setTimeout(
      () => void sync("retry"),
      Math.max(0, retryAt - now()),
    );
  }

  function fail(error: unknown) {
    if (
      error instanceof ApiError &&
      (error.status === 401 || error.status === 403)
    ) {
      // Not a connection problem. The account menu asks the user to log in again.
      failures = 0;
      update({ unreachable: false });
      return;
    }
    const unreachable =
      error instanceof NetworkError ||
      (error instanceof ApiError && error.status >= 500);
    failures += 1;
    retryAt = now() + backoffDelay(failures, baseDelay, maxDelay);
    update({ unreachable });
    scheduleRetry();
  }

  async function runOnce(): Promise<void> {
    update({ syncing: true, online: isOnline() });
    try {
      do {
        again = false;
        await cycle();
      } while (again);
      failures = 0;
      retryAt = 0;
      update({ unreachable: false });
    } catch (error) {
      fail(error);
    } finally {
      update({ syncing: false });
      await refreshWaiting();
    }
  }

  function sync(trigger: SyncTrigger): Promise<void> {
    if (running) {
      again = true;
      return running;
    }
    if (!isOnline()) {
      update({ online: false });
      return refreshWaiting();
    }
    if (trigger === "online") {
      failures = 0;
      retryAt = 0;
    } else if (trigger !== "manual" && now() < retryAt) {
      return Promise.resolve();
    }
    running = runOnce().finally(() => {
      running = null;
    });
    return running;
  }

  function start() {
    if (!stopped) return;
    stopped = false;
    const onOnline = () => {
      update({ online: true });
      void sync("online");
    };
    const onOffline = () => update({ online: false });
    window.addEventListener("online", onOnline);
    window.addEventListener("offline", onOffline);
    const interval = setInterval(() => void sync("interval"), intervalMs);
    const openNoteInterval = setInterval(() => {
      if (getOpenNoteId() != null) void sync("interval");
    }, openNoteIntervalMs);
    const unsubscribeQueued = subscribeOutboxQueued(() => {
      clearTimeout(saveTimer);
      saveTimer = setTimeout(() => void sync("save"), AFTER_SAVE_DELAY_MS);
      void refreshWaiting();
    });
    const unsubscribeClosed = subscribeEditorClosed(
      () => void sync("editor-closed"),
    );
    cleanups = [
      () => window.removeEventListener("online", onOnline),
      () => window.removeEventListener("offline", onOffline),
      () => clearInterval(interval),
      () => clearInterval(openNoteInterval),
      unsubscribeQueued,
      unsubscribeClosed,
    ];
    void sync("open");
  }

  function stop() {
    stopped = true;
    clearTimeout(retryTimer);
    clearTimeout(saveTimer);
    for (const cleanup of cleanups) cleanup();
    cleanups = [];
  }

  return {
    getState: () => state,
    subscribe(listener) {
      listeners.add(listener);
      return () => {
        listeners.delete(listener);
      };
    },
    sync,
    start,
    stop,
  };
}
