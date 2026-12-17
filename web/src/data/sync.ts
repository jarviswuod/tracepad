import type { IDBPTransaction } from "idb";
import type {
  ChangeOp,
  ChecklistTick,
  Conflict,
  Draft,
  EntityType,
  HistoryEvent,
  IsoTimestamp,
  Label,
  LocalSyncState,
  Note,
  NoteLabel,
  NoteVersion,
  OutboxRow,
  Reminder,
  Uuid,
} from "../domain/types";
import {
  arrive,
  parentsOf,
  pointerAfterConflict,
  pointerAfterNoteRow,
  type ParentOf,
} from "../domain/conflicts";
import type { TracepadDB, TracepadDatabase } from "./db";
import { ensureDeviceId } from "./notes";
import { remindersChanged } from "./reminders";

/** What a pulled row carries for each entity. Device-only columns are filled in when it is applied. */
export type NoteRecord = Pick<
  Note,
  | "id"
  | "currentVersionId"
  | "isPinned"
  | "isArchived"
  | "color"
  | "trashedAt"
  | "createdAt"
  | "updatedAt"
>;
export type LabelRecord = Pick<Label, "id" | "name" | "updatedAt">;
export type ReminderRecord = Pick<
  Reminder,
  | "noteId"
  | "fireAt"
  | "repeatInterval"
  | "lastFiredAt"
  | "dismissedAt"
  | "updatedAt"
>;
export type VersionRecord = Omit<NoteVersion, "receivedAt">;

type Upsert =
  | { op: "create" | "update"; entityType: "note"; record: NoteRecord }
  | { op: "create" | "update"; entityType: "version"; record: VersionRecord }
  | { op: "create" | "update"; entityType: "tick"; record: ChecklistTick }
  | { op: "create" | "update"; entityType: "conflict"; record: Conflict }
  | { op: "create" | "update"; entityType: "history"; record: HistoryEvent }
  | { op: "create" | "update"; entityType: "label"; record: LabelRecord }
  | { op: "create" | "update"; entityType: "note_label"; record: NoteLabel }
  | { op: "create" | "update"; entityType: "reminder"; record: ReminderRecord }
  | { op: "create" | "update"; entityType: "draft"; record: Draft };

type Removal = {
  op: Extract<ChangeOp, "delete" | "purge">;
  entityType: EntityType;
  record: null;
};

type PulledBase = {
  seq: number;
  entityId: Uuid;
  /** The note this row belongs to, or null for a label. */
  noteId: Uuid | null;
  /** Server receive time. */
  receivedAt: IsoTimestamp;
  /** The device that pushed the row, and its name ("Laptop"). */
  deviceId?: Uuid | null;
  deviceName?: string | null;
};

/** One change_log row from the server, already turned into device field names. */
export type PulledChange = PulledBase & (Upsert | Removal);

function isRemoval(change: PulledChange): change is PulledBase & Removal {
  return change.op === "delete" || change.op === "purge";
}

type ApplyTx = IDBPTransaction<
  TracepadDB,
  [
    "notes",
    "noteVersions",
    "checklistTicks",
    "drafts",
    "devices",
    "conflicts",
    "historyEvents",
    "labels",
    "noteLabels",
    "reminders",
    "outbox",
  ],
  "readwrite"
>;

const pendingRange = IDBKeyRange.bound(["pending", ""], ["pending", "\uffff"]);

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

export async function getLocalSyncState(
  db: TracepadDatabase,
): Promise<LocalSyncState> {
  const deviceId = await ensureDeviceId(db);
  const state = await db.get("localSyncState", deviceId);
  return state ?? { deviceId, userId: null, bookmark: 0, lastSyncAt: null };
}

/** Written only after the pulled rows have committed. */
export async function saveBookmark(
  db: TracepadDatabase,
  bookmark: number,
  lastSyncAt: IsoTimestamp,
): Promise<void> {
  const state = await getLocalSyncState(db);
  await db.put("localSyncState", { ...state, bookmark, lastSyncAt });
}

/**
 * Pending rows, oldest first. A draft waits until its note exists on this device: a brand-new
 * note has no note row until its first version, and the server needs the note for the draft.
 */
export async function listPushableOutbox(
  db: TracepadDatabase,
): Promise<OutboxRow[]> {
  const rows = await db.getAllFromIndex(
    "outbox",
    "byStatusCreatedAt",
    pendingRange,
  );
  const pushable: OutboxRow[] = [];
  for (const row of rows) {
    if (row.entityType === "draft" && !(await db.get("notes", row.entityId)))
      continue;
    pushable.push(row);
  }
  return pushable;
}

