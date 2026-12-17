import { deleteDB } from "idb";
import { afterEach, describe, expect, it } from "vitest";
import type { Note, OutboxRow } from "../domain/types";
import { openTracepadDb, type TracepadDatabase } from "./db";
import {
  clearDraft,
  commitNoteText,
  ensureDeviceId,
  getListedNote,
  listNotes,
  listOtherDrafts,
  recoverLeftoverDrafts,
  saveDraft,
} from "./notes";

let counter = 0;
const opened: TracepadDatabase[] = [];
const names: string[] = [];

function freshName() {
  const name = `tracepad-notes-${++counter}-${crypto.randomUUID()}`;
  names.push(name);
  return name;
}

async function open() {
  const db = await openTracepadDb(freshName());
  opened.push(db);
  return db;
}

afterEach(async () => {
  opened.forEach((db) => db.close());
  opened.length = 0;
  await Promise.all(names.splice(0).map((name) => deleteDB(name)));
});

const noteId = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
const deviceId = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb";
const at = "2026-11-24T12:00:00.000Z";
const later = "2026-11-24T12:05:00.000Z";

function commitBase(
  overrides: Partial<Parameters<typeof commitNoteText>[1]> = {},
) {
  return {
    noteId,
    deviceId,
    openedVersionId: null as string | null,
    opened: { title: null, body: null },
    next: { title: "Shopping", body: "Milk" },
    now: at,
    ...overrides,
  };
}

async function outbox(db: TracepadDatabase): Promise<OutboxRow[]> {
  const rows = await db.getAll("outbox");
  return rows.sort(
    (a, b) =>
      a.createdAt.localeCompare(b.createdAt) || a.id.localeCompare(b.id),
  );
}

describe("ensureDeviceId", () => {
  it("creates one device id and returns it again", async () => {
    const db = await open();
    const first = await ensureDeviceId(db);
    const second = await ensureDeviceId(db);
    expect(first).toBe(second);
    expect(await db.count("localSyncState")).toBe(1);
    expect((await db.get("localSyncState", first))?.userId).toBeNull();
  });
});

