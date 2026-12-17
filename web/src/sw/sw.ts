/// <reference lib="webworker" />
import { clientsClaim } from "workbox-core";
import {
  cleanupOutdatedCaches,
  createHandlerBoundToURL,
  precacheAndRoute,
} from "workbox-precaching";
import { NavigationRoute, registerRoute } from "workbox-routing";
import { openTracepadDb } from "../data/db";
import { claimPushedReminder } from "../data/reminders";
import {
  notificationNoteId,
  openNoteFromNotification,
  parsePushMessage,
  readPushData,
  showPushedReminder,
} from "./push";

declare let self: ServiceWorkerGlobalScope;

// Precache the built shell (HTML, JS, CSS, icons, manifest) on the first install.
precacheAndRoute(self.__WB_MANIFEST);
cleanupOutdatedCaches();

// Later opens, including offline, serve the shell for every screen route.
registerRoute(new NavigationRoute(createHandlerBoundToURL("index.html")));

// A new version stays waiting until the page posts this. The page does not reload on its own.
self.addEventListener("message", (event) => {
  const data: unknown = event.data;
  if (
    typeof data === "object" &&
    data !== null &&
    "type" in data &&
    data.type === "SKIP_WAITING"
  ) {
    void self.skipWaiting();
  }
});

// The server's backup push for a due reminder. Shown only if this browser's timer has not shown it.
self.addEventListener("push", (event) => {
  const message = parsePushMessage(readPushData(event.data));
  if (!message) return;
  event.waitUntil(
    showPushedReminder(message, {
      permitted: () => Notification.permission === "granted",
      async claim(pushed) {
        const db = await openTracepadDb();
        try {
          return await claimPushedReminder(db, pushed);
        } finally {
          // An open connection would block the page's next database upgrade.
          db.close();
        }
      },
      showNotification: (title, options) =>
        self.registration.showNotification(title, options),
    }),
  );
});

// Tapping a reminder opens its note.
self.addEventListener("notificationclick", (event) => {
  event.notification.close();
  const noteId = notificationNoteId(event.notification.data);
  if (!noteId) return;
  event.waitUntil(
    openNoteFromNotification(noteId, self.clients, self.location.origin),
  );
});

clientsClaim();
