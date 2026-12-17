import {
  useEffect,
  useRef,
  useState,
  type KeyboardEvent,
  type ReactNode,
} from "react";
import { Link } from "react-router-dom";
import type { TracepadDatabase } from "../../data/db";
import { countPendingOutbox } from "../../data/outbox";
import { useSyncStatus } from "../../sync/SyncProvider";
import { syncLabel } from "../../sync/status";
import { Icon, IconButton } from "../../ui/icons";
import { useFitPopup } from "../../ui/popupPlacement";
import { ConfirmDialog } from "../trash/TrashUi";
import { useAuth } from "./AuthContext";

export function unsyncedMessage(count: number): string {
  return count === 1
    ? "1 change hasn't synced"
    : `${count} changes haven't synced`;
}

/** The first letter of the email, uppercase. Null when the email isn't known yet. */
function initial(email: string | null | undefined): string | null {
  const first = email?.trim().charAt(0);
  return first ? first.toUpperCase() : null;
}

/** The round letter, or the account icon while the email isn't known (offline after a reload). */
function Avatar({
  letter,
  className,
  children,
}: {
  letter: string | null;
  className: string;
  children?: ReactNode;
}) {
  return (
    <span className={`account-avatar ${className}`} aria-hidden="true">
      {letter ?? <Icon name="accountCircle" />}
      {children}
    </span>
  );
}

const FOCUSABLE = 'a[href], button:not([disabled]), [tabindex]:not([tabindex="-1"])';

/**
 * Keep's account button at the right end of the header. It opens a card with the email, the
 * sync state, Log out and Delete account, or Log in and Create account for a guest.
 */
export function AccountMenu({ db }: { db: TracepadDatabase | null }) {
  const { status, user, logout } = useAuth();
  const sync = useSyncStatus();
  const [open, setOpen] = useState(false);
  const [unsynced, setUnsynced] = useState<number | null>(null);
  const rootRef = useRef<HTMLDivElement>(null);
  const buttonRef = useRef<HTMLButtonElement>(null);
  const cardRef = useRef<HTMLDivElement>(null);
  // Task 37.12: the card stays on screen, 8px in from each edge.
  useFitPopup(rootRef, ":scope > .account-card", open);

  function close() {
    setOpen(false);
    setUnsynced(null);
    buttonRef.current?.focus();
  }

  // On open, focus moves into the card.
  useEffect(() => {
    if (!open) return;
    cardRef.current?.querySelector<HTMLElement>(FOCUSABLE)?.focus();
  }, [open]);

  // Esc or a click outside closes the card. While the log-out warning is up, it handles both.
  useEffect(() => {
    if (!open || unsynced != null) return;
    function shut(event: Event) {
      const target = event.target;
      if (!(target instanceof Node) || rootRef.current?.contains(target))
        return;
      event.preventDefault();
      event.stopPropagation();
      close();
    }
    function onKey(event: globalThis.KeyboardEvent) {
      if (event.key !== "Escape") return;
      event.preventDefault();
      event.stopPropagation();
      close();
    }
    document.addEventListener("pointerdown", shut, true);
    document.addEventListener("mousedown", shut, true);
    document.addEventListener("click", shut, true);
    document.addEventListener("keydown", onKey, true);
    return () => {
      document.removeEventListener("pointerdown", shut, true);
      document.removeEventListener("mousedown", shut, true);
      document.removeEventListener("click", shut, true);
      document.removeEventListener("keydown", onKey, true);
    };
  }, [open, unsynced]);

  /** Tab stays inside the card. */
  function onCardKey(event: KeyboardEvent<HTMLDivElement>) {
    if (event.key !== "Tab" || cardRef.current == null) return;
    const items = Array.from(
      cardRef.current.querySelectorAll<HTMLElement>(FOCUSABLE),
    );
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

  async function askToLogOut() {
    // Unsent changes are lost on log out, so say so first. This also holds while offline.
    const pending = db ? await countPendingOutbox(db) : 0;
    if (pending > 0) {
      setUnsynced(pending);
      return;
    }
    await logout();
    close();
  }

  function focusLogOut() {
    cardRef.current
      ?.querySelector<HTMLButtonElement>(".account-log-out")
      ?.focus();
  }

  if (status === "restoring") return null;

  const letter = initial(user?.email);
  const name =
    status === "guest"
      ? "Account"
      : status === "expired"
        ? "Account: please log in again"
        : `Account: ${user?.email ?? "signed in"}`;

  return (
    <div className="account-menu" ref={rootRef}>
      <button
        ref={buttonRef}
        type="button"
        className="account-button"
        aria-label={name}
        title={name}
        aria-haspopup="dialog"
        aria-expanded={open}
        onClick={() => (open ? close() : setOpen(true))}
      >
        {status === "guest" ? (
          <span className="account-guest-icon" aria-hidden="true">
            <Icon name="accountCircle" />
          </span>
        ) : (
          <Avatar letter={letter} className="account-avatar-small">
            {status === "expired" ? (
              <span className="account-expired-dot" />
            ) : null}
          </Avatar>
        )}
      </button>
      {open ? (
        <div
          ref={cardRef}
          className="account-card"
          role="dialog"
          aria-label="Account"
          onKeyDown={onCardKey}
        >
          <IconButton
            className="account-close"
            label="Close"
            icon="close"
            onClick={close}
          />
          {status === "guest" ? (
            <div className="account-card-body">
              <p className="account-card-title">Not signed in</p>
              <p className="account-card-hint">
                Your notes are saved in this browser. Log in to sync them with
                your other devices.
              </p>
              <div className="account-card-actions is-full">
                <Link
                  to="/login"
                  className="account-pill is-filled"
                  onClick={close}
                >
                  Log in
                </Link>
                <Link
                  to="/register"
                  className="account-pill is-outlined"
                  onClick={close}
                >
                  Create account
                </Link>
              </div>
            </div>
          ) : (
            <div className="account-card-body">
              <Avatar letter={letter} className="account-avatar-large" />
              {user?.email || status === "signedIn" ? (
                <p className="account-card-email">
                  {user?.email ?? "Signed in"}
                </p>
              ) : null}
              {status === "expired" ? (
                <p className="account-card-title is-expired">
                  Please log in again
                </p>
              ) : sync ? (
                <p className="account-card-sync">{syncLabel(sync)}</p>
              ) : null}
              <div className="account-card-actions">
                {status === "expired" ? (
                  <Link
                    to="/login"
                    className="account-pill is-filled"
                    onClick={close}
                  >
                    Log in
                  </Link>
                ) : null}
                <button
                  type="button"
                  className="account-pill is-outlined account-log-out"
                  onClick={() => void askToLogOut()}
                >
                  Log out
                </button>
              </div>
              {status === "signedIn" ? (
                <>
                  <hr className="account-card-divider" />
                  <Link
                    to="/delete-account"
                    className="account-delete"
                    onClick={close}
                  >
                    Delete account
                  </Link>
                </>
              ) : null}
            </div>
          )}
        </div>
      ) : null}
      {unsynced != null ? (
        <ConfirmDialog
          title={unsyncedMessage(unsynced)}
          body="Logging out now removes them from this device for good."
          confirmLabel="Log out anyway"
          onCancel={() => {
            setUnsynced(null);
            focusLogOut();
          }}
          onConfirm={() => {
            setUnsynced(null);
            void logout().then(close);
          }}
        />
      ) : null}
    </div>
  );
}