describe("commitNoteText", () => {
  it("writes the version, the note, and its version and note outbox rows in one transaction", async () => {
    const db = await open();
    const calls: string[][] = [];
    const original = db.transaction.bind(db);
    db.transaction = ((
      ...args: Parameters<TracepadDatabase["transaction"]>
    ) => {
      const [storeNames] = args;
      const names = Array.isArray(storeNames) ? [...storeNames] : [storeNames];
      calls.push(names);
      return original(...args);
    }) as typeof db.transaction;

    const result = await commitNoteText(db, commitBase());

    expect(result.kind).toBe("cut");
    expect(calls).toEqual([["notes", "noteVersions", "drafts", "outbox"]]);

    if (result.kind !== "cut") return;
    const version = await db.get("noteVersions", result.versionId);
    const note = await db.get("notes", noteId);
    const rows = await outbox(db);

    expect(version).toMatchObject({
      id: result.versionId,
      noteId,
      parentVersionId: null,
      deviceId,
      kind: "text",
      title: "Shopping",
      body: "Milk",
      checklistItems: null,
      createdAt: at,
      receivedAt: null,
    });
    expect(note).toMatchObject({
      id: noteId,
      userId: null,
      currentVersionId: result.versionId,
      isPinned: false,
      isArchived: false,
      color: null,
      trashedAt: null,
      createdAt: at,
      updatedAt: at,
      sortPosition: null,
      serverUpdatedAt: null,
    });
    // A new note also needs its note row, so the server can accept the version.
    expect(rows).toHaveLength(2);
    expect(rows.find((row) => row.entityType === "version")).toMatchObject({
      userId: null,
      entityType: "version",
      entityId: result.versionId,
      op: "create",
      payload: version,
      createdAt: at,
      status: "pending",
      attempts: 0,
      lastError: null,
    });
    expect(rows.find((row) => row.entityType === "note")).toMatchObject({
      entityId: noteId,
      op: "create",
      payload: note,
      createdAt: at,
      status: "pending",
    });
    expect(await db.count("drafts")).toBe(0);
  });

  it("rolls back the version, the note and the outbox row together", async () => {
    const db = await open();
    const original = db.transaction.bind(db);
    db.transaction = ((
      ...args: Parameters<TracepadDatabase["transaction"]>
    ) => {
      const tx = original(...args);
      // Returning this already-wrapped transaction makes idb wrap it again, which
      // attaches a second done promise to the same abort. Settle that one here.
      void tx.done.then(
        () => undefined,
        () => undefined,
      );
      const objectStore = tx.objectStore.bind(tx);
      tx.objectStore = ((name: Parameters<typeof tx.objectStore>[0]) => {
        const store = objectStore(name);
        if (name === "outbox") {
          store.put = function (this: IDBObjectStore) {
            this.transaction.abort();
            throw new DOMException("AbortError", "AbortError");
          } as typeof store.put;
        }
        return store;
      }) as typeof tx.objectStore;
      return tx;
    }) as typeof db.transaction;

    await expect(commitNoteText(db, commitBase())).rejects.toThrow();
    expect(await db.count("notes")).toBe(0);
    expect(await db.count("noteVersions")).toBe(0);
    expect(await db.count("outbox")).toBe(0);
    expect(await db.count("drafts")).toBe(0);
  });

  it("points an edit's version at the opened version and moves the note pointer", async () => {
    const db = await open();
    const first = await commitNoteText(db, commitBase());
    if (first.kind !== "cut") throw new Error("expected a first version");

    const second = await commitNoteText(
      db,
      commitBase({
        openedVersionId: first.versionId,
        opened: { title: "Shopping", body: "Milk" },
        next: { title: "Shopping", body: "Milk and bread" },
        now: later,
      }),
    );
    if (second.kind !== "cut") throw new Error("expected a second version");

    const version = await db.get("noteVersions", second.versionId);
    const note = await db.get("notes", noteId);
    expect(version?.parentVersionId).toBe(first.versionId);
    expect(note?.currentVersionId).toBe(second.versionId);
    expect(note?.createdAt).toBe(at);
    expect(note?.updatedAt).toBe(later);
    expect(await db.count("noteVersions")).toBe(2);
    // The note row is sent once, with the first version. An edit sends only its version.
    const rows = await outbox(db);
    expect(rows.map((row) => row.entityType).sort()).toEqual([
      "note",
      "version",
      "version",
    ]);
  });

  it("keeps pin and the other note fields when the text changes", async () => {
    const db = await open();
    const first = await commitNoteText(db, commitBase());
    if (first.kind !== "cut") throw new Error("expected a version");
    const created = await db.get("notes", noteId);
    if (!created) throw new Error("expected a note");
    const pinned: Note = {
      ...created,
      isPinned: true,
      color: "yellow",
      userId: "user-1",
    };
    await db.put("notes", pinned);

    await commitNoteText(
      db,
      commitBase({
        openedVersionId: first.versionId,
        opened: { title: "Shopping", body: "Milk" },
        next: { title: "Errands", body: "Milk" },
        now: later,
      }),
    );

    const note = await db.get("notes", noteId);
    expect(note?.isPinned).toBe(true);
    expect(note?.color).toBe("yellow");
    expect(note?.userId).toBe("user-1");
    const rows = await outbox(db);
    expect(rows[rows.length - 1]?.userId).toBe("user-1");
  });

  it("writes nothing when the text is unchanged", async () => {
    const db = await open();
    const first = await commitNoteText(db, commitBase());
    if (first.kind !== "cut") throw new Error("expected a version");

    const again = await commitNoteText(
      db,
      commitBase({
        openedVersionId: first.versionId,
        opened: { title: "Shopping", body: "Milk" },
        next: { title: "Shopping", body: "Milk" },
        now: later,
      }),
    );

    expect(again).toEqual({ kind: "unchanged" });
    expect(await db.count("noteVersions")).toBe(1);
    expect((await db.get("notes", noteId))?.updatedAt).toBe(at);
    // Only the first cut's version and note rows.
    expect(await db.count("outbox")).toBe(2);
  });

  it("keeps an empty new note when keepEmpty is set, so a reminder or archive can follow", async () => {
    const db = await open();
    const result = await commitNoteText(
      db,
      commitBase({ next: { title: "", body: "" }, keepEmpty: true }),
    );
    expect(result.kind).toBe("cut");
    expect(await db.count("notes")).toBe(1);
    expect(await db.count("noteVersions")).toBe(1);
    const stored = await db.get("notes", noteId);
    expect(stored?.isArchived).toBe(false);
    const version = await db.get(
      "noteVersions",
      stored?.currentVersionId ?? "",
    );
    expect(version).toMatchObject({
      title: null,
      body: null,
      parentVersionId: null,
    });
  });

  it("discards an empty new note and leaves no rows", async () => {
    const db = await open();
    const result = await commitNoteText(
      db,
      commitBase({ next: { title: "", body: null }, now: at }),
    );
    expect(result).toEqual({ kind: "discard" });
    expect(await db.count("notes")).toBe(0);
    expect(await db.count("noteVersions")).toBe(0);
    expect(await db.count("outbox")).toBe(0);
  });

  it("drops a draft and its pending outbox rows when the new note is discarded", async () => {
    const db = await open();
    await saveDraft(db, {
      noteId,
      deviceId,
      baseVersionId: null,
      title: "Shopping",
      body: "Milk",
      now: at,
    });
    expect(await db.count("drafts")).toBe(1);

    const result = await commitNoteText(
      db,
      commitBase({ next: { title: "", body: "" }, now: later }),
    );
    expect(result).toEqual({ kind: "discard" });
    expect(await db.count("drafts")).toBe(0);
    expect(await db.count("notes")).toBe(0);
    expect(await db.count("outbox")).toBe(0);
  });
});

