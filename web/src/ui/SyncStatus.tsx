import { syncLabel, type SyncStatus as Status } from "../sync/status";
import { useSyncStatus } from "../sync/SyncProvider";
import "./sync-status.css";

function Glyph({ kind }: { kind: Status["kind"] }) {
  const paths: Record<Status["kind"], string> = {
    synced:
      "M19.35 10.04A7.49 7.49 0 0 0 12 4C9.11 4 6.6 5.64 5.35 8.04A5.994 5.994 0 0 0 0 14c0 3.31 2.69 6 6 6h13c2.76 0 5-2.24 5-5 0-2.64-2.05-4.78-4.65-4.96zM10 17l-3.5-3.5 1.41-1.41L10 14.17l4.59-4.58L16 11l-6 6z",
    syncing:
      "M12 4V1L8 5l4 4V6c3.31 0 6 2.69 6 6 0 1.01-.25 1.97-.7 2.8l1.46 1.46A7.93 7.93 0 0 0 20 12c0-4.42-3.58-8-8-8zm0 14c-3.31 0-6-2.69-6-6 0-1.01.25-1.97.7-2.8L5.24 7.74A7.93 7.93 0 0 0 4 12c0 4.42 3.58 8 8 8v3l4-4-4-4v3z",
    offline:
      "M19.35 10.04A7.49 7.49 0 0 0 12 4c-1.48 0-2.85.43-4.01 1.17l1.46 1.46a5.497 5.497 0 0 1 8.05 4.87v.5H19a3 3 0 0 1 1.28 5.71l1.43 1.43A4.98 4.98 0 0 0 24 15c0-2.64-2.05-4.78-4.65-4.96zM3 5.27l2.75 2.74A7.45 7.45 0 0 0 5.35 8.04 5.994 5.994 0 0 0 0 14c0 3.31 2.69 6 6 6h11.73l2 2L21 20.73 4.27 4 3 5.27z",
    waiting:
      "M19.35 10.04A7.49 7.49 0 0 0 12 4C9.11 4 6.6 5.64 5.35 8.04A5.994 5.994 0 0 0 0 14c0 3.31 2.69 6 6 6h13c2.76 0 5-2.24 5-5 0-2.64-2.05-4.78-4.65-4.96zM14 13v4h-4v-4H7l5-5 5 5h-3z",
    unreachable:
      "M19.35 10.04A7.49 7.49 0 0 0 12 4C9.11 4 6.6 5.64 5.35 8.04A5.994 5.994 0 0 0 0 14c0 3.31 2.69 6 6 6h13c2.76 0 5-2.24 5-5 0-2.64-2.05-4.78-4.65-4.96zM13 17h-2v-2h2v2zm0-4h-2V9h2v4z",
  };
  return (
    <svg
      viewBox="0 0 24 24"
      width="22"
      height="22"
      aria-hidden="true"
      focusable="false"
    >
      <path d={paths[kind]} fill="currentColor" />
    </svg>
  );
}

/**
 * A small cloud in the top bar. Hidden for a guest, who has no sync.
 * `iconOnly` drops the words on a narrow screen (task 37.11); the label stays the accessible name.
 */
export function SyncStatus({ iconOnly = false }: { iconOnly?: boolean } = {}) {
  const status = useSyncStatus();
  if (status == null) return null;
  const label = syncLabel(status);
  const showText = !iconOnly && (status.kind === "waiting" || status.kind === "unreachable");
  return (
    <span
      className={`sync-status sync-status-${status.kind}`}
      role="status"
      data-sync={status.kind}
      aria-label={label}
      title={label}
    >
      <Glyph kind={status.kind} />
      {showText ? <span className="sync-status-text">{label}</span> : null}
    </span>
  );
}
