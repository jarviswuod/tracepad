import { deleteDB } from "idb";
import { afterEach, describe, expect, it } from "vitest";
import { openTracepadDb, type TracepadDatabase } from "./db";
import { commitNoteText, ensureDeviceId } from "./notes";
import { countPendingOutbox } from "./outbox";
import {
  clearLocalData,
  getSignedInUserId,
  setSignedInUserId,
} from "./session";
const opened: TracepadDatabase[] = [];
const names: string[] = [];
async function open() {
  const name = `tracepad-session-${crypto.randomUUID()}`;
  names.push(name);
  const db = await openTracepadDb(name);
  opened.push(db);
  return db;
}
afterEach(async () => {
  opened.splice(0).forEach((db) => db.close());
  await Promise.all(names.splice(0).map((name) => deleteDB(name)));
});
describe("signed-in account on the device", () => {
  it("is a guest at first, then remembers the account", async () => {
    const db = await open();
    expect(await getSignedInUserId(db)).toBeNull();
    await setSignedInUserId(db, "u1");
    expect(await getSignedInUserId(db)).toBe("u1");
    expect(await db.getAll("localSyncState")).toHaveLength(1);
  });
});
describe("clearLocalData", () => {
  it("removes notes, versions and outbox rows, and keeps the device id as a guest", async () => {
    const db = await open();
    const deviceId = await ensureDeviceId(db);
    await setSignedInUserId(db, "u1");
    await commitNoteText(db, {
      noteId: "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
      deviceId,
      openedVersionId: null,
      opened: { title: null, body: null },
      next: { title: "Plans", body: "Buy milk" },
    });
    expect(await db.count("notes")).toBe(1);
    expect(await countPendingOutbox(db)).toBeGreaterThan(0);

    await clearLocalData(db);

    for (const store of [
      "notes",
      "noteVersions",
      "drafts",
      "outbox",
      "labels",
      "reminders",
    ] as const) {
      expect(await db.count(store)).toBe(0);
    }
    expect(await db.getAll("localSyncState")).toEqual([
      { deviceId, userId: null, bookmark: 0, lastSyncAt: null },
    ]);
  });
});