describe("saveDraft", () => {
  it("stores a draft and one outbox row, and does not cut a version", async () => {
    const db = await open();
    await saveDraft(db, {
      noteId,
      deviceId,
      baseVersionId: null,
      title: "Shopping",
      body: "",
      now: at,
    });

    expect(await db.get("drafts", [noteId, deviceId])).toMatchObject({
      noteId,
      deviceId,
      baseVersionId: null,
      kind: "text",
      title: "Shopping",
      body: null,
      checklistItems: null,
      updatedAt: at,
    });
    expect(await db.count("notes")).toBe(0);
    expect(await db.count("noteVersions")).toBe(0);
    const rows = await outbox(db);
    expect(rows).toHaveLength(1);
    expect(rows[0]).toMatchObject({
      entityType: "draft",
      entityId: noteId,
      op: "create",
      status: "pending",
    });
  });

  it("does not queue another row when the draft text is the same", async () => {
    const db = await open();
    const input = {
      noteId,
      deviceId,
      baseVersionId: null,
      title: "Shopping",
      body: "Milk",
      now: at,
    };
    await saveDraft(db, input);
    await saveDraft(db, { ...input, now: later });
    expect(await db.count("outbox")).toBe(1);
    expect((await db.get("drafts", [noteId, deviceId]))?.updatedAt).toBe(at);
  });

  it("keeps one unsent outbox row per draft, the newest", async () => {
    const db = await open();
    const input = {
      noteId,
      deviceId,
      baseVersionId: null,
      title: "Shopping",
      now: at,
    };
    await saveDraft(db, { ...input, body: "Milk" });
    await saveDraft(db, { ...input, body: "Milk and bread", now: later });
    const rows = await outbox(db);
    expect(rows).toHaveLength(1);
    expect(rows[0]).toMatchObject({ entityType: "draft", op: "update" });
    expect(rows[0].payload).toMatchObject({ body: "Milk and bread" });
  });

  it("is removed when a version is cut, leaving the version and note outbox rows", async () => {
    const db = await open();
    await saveDraft(db, {
      noteId,
      deviceId,
      baseVersionId: null,
      title: "Shopping",
      body: "Milk",
      now: at,
    });

    const result = await commitNoteText(db, commitBase({ now: later }));
    if (result.kind !== "cut") throw new Error("expected a version");

    expect(await db.count("drafts")).toBe(0);
    expect(await db.get("notes", noteId)).toMatchObject({
      currentVersionId: result.versionId,
    });
    // A new note's draft never reached the server, so nothing about it is queued.
    const rows = await outbox(db);
    expect(rows.map((row) => row.entityType).sort()).toEqual([
      "note",
      "version",
    ]);
  });

  it("queues a draft delete with the version when a draft of an existing note is cut", async () => {
    const db = await open();
    const first = await commitNoteText(db, commitBase());
    if (first.kind !== "cut") throw new Error("expected a version");
    await saveDraft(db, {
      noteId,
      deviceId,
      baseVersionId: first.versionId,
      title: "Shopping",
      body: "Milk and bread",
      now: later,
    });

    const edit = await commitNoteText(
      db,
      commitBase({
        openedVersionId: first.versionId,
        opened: { title: "Shopping", body: "Milk" },
        next: { title: "Shopping", body: "Milk and bread" },
        now: "2026-11-24T12:06:00.000Z",
      }),
    );
    if (edit.kind !== "cut") throw new Error("expected a version");

    expect(await db.count("drafts")).toBe(0);
    const rows = await outbox(db);
    expect(rows.slice(2).map((row) => `${row.entityType}:${row.op}`).sort()).toEqual([
      "draft:delete",
      "version:create",
    ]);
  });

  it("queues one delete in place of the unsent draft when an unchanged leave clears it", async () => {
    const db = await open();
    const first = await commitNoteText(db, commitBase());
    if (first.kind !== "cut") throw new Error("expected a version");
    await saveDraft(db, {
      noteId,
      deviceId,
      baseVersionId: first.versionId,
      title: "Shopping",
      body: "Milk and bread",
      now: later,
    });

    await clearDraft(db, noteId, deviceId, "2026-11-24T12:06:00.000Z");
    expect(await db.count("drafts")).toBe(0);
    const rows = await outbox(db);
    // The first cut queued its version and note rows at the same moment.
    expect(
      rows
        .slice(0, 2)
        .map((row) => `${row.entityType}:${row.op}`)
        .sort(),
    ).toEqual(["note:create", "version:create"]);
    expect(rows.slice(2).map((row) => `${row.entityType}:${row.op}`)).toEqual([
      "draft:delete",
    ]);
    expect(await db.count("noteVersions")).toBe(1);
  });
});

