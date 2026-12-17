import { deleteDB } from "idb";
import { afterEach, describe, expect, it } from "vitest";
import type { Note, NoteVersion } from "../domain/types";
import { fromWireChange } from "../sync/wire";
import { exchange } from "../test/syncFixtures";
import { getOpenConflict, pickConflictVersion } from "./conflicts";
import { openTracepadDb, type TracepadDatabase } from "./db";
import { listBoard } from "./notes";
import { applyPulledChanges, type PulledChange } from "./sync";

// The note, devices and versions of contract/fixtures/conflict.json.
const NOTE = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
const LAPTOP = "11111111-1111-4111-8111-111111111111";
const PHONE = "22222222-2222-4222-8222-222222222222";
const V1 = "bbbbbbb1-bbbb-4bbb-8bbb-bbbbbbbbbbbb";
const V2 = "bbbbbbb2-bbbb-4bbb-8bbb-bbbbbbbbbbbb";
const V3 = "bbbbbbb3-bbbb-4bbb-8bbb-bbbbbbbbbbbb";

let counter = 0;
const names: string[] = [];
const opened: TracepadDatabase[] = [];

async function open() {
  const name = `tracepad-conflicts-${++counter}-${crypto.randomUUID()}`;
  names.push(name);
  const db = await openTracepadDb(name);
  opened.push(db);
  return db;
}

afterEach(async () => {
  for (const db of opened.splice(0)) db.close();
  for (const name of names.splice(0)) await deleteDB(name);
});

function version(
  id: string,
  parent: string | null,
  deviceId: string,
  body: string,
  receivedAt: string | null,
) {
  return {
    id,
    noteId: NOTE,
    parentVersionId: parent,
    deviceId,
    kind: "text",
    title: "Groceries",
    body,
    checklistItems: null,
    createdAt: "2025-03-03T10:00:00Z",
    receivedAt,
  } satisfies NoteVersion;
}

function note(patch: Partial<Note> = {}): Note {
  return {
    id: NOTE,
    userId: "user-1",
    currentVersionId: V1,
    isPinned: false,
    isArchived: false,
    color: null,
    trashedAt: null,
    sortPosition: null,
    createdAt: "2025-03-01T08:00:00Z",
    updatedAt: "2025-03-01T08:00:00Z",
    serverUpdatedAt: "2025-03-01T08:05:00Z",
    ...patch,
  };
}

/** A device that holds V1 and has the note pointing at `current`, with its own offline edit stored. */
async function device(current: string, own?: NoteVersion) {
  const db = await open();
  await db.put(
    "noteVersions",
    version(V1, null, LAPTOP, "Milk\nEggs", "2025-03-01T08:05:00Z"),
  );
  if (own) await db.put("noteVersions", own);
  await db.put("notes", note({ currentVersionId: current }));
  return db;
}

/** The rows the laptop pulls in the fixture: the phone's V3, then the conflict. */
function pulledConflict(): PulledChange[] {
  return exchange(
    "conflict",
    "laptop pulls the conflict",
  ).response.body.changes.map((wire: unknown) => fromWireChange(wire)!);
}

/** The laptop's V2 as every other device pulls it. */
function pulledLaptopEdit(): PulledChange {
  const row = exchange("conflict", "laptop comes online first").request.body!
    .rows[0];
  return fromWireChange({
    ...row,
    seq: 10,
    row_id: row.id,
    device_id: LAPTOP,
    received_at: "2025-03-03T10:00:01Z",
  })!;
}

function pulledPick(chosen: string, seq: number): PulledChange {
  const row = exchange("conflict", "later pick resolves it").request.body!
    .rows[0];
  return fromWireChange({
    ...row,
    payload: { ...row.payload, chosen_version_id: chosen },
    seq,
    row_id: crypto.randomUUID(),
    device_id: LAPTOP,
    received_at: `2025-03-03T12:00:0${seq % 10}Z`,
  })!;
}

