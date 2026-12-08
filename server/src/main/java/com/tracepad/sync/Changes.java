package com.tracepad.sync;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.tracepad.sync.PushDtos.PushRow;

/**
 * What one push row asks for, read from its payload and checked for shape.
 * Nothing here touches the database.
 */
sealed interface Changes {

    /**
     * A row that can't be accepted. The message is shown to nobody but the device's
     * log, so it holds no values.
     */
    final class Invalid extends RuntimeException {
        Invalid(String message) {
            super(message, null, false, false);
        }
    }

    record NoteChange(String op, UUID id, UUID currentVersionId, boolean pinned, boolean archived, String color,
            OffsetDateTime trashedAt, OffsetDateTime createdAt, OffsetDateTime updatedAt) implements Changes {
    }

    record VersionChange(UUID id, UUID noteId, UUID parentVersionId, UUID deviceId, String kind, String title,
            String body, JsonNode checklistItems, OffsetDateTime createdAt) implements Changes {
    }

    /**
     * A device's own draft of a note. {@code deviceId} is null on a delete: the
     * draft removed is always the pushing device's.
     */
    record DraftChange(String op, UUID noteId, UUID deviceId, UUID baseVersionId, String kind, String title,
            String body, JsonNode checklistItems, OffsetDateTime updatedAt) implements Changes {
    }

    record TickChange(UUID noteId, UUID itemId, boolean ticked, OffsetDateTime updatedAt) implements Changes {
    }

    record HistoryChange(UUID id, UUID noteId, UUID deviceId, String type, JsonNode payload,
            OffsetDateTime occurredAt) implements Changes {
    }

    record LabelChange(String op, UUID id, String name, OffsetDateTime updatedAt) implements Changes {
    }

    record NoteLabelChange(UUID noteId, UUID labelId, boolean removed, OffsetDateTime updatedAt) implements Changes {
    }

    /**
     * A pick: the device says which version of a conflict to keep. Only the server
     * creates conflicts.
     */
    record ConflictChange(UUID id, UUID noteId, UUID chosenVersionId, OffsetDateTime resolvedAt) implements Changes {
    }

    record ReminderChange(String op, UUID noteId, OffsetDateTime fireAt, Duration repeatInterval,
            OffsetDateTime lastFiredAt, OffsetDateTime dismissedAt, OffsetDateTime updatedAt) implements Changes {
    }

    Set<String> HISTORY_TYPES = Set.of("pinned", "unpinned", "label_added", "label_removed", "archived", "unarchived",
            "auto_archived", "trashed", "restored", "ticked", "unticked", "reminder_set", "reminder_changed",
            "reminder_removed", "conflict_resolved");

    /**
     * Reads a row. Throws {@link Invalid} when the shape is wrong or the entity or
     * op is not handled.
     */
    static Changes parse(PushRow row) {
        String type = row.entityType();
        String op = row.op();
        boolean write = op.equals("create") || op.equals("update");
        switch (type) {
            case "draft" -> need(write || op.equals("delete"), "draft does not accept this op");
            case "conflict" -> need(op.equals("update"), "Only the server creates a conflict. A device can only pick.");
            case "note" -> need(write || op.equals("purge"), "note does not accept this op");
            case "label", "reminder" -> need(write || op.equals("delete"), type + " does not accept this op");
            default -> need(write, type + " does not accept this op");
        }
        if (type.equals("version") && !op.equals("create")) {
            throw new Invalid("A version can only be created.");
        }
        if (!write) {
            return deleteOf(row);
        }
        if (!row.payload().isObject()) {
            throw new Invalid(type + ".payload must be an object");
        }
        Reader p = new Reader(row.payload(), type);
        UUID entityId = row.entityId();
        return switch (type) {
            case "note" -> new NoteChange(op, p.sameId("id", entityId), p.uuidOrNull("current_version_id"),
                    p.bool("is_pinned"), p.bool("is_archived"), p.textOrNull("color"), p.timeOrNull("trashed_at"),
                    p.time("created_at"), p.time("updated_at"));
            case "version" -> {
                String kind = p.text("kind");
                need(kind.equals("text") || kind.equals("checklist"), "version.kind is not valid");
                JsonNode items = p.req("checklist_items");
                need(items.isNull() || items.isArray(), "version.checklist_items is not valid");
                yield new VersionChange(p.sameId("id", entityId), p.uuid("note_id"), p.uuidOrNull("parent_version_id"),
                        p.uuid("device_id"), kind, p.textOrNull("title"), p.textOrNull("body"),
                        items.isNull() ? null : items, p.time("created_at"));
            }
            case "conflict" -> {
                // The whole payload has to be there, but only the pick is taken. The rest is
                // the server's.
                p.uuid("merged_version_id");
                p.uuid("conflicting_version_id");
                p.time("detected_at");
                yield new ConflictChange(p.sameId("id", entityId), p.uuid("note_id"), p.uuid("chosen_version_id"),
                        p.time("resolved_at"));
            }
            case "draft" -> {
                String kind = p.text("kind");
                need(kind.equals("text") || kind.equals("checklist"), "draft.kind is not valid");
                JsonNode items = p.req("checklist_items");
                need(items.isNull() || items.isArray(), "draft.checklist_items is not valid");
                yield new DraftChange(op, p.sameId("note_id", entityId), p.uuid("device_id"),
                        p.uuidOrNull("base_version_id"), kind, p.textOrNull("title"), p.textOrNull("body"),
                        items.isNull() ? null : items, p.time("updated_at"));
            }
            case "tick" -> new TickChange(p.sameId("note_id", entityId), p.uuid("item_id"), p.bool("ticked"),
                    p.time("updated_at"));
            case "history" -> {
                String kind = p.text("type");
                need(HISTORY_TYPES.contains(kind), "history.type is not valid");
                JsonNode extra = p.req("payload");
                need(extra.isNull() || extra.isObject(), "history.payload is not valid");
                yield new HistoryChange(p.sameId("id", entityId), p.uuid("note_id"), p.uuidOrNull("device_id"), kind,
                        extra.isNull() ? null : extra, p.time("occurred_at"));
            }
            case "label" -> {
                String name = p.textOrNull("name");
                need(name != null && !name.isBlank(), "label.name must not be empty");
                yield new LabelChange(op, p.sameId("id", entityId), name.trim(), p.time("updated_at"));
            }
            case "note_label" -> new NoteLabelChange(p.sameId("note_id", entityId), p.uuid("label_id"),
                    p.bool("is_removed"), p.time("updated_at"));
            case "reminder" -> new ReminderChange(op, p.sameId("note_id", entityId), p.time("fire_at"),
                    p.interval("repeat_interval"), p.timeOrNull("last_fired_at"), p.timeOrNull("dismissed_at"),
                    p.time("updated_at"));
            default -> throw new Invalid("entity_type is not valid");
        };
    }

