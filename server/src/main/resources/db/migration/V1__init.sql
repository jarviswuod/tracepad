-- V1__init.sql
-- Tracepad initial schema.
-- Matches docs/Tracepad-Schema.md exactly.
-- Payments table is v2; it is left out here.

-- ============================================================
-- 2. Accounts and devices
-- ============================================================

CREATE TABLE users (
  id                  uuid PRIMARY KEY,
  email               text NOT NULL,
  password_hash       text,
  google_sub          text UNIQUE,
  email_verified_at   timestamptz,
  active_note_limit   smallint NOT NULL DEFAULT 12
                      CHECK (active_note_limit BETWEEN 1 AND 15),
  auto_archive_after  interval,
  review_frequency    text NOT NULL DEFAULT 'monthly'
                      CHECK (review_frequency IN ('monthly','quarterly','semiannual','annual')),
  strict_mode         boolean NOT NULL DEFAULT false,
  strict_snooze_secs  int NOT NULL DEFAULT 30,
  review_streak       int NOT NULL DEFAULT 0,
  last_review_at      timestamptz,
  paid_until          timestamptz,
  created_at          timestamptz NOT NULL DEFAULT now(),
  deleted_at          timestamptz
);

CREATE TABLE devices (
  id            uuid PRIMARY KEY,
  user_id       uuid NOT NULL REFERENCES users(id),
  name          text NOT NULL,
  platform      text NOT NULL CHECK (platform IN ('web','android')),
  created_at    timestamptz NOT NULL,
  last_seen_at  timestamptz
);

CREATE TABLE refresh_tokens (
  id          uuid PRIMARY KEY,
  user_id     uuid NOT NULL REFERENCES users(id),
  device_id   uuid NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
  token_hash  text NOT NULL UNIQUE,
  expires_at  timestamptz NOT NULL,
  revoked_at  timestamptz
);

CREATE TABLE password_reset_tokens (
  token_hash  text PRIMARY KEY,
  user_id     uuid NOT NULL REFERENCES users(id),
  expires_at  timestamptz NOT NULL,
  used_at     timestamptz
);

-- ============================================================
-- 3. Notes
-- ============================================================

CREATE TABLE notes (
  id                  uuid PRIMARY KEY,
  user_id             uuid NOT NULL REFERENCES users(id),
  current_version_id  uuid,
  is_pinned           boolean NOT NULL DEFAULT false,
  is_archived         boolean NOT NULL DEFAULT false,
  color               text,
  trashed_at          timestamptz,
  sort_position       double precision,
  created_at          timestamptz NOT NULL,
  updated_at          timestamptz NOT NULL,
  server_updated_at   timestamptz NOT NULL
);

CREATE TABLE note_versions (
  id                 uuid PRIMARY KEY,
  note_id            uuid NOT NULL REFERENCES notes(id) ON DELETE CASCADE,
  parent_version_id  uuid REFERENCES note_versions(id),
  device_id          uuid NOT NULL REFERENCES devices(id),
  kind               text NOT NULL CHECK (kind IN ('text','checklist')),
  title              text,
  body               text,
  checklist_items    jsonb,
  created_at         timestamptz NOT NULL,
  received_at        timestamptz NOT NULL
);

ALTER TABLE notes
  ADD FOREIGN KEY (current_version_id) REFERENCES note_versions(id)
  DEFERRABLE INITIALLY DEFERRED;

CREATE TABLE checklist_ticks (
  note_id     uuid NOT NULL REFERENCES notes(id) ON DELETE CASCADE,
  item_id     uuid NOT NULL,
  ticked      boolean NOT NULL,
  updated_at  timestamptz NOT NULL,
  PRIMARY KEY (note_id, item_id)
);

CREATE TABLE drafts (
  note_id          uuid NOT NULL REFERENCES notes(id) ON DELETE CASCADE,
  device_id        uuid NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
  base_version_id  uuid REFERENCES note_versions(id),
  kind             text NOT NULL CHECK (kind IN ('text','checklist')),
  title            text,
  body             text,
  checklist_items  jsonb,
  updated_at       timestamptz NOT NULL,
  PRIMARY KEY (note_id, device_id)
);

CREATE TABLE conflicts (
  id                      uuid PRIMARY KEY,
  note_id                 uuid NOT NULL REFERENCES notes(id) ON DELETE CASCADE,
  merged_version_id       uuid NOT NULL REFERENCES note_versions(id),
  conflicting_version_id  uuid NOT NULL REFERENCES note_versions(id),
  detected_at             timestamptz NOT NULL,
  resolved_at             timestamptz,
  chosen_version_id       uuid REFERENCES note_versions(id)
);

CREATE TABLE history_events (
  id           uuid PRIMARY KEY,
  note_id      uuid NOT NULL REFERENCES notes(id) ON DELETE CASCADE,
  device_id    uuid REFERENCES devices(id),
  type         text NOT NULL CHECK (type IN (
                 'pinned','unpinned','label_added','label_removed',
                 'archived','unarchived','auto_archived','trashed','restored',
                 'ticked','unticked','reminder_set','reminder_changed','reminder_removed',
                 'conflict_resolved')),
  payload      jsonb,
  occurred_at  timestamptz NOT NULL
);

