/** What the sync icon shows. */
export type SyncStatus =
  | { kind: "synced" }
  | { kind: "syncing" }
  | { kind: "offline" }
  | { kind: "waiting"; count: number }
  | { kind: "unreachable" };

export type SyncState = {
  syncing: boolean;
  online: boolean;
  /** The last attempt could not reach the server. Cleared by the next success. */
  unreachable: boolean;
  /** Outbox rows the server has not accepted yet. */
  waiting: number;
};

export const IDLE_SYNC_STATE: SyncState = {
  syncing: false,
  online: true,
  unreachable: false,
  waiting: 0,
};

export function syncStatus(state: SyncState): SyncStatus {
  if (state.syncing) return { kind: "syncing" };
  if (!state.online) return { kind: "offline" };
  if (state.unreachable) return { kind: "unreachable" };
  if (state.waiting > 0) return { kind: "waiting", count: state.waiting };
  return { kind: "synced" };
}

export function syncLabel(status: SyncStatus): string {
  switch (status.kind) {
    case "synced":
      return "Synced";
    case "syncing":
      return "Syncing";
    case "offline":
      return "Offline";
    case "waiting":
      return `${status.count} waiting`;
    case "unreachable":
      return "Can't reach server";
  }
}