    /** A delete or purge only needs the entity id. */
    private static Changes deleteOf(PushRow row) {
        return switch (row.entityType()) {
            case "note" -> new NoteChange("purge", row.entityId(), null, false, false, null, null, null, null);
            case "label" -> new LabelChange("delete", row.entityId(), null, null);
            case "draft" -> new DraftChange("delete", row.entityId(), null, null, null, null, null, null, null);
            default -> new ReminderChange("delete", row.entityId(), null, null, null, null, null);
        };
    }

    private static void need(boolean ok, String message) {
        if (!ok) {
            throw new Invalid(message);
        }
    }

    /**
     * Reads fields of one payload and names the field in the message when it is
     * missing or wrong.
     */
    final class Reader {
        private final JsonNode node;
        private final String type;

        Reader(JsonNode node, String type) {
            this.node = node;
            this.type = type;
        }

        JsonNode req(String field) {
            if (!node.has(field)) {
                throw new Invalid(type + "." + field + " is required");
            }
            return node.get(field);
        }

        private Invalid notValid(String field) {
            return new Invalid(type + "." + field + " is not valid");
        }

        UUID uuidOrNull(String field) {
            JsonNode v = req(field);
            if (v.isNull()) {
                return null;
            }
            if (!v.isTextual()) {
                throw notValid(field);
            }
            try {
                return UUID.fromString(v.asText());
            } catch (IllegalArgumentException e) {
                throw notValid(field);
            }
        }

        UUID uuid(String field) {
            UUID v = uuidOrNull(field);
            if (v == null) {
                throw notValid(field);
            }
            return v;
        }

        /** The payload's own id has to be the row's entity_id. */
        UUID sameId(String field, UUID entityId) {
            UUID v = uuid(field);
            if (!v.equals(entityId)) {
                throw notValid(field);
            }
            return v;
        }

        boolean bool(String field) {
            JsonNode v = req(field);
            if (!v.isBoolean()) {
                throw notValid(field);
            }
            return v.asBoolean();
        }

        String textOrNull(String field) {
            JsonNode v = req(field);
            if (v.isNull()) {
                return null;
            }
            if (!v.isTextual()) {
                throw notValid(field);
            }
            return v.asText();
        }

        String text(String field) {
            String v = textOrNull(field);
            if (v == null) {
                throw notValid(field);
            }
            return v;
        }

        OffsetDateTime timeOrNull(String field) {
            String v = textOrNull(field);
            if (v == null) {
                return null;
            }
            try {
                return OffsetDateTime.parse(v);
            } catch (DateTimeParseException e) {
                throw notValid(field);
            }
        }

        OffsetDateTime time(String field) {
            OffsetDateTime v = timeOrNull(field);
            if (v == null) {
                throw notValid(field);
            }
            return v;
        }

        /** An ISO 8601 duration such as P1D or PT2H, or null. */
        Duration interval(String field) {
            String v = textOrNull(field);
            if (v == null) {
                return null;
            }
            try {
                return Duration.parse(v);
            } catch (DateTimeParseException e) {
                throw notValid(field);
            }
        }
    }
}
