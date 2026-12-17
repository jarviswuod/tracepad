import type { TracepadDatabase } from "./db";
import { isTrashed, TRASH_RETENTION_DAYS } from "../domain/trash";
import {
  decideContentCut,
  normalizeChecklistItems,
  normalizeField,
  normalizeNoteText,
  sameChecklistItems,
  type NoteContent,
} from "../domain/versioning";
import type {
  ChecklistItem,
  ChecklistTick,
  Draft,
  HistoryEvent,
  IsoTimestamp,
  Label,
  Note,
  NoteKind,
  NoteLabel,
  NoteVersion,
  OutboxRow,
  Uuid,
} from "../domain/types";
import {
  orderNotes,
  type BoardSort,
  type TimeSort,
} from "../domain/boardOrder";
import { editedAfterTrash, openConflict } from "../domain/conflicts";
import type { Conflict } from "../domain/types";
import { listPendingOutbox, queueOutbox } from "./outbox";
import { purgeExpiredTrash } from "./trash";

export type { BoardSort, TimeSort };

export type ListedNote = {
  note: Note;
  version: NoteVersion;
};

export type CommitResult =
  | { kind: "discard" }
  | { kind: "unchanged" }
  | { kind: "cut"; versionId: Uuid };

const deviceIdLocks = new Map<string, Promise<Uuid>>();
const recoveryLocks = new Map<string, Promise<void>>();

