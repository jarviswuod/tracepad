import { deleteDB } from "idb";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { Note, NoteVersion, Reminder } from "../domain/types";
import { openTracepadDb, type TracepadDatabase } from "../data/db";
import { listPendingOutbox } from "../data/outbox";
import { claimPushedReminder, markReminderFired } from "../data/reminders";
import {
  OPEN_NOTE,
  notificationNoteId,
  openNoteFromNotification,
  openNotePath,
  parsePushMessage,
  readPushData,
  showPushedReminder,
  type NotificationShape,
  type ReminderPushMessage,
} from "./push";

const opened: TracepadDatabase[] = [];
const names: string[] = [];

async function open() {
  const name = `tracepad-sw-push-${crypto.randomUUID()}`;
  names.push(name);
  const db = await openTracepadDb(name);
  opened.push(db);
  return db;
}

afterEach(async () => {
  opened.splice(0).forEach((db) => db.close());
  await Promise.all(names.splice(0).map((name) => deleteDB(name)));
});

const noteId = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
const userId = "user-1";
const fireAt = "2026-11-25T12:00:00.000Z";
const pushedAt = "2026-11-25T12:00:10.000Z";

function note(patch: Partial<Note> = {}): Note {
  return {
    id: noteId,
    userId,
    currentVersionId: `${noteId}-v`,
    isPinned: false,
    isArchived: false,
    color: null,
    trashedAt: null,
    createdAt: "2026-11-25T11:00:00.000Z",
    updatedAt: "2026-11-25T11:00:00.000Z",
    sortPosition: null,
    serverUpdatedAt: null,
    ...patch,
  };
}

function version(): NoteVersion {
  return {
    id: `${noteId}-v`,
    noteId,
    parentVersionId: null,
    deviceId: "device-1",
    kind: "text",
    title: "Shopping",
    body: "Milk",
    checklistItems: null,
    createdAt: "2026-11-25T11:00:00.000Z",
    receivedAt: null,
  };
}

function reminder(patch: Partial<Reminder> = {}): Reminder {
  return {
    noteId,
    userId,
    fireAt,
    repeatInterval: null,
    lastFiredAt: null,
    dismissedAt: null,
    pushSentAt: null,
    updatedAt: "2026-11-25T11:00:00.000Z",
    ...patch,
  };
}

/** A signed-in browser holding the note and, unless told not to, its reminder. */
async function signedInBrowser(
  options: { note?: Partial<Note>; reminder?: Partial<Reminder> | null } = {},
) {
  const db = await open();
  await db.put("localSyncState", {
    deviceId: "device-1",
    userId,
    bookmark: 0,
    lastSyncAt: null,
  });
  await db.put("noteVersions", version());
  await db.put("notes", note(options.note));
  if (options.reminder !== null)
    await db.put("reminders", reminder(options.reminder ?? {}));
  return db;
}

const message: ReminderPushMessage = {
  noteId,
  fireAt,
  title: "From the server",
};

/** Runs the service worker's push handler against this browser's database. */
async function deliverPush(
  db: TracepadDatabase,
  pushed: ReminderPushMessage = message,
  permitted = true,
) {
  const shown: { title: string; options: NotificationShape }[] = [];
  const result = await showPushedReminder(pushed, {
    permitted: () => permitted,
    claim: (m) => claimPushedReminder(db, { ...m, now: pushedAt }),
    showNotification: async (title, options) => {
      shown.push({ title, options });
    },
  });
  return { result, shown };
}

describe("the push payload", () => {
  it("reads a reminder push and refuses anything else", () => {
    expect(
      parsePushMessage({ note_id: noteId, fire_at: fireAt, title: "Call mum" }),
    ).toEqual({
      noteId,
      fireAt,
      title: "Call mum",
    });
    expect(
      parsePushMessage({ note_id: noteId, fire_at: fireAt, title: null }),
    ).toEqual({ noteId, fireAt, title: null });
    expect(parsePushMessage({ note_id: noteId })).toBeNull();
    expect(parsePushMessage({ note_id: noteId, fire_at: "soon" })).toBeNull();
    expect(parsePushMessage("hello")).toBeNull();
    expect(readPushData(null)).toBeNull();
    expect(
      readPushData({
        json() {
          throw new SyntaxError("not JSON");
        },
      }),
    ).toBeNull();
  });
});

