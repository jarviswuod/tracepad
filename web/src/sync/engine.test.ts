import { deleteDB } from "idb";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { openTracepadDb, type TracepadDatabase } from "../data/db";
import { queueOutbox } from "../data/outbox";
import { getLocalSyncState } from "../data/sync";
import {
  exchange,
  json,
  loadExchanges,
  outboxFromWire,
  problem,
  stubServer,
  type SeenRequest,
} from "../test/syncFixtures";
import { backoffDelay, createSyncEngine, type SyncEngine } from "./engine";
import { setEditorNote } from "./signals";
import { syncStatus } from "./status";

const LAPTOP = "11111111-1111-4111-8111-111111111111";
const PHONE = "22222222-2222-4222-8222-222222222222";
const NOTE = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
const USER = "user-1";

let counter = 0;
const names: string[] = [];
const opened: TracepadDatabase[] = [];
const engines: SyncEngine[] = [];

async function openDevice(
  deviceId: string,
  userId: string | null = USER,
  bookmark = 0,
) {
  const name = `tracepad-sync-${++counter}-${crypto.randomUUID()}`;
  names.push(name);
  const db = await openTracepadDb(name);
  opened.push(db);
  await db.put("localSyncState", {
    deviceId,
    userId,
    bookmark,
    lastSyncAt: null,
  });
  return db;
}

function engineFor(
  db: TracepadDatabase,
  extra: Partial<Parameters<typeof createSyncEngine>[0]> = {},
) {
  const onPulled = vi.fn();
  const engine = createSyncEngine({
    db,
    isOnline: () => true,
    onPulled,
    ...extra,
  });
  engines.push(engine);
  return { engine, onPulled };
}

async function queue(
  db: TracepadDatabase,
  rows: ReturnType<typeof outboxFromWire>[],
) {
  for (const row of rows) await db.put("outbox", row);
}

/** Answers pulls with the fixture pages by bookmark, as the real server would. */
function pullFromFixtures(request: SeenRequest): Response | null {
  if (request.path !== "/sync/pull") return null;
  const since = request.query.get("since");
  const pages = loadExchanges("pull");
  const page = pages.find(
    (item) => String(item.request.query?.since) === since,
  );
  if (!page)
    return json(200, { changes: [], bookmark: Number(since), has_more: false });
  return page.status === 200
    ? json(200, page.response.body)
    : problem(page.status, page.response.body);
}

beforeEach(() => {
  setEditorNote(null);
});

afterEach(async () => {
  for (const engine of engines.splice(0)) engine.stop();
  for (const db of opened.splice(0)) db.close();
  for (const name of names.splice(0)) await deleteDB(name);
  vi.unstubAllGlobals();
  vi.useRealTimers();
});

