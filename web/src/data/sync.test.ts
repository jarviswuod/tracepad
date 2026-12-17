import { deleteDB } from "idb";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { Draft, Note } from "../domain/types";
import { fromWireChange } from "../sync/wire";
import { exchange, loadExchanges } from "../test/syncFixtures";
import { openTracepadDb, type TracepadDatabase } from "./db";
import { ensureDeviceId, saveDraft } from "./notes";
import { subscribeReminders } from "./reminders";
import {
  applyPulledChanges,
  countWaiting,
  getLocalSyncState,
  listPushableOutbox,
  saveBookmark,
  type PulledChange,
} from "./sync";

const NOTE = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
const LABEL = "cccccccc-cccc-4ccc-8ccc-cccccccccccc";
let counter = 0;
const names: string[] = [];
const opened: TracepadDatabase[] = [];

async function open() {
  const name = `tracepad-datasync-${++counter}-${crypto.randomUUID()}`;
  names.push(name);
  const db = await openTracepadDb(name);
  opened.push(db);
  return db;
}

afterEach(async () => {
  for (const db of opened.splice(0)) db.close();
  for (const name of names.splice(0)) await deleteDB(name);
});

const fixtureChanges: PulledChange[] = loadExchanges("pull")
  .filter((item) => item.status === 200)
  .flatMap((item) => item.response.body.changes as unknown[])
  .map((wire) => fromWireChange(wire)!);

function change(seq: number): PulledChange {
  return fixtureChanges.find((item) => item.seq === seq)!;
}

function apply(
  db: TracepadDatabase,
  changes: PulledChange[],
  extra: { since?: number; bookmark?: number; openNoteId?: string | null } = {},
) {
  return applyPulledChanges(db, {
    changes,
    since: extra.since ?? 0,
    bookmark: extra.bookmark ?? changes.at(-1)?.seq ?? 0,
    userId: "user-1",
    openNoteId: extra.openNoteId ?? null,
  });
}

function localNote(patch: Partial<Note>): Note {
  return {
    id: NOTE,
    userId: "user-1",
    currentVersionId: "v-local",
    isPinned: false,
    isArchived: false,
    color: null,
    trashedAt: null,
    sortPosition: 7,
    createdAt: "2025-03-01T08:00:00.000Z",
    updatedAt: "2025-03-01T08:00:00.000Z",
    serverUpdatedAt: null,
    ...patch,
  };
}

