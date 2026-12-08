import {
  cleanup,
  fireEvent,
  render,
  screen,
  waitFor,
} from "@testing-library/react";
import { deleteDB } from "idb";
import { afterEach, describe, expect, it } from "vitest";
import { MemoryRouter } from "react-router-dom";
import { AppRoutes } from "../../app/AppRoutes";
import { openTracepadDb, type TracepadDatabase } from "../../data/db";
import { commitNoteText, ensureDeviceId } from "../../data/notes";
import {
  getEditorNote,
  pulledChanges,
  setEditorNote,
} from "../../sync/signals";

const opened: TracepadDatabase[] = [];
const names: string[] = [];

afterEach(async () => {
  cleanup();
  setEditorNote(null);
  opened.splice(0).forEach((db) => db.close());
  await Promise.all(names.splice(0).map((name) => deleteDB(name)));
});

async function seeded() {
  const name = `tracepad-syncboard-${crypto.randomUUID()}`;
  names.push(name);
  const db = await openTracepadDb(name);
  opened.push(db);
  const noteId = crypto.randomUUID();
  await commitNoteText(db, {
    noteId,
    deviceId: await ensureDeviceId(db),
    openedVersionId: null,
    opened: { title: null, body: null },
    next: { title: "Shopping", body: "Milk" },
    now: "2026-11-24T12:00:00.000Z",
  });
  render(
    <MemoryRouter>
      <h1>Tracepad</h1>
      <AppRoutes db={db} />
    </MemoryRouter>,
  );
  await screen.findByRole("button", { name: /Shopping/ });
  return { db, noteId };
}

describe("the board and sync", () => {
  it("tells sync which note is open in the editor, and clears it when the editor closes", async () => {
    const { noteId } = await seeded();
    expect(getEditorNote()).toBeNull();
    fireEvent.click(screen.getByRole("button", { name: /Shopping/ }));
    await screen.findByLabelText("Body");
    expect(getEditorNote()).toBe(noteId);
    fireEvent.pointerDown(screen.getByRole("heading", { name: "Tracepad" }));
    await waitFor(() => expect(getEditorNote()).toBeNull());
  });

  it("shows a note that arrives from another device after a pull, without a reload", async () => {
    const { db } = await seeded();
    const version = {
      id: crypto.randomUUID(),
      noteId: crypto.randomUUID(),
      parentVersionId: null,
      deviceId: crypto.randomUUID(),
      kind: "text" as const,
      title: "From the phone",
      body: "Hello",
      checklistItems: null,
      createdAt: "2026-11-24T13:00:00.000Z",
      receivedAt: "2026-11-24T13:00:01.000Z",
    };
    await db.put("noteVersions", version);
    await db.put("notes", {
      id: version.noteId,
      userId: null,
      currentVersionId: version.id,
      isPinned: false,
      isArchived: false,
      color: null,
      trashedAt: null,
      sortPosition: null,
      createdAt: version.createdAt,
      updatedAt: version.createdAt,
      serverUpdatedAt: version.receivedAt,
    });
    expect(screen.queryByRole("button", { name: /From the phone/ })).toBeNull();
    pulledChanges();
    expect(
      await screen.findByRole("button", { name: /From the phone/ }),
    ).toBeInTheDocument();
  });
});