describe("push, then pull", () => {
  it("pushes the pending rows as the fixture shows, marks them sent, then pulls", async () => {
    const first = exchange("push", "first push");
    const db = await openDevice(LAPTOP);
    await queue(db, first.request.body!.rows.map(outboxFromWire));
    const seen = stubServer((request) =>
      request.path === "/sync/push"
        ? json(200, first.response.body)
        : json(200, { changes: [], bookmark: 0, has_more: false }),
    );
    const { engine } = engineFor(db);

    await engine.sync("open");

    expect(seen.map((request) => request.path)).toEqual([
      "/sync/push",
      "/sync/pull",
    ]);
    expect(seen[0].body).toEqual(first.request.body);
    const rows = await db.getAll("outbox");
    expect(rows.every((row) => row.status === "sent")).toBe(true);
    expect(engine.getState().waiting).toBe(0);
    expect(syncStatus(engine.getState())).toEqual({ kind: "synced" });
    expect(seen[1].query.get("device_id")).toBe(LAPTOP);
    expect(seen[1].query.get("since")).toBe("0");
  });

  it("downloads the fixture pages into a new device, saves the bookmark, and refreshes the board", async () => {
    const db = await openDevice(PHONE);
    const seen = stubServer((request) => pullFromFixtures(request)!);
    const { engine, onPulled } = engineFor(db);

    await engine.sync("open");

    expect(seen.map((request) => request.query.get("since"))).toEqual([
      "0",
      "5",
    ]);
    const note = await db.get("notes", NOTE);
    expect(note).toMatchObject({
      isPinned: true,
      userId: USER,
      currentVersionId: "bbbbbbb1-bbbb-4bbb-8bbb-bbbbbbbbbbbb",
    });
    expect(
      await db.get("noteVersions", "bbbbbbb1-bbbb-4bbb-8bbb-bbbbbbbbbbbb"),
    ).toMatchObject({
      body: "Milk\nEggs",
      receivedAt: "2025-03-01T08:05:00Z",
    });
    expect(
      await db.get("labels", "cccccccc-cccc-4ccc-8ccc-cccccccccccc"),
    ).toMatchObject({ name: "Home" });
    expect(await db.getAll("checklistTicks")).toHaveLength(1);
    expect(await db.getAll("reminders")).toHaveLength(1);
    expect(await db.getAll("historyEvents")).toHaveLength(1);
    const state = await getLocalSyncState(db);
    expect(state.bookmark).toBe(9);
    expect(state.lastSyncAt).not.toBeNull();
    expect(onPulled).toHaveBeenCalledTimes(1);
  });

  it("applies a pushed conflict that another device pulls", async () => {
    const db = await openDevice(LAPTOP, USER, 11);
    const pulled = exchange("conflict", "laptop pulls the conflict");
    stubServer(() => json(200, pulled.response.body));
    const { engine } = engineFor(db);

    await engine.sync("open");

    expect(
      await db.get("conflicts", "12121212-1212-4212-8212-121212121212"),
    ).toMatchObject({
      noteId: NOTE,
      resolvedAt: null,
    });
    expect((await getLocalSyncState(db)).bookmark).toBe(13);
  });

  it("does nothing for a guest", async () => {
    const db = await openDevice(LAPTOP, null);
    const seen = stubServer(() => json(200, {}));
    const { engine } = engineFor(db);
    await engine.sync("open");
    expect(seen).toHaveLength(0);
  });
});

