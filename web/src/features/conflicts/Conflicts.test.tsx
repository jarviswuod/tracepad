import {
  cleanup,
  render,
  screen,
  waitFor,
  within,
} from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { deleteDB } from "idb";
import { MemoryRouter } from "react-router-dom";
import { afterEach, describe, expect, it } from "vitest";
import { AppRoutes } from "../../app/AppRoutes";
import { openTracepadDb, type TracepadDatabase } from "../../data/db";
import { ensureDeviceId } from "../../data/notes";
import type { Conflict, Note, NoteVersion } from "../../domain/types";

const opened: TracepadDatabase[] = [];
const names: string[] = [];

async function open() {
  const name = `tracepad-conflicts-ui-${crypto.randomUUID()}`;
  names.push(name);
  const db = await openTracepadDb(name);
  opened.push(db);
  return db;
}

afterEach(async () => {
  cleanup();
  opened.splice(0).forEach((db) => db.close());
  await Promise.all(names.splice(0).map((name) => deleteDB(name)));
});

const noteId = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
const phone = "22222222-2222-4222-8222-222222222222";

function version(
  id: string,
  parent: string | null,
  body: string,
  receivedAt: string,
): NoteVersion {
  return {
    id,
    noteId,
    parentVersionId: parent,
    deviceId: phone,
    kind: "text",
    title: "Groceries",
    body,
    checklistItems: null,
    createdAt: "2026-11-24T10:00:00.000Z",
    receivedAt,
  };
}

function note(patch: Partial<Note>): Note {
  return {
    id: noteId,
    userId: "user-1",
    currentVersionId: "v2",
    isPinned: false,
    isArchived: false,
    color: null,
    trashedAt: null,
    sortPosition: null,
    createdAt: "2026-11-24T09:00:00.000Z",
    updatedAt: "2026-11-24T10:00:00.000Z",
    serverUpdatedAt: "2026-11-24T09:00:01.000Z",
    ...patch,
  };
}

const conflict: Conflict = {
  id: "c1",
  noteId,
  mergedVersionId: "v2",
  conflictingVersionId: "v3",
  detectedAt: "2026-11-24T11:00:01.000Z",
  resolvedAt: null,
  chosenVersionId: null,
};

async function withConflict() {
  const db = await open();
  await db.put(
    "noteVersions",
    version("v1", null, "Milk Eggs", "2026-11-24T09:00:01.000Z"),
  );
  await db.put(
    "noteVersions",
    version("v2", "v1", "Milk Eggs Bread", "2026-11-24T10:00:01.000Z"),
  );
  await db.put(
    "noteVersions",
    version("v3", "v1", "Milk Eggs Tea", "2026-11-24T11:00:01.000Z"),
  );
  await db.put("notes", note({}));
  await db.put("conflicts", conflict);
  return db;
}

function renderAt(db: TracepadDatabase, path: string) {
  render(
    <MemoryRouter initialEntries={[path]}>
      <AppRoutes db={db} />
    </MemoryRouter>,
  );
}

describe("conflict badge and compare", () => {
  it("shows a badge on the card that opens the compare screen, outgoing in red and incoming in green", async () => {
    const db = await withConflict();
    renderAt(db, "/home");
    const user = userEvent.setup();
    await user.click(
      await screen.findByRole("button", {
        name: "Conflict: compare versions of Groceries, Milk Eggs Bread",
      }),
    );

    const outgoing = await screen.findByRole("region", {
      name: "Outgoing version",
    });
    const incoming = screen.getByRole("region", { name: "Incoming version" });
    expect(within(outgoing).getByText("Bread")).toHaveClass("diff-removed");
    expect(within(incoming).getByText("Tea")).toHaveClass("diff-added");
  });

  it("picking a version makes it current, keeps the other, and removes the badge", async () => {
    const db = await withConflict();
    await ensureDeviceId(db);
    renderAt(db, "/conflict/" + noteId);
    const user = userEvent.setup();
    await user.click(
      await screen.findByRole("button", { name: "Keep incoming" }),
    );

    expect(
      await screen.findByRole("button", { name: /Groceries, Milk Eggs Tea/ }),
    ).toBeInTheDocument();
    expect(
      screen.queryByRole("button", { name: /^Conflict:/ }),
    ).not.toBeInTheDocument();
    expect((await db.get("notes", noteId))?.currentVersionId).toBe("v3");
    expect(await db.count("noteVersions")).toBe(3);
    expect((await db.get("conflicts", "c1"))?.chosenVersionId).toBe("v3");
    const rows = await db.getAll("outbox");
    expect(rows.map((row) => `${row.entityType}:${row.op}`)).toEqual([
      "conflict:update",
    ]);
  });

  it('"Decide later" changes nothing and the badge stays', async () => {
    const db = await withConflict();
    renderAt(db, "/conflict/" + noteId);
    const user = userEvent.setup();
    await user.click(
      await screen.findByRole("button", { name: "Decide later" }),
    );

    expect(
      await screen.findByRole("button", { name: /^Conflict:/ }),
    ).toBeInTheDocument();
    expect((await db.get("notes", noteId))?.currentVersionId).toBe("v2");
    expect((await db.get("conflicts", "c1"))?.resolvedAt).toBeNull();
    expect(await db.count("outbox")).toBe(0);
  });
});

describe("edited after a trash", () => {
  it('keeps the note in the trash with the new version and offers "Restore?"', async () => {
    const db = await open();
    await db.put(
      "noteVersions",
      version("v1", null, "Milk Eggs", "2026-11-24T09:00:01.000Z"),
    );
    await db.put(
      "noteVersions",
      version("v2", "v1", "Edited offline", "2026-11-24T11:00:01.000Z"),
    );
    await db.put(
      "notes",
      note({
        trashedAt: "2026-11-24T10:00:00.000Z",
        serverUpdatedAt: "2026-11-24T10:00:01.000Z",
      }),
    );
    renderAt(db, "/trash");

    const banner = await screen.findByRole("status");
    expect(banner).toHaveTextContent(
      "Edited on another device after being trashed.",
    );
    expect(
      screen.getByRole("button", { name: "Groceries, Edited offline" }),
    ).toBeInTheDocument();

    await userEvent
      .setup()
      .click(within(banner).getByRole("button", { name: "Restore?" }));
    await waitFor(async () =>
      expect((await db.get("notes", noteId))?.trashedAt).toBeNull(),
    );
    expect((await db.get("notes", noteId))?.currentVersionId).toBe("v2");
  });
});