describe("applyPulledChanges", () => {
  it("writes every row in one transaction, or none", async () => {
    const db = await open();
    const broken = {
      ...change(2),
      record: { ...(change(2) as { record: object }).record, id: undefined },
    } as unknown as PulledChange;
    await expect(
      apply(db, [change(1), change(3), broken]),
    ).rejects.toBeDefined();
    expect(await db.getAll("noteVersions")).toHaveLength(0);
    expect(await db.getAll("labels")).toHaveLength(0);
  });

  it("applies a row older in seq when it is newer than the local copy", async () => {
    const db = await open();
    await db.put("notes", localNote({ updatedAt: "2025-02-01T00:00:00.000Z" }));
    // seq 8 is the pin from the fixture, updated_at 2025-03-01. The device is already past it in seq.
    await apply(db, [change(8)], { since: 20, bookmark: 20 });
    expect(await db.get("notes", NOTE)).toMatchObject({
      isPinned: true,
      sortPosition: 7,
      serverUpdatedAt: change(8).receivedAt,
    });
  });

  it("leaves a local note alone when the server received its copy later", async () => {
    const db = await open();
    await db.put(
      "notes",
      localNote({
        serverUpdatedAt: "2025-03-05T00:00:00.000Z",
        isPinned: false,
      }),
    );
    await apply(db, [change(8)]);
    expect(await db.get("notes", NOTE)).toMatchObject({
      isPinned: false,
      currentVersionId: "v-local",
    });
  });

  it("follows server receive time, not the device clock", async () => {
    const db = await open();
    // The device's clock is ahead, so its note looks newer. The server received the pin later.
    await db.put(
      "notes",
      localNote({
        updatedAt: "2030-01-01T00:00:00.000Z",
        serverUpdatedAt: "2025-03-01T08:05:01.000Z",
      }),
    );
    await apply(db, [change(8)]);
    expect(await db.get("notes", NOTE)).toMatchObject({ isPinned: true });
  });

  it("keeps a note change this device hasn't sent yet", async () => {
    const db = await open();
    await db.put("notes", localNote({ isPinned: false }));
    await db.put("outbox", {
      id: "pending-1",
      userId: "user-1",
      entityType: "note",
      entityId: NOTE,
      op: "update",
      payload: localNote({ isPinned: false }),
      createdAt: "2025-03-01T08:00:00.000Z",
      status: "pending",
      attempts: 0,
      lastError: null,
    });
    await apply(db, [change(8)]);
    expect(await db.get("notes", NOTE)).toMatchObject({ isPinned: false });
  });

  it("compares instants, not text, when the precision differs", async () => {
    const db = await open();
    // "2025-03-01T08:05:01.500Z" is later than "2025-03-01T08:05:01Z" although "." sorts before "Z".
    await db.put(
      "notes",
      localNote({ serverUpdatedAt: "2025-03-01T08:05:01.500Z", color: "red" }),
    );
    await apply(db, [change(2)]);
    expect(await db.get("notes", NOTE)).toMatchObject({ color: "red" });
  });

  it("never changes a version it already has", async () => {
    const db = await open();
    await apply(db, [change(1)]);
    const version = (await db.getAll("noteVersions"))[0];
    await db.put("noteVersions", {
      ...version,
      body: "edited",
      receivedAt: null,
    });
    await apply(db, [change(1)]);
    expect(await db.get("noteVersions", version.id)).toMatchObject({
      body: "edited",
      receivedAt: change(1).receivedAt,
    });
  });

  it("removes a note and everything on it for a purge", async () => {
    const db = await open();
    await apply(
      db,
      fixtureChanges.filter((item) => item.seq <= 8),
    );
    expect(await db.getAll("noteVersions")).toHaveLength(1);
    const purge = {
      ...change(9),
      entityId: NOTE,
      noteId: NOTE,
    } as PulledChange;
    await apply(db, [purge]);
    for (const store of [
      "notes",
      "noteVersions",
      "checklistTicks",
      "historyEvents",
      "noteLabels",
      "reminders",
    ] as const) {
      expect(await db.getAll(store)).toHaveLength(0);
    }
    expect(await db.get("labels", LABEL)).toBeDefined();
  });

  it("removes a deleted label and its links", async () => {
    const db = await open();
    await apply(
      db,
      fixtureChanges.filter((item) => item.seq <= 4),
    );
    expect(await db.getAll("noteLabels")).toHaveLength(1);
    await apply(db, [
      {
        seq: 30,
        entityId: LABEL,
        noteId: null,
        receivedAt: "2025-03-04T00:00:00Z",
        op: "delete",
        entityType: "label",
        record: null,
      },
    ]);
    expect(await db.getAll("labels")).toHaveLength(0);
    expect(await db.getAll("noteLabels")).toHaveLength(0);
  });

  describe("drafts", () => {
    const LAPTOP = "11111111-1111-4111-8111-111111111111";

    function laptopDraft(body: string, updatedAt: string): Draft {
      return {
        noteId: NOTE,
        deviceId: LAPTOP,
        baseVersionId: null,
        kind: "text",
        title: "Groceries",
        body,
        checklistItems: null,
        updatedAt,
      };
    }

    function draftRow(
      seq: number,
      record: Draft,
      deviceName = "Laptop",
    ): PulledChange {
      return {
        seq,
        entityId: record.noteId,
        noteId: record.noteId,
        receivedAt: "2025-03-04T00:00:00Z",
        deviceId: record.deviceId,
        deviceName,
        op: "update",
        entityType: "draft",
        record,
      };
    }

    function draftDelete(seq: number, deviceId: string): PulledChange {
      return {
        seq,
        entityId: NOTE,
        noteId: NOTE,
        receivedAt: "2025-03-04T00:00:00Z",
        deviceId,
        deviceName: "Laptop",
        op: "delete",
        entityType: "draft",
        record: null,
      };
    }

    it("stores another device's draft with that device's name", async () => {
      const db = await open();
      await apply(db, [draftRow(31, laptopDraft("Milk", "2025-03-04T00:00:00Z"))]);
      expect(await db.get("drafts", [NOTE, LAPTOP])).toMatchObject({
        body: "Milk",
      });
      expect(await db.get("devices", LAPTOP)).toEqual({
        id: LAPTOP,
        name: "Laptop",
      });
    });

    it("applies another device's draft of the open note and does not hold the bookmark back", async () => {
      const db = await open();
      const result = await apply(
        db,
        [draftRow(31, laptopDraft("Milk", "2025-03-04T00:00:00Z"))],
        { openNoteId: NOTE },
      );
      expect(result).toEqual({ bookmark: 31, deferred: false });
      expect(await db.get("drafts", [NOTE, LAPTOP])).toBeDefined();
    });

    it("keeps one draft per device and never replaces this device's own draft", async () => {
      const db = await open();
      const own = await ensureDeviceId(db);
      await saveDraft(db, {
        noteId: NOTE,
        deviceId: own,
        baseVersionId: null,
        title: "Groceries",
        body: "Mine",
        now: "2025-03-04T00:00:00.000Z",
      });
      await apply(db, [
        draftRow(31, laptopDraft("Laptop's", "2025-03-04T00:00:01Z")),
        // This device's own draft coming back from the server, older than what it holds now.
        draftRow(32, { ...laptopDraft("Old copy", "2025-03-03T00:00:00Z"), deviceId: own }),
        draftDelete(33, own),
      ]);
      expect((await db.get("drafts", [NOTE, own]))?.body).toBe("Mine");
      expect((await db.get("drafts", [NOTE, LAPTOP]))?.body).toBe("Laptop's");
    });

    it("keeps the newer draft when an older copy arrives", async () => {
      const db = await open();
      await apply(db, [
        draftRow(31, laptopDraft("newer", "2025-03-04T00:00:02Z")),
        draftRow(32, laptopDraft("older", "2025-03-04T00:00:01Z")),
      ]);
      expect((await db.get("drafts", [NOTE, LAPTOP]))?.body).toBe("newer");
    });

    it("removes only the draft of the device that deleted it", async () => {
      const db = await open();
      const PHONE = "22222222-2222-4222-8222-222222222222";
      await apply(db, [
        draftRow(31, laptopDraft("Laptop's", "2025-03-04T00:00:00Z")),
        draftRow(32, { ...laptopDraft("Phone's", "2025-03-04T00:00:00Z"), deviceId: PHONE }, "Phone"),
      ]);
      await apply(db, [draftDelete(33, LAPTOP)], { openNoteId: NOTE });
      expect(await db.get("drafts", [NOTE, LAPTOP])).toBeUndefined();
      expect((await db.get("drafts", [NOTE, PHONE]))?.body).toBe("Phone's");
    });
  });

  it("tells the reminder timers to re-read when a reminder row arrives", async () => {
    const db = await open();
    const heard = vi.fn();
    const unsubscribe = subscribeReminders(heard);
    await apply(db, [change(6)]);
    unsubscribe();
    expect(heard).toHaveBeenCalled();
  });

  it("holds back every row for the open note and stops the bookmark before the first", async () => {
    const db = await open();
    const result = await apply(
      db,
      fixtureChanges.filter((item) => item.seq >= 3 && item.seq <= 8),
      {
        since: 2,
        bookmark: 8,
        openNoteId: NOTE,
      },
    );
    expect(result).toEqual({ bookmark: 4 - 1, deferred: true });
    // Seq 3 is a label, which applies. Seq 4 onward belong to the note.
    expect(await db.getAll("labels")).toHaveLength(1);
    expect(await db.getAll("noteLabels")).toHaveLength(0);
    expect(await db.getAll("checklistTicks")).toHaveLength(0);
    expect(await db.getAll("reminders")).toHaveLength(0);
    expect(await db.getAll("notes")).toHaveLength(0);
  });

  it("keeps the open note when a purge arrives for it", async () => {
    const db = await open();
    await db.put("notes", localNote({}));
    const purge = {
      ...change(9),
      entityId: NOTE,
      noteId: NOTE,
    } as PulledChange;
    const result = await apply(db, [purge], {
      since: 8,
      bookmark: 9,
      openNoteId: NOTE,
    });
    expect(result).toEqual({ bookmark: 8, deferred: true });
    expect(await db.get("notes", NOTE)).toBeDefined();
  });

  it("reports the server bookmark when nothing is held back", async () => {
    const db = await open();
    expect(await apply(db, [change(3)], { bookmark: 5 })).toEqual({
      bookmark: 5,
      deferred: false,
    });
  });

  it("applies a conflict but never reopens a resolved one", async () => {
    const db = await open();
    const pulled = exchange(
      "conflict",
      "laptop pulls the conflict",
    ).response.body.changes.map(fromWireChange) as PulledChange[];
    const conflict = pulled.find((item) => item.entityType === "conflict")!;
    await apply(db, [conflict]);
    const stored = (await db.getAll("conflicts"))[0];
    await db.put("conflicts", {
      ...stored,
      resolvedAt: "2025-03-04T00:00:00Z",
      chosenVersionId: stored.mergedVersionId,
    });
    await apply(db, [conflict]);
    expect((await db.getAll("conflicts"))[0].resolvedAt).toBe(
      "2025-03-04T00:00:00Z",
    );
  });
});