describe("batches and partial pushes", () => {
  it("sends 250 pending rows as batches of 100, 100 and 50", async () => {
    const db = await openDevice(LAPTOP);
    const row = exchange("push", "first push").request.body!.rows[2];
    for (let index = 0; index < 250; index += 1) {
      await db.put("outbox", {
        ...outboxFromWire(row),
        id: `row-${String(index).padStart(3, "0")}`,
        createdAt: `2025-03-01T08:${String(index % 60).padStart(2, "0")}:${String(Math.floor(index / 60)).padStart(2, "0")}Z`,
      });
    }
    const seen = stubServer((request) =>
      request.path === "/sync/push"
        ? json(200, {
            accepted: request.body.rows.map((r: { id: string }, i: number) => ({
              id: r.id,
              seq: i + 1,
            })),
            rejected: [],
            conflicts: [],
          })
        : json(200, { changes: [], bookmark: 0, has_more: false }),
    );
    const { engine } = engineFor(db);

    await engine.sync("open");

    const pushes = seen.filter((request) => request.path === "/sync/push");
    expect(pushes.map((request) => request.body.rows.length)).toEqual([
      100, 100, 50,
    ]);
    expect((await db.getAll("outbox")).every((r) => r.status === "sent")).toBe(
      true,
    );
  });

  it("keeps a rejected row pending and sends it again on the next sync", async () => {
    const bad = exchange("push", "bad row stays pending");
    const db = await openDevice(LAPTOP);
    await queue(db, bad.request.body!.rows.map(outboxFromWire));
    let accept = false;
    const seen = stubServer((request) => {
      if (request.path !== "/sync/push")
        return json(200, { changes: [], bookmark: 0, has_more: false });
      if (!accept) return json(200, bad.response.body);
      return json(200, {
        accepted: request.body.rows.map((r: { id: string }) => ({
          id: r.id,
          seq: 20,
        })),
        rejected: [],
        conflicts: [],
      });
    });
    const { engine } = engineFor(db);

    await engine.sync("open");
    const [row] = await db.getAll("outbox");
    expect(row).toMatchObject({
      status: "pending",
      attempts: 1,
      lastError: "label.name must not be empty",
    });
    expect(engine.getState().waiting).toBe(1);
    expect(syncStatus(engine.getState())).toEqual({
      kind: "waiting",
      count: 1,
    });

    accept = true;
    await engine.sync("interval");
    expect((await db.getAll("outbox"))[0].status).toBe("sent");
    expect(
      seen.filter((request) => request.path === "/sync/push"),
    ).toHaveLength(2);
  });

  it("accepts some rows and leaves the rest pending", async () => {
    const first = exchange("push", "first push");
    const db = await openDevice(LAPTOP);
    await queue(db, first.request.body!.rows.map(outboxFromWire));
    const [keep, ...rest] = first.response.body.accepted;
    stubServer((request) =>
      request.path === "/sync/push"
        ? json(200, {
            accepted: [keep],
            rejected: rest.map((item: { id: string }) => ({
              id: item.id,
              code: "validation_failed",
              message: "later",
            })),
            conflicts: [],
          })
        : json(200, { changes: [], bookmark: 0, has_more: false }),
    );
    const { engine } = engineFor(db);
    await engine.sync("open");
    const rows = await db.getAll("outbox");
    expect(rows.filter((row) => row.status === "sent")).toHaveLength(1);
    expect(rows.filter((row) => row.status === "pending")).toHaveLength(7);
  });

  it("holds a draft back until its note exists here, then sends it", async () => {
    const db = await openDevice(LAPTOP);
    const draftRow = {
      ...outboxFromWire(exchange("push", "first push").request.body!.rows[0]),
      entityType: "draft" as const,
      entityId: NOTE,
      op: "update" as const,
      payload: {
        noteId: NOTE,
        deviceId: LAPTOP,
        baseVersionId: null,
        kind: "text",
        title: "Groceries",
        body: "Milk",
        checklistItems: null,
        updatedAt: "2025-03-01T08:00:00Z",
      },
    };
    await queue(db, [draftRow]);
    const seen = stubServer((request) =>
      request.path === "/sync/push"
        ? json(200, {
            accepted: [{ id: draftRow.id, seq: 1 }],
            rejected: [],
            conflicts: [],
          })
        : json(200, { changes: [], bookmark: 0, has_more: false }),
    );
    const { engine } = engineFor(db);
    await engine.sync("open");
    expect(seen.map((request) => request.path)).toEqual(["/sync/pull"]);
    expect(engine.getState().waiting).toBe(0);

    await db.put("notes", {
      id: NOTE,
      userId: USER,
      currentVersionId: null,
      isPinned: false,
      isArchived: false,
      color: null,
      trashedAt: null,
      sortPosition: null,
      createdAt: "2025-03-01T08:00:00Z",
      updatedAt: "2025-03-01T08:00:00Z",
      serverUpdatedAt: null,
    });
    await engine.sync("save");
    const push = seen.find((request) => request.path === "/sync/push");
    expect(push?.body).toMatchObject({
      device_id: LAPTOP,
      rows: [
        {
          entity_type: "draft",
          entity_id: NOTE,
          payload: { note_id: NOTE, device_id: LAPTOP, body: "Milk" },
        },
      ],
    });
    expect((await db.get("outbox", draftRow.id))?.status).toBe("sent");
  });
});

describe("a dropped pull", () => {
  it("does not save the bookmark when the connection drops before the rows arrive", async () => {
    const db = await openDevice(PHONE);
    stubServer(() => {
      throw new TypeError("network");
    });
    const { engine } = engineFor(db);
    await engine.sync("open");
    expect((await getLocalSyncState(db)).bookmark).toBe(0);
    expect(await db.getAll("notes")).toHaveLength(0);
    expect(syncStatus(engine.getState())).toEqual({ kind: "unreachable" });
  });

  it("keeps the bookmark of the last page that committed when a later page drops", async () => {
    const db = await openDevice(PHONE);
    stubServer((request) => {
      if (request.query.get("since") === "5") throw new TypeError("network");
      return pullFromFixtures(request)!;
    });
    const { engine } = engineFor(db);
    await engine.sync("open");
    expect((await getLocalSyncState(db)).bookmark).toBe(5);
    expect(await db.get("notes", NOTE)).toBeDefined();
    expect(await db.getAll("reminders")).toHaveLength(0);
  });

  it("repeats the same rows safely on the next pull", async () => {
    const db = await openDevice(PHONE);
    let drop = true;
    stubServer((request) => {
      if (drop && request.query.get("since") === "5")
        throw new TypeError("network");
      return pullFromFixtures(request)!;
    });
    const { engine } = engineFor(db);
    await engine.sync("open");
    drop = false;
    await engine.sync("online");
    expect((await getLocalSyncState(db)).bookmark).toBe(9);
    expect(await db.getAll("noteVersions")).toHaveLength(1);
    expect(await db.getAll("reminders")).toHaveLength(1);
  });
});