function apply(db: TracepadDatabase, changes: PulledChange[]) {
  return applyPulledChanges(db, {
    changes,
    since: 0,
    bookmark: changes.at(-1)?.seq ?? 0,
    userId: "user-1",
    openNoteId: null,
  });
}

async function current(db: TracepadDatabase) {
  return (await db.get("notes", NOTE))?.currentVersionId;
}

describe("pulling a conflict", () => {
  it("on the device whose edit merged: the text stays, the conflict is stored, and the card gets a badge", async () => {
    const laptop = await device(
      V2,
      version(V2, V1, LAPTOP, "Milk\nEggs\nBread", "2025-03-03T10:00:01Z"),
    );
    await apply(laptop, pulledConflict());

    expect(await current(laptop)).toBe(V2);
    expect(await laptop.count("noteVersions")).toBe(3);
    const [card] = await listBoard(laptop, {
      view: { kind: "notes" },
      sort: "edited",
    });
    expect(card.version.id).toBe(V2);
    expect(card.conflictId).toBe("12121212-1212-4212-8212-121212121212");
  });

  it("on the device whose edit came later: the merged edit becomes current and its own edit is kept", async () => {
    const phone = await device(
      V3,
      version(V3, V1, PHONE, "Milk\nEggs\nTea", null),
    );
    await apply(phone, [pulledLaptopEdit()]);
    // V2 was built on V1, which this device no longer shows. It waits for the server's conflict row.
    expect(await current(phone)).toBe(V3);

    await apply(phone, pulledConflict());
    expect(await current(phone)).toBe(V2);
    expect((await phone.get("noteVersions", V3))?.receivedAt).toBe(
      "2025-03-03T11:00:01Z",
    );
    const compare = await getOpenConflict(phone, NOTE);
    expect(compare?.merged.id).toBe(V2);
    expect(compare?.conflicting.id).toBe(V3);
  });

  it("an edit built on the current version moves the pointer, and the note stays in the trash", async () => {
    const db = await device(V1);
    await db.put(
      "notes",
      note({
        trashedAt: "2025-03-03T09:00:00Z",
        serverUpdatedAt: "2025-03-03T09:00:01Z",
      }),
    );
    await apply(db, [pulledLaptopEdit()]);
    expect(await db.get("notes", NOTE)).toMatchObject({
      currentVersionId: V2,
      trashedAt: "2025-03-03T09:00:00Z",
    });
  });

  it("a pick moves the pointer, and the later pick wins in receive order", async () => {
    const laptop = await device(
      V2,
      version(V2, V1, LAPTOP, "Milk\nEggs\nBread", "2025-03-03T10:00:01Z"),
    );
    await apply(laptop, pulledConflict());
    await apply(laptop, [pulledPick(V3, 14)]);
    expect(await current(laptop)).toBe(V3);
    await apply(laptop, [pulledPick(V2, 15)]);
    expect(await current(laptop)).toBe(V2);
    expect(await getOpenConflict(laptop, NOTE)).toBeNull();
    expect(await laptop.count("noteVersions")).toBe(3);
  });

  it("an older unresolved copy does not reopen a pick", async () => {
    const laptop = await device(
      V2,
      version(V2, V1, LAPTOP, "Milk\nEggs\nBread", "2025-03-03T10:00:01Z"),
    );
    await apply(laptop, [...pulledConflict(), pulledPick(V3, 14)]);
    await apply(laptop, pulledConflict());
    expect(await current(laptop)).toBe(V3);
    expect(await getOpenConflict(laptop, NOTE)).toBeNull();
  });
});