export async function countWaiting(db: TracepadDatabase): Promise<number> {
  return (await listPushableOutbox(db)).length;
}

/** Rows the server refused stay pending. Each keeps the reason and one more attempt. */
export async function recordOutboxRejections(
  db: TracepadDatabase,
  rejected: readonly { id: Uuid; message: string }[],
): Promise<void> {
  if (rejected.length === 0) return;
  const tx = db.transaction("outbox", "readwrite");
  const writing = (async () => {
    for (const { id, message } of rejected) {
      const row = await tx.store.get(id);
      if (!row || row.status !== "pending") continue;
      await tx.store.put({
        ...row,
        attempts: row.attempts + 1,
        lastError: message,
      });
    }
  })();
  await finishTransaction(writing, tx.done);
}

export type ApplyResult = {
  /** The bookmark that is safe to save. It stops before the first row held back for the open note. */
  bookmark: number;
  /** True when a row was held back. The next pull offers it again. */
  deferred: boolean;
};

function atOrAfter(incoming: IsoTimestamp, local: IsoTimestamp): boolean {
  return Date.parse(incoming) >= Date.parse(local);
}

/**
 * Apply pulled rows in one transaction. A row is applied when this device has nothing for it or the
 * row is not older than what is stored, whatever its seq. A newer local change is left alone.
 * Note rows follow server receive order instead (see `applyOne`), and text follows parent links and
 * the server's conflict rows (domain/conflicts.ts).
 * Rows for `openNoteId` are not applied: the note being typed in is never touched. Drafts from
 * other devices are the exception, since they never touch this device's text: the open note shows
 * them read-only ("Laptop is editing"). This device's own drafts are never replaced by a pull.
 */
export async function applyPulledChanges(
  db: TracepadDatabase,
  input: {
    changes: readonly PulledChange[];
    since: number;
    bookmark: number;
    userId: Uuid | null;
    openNoteId: Uuid | null;
  },
): Promise<ApplyResult> {
  const { changes, userId, openNoteId } = input;
  const ownDeviceId = await ensureDeviceId(db);
  let firstHeldBack: number | null = null;
  const tx = db.transaction(
    [
      "notes",
      "noteVersions",
      "checklistTicks",
      "drafts",
      "devices",
      "conflicts",
      "historyEvents",
      "labels",
      "noteLabels",
      "reminders",
      "outbox",
    ],
    "readwrite",
  );
  let remindersTouched = false;
  const writing = (async () => {
    for (const change of changes) {
      if (change.entityType === "draft") {
        await applyDraft(tx, change, ownDeviceId);
        continue;
      }
      if (openNoteId != null && change.noteId === openNoteId) {
        firstHeldBack ??= change.seq;
        continue;
      }
      if (change.entityType === "reminder" || change.entityType === "note")
        remindersTouched = true;
      await applyOne(tx, change, userId);
    }
  })().catch((error: unknown) => {
    // A write that throws would not undo the ones before it. Abort so none of the rows stay.
    try {
      tx.abort();
    } catch {
      // Already finished.
    }
    throw error;
  });
  await finishTransaction(writing, tx.done);
  if (remindersTouched) remindersChanged();
  if (firstHeldBack == null)
    return { bookmark: input.bookmark, deferred: false };
  return { bookmark: Math.max(input.since, firstHeldBack - 1), deferred: true };
}