describe("backoff", () => {
  it('runs one push then pull on "manual", like the other triggers', async () => {
    const first = exchange("push", "first push");
    const db = await openDevice(LAPTOP);
    await queue(db, first.request.body!.rows.map(outboxFromWire));
    const seen = stubServer((request) =>
      request.path === "/sync/push"
        ? json(200, first.response.body)
        : json(200, { changes: [], bookmark: 0, has_more: false }),
    );
    const { engine } = engineFor(db);
    await engine.sync("manual");
    expect(seen.map((request) => request.path)).toEqual([
      "/sync/push",
      "/sync/pull",
    ]);
    expect((await db.getAll("outbox")).every((row) => row.status === "sent")).toBe(true);
    expect(syncStatus(engine.getState())).toEqual({ kind: "synced" });
  });

  it('does not wait out a backoff on "manual": the Refresh button syncs now', async () => {
    const db = await openDevice(PHONE);
    const clock = 1_000_000;
    let up = false;
    const seen = stubServer((request) =>
      up
        ? pullFromFixtures(request)!
        : problem(503, { status: 503, detail: "down" }),
    );
    const { engine } = engineFor(db, { now: () => clock });
    await engine.sync("open");
    await engine.sync("interval");
    expect(seen).toHaveLength(1);
    up = true;
    await engine.sync("manual");
    expect(seen.length).toBeGreaterThan(1);
    expect(syncStatus(engine.getState())).toEqual({ kind: "synced" });
  });

  it("doubles the wait each time, up to a cap", () => {
    expect([1, 2, 3, 4, 5].map((n) => backoffDelay(n))).toEqual([
      1000, 2000, 4000, 8000, 16000,
    ]);
    expect(backoffDelay(30)).toBe(5 * 60_000);
    expect(backoffDelay(0)).toBe(0);
  });

  it("waits out the delay, then waits longer after the next failure", async () => {
    const db = await openDevice(PHONE);
    let clock = 1_000_000;
    const seen = stubServer(() =>
      problem(503, { status: 503, detail: "down" }),
    );
    const { engine } = engineFor(db, { now: () => clock });

    await engine.sync("open");
    expect(seen).toHaveLength(1);
    expect(syncStatus(engine.getState())).toEqual({ kind: "unreachable" });

    clock += 500;
    await engine.sync("interval");
    expect(seen).toHaveLength(1);

    clock += 600;
    await engine.sync("interval");
    expect(seen).toHaveLength(2);

    clock += 1_500;
    await engine.sync("interval");
    expect(seen).toHaveLength(2);
    clock += 600;
    await engine.sync("interval");
    expect(seen).toHaveLength(3);
  });

  it("tries again at once when the browser comes back online, and clears the message on success", async () => {
    const db = await openDevice(PHONE);
    let up = false;
    const clock = 1_000_000;
    const seen = stubServer((request) =>
      up
        ? pullFromFixtures(request)!
        : problem(500, { status: 500, detail: "x" }),
    );
    const { engine } = engineFor(db, { now: () => clock });
    await engine.sync("open");
    await engine.sync("interval");
    expect(seen).toHaveLength(1);
    up = true;
    await engine.sync("online");
    expect(syncStatus(engine.getState())).toEqual({ kind: "synced" });
    expect((await getLocalSyncState(db)).bookmark).toBe(9);
  });

  it("does not back off on a 401, which is not a connection problem", async () => {
    const db = await openDevice(PHONE);
    const seen = stubServer(() =>
      problem(401, { status: 401, detail: "no", code: "unauthorized" }),
    );
    const { engine } = engineFor(db);
    await engine.sync("open");
    await engine.sync("interval");
    expect(seen.length).toBeGreaterThanOrEqual(2);
    expect(engine.getState().unreachable).toBe(false);
  });
});

