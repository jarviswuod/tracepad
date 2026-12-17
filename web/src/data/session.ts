import type { Uuid } from "../domain/types";
import type { TracepadDatabase } from "./db";
import { ensureDeviceId } from "./notes";
/** The account this device is signed in to, or null for a guest. */
export async function getSignedInUserId(
  db: TracepadDatabase,
): Promise<Uuid | null> {
  const rows = await db.getAll("localSyncState");
  return rows[0]?.userId ?? null;
}
/** Remembers which account signed in on this device, so a reload knows to restore the session. */
export async function setSignedInUserId(
  db: TracepadDatabase,
  userId: Uuid | null,
): Promise<void> {
  const deviceId = await ensureDeviceId(db);
  const state = await db.get("localSyncState", deviceId);
  if (!state) return;
  await db.put("localSyncState", { ...state, userId });
}
/**
 * First sign-in on this device: the guest's rows join the account. Notes, labels, reminders and
 * pending outbox rows with no user get this one, and the device remembers the user. One
 * transaction, so a crash leaves either a guest or a member, never half of each. Nothing is
 * replaced, and a row that already has a user is left as it is. Sent outbox rows are history.
 * Syncing starts afterwards, when the app sees the signed-in state: push, then pull.
 */
export async function joinAccount(
  db: TracepadDatabase,
  userId: Uuid,
): Promise<void> {
  const deviceId = await ensureDeviceId(db);
  const tx = db.transaction(
    ["notes", "labels", "reminders", "outbox", "localSyncState"],
    "readwrite",
  );
  const writing = (async () => {
    for (const name of ["notes", "labels", "reminders"] as const) {
      const store = tx.objectStore(name);
      let cursor = await store.openCursor();
      while (cursor) {
        if (cursor.value.userId == null)
          await cursor.update({ ...cursor.value, userId });
        cursor = await cursor.continue();
      }
    }
    let rows = await tx
      .objectStore("outbox")
      .index("byStatusCreatedAt")
      .openCursor(IDBKeyRange.bound(["pending", ""], ["pending", "\uffff"]));
    while (rows) {
      if (rows.value.userId == null)
        await rows.update({ ...rows.value, userId });
      rows = await rows.continue();
    }
    const state = await tx.objectStore("localSyncState").get(deviceId);
    if (state) await tx.objectStore("localSyncState").put({ ...state, userId });
  })();
  const settled = tx.done.then(
    () => undefined,
    () => undefined,
  );
  try {
    await writing;
    await tx.done;
  } catch (error) {
    await settled;
    throw error;
  }
}

/**
 * Log out: every note, version, draft, label, reminder and outbox row leaves this device.
 * The device ID stays, with no user and the bookmark back at 0. All stores are cleared in one transaction.
 */
export async function clearLocalData(db: TracepadDatabase): Promise<void> {
  const deviceId = await ensureDeviceId(db);
  const names = [...db.objectStoreNames];
  const tx = db.transaction(names, "readwrite");
  await Promise.all(names.map((name) => tx.objectStore(name).clear()));
  await tx
    .objectStore("localSyncState")
    .put({ deviceId, userId: null, bookmark: 0, lastSyncAt: null });
  await tx.done;
}