describe("listOtherDrafts", () => {
  it("lists other devices' drafts of the note with their names, newest first, without this device's", async () => {
    const db = await open();
    const draft = {
      noteId,
      baseVersionId: null,
      kind: "text" as const,
      title: "Shopping",
      checklistItems: null,
    };
    await db.put("drafts", { ...draft, deviceId, body: "Mine", updatedAt: later });
    await db.put("drafts", { ...draft, deviceId: "laptop", body: "Laptop's", updatedAt: at });
    await db.put("drafts", { ...draft, deviceId: "phone", body: "Phone's", updatedAt: later });
    await db.put("drafts", { ...draft, noteId: "other", deviceId: "laptop", body: "x", updatedAt: at });
    await db.put("devices", { id: "laptop", name: "Laptop" });

    const others = await listOtherDrafts(db, noteId, deviceId);

    expect(others.map((d) => [d.body, d.deviceName])).toEqual([
      ["Phone's", null],
      ["Laptop's", "Laptop"],
    ]);
  });
});

describe("recoverLeftoverDrafts", () => {
  it("turns a leftover draft into one version parented on the opened version and removes the draft", async () => {
    const db = await open();
    const deviceId = await ensureDeviceId(db);
    const first = await commitNoteText(db, commitBase({ deviceId }));
    if (first.kind !== "cut") throw new Error("expected a version");

    await saveDraft(db, {
      noteId,
      deviceId,
      baseVersionId: first.versionId,
      title: "Shopping",
      body: "Milk and bread",
      now: later,
    });

    await recoverLeftoverDrafts(db);

    expect(await db.count("drafts")).toBe(0);
    const versions = await db.getAll("noteVersions");
    expect(versions).toHaveLength(2);
    const cut = versions.find((version) => version.id !== first.versionId);
    expect(cut).toMatchObject({
      noteId,
      parentVersionId: first.versionId,
      deviceId,
      kind: "text",
      title: "Shopping",
      body: "Milk and bread",
      checklistItems: null,
      receivedAt: null,
    });
    expect((await db.get("notes", noteId))?.currentVersionId).toBe(cut?.id);
    const rows = await outbox(db);
    expect(
      rows.filter((row) => row.entityType === "version" && row.op === "create"),
    ).toHaveLength(2);
    expect(
      rows.some(
        (row) => row.entityType === "version" && row.entityId === cut?.id,
      ),
    ).toBe(true);
  });

  it("removes an unchanged leftover draft and does not cut a version", async () => {
    const db = await open();
    const deviceId = await ensureDeviceId(db);
    const first = await commitNoteText(db, commitBase({ deviceId }));
    if (first.kind !== "cut") throw new Error("expected a version");
    await saveDraft(db, {
      noteId,
      deviceId,
      baseVersionId: first.versionId,
      title: "Shopping",
      body: "Milk",
      now: later,
    });

    await recoverLeftoverDrafts(db);

    expect(await db.count("drafts")).toBe(0);
    expect(await db.count("noteVersions")).toBe(1);
    const note = await db.get("notes", noteId);
    expect(note?.currentVersionId).toBe(first.versionId);
    expect(note?.updatedAt).toBe(at);
    const rows = await outbox(db);
    expect(rows.filter((row) => row.entityType === "version")).toHaveLength(1);
    expect(rows.map((row) => `${row.entityType}:${row.op}`)).toContain(
      "draft:delete",
    );
  });

  it("discards an empty leftover draft and leaves no note", async () => {
    const db = await open();
    const deviceId = await ensureDeviceId(db);
    await saveDraft(db, {
      noteId,
      deviceId,
      baseVersionId: null,
      title: "",
      body: null,
      now: at,
    });

    await recoverLeftoverDrafts(db);

    expect(await db.count("drafts")).toBe(0);
    expect(await db.count("notes")).toBe(0);
    expect(await db.count("noteVersions")).toBe(0);
    expect(await db.count("outbox")).toBe(0);
  });

  it("cuts a version when a leftover draft empties an existing note", async () => {
    const db = await open();
    const deviceId = await ensureDeviceId(db);
    const first = await commitNoteText(db, commitBase({ deviceId }));
    if (first.kind !== "cut") throw new Error("expected a version");
    await saveDraft(db, {
      noteId,
      deviceId,
      baseVersionId: first.versionId,
      title: "",
      body: "",
      now: later,
    });

    await recoverLeftoverDrafts(db);

    expect(await db.count("drafts")).toBe(0);
    const versions = await db.getAll("noteVersions");
    expect(versions).toHaveLength(2);
    const cut = versions.find((version) => version.id !== first.versionId);
    expect(cut).toMatchObject({
      parentVersionId: first.versionId,
      title: null,
      body: null,
    });
    expect((await db.get("notes", noteId))?.currentVersionId).toBe(cut?.id);
  });

  it("leaves drafts that belong to other devices", async () => {
    const db = await open();
    const deviceId = await ensureDeviceId(db);
    const otherDeviceId = "cccccccc-cccc-4ccc-8ccc-cccccccccccc";
    await saveDraft(db, {
      noteId,
      deviceId,
      baseVersionId: null,
      title: "Ours",
      body: "Keep",
      now: at,
    });
    await saveDraft(db, {
      noteId,
      deviceId: otherDeviceId,
      baseVersionId: null,
      title: "Theirs",
      body: "Stay",
      now: at,
    });

    await recoverLeftoverDrafts(db);

    expect(await db.get("drafts", [noteId, otherDeviceId])).toMatchObject({
      noteId,
      deviceId: otherDeviceId,
      baseVersionId: null,
      title: "Theirs",
      body: "Stay",
    });
    expect(await db.count("drafts")).toBe(1);
    const versions = await db.getAll("noteVersions");
    expect(versions).toHaveLength(1);
    expect(versions[0]).toMatchObject({
      title: "Ours",
      body: "Keep",
      parentVersionId: null,
      deviceId,
    });
  });

  it("cuts one version when recovery is started twice at once", async () => {
    const db = await open();
    const deviceId = await ensureDeviceId(db);
    await saveDraft(db, {
      noteId,
      deviceId,
      baseVersionId: null,
      title: "Shopping",
      body: "Milk",
      now: at,
    });

    await Promise.all([recoverLeftoverDrafts(db), recoverLeftoverDrafts(db)]);

    expect(await db.count("drafts")).toBe(0);
    expect(await db.count("noteVersions")).toBe(1);
    expect(await db.count("notes")).toBe(1);
  });
});

describe("listNotes", () => {
  it("lists notes newest edited first with their current text", async () => {
    const db = await open();
    await commitNoteText(db, commitBase({ noteId: "note-old", now: at }));
    await commitNoteText(
      db,
      commitBase({
        noteId: "note-new",
        next: { title: "Newer", body: null },
        now: later,
      }),
    );

    const listed = await listNotes(db);
    expect(listed.map((item) => item.note.id)).toEqual([
      "note-new",
      "note-old",
    ]);
    expect(listed[0].version.title).toBe("Newer");
    expect(listed[1].version.body).toBe("Milk");
  });
});

describe("getListedNote", () => {
  it("returns the current text and nothing when the version is missing", async () => {
    const db = await open();
    await commitNoteText(db, commitBase());

    const listed = await getListedNote(db, noteId);
    expect(listed?.note.id).toBe(noteId);
    expect(listed?.version.title).toBe("Shopping");
    expect(listed?.version.body).toBe("Milk");

    const note = await db.get("notes", noteId);
    if (!note) throw new Error("expected a note");
    await db.put("notes", { ...note, currentVersionId: "missing" });
    expect(await getListedNote(db, noteId)).toBeNull();
    expect(await getListedNote(db, "absent")).toBeNull();
  });
});
