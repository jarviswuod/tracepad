import { deleteDB } from "idb";
import { afterEach, describe, expect, it } from "vitest";
import { openTracepadDb, type TracepadDatabase } from "../data/db";
import { commitNoteText, ensureDeviceId } from "../data/notes";
import { listPendingOutbox } from "../data/outbox";
import { joinAccount } from "../data/session";
import { exchange, json, stubServer } from "../test/syncFixtures";
import { createSyncEngine } from "./engine";

const GUEST_NOTE = "99999999-9999-4999-8999-999999999999";
const ACCOUNT_NOTE = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
const names: string[] = [];
const opened: TracepadDatabase[] = [];

afterEach(async () => {
  opened.splice(0).forEach((db) => db.close());
  await Promise.all(names.splice(0).map((name) => deleteDB(name)));
});

describe("guest notes join the account, then sync", () => {
  it("pushes the guest rows with the user, pulls the account's notes, and replaces nothing", async () => {
    const name = `tracepad-join-${crypto.randomUUID()}`;
    names.push(name);
    const db = await openTracepadDb(name);
    opened.push(db);
    const deviceId = await ensureDeviceId(db);
    await commitNoteText(db, {
      noteId: GUEST_NOTE,
      deviceId,
      openedVersionId: null,
      opened: { title: null, body: null },
      next: { title: "Written signed out", body: "Before the account" },
    });
    const guestRows = (await listPendingOutbox(db)).filter(
      (row) => row.entityType !== "draft",
    );
    expect(guestRows.length).toBeGreaterThan(0);

    await joinAccount(db, "user-1");
    // Joining only labels the rows. They are still waiting to be pushed.
    const pending = await listPendingOutbox(db);
    expect(pending.every((row) => row.userId === "user-1")).toBe(true);

    const firstPage = exchange("pull", "full download, first page");
    const seen = stubServer((request) => {
      if (request.path === "/sync/push")
        return json(200, {
          accepted: request.body.rows.map((row: { id: string }) => ({
            id: row.id,
            seq: 100,
          })),
          rejected: [],
          conflicts: [],
        });
      const since = request.query.get("since");
      return since === "0"
        ? json(200, { ...firstPage.response.body, has_more: false })
        : json(200, { changes: [], bookmark: Number(since), has_more: false });
    });

    await createSyncEngine({ db, isOnline: () => true }).sync("open");

    const pushed = seen.find((request) => request.path === "/sync/push");
    expect(pushed?.body.rows.map((row: { id: string }) => row.id)).toEqual(
      guestRows.map((row) => row.id),
    );
    expect(seen.map((request) => request.path)).toContain("/sync/pull");
    expect(
      (await listPendingOutbox(db)).filter((row) => row.entityType !== "draft"),
    ).toEqual([]);
    // Both sets are on the device. The guest note keeps its text.
    expect((await db.get("notes", GUEST_NOTE))?.userId).toBe("user-1");
    expect(await db.get("notes", ACCOUNT_NOTE)).toBeDefined();
    const versions = await db.getAllFromIndex(
      "noteVersions",
      "byNoteCreatedAt",
      IDBKeyRange.bound([GUEST_NOTE, ""], [GUEST_NOTE, "\uffff"]),
    );
    expect(versions[0]).toMatchObject({
      title: "Written signed out",
      body: "Before the account",
    });
  });
});
