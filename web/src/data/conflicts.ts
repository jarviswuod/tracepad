import type {
  Conflict,
  HistoryEvent,
  IsoTimestamp,
  Note,
  NoteVersion,
  Uuid,
} from "../domain/types";
import { openConflict, parentsOf, pointerAfterPick } from "../domain/conflicts";
import type { TracepadDatabase } from "./db";
import { queueOutbox } from "./outbox";

function noteRange(noteId: Uuid): IDBKeyRange {
  return IDBKeyRange.bound([noteId, ""], [noteId, "\uffff"]);
}

/** Await the writes and the commit. A failed write still settles `done`, so an abort is not left unhandled. */
async function finishTransaction(
  writing: Promise<void>,
  done: Promise<void>,
): Promise<void> {
  const settled = done.then(
    () => undefined,
    () => undefined,
  );
  try {
    await writing;
    await done;
  } catch (error) {
    await settled;
    throw error;
  }
}

export type ConflictCompare = {
  conflict: Conflict;
  note: Note;
  /** The edit that reached the server first, current now. */
  merged: NoteVersion;
  /** The edit that arrived later, behind the badge. */
  conflicting: NoteVersion;
};

/** The note's open conflict with both versions, or null when there is none or a version is missing. */
export async function getOpenConflict(
  db: TracepadDatabase,
  noteId: Uuid,
): Promise<ConflictCompare | null> {
  const tx = db.transaction(["conflicts", "notes", "noteVersions"], "readonly");
  const conflict = openConflict(
    await tx.objectStore("conflicts").index("byNoteId").getAll(noteId),
  );
  const note = await tx.objectStore("notes").get(noteId);
  const merged = conflict
    ? await tx.objectStore("noteVersions").get(conflict.mergedVersionId)
    : undefined;
  const conflicting = conflict
    ? await tx.objectStore("noteVersions").get(conflict.conflictingVersionId)
    : undefined;
  await tx.done;
  if (!conflict || !note || !merged || !conflicting) return null;
  return { conflict, note, merged, conflicting };
}

/**
 * Pick one version of a conflict. Same transaction: the conflict is resolved, the note points at the
 * chosen version (unless it already moved past it), one history entry, and one conflict outbox row,
 * so the pick reaches every device. Both versions stay in history. A resolved or missing conflict,
 * or a version that is not one of its two, is left alone.
 */
export async function pickConflictVersion(
  db: TracepadDatabase,
  input: {
    conflictId: Uuid;
    chosenVersionId: Uuid;
    deviceId: Uuid;
    now?: IsoTimestamp;
  },
): Promise<boolean> {
  const now = input.now ?? new Date().toISOString();
  const tx = db.transaction(
    ["conflicts", "notes", "noteVersions", "historyEvents", "outbox"],
    "readwrite",
  );
  let picked = false;
  const writing = (async () => {
    const conflict = await tx.objectStore("conflicts").get(input.conflictId);
    if (!conflict || conflict.resolvedAt != null) return;
    if (
      input.chosenVersionId !== conflict.mergedVersionId &&
      input.chosenVersionId !== conflict.conflictingVersionId
    )
      return;
    const note = await tx.objectStore("notes").get(conflict.noteId);
    if (!note) return;
    const versions = await tx
      .objectStore("noteVersions")
      .index("byNoteCreatedAt")
      .getAll(noteRange(note.id));
    const resolved: Conflict = {
      ...conflict,
      resolvedAt: now,
      chosenVersionId: input.chosenVersionId,
    };
    await tx.objectStore("conflicts").put(resolved);
    await tx.objectStore("notes").put({
      ...note,
      currentVersionId: pointerAfterPick(
        input.chosenVersionId,
        note.currentVersionId,
        parentsOf(versions),
      ),
    });
    const entry: HistoryEvent = {
      id: crypto.randomUUID(),
      noteId: note.id,
      deviceId: input.deviceId,
      type: "conflict_resolved",
      payload: null,
      occurredAt: now,
    };
    await tx.objectStore("historyEvents").put(entry);
    await queueOutbox(tx.objectStore("outbox"), {
      entityType: "conflict",
      entityId: resolved.id,
      op: "update",
      payload: resolved,
      createdAt: now,
      userId: note.userId,
    });
    picked = true;
  })();
  await finishTransaction(writing, tx.done);
  return picked;
}
