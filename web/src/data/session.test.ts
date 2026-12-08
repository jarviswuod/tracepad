import { deleteDB } from "idb";
import { afterEach, describe, expect, it } from "vitest";
import { openTracepadDb, type TracepadDatabase } from "./db";
import { commitNoteText, ensureDeviceId } from "./notes";
import { countPendingOutbox } from "./outbox";
import {
  clearLocalData,
  getSignedInUserId,
  joinAccount,
  setSignedInUserId,
} from "./session";
import { createLabel } from "./labels";
import { listPendingOutbox } from "./outbox";
import type { Note, OutboxRow } from "../domain/types";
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

describe("joinAccount", () => {
  const NOTE = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
  async function guestNote() {
    const db = await open();
    const deviceId = await ensureDeviceId(db);
    await commitNoteText(db, {
      noteId: NOTE,
      deviceId,
      openedVersionId: null,
      opened: { title: null, body: null },
      next: { title: "Plans", body: "Written signed out" },
    });
    await createLabel(db, { name: "Home" });
    return db;
  }

  it("gives guest rows and pending outbox rows the user and keeps them pending", async () => {
    const db = await guestNote();
    const before = await listPendingOutbox(db);
    expect(before.length).toBeGreaterThan(0);
    expect(before.every((row) => row.userId == null)).toBe(true);
    expect((await db.get("notes", NOTE))?.userId).toBeNull();
    await joinAccount(db, "u1");
    expect((await db.get("notes", NOTE))?.userId).toBe("u1");
    expect((await db.getAll("labels")).every((l) => l.userId === "u1")).toBe(
      true,
    );
    const after = await listPendingOutbox(db);
    expect(after.map((row) => row.id)).toEqual(before.map((row) => row.id));
    expect(
      after.every((row) => row.userId === "u1" && row.status === "pending"),
    ).toBe(true);
    expect(await getSignedInUserId(db)).toBe("u1");
  });

  it("replaces nothing: text, versions and row ids stay as they were", async () => {
    const db = await guestNote();
    const note = (await db.get("notes", NOTE)) as Note;
    const versions = await db.getAll("noteVersions");
    await joinAccount(db, "u1");
    expect(await db.get("notes", NOTE)).toEqual({ ...note, userId: "u1" });
    expect(await db.getAll("noteVersions")).toEqual(versions);
  });

  it("leaves rows that already have a user, and sent outbox rows, alone", async () => {
    const db = await guestNote();
    const sent: OutboxRow = {
      id: "cccccccc-cccc-4ccc-8ccc-cccccccccccc",
      userId: null,
      entityType: "note",
      entityId: NOTE,
      op: "update",
      payload: {},
      createdAt: "2026-11-24T12:00:00.000Z",
      status: "sent",
      attempts: 1,
      lastError: null,
    };
    await db.put("outbox", sent);
    const other = (await db.get("notes", NOTE)) as Note;
    await db.put("notes", {
      ...other,
      id: "dddddddd-dddd-4ddd-8ddd-dddddddddddd",
      userId: "u2",
    });
    await joinAccount(db, "u1");
    expect((await db.get("outbox", sent.id))?.userId).toBeNull();
    expect(
      (await db.get("notes", "dddddddd-dddd-4ddd-8ddd-dddddddddddd"))?.userId,
    ).toBe("u2");
  });
});
