import { expect, test, type Page } from "@playwright/test";

// The built service worker's push handler, driven through Chrome's DevTools protocol, which
// delivers a push message the way a push service would. Headless Chromium refuses notification
// permission whatever is granted, so inside the real worker only the system call is replaced by a
// recorder; the push event, the handler and the database check are the real ones. The tap itself
// can't be driven from a test, so the last check opens the URL the worker opens when no tab is there.

type Stored = Record<string, unknown>;

async function idb<T>(
  page: Page,
  store: string,
  action: "getAll" | "put",
  value?: Stored,
): Promise<T> {
  return page.evaluate(
    async ({ store, action, value }) => {
      const db = await new Promise<IDBDatabase>((resolve, reject) => {
        const request = indexedDB.open("tracepad");
        request.onsuccess = () => resolve(request.result);
        request.onerror = () => reject(request.error);
      });
      try {
        return await new Promise<T>((resolve, reject) => {
          const tx = db.transaction(
            store,
            action === "put" ? "readwrite" : "readonly",
          );
          const request =
            action === "put"
              ? tx.objectStore(store).put(value)
              : tx.objectStore(store).getAll();
          request.onsuccess = () => resolve(request.result as T);
          request.onerror = () => reject(request.error);
        });
      } finally {
        db.close();
      }
    },
    { store, action, value },
  );
}

type Shown = {
  title: string;
  options: { body: string; tag: string; data: unknown };
};

type RecordingWorker = { __shown: Shown[] };

/** Stands in for the system notification inside the worker, and records what it would show. */
async function recordNotifications(page: Page) {
  const worker =
    page.context().serviceWorkers()[0] ??
    (await page.context().waitForEvent("serviceworker"));
  await worker.evaluate(() => {
    const scope = self as unknown as ServiceWorkerGlobalScope & RecordingWorker;
    scope.__shown = [];
    Object.defineProperty(Notification, "permission", {
      configurable: true,
      get: () => "granted",
    });
    scope.registration.showNotification = async (
      title: string,
      options?: NotificationOptions,
    ) => {
      scope.__shown.push({
        title,
        options: {
          body: options?.body ?? "",
          tag: options?.tag ?? "",
          data: options?.data as unknown,
        },
      });
    };
  });
  return () =>
    worker.evaluate(() => (self as unknown as RecordingWorker).__shown);
}

test("the service worker shows a pushed reminder once and the note opens from it", async ({
  page,
  context,
}) => {
  test.setTimeout(60_000);
  await page.goto("/");
  await page.getByRole("button", { name: "Take a note" }).click();
  await page.getByLabel("Title").fill("Pushed");
  await page.getByLabel("Body").fill("From the server");
  await page.getByRole("heading", { name: "Tracepad" }).click();
  await expect(
    page.getByRole("button", { name: "Pushed, From the server" }),
  ).toBeVisible();
  await page.waitForFunction(
    async () =>
      (await navigator.serviceWorker.ready).active?.state === "activated",
  );
  const shownNotifications = await recordNotifications(page);

  const [stored] = await idb<{ id: string; userId: string | null }[]>(
    page,
    "notes",
    "getAll",
  );
  const noteId = stored.id;
  // Signed in, with a reminder that just came due while this tab's timer was not armed for it.
  const fireAt = new Date(Date.now() - 5_000).toISOString();
  const [state] = await idb<Stored[]>(page, "localSyncState", "getAll");
  await idb(page, "localSyncState", "put", { ...state, userId: "user-1" });
  await idb(page, "reminders", "put", {
    noteId,
    userId: null,
    fireAt,
    repeatInterval: null,
    lastFiredAt: null,
    dismissedAt: null,
    pushSentAt: null,
    updatedAt: new Date().toISOString(),
  });

  const cdp = await context.newCDPSession(page);
  const registered = new Promise<string>((resolve) => {
    cdp.on("ServiceWorker.workerRegistrationUpdated", ({ registrations }) => {
      const found = registrations.find((item) => !item.isDeleted);
      if (found) resolve(found.registrationId);
    });
  });
  await cdp.send("ServiceWorker.enable");
  const registrationId = await registered;
  const origin = new URL(page.url()).origin;
  const push = () =>
    cdp.send("ServiceWorker.deliverPushMessage", {
      origin,
      registrationId,
      data: JSON.stringify({
        note_id: noteId,
        fire_at: fireAt,
        title: "Server title",
      }),
    });

  await push();
  await expect
    .poll(shownNotifications)
    .toEqual([
      {
        title: "Pushed",
        options: { body: "Reminder", tag: noteId, data: { noteId } },
      },
    ]);
  // Recorded as delivered, so neither the timer nor the next open shows it again.
  await expect
    .poll(
      async () =>
        (
          await idb<{ lastFiredAt: string | null }[]>(
            page,
            "reminders",
            "getAll",
          )
        )[0]?.lastFiredAt,
    )
    .not.toBeNull();
  const firstDelivery = (
    await idb<{ lastFiredAt: string }[]>(page, "reminders", "getAll")
  )[0].lastFiredAt;

  // The same push again: this browser already showed it.
  await push();
  await page.waitForTimeout(1000);
  expect(await shownNotifications()).toHaveLength(1);
  expect(
    (await idb<{ lastFiredAt: string }[]>(page, "reminders", "getAll"))[0]
      .lastFiredAt,
  ).toBe(firstDelivery);

  // With no tab to post to, the worker opens /home?open=<note>, and the note opens. The reopened
  // app does not show the reminder again as missed.
  await page.goto(`/home?open=${noteId}`);
  const dialog = page.getByRole("dialog", { name: "Note" });
  await expect(dialog).toBeVisible();
  await expect(dialog.getByLabel("Title")).toHaveValue("Pushed");
  await expect(page).toHaveURL(/\/home$/);
  await expect(
    page.getByRole("region", { name: "Missed reminders" }),
  ).toHaveCount(0);
});