async function applyOne(
  tx: ApplyTx,
  change: PulledChange,
  userId: Uuid | null,
): Promise<void> {
  if (isRemoval(change)) {
    if (change.op === "purge" && change.entityType === "note")
      await removeNote(tx, change.entityId);
    else if (change.op === "delete" && change.entityType === "label")
      await removeLabel(tx, change.entityId);
    else if (change.op === "delete" && change.entityType === "reminder") {
      await tx.objectStore("reminders").delete(change.entityId);
    }
    return;
  }
  switch (change.entityType) {
    case "note": {
      const local = await tx.objectStore("notes").get(change.record.id);
      // Later wins by server receive time, never the device clock. A row older than the one this
      // device holds is skipped, even after the bookmark. A change this device has not sent yet will
      // reach the server after this row, so it is kept.
      if (
        local &&
        ((local.serverUpdatedAt != null &&
          !atOrAfter(change.receivedAt, local.serverUpdatedAt)) ||
          (await hasPendingNoteRow(tx, local.id)))
      )
        return;
      // The text pointer only moves forward. A row built on an older version keeps the newer text.
      const currentVersionId = local
        ? pointerAfterNoteRow(
            change.record.currentVersionId,
            local.currentVersionId,
            await noteParents(tx, local.id),
          )
        : change.record.currentVersionId;
      await tx.objectStore("notes").put({
        ...change.record,
        currentVersionId,
        updatedAt: local
          ? later(local.updatedAt, change.record.updatedAt)
          : change.record.updatedAt,
        userId: local?.userId ?? userId,
        sortPosition: local?.sortPosition ?? null,
        serverUpdatedAt: change.receivedAt,
      });
      return;
    }
    case "version": {
      const local = await tx.objectStore("noteVersions").get(change.record.id);
      // A version never changes. Only its receive time can be new.
      if (local) {
        if (local.receivedAt == null) {
          await tx
            .objectStore("noteVersions")
            .put({ ...local, receivedAt: change.receivedAt });
        }
        return;
      }
      await tx
        .objectStore("noteVersions")
        .put({ ...change.record, receivedAt: change.receivedAt });
      await followVersion(tx, change.record);
      return;
    }
    case "tick": {
      const key: [Uuid, Uuid] = [change.record.noteId, change.record.itemId];
      const local = await tx.objectStore("checklistTicks").get(key);
      if (local && !atOrAfter(change.record.updatedAt, local.updatedAt)) return;
      await tx.objectStore("checklistTicks").put(change.record);
      return;
    }
    case "conflict": {
      const local = await tx.objectStore("conflicts").get(change.record.id);
      // A resolved conflict is not reopened by an older, unresolved copy.
      if (local?.resolvedAt != null && change.record.resolvedAt == null) return;
      await tx.objectStore("conflicts").put(change.record);
      await followConflict(tx, change.record);
      return;
    }
    case "history": {
      if (await tx.objectStore("historyEvents").get(change.record.id)) return;
      await tx.objectStore("historyEvents").put(change.record);
      return;
    }
    case "label": {
      const local = await tx.objectStore("labels").get(change.record.id);
      if (local && !atOrAfter(change.record.updatedAt, local.updatedAt)) return;
      await tx
        .objectStore("labels")
        .put({ ...change.record, userId: local?.userId ?? userId });
      return;
    }
    case "note_label": {
      const key: [Uuid, Uuid] = [change.record.noteId, change.record.labelId];
      const local = await tx.objectStore("noteLabels").get(key);
      if (local && !atOrAfter(change.record.updatedAt, local.updatedAt)) return;
      await tx.objectStore("noteLabels").put(change.record);
      return;
    }
    case "reminder": {
      const local = await tx.objectStore("reminders").get(change.record.noteId);
      if (local && !atOrAfter(change.record.updatedAt, local.updatedAt)) return;
      await tx.objectStore("reminders").put({
        ...change.record,
        userId: local?.userId ?? userId,
        pushSentAt: local?.pushSentAt ?? null,
      });
      return;
    }
    case "draft":
      // Applied by applyDraft.
      return;
  }
}

/**
 * Another device's draft: kept per note and device, so it never replaces this device's draft.
 * A delete means that draft became a version there (or was discarded), so it goes here too.
 */
async function applyDraft(
  tx: ApplyTx,
  change: PulledChange,
  ownDeviceId: Uuid,
): Promise<void> {
  if (isRemoval(change)) {
    if (change.op !== "delete" || change.deviceId == null) return;
    if (change.deviceId === ownDeviceId) return;
    await tx.objectStore("drafts").delete([change.entityId, change.deviceId]);
    return;
  }
  if (change.entityType !== "draft") return;
  const draft = change.record;
  if (draft.deviceId === ownDeviceId) return;
  const key: [Uuid, Uuid] = [draft.noteId, draft.deviceId];
  const local = await tx.objectStore("drafts").get(key);
  if (local && !atOrAfter(draft.updatedAt, local.updatedAt)) return;
  await tx.objectStore("drafts").put(draft);
  if (change.deviceName)
    await tx
      .objectStore("devices")
      .put({ id: draft.deviceId, name: change.deviceName });
}

function later(a: IsoTimestamp, b: IsoTimestamp): IsoTimestamp {
  return Date.parse(b) > Date.parse(a) ? b : a;
}

