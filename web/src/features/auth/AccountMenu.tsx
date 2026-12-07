import { useState } from "react";
import { Link } from "react-router-dom";
import type { TracepadDatabase } from "../../data/db";
import { countPendingOutbox } from "../../data/outbox";
import { ConfirmDialog } from "../trash/TrashUi";
import { useAuth } from "./AuthContext";
export function unsyncedMessage(count: number): string {
  return count === 1
    ? "1 change hasn't synced"
    : `${count} changes haven't synced`;
}
/** Top-bar entry to the account: Log in for a guest, the email and Log out once signed in. */
export function AccountMenu({ db }: { db: TracepadDatabase | null }) {
  const { status, user, logout } = useAuth();
  const [unsynced, setUnsynced] = useState<number | null>(null);
  async function askToLogOut() {
    // Unsent changes are lost on log out, so say so first. This also holds while offline.
    const pending = db ? await countPendingOutbox(db) : 0;
    if (pending > 0) setUnsynced(pending);
    else await logout();
  }
  if (status === "restoring") return null;
  if (status === "guest") {
    return (
      <nav className="account-menu" aria-label="Account">
        <Link to="/login">Log in</Link>
      </nav>
    );
  }
  return (
    <nav className="account-menu" aria-label="Account">
      {status === "expired" ? (
        <Link to="/login">Please log in again</Link>
      ) : (
        <span className="account-email">{user?.email ?? "Signed in"}</span>
      )}
      {status === "signedIn" ? (
        <Link to="/delete-account">Delete account</Link>
      ) : null}
      <button type="button" onClick={() => void askToLogOut()}>
        Log out
      </button>
      {unsynced != null ? (
        <ConfirmDialog
          title={unsyncedMessage(unsynced)}
          body="Logging out now removes them from this device for good."
          confirmLabel="Log out anyway"
          onCancel={() => setUnsynced(null)}
          onConfirm={() => {
            setUnsynced(null);
            void logout();
          }}
        />
      ) : null}
    </nav>
  );
}
