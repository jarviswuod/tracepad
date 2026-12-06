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