async function hasPendingNoteRow(tx: ApplyTx, noteId: Uuid): Promise<boolean> {
  const pending = await tx
    .objectStore("outbox")
    .index("byStatusCreatedAt")
    .getAll(pendingRange);
  return pending.some(
    (row) => row.entityType === "note" && row.entityId === noteId,
  );
}

/** The parent links of every version of one note this device holds. */
async function noteParents(tx: ApplyTx, noteId: Uuid): Promise<ParentOf> {
  const range = IDBKeyRange.bound([noteId, ""], [noteId, "\uffff"]);
  return parentsOf(
    await tx.objectStore("noteVersions").index("byNoteCreatedAt").getAll(range),
  );
}

/**
 * An edit from another device. Built on the version shown here, it becomes current. Built on a
 * version that is no longer current, it waits: the server's conflict row follows it.
 * A trashed or archived note stays where it is.
 */
async function followVersion(
  tx: ApplyTx,
  version: VersionRecord,
): Promise<void> {
  const note = await tx.objectStore("notes").get(version.noteId);
  if (!note) return;
  const conflicts = await tx
    .objectStore("conflicts")
    .index("byNoteId")
    .getAll(version.noteId);
  const arrival = arrive({
    versionId: version.id,
    parentVersionId: version.parentVersionId,
    currentVersionId: note.currentVersionId,
    openConflictOnParent: conflicts.some(
      (c) =>
        c.resolvedAt == null &&
        c.conflictingVersionId === version.parentVersionId,
    ),
    parentOf: await noteParents(tx, version.noteId),
  });
  if (arrival !== "fast-forward") return;
  await tx.objectStore("notes").put({
    ...note,
    currentVersionId: version.id,
    updatedAt: later(note.updatedAt, version.createdAt),
  });
}

/** An open conflict shows the merged edit. A pick shows the chosen one. Nothing is deleted. */
async function followConflict(tx: ApplyTx, conflict: Conflict): Promise<void> {
  const note = await tx.objectStore("notes").get(conflict.noteId);
  if (!note) return;
  const parentOf = await noteParents(tx, conflict.noteId);
  const target = pointerAfterConflict(
    conflict,
    note.currentVersionId,
    parentOf,
  );
  // A version this device doesn't hold yet would leave the card empty. The pointer waits for it.
  if (target === note.currentVersionId || parentOf(target) === undefined)
    return;
  await tx.objectStore("notes").put({ ...note, currentVersionId: target });
}

async function removeLabel(tx: ApplyTx, labelId: Uuid): Promise<void> {
  const links = await tx
    .objectStore("noteLabels")
    .index("byLabelId")
    .getAll(labelId);
  for (const link of links)
    await tx.objectStore("noteLabels").delete([link.noteId, link.labelId]);
  await tx.objectStore("labels").delete(labelId);
}

/** The note and everything that hangs off it, as a purge on another device removes it. Nothing is queued. */
async function removeNote(tx: ApplyTx, noteId: Uuid): Promise<void> {
  const range = IDBKeyRange.bound([noteId, ""], [noteId, "\uffff"]);
  for (const version of await tx
    .objectStore("noteVersions")
    .index("byNoteCreatedAt")
    .getAll(range)) {
    await tx.objectStore("noteVersions").delete(version.id);
  }
  for (const tick of await tx.objectStore("checklistTicks").getAll()) {
    if (tick.noteId === noteId)
      await tx.objectStore("checklistTicks").delete([tick.noteId, tick.itemId]);
  }
  for (const draft of await tx.objectStore("drafts").getAll()) {
    if (draft.noteId === noteId)
      await tx.objectStore("drafts").delete([draft.noteId, draft.deviceId]);
  }
  for (const conflict of await tx
    .objectStore("conflicts")
    .index("byNoteId")
    .getAll(noteId)) {
    await tx.objectStore("conflicts").delete(conflict.id);
  }
  for (const entry of await tx
    .objectStore("historyEvents")
    .index("byNoteOccurredAt")
    .getAll(range)) {
    await tx.objectStore("historyEvents").delete(entry.id);
  }
  for (const link of await tx.objectStore("noteLabels").getAll()) {
    if (link.noteId === noteId)
      await tx.objectStore("noteLabels").delete([link.noteId, link.labelId]);
  }
  await tx.objectStore("reminders").delete(noteId);
  await tx.objectStore("notes").delete(noteId);
}