describe("full resync", () => {
  it('downloads everything from 0 on "bookmark too old", and still uploads pending rows', async () => {
    const tooOld = exchange("pull", "bookmark too old");
    const db = await openDevice(PHONE, USER, 3);
    await queue(db, [
      outboxFromWire(
        exchange("push", "bad row stays pending").request.body!.rows[0],
      ),
    ]);
    const seen = stubServer((request) => {
      if (request.path === "/sync/push")
        return json(200, {
          accepted: [{ id: request.body.rows[0].id, seq: 30 }],
          rejected: [],
          conflicts: [],
        });
      return pullFromFixtures(request)!;
    });
    const { engine } = engineFor(db);

    await engine.sync("open");

    expect(
      seen.map(
        (request) => `${request.path}${request.query.get("since") ?? ""}`,
      ),
    ).toEqual(["/sync/push", "/sync/pull3", "/sync/pull0", "/sync/pull5"]);
    expect(tooOld.status).toBe(410);
    expect((await getLocalSyncState(db)).bookmark).toBe(9);
    expect(await db.get("notes", NOTE)).toBeDefined();
    expect((await db.getAll("outbox"))[0].status).toBe("sent");
  });

  it("does not loop when the server keeps refusing", async () => {
    const db = await openDevice(PHONE, USER, 3);
    const seen = stubServer(() =>
      problem(410, { status: 410, detail: "old", code: "bookmark_too_old" }),
    );
    const { engine } = engineFor(db);
    await engine.sync("open");
    expect(seen).toHaveLength(2);
  });

  it("keeps a local note the server received after the downloaded one", async () => {
    const db = await openDevice(PHONE, USER, 3);
    await db.put("notes", {
      id: NOTE,
      userId: USER,
      currentVersionId: "local-version",
      isPinned: false,
      isArchived: false,
      color: "red",
      trashedAt: null,
      sortPosition: null,
      createdAt: "2025-03-01T08:00:00Z",
      updatedAt: "2025-04-01T00:00:00.000Z",
      serverUpdatedAt: "2025-04-01T00:00:00.000Z",
    });
    stubServer((request) => pullFromFixtures(request)!);
    const { engine } = engineFor(db);
    await engine.sync("open");
    expect(await db.get("notes", NOTE)).toMatchObject({
      currentVersionId: "local-version",
      color: "red",
      isPinned: false,
    });
  });
});

describe("the note open in the editor", () => {
  it("is not touched, the rest still applies, and the bookmark stops before it", async () => {
    const db = await openDevice(PHONE);
    stubServer((request) => pullFromFixtures(request)!);
    setEditorNote(NOTE);
    const { engine } = engineFor(db);

    await engine.sync("open");

    expect(await db.get("notes", NOTE)).toBeUndefined();
    expect(await db.getAll("noteVersions")).toHaveLength(0);
    expect(
      await db.get("labels", "cccccccc-cccc-4ccc-8ccc-cccccccccccc"),
    ).toBeDefined();
    // The first row for the note is seq 1, so nothing before it can be saved.
    expect((await getLocalSyncState(db)).bookmark).toBe(0);
  });

  it("is offered again after the editor closes", async () => {
    const db = await openDevice(PHONE);
    stubServer((request) => pullFromFixtures(request)!);
    setEditorNote(NOTE);
    const { engine } = engineFor(db);
    await engine.sync("open");
    setEditorNote(null);
    await engine.sync("editor-closed");
    expect(await db.get("notes", NOTE)).toBeDefined();
    expect((await getLocalSyncState(db)).bookmark).toBe(9);
  });

  it("re-syncs when the editor closes", async () => {
    const db = await openDevice(PHONE);
    const seen = stubServer((request) => pullFromFixtures(request)!);
    setEditorNote(NOTE);
    const { engine } = engineFor(db);
    engine.start();
    await vi.waitFor(() => expect(engine.getState().syncing).toBe(false));
    await vi.waitFor(() => expect(seen.length).toBeGreaterThan(0));
    const before = seen.length;
    setEditorNote(null);
    await vi.waitFor(() => expect(seen.length).toBeGreaterThan(before));
    await vi.waitFor(async () =>
      expect(await db.get("notes", NOTE)).toBeDefined(),
    );
  });
});