describe("the service worker push handler", () => {
  it("shows the notification with the local title and records the delivery", async () => {
    const db = await signedInBrowser();
    const { result, shown } = await deliverPush(db);
    expect(result).toBe(true);
    expect(shown).toEqual([
      {
        title: "Shopping",
        options: {
          body: "Reminder",
          tag: noteId,
          icon: "/icons/icon-192.png",
          data: { noteId },
        },
      },
    ]);
    // Recorded like the tab's timer does, so the next open doesn't show it as missed, and synced.
    expect((await db.get("reminders", noteId))?.lastFiredAt).toBe(pushedAt);
    const outbox = await listPendingOutbox(db);
    expect(outbox.map((row) => [row.entityType, row.entityId, row.op])).toEqual(
      [["reminder", noteId, "update"]],
    );
  });

  it("does not show a reminder this browser already showed", async () => {
    const db = await signedInBrowser();
    // The open tab's timer fired first.
    expect(await markReminderFired(db, { noteId, fireAt, now: fireAt })).toBe(
      true,
    );
    const { result, shown } = await deliverPush(db);
    expect(result).toBe(false);
    expect(shown).toEqual([]);
  });

  it("records nothing when notifications are not allowed, so the next open shows it as missed", async () => {
    const db = await signedInBrowser();
    const { result, shown } = await deliverPush(db, message, false);
    expect(result).toBe(false);
    expect(shown).toEqual([]);
    expect((await db.get("reminders", noteId))?.lastFiredAt).toBeNull();
    expect(await listPendingOutbox(db)).toEqual([]);
  });

  it("shows a second push for the same time only once", async () => {
    const db = await signedInBrowser();
    expect((await deliverPush(db)).shown).toHaveLength(1);
    expect((await deliverPush(db)).shown).toHaveLength(0);
  });

  it("counts as delivered when the server's clock is ahead and the push comes before the local time", async () => {
    const db = await signedInBrowser();
    const early = "2026-11-25T11:59:55.000Z";
    const shown: string[] = [];
    const show = () =>
      showPushedReminder(message, {
        permitted: () => true,
        claim: (m) => claimPushedReminder(db, { ...m, now: early }),
        showNotification: async (title) => {
          shown.push(title);
        },
      });
    expect(await show()).toBe(true);
    expect((await db.get("reminders", noteId))?.lastFiredAt).toBe(fireAt);
    // The tab's timer, at the fire time, finds it delivered.
    expect(await markReminderFired(db, { noteId, fireAt, now: fireAt })).toBe(
      false,
    );
    expect(await show()).toBe(false);
    expect(shown).toEqual(["Shopping"]);
  });

  it("stays quiet for a trashed note, a dismissed reminder, or a signed-out browser", async () => {
    const trashed = await signedInBrowser({
      note: { trashedAt: "2026-11-25T11:30:00.000Z" },
    });
    expect((await deliverPush(trashed)).shown).toEqual([]);
    const dismissed = await signedInBrowser({
      reminder: { dismissedAt: "2026-11-25T11:30:00.000Z" },
    });
    expect((await deliverPush(dismissed)).shown).toEqual([]);
    const signedOut = await signedInBrowser();
    await signedOut.put("localSyncState", {
      deviceId: "device-1",
      userId: null,
      bookmark: 0,
      lastSyncAt: null,
    });
    expect((await deliverPush(signedOut)).shown).toEqual([]);
  });

  it("shows a reminder this browser has not pulled yet, with the server title", async () => {
    const db = await open();
    await db.put("localSyncState", {
      deviceId: "device-1",
      userId,
      bookmark: 0,
      lastSyncAt: null,
    });
    const { shown } = await deliverPush(db);
    expect(shown.map((item) => [item.title, item.options.data.noteId])).toEqual(
      [["From the server", noteId]],
    );
  });

  it("keeps this browser's unsent change of time over the server's older one", async () => {
    const db = await signedInBrowser({
      reminder: { fireAt: "2026-11-25T13:00:00.000Z" },
    });
    await db.put("outbox", {
      id: "row-1",
      userId,
      entityType: "reminder",
      entityId: noteId,
      op: "update",
      payload: reminder({ fireAt: "2026-11-25T13:00:00.000Z" }),
      createdAt: "2026-11-25T11:59:00.000Z",
      status: "pending",
      attempts: 0,
      lastError: null,
    });
    expect((await deliverPush(db)).shown).toEqual([]);
    // Once that change was sent, the server's time is the newer one.
    await db.put("outbox", {
      ...(await db.get("outbox", "row-1"))!,
      status: "sent",
    });
    expect((await deliverPush(db)).shown).toHaveLength(1);
  });

  it("stays quiet when this browser removed the reminder and has not sent that yet", async () => {
    const db = await signedInBrowser({ reminder: null });
    await db.put("outbox", {
      id: "row-2",
      userId,
      entityType: "reminder",
      entityId: noteId,
      op: "delete",
      payload: { noteId },
      createdAt: "2026-11-25T11:59:00.000Z",
      status: "pending",
      attempts: 0,
      lastError: null,
    });
    expect((await deliverPush(db)).shown).toEqual([]);
  });
});

describe("tapping the notification", () => {
  function tab(url: string, focused = false) {
    return {
      url,
      focused,
      focus: vi.fn(async () => undefined),
      postMessage: vi.fn(),
    };
  }

  it("reads the note from the notification", () => {
    expect(notificationNoteId({ noteId })).toBe(noteId);
    expect(notificationNoteId(null)).toBeNull();
  });

  it("brings an open Tracepad tab forward and tells it to open the note", async () => {
    const other = tab("https://elsewhere.test/home", true);
    const tracepad = tab("https://tracepad.test/archive");
    const openWindow = vi.fn(async () => null);
    await openNoteFromNotification(
      noteId,
      { matchAll: async () => [other, tracepad], openWindow },
      "https://tracepad.test",
    );
    expect(tracepad.postMessage).toHaveBeenCalledWith({
      type: OPEN_NOTE,
      noteId,
    });
    expect(tracepad.focus).toHaveBeenCalled();
    expect(other.postMessage).not.toHaveBeenCalled();
    expect(openWindow).not.toHaveBeenCalled();
  });

  it("opens a new tab on the note when none is open", async () => {
    const openWindow = vi.fn(async () => null);
    await openNoteFromNotification(
      noteId,
      { matchAll: async () => [], openWindow },
      "https://tracepad.test",
    );
    expect(openWindow).toHaveBeenCalledWith(`/home?open=${noteId}`);
    expect(openNotePath(noteId)).toBe(`/home?open=${noteId}`);
  });
});