function nowStamp(now?: IsoTimestamp): IsoTimestamp {
  return now ?? new Date().toISOString();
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

/** This device's id, stored in local sync state. Created on first use, including while signed out. */
export function ensureDeviceId(db: TracepadDatabase): Promise<Uuid> {
  const inFlight = deviceIdLocks.get(db.name);
  if (inFlight) return inFlight;

  const created = (async () => {
    const rows = await db.getAll("localSyncState");
    if (rows.length > 0) return rows[0].deviceId;
    const deviceId = crypto.randomUUID();
    await db.put("localSyncState", {
      deviceId,
      userId: null,
      bookmark: 0,
      lastSyncAt: null,
    });
    return deviceId;
  })();

  deviceIdLocks.set(db.name, created);
  void created.then(
    () => deviceIdLocks.delete(db.name),
    () => deviceIdLocks.delete(db.name),
  );
  return created;
}

/** Newest edited first. Notes without a current version are skipped. */
export async function listNotes(db: TracepadDatabase): Promise<ListedNote[]> {
  const notes = await db.getAllFromIndex("notes", "byUpdatedAt");
  const listed: ListedNote[] = [];
  for (const note of notes.reverse()) {
    if (!note.currentVersionId) continue;
    const version = await db.get("noteVersions", note.currentVersionId);
    if (version) listed.push({ note, version });
  }
  return listed;
}

/** The note and its current text, or null when either row is missing. */
export async function getListedNote(
  db: TracepadDatabase,
  noteId: Uuid,
): Promise<ListedNote | null> {
  const note = await db.get("notes", noteId);
  if (!note?.currentVersionId) return null;
  const version = await db.get("noteVersions", note.currentVersionId);
  if (!version) return null;
  return { note, version };
}

export type BoardView =
  | { kind: "notes" }
  | { kind: "reminders" }
  | { kind: "archive" }
  | { kind: "trash" }
  | { kind: "label"; labelId: Uuid };

export type CardLabel = {
  id: Uuid;
  name: string;
};

export type BoardCard = ListedNote & {
  /** Days left out of 30. Set only on the trash view. */
  daysLeft: number | null;
  /** Active labels on this note, by name. A removed label is left off. */
  labels: CardLabel[];
  /** The open conflict behind the card's badge. Null or missing when there is none. */
  conflictId?: Uuid | null;
  /** Trash view only: the device whose edit reached the server after the note was trashed. */
  editedAfterTrashBy?: Uuid | null;
};

export type BoardQuery = {
  view: BoardView;
  sort: BoardSort;
  /** Used for trash days left. Defaults to the current time. */
  now?: IsoTimestamp;
  /** Time order that null sortPositions keep while Custom is selected. */
  customBase?: TimeSort;
};

const DAY_MS = 24 * 60 * 60 * 1000;

/** A note trashed at this moment has 30 days left. The count drops after each full day. */
function daysLeftInTrash(trashedAt: IsoTimestamp, now: IsoTimestamp): number {
  const elapsed = Date.parse(now) - Date.parse(trashedAt);
  if (!Number.isFinite(elapsed) || elapsed <= 0) return TRASH_RETENTION_DAYS;
  return Math.max(0, TRASH_RETENTION_DAYS - Math.floor(elapsed / DAY_MS));
}

function inView(
  note: Note,
  view: BoardView,
  labelNoteIds: Set<Uuid> | null,
  reminderNoteIds: Set<Uuid> | null,
): boolean {
  const trashed = isTrashed(note);
  switch (view.kind) {
    case "notes":
      return !trashed && !note.isArchived;
    case "archive":
      return !trashed && note.isArchived;
    case "trash":
      return trashed;
    case "label":
      // Archived notes stay on their label. Trashed notes stay in Trash.
      return !trashed && (labelNoteIds?.has(note.id) ?? false);
    case "reminders":
      // An archived reminder still fires. A trashed one is paused.
      return !trashed && (reminderNoteIds?.has(note.id) ?? false);
    default: {
      const unreachable: never = view;
      return unreachable;
    }
  }
}

function chipsByNote(
  storedLabels: Label[],
  links: NoteLabel[],
): Map<Uuid, CardLabel[]> {
  const names = new Map(storedLabels.map((label) => [label.id, label.name]));
  const byNote = new Map<Uuid, CardLabel[]>();
  for (const link of links) {
    if (link.isRemoved) continue;
    const name = names.get(link.labelId);
    if (name == null) continue;
    const chip: CardLabel = { id: link.labelId, name };
    const list = byNote.get(link.noteId);
    if (list) list.push(chip);
    else byNote.set(link.noteId, [chip]);
  }
  for (const list of byNote.values()) {
    list.sort(
      (a, b) =>
        a.name.localeCompare(b.name) ||
        (a.id < b.id ? -1 : a.id > b.id ? 1 : 0),
    );
  }
  return byNote;
}

/** Each note's open conflict id, for the badge. */
function openConflictsByNote(all: Conflict[]): Map<Uuid, Uuid> {
  const byNote = new Map<Uuid, Conflict[]>();
  for (const conflict of all) {
    const list = byNote.get(conflict.noteId);
    if (list) list.push(conflict);
    else byNote.set(conflict.noteId, [conflict]);
  }
  const open = new Map<Uuid, Uuid>();
  for (const [noteId, list] of byNote) {
    const found = openConflict(list);
    if (found) open.set(noteId, found.id);
  }
  return open;
}

function notesForView(
  db: TracepadDatabase,
  view: BoardView,
  sort: BoardSort,
): Promise<Note[]> {
  if (view.kind === "trash") return db.getAllFromIndex("notes", "byTrashedAt");
  if (sort === "created") return db.getAllFromIndex("notes", "byCreatedAt");
  return db.getAllFromIndex("notes", "byUpdatedAt");
}

/**
 * Pinned notes first, then recently edited, newest created, or custom drag order.
 * Notes and Archive hide trash. Archive is archived only.
 * A label includes archived notes. Trash is trashed notes, with days left out of 30.
 * Each card carries its active label chips.
 */
export async function listBoard(
  db: TracepadDatabase,
  query: BoardQuery,
): Promise<BoardCard[]> {
  const now = query.now ?? new Date().toISOString();
  const notes = await notesForView(db, query.view, query.sort);
  const storedLabels = await db.getAll("labels");
  const links = await db.getAll("noteLabels");
  const chips = chipsByNote(storedLabels, links);

  let labelNoteIds: Set<Uuid> | null = null;
  if (query.view.kind === "label") {
    const labelId = query.view.labelId;
    labelNoteIds = new Set(
      links
        .filter((link) => link.labelId === labelId && !link.isRemoved)
        .map((link) => link.noteId),
    );
  }

  let reminderNoteIds: Set<Uuid> | null = null;
  if (query.view.kind === "reminders") {
    const reminders = await db.getAll("reminders");
    reminderNoteIds = new Set(reminders.map((reminder) => reminder.noteId));
  }

  const matching = notes.filter((note) =>
    inView(note, query.view, labelNoteIds, reminderNoteIds),
  );
  const ordered = orderNotes(
    matching,
    query.sort,
    query.customBase ?? "edited",
  );
  const conflicts = openConflictsByNote(await db.getAll("conflicts"));
  // A trash that this device hasn't sent yet is not known to the server, so no edit can be after it.
  const unsent =
    query.view.kind === "trash"
      ? new Set(
          (await listPendingOutbox(db))
            .filter((row) => row.entityType === "note")
            .map((row) => row.entityId),
        )
      : null;

  const cards: BoardCard[] = [];
  for (const note of ordered) {
    if (!note.currentVersionId) continue;
    const version = await db.get("noteVersions", note.currentVersionId);
    if (!version) continue;
    cards.push({
      note,
      version,
      daysLeft:
        query.view.kind === "trash" && note.trashedAt
          ? daysLeftInTrash(note.trashedAt, now)
          : null,
      labels: chips.get(note.id) ?? [],
      conflictId: conflicts.get(note.id) ?? null,
      editedAfterTrashBy:
        unsent != null &&
        !unsent.has(note.id) &&
        editedAfterTrash(note, version)
          ? version.deviceId
          : null,
    });
  }
  return cards;
}

/**
 * Every note that has a current version, for on-device search.
 * Archived and trashed notes are included; the search rule decides which to show.
 * Only the current version is loaded. Older versions stay unread.
 */
export async function listSearchSources(
  db: TracepadDatabase,
  sort: BoardSort,
  customBase: TimeSort = "edited",
): Promise<BoardCard[]> {
  const notes =
    sort === "created"
      ? await db.getAllFromIndex("notes", "byCreatedAt")
      : await db.getAllFromIndex("notes", "byUpdatedAt");
  const storedLabels = await db.getAll("labels");
  const links = await db.getAll("noteLabels");
  const chips = chipsByNote(storedLabels, links);
  const ordered = orderNotes(notes, sort, customBase);
  const conflicts = openConflictsByNote(await db.getAll("conflicts"));

  const cards: BoardCard[] = [];
  for (const note of ordered) {
    if (!note.currentVersionId) continue;
    const version = await db.get("noteVersions", note.currentVersionId);
    if (!version) continue;
    cards.push({
      note,
      version,
      daysLeft: null,
      labels: chips.get(note.id) ?? [],
      conflictId: conflicts.get(note.id) ?? null,
    });
  }
  return cards;
}

type SaveDraftInput = {
  noteId: Uuid;
  deviceId: Uuid;
  baseVersionId: Uuid | null;
  title: string | null;
  now?: IsoTimestamp;
} & (
  | { kind?: "text"; body: string | null }
  | { kind: "checklist"; checklistItems: ChecklistItem[] }
);

function sameStoredItems(
  a: ChecklistItem[] | null,
  b: ChecklistItem[] | null,
): boolean {
  if (a == null && b == null) return true;
  return sameChecklistItems(a ?? [], b ?? []);
}

function draftFields(input: SaveDraftInput): {
  kind: NoteKind;
  title: string | null;
  body: string | null;
  checklistItems: ChecklistItem[] | null;
} {
  const title = normalizeField(input.title);
  if (input.kind === "checklist") {
    return {
      kind: "checklist",
      title,
      body: null,
      checklistItems: normalizeChecklistItems(input.checklistItems),
    };
  }
  return {
    kind: "text",
    title,
    body: normalizeField(input.body),
    checklistItems: null,
  };
}

/** The outbox store of a readwrite transaction, as the draft helpers below use it. */
type OutboxWriter = {
  index(name: "byStatusCreatedAt"): {
    getAll(query: IDBKeyRange): Promise<OutboxRow[]>;
  };
  delete(key: Uuid): Promise<void>;
};

const pendingDraftRange = () =>
  IDBKeyRange.bound(["pending", ""], ["pending", "\uffff"]);

/**
 * Drop this device's unsent draft rows for one note. Only the newest copy of a draft needs to
 * reach the server, and a draft that became a version needs none.
 */
async function dropPendingDraftRows(
  outbox: OutboxWriter,
  noteId: Uuid,
  deviceId: Uuid,
): Promise<void> {
  const pending = await outbox
    .index("byStatusCreatedAt")
    .getAll(pendingDraftRange());
  for (const row of pending) {
    if (
      row.entityType === "draft" &&
      row.entityId === noteId &&
      (row.payload as { deviceId?: Uuid } | null)?.deviceId === deviceId
    )
      await outbox.delete(row.id);
  }
}

/**
 * Tell the other devices this device's draft of the note is gone. A note with no row here has
 * never reached the server, so neither has its draft, and nothing is queued.
 */
async function queueDraftDelete(
  outbox: OutboxWriter & { put(row: OutboxRow): Promise<unknown> },
  noteExists: boolean,
  noteId: Uuid,
  deviceId: Uuid,
  now: IsoTimestamp,
): Promise<void> {
  if (!noteExists) return;
  await queueOutbox(outbox, {
    entityType: "draft",
    entityId: noteId,
    op: "delete",
    payload: { noteId, deviceId },
    createdAt: now,
    userId: null,
  });
}

/**
 * Upsert this device's draft and queue one outbox row, in place of any unsent copy.
 * A draft may exist before the note row: the note is created only when a version is cut.
 * An identical draft does not queue another row.
 */
export async function saveDraft(
  db: TracepadDatabase,
  input: SaveDraftInput,
): Promise<void> {
  const stored = draftFields(input);
  const tx = db.transaction(["drafts", "outbox"], "readwrite");
  const drafts = tx.objectStore("drafts");
  const outbox = tx.objectStore("outbox");
  const writing = (async () => {
    const existing = await drafts.get([input.noteId, input.deviceId]);
    if (
      existing &&
      existing.baseVersionId === input.baseVersionId &&
      existing.kind === stored.kind &&
      existing.title === stored.title &&
      existing.body === stored.body &&
      sameStoredItems(existing.checklistItems, stored.checklistItems)
    ) {
      return;
    }
    const draft: Draft = {
      noteId: input.noteId,
      deviceId: input.deviceId,
      baseVersionId: input.baseVersionId,
      kind: stored.kind,
      title: stored.title,
      body: stored.body,
      checklistItems: stored.checklistItems,
      updatedAt: nowStamp(input.now),
    };
    await drafts.put(draft);
    await dropPendingDraftRows(outbox, input.noteId, input.deviceId);
    await queueOutbox(outbox, {
      entityType: "draft",
      entityId: input.noteId,
      op: existing ? "update" : "create",
      payload: draft,
      createdAt: draft.updatedAt,
      userId: null,
    });
  })();
  await finishTransaction(writing, tx.done);
}

/**
 * Remove this device's draft. Queues one delete row, in place of any unsent copy, only when a
 * draft was actually removed and its note exists.
 */
export async function clearDraft(
  db: TracepadDatabase,
  noteId: Uuid,
  deviceId: Uuid,
  now?: IsoTimestamp,
): Promise<void> {
  const tx = db.transaction(["notes", "drafts", "outbox"], "readwrite");
  const drafts = tx.objectStore("drafts");
  const outbox = tx.objectStore("outbox");
  const writing = (async () => {
    const existing = await drafts.get([noteId, deviceId]);
    if (!existing) return;
    await drafts.delete([noteId, deviceId]);
    await dropPendingDraftRows(outbox, noteId, deviceId);
    const note = await tx.objectStore("notes").get(noteId);
    await queueDraftDelete(outbox, note != null, noteId, deviceId, nowStamp(now));
  })();
  await finishTransaction(writing, tx.done);
}

/** Another device's draft of a note, with that device's name when this device knows it. */
export type OtherDraft = Draft & { deviceName: string | null };

/**
 * Drafts of one note from the other devices, newest first. They are shown read-only:
 * only the device that typed a draft can turn it into a version.
 */
export async function listOtherDrafts(
  db: TracepadDatabase,
  noteId: Uuid,
  deviceId: Uuid,
): Promise<OtherDraft[]> {
  const tx = db.transaction(["drafts", "devices"], "readonly");
  const range = IDBKeyRange.bound([noteId, ""], [noteId, "\uffff"]);
  const drafts = await tx.objectStore("drafts").getAll(range);
  const others: OtherDraft[] = [];
  for (const draft of drafts) {
    if (draft.deviceId === deviceId) continue;
    const device = await tx.objectStore("devices").get(draft.deviceId);
    others.push({ ...draft, deviceName: device?.name ?? null });
  }
  await tx.done;
  return others.sort((a, b) => Date.parse(b.updatedAt) - Date.parse(a.updatedAt));
}

/**
 * Leave the note or press Ctrl+S.
 * Discard, keep, or cut a version. A cut writes the version, the note's current pointer,
 * and one outbox row in the same transaction, and drops this device's draft.
 */
export function commitNoteText(
  db: TracepadDatabase,
  input: {
    noteId: Uuid;
    deviceId: Uuid;
    openedVersionId: Uuid | null;
    opened: { title: string | null; body: string | null };
    next: { title: string | null; body: string | null };
    now?: IsoTimestamp;
    /** Keep a brand-new empty note so Archive or a reminder can be stored on it. */
    keepEmpty?: boolean;
  },
): Promise<CommitResult> {
  return commitNoteContent(db, {
    noteId: input.noteId,
    deviceId: input.deviceId,
    openedVersionId: input.openedVersionId,
    opened: {
      kind: "text",
      title: input.opened.title,
      body: input.opened.body,
    },
    next: { kind: "text", title: input.next.title, body: input.next.body },
    now: input.now,
    keepEmpty: input.keepEmpty,
  });
}

/**
 * Leave the note, press Ctrl+S, or convert between text and a checklist.
 * A kind change cuts a version. Item edits cut one only when this is called.
 * `keepEmpty` is the Archive / Remind me exception: a brand-new note with no
 * title and no body is still written, through this same cut. Leaving without
 * that flag still discards it.
 */
export async function commitNoteContent(
  db: TracepadDatabase,
  input: {
    noteId: Uuid;
    deviceId: Uuid;
    openedVersionId: Uuid | null;
    opened: NoteContent;
    next: NoteContent;
    now?: IsoTimestamp;
    keepEmpty?: boolean;
  },
): Promise<CommitResult> {
  const decision = decideContentCut({
    openedVersionId: input.openedVersionId,
    opened: input.opened,
    next: input.next,
  });

  if (decision.kind === "discard" && !input.keepEmpty) {
    await discardUnsaved(db, input.noteId, input.deviceId);
    return { kind: "discard" };
  }
  if (decision.kind === "unchanged") {
    await clearDraft(db, input.noteId, input.deviceId, input.now);
    return { kind: "unchanged" };
  }

  const versionId = await cutVersion(db, {
    noteId: input.noteId,
    deviceId: input.deviceId,
    parentVersionId: decision.kind === "cut" ? decision.parentVersionId : null,
    content: input.next,
    now: nowStamp(input.now),
    versionId: crypto.randomUUID(),
  });
  return { kind: "cut", versionId };
}

/**
 * Startup recovery, before the board shows. Each of this device's leftover drafts
 * is committed the same way as leaving the note (empty, unchanged, parent, outbox),
 * which removes the draft. Drafts from other devices stay.
 * Overlapping calls share one run so a second startup cannot cut the draft twice.
 */
export function recoverLeftoverDrafts(db: TracepadDatabase): Promise<void> {
  const inFlight = recoveryLocks.get(db.name);
  if (inFlight) return inFlight;

  const run = commitLeftoverDrafts(db).finally(() => {
    recoveryLocks.delete(db.name);
  });
  recoveryLocks.set(db.name, run);
  return run;
}

/**
 * Startup, before the board shows. Expired trash goes first so a leftover draft
 * cannot recreate a note that is already past 30 days.
 */
export async function startupLocalCleanup(
  db: TracepadDatabase,
  now?: IsoTimestamp,
): Promise<void> {
  await purgeExpiredTrash(db, now);
  await recoverLeftoverDrafts(db);
}

async function commitLeftoverDrafts(db: TracepadDatabase): Promise<void> {
  const deviceId = await ensureDeviceId(db);
  const drafts = await db.getAllFromIndex("drafts", "byDeviceId", deviceId);
  for (const draft of drafts) {
    const opened = await openedContent(db, draft.baseVersionId);
    await commitNoteContent(db, {
      noteId: draft.noteId,
      deviceId,
      openedVersionId: draft.baseVersionId,
      opened,
      next: contentOfDraft(draft),
    });
  }
}

/** The version the draft started from. A new note has none, so the opened text is empty. */
async function openedContent(
  db: TracepadDatabase,
  versionId: Uuid | null,
): Promise<NoteContent> {
  if (versionId == null) return { kind: "text", title: null, body: null };
  const version = await db.get("noteVersions", versionId);
  return contentOfVersion(version);
}

function contentOfVersion(version: NoteVersion | undefined): NoteContent {
  if (!version) return { kind: "text", title: null, body: null };
  if (version.kind === "checklist") {
    return {
      kind: "checklist",
      title: version.title,
      items: version.checklistItems ?? [],
    };
  }
  return { kind: "text", title: version.title, body: version.body };
}

function contentOfDraft(draft: Draft): NoteContent {
  if (draft.kind === "checklist") {
    return {
      kind: "checklist",
      title: draft.title,
      items: draft.checklistItems ?? [],
    };
  }
  return { kind: "text", title: draft.title, body: draft.body };
}

async function discardUnsaved(
  db: TracepadDatabase,
  noteId: Uuid,
  deviceId: Uuid,
): Promise<void> {
  const tx = db.transaction(["notes", "drafts", "outbox"], "readwrite");
  const drafts = tx.objectStore("drafts");
  const outbox = tx.objectStore("outbox");
  const writing = (async () => {
    const existing = await drafts.get([noteId, deviceId]);
    await drafts.delete([noteId, deviceId]);
    await dropPendingDraftRows(outbox, noteId, deviceId);
    const note = await tx.objectStore("notes").get(noteId);
    if (existing)
      await queueDraftDelete(outbox, note != null, noteId, deviceId, nowStamp());
  })();
  await finishTransaction(writing, tx.done);
}

function storedContent(
  content: NoteContent,
): Pick<NoteVersion, "kind" | "title" | "body" | "checklistItems"> {
  if (content.kind === "checklist") {
    return {
      kind: "checklist",
      title: normalizeField(content.title),
      body: null,
      checklistItems: normalizeChecklistItems(content.items),
    };
  }
  const text = normalizeNoteText(content);
  return {
    kind: "text",
    title: text.title,
    body: text.body,
    checklistItems: null,
  };
}

/**
 * Write the version, point the note at it, remove this device's draft, and queue one version row,
 * plus the note row when the note is new. Unsent draft rows are dropped. When the note already
 * existed, a draft delete row follows the version, so the draft goes on every device.
 */
async function cutVersion(
  db: TracepadDatabase,
  input: {
    noteId: Uuid;
    deviceId: Uuid;
    parentVersionId: Uuid | null;
    content: NoteContent;
    now: IsoTimestamp;
    versionId: Uuid;
  },
): Promise<Uuid> {
  const tx = db.transaction(
    ["notes", "noteVersions", "drafts", "outbox"],
    "readwrite",
  );
  const notes = tx.objectStore("notes");
  const versions = tx.objectStore("noteVersions");
  const drafts = tx.objectStore("drafts");
  const outbox = tx.objectStore("outbox");

  const writing = (async () => {
    const existing = await notes.get(input.noteId);
    const stored = storedContent(input.content);
    const version: NoteVersion = {
      id: input.versionId,
      noteId: input.noteId,
      parentVersionId: input.parentVersionId,
      deviceId: input.deviceId,
      kind: stored.kind,
      title: stored.title,
      body: stored.body,
      checklistItems: stored.checklistItems,
      createdAt: input.now,
      receivedAt: null,
    };
    const note: Note = existing
      ? {
          ...existing,
          sortPosition: existing.sortPosition ?? null,
          currentVersionId: version.id,
          updatedAt: input.now,
        }
      : {
          id: input.noteId,
          userId: null,
          currentVersionId: version.id,
          isPinned: false,
          isArchived: false,
          color: null,
          trashedAt: null,
          sortPosition: null,
          createdAt: input.now,
          updatedAt: input.now,
          serverUpdatedAt: null,
        };

    const hadDraft = await drafts.get([input.noteId, input.deviceId]);
    await versions.put(version);
    await notes.put(note);
    await drafts.delete([input.noteId, input.deviceId]);
    await dropPendingDraftRows(outbox, input.noteId, input.deviceId);
    await queueOutbox(outbox, {
      entityType: "version",
      entityId: version.id,
      op: "create",
      payload: version,
      createdAt: input.now,
      userId: note.userId,
    });
    // A new note needs its note row on the server. An edit sends only the version: its parent link
    // moves the pointer there, and pin, archive, color and trash stay as other devices left them.
    if (!existing) {
      await queueOutbox(outbox, {
        entityType: "note",
        entityId: note.id,
        op: "create",
        payload: note,
        createdAt: input.now,
        userId: note.userId,
      });
    }
    if (hadDraft)
      await queueDraftDelete(
        outbox,
        existing != null,
        input.noteId,
        input.deviceId,
        input.now,
      );
  })();

  await finishTransaction(writing, tx.done);
  return input.versionId;
}

type NoteFlag = "pinned" | "unpinned" | "archived" | "unarchived";

function historyEvent(
  noteId: Uuid,
  deviceId: Uuid,
  type: NoteFlag,
  occurredAt: IsoTimestamp,
): HistoryEvent {
  return {
    id: crypto.randomUUID(),
    noteId,
    deviceId,
    type,
    payload: null,
    occurredAt,
  };
}

/**
 * Change one flag on the note. Same transaction: the note, one history entry, one note outbox row.
 * Already in that state, or a missing note, is left alone. The current version is not touched.
 */
async function setNoteFlag(
  db: TracepadDatabase,
  input: {
    noteId: Uuid;
    deviceId: Uuid;
    now?: IsoTimestamp;
    type: NoteFlag;
    apply: (note: Note) => Note | null;
  },
): Promise<boolean> {
  const now = nowStamp(input.now);
  const tx = db.transaction(["notes", "historyEvents", "outbox"], "readwrite");
  let changed = false;
  const writing = (async () => {
    const existing = await tx.objectStore("notes").get(input.noteId);
    if (!existing) return;
    const note = input.apply(existing);
    if (!note) return;
    await tx.objectStore("notes").put(note);
    await tx
      .objectStore("historyEvents")
      .put(historyEvent(note.id, input.deviceId, input.type, now));
    await queueOutbox(tx.objectStore("outbox"), {
      entityType: "note",
      entityId: note.id,
      op: "update",
      payload: note,
      createdAt: now,
      userId: note.userId,
    });
    changed = true;
  })();
  await finishTransaction(writing, tx.done);
  return changed;
}

/** Pin or unpin. The note moves to or from the top of the board. No version is cut. */
export function setPinned(
  db: TracepadDatabase,
  input: { noteId: Uuid; pinned: boolean; deviceId: Uuid; now?: IsoTimestamp },
): Promise<boolean> {
  return setNoteFlag(db, {
    noteId: input.noteId,
    deviceId: input.deviceId,
    now: input.now,
    type: input.pinned ? "pinned" : "unpinned",
    apply: (note) =>
      note.isPinned === input.pinned
        ? null
        : { ...note, isPinned: input.pinned },
  });
}

/** Archive or unarchive. Archived notes leave the board and stay in their label views. No version is cut. */
export function setArchived(
  db: TracepadDatabase,
  input: {
    noteId: Uuid;
    archived: boolean;
    deviceId: Uuid;
    now?: IsoTimestamp;
  },
): Promise<boolean> {
  return setNoteFlag(db, {
    noteId: input.noteId,
    deviceId: input.deviceId,
    now: input.now,
    type: input.archived ? "archived" : "unarchived",
    apply: (note) =>
      note.isArchived === input.archived
        ? null
        : { ...note, isArchived: input.archived },
  });
}

/**
 * Change the card color and queue the note. Color is not a history event, and it cuts no version.
 * The same color, or a missing note, is left alone.
 */
export async function setNoteColor(
  db: TracepadDatabase,
  input: { noteId: Uuid; color: string | null; now?: IsoTimestamp },
): Promise<boolean> {
  const now = nowStamp(input.now);
  const tx = db.transaction(["notes", "outbox"], "readwrite");
  let changed = false;
  const writing = (async () => {
    const existing = await tx.objectStore("notes").get(input.noteId);
    if (!existing || existing.color === input.color) return;
    const note: Note = { ...existing, color: input.color };
    await tx.objectStore("notes").put(note);
    await queueOutbox(tx.objectStore("outbox"), {
      entityType: "note",
      entityId: note.id,
      op: "update",
      payload: note,
      createdAt: now,
      userId: note.userId,
    });
    changed = true;
  })();
  await finishTransaction(writing, tx.done);
  return changed;
}

/**
 * Save a custom drag position. One note outbox row. No version, no history entry.
 * updatedAt stays as it was, so Recently edited does not follow the drag.
 * The same position, or a missing note, is left alone.
 */
export async function setSortPosition(
  db: TracepadDatabase,
  input: { noteId: Uuid; sortPosition: number; now?: IsoTimestamp },
): Promise<boolean> {
  const now = nowStamp(input.now);
  const tx = db.transaction(["notes", "outbox"], "readwrite");
  let changed = false;
  const writing = (async () => {
    const existing = await tx.objectStore("notes").get(input.noteId);
    if (!existing || existing.sortPosition === input.sortPosition) return;
    const note: Note = { ...existing, sortPosition: input.sortPosition };
    await tx.objectStore("notes").put(note);
    await queueOutbox(tx.objectStore("outbox"), {
      entityType: "note",
      entityId: note.id,
      op: "update",
      payload: note,
      createdAt: now,
      userId: note.userId,
    });
    changed = true;
  })();
  await finishTransaction(writing, tx.done);
  return changed;
}

/** Ticks for one note. A missing row means the item is unticked. */
export async function listChecklistTicks(
  db: TracepadDatabase,
  noteId: Uuid,
): Promise<ChecklistTick[]> {
  return db.getAll(
    "checklistTicks",
    IDBKeyRange.bound([noteId, ""], [noteId, "\uffff"]),
  );
}

/**
 * Tick or untick one item. The tick lives on the note, so this cuts no version.
 * Same transaction: the tick, one history entry, and one tick outbox row.
 * A tick has no single id. The outbox entity id is the note, and the payload carries both ids.
 * Already in that state, or a missing note, is left alone.
 */
export async function setChecklistTick(
  db: TracepadDatabase,
  input: {
    noteId: Uuid;
    itemId: Uuid;
    ticked: boolean;
    deviceId: Uuid;
    now?: IsoTimestamp;
  },
): Promise<boolean> {
  const now = nowStamp(input.now);
  const tx = db.transaction(
    ["notes", "checklistTicks", "historyEvents", "outbox"],
    "readwrite",
  );
  let changed = false;
  const writing = (async () => {
    const note = await tx.objectStore("notes").get(input.noteId);
    if (!note) return;
    const existing = await tx
      .objectStore("checklistTicks")
      .get([input.noteId, input.itemId]);
    if (existing ? existing.ticked === input.ticked : !input.ticked) return;
    const tick: ChecklistTick = {
      noteId: input.noteId,
      itemId: input.itemId,
      ticked: input.ticked,
      updatedAt: now,
    };
    const event: HistoryEvent = {
      id: crypto.randomUUID(),
      noteId: note.id,
      deviceId: input.deviceId,
      type: input.ticked ? "ticked" : "unticked",
      payload: { itemId: input.itemId },
      occurredAt: now,
    };
    await tx.objectStore("checklistTicks").put(tick);
    await tx.objectStore("historyEvents").put(event);
    await queueOutbox(tx.objectStore("outbox"), {
      entityType: "tick",
      entityId: note.id,
      op: existing ? "update" : "create",
      payload: tick,
      createdAt: now,
      userId: note.userId,
    });
    changed = true;
  })();
  await finishTransaction(writing, tx.done);
  return changed;
}
