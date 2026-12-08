// The service worker's half of the backup reminder. The server pushes a due reminder to every
// browser of the account. This browser shows it only if its own timer has not, and a tap opens the note.
import type { PushedReminderDecision } from "../data/reminders";

/** Posted to an open Tracepad tab when its notification is tapped. */
export const OPEN_NOTE = "OPEN_NOTE";

/** The search parameter a new tab opens with, when no Tracepad tab is open to post to. */
export const OPEN_NOTE_PARAM = "open";

/** The decrypted push payload, contract ReminderPushMessage. */
export type ReminderPushMessage = {
  noteId: string;
  fireAt: string;
  title: string | null;
};

export type NotificationShape = {
  body: string;
  tag: string;
  icon: string;
  data: { noteId: string };
};

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

/** The push payload, or null when it is not a reminder push. */
export function parsePushMessage(data: unknown): ReminderPushMessage | null {
  if (!isRecord(data)) return null;
  const { note_id: noteId, fire_at: fireAt, title } = data;
  if (typeof noteId !== "string" || noteId === "") return null;
  if (typeof fireAt !== "string" || !Number.isFinite(Date.parse(fireAt)))
    return null;
  return { noteId, fireAt, title: typeof title === "string" ? title : null };
}

/** The JSON body of a push event, or null when there is none or it is not JSON. */
export function readPushData(
  data: { json(): unknown } | null | undefined,
): unknown {
  if (!data) return null;
  try {
    return data.json();
  } catch {
    return null;
  }
}

function noticeTitle(title: string | null): string {
  const trimmed = title?.trim() ?? "";
  return trimmed === "" ? "Untitled" : trimmed;
}

/**
 * Shows the pushed reminder unless this browser already showed it. `claim` decides and records it
 * in the local database, in the same transaction the tab's timer uses. Same tag as the tab's
 * notification, so the system keeps one per note. Without notification permission nothing is
 * recorded, so the next open still shows it as missed. Returns whether it showed.
 */
export async function showPushedReminder(
  message: ReminderPushMessage,
  deps: {
    permitted: () => boolean;
    claim: (message: ReminderPushMessage) => Promise<PushedReminderDecision>;
    showNotification: (
      title: string,
      options: NotificationShape,
    ) => Promise<void>;
  },
): Promise<boolean> {
  if (!deps.permitted()) return false;
  const decision = await deps.claim(message);
  if (!decision.show) return false;
  await deps.showNotification(noticeTitle(decision.title), {
    body: "Reminder",
    tag: message.noteId,
    icon: "/icons/icon-192.png",
    data: { noteId: message.noteId },
  });
  return true;
}

/** The note id a notification carries, or null. */
export function notificationNoteId(data: unknown): string | null {
  if (!isRecord(data)) return null;
  return typeof data.noteId === "string" && data.noteId !== ""
    ? data.noteId
    : null;
}

export function openNotePath(noteId: string): string {
  return `/home?${new URLSearchParams({ [OPEN_NOTE_PARAM]: noteId }).toString()}`;
}

type TabClient = {
  url: string;
  focused?: boolean;
  focus(): Promise<unknown>;
  postMessage(message: { type: typeof OPEN_NOTE; noteId: string }): void;
};

type TabClients = {
  matchAll(options: {
    type: "window";
    includeUncontrolled: boolean;
  }): Promise<readonly TabClient[]>;
  openWindow(url: string): Promise<unknown>;
};

/**
 * A tap opens the note. An open Tracepad tab is brought forward and told which note to open.
 * Without one, a new tab opens on that note.
 */
export async function openNoteFromNotification(
  noteId: string,
  clients: TabClients,
  origin: string,
): Promise<void> {
  const tabs = (
    await clients.matchAll({ type: "window", includeUncontrolled: true })
  ).filter((tab) => {
    try {
      return new URL(tab.url).origin === origin;
    } catch {
      return false;
    }
  });
  const tab = tabs.find((item) => item.focused) ?? tabs[0];
  if (tab) {
    tab.postMessage({ type: OPEN_NOTE, noteId });
    try {
      await tab.focus();
    } catch {
      // Some browsers refuse focus. The note still opens in that tab.
    }
    return;
  }
  await clients.openWindow(openNotePath(noteId));
}