-- ============================================================
-- 4. Labels
-- ============================================================

CREATE TABLE labels (
  id          uuid PRIMARY KEY,
  user_id     uuid NOT NULL REFERENCES users(id),
  name        text NOT NULL,
  updated_at  timestamptz NOT NULL
);

CREATE TABLE note_labels (
  note_id     uuid NOT NULL REFERENCES notes(id) ON DELETE CASCADE,
  label_id    uuid NOT NULL REFERENCES labels(id) ON DELETE CASCADE,
  is_removed  boolean NOT NULL DEFAULT false,
  updated_at  timestamptz NOT NULL,
  PRIMARY KEY (note_id, label_id)
);

-- ============================================================
-- 5. Reminders
-- ============================================================

CREATE TABLE reminders (
  note_id          uuid PRIMARY KEY REFERENCES notes(id) ON DELETE CASCADE,
  user_id          uuid NOT NULL REFERENCES users(id),
  fire_at          timestamptz NOT NULL,
  repeat_interval  interval,
  last_fired_at    timestamptz,
  dismissed_at     timestamptz,
  push_sent_at     timestamptz,
  updated_at       timestamptz NOT NULL
);

CREATE TABLE web_push_subscriptions (
  id          uuid PRIMARY KEY,
  device_id   uuid NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
  endpoint    text NOT NULL UNIQUE,
  p256dh      text NOT NULL,
  auth        text NOT NULL,
  created_at  timestamptz NOT NULL
);

-- ============================================================
-- 6. Sync
-- ============================================================

CREATE TABLE change_log (
  seq          bigserial PRIMARY KEY,
  row_id       uuid NOT NULL UNIQUE,
  user_id      uuid NOT NULL REFERENCES users(id),
  device_id    uuid NOT NULL REFERENCES devices(id),
  entity_type  text NOT NULL CHECK (entity_type IN (
                 'note','version','draft','tick','conflict','history',
                 'label','note_label','reminder')),
  entity_id    uuid NOT NULL,
  op           text NOT NULL CHECK (op IN ('create','update','delete','purge')),
  payload      jsonb NOT NULL,
  client_at    timestamptz NOT NULL,
  received_at  timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE sync_state (
  device_id        uuid PRIMARY KEY REFERENCES devices(id) ON DELETE CASCADE,
  user_id          uuid NOT NULL REFERENCES users(id),
  last_pulled_seq  bigint NOT NULL DEFAULT 0,
  last_push_at     timestamptz,
  last_pull_at     timestamptz
);

CREATE TABLE tombstones (
  entity_id   uuid PRIMARY KEY,
  user_id     uuid NOT NULL REFERENCES users(id),
  seq         bigint NOT NULL REFERENCES change_log(seq),
  deleted_at  timestamptz NOT NULL
);

-- ============================================================
-- 9. Indexes
-- ============================================================

-- Accounts
CREATE UNIQUE INDEX users_email_uq      ON users (lower(email)) WHERE deleted_at IS NULL;
CREATE INDEX devices_user_idx           ON devices (user_id);
CREATE INDEX refresh_tokens_user_idx    ON refresh_tokens (user_id) WHERE revoked_at IS NULL;

-- Board, archive view, trash view, sorting
CREATE INDEX notes_board_idx    ON notes (user_id, is_pinned DESC, updated_at DESC)
  WHERE trashed_at IS NULL AND is_archived = false;
CREATE INDEX notes_created_idx  ON notes (user_id, created_at DESC);
CREATE INDEX notes_archive_idx  ON notes (user_id, updated_at DESC)
  WHERE is_archived AND trashed_at IS NULL;
CREATE INDEX notes_trash_idx    ON notes (trashed_at) WHERE trashed_at IS NOT NULL;

-- History and conflicts
CREATE INDEX note_versions_note_idx   ON note_versions (note_id, created_at DESC);
CREATE INDEX history_events_note_idx  ON history_events (note_id, occurred_at DESC);
CREATE INDEX conflicts_open_idx       ON conflicts (note_id) WHERE resolved_at IS NULL;
CREATE INDEX drafts_device_idx        ON drafts (device_id);

-- Labels
CREATE UNIQUE INDEX labels_name_uq  ON labels (user_id, lower(name));
CREATE INDEX note_labels_label_idx  ON note_labels (label_id) WHERE NOT is_removed;

-- Reminders
CREATE INDEX reminders_user_idx  ON reminders (user_id);
CREATE INDEX reminders_due_idx   ON reminders (fire_at)
  WHERE dismissed_at IS NULL AND push_sent_at IS NULL;

-- Sync
CREATE INDEX change_log_pull_idx    ON change_log (user_id, seq);
CREATE INDEX change_log_entity_idx  ON change_log (user_id, entity_type, entity_id);
CREATE INDEX sync_state_user_idx    ON sync_state (user_id);
CREATE INDEX tombstones_age_idx     ON tombstones (deleted_at);