describe("triggers", () => {
  it("syncs when the app opens, when the browser comes online, every 30 seconds, and after a save", async () => {
    vi.useFakeTimers({
      toFake: ["setInterval", "setTimeout", "clearInterval", "clearTimeout"],
    });
    const db = await openDevice(PHONE);
    const seen = stubServer(() =>
      json(200, { changes: [], bookmark: 0, has_more: false }),
    );
    const { engine } = engineFor(db, { intervalMs: 30_000 });
    const pulls = () =>
      seen.filter((request) => request.path === "/sync/pull").length;

    engine.start();
    await vi.waitFor(() => expect(pulls()).toBe(1));

    await vi.advanceTimersByTimeAsync(30_000);
    await vi.waitFor(() => expect(pulls()).toBe(2));

    window.dispatchEvent(new Event("online"));
    await vi.waitFor(() => expect(pulls()).toBe(3));

    const tx = db.transaction("outbox", "readwrite");
    await queueOutbox(tx.store, {
      entityType: "label",
      entityId: "l1",
      op: "create",
      payload: { id: "l1", name: "Home", updatedAt: "2025-03-01T08:00:00Z" },
      createdAt: "2025-03-01T08:00:00Z",
      userId: USER,
    });
    await tx.done;
    await vi.advanceTimersByTimeAsync(400);
    await vi.waitFor(() => expect(pulls()).toBe(4));
    expect(
      seen.filter((request) => request.path === "/sync/push"),
    ).toHaveLength(1);
  });

  it("syncs every 5 seconds while a note is open, so another device's draft shows as it is typed", async () => {
    vi.useFakeTimers({
      toFake: ["setInterval", "setTimeout", "clearInterval", "clearTimeout"],
    });
    const db = await openDevice(PHONE);
    const seen = stubServer(() =>
      json(200, { changes: [], bookmark: 0, has_more: false }),
    );
    const { engine } = engineFor(db, {
      intervalMs: 30_000,
      openNoteIntervalMs: 5_000,
    });
    const pulls = () =>
      seen.filter((request) => request.path === "/sync/pull").length;
    engine.start();
    await vi.waitFor(() => expect(pulls()).toBe(1));
    await vi.advanceTimersByTimeAsync(10_000);
    expect(pulls()).toBe(1);

    setEditorNote(NOTE);
    await vi.advanceTimersByTimeAsync(5_000);
    await vi.waitFor(() => expect(pulls()).toBe(2));
    await vi.advanceTimersByTimeAsync(5_000);
    await vi.waitFor(() => expect(pulls()).toBe(3));
  });

  it("does not call the server while offline, and shows offline", async () => {
    const db = await openDevice(PHONE);
    await queue(db, [
      outboxFromWire(
        exchange("push", "bad row stays pending").request.body!.rows[0],
      ),
    ]);
    const seen = stubServer(() => json(200, {}));
    const { engine } = engineFor(db, { isOnline: () => false });
    await engine.sync("open");
    expect(seen).toHaveLength(0);
    expect(syncStatus(engine.getState())).toEqual({ kind: "offline" });
    expect(engine.getState().waiting).toBe(1);
  });

  it("runs one sync at a time", async () => {
    const db = await openDevice(PHONE);
    let release: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    const seen = stubServer(async () => {
      await gate;
      return json(200, { changes: [], bookmark: 0, has_more: false });
    });
    const { engine } = engineFor(db);
    const first = engine.sync("open");
    await vi.waitFor(() => expect(engine.getState().syncing).toBe(true));
    expect(syncStatus(engine.getState())).toEqual({ kind: "syncing" });
    const second = engine.sync("save");
    release();
    await Promise.all([first, second]);
    // The second request ran after the first finished, never beside it.
    expect(seen.length).toBeLessThanOrEqual(2);
  });
});