describe("pickConflictVersion", () => {
  async function withConflict() {
    const db = await device(
      V2,
      version(V2, V1, LAPTOP, "Milk\nEggs\nBread", "2025-03-03T10:00:01Z"),
    );
    await apply(db, pulledConflict());
    const compare = await getOpenConflict(db, NOTE);
    if (!compare) throw new Error("expected a conflict");
    return { db, conflict: compare.conflict };
  }

  it("moves the pointer, keeps both versions, adds a history entry and queues the pick", async () => {
    const { db, conflict } = await withConflict();
    const now = "2025-03-03T12:00:00.000Z";
    expect(
      await pickConflictVersion(db, {
        conflictId: conflict.id,
        chosenVersionId: V3,
        deviceId: LAPTOP,
        now,
      }),
    ).toBe(true);

    expect(await current(db)).toBe(V3);
    expect(await db.count("noteVersions")).toBe(3);
    const stored = await db.get("conflicts", conflict.id);
    expect(stored).toMatchObject({ resolvedAt: now, chosenVersionId: V3 });
    const events = await db.getAll("historyEvents");
    expect(events.map((event) => event.type)).toEqual(["conflict_resolved"]);
    const rows = await db.getAll("outbox");
    expect(rows).toHaveLength(1);
    expect(rows[0]).toMatchObject({
      entityType: "conflict",
      entityId: conflict.id,
      op: "update",
      payload: stored,
      status: "pending",
    });
    const [card] = await listBoard(db, {
      view: { kind: "notes" },
      sort: "edited",
    });
    expect(card.conflictId).toBeNull();
    expect(card.version.id).toBe(V3);
  });

  it("picking the merged edit keeps it current and still resolves the conflict", async () => {
    const { db, conflict } = await withConflict();
    await pickConflictVersion(db, {
      conflictId: conflict.id,
      chosenVersionId: V2,
      deviceId: LAPTOP,
    });
    expect(await current(db)).toBe(V2);
    expect(await getOpenConflict(db, NOTE)).toBeNull();
  });

  it("leaves a resolved conflict, a missing one, or a version outside it alone", async () => {
    const { db, conflict } = await withConflict();
    expect(
      await pickConflictVersion(db, {
        conflictId: conflict.id,
        chosenVersionId: V1,
        deviceId: LAPTOP,
      }),
    ).toBe(false);
    expect(
      await pickConflictVersion(db, {
        conflictId: "missing",
        chosenVersionId: V3,
        deviceId: LAPTOP,
      }),
    ).toBe(false);
    await pickConflictVersion(db, {
      conflictId: conflict.id,
      chosenVersionId: V3,
      deviceId: LAPTOP,
    });
    expect(
      await pickConflictVersion(db, {
        conflictId: conflict.id,
        chosenVersionId: V2,
        deviceId: LAPTOP,
      }),
    ).toBe(false);
    expect(await current(db)).toBe(V3);
    expect(await db.count("outbox")).toBe(1);
  });
});

describe("edited after a trash", () => {
  it("flags the trash card when the current version reached the server after the trash", async () => {
    const db = await device(
      V2,
      version(V2, V1, PHONE, "edited offline", "2025-03-03T10:05:00Z"),
    );
    await db.put(
      "notes",
      note({
        currentVersionId: V2,
        trashedAt: "2025-03-03T10:00:00Z",
        serverUpdatedAt: "2025-03-03T10:00:01Z",
      }),
    );
    const [card] = await listBoard(db, {
      view: { kind: "trash" },
      sort: "edited",
    });
    expect(card.editedAfterTrashBy).toBe(PHONE);
    const [active] = await listBoard(db, {
      view: { kind: "notes" },
      sort: "edited",
    });
    expect(active).toBeUndefined();
  });

  it("does not flag a trash this device has not sent yet", async () => {
    const db = await device(
      V2,
      version(V2, V1, PHONE, "old edit", "2025-03-03T10:05:00Z"),
    );
    await db.put(
      "notes",
      note({ currentVersionId: V2, trashedAt: "2025-03-04T00:00:00Z" }),
    );
    await db.put("outbox", {
      id: "trash-row",
      userId: "user-1",
      entityType: "note",
      entityId: NOTE,
      op: "update",
      payload: {},
      createdAt: "2025-03-04T00:00:00Z",
      status: "pending",
      attempts: 0,
      lastError: null,
    });
    const [card] = await listBoard(db, {
      view: { kind: "trash" },
      sort: "edited",
    });
    expect(card.editedAfterTrashBy).toBeNull();
  });
});