describe("sync state and the outbox", () => {
  it("saves the bookmark and the time of the last sync", async () => {
    const db = await open();
    await saveBookmark(db, 12, "2025-03-04T00:00:00.000Z");
    expect(await getLocalSyncState(db)).toMatchObject({
      bookmark: 12,
      lastSyncAt: "2025-03-04T00:00:00.000Z",
    });
  });

  it("lists pending rows oldest first, and a draft only once its note exists here", async () => {
    const db = await open();
    const base = {
      userId: null,
      op: "create" as const,
      payload: {},
      attempts: 0,
      lastError: null,
    };
    await db.put("outbox", {
      ...base,
      id: "b",
      entityType: "label",
      entityId: "l",
      createdAt: "2025-03-02T00:00:00Z",
      status: "pending",
    });
    await db.put("outbox", {
      ...base,
      id: "a",
      entityType: "label",
      entityId: "l",
      createdAt: "2025-03-01T00:00:00Z",
      status: "pending",
    });
    await db.put("outbox", {
      ...base,
      id: "d",
      entityType: "draft",
      entityId: "n",
      createdAt: "2025-03-01T00:00:00Z",
      status: "pending",
    });
    await db.put("outbox", {
      ...base,
      id: "s",
      entityType: "label",
      entityId: "l",
      createdAt: "2025-03-01T00:00:00Z",
      status: "sent",
    });
    expect((await listPushableOutbox(db)).map((row) => row.id)).toEqual([
      "a",
      "b",
    ]);
    expect(await countWaiting(db)).toBe(2);

    await db.put("notes", localNote({ id: "n" }));
    expect((await listPushableOutbox(db)).map((row) => row.id)).toEqual([
      "a",
      "d",
      "b",
    ]);
  });
});
