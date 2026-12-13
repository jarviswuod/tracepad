import { useSyncNow, useSyncStatus } from "../sync/SyncProvider";
import { IconButton } from "./icons";
import "./refresh-button.css";

/** Keep's Refresh in the header: one sync now. Hidden for a guest, who has no sync. */
export function RefreshButton() {
  const status = useSyncStatus();
  const syncNow = useSyncNow();
  if (status == null) return null;
  const syncing = status.kind === "syncing";
  return (
    <IconButton
      className={
        syncing ? "header-button refresh-button is-syncing" : "header-button refresh-button"
      }
      label="Refresh"
      icon="refresh"
      disabled={syncing || status.kind === "offline"}
      onClick={() => void syncNow()}
    />
  );
}
