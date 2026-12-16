# Tracepad

Tracepad is an offline-first notes app in the style of Google Keep that keeps every version of every note. You can write without an account and without a connection: every change is stored on the device first, and older versions stay available in a history you can browse and compare.

**Status:** the web app works fully offline. The server creates the database schema on startup and has the account endpoints (register, login, refresh, logout, password reset, delete account) and the sync endpoints (`POST /sync/push` and `GET /sync/pull`). The web app has register, login, forgot-password, reset-password and delete-account screens. It draws in Tracepad's navy, cream and amber, light or dark: the Settings gear in the header offers System default (the browser's setting), Light or Dark, kept in this browser and not cleared on log out; every color is a variable in `web/src/ui/theme.css`. Its header follows Keep's: a filled search box with a clear button, then Refresh (signed in, it syncs now), Sort and the grid or list button on board pages. Its board follows Keep's too: a raised Take a note bar, 240px grid cards or a 600px list, small round icons on hover, and on each empty page a large faded icon with its own line ("No notes in Trash", "Your archived notes appear here", and so on). An open note follows Keep's as well: a 600px modal over a dimmed backdrop, a 22px title and 16px body, small "Edited" date and label chips under the text, and a bottom toolbar of small round icons with a "Close" text button. The round account button at its right end (the email's first letter, or a person icon for a guest) opens a card with the email, the sync state, Log out and Delete account, or Log in and Create account for a guest. The Android app has its scaffold: a Room database for the device tables, a Retrofit client generated from the API contract, the domain rules, and offline notes: the board, the editor with drafts and the saving dot, crash recovery, version history, trash, pin, archive, color, labels, checklists and search. It also has login, register and logout, sync through WorkManager, the conflict badge and compare screen, and drafts from other devices ("Laptop is editing"). It draws in Tracepad's navy, cream and amber, light or dark: Settings in the side menu offers Light, Dark or System default (the phone's dark mode), kept on this phone. See [Roadmap](#roadmap).

- Product behavior: [docs/Tracepad-Full-Flow.md](docs/Tracepad-Full-Flow.md)
- Data model: [docs/Tracepad-Schema.md](docs/Tracepad-Schema.md)
- Build order: [tasks/roadmap.md](tasks/roadmap.md)

## Contents

- [Goals](#goals)
- [Features](#features)
- [Getting started](#getting-started)
- [Testing](#testing)
- [Architecture](#architecture)
- [Design decisions](#design-decisions)
- [Repository layout](#repository-layout)
- [Development workflow](#development-workflow)
- [Roadmap](#roadmap)

## Goals

- **Offline-first.** Reading, writing, and searching use only the local database. The app never needs a server.
- **Words are never lost.** Keystrokes go into a draft, and a draft left behind by a crash becomes a version the next time the app opens.
- **Typing never waits.** The draft timer and the saving indicator run off the keystroke path.
- **Versions are never changed.** An edit adds a new version linked to its parent. Pin, archive, color, labels, checklist ticks, and reminders do not create versions.
- **IDs are made on the device**, so a retried write cannot create a duplicate.
- **Trash is a flag.** A trashed note stays in the database until it is deleted forever or has been in the trash for more than 30 days.

## Features

The web app runs signed out. On the first visit it creates a device ID and stores it in the local database.

| Area             | What works                                                                                                                                                                                                               |
| ---------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| Notes and drafts | Create and edit text notes; drafts saved 5 seconds after the last keystroke; a version on leaving the note or on Ctrl+S                                                                                                  |
| Saving indicator | Filled dot while keystrokes are unsaved; hollow ring while the change waits in the outbox                                                                                                                                |
| Board            | Notes, Reminders, Archive, Trash, and per-label views; grid or list; pinned first; sort by edited, created, or custom drag order; day headings                                                                           |
| History          | Timeline of versions and events, read-only old versions, word-level compare                                                                                                                                              |
| Organizing       | Pin, archive, six card colors, labels created and renamed from the side nav                                                                                                                                              |
| Checklists       | Convert between text and checklist, edit items, tick items                                                                                                                                                               |
| Search           | Case-insensitive search of the current title, body, and checklist items on each view, with an "include archived" switch                                                                                                  |
| Trash            | Trash, restore, undo, delete forever, empty trash, 30-day cleanup on startup                                                                                                                                             |
| Reminders        | One reminder per note, fired by an in-tab timer with a notice, a sound, and an optional system notification; missed reminders shown on the next open; signed in, a server Web Push as the backup while the tab is closed |
| Offline shell    | Service worker in production builds, with an "Update ready, reload" prompt                                                                                                                                               |

Feature details:

- **Notes.** A new note with an empty title and body is discarded, unless Archive or Remind me was used on it. Text that matches the version you opened does not create a new version, even if you typed and then undid the change. Empty fields are stored as `null`.
- **Drafts.** The debounce is `DRAFT_DEBOUNCE_MS` in `web/src/features/editor/Editor.tsx`. A draft can exist before its note row; the row is created when the first version is cut.
- **Saving indicator.** The hollow ring ("Not synced yet") stays until sync sends the outbox. The dot is hidden only when the note has no pending outbox rows.
- **Board.** Routes are `/home`, `/reminders`, `/archive`, `/trash`, and `/label/<name>`, and `/` redirects to `/home`. The sort is kept in `localStorage` (`tracepad.boardSort`, `tracepad.boardCustomBase`). Grid layout uses [Muuri](https://github.com/haltu/muuri). Dragging a card writes `notes.sortPosition` and switches the sort to custom. Below 720px wide, the card actions are always visible.
- **Screen widths.** Three layouts, with the numbers in `web/src/ui/breakpoints.ts`: wide (1024px and up) starts with the side list open; medium (600px to 1023px) starts on the 80px rail unless the menu button opened the list in this tab (`sessionStorage`, `tracepad.sideListOpened`); below 960px the header swaps the search box for a Search icon that opens a search row, and Sort, Layout and Theme move into a More options menu; narrow (under 600px) also has a 56px bar, the logo mark alone, and the side list as a slide-in drawer. On narrow screens the grid is two even columns 8px apart, an open note fills the screen with its toolbar kept above the keyboard, and the snackbar, dialogs and account card fit the width. On touch screens (`TOUCH_QUERY`, hover: none or pointer: coarse) cards show no hover actions, a drag starts only after a 300ms press so a swipe scrolls, and icon buttons are at least 40px. Every menu and picker stays 8px inside the screen and flips above its button when there's no room below (`web/src/ui/popupPlacement.ts`). History and conflict compare panes sit side by side from 840px and stack below.
- **History.** `/history/<noteId>` lists versions together with events that don't cut a version: pin, labels, archive, trash, ticks, and reminders. `/history/<noteId>/<versionId>` opens one version read-only. Compare uses `diffWords` from the [`diff`](https://github.com/kpdecker/jsdiff) package. Color changes are not recorded in history.
- **Labels.** A label view shows archived notes and hides trashed ones. Removing a label from a note sets `isRemoved` on the link and keeps the row.
- **Checklists.** Converting a note, or adding, removing, rewording, or reordering items, cuts a version. A tick is stored as its own row and recorded as a history event. Ticked items are shown below open items, and their stored positions don't change.
- **Search.** The query lives in the page URL as `text`, and the archived switch as `archived=1`. Older versions are not searched.
- **Trash.** The undo snackbar stays for 5 seconds. Delete forever removes the note and its related rows.
- **Reminders.** A trashed note's reminder does not fire. The app asks for notification permission once. Signed in with notifications allowed, a production build subscribes the browser to the server's Web Push (`web/src/sw/pushSubscription.ts`), and the service worker (`web/src/sw/push.ts`) shows a pushed reminder only if this browser's timer has not shown that fire time. Both record the delivery in IndexedDB in one transaction, so a reminder shows once per browser. Tapping it opens the note in an open Tracepad tab, or in a new tab at `/home?open=<noteId>`. Logging out unsubscribes the browser. A reminder changed on another device re-arms the timer here after the next pull.

## Getting started

### Prerequisites

- Node.js `^20.19.0` or `>=22.12.0`, the range Vite requires, and npm
- Git
- Chromium for Playwright, installed below

### Install

```bash
git clone git@github.com:jarviswuod/tracepad.git
cd tracepad/web
npm install
npx playwright install chromium
```

The lockfile is `web/package-lock.json`. All npm commands run from `web/`.

### Run

```bash
npm run dev
```

Open http://localhost:5173. Notes are kept in the browser's IndexedDB, so a reload keeps them. To inspect the stored data, open DevTools → **Application → IndexedDB → tracepad**.

The dev server does not register the service worker. To try the offline shell and the update prompt, build and preview:

```bash
npm run build
npm run preview
```

`npm run build` runs `tsc -b && vite build`. The preview is served at http://localhost:4173.

### Scripts

| Command             | What it does                                                                  |
| ------------------- | ----------------------------------------------------------------------------- |
| `npm run dev`       | Vite dev server with hot reload                                               |
| `npm run build`     | Type-check, then production build to `web/dist`, including the service worker |
| `npm run preview`   | Serve the production build                                                    |
| `npm run typecheck` | `tsc -b`                                                                      |
| `npm test`          | Vitest, one pass                                                              |
| `npm run e2e`       | Playwright end-to-end tests                                                   |
| `npm run lint`      | oxlint                                                                        |

### Server

Needs Java 21 or newer and Docker. Maven comes from the wrapper.

```bash
docker compose up -d --build   # from the repository root
```

This starts Postgres on port 5432, Mailpit on 1025 (SMTP) with its inbox at http://localhost:8025, and the server on http://localhost:8080. On startup, Flyway runs `server/src/main/resources/db/migration/V1__init.sql`, which creates every table and index in [docs/Tracepad-Schema.md](docs/Tracepad-Schema.md) except `payments` (v2). The only endpoints so far are `POST /auth/register`, `/auth/login`, `/auth/refresh`, `/auth/logout`, `/auth/password-reset/request`, `/auth/password-reset/confirm`, `/account/delete`, `/sync/push`, `/sync/pull`, `GET /push/vapid-key` and `POST /push/subscriptions`. Push takes up to 100 rows, skips a row id the change log already has, and writes each new row to its table and the change log in one transaction. The later push wins, by server time. Text follows parent links instead: a version whose parent is the note's current version becomes current, and a version whose parent is no longer current gets a `conflicts` row (the version that arrived first stays current), returned under `conflicts` and logged for every device to pull. A `note` row only moves the current version forward. A `conflict` row sent as `update` picks a version, and the later pick wins. A `draft` row writes only the pushing device's draft (one per note and device), so a device never replaces or removes another device's draft; a draft `delete` removes the pushing device's draft. Pull (`GET /sync/pull?device_id=...&since=...&limit=...`) returns the signed-in user's change-log rows after the bookmark `since`, oldest first, 200 at a time by default (1 to 500), with the new `bookmark` and `has_more`. A note deleted forever comes back as a `purge` row. A daily job (03:00 UTC) deletes notes trashed more than 30 days ago the same way, writing a `purge` row and a tombstone for each, and removes tombstones older than 60 days. Every 15 seconds a reminder job sends each due reminder (not dismissed, not pushed yet, note not trashed) once by Web Push to every browser subscribed on the owner's devices, then sets `reminders.push_sent_at`; moving the reminder to a new time clears it. Pull records the device's bookmark in `sync_state`. If `since` is above 0 and the device last pulled more than 60 days ago, the answer is 410 `bookmark_too_old` and the device downloads everything again from 0. The reset request emails a one-time link (open Mailpit at http://localhost:8025 to read it). The link works once and expires after 1 hour, and only its SHA-256 hash is stored. Setting a new password revokes every refresh token. Deleting an account asks for the password, sets `users.deleted_at` (the row stays) and revokes every refresh token. Every other path answers 401. Login locks an email for 5 minutes after 5 wrong passwords (Bucket4j, in memory, so a restart clears it). Access tokens last 15 minutes. Refresh tokens last 30 days, travel in an httpOnly `refresh_token` cookie limited to `/auth`, and are stored only as a SHA-256 hash. Each refresh replaces the token, and signing in again on a device revokes that device's previous refresh token. The database login is `tracepad` / `tracepad`. If one of those ports is already taken on your machine, `docker compose up` fails with "port is already allocated".

Request and response examples for every live endpoint are in `contract/postman/endpoints/`, one markdown file each, with fake values to edit.
Import `contract/postman/Tracepad.postman_collection.json` into Postman to send the same requests against `{{baseUrl}}` (http://localhost:8080).

To run the server outside Docker against the Compose Postgres: `cd server && ./mvnw spring-boot:run`. Settings are in `server/src/main/resources/application.yaml`. Override them with `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`, `SPRING_MAIL_HOST` and `SPRING_MAIL_PORT`. `TRACEPAD_JWT_SECRET` (at least 32 characters) is required: the server will not start without it. `docker-compose.yml` sets a local-only value. `TRACEPAD_WEB_URL` (default `http://localhost:5173`) is where the web app runs, and the reset link in the email points there. `TRACEPAD_MAIL_FROM` sets the sender. `TRACEPAD_COOKIE_SECURE=false` drops the cookie's `Secure` flag for plain-http hosts other than localhost, and `TRACEPAD_CORS_ORIGINS` lists the web origins allowed to call the server (default `http://localhost:5173,http://localhost:4173`). `TRACEPAD_PURGE_CRON` sets when the daily purge job runs, in UTC (default `0 0 3 * * *`; `-` turns it off). `TRACEPAD_VAPID_PUBLIC_KEY` and `TRACEPAD_VAPID_PRIVATE_KEY` are the Web Push keys; make a pair with `npx web-push generate-vapid-keys`, and export both before `docker compose up` (Compose passes them through). Without them the server sends no pushes and the push endpoints answer 503 `push_unavailable`; reminders still fire while a tab is open. `TRACEPAD_VAPID_SUBJECT` is the contact the push services see (default `mailto:admin@tracepad.local`), and `TRACEPAD_PUSH_CRON` sets how often the reminder job looks (default `*/15 * * * * *`; `-` turns it off).

### Android
Needs the Android SDK (Android Studio installs it). Gradle comes from the wrapper and runs on Java 17 or newer.
Open `android/` in Android Studio and run the `app` configuration on an emulator, or from the command line:
```bash
cd android
./gradlew installDebug   # with an emulator running
```
The app opens on the board and works as a guest; the account button at the end of the search bar logs in or registers, and sync starts after that. The first build downloads the Android 37.1 platform if it is missing.

The debug build talks to `http://localhost:8080`. On a phone or emulator, run `adb reverse tcp:8080 tcp:8080` so that address reaches the local server. To use the laptop's address over Wi-Fi instead, add `tracepad.apiUrl=http://<laptop IP>:8080` to `android/local.properties` (or pass `-Ptracepad.apiUrl=...`) and build again. Only debug builds allow plain HTTP.
## Testing

Run the whole suite from the repository root:

```bash
./tests/run-all.sh
```

The script first checks the repository skeleton (`tests/repo-skeleton.sh`). Then it runs every part that has a test runner and stops at the first failure. Today that is the web app, then the server, then the Android app. The web app runs these in order:

```bash
cd web
npm run typecheck
npm test
npm run e2e
```

- **Unit and component tests** run on Vitest with jsdom, React Testing Library, and [`fake-indexeddb`](https://github.com/dumbmatter/fakeIndexedDB). They sit next to the code as `src/**/*.test.{ts,tsx}`. The setup file is `web/src/test/setup.ts`.
- **End-to-end tests** run on Playwright in Chromium and live in `web/e2e/`. Unless a server is already running, Playwright builds the app and serves it at http://127.0.0.1:4173 (`web/playwright.config.ts`). Because of that build, this step is the slowest.
- **Lint** (`npm run lint`) is not part of `run-all.sh`.

- **Server tests** run with `cd server && ./mvnw verify`, which needs Docker running. `AuthApiTest` covers register, login, the rate limit, refresh and logout. `PasswordResetApiTest` and `AccountApiTest` cover the reset email and link and the account soft delete. `PushApiTest` and `PushFixtureTest` cover `/sync/push`: duplicate-safe pushes, the 100-row limit, ownership, "later wins" and the shared `push.json` fixture. `ConflictRulesTest`, `ConflictApiTest` and `ConflictFixtureTest` cover conflicts: detection by receive order, three devices, no conflict for pin, labels or ticks, the badge following more edits, the later pick winning, an edit after a trash, and the shared `conflict.json` fixture. `PullApiTest` and `PullFixtureTest` cover `/sync/pull`: bookmarks, paging, purge rows, "bookmark too old", `sync_state`, other users' rows and the shared `pull.json` fixture. `PurgeJobTest` moves a test clock to check the purge job: 29 days kept, 31 days purged with a tombstone, tombstones gone after 60 days, the purge row in a pull, and delete forever on the same path. `ReminderPushJobTest` covers the backup push with a test clock and a recording sender: the due query, `push_sent_at` set once, trashed and dismissed reminders skipped, a moved time pushed again, gone subscriptions removed, and the two push endpoints. `VapidPushSenderTest` sends a real encrypted, VAPID-signed push to a local stand-in push service, and `PushUnavailableTest` checks a server with no keys. `MigrationTest` starts the whole app against a Testcontainers Postgres 16 and checks that the migration created every schema table and the main indexes. Every Postgres test extends `PostgresTest`, which starts one container for the whole run so Spring can reuse the app between classes; `reset-db.sql` empties the tables before each class. `server/src/test/resources/docker-java.properties` pins Docker API version 1.44, because Docker 29 rejects the older version that Testcontainers sends by default.

- **Android tests** run with `cd android && ./gradlew test`, on the JVM with Robolectric. `TracepadDatabaseTest` writes and reads every Room entity in an in-memory database. `ExportedSchemaTest` checks that `android/app/schemas/` holds every device table with the schema's column names. `ContractFixturesTest` plays every exchange in `contract/fixtures/` through the generated Retrofit API. `NoteRepositoryTest` covers the draft-to-version path, crash recovery, the board views and sorts, and the trash rules. `NoteMetaAndSearchTest` covers the rows each pin, archive, color, label and tick change writes, that its outbox row commits in the same transaction, the checklist conversions, and the SQL `LIKE` search cases. `EditorControllerTest` runs the 5-second draft timer, leaving, Ctrl+S and the saving dot on virtual time, and `ChecklistAndNoteActionsTest` runs checklist editing, ticks, pin, color and labels from the editor. `MainActivityTest` opens the app on the empty board, under Keep's search bar. `TracepadThemeTest` and `NoteColorsTest` check the light and dark color schemes and each note color's dark shade, `ThemeScreensTest` and `MainActivityThemeTest` draw the app in light and dark (cards, the side menu, text, system bar icons, the window background), `ThemePreferenceStoreTest` checks the theme choice in its own DataStore file (System default when missing or unknown, kept on logout), `SettingsScreensTest` checks the side menu's Settings, the Settings screen and its theme dialog, with Dark and Light applied at once, `BrandColorsTest` keeps the brand colors in `res/values/brand_colors.xml` equal to `TracepadBrand` in `TracepadTheme.kt` (primary navy `#080D18`, secondary navy `#14213D`, cream, amber) and fails if another resource spells out a color instead of pointing at them, and `NoHardCodedColorsTest` fails if a color literal appears under `ui/` outside `TracepadTheme.kt` and `NoteColors.kt`. `BoardUiStateTest` checks that the search screen's words and switch survive rotation and clear on closing, and that closing a label page's search returns to that label. `SyncEngineTest` runs sync against OkHttp's MockWebServer and the contract fixtures: guest notes joining and uploading, push then pull, a rejected row retried alone, batches of 100, a dropped pull keeping the last committed bookmark, the full download after `bookmark_too_old`, backoff, the quiet refresh with the refresh cookie, a refused refresh, rows held back for the open note, other devices' drafts, and the conflict from both devices' side, including the pick. `AuthRepositoryTest` covers register and login answers, encrypted tokens at rest, a second account refused, and logout. `AuthAndSyncScreensTest` checks the login and register forms, the logout warning, and "Laptop is editing" in the editor. `RemindersTest`, `NoteRemindersTest` and `ReminderSchedulerTest` cover reminders with a fake AlarmManager: set, change, remove, the past-time refusal, trash pausing, archive firing, re-arming on boot with missed reminders shown as late, and reminders synced from another device. `SystemRemindersTest` checks the real AlarmManager calls (exact or not), the notification and its tap, and the manifest's receivers, and `ReminderEditorTest` checks the bell, the sheet and the exact-alarm explanation. `ReminderAlarmTest` in `app/src/androidTest` checks on an emulator that a reminder a few seconds ahead fires with no screen open. The Compose UI tests for the board, the create menu, the page top bars and empty states, editor, history, labels, checklists, search and settings live in `app/src/androidTest` and need an emulator: `./gradlew connectedAndroidTest` (set `ANDROID_SERIAL=emulator-5554` if a phone is also plugged in). They run with window animations off (`testOptions.animationsDisabled`). They are not part of `run-all.sh`; see [tests/README.md](tests/README.md).

## Architecture

The web app is a React single-page app built with Vite. All state lives in IndexedDB on the device.

```text
web/src/
  main.tsx      mounts React
  app/          shell, routes, opens the database, runs startup cleanup
  domain/       pure rules: versioning, search, trash, board order, day groups, reminders
  data/         the only code that opens IndexedDB
  features/     screens: auth, board, editor, history, labels, reminders, search, trash
  ui/           note modal, icons, side nav
  sw/           service worker, registration, update prompt
  api/          fetch wrapper, in-memory access token, quiet refresh (set `VITE_API_URL` to change the server address, default http://localhost:8080)
  sync/         push, pull, backoff and the sync status (the engine is `engine.ts`; `wire.ts` maps device fields to the contract)
```

Dependencies point one way:

- `domain/` imports only its own files. It has no React, browser, or database code, so the rules are tested as plain functions.
- `data/` is the only layer that reads or writes IndexedDB. A storage change stays inside this folder.
- `features/` and `ui/` call `domain/` and `data/`. They never open the database themselves.

### Startup

`AppShell` (`web/src/app/AppShell.tsx`) opens the database. It then runs `startupLocalCleanup`, which deletes notes that have been in the trash for more than 30 days and then turns leftover drafts into versions. Only after that does it render the routes and start the reminder timers. Cleanup runs before draft recovery so that a draft cannot bring back a note that has expired.

### Versions

`decideContentCut` in `web/src/domain/versioning.ts` returns one of three results: `discard`, `unchanged`, or `cut`. Discard applies only to a note with no version yet and empty content. In one transaction, a cut writes the new version, points `notes.currentVersionId` at it, deletes this device's draft, and queues a version outbox row, plus a note row when the note is new. The parent is the version that was opened. A note's first version has no parent.

### Local database

The local database uses IndexedDB through [`idb`](https://github.com/jakearchibald/idb). The database is named `tracepad`, and its schema version is `DB_VERSION` in `web/src/data/db.ts` (currently 3).

Object stores: `notes`, `noteVersions`, `checklistTicks`, `drafts`, `devices`, `conflicts`, `historyEvents`, `labels`, `noteLabels`, `reminders`, `outbox`, and `localSyncState`. Field names follow [docs/Tracepad-Schema.md](docs/Tracepad-Schema.md).

- **Upgrades** run in order from the version the browser already has. A released step is never edited. A schema change adds a new `if (oldVersion < N)` block. Version 2 sets `sortPosition: null` on notes saved before custom ordering existed. Version 3 adds `devices`, the names of other devices, filled in from pulled draft rows.
- **Indexes** differ from the server schema on purpose. IndexedDB leaves a row out of an index when any part of its key is null, and it cannot index booleans. So the indexes leave out `userId`, and the pinned, archived, removed, and resolved filters run in code over the index results.

### Outbox

Every local change queues one `outbox` row in the same readwrite transaction as the change itself (`queueOutbox` in `web/src/data/outbox.ts`). If the transaction aborts, the row is discarded with it. Rows start as `pending`. `markOutboxSent` exists and is tested, but nothing calls it yet, so rows stay pending and the saving ring stays visible.

The `conflicts` store is written by pulled rows and by a pick (`pickConflictVersion` in `web/src/data/conflicts.ts`). The server decides what is a conflict; the device follows the rows it pulls, using the rules in `web/src/domain/conflicts.ts`. Signed in, sync saves `bookmark` and `lastSyncAt` on `localSyncState` and fills `serverUpdatedAt` and `receivedAt` from pulled rows.
While signed out there is no sync, and notes, labels, reminders and outbox rows have no `userId`. At the first register or login on a device, `joinAccount` (`web/src/data/session.ts`) gives those rows and the pending outbox rows the account's `userId` in one transaction. The sync that follows pushes the guest notes and pulls the account's notes, and nothing local is replaced.

### Offline shell

`vite-plugin-pwa` in `injectManifest` mode builds `web/src/sw/sw.ts` with Workbox. The worker precaches the built shell and answers every navigation with `index.html`, so all routes open offline. Registration (`web/src/sw/register.ts`) only happens in production builds. A new worker waits until the user clicks "Update ready, reload". It is never activated behind the user's back.

### Android app
```text
android/app/src/main/java/com/tracepad/
  MainActivity.kt   starts Compose
  domain/           allowed values (note kind, history type, entity type, op, outbox status) and ChecklistItem
  data/local/       Room: one entity per device table, DAOs, converters, TracepadDatabase
  data/remote/      Retrofit API and models, generated into app/build from contract/openapi.yaml on every build;
                    AuthRepository (login, quiet refresh) and TokenStore (DataStore, encrypted with the Android Keystore)
  sync/             SyncEngine (push, then pull), SyncWorker and SyncScheduler (WorkManager), foreground triggers
  reminders/        ReminderScheduler (alarms follow Room), SystemAlarms (AlarmManager), SystemNotifier,
                    AlarmReceiver and BootReceiver
  ui/               Compose Navigation host, the board, editor, history, conflicts and auth screens
```
Room table and column names match [docs/Tracepad-Schema.md](docs/Tracepad-Schema.md). Ids are UUID text, times are epoch milliseconds, and `jsonb` columns are JSON text. There are no foreign keys, because pulled rows can arrive before the rows they point to. Each database version's schema is exported to `android/app/schemas/` for Room migrations. Library versions are in `android/gradle/libs.versions.toml`.

Sync runs as one unique WorkManager job that waits for a network, so changes made offline upload when the network comes back, even with the app closed. It is asked for on open, every 30 seconds while the app is on screen (5 with a note open), soon after each save, and when the network returns, which also skips any backoff wait. After a failure the next run waits 1, 2, 4 seconds and so on, up to 5 minutes, as on the web. The refresh token arrives as the server's httpOnly cookie; the app keeps it and the access token in DataStore, encrypted with a Keystore AES key, and sends the cookie back only to `/auth/refresh` and `/auth/logout`.

Reminders use one AlarmManager alarm per note, set with `setExactAndAllowWhileIdle`, so they fire on time with the app closed. Without **Alarms & reminders** (`SCHEDULE_EXACT_ALARM`) the alarm is set with `setAndAllowWhileIdle` and may arrive a few minutes late; saving a reminder then explains this and offers to open the setting. The bell in the editor's top bar sets, changes or removes the reminder; a new one starts three hours ahead with no seconds, and a past time shows "Pick a future time." Alarms follow Room: any write to `reminders` or `notes` (a change here, a reminder pulled from another device, trash, restore, log-out) drops the old alarm and arms the new one. Trashed notes pause; archived notes still fire. `AlarmReceiver` checks Room again before it shows the notification, and tapping it opens the note. `BootReceiver` sets every alarm again after a restart, or once exact alarms are allowed, and shows reminders whose time passed while the phone was off as late. Each fire time is recorded in `last_fired_at`, so it shows once. On Android 13 and later the app asks for notification permission when it opens. Repeating reminders are version 2.
## Design decisions

- **Offline-first, not offline-tolerant.** The local database is the source of truth for the UI. There is no fetch layer, and no screen waits on the network. Sync runs in the background, outside the typing path, and never applies a pulled row for the note open in the editor.
- **Append-only versions.** Saving a version as a new row with a parent link means history, compare, and future conflict detection all read the same data. Metadata changes such as pin, color, labels, ticks, and reminders are stored as fields or as history events, so they don't fill the version list.
- **Drafts separate from versions.** Keystrokes go into one draft per note and per device on a 5-second debounce. A version is cut only when the note is committed. History records deliberate saves instead of every pause, and a crash still leaves the draft behind for recovery.
- **IndexedDB through `idb`.** It is a thin, typed wrapper around the browser API with no query layer of its own. Everything that touches it is in `data/`, so it can be replaced without changing screens or rules.
- **Device-made UUIDs** (`crypto.randomUUID()`). Each row's ID exists before any server sees it, so a retried push can be accepted only once.
- **Web sync.** While signed in and the app is open, `web/src/sync/` pushes pending outbox rows in batches of 100, then pulls, applies the rows in one transaction and saves the bookmark after the commit. It runs when the app opens, when the browser comes online, every 30 seconds (every 5 seconds while a note is open), and shortly after each save. A failure retries with a growing wait (1 s doubling up to 5 min). A "bookmark too old" answer downloads everything again. A pulled row is applied when the device has no copy or the row's own `updated_at` is not older than the local copy, whatever its seq. Note rows go by server receive time instead (`receivedAt` against the note's `serverUpdatedAt`), and a note with an unsent local note row keeps it. A pulled version built on the version shown becomes current; text never moves backward.
- **Conflicts.** When two devices edit the same note offline, the edit that reaches the server first merges and the later one gets a red "Conflict" badge on its card. The badge opens `/conflict/<note>`: outgoing (shown now) with its removed words in red, incoming with its added words in green. "Keep outgoing" or "Keep incoming" moves the current version and syncs; "Decide later" leaves the badge. Both versions stay in history. An edit that reaches the server after the note was trashed leaves it in the trash with the new text, and the trash card says "Edited on this device / another device after being trashed. Restore?". A small cloud icon in the top bar shows synced, syncing, offline, "N waiting" or "Can't reach server". A guest has no sync.
- **Draft sync.** Each device's draft syncs as its own row (note + device), so two devices typing the same note never overwrite each other. Pulled rows carry `device_name`. A note open on another device shows that device's draft below its own text, read-only: "Laptop is editing" while the draft changed in the last minute, then "Unsaved draft from Laptop". Pulled drafts from other devices apply even to the open note, because they never touch its text. Leaving the note cuts the version and queues a draft `delete`, so the draft disappears on every device. Only the device that typed a draft turns it into a version (startup recovery reads this device's drafts only). A draft of a brand-new note waits in the outbox until the note has a row, and only the newest unsent copy of a draft is kept.
- **Accounts without sync yet.** You can register, log in and log out at `/register` and `/login`. `/forgot-password` asks for a reset email, and the emailed link opens `/reset-password?token=...`. A signed-in user can delete the account at `/delete-account` after entering the password. The device logs out and wipes its notes, and other devices log out when their refresh is refused. The access token stays in memory only. After a reload the refresh cookie gets a new one. Logging out wipes this device's notes, and warns first when changes have not synced. The "sync first" choice in that warning is not there yet.

## Repository layout

```text
README.md            this file
AGENTS.md            standing rules for AI agents working in the repo
brief.md             one-page product brief
.editorconfig        LF line endings, 2-space indent
.gitignore
docs/                product flow, schema, and the original PDF
learnings/           owner's notes
tasks/               roadmap, per-task files, human checkpoints
tests/               run-all.sh and the repository skeleton check
docker-compose.yml   Postgres, Mailpit, and the server
contract/            placeholder (fixtures/.gitkeep)
server/
  pom.xml            Spring Boot 3.3, Java 21, Flyway, Testcontainers
  mvnw               Maven wrapper
  Dockerfile         builds the jar, runs it on a JRE image
  src/main/java/com/tracepad/   TracepadApplication, plus empty packages from §17
  src/main/resources/           application.yaml, db/migration/V1__init.sql
  src/test/java/com/tracepad/   MigrationTest
android/
  settings.gradle.kts
  gradle/libs.versions.toml   every library version
  app/build.gradle.kts        Compose, Room, Retrofit, WorkManager, DataStore, and the OpenAPI generator
  app/schemas/                exported Room schemas
  app/src/                    main, test (JVM and Robolectric), androidTest (emulator)
web/
  package.json
  vite.config.ts     Vite, Vitest, and the PWA plugin
  playwright.config.ts
  index.html
  public/            icons and web manifest
  e2e/               Playwright tests
  src/               application code (see Architecture)
```

## Development workflow

1. Pick the next task in [tasks/roadmap.md](tasks/roadmap.md). Each task file in `tasks/per-task/` gives the goal, the spec sections, and the tests that must pass.
2. Read the related sections of [docs/Tracepad-Full-Flow.md](docs/Tracepad-Full-Flow.md). Any stored data must match [docs/Tracepad-Schema.md](docs/Tracepad-Schema.md).
3. Write tests with the code. Put rules in `domain/` with Vitest tests. Put storage in `data/`, tested against `fake-indexeddb`. Put screens in `features/` or `ui/`, with component tests, plus a Playwright spec in `web/e2e/` when the click path changes.
4. While you work, use `npm run dev` and `npm test`. Run `npm run e2e` when the UI flow changes.
5. Before you finish, run `./tests/run-all.sh` from the root. Every step must pass.
6. If the change affects setup, commands, features, architecture, or workflow, update the matching sections of this README.

Between phases, the owner checks the build by hand using [tasks/human-checkpoints.md](tasks/human-checkpoints.md). AI agents also follow [AGENTS.md](AGENTS.md).

## Roadmap

Nothing in this section exists in the repository yet, and none of it runs from this checkout. The full ordered plan is in [tasks/roadmap.md](tasks/roadmap.md).

- **Server (phase 2).** The scaffold and the V1 schema migration are in place (see [Server](#server)). Everything below still needs to be built on top of it.
- **API contract.** `contract/openapi.yaml` and shared push, pull, and conflict fixtures for all three parts to test against.
- **Accounts and sync.** Push and pull endpoints, a web sync loop that drains the existing outbox, guest notes joining an account, conflict detection and resolution, draft sync between devices, and the server purge job.
- **Android (phase 3).** The scaffold is in place (see [Android app](#android-app)). The domain rules, the board, editor, history and trash screens, and pin, archive, color, labels, checklists and search are built. Login, WorkManager sync, conflicts, draft sync and reminders with exact alarms are built too.

Version 2 features are described in section 18 of the flow document and wait until version 1 is done.
